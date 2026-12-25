#!/usr/bin/env bash
# run.sh <out-dir>
#
# The whole benchmark on a GitHub runner (never on a machine you care about:
# it adds an address to lo, raises two sysctls and makes cgroups). Reads
#   OLD_TAG (default v1.0.472), NEW_TAG (empty = the newest release),
#   REPEATS (5), IDLE_SECONDS (20), GIB (1), STREAMS (8), PHASE_TIMEOUT (150),
#   LINES (reality,hysteria2,xhttp), CLIENT_CPUS (auto), SERVER_CPUS (auto),
#   GEN_CPUS (auto: chosen from the CPU topology, see bench.py), GH_TOKEN (optional, for the releases API).
# Writes <out-dir>/bench-results.json and bench-results.md, and the logs in
# <out-dir>/logs.
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
out="${1:?usage: run.sh <out-dir>}"
mkdir -p "$out/logs"
out="$(cd "$out" && pwd)"
work="$out/work"
OLD_TAG="${OLD_TAG:-v1.0.472}"; NEW_TAG="${NEW_TAG:-}"
REPEATS="${REPEATS:-5}"; IDLE_SECONDS="${IDLE_SECONDS:-20}"; GIB="${GIB:-1}"; STREAMS="${STREAMS:-8}"
PHASE_TIMEOUT="${PHASE_TIMEOUT:-150}"; START_TIMEOUT="${START_TIMEOUT:-90}"; LINES="${LINES:-reality,hysteria2,xhttp}"
CLIENT_CPUS="${CLIENT_CPUS:-auto}"; SERVER_CPUS="${SERVER_CPUS:-auto}"; GEN_CPUS="${GEN_CPUS:-auto}"
CLIENTS="${CLIENTS:-old,new,candidate}"; PHASES="${PHASES:-down1,up1,down8,up8}"; EVIDENCE="${EVIDENCE:-0}"
STOCK="${STOCK:-}"; SMOKE="${SMOKE:-}"; SIZE_BYTES="${SIZE_BYTES:-0}"
CANDIDATE_DIR="${CANDIDATE_DIR:-}"; CANDIDATE_ENGINE_SYMBOLS="${CANDIDATE_ENGINE_SYMBOLS:-}"
if [ "$SMOKE" = "true" ]; then REPEATS=1; IDLE_SECONDS=3; SIZE_BYTES=16777216; PHASES=down1,up1; fi
sudo=()
[ "$(id -u)" -eq 0 ] || sudo=(sudo -n -E)

echo "::group::fetch"
bash "$here/fetch.sh" "$work" "$OLD_TAG" "$NEW_TAG"
echo "::endgroup::"
# shellcheck disable=SC1091
. "$work/tags.env"

if [ "$STOCK" = "true" ]; then
  echo "::group::stock engines"
  python3 -I "$here/stock.py" fetch "$work/stock"
  echo "::endgroup::"
fi
echo "::group::which core is which"
inv_dirs=("$work/old" "$work/new")
if [ -n "$CANDIDATE_DIR" ]; then
  mkdir -p "$work/candidate"
  cp -a "$CANDIDATE_DIR"/. "$work/candidate"/
  inv_dirs+=("$work/candidate")
fi
python3 -I "$here/bench.py" inventory "${inv_dirs[@]}" > "$out/inventory-raw.json"
echo "::endgroup::"
python3 -I "$here/sizes.py" "$OLD_TAG" "$NEW_TAG" "$out/sizes.json"

echo "::group::host"
"${sudo[@]}" ip addr add 198.51.100.7/32 dev lo 2> /dev/null || true
"${sudo[@]}" sysctl -w net.core.rmem_max=7500000 net.core.wmem_max=7500000 > /dev/null
nproc; lscpu | sed -n '1,20p'
for c in /sys/devices/system/cpu/cpu[0-9]*; do echo "$(basename "$c") siblings: $(cat "$c/topology/thread_siblings_list" 2> /dev/null)"; done
mount | grep cgroup || true
echo "::endgroup::"

cmd=("${sudo[@]}" python3 -I "$here/bench.py" run --work "$work/run" --logs "$out/logs" --out "$out/raw-runs.json"
  --old "$work/old" --new "$work/new" --xray "$XRAY_BIN" --hysteria "$HYSTERIA_BIN"
  --repeats "$REPEATS" --idle "$IDLE_SECONDS" --gib "$GIB" --streams "$STREAMS" --phase-timeout "$PHASE_TIMEOUT" --start-timeout "$START_TIMEOUT"
  --clients "$CLIENTS" --phases "$PHASES" --evidence "$EVIDENCE" --evidence-dir "$out/evidence"
  --size-bytes "$SIZE_BYTES" --lines "$LINES" --client-cpus "$CLIENT_CPUS" --server-cpus-a "$SERVER_CPUS" --server-cpus-b "$SERVER_CPUS" --gen-cpus "$GEN_CPUS")
[ "$STOCK" != "true" ] || cmd+=(--stock-dir "$work/stock" --private 1)
if [ -n "$CANDIDATE_DIR" ]; then
  cmd+=(--candidate "$work/candidate")
  [ -z "$CANDIDATE_ENGINE_SYMBOLS" ] || cmd+=(--candidate-engine "$CANDIDATE_ENGINE_SYMBOLS")
fi
mkdir -p "$out/evidence"
status=0
"${cmd[@]}" || status=$?
[ -f "$out/raw-runs.json" ] || { echo "::error::the driver wrote no results"; exit 1; }

python3 -I - "$out" "$OLD_TAG" "$NEW_TAG" "$XRAY_VERSION" "$HYSTERIA_TAG" "$REPEATS" "$IDLE_SECONDS" "$GIB" "$STREAMS" "$PHASE_TIMEOUT" \
  "$CLIENT_CPUS" "$SERVER_CPUS" "$GEN_CPUS" "$LINES" "${cmd[*]}" "$PHASES" "${CANDIDATE_REF:-}" "${CANDIDATE_COMMIT:-}" "${CANDIDATE_CORE:-}" <<'PY'
import json, os, platform, re, sys
(out, old_tag, new_tag, xray_v, hy_tag, repeats, idle, gib, streams, pto, ccpu, scpu, gcpu, lines, cmd, phases, cand_ref, cand_commit, cand_core) = sys.argv[1:20]
raw = json.load(open(out + "/raw-runs.json"))
inv_raw = json.load(open(out + "/inventory-raw.json"))
inv = {}
for d, rows in inv_raw.items():
    inv[d.rstrip("/").rsplit("/", 1)[1]] = rows
cpu = [l.split(":", 1)[1].strip() for l in open("/proc/cpuinfo") if l.startswith("model name")]
mem = [l for l in open("/proc/meminfo") if l.startswith("MemTotal")][0].split()[1]
osr = dict(l.strip().split("=", 1) for l in open("/etc/os-release") if "=" in l)
sib = []
for i in range(os.cpu_count()):
    try:
        sib.append("cpu%d:%s" % (i, open("/sys/devices/system/cpu/cpu%d/topology/thread_siblings_list" % i).read().strip()))
    except OSError:
        pass
env = {"runner_image": "%s %s (image %s %s)" % (osr.get("NAME", "").strip('"'), osr.get("VERSION", "").strip('"'),
                                               os.environ.get("ImageOS", "?"), os.environ.get("ImageVersion", "?")),
       "cpu_model": cpu[0] if cpu else "?", "vcpus": os.cpu_count(), "kernel": platform.release(),
       "memory": "%d MiB" % (int(mem) // 1024), "thread_siblings": " ".join(sib),
       "cgroup": "v2, memory.peak " + ("available" if any(r.get("peak_cgroup_kib") for r in raw["runs"]) else "not available")}
par = {"old_tag": old_tag, "new_tag": new_tag, "xray_version": xray_v, "hysteria_tag": hy_tag, "repeats": repeats, "idle": idle,
       "gib": gib, "streams": streams, "phase_timeout": pto, "client_cpus": raw["meta"]["layout"]["client"], "server_cpus": raw["meta"]["layout"]["servers"], "gen_cpus": raw["meta"]["layout"]["gen"],
       "lines": lines.split(","), "phases": phases.split(","), "candidate_ref": cand_ref, "candidate_commit": cand_commit, "candidate_core": cand_core}
si = out + "/work/stock/stock-info.json"
json.dump({"params": par, "environment": env, "meta": raw["meta"], "runs": raw["runs"], "inventory": inv,
           "sizes": json.load(open(out + "/sizes.json")), "commands": cmd,
           "stock_info": json.load(open(si)) if os.path.exists(si) else None}, open(out + "/bench-results.json", "w"), indent=1)
PY
python3 -I "$here/report.py" "$out/bench-results.json" "$out/bench-results.md"
if [ "$STOCK" != "true" ]; then
  [ ! -f "$out/bench-evidence.md" ] || echo "evidence: $out/bench-evidence.md ($(wc -c < "$out/bench-evidence.md") bytes)"
  cat "$out/bench-results.md"
fi
failed="$(python3 -I -c "import json,sys; print(sum(1 for r in json.load(open(sys.argv[1]))['runs'] if r['error']))" "$out/bench-results.json")"
echo "runs failed: $failed (driver status $status)"
[ "$status" -eq 0 ] || exit "$status"
[ "$failed" -eq 0 ] || [ "$STOCK" = "true" ] || { echo "::error::$failed runs failed"; exit 1; }
