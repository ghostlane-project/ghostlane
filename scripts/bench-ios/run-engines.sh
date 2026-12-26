#!/usr/bin/env bash
# run-engines.sh <work-dir> <core-dir> <xray-dir> <go-host> quick|full
#
# Part A of the iOS benchmark: the Rust core and the Go cores of v1.0.472, each
# in a process of its own, the same lines, the same local servers, the same
# client and the same readings (measure.py). Needs an Apple silicon Mac, Xcode,
# python3 with TLS 1.3, openssl, curl. bash 3.2 safe.
#
#   <core-dir>  scripts/build-ghostlane-core-host.sh's output for aarch64-apple-darwin,
#               with the UniFFI bindings (scripts/test-ios-engine-on-mac.sh bindings)
#   <xray-dir>  scripts/test-ios-engine-on-mac.sh xray's output (official Xray-core
#               builds for macOS, by hash)
#   <go-host>   scripts/bench-ios/build-go-host.sh's gohost
#
# The lines are the three the extension runs behind its tun that both trees
# have: VLESS and REALITY over TCP with Vision (`reality`), Hysteria 2
# (`hysteria2`), VLESS and REALITY over XHTTP (`xhttp`), written by the
# engine host's lines.py from the app's reference configs, each against one
# local Xray server (version XRAY_VERSION, 26.7.11 unless set) whose
# freedom outbound sends the page's address to scripts/bench-ios/page.py.
# The Rust core is given the reference config as the app writes it; the Go
# core the config of the tag for the same line (go_config.py).
#
# Per line: the starts first (STARTS times per core, a start and a stop each),
# then the sequence REPEATS times per core (rest 20 s, 512 MiB down, 512 MiB up,
# 8 x 64 MiB down, 8 x 64 MiB up, in one process, with the CPU of the host, of
# the server and of the load generator over each phase), the cores taking turns
# first, rotated each time. Three cores: `rust` (the desktop's runtime shape),
# `rust-phone` (the same host with GHOSTLANE_RUNTIME_PROFILE=phone, proven in
# force before anything is measured) and `go`. The line `reality` ends with the
# evidence runs (8 x 64 MiB up over and over, `sample`, per-thread CPU).
# BENCH_LINES names the lines to run (the workflow runs one per Mac).
#
# quick: the line `reality`, one repeat, 3 starts, 16 MiB transfers, 3 s of rest.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
HERE="$ROOT/scripts/bench-ios"
EXT="$ROOT/iosApp/PacketTunnel"
HOST="$ROOT/iosApp/Tests/EngineHost"
REFS="$ROOT/sharedUI/src/jvmTest/resources/reference-configs"
LINES_DIR="$ROOT/scripts/rust-core-interop/lines"
DARWIN=aarch64-apple-darwin
PY="${PYTHON:-python3}"
XRAY_VERSION="${XRAY_VERSION:-26.7.11}"

die() {
  echo "FAIL $*" >&2
  exit 1
}

[ $# -eq 5 ] || die "usage: run-engines.sh <work-dir> <core-dir> <xray-dir> <go-host> quick|full"
mkdir -p "$1"
WORK="$(cd "$1" && pwd)"
CORE="$(cd "$2" && pwd)"
XRAY="$(cd "$3" && pwd)"
GOHOST="$4"
MODE="$5"
[ "$(uname -s) $(uname -m)" = "Darwin arm64" ] || die "an Apple silicon Mac is needed, not $(uname -s) $(uname -m)"
[ -x "$XRAY/$XRAY_VERSION/xray" ] || die "no Xray $XRAY_VERSION in $XRAY"
[ -x "$GOHOST" ] || die "no Go host at $GOHOST"

case "$MODE" in
  quick)
    LINES="${BENCH_LINES:-reality}"
    REPEATS=1
    STARTS=3
    EVIDENCE=1
    export BENCH_DOWN_MIB=16 BENCH_UP_MIB=16 BENCH_PAR_MIB=4 BENCH_IDLE_S=3 BENCH_SETTLE_S=1 BENCH_EVIDENCE_S=3
    ;;
  trim)
    # Round 3b: three sequences per core, no starts, and after each sequence the trim.
    LINES="${BENCH_LINES:-reality hysteria2 xhttp}"
    REPEATS=3
    STARTS=0
    EVIDENCE=0
    export BENCH_SETTLE_S=10 BENCH_TRIM=1
    ;;
  nocap)
    # The variant without the app's 200000-byte POST cap (XHTTP only; the commit is the `nocap=` line).
    LINES="${BENCH_LINES:-xhttp}"
    REPEATS=3
    STARTS=0
    EVIDENCE=0
    SEQ_KIND=seq20
    export BENCH_SETTLE_S=10 BENCH_VMMAP=1
    ;;
  pair)
    # Two commits of the core on one Mac, in turns: BENCH_CORE_PREV is the other one's directory.
    LINES="${BENCH_LINES:-reality}"
    REPEATS="${BENCH_REPEATS:-15}"
    STARTS=0
    EVIDENCE=0
    export BENCH_IDLE_S=3 BENCH_SETTLE_S=2
    ;;
  vmmap)
    # Round 3c: one sequence per core, the regions of the host at three moments, and on XHTTP two
    # malloc variants of the Rust host.
    LINES="${BENCH_LINES:-reality xhttp}"
    REPEATS=3
    STARTS=0
    EVIDENCE=0
    export BENCH_SETTLE_S=10 BENCH_VMMAP=1
    ;;
  full)
    LINES="${BENCH_LINES:-reality hysteria2 xhttp}"
    REPEATS=7
    STARTS=30
    EVIDENCE=1
    export BENCH_SETTLE_S=10
    ;;
  *) die "mode quick, full, trim, vmmap, nocap or pair, not $MODE" ;;
esac

# ---- the Rust host: the extension's own Swift, as the engine host compiles it
LEFT_OUT="$(sed -n 's/^LEFT_OUT="\(.*\)"$/\1/p' "$ROOT/scripts/test-ios-engine-on-mac.sh")"
[ -n "$LEFT_OUT" ] || die "scripts/test-ios-engine-on-mac.sh no longer names LEFT_OUT"
BIND="$CORE/bindings"
[ -s "$BIND/gen/OlcFfi.swift" ] || die "no bindings in $BIND"
FILES=()
for f in "$EXT"/*.swift; do
  name="$(basename "$f")"
  case " $LEFT_OUT " in *" $name "*) continue ;; esac
  FILES+=("$f")
done
echo "compiling rust-host with ${#FILES[@]} files of iosApp/PacketTunnel ($(xcrun swiftc --version 2>&1 | head -n 1))"
xcrun --sdk macosx swiftc -O -swift-version 5 -parse-as-library \
  -target arm64-apple-macos14.0 \
  -enable-upcoming-feature DisableOutwardActorInference \
  -enable-upcoming-feature GlobalActorIsolatedTypesUsability \
  -enable-upcoming-feature InferIsolatedConformances \
  -enable-upcoming-feature InferSendableFromCaptures \
  -enable-upcoming-feature NonisolatedNonsendingByDefault \
  -enable-upcoming-feature MemberImportVisibility \
  -I "$CORE/include/XrayRust" -I "$BIND/include/OlcFfiFFI" \
  -L "$CORE/lib/$DARWIN" -lghostlane_core -lresolv -lc++ \
  -framework Security -framework SystemConfiguration -framework NetworkExtension \
  "${FILES[@]}" "$BIND/gen/OlcFfi.swift" "$BIND/gen/OlcrtcError+Localized.swift" "$HERE/rust-host/main.swift" \
  -o "$WORK/rust-host"
if [ "$MODE" = pair ]; then
  CORE_PREV="$(cd "$BENCH_CORE_PREV" && pwd)"
  BIND_PREV="$CORE_PREV/bindings"
  [ -s "$BIND_PREV/gen/OlcFfi.swift" ] || die "no bindings in $BIND_PREV"
xcrun --sdk macosx swiftc -O -swift-version 5 -parse-as-library \
  -target arm64-apple-macos14.0 \
  -enable-upcoming-feature DisableOutwardActorInference \
  -enable-upcoming-feature GlobalActorIsolatedTypesUsability \
  -enable-upcoming-feature InferIsolatedConformances \
  -enable-upcoming-feature InferSendableFromCaptures \
  -enable-upcoming-feature NonisolatedNonsendingByDefault \
  -enable-upcoming-feature MemberImportVisibility \
  -I "$CORE_PREV/include/XrayRust" -I "$BIND_PREV/include/OlcFfiFFI" \
  -L "$CORE_PREV/lib/$DARWIN" -lghostlane_core -lresolv -lc++ \
  -framework Security -framework SystemConfiguration -framework NetworkExtension \
  "${FILES[@]}" "$BIND_PREV/gen/OlcFfi.swift" "$BIND_PREV/gen/OlcrtcError+Localized.swift" "$HERE/rust-host/main.swift" \
  -o "$WORK/rust-host-prev"
  ls -l "$WORK/rust-host-prev"
fi
ls -l "$WORK/rust-host"

# ---- the servers
PIDS=""
stop_servers() {
  local pid
  for pid in $PIDS; do kill "$pid" 2> /dev/null || true; done
  PIDS=""
}
trap stop_servers EXIT

wait_file() {
  local i
  for i in $(seq 1 100); do
    [ ! -s "$1" ] || return 0
    kill -0 "$2" 2> /dev/null || return 1
    sleep 0.1
  done
  return 1
}

xray_up() {
  local i
  for i in $(seq 1 100); do
    kill -0 "$2" 2> /dev/null || return 1
    if [ "$3" = udp ]; then
      if grep -q ' started' "$1" 2> /dev/null || [ "$i" -ge 30 ]; then
        sleep 0.3
        return 0
      fi
    elif (: < "/dev/tcp/$4/$5") 2> /dev/null; then
      return 0
    fi
    sleep 0.1
  done
  return 1
}

free_port() { "$PY" -I "$HOST/local_servers.py" free-port; }

mkdir -p "$WORK/certs" "$WORK/lines" "$WORK/runs"
names="$("$PY" -I "$HOST/lines.py" names "$REFS" "$LINES_DIR")" || die "no server names"
printf '%s\n' "[req]" "distinguished_name = dn" "x509_extensions = san" "prompt = no" \
  "[dn]" "CN = bench-ios" \
  "[san]" "subjectAltName = $names" "basicConstraints = critical,CA:FALSE" \
  "keyUsage = critical,digitalSignature,keyEncipherment" "extendedKeyUsage = serverAuth" > "$WORK/certs/openssl.cnf"
openssl req -x509 -newkey rsa:2048 -nodes -days 2 -config "$WORK/certs/openssl.cnf" \
  -keyout "$WORK/certs/key.pem" -out "$WORK/certs/cert.pem" 2> /dev/null || die "no certificate"

"$PY" -I "$HERE/page.py" "$WORK/page.port" 2> "$WORK/page.log" &
PAGE_PID=$!
PIDS="$PIDS $!"
wait_file "$WORK/page.port" "$!" || die "the page did not listen: $(cat "$WORK/page.log")"
"$PY" -I "$HOST/local_servers.py" target "$WORK/target.port" "$WORK/certs/cert.pem" "$WORK/certs/key.pem" 2> "$WORK/target.log" &
PIDS="$PIDS $!"
wait_file "$WORK/target.port" "$!" || die "the Reality target did not listen: $(cat "$WORK/target.log")"
PAGE="$(cat "$WORK/page.port")"
TARGET="$(cat "$WORK/target.port")"
ADDRESS="$("$WORK/rust-host" pinned-address)"
read -r PRIVATE PUBLIC < <("$WORK/rust-host" x25519)
read -r _ WRONG < <("$WORK/rust-host" x25519)
echo "servers on $ADDRESS: page $PAGE, Reality target $TARGET, Xray $XRAY_VERSION"

for line in $LINES; do
  dir="$WORK/lines/$line"
  mkdir -p "$dir"
  socks="$(free_port)"
  port="$(free_port)"
  network="$("$PY" -I "$HOST/lines.py" line "$line" "$REFS" "$LINES_DIR" "$dir" "$ADDRESS" "$socks" "$port" "$TARGET" "$PAGE" \
    "$WORK/certs/cert.pem" "$WORK/certs/key.pem" "$PRIVATE" "$PUBLIC" "$WRONG")" || die "no configs for the line $line"
  "$XRAY/$XRAY_VERSION/xray" run -c "$dir/$line.server.json" > "$dir/xray.log" 2>&1 < /dev/null &
  pid=$!
  PIDS="$PIDS $pid"
  echo "$pid" > "$dir/xray.pid"
  xray_up "$dir/xray.log" "$pid" "$network" "$ADDRESS" "$port" || { tail -n 30 "$dir/xray.log"; die "the server for $line did not listen on $network $ADDRESS:$port"; }
  echo "line $line: server on $network $ADDRESS:$port"
done

# ---- the proof that GHOSTLANE_RUNTIME_PROFILE=phone is in force: the worker
# count each way, read from the core's own account after a start. If the two
# do not differ the phone column would be the desktop's: stop, publish nothing.
probe_line="${LINES%% *}"
probe_cfg="$WORK/runs/profile-probe.json"
"$PY" -I "$HOST/lines.py" socks "$WORK/lines/$probe_line/$probe_line.client.json" "$probe_cfg" "$(free_port)"
workers_of() {
  printf 'stats\nquit\n' | env "$@" "$WORK/rust-host" serve "$probe_cfg" |
    "$PY" -I -c 'import json, sys
for line in sys.stdin:
    if line.startswith("stats "):
        print((json.loads(line[6:]).get("core") or {}).get("rt", {}).get("workers", "?"))
        break'
}
W_HOST="$(workers_of -u GHOSTLANE_RUNTIME_PROFILE)"
W_PHONE="$(workers_of GHOSTLANE_RUNTIME_PROFILE=phone)"
echo "runtime workers: default $W_HOST, GHOSTLANE_RUNTIME_PROFILE=phone $W_PHONE"
printf '{"workers_default":"%s","workers_phone":"%s"}\n' "$W_HOST" "$W_PHONE" > "$WORK/profile-proof.json"
[ "$W_HOST" != "$W_PHONE" ] || die "GHOSTLANE_RUNTIME_PROFILE=phone changed nothing: $W_HOST workers both ways; the phone column is not published"

# ---- the runs
RESULTS="$WORK/results.jsonl"
: > "$RESULTS"
failed=0
CORES="${BENCH_CORES:-rust rust-phone go}"
SEQ_KIND="${SEQ_KIND:-seq}"
SUFFIX="${BENCH_LABEL_SUFFIX:-}"
EVID="$WORK/evidence"
mkdir -p "$EVID"

# One run of one core: measure.py starts the host, drives it and appends a line.
run_core() { # core line kind repeat
  local core="$1" line="$2" kind="$3" rep="$4" port cfg engine client
  client="$WORK/lines/$line/$line.client.json"
  if [ "$MODE" = full ]; then if [ "$line" = xhttp ]; then export BENCH_VMMAP=1; else export BENCH_VMMAP=0; fi; fi
  if [ "$line" = xhttp ]; then export BENCH_VMMAP_MID_S=5; else export BENCH_VMMAP_MID_S=0.3; fi
  port="$(free_port)"
  cfg="$WORK/runs/$core-$line-$kind-$rep.json"
  if [ "$core" = go ]; then
    engine="$("$PY" -I "$HERE/go_config.py" "$line" "$client" "$cfg" "$port")"
    set -- "$GOHOST" "$engine" "$cfg"
  else
    "$PY" -I "$HOST/lines.py" socks "$client" "$cfg" "$port"
    case "$core" in
      *-nocap)
        # The same config without the cap on one POST: the transport's default applies.
        "$PY" -I -c 'import json, sys
def strip(x):
    if isinstance(x, dict):
        x.pop("scMaxEachPostBytes", None)
        for v in x.values():
            strip(v)
    elif isinstance(x, list):
        for v in x:
            strip(v)
c = json.load(open(sys.argv[1]))
strip(c)
json.dump(c, open(sys.argv[1], "w"))' "$cfg"
        ;;
    esac
    if [ "$core" = rust-nonano ]; then
      set -- env -u GHOSTLANE_RUNTIME_PROFILE MallocNanoZone=0 "$WORK/rust-host" serve "$cfg"
    elif [ "$core" = rust-nolargecache ]; then
      set -- env -u GHOSTLANE_RUNTIME_PROFILE MallocLargeCache=0 "$WORK/rust-host" serve "$cfg"
    elif [ "$core" = rust-phone ] || [ "$core" = rust-phone-nocap ]; then
      set -- env GHOSTLANE_RUNTIME_PROFILE=phone "$WORK/rust-host" serve "$cfg"
    elif [ "$core" = rust-prev ]; then
      set -- env -u GHOSTLANE_RUNTIME_PROFILE "$WORK/rust-host-prev" serve "$cfg"
    else
      set -- env -u GHOSTLANE_RUNTIME_PROFILE "$WORK/rust-host" serve "$cfg"
    fi
  fi
  "$PY" -I "$HERE/measure.py" --core "$core" --line "$line" --kind "$kind" --repeat "$rep" \
    --socks-port "$port" --label "$core$SUFFIX" --out "$RESULTS" --xray-pid "$(cat "$WORK/lines/$line/xray.pid")" --page-pid "$PAGE_PID" \
    --evidence-dir "$EVID" -- "$@" || failed=1
}

# The three cores take turns first, rotated by the repeat and the line.
order_of() { # n -> the cores, rotated n places
  local n="$1" i=0 count out=""
  local -a arr
  # shellcheck disable=SC2206
  arr=($CORES)
  count=${#arr[@]}
  while [ "$i" -lt "$count" ]; do
    out="$out ${arr[$(((i + n) % count))]}"
    i=$((i + 1))
  done
  echo "$out"
}

li=0
for line in $LINES; do
  li=$((li + 1))
  # Starts: a start and a stop, STARTS times per core, interleaved.
  r=1
  while [ "$r" -le "$STARTS" ]; do
    # shellcheck disable=SC2046
    for core in $(order_of $((r + li))); do run_core "$core" "$line" start "$r"; done
    r=$((r + 1))
  done
  # The sequence (rest, 512 down, 512 up, 8 x 64 down, 8 x 64 up) REPEATS times per core.
  r=1
  while [ "$r" -le "$REPEATS" ]; do
    # shellcheck disable=SC2046
    for core in $(order_of $((r + li))); do run_core "$core" "$line" "$SEQ_KIND" "$r"; done
    r=$((r + 1))
  done
  if [ "${BENCH_VARIANTS:-}" = 1 ] && [ "$line" = xhttp ]; then
    for core in rust-nonano rust-nolargecache; do run_core "$core" "$line" seq 1; done
  fi
  # The evidence for the Reality upload: 8 x 64 MiB up over and over, with sample and per-thread CPU.
  if [ "$EVIDENCE" = 1 ] && [ "$line" = reality ]; then
    # shellcheck disable=SC2086
    for core in $CORES; do run_core "$core" "$line" pupx 1; done
  fi
done
stop_servers
[ -s "$RESULTS" ] || die "no result"
echo "results: $(wc -l < "$RESULTS" | tr -d ' ') runs in $RESULTS, $("$PY" -I -c 'import json, sys; print(sum(1 for l in open(sys.argv[1]) if not json.loads(l)["ok"]))' "$RESULTS") not ok"
exit "$failed"
