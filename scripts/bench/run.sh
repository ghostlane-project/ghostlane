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
sudo=()
[ "$(id -u)" -eq 0 ] || sudo=(sudo -n -E)

echo "::group::fetch"
bash "$here/fetch.sh" "$work" "$OLD_TAG" "$NEW_TAG"
echo "::endgroup::"
# shellcheck disable=SC1091
. "$work/tags.env"

echo "::group::which core is which"
python3 -I "$here/bench.py" inventory "$work/old" "$work/new" > "$out/inventory-raw.json"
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
  --lines "$LINES" --client-cpus "$CLIENT_CPUS" --server-cpus-a "$SERVER_CPUS" --server-cpus-b "$SERVER_CPUS" --gen-cpus "$GEN_CPUS")
status=0
"${cmd[@]}" || status=$?
[ -f "$out/raw-runs.json" ] || { echo "::error::the driver wrote no results"; exit 1; }

python3 -I - "$out" "$OLD_TAG" "$NEW_TAG" "$XRAY_VERSION" "$HYSTERIA_TAG" "$REPEATS" "$IDLE_SECONDS" "$GIB" "$STREAMS" "$PHASE_TIMEOUT" \
  "$CLIENT_CPUS" "$SERVER_CPUS" "$GEN_CPUS" "$LINES" "${cmd[*]}" <<'PY'
import json, os, platform, re, sys
(out, old_tag, new_tag, xray_v, hy_tag, repeats, idle, gib, streams, pto, ccpu, scpu, gcpu, lines, cmd) = sys.argv[1:16]
raw = json.load(open(out + "/raw-runs.json"))
inv_raw = json.load(open(out + "/inventory-raw.json"))
inv = {}
for d, rows in inv_raw.items():
    inv["old" if d.rstrip("/").endswith("/old") else "new"] = rows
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
       "lines": lines.split(",")}
json.dump({"params": par, "environment": env, "meta": raw["meta"], "runs": raw["runs"], "inventory": inv,
           "sizes": json.load(open(out + "/sizes.json")), "commands": cmd}, open(out + "/bench-results.json", "w"), indent=1)
PY
python3 -I "$here/report.py" "$out/bench-results.json" "$out/bench-results.md"
cat "$out/bench-results.md"
failed="$(python3 -I -c "import json,sys; print(sum(1 for r in json.load(open(sys.argv[1]))['runs'] if r['error']))" "$out/bench-results.json")"
echo "runs failed: $failed (driver status $status)"
[ "$status" -eq 0 ] || exit "$status"
[ "$failed" -eq 0 ] || { echo "::error::$failed runs failed"; exit 1; }
