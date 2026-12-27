#!/bin/bash
# run.sh <rounds>: the engine's own live check of one carrier, two commits by turns on one machine and at one hour. Prints the reports' rows only.
set -uo pipefail
export GOTOOLCHAIN=go1.26.5
src=$RUNNER_TEMP/engine
git clone -q https://github.com/ghostlane-project/olcrtc "$src"
for x in "before $BEFORE" "after $AFTER"; do
  set -- $x "$@"
  git -C "$src" worktree add -q "$RUNNER_TEMP/$1" "$2" && (cd "$RUNNER_TEMP/$1" && go build ./... && go test -count=1 -run '^$' ./internal/gate > /dev/null && go test -count=1 -tags olcrtc_lean -run '^$' ./internal/gate > /dev/null)
  shift 2
done
rows() { # <report> <name>
  python3 -I - "$1" "$2" <<'PY'
import json, sys
try: d = json.load(open(sys.argv[1]))
except Exception as e: print(sys.argv[2], "no report"); raise SystemExit
for c in d.get("cells") or []:
    m = c.get("metrics") or {}
    keep = {k: (round(v / 1e6, 1) if k.endswith("bps") else v) for k, v in m.items() if k in ("throughput_down_bps", "throughput_up_bps", "on_top_p95_ms", "connect_p95_ms", "handshake_ms", "pull_ok", "push_ok")}
    print("%-7s %-34s %-5s %5.0f s  %s  %s" % (sys.argv[2], c["id"].split("/", 2)[-1], c["status"], c.get("duration_s") or 0, " ".join("%s=%s" % x for x in sorted(keep.items())), "; ".join(f for f in (c.get("failures") or []) if "://" not in f)[:120]))
PY
}
for i in $(seq 1 "$1"); do
  for x in before after; do
    cd "$RUNNER_TEMP/$x"
    echo "== round $i, $x, $(date -u +%T)"
    go test -count=1 -tags olcrtc_lean -timeout 20m ./internal/gate -run '^TestGate$' -olcrtc.gate -olcrtc.gate-target=local -olcrtc.gate-dir=ab-mobile \
      "-olcrtc.gate-providers=$PROVIDER" "-olcrtc.gate-transports=$TRANSPORTS" > /dev/null 2>&1
    rows "$(find . -path '*ab-mobile/gate-report.json' | head -1)" "$x"
    go test -count=1 -timeout 15m ./internal/gate -run '^TestGate$' -olcrtc.gate -olcrtc.gate-target=local -olcrtc.gate-dir=ab-cli \
      "-olcrtc.gate-providers=$PROVIDER" "-olcrtc.gate-transports=$TRANSPORTS" > /dev/null 2>&1
    rows "$(find . -path '*ab-cli/gate-report.json' | head -1)" "$x"
    find . -name 'ab-*' -type d -prune -exec rm -rf {} +
  done
done
exit 0
