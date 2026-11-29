#!/bin/bash
# Proves the gate runner's sandbox on this host: run as root after install.sh
# and after any change to the unit, the scripts or the guard. It stops the
# runner (never under a job), runs probe.sh in the runner's own unit settings,
# once where a job runs and once one layer out, proves the runner will not
# start without the guard, and starts the runner again if it was running.
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "run as root" >&2; exit 1; }
base=/var/lib/glgate
unit=/etc/systemd/system/glgate-runner.service
probe=/etc/systemd/system/glgate-probe.service

if pgrep -u glgate -x Runner.Worker >/dev/null 2>&1; then
  echo "a job is running on the runner; check again when it is done" >&2
  exit 1
fi
was=inactive
if systemctl is-active --quiet glgate-runner.service; then was=active; systemctl stop glgate-runner.service; fi
cleanup() {
  rm -f "${probe}"; systemctl daemon-reload
  nft list table inet glgate_guard >/dev/null 2>&1 || systemctl restart glgate-guard.service
  systemctl reset-failed glgate-probe.service glgate-fresh.service 2>/dev/null || true
  if [ "${was}" = active ]; then systemctl start glgate-runner.service; fi
}
trap cleanup EXIT

bad=0
# run <what> <ExecStart>: the runner's unit with another command in it.
run() {
  sed -e "s#^ExecStart=.*#ExecStart=$2#" -e 's#^Type=exec#Type=oneshot#' -e 's#^Restart=.*#Restart=no#' \
      -e '/^RestartSec=\|^RestartSteps=\|^RestartMaxDelaySec=\|^WantedBy=\|^\[Install\]/d' "${unit}" > "${probe}"
  systemctl daemon-reload
  sleep 1
  local since; since="$(date '+%Y-%m-%d %H:%M:%S')"
  local rc=0; systemctl start glgate-probe.service 2>/dev/null || rc=$?
  echo "== $1"
  journalctl -u glgate-probe.service --since "${since}" --no-pager -o cat | grep -E '^(ok|WRONG|id |/: |glgate: )' || true
  return "${rc}"
}

run "where a job runs" "${base}/sbin/outer.sh ${base}/sbin/probe.sh" || bad=1
run "one layer out, in the host's network namespace" "${base}/sbin/probe.sh" || bad=1

echo "== without the guard"
systemctl stop glgate-guard.service
nft list table inet glgate_guard >/dev/null 2>&1 && { echo "WRONG the guard table is still there after its unit stopped"; bad=1; }
# The work volume's unit refuses first; outer.sh would refuse next.
nft delete table inet glgate_guard 2>/dev/null || true
if "${base}/sbin/fresh.sh" >/dev/null 2>&1; then echo "WRONG the work volume was made without the guard"; bad=1; else echo "ok    no work volume without the guard, so no runner"; fi
systemctl start glgate-guard.service
nft list table inet glgate_guard >/dev/null 2>&1 && echo "ok    the guard is loaded again" || { echo "WRONG the guard did not load"; bad=1; }

[ "${bad}" = 0 ] && echo "the sandbox holds" || echo "THE SANDBOX DOES NOT HOLD: see the WRONG lines"
exit "${bad}"
