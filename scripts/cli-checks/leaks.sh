#!/usr/bin/env bash
# The console's leak check: installed from its package as a person installs
# it, with systemd and the real systemd-resolved, asked as a user, as root,
# from a container and by two browsers, and judged from a capture of the way
# out (scripts/leak-checks/). It takes the machine's network, so it runs only
# where GHOSTLANE_LEAKS=1 says so (.github/workflows/linux-leaks.yml).
#
# GHOSTLANE_LEAKS_WITHOUT_GUARD=1 takes the program's nft tables out from
# outside, after the connect: the check must then fail.
#
# Needs GHOSTLANE_LEAKS_DEB (the package), Docker, google-chrome, firefox.
set -euo pipefail
if [ "${GHOSTLANE_LEAKS:-}" != 1 ]; then
  echo "leaks.sh: not asked to run here (.github/workflows/linux-leaks.yml runs it)"
  exit 0
fi
[ "$(id -u)" -eq 0 ] || exec sudo -E bash "${BASH_SOURCE[0]}"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
deb="${GHOSTLANE_LEAKS_DEB:?the package to check: GHOSTLANE_LEAKS_DEB}"
# shellcheck source=../leak-checks/linux-world.sh
. "$root/scripts/leak-checks/linux-world.sh"
WORK="$(mktemp -d /tmp/gl-lk.XXXXXX)"
installed=0
cleanup() {
  set +e
  if [ "$installed" = 1 ]; then
    journalctl -u ghostlane --no-pager -n 120
    timeout 60 ghostlane disconnect
    timeout 60 dpkg --purge ghostlane-cli > /dev/null
  fi
  world_down
  rm -rf "$WORK"
}
trap cleanup EXIT
trap 'exit 1' INT TERM
XRAY="$(world_fetch_xray "$WORK")"
world_up

dpkg -i "$deb" || lk_die "the package did not install"
installed=1
systemctl is-active --quiet ghostlane || lk_die "the service does not run after the install"
for link in "$LINK1" "$LINK2"; do
  printf '%s\n' "$link" | ghostlane add - || lk_die "the line was not added"
done

capture_start
EXTRA_KINDS=,bound-udp,bound-tcp
ask_moment ctl

status_is_up() {
  ghostlane status --json | python3 -I -c '
import json, sys
s = json.load(sys.stdin)
s = s.get("status", s)
sys.exit(0 if s.get("state") == "up" and not s.get("names_outside") else 1)'
}
wait_up() {
  for _ in $(seq 400); do
    status_is_up && return 0
    sleep 1
  done
  ghostlane status
  lk_die "no line came up with names going into the tunnel: $1"
}

ghostlane connect 1 --tun --kill-switch &
connect=$!
ask_moment connecting
wait "$connect" || lk_die "connect did not end with 0 (4: up, names go outside)"
wait_up "the first connect"
if [ "${GHOSTLANE_LEAKS_WITHOUT_GUARD:-}" = 1 ]; then
  lk_say "the guard is taken out: this run must fail"
  nft delete table inet ghostlane_tun
  nft delete table inet ghostlane_ks
fi
ask_moment up

ghostlane connect 2 --tun --kill-switch &
connect=$!
ask_moment switch
wait "$connect" || lk_die "the change of server did not come up"
wait_up "the second server"

pkill -9 -x ghostlane-engin || lk_die "no engine to kill"
ask_moment engine-killed
# three probes, 30 s apart, before the daemon gives the dead core up
sleep 100
wait_up "after the engine was killed"
pkill -9 -x ghostlane-hev || lk_die "no hev to kill"
ask_moment hev-killed
sleep 40
wait_up "after hev was killed"

world_server_down
# three probes, 30 s apart, then the daemon gives the line up
sleep 100
ask_moment server-down
world_server_up
wait_up "the server is back: the daemon reconnects by itself"
ask_moment reconnected

# a system resolver asks an unanswered name again for a while
sleep 15
released
ghostlane disconnect || lk_die "disconnect failed"
sleep 3
ask_moment after

# A connection opened before the tunnel keeps its path: the rule that keeps a
# server's own services answering holds by the source address.
python3 -I - "$WORK/known.json" <<'PY'
import json, sys
moments = "up switch engine-killed hev-killed server-down reconnected".split()
json.dump([{"kind": "old-connection", "moment": m,
            "why": "a connection opened before the tunnel keeps its path"} for m in moments],
          open(sys.argv[1], "w"))
PY
# What a container sends has no way while the kill switch holds: it is asked,
# and must stay silent, but it is not carried.
export THROUGH="http@user http@root http@chrome http@firefox sni@user sni@root tcp@user tcp@root"
judge "up switch engine-killed hev-killed server-down reconnected" "connecting" "$WORK/known.json"
