#!/usr/bin/env bash
# desktop-check-os: linux
# The app's leak check: the Linux tunnel as the app makes it
# (LinuxTunLeakTest runs its controller and engine), on the machine itself
# with the real systemd-resolved, asked as a user, as root, from a container
# and by two browsers, and judged from a capture of the way out
# (scripts/leak-checks/). It takes the machine's network, so it runs only
# where GHOSTLANE_LEAKS=1 says so (.github/workflows/linux-leaks.yml).
#
# GHOSTLANE_LEAKS_WITHOUT_GUARD=1 takes the app's nft table out from outside
# and lets root past the tunnel, after it is up: the check must then fail.
#
# Needs GHOSTLANE_ENGINE, GHOSTLANE_LEAKS_HEV, Java 21 and the Android SDK for
# Gradle, Docker, google-chrome, firefox, passwordless sudo.
set -euo pipefail
if [ "${GHOSTLANE_LEAKS:-}" != 1 ]; then
  echo "linux-leaks: not asked to run here (.github/workflows/linux-leaks.yml runs it)"
  exit 0
fi
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
engine="${GHOSTLANE_ENGINE:?the program to check: GHOSTLANE_ENGINE}"
hev="${GHOSTLANE_LEAKS_HEV:?hev-socks5-tunnel: GHOSTLANE_LEAKS_HEV}"

# Run as the user, for Gradle; the network's parts go through one root shell
# that reads this same file.
if [ "${1:-}" != as-root ]; then
  class=org.olcbox.app.vpn.desktop.LinuxTunLeakTest
  # built while the network is as it was
  (cd "$root" && ./gradlew :sharedUI:jvmTest --no-daemon --tests "$class") > /tmp/gl-lk-warmup.log 2>&1 ||
    { tail -c 2000 /tmp/gl-lk-warmup.log; echo "::error::the test did not build"; exit 1; }
  work="$(mktemp -d /tmp/gl-lk.XXXXXX)"
  chmod 0777 "$work"
  sudo -E bash "${BASH_SOURCE[0]}" as-root "$work" &
  side=$!
  for _ in $(seq 1200); do
    [ -f "$work/world.ready" ] && break
    kill -0 "$side" 2> /dev/null || exit 1
    sleep 0.5
  done
  [ -f "$work/world.ready" ] || { echo "::error::the far side did not come up"; exit 1; }
  app="$(mktemp -d /tmp/gl-l2.XXXXXX)"
  set +e
  (cd "$root" && LINUX_LEAKS_WORK="$work" LINUX_LEAKS_APP_DATA="$app" OLCBOX_LINUX_PRIVILEGE=sudo \
    GHOSTLANE_ENGINE_BINARY="$engine" LINUX_LEAKS_HEV="$hev" \
    ./gradlew :sharedUI:jvmTest --rerun --offline --no-daemon --tests "$class" --info) > "$work/gradle.log" 2>&1
  test_status=$?
  : > "$work/test.done"
  wait "$side"
  side_status=$?
  set -e
  [ "$test_status" -eq 0 ] || tail -c 4000 "$work/gradle.log"
  if [ "$side_status" -ne 0 ]; then
    echo "::group::what the app said"
    # what a test prints stands four spaces in
    grep -E '^    [^ ]' "$work/gradle.log" | tail -n 200 | cut -c1-400
    echo "::endgroup::"
  fi
  sudo rm -rf "$work" "$app"
  [ "$test_status" -eq 0 ] && [ "$side_status" -eq 0 ]
  exit
fi

WORK="$2"
WORLD_LIMIT=240
# shellcheck source=../leak-checks/linux-world.sh
. "$root/scripts/leak-checks/linux-world.sh"
cleanup() {
  set +e
  : > "$WORK/abort"
  tunnel_down
  world_down
}
# The app takes its tunnel away itself; this is for a run that was cut short.
tunnel_down() {
  local ip
  [ -f "$WORK/test.done" ] || sleep 5
  pkill -9 -x hev
  nft delete table inet ghostlane_app
  for ip in "ip -4" "ip -6"; do
    while $ip rule del pref 10; do :; done
    while $ip rule del pref 20; do :; done
    $ip route flush table 51820
  done
  ip link del ghostlane-ks0
} > /dev/null 2>&1
trap cleanup EXIT
trap 'exit 1' INT TERM
XRAY="$(world_fetch_xray "$WORK")"
world_up
printf '%s\n%s\n' "$LINK1" "$LINK2" > "$WORK/links"
capture_start
ask_moment ctl
: > "$WORK/world.ready"

# The test says "<step>.ready" when it stands there, and goes on at "<step>.go".
at() { # step
  for _ in $(seq 600); do
    [ -f "$WORK/$1.ready" ] && return 0
    [ -f "$WORK/test.done" ] && lk_die "the test ended before $1"
    sleep 0.5
  done
  lk_die "the test never reached $1"
}
go() { : > "$WORK/$1.go"; }

at up
if [ "${GHOSTLANE_LEAKS_WITHOUT_GUARD:-}" = 1 ]; then
  lk_say "the guard is taken out: this run must fail"
  nft delete table inet ghostlane_app
  ip rule add uidrange 0-0 lookup main priority 5
fi
ask_moment up
go up
ask_moment switch
at switched
docker run --rm python:3-slim sleep 100000
ask_moment switched
pkill -9 -x ghostlane-engin || lk_die "no engine to kill"
ask_moment engine-killed
# root runs its own copy, named hev
pkill -9 -x hev || lk_die "no hev to kill"
go switched
at held
ask_moment held
world_names_forget
sleep 5
go held
at released
ask_moment after
go released
ip rule del priority 5 2> /dev/null || true
judge "up switch switched engine-killed held" "" ""
