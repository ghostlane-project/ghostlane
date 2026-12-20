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
# Per line and repeat the cores take turns first. Runs, one process each:
# seq (rest 20 s, 512 MiB down, 512 MiB up, 8 x 64 MiB down, 8 x 64 MiB up in
# one process), then down, up, pdown and pup in a fresh process each, which
# gives a peak that no other phase has touched.
#
# quick: the line `reality`, one repeat, seq only, 16 MiB transfers, 3 s of rest.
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
    LINES="reality"
    REPEATS=1
    KINDS="seq"
    export BENCH_DOWN_MIB=16 BENCH_UP_MIB=16 BENCH_PAR_MIB=4 BENCH_IDLE_S=3
    ;;
  full)
    LINES="reality hysteria2 xhttp"
    REPEATS=3
    KINDS="seq down up pdown pup"
    ;;
  *) die "mode quick or full, not $MODE" ;;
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
  xray_up "$dir/xray.log" "$pid" "$network" "$ADDRESS" "$port" || { tail -n 30 "$dir/xray.log"; die "the server for $line did not listen on $network $ADDRESS:$port"; }
  echo "line $line: server on $network $ADDRESS:$port"
done

# ---- the runs
RESULTS="$WORK/results.jsonl"
: > "$RESULTS"
failed=0
r=1
while [ "$r" -le "$REPEATS" ]; do
  li=0
  for line in $LINES; do
    li=$((li + 1))
    client="$WORK/lines/$line/$line.client.json"
    if [ $(((r + li) % 2)) -eq 0 ]; then order="rust go"; else order="go rust"; fi
    for kind in $KINDS; do
      for core in $order; do
        port="$(free_port)"
        cfg="$WORK/runs/$core-$line-$kind-$r.json"
        if [ "$core" = rust ]; then
          "$PY" -I "$HOST/lines.py" socks "$client" "$cfg" "$port"
          cmd=("$WORK/rust-host" serve "$cfg")
        else
          engine="$("$PY" -I "$HERE/go_config.py" "$line" "$client" "$cfg" "$port")"
          cmd=("$GOHOST" "$engine" "$cfg")
        fi
        "$PY" -I "$HERE/measure.py" --core "$core" --line "$line" --kind "$kind" --repeat "$r" \
          --socks-port "$port" --out "$RESULTS" -- "${cmd[@]}" || failed=1
      done
    done
  done
  r=$((r + 1))
done
stop_servers
[ -s "$RESULTS" ] || die "no result"
echo "results: $(wc -l < "$RESULTS" | tr -d ' ') runs in $RESULTS, $("$PY" -I -c 'import json, sys; print(sum(1 for l in open(sys.argv[1]) if not json.loads(l)["ok"]))' "$RESULTS") not ok"
exit "$failed"
