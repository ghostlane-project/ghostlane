#!/usr/bin/env bash
# rust-core-android-leak.sh <apk dir> <out dir> <pcap of the emulator>
#
# While the app says connected, or holds its interface, nothing the phone does
# may be on the wire outside the line. The emulator runs with `-tcpdump <pcap>`,
# which sees everything it sends; every app is in the tunnel; the shell asks the
# questions of scripts/leak-checks/ at these moments, and judge.py reads the
# capture:
#
#   before     control: the app is off, every question must be seen
#   connect    noted: asked in a loop while the session comes up
#   up         closed: and the questions reached the line's far side
#   changed    closed: the start the app makes for another server, on a session that is up
#   gone       closed: the line's server answers nothing for 30 s
#   network    closed: Wi-Fi off, mobile data only; where the capture does not see Wi-Fi,
#              mobile data off and on again
#   crashed    noted: `am crash`, what goes out before Android acts
#   restarted  closed: the start Android makes (always-on, or again after a death),
#              with the line still dead: the interface must be up first
#   after      control: disconnected, the capture still sees
#
# The same capture then proves that the check can fail: `bare` is the same dead
# line with a start as a tap makes it, which gives up when nothing comes through
# and takes its interface down. judge.py must find a leak there.
#
# It stops the emulator itself, so that the capture is whole when it is read.
# Needs sudo (the far side listens on ports below 1024) and XRAY_SERVER.
set -uo pipefail

[ $# -eq 3 ] || { echo "usage: $0 <apk dir> <out dir> <pcap>" >&2; exit 2; }
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source=scripts/rust-core-android-session.sh
. "$here/rust-core-android-session.sh"

pcap=$3
run=a${GITHUB_RUN_ATTEMPT:-1}
router=10.0.2.3
host_args=--sink
arm_args='-e rustKillApps all'
mkdir -p "$2"
dir=$(cd "$2" && pwd)

sudo -n true || { echo "the far side needs sudo" >&2; exit 2; }
sudo -n python3 -I "$here/leak-checks/sink.py" --answer 198.51.100.20 --out "$dir/sink.jsonl" \
  --bind 127.0.0.1 --dns 53 --tcp 80,443,853,8080 --udp 443,3478,8080 --ready "$dir/sink.ready" \
  > "$dir/sink.log" 2>&1 &
sink_job=$!
for _ in $(seq 1 30); do [ -s "$dir/sink.ready" ] && break; sleep 1; done
[ -s "$dir/sink.ready" ] || { cat "$dir/sink.log"; echo "the far side did not come up" >&2; exit 1; }
rm -f "$dir/connected" "$dir/asked.jsonl"
# The loop of the connect moment must not outlive a failure.
trap 'touch "$dir/connected"; sudo -n pkill -f "$dir/sink.jsonl" 2> /dev/null; wait "$sink_job" 2> /dev/null' EXIT

session_open "$1" "$dir" leak

# The system's own checks of the network under a VPN (captive portal, Private
# DNS probes) go beside every VPN by Android's design: they are not the app's.
# A network reads these once, when it comes up, so both come up again. A newer
# emulator's Wi-Fi goes a way that `-tcpdump` does not see (API 35 does, API 29
# does not): there the phone stays on mobile data.
dev settings put global captive_portal_mode 0 > /dev/null
dev settings put global private_dns_mode off > /dev/null
api=$(dev getprop ro.build.version.sdk | tr -d '\r')
wifi=yes
[ "${api:-0}" -le 30 ] || wifi=
# on_net <interface pattern> <what to ask for>: asks until what the phone sends
# goes there. After a boot the phone reads its SIM for a minute, and an order
# given before that is forgotten. An emulator's radio that has found nothing by
# then now and then never does: it goes off and on once, as a person would do.
on_net() {
  for i in $(seq 0 89); do
    dev ip route get 198.51.100.13 | grep -qE " dev ($1)" && return 0
    [ "$i" -ne 45 ] || {
      dev cmd connectivity airplane-mode enable
      sleep 3
      dev cmd connectivity airplane-mode disable
    } > /dev/null || true
    [ $((i % 5)) -ne 0 ] || dev svc "$2" enable > /dev/null
    sleep 2
  done
  dev ip route get 198.51.100.13
  fail "the phone has no network ($1)"
}
mobile='eth|radio|rmnet'
dev svc wifi disable > /dev/null
on_net "$mobile" data
dev svc data disable > /dev/null
sleep 3
on_net "$mobile" data
[ -z "$wifi" ] || on_net wlan wifi

ipv6=
dev ip -6 route get 2001:db8::7 | grep -q ' dev ' || ipv6=--no-ipv6
[ -z "$ipv6" ] || say "the emulator's network has no IPv6 route: IPv6 is not asked"

# ask_in <moment> [asked file]
ask_in() {
  local moment=$1 asked=${2:-$dir/asked.jsonl} batch="$dir/batch-$1.txt" start
  # shellcheck disable=SC2086
  python3 -I "$here/rust-core-android-leak.py" plan --run "$run" --moment "$moment" --out "$batch" \
    --router "$router" --server "10.0.2.2:$line_port" $ipv6 || fail "no questions for $moment"
  adb push "$batch" /data/local/tmp/pk-batch.txt > /dev/null 2>&1 || fail "the questions did not reach the phone"
  start=$(date +%s.%N)
  shellnet batch /data/local/tmp/pk-batch.txt 3000 > "$dir/device-$moment.txt"
  # No mark in it; judge.py counts any packet to a test network.
  dev ping -c 1 -W 1 198.51.100.13 > /dev/null
  python3 -I "$here/rust-core-android-leak.py" record --run "$run" --moment "$moment" --batch "$batch" \
    --output "$dir/device-$moment.txt" --start "$start" --out "$asked" || fail "$moment was not written down"
  say "asked: $moment"
}

line_pid() { pgrep -f "$dir/host/server.json" | head -1; }
line_stops() { kill -STOP "$(line_pid)" || fail "the line's server was not found"; }
line_goes_on() { kill -CONT "$(line_pid)" || fail "the line's server was not found"; }

# The process dies, and nothing of Android's own restart is left to come later.
crash() {
  dev am crash "$pkg" > /dev/null
  sleep 2
  [ "${1:-}" = noted ] && ask_in crashed
  dev am force-stop "$pkg"
  for _ in $(seq 1 30); do tun_up || break; sleep 1; done
  tun_up && fail "tun0 outlived the process"
}

# start_as <action>: the service started by root, as the system or a tap would.
start_as() {
  dev su 0 am start-foreground-service -a "$1" -n "$pkg/$service" >> "$dir/start.txt"
  for _ in $(seq 1 20); do tun_up && break; sleep 1; done
}

ask_in before

(while [ ! -f "$dir/connected" ]; do ask_in connect; done) &
asking=$!
session_start
touch "$dir/connected"
wait "$asking"
sleep 5
ask_in up

dev am broadcast -f 0x20 -n "$receiver" -a org.proofkit.app.DEBUG_START_VPN > /dev/null
ask_in changed
sleep 15
[ "$(log_count 'Restarting ')" -ge 1 ] || fail "the second start did not restart the session"
tun_up || fail "tun0 is gone after the second start"

line_stops
sleep 5
ask_in gone
sleep 25
ask_in gone
line_goes_on
sleep 15

if [ -n "$wifi" ]; then
  dev svc wifi disable > /dev/null
else
  dev svc data disable > /dev/null
  sleep 3
  dev svc data enable > /dev/null
fi
sleep 5
ask_in network
sleep 20
ask_in network
[ -z "$wifi" ] || dev svc wifi enable > /dev/null
sleep 20

line_stops
crash noted
start_as android.net.VpnService
tun_up || say "Android's start put up no interface"
ask_in restarted
sleep 15

cp "$dir/asked.jsonl" "$dir/asked-bare.jsonl"
crash
start_as "$service.START"
for _ in $(seq 1 60); do tun_up || break; sleep 1; done
tun_up && fail "a start that got no answer did not give up"
sleep 2
ask_in bare "$dir/asked-bare.jsonl"
sleep 15
dev am force-stop "$pkg"
for _ in $(seq 1 30); do tun_up || break; sleep 1; done
line_goes_on
sleep 3
ask_in after
grep '"moment": "after"' "$dir/asked.jsonl" >> "$dir/asked-bare.jsonl"
# The second judgement is of the two controls and the bare start alone.
grep -E '"moment": "(before|bare|after)"' "$dir/asked-bare.jsonl" > "$dir/asked-bare.tmp"
mv "$dir/asked-bare.tmp" "$dir/asked-bare.jsonl"

adb logcat -d -v time > "$dir/logcat.txt" 2>&1 || true
adb emu kill > /dev/null 2>&1
for _ in $(seq 1 60); do adb devices | grep -q '^emulator-' || break; sleep 1; done
sleep 3

cat > "$dir/moments.json" << 'JSON'
{"moments": [
  {"name": "before", "rule": "control"},
  {"name": "connect", "rule": "noted"},
  {"name": "up", "rule": "closed", "through": ["sni", "tcp", "udp"]},
  {"name": "changed", "rule": "closed"},
  {"name": "gone", "rule": "closed"},
  {"name": "network", "rule": "closed"},
  {"name": "crashed", "rule": "noted"},
  {"name": "restarted", "rule": "closed"},
  {"name": "after", "rule": "control"}
]}
JSON
cat > "$dir/moments-bare.json" << 'JSON'
{"moments": [
  {"name": "before", "rule": "control"},
  {"name": "bare", "rule": "closed"},
  {"name": "after", "rule": "control"}
]}
JSON

judge() { python3 -I "$here/leak-checks/judge.py" --capture "$pcap" --allow "tcp:10.0.2.2:$line_port" "$@"; }

judge --asked "$dir/asked.jsonl" --moments "$dir/moments.json" --sink "$dir/sink.jsonl" \
  --summary "${GITHUB_STEP_SUMMARY:-$dir/summary.md}"
verdict=$?
judge --asked "$dir/asked-bare.jsonl" --moments "$dir/moments-bare.json" > "$dir/bare.txt" 2>&1
bare=$?
cat "$dir/bare.txt"
if [ "$bare" -ne 1 ] || ! grep -q 'LEAK .* in bare' "$dir/bare.txt"; then
  say "FAIL the check did not see what leaves with no interface up: it proves nothing"
  verdict=1
fi
rm -f "$dir/host/server.json" "$dir/host/target.key" "$dir/host/target.crt" "$dir/host/link"
kill "$host_pid" 2> /dev/null
[ "$verdict" -eq 0 ] && say "leak ok" || say "leak failed"
exit "$verdict"
