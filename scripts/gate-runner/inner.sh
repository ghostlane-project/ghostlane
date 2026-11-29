#!/bin/bash
# The gate runner, inner half: pid 1 of the runner's own namespaces. With no
# argument it runs the Actions listener for one job and exits, which takes
# every process of the job with it; the unit then starts a fresh one.
set -euo pipefail
base=/var/lib/glgate

for _ in $(seq 150); do
  ip -4 route show default 2>/dev/null | grep -q . && break
  sleep 0.1
done
ip -4 route show default | grep -q . || { echo "glgate: no uplink in the runner's network namespace" >&2; exit 75; }
ip link set lo up

export HOME="${base}/work/home"
export TMPDIR="${base}/work/tmp"
mkdir -p "${HOME}" "${TMPDIR}" "${base}/work/_work" "${base}/work/_diag"
export PATH=/usr/sbin:/usr/bin
export LANG=C.UTF-8
export USER=root LOGNAME=root

if [ "$#" -gt 0 ]; then
  exec "$@"
fi

# uid 0 here is the runner's own unprivileged user outside.
export RUNNER_ALLOW_RUNASROOT=1
export ACTIONS_RUNNER_HOOK_JOB_STARTED="${base}/sbin/job-started.sh"
cd "${base}/runner"
exec ./bin/Runner.Listener run --once
