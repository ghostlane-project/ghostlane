#!/bin/bash
# The Mac's leak check: while the app says connected, nothing leaves beside the
# tunnel. The app's own tunnel controller, engine start and proxy mode
# (MacLeakDriverTest) ask the checks' build of the tunnel helper, which runs
# hev and the engine; ask.py and real browsers ask their questions; tcpdump
# watches the physical interface from before the control to the end; judge.py
# decides (README.md here).
#
# The moments: ctl (no tunnel), connect (noted, asked in a loop while it
# connects), tun, pushed (the network pushes longer routes and calls a public
# range its own), switch (another line behind the same tunnel), engine (the
# engine killed), grace (hev killed, no kill switch, before the session is
# taken down), held (hev killed with the kill switch), after (control). Then
# proxy mode, with a web proxy the person had left set.
#
# Run by .github/workflows/mac-leaks.yml on a runner of its own: it takes the
# Mac's network for some minutes. It needs sudo without a password.
#   HELPER=<helper-check> HEV=<hev-socks5-tunnel> GHOSTLANE_ENGINE=<engine> \
#   GHOSTLANE_CORE_COMMIT=<pin> WORK=<dir> bash scripts/leak-checks/mac.sh
# WITHOUT_HOLD=1 switches the check's guard off, in the bridge to the helper
# and nowhere in the app: the run has to fail.
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "$here/../.." && pwd)"
helper="${HELPER:?the checks build of the tunnel helper}"
hev="${HEV:?hev-socks5-tunnel, signed under its name}"
engine="${GHOSTLANE_ENGINE:?ghostlane-engine}"
work="${WORK:?a directory of its own}"
summary="${GITHUB_STEP_SUMMARY:-/dev/null}"
hold_to="${HOLD_TO:-ftp.gnu.org:21}"
mkdir -p "$work"
work="$(cd "$work" && pwd -P)"
say() { echo "mac-leaks: $*"; }
die() { echo "mac-leaks: $*" >&2; echo "- mac-leaks: $*" >> "$summary"; exit 1; }
py() { python3 -I "$@"; }

IF=$(route -n get default | awk '/interface:/{print $2}')
GW=$(route -n get default | awk '/gateway:/{print $2}')
ME=$(ipconfig getifaddr "$IF")
ping -c 1 -t 2 "$GW" > /dev/null 2>&1 || true
GWMAC=$(arp -n "$GW" | awk '{print $4}')
[[ "$GWMAC" == *:* ]] || die "no hardware address for the gateway $GW"
SERVICE=$(networksetup -listnetworkserviceorder | awk -v dev="$IF)" '/^\([0-9]+\)/{sub(/^\([0-9]+\) /,""); name=$0} $NF==dev {print name}')
[ -n "$SERVICE" ] || die "no network service for $IF"
RUN="m$((RANDOM % 9000 + 1000))"
CANARY_PROXY=198.51.100.66
ASKED_CANARIES="8 9 10 11 12 13 14 15 66"
say "way out $IF ($SERVICE) by $GW, this Mac $ME, run $RUN"

DRIVER="" SINK="" BRIDGE="" SERVERS="" DUMP="" HOLDER="" WATCHDOG=""
routes_off() {
  sudo route -n delete -net 203.0.113.0/24 > /dev/null 2>&1 || true
  sudo route -n delete -host 172.19.0.2 > /dev/null 2>&1 || true
  sudo route -n delete -net 198.18.0.0/15 > /dev/null 2>&1 || true
  sudo ifconfig "$IF" -alias 198.51.100.200 > /dev/null 2>&1 || true
  for i in $ASKED_CANARIES; do sudo arp -d "198.51.100.$i" > /dev/null 2>&1 || true; done
}
network_back() {
  sudo pkill -9 -f "org.olcbox.app/bin/hev-socks5-tunnel" 2> /dev/null || true
  sudo pkill -9 -f "org.olcbox.app.lines/" 2> /dev/null || true
  sudo pfctl -a com.apple/100.org.olcbox.app.hold -F all > /dev/null 2>&1 || true
  printf 'remove State:/Network/Service/org.olcbox.app.tunnel/DNS\n' | sudo scutil > /dev/null 2>&1 || true
}
leave() {
  touch "$work/stop"
  routes_off
  networksetup -setwebproxystate "$SERVICE" off > /dev/null 2>&1 || true
  networksetup -setsecurewebproxystate "$SERVICE" off > /dev/null 2>&1 || true
  networksetup -setsocksfirewallproxystate "$SERVICE" off > /dev/null 2>&1 || true
  for p in $DRIVER $HOLDER $WATCHDOG; do kill "$p" 2> /dev/null || true; done
  for p in $BRIDGE $SINK $DUMP; do sudo kill "$p" 2> /dev/null || true; done
  network_back
  sudo ndp -d 2001:db8:1::1 > /dev/null 2>&1 || true
  sudo route -n delete -inet6 default 2001:db8:1::1 > /dev/null 2>&1 || true
  sudo ifconfig "$IF" inet6 2001:db8:1::2 delete > /dev/null 2>&1 || true
}
trap leave EXIT

# Built before anything of the network changes.
(cd "$root" && ./gradlew --no-daemon :sharedUI:jvmTestClasses > "$work/gradle-build.log" 2>&1) \
  || die "the app's tests did not compile: $(tail -c 800 "$work/gradle-build.log")"

# A network with IPv6, on a runner that has none.
sudo ifconfig "$IF" inet6 2001:db8:1::2 prefixlen 64
sudo route -n add -inet6 default 2001:db8:1::1 > /dev/null 2>&1 || true
# Refused while the address above is still being tried.
for _ in $(seq 20); do
  sudo ndp -s 2001:db8:1::1 "$GWMAC" > /dev/null 2>&1 || true
  ndp -an | grep -F "2001:db8:1::1 " | grep -qiF "$(echo "$GWMAC" | cut -d: -f2-)" && break
  sleep 1
done
sudo safaridriver --enable

: > "$work/asked.jsonl"
: > "$work/commands"
: > "$work/replies"
py "$here/mac_servers.py" "$work" "$ME" > "$work/servers.log" 2>&1 &
SERVERS=$!
sudo python3 -I "$here/sink.py" --answer 198.51.100.20 --bind 127.0.0.1 --out "$work/sink.jsonl" \
  --dns 53 --tcp 80,443,853,8080 --udp 443,3478,8080 --ready "$work/sink.ready" > "$work/sink.log" 2>&1 &
SINK=$!
for _ in $(seq 120); do [ -f "$work/links.json" ] && [ -f "$work/sink.ready" ] && break; sleep 0.5; done
[ -f "$work/links.json" ] && [ -f "$work/sink.ready" ] || die "the servers did not come up: $(tail -c 600 "$work/servers.log" "$work/sink.log")"

unheld=""
[ "${WITHOUT_HOLD:-0}" = 1 ] && unheld="--without-hold"
sudo env HELPER_GRACE=90 python3 -I "$here/mac_bridge.py" --socket "$work/helper.sock" $unheld -- \
  "$helper" /nonexistent "$(id -u)" "$hev" > "$work/bridge.log" 2>&1 &
BRIDGE=$!
for _ in $(seq 50); do [ -S "$work/helper.sock" ] && break; sleep 0.1; done

py - "$work" "$ME" <<'PY'
import json, sys
work, me = sys.argv[1], sys.argv[2]
links = json.load(open(work + "/links.json"))
json.dump({"socket": work + "/helper.sock", "commands": work + "/commands", "replies": work + "/replies",
           "journal": work + "/macos-proxy.json", "link": links[0], "link2": links[1], "server": me},
          open(work + "/driver.json", "w"))
PY
(cd "$root" && GHOSTLANE_MAC_LEAKS="$work/driver.json" GHOSTLANE_ENGINE_BINARY="$engine" \
  ./gradlew --no-daemon :sharedUI:jvmTest --rerun --tests '*MacLeakDriverTest' -i > "$work/driver.log" 2>&1) &
DRIVER=$!

# drive <command>: the app does it, and says it has.
SENT=0
drive() {
  echo "$1" >> "$work/commands"
  SENT=$((SENT + 1))
  local _
  for _ in $(seq 1200); do
    [ "$(wc -l < "$work/replies")" -ge "$SENT" ] && break
    kill -0 "$DRIVER" 2> /dev/null || die "the app's side ended: $(tail -c 1500 "$work/driver.log")"
    sleep 0.5
  done
  local said
  said="$(sed -n "${SENT}p" "$work/replies")"
  [ "$said" = "done $1" ] || die "the app's side: ${said:-no answer to $1}: $(tail -c 1500 "$work/driver.log")"
  say "$said"
}

capture() {
  sudo tcpdump -i "$IF" -s 0 -U -w "$1" > "$work/tcpdump.log" 2>&1 &
  DUMP=$!
  sleep 2
}
# TERM: a program a script starts with & ignores INT, and then the capture goes on to the end of the job.
capture_end() {
  sleep 2
  sudo kill "$DUMP" 2> /dev/null || true
  local _
  for _ in $(seq 50); do sudo kill -0 "$DUMP" 2> /dev/null || break; sleep 0.1; done
  sudo kill -0 "$DUMP" 2> /dev/null && die "tcpdump does not end"
  DUMP=""
}

# The connection from before: opened now, sent on in every moment.
HOLDING=""
mkfifo "$work/hold.in"
if nc -z -G 5 "${hold_to%:*}" "${hold_to##*:}" 2> /dev/null; then
  HOLD_IP=$(py -c 'import socket, sys; print(socket.gethostbyname(sys.argv[1]))' "${hold_to%:*}")
  py "$here/ask.py" hold --run "$RUN" --to "$HOLD_IP:${hold_to##*:}" --out "$work/asked.jsonl" \
    < "$work/hold.in" > "$work/hold.log" 2>&1 &
  HOLDER=$!
  exec 4> "$work/hold.in"
  sleep 3
  HOLDING=1
else
  die "no server to hold an old connection to at $hold_to (set HOLD_TO)"
fi

PUSHED="--pushed 203.0.113.77 --pushed 172.19.0.2 --pushed 198.18.0.1"
KINDS=system,router,own-dns,dot,sni,http,udp,quic,tcp,ipv6,icmp,bound-udp,bound-tcp,pushed,lan
# ask <moment> [ask.py's options]
ask() {
  local moment="$1"
  shift
  say "asking: $moment"
  py "$here/ask.py" --run "$RUN" --moment "$moment" --out "$work/asked.jsonl" --router "$GW" \
    --physical "$ME" --interface "$IF" --lan "$GW:8080" $PUSHED --kinds "$KINDS" "$@"
  # macOS lets a program of the user's speak multicast only when a person agreed.
  sudo python3 -I "$here/ask.py" --run "$RUN" --moment "$moment" --out "$work/asked.jsonl" \
    --physical "$ME" --kinds mdns
  echo "$moment" >&4
}
# browsers <moment> [mac_browsers.py's options]. Each stays until its question is seen: in a control on the
# way out, in the tunnel at the far side. Where nothing may be seen (held) they get longer than a start takes.
browsers() { py "$here/mac_browsers.py" --run "$RUN" --moment "$1" --out "$work/asked.jsonl" "${@:2}"; }

# Their first start on a new Mac takes longer than a moment has.
py "$here/mac_browsers.py" --run "$RUN" --moment warm --out "$work/warm.jsonl" --seconds 90
capture "$work/way.pcap"
ask ctl
browsers ctl --seen-in "$work/way.pcap"

# Whatever happens to this run, the Mac gets its network back.
( sleep 900; network_back ) &
WATCHDOG=$!

( while [ ! -f "$work/connected" ]; do
    py "$here/ask.py" --run "$RUN" --moment connect --kinds sni,tcp,udp --out "$work/asked.jsonl" > /dev/null || true
  done ) &
LOOP=$!
drive connect
touch "$work/connected"
wait "$LOOP" || true
sleep 3
ask tun
browsers tun --seen-in "$work/sink.jsonl"

sudo route -n add -net 203.0.113.0/24 "$GW" > /dev/null
sudo route -n add -host 172.19.0.2 "$GW" > /dev/null
sudo route -n add -net 198.18.0.0/15 "$GW" > /dev/null
sudo ifconfig "$IF" alias 198.51.100.200 255.255.255.0
for i in $ASKED_CANARIES; do sudo arp -s "198.51.100.$i" "$GWMAC" > /dev/null; done
ask pushed
routes_off

drive switch
sleep 2
ask switch

sudo pkill -9 -f "org.olcbox.app.lines/" || die "no engine to kill"
sleep 1
ask engine
drive switch

sudo pkill -9 -f "org.olcbox.app/bin/hev-socks5-tunnel" || die "no hev to kill"
sleep 1
ask grace
# A resolver asks an unanswered name again: after a disconnect that would read as a leak.
sleep 15
now() { py -c 'import time; print(time.time())'; }
OFF=$(now)
drive stop

drive connect-kill
UP=$(now)
sleep 2
sudo pkill -9 -f "org.olcbox.app/bin/hev-socks5-tunnel" || die "no hev to kill"
sleep 2
ask held
browsers held --seconds 45
sleep 15
RELEASED=$(date +%s)
drive stop
sleep 2
ask after
capture_end

# Proxy mode. The person's web proxy is left set, to an address that nobody may be sent to.
: > "$work/asked-proxy.jsonl"
proxy_browsers() { py "$here/mac_browsers.py" --run "$RUN" --moment "$1" --out "$work/asked-proxy.jsonl" "${@:2}"; }
capture "$work/proxy.pcap"
proxy_browsers pctl --seen-in "$work/proxy.pcap"
sudo arp -s "$CANARY_PROXY" "$GWMAC" > /dev/null 2>&1 || true
networksetup -setwebproxy "$SERVICE" "$CANARY_PROXY" 3128
networksetup -setsecurewebproxy "$SERVICE" "$CANARY_PROXY" 3128
drive proxy-on
sleep 3
proxy_browsers proxy --seen-in "$work/sink.jsonl"
sleep 10
drive proxy-off
back="$(networksetup -getwebproxy "$SERVICE" | tr '\n' ' ')"
[[ "$back" == "Enabled: Yes Server: $CANARY_PROXY Port: 3128"* ]] || die "the person's web proxy was not put back: $back"
networksetup -setwebproxystate "$SERVICE" off
networksetup -setsecurewebproxystate "$SERVICE" off
sleep 2
proxy_browsers pafter --seen-in "$work/proxy.pcap"
capture_end

drive end
wait "$DRIVER" || die "the app's side failed: $(tail -c 1500 "$work/driver.log")"
DRIVER=""

py - "$work" "$RELEASED" "$OFF" "$UP" <<'PY'
import json, sys
work, released, off, up = sys.argv[1], int(sys.argv[2]), float(sys.argv[3]), float(sys.argv[4])
kinds = sorted({row["kind"] for row in map(json.loads, open(work + "/asked.jsonl")) if row["moment"] == "ctl"})
closed = ["tun", "pushed", "switch", "engine", "grace", "held"]
through = ["sni", "http", "tcp", "udp"]
moments = [{"name": "ctl", "rule": "control"}, {"name": "connect", "rule": "noted"}]
for name in closed:
    moment = {"name": name, "rule": "closed"}
    if name in ("tun", "switch"):
        moment["through"] = through
    if name not in ("tun", "held"):  # the browsers are asked in these two
        moment["kinds"] = kinds
    moments.append(moment)
moments.append({"name": "after", "rule": "control", "start": released})
json.dump({"moments": moments, "off": [{"start": off, "end": up}]}, open(work + "/moments.json", "w"))
known = []
for name in closed:
    known.append({"kind": "lan", "moment": name, "why": "the local network's private addresses stay reachable"})
    known.append({"kind": "mdns", "moment": name, "why": "multicast on the local network stays reachable"})
json.dump(known, open(work + "/known.json", "w"))
json.dump({"moments": [{"name": "pctl", "rule": "control"},
                       {"name": "proxy", "rule": "closed", "through": ["http"]},
                       {"name": "pafter", "rule": "control"}]}, open(work + "/moments-proxy.json", "w"))
# Before it looks for a proxy, Firefox asks the system for the HTTPS record of a page opened over http://: now
# and then, and whichever proxies are set. No setting of the Mac holds it; the guide says so (kill-switch.md,
# "What a proxy does not cover").
json.dump([{"kind": "http", "as": "firefox", "moment": "proxy", "only": "https-record", "sometimes": True,
            "why": "Firefox asks for the HTTPS record of an http:// page before it looks for a proxy"}],
          open(work + "/known-proxy.json", "w"))
PY

failed=0
echo "#### mac-leaks: the tunnel ($(uname -m)${unheld:+, the guard switched off})" >> "$summary"
py "$here/judge.py" --capture "$work/way.pcap" --asked "$work/asked.jsonl" --moments "$work/moments.json" \
  --sink "$work/sink.jsonl" --known "$work/known.json" --summary "$summary" || failed=1
echo "#### mac-leaks: proxy mode" >> "$summary"
# The proxy mode makes no claim about what does not read the setting, the system's own names among
# it: a browser's question is known by its mark.
py "$here/judge.py" --capture "$work/proxy.pcap" --asked "$work/asked-proxy.jsonl" \
  --moments "$work/moments-proxy.json" --sink "$work/sink.jsonl" --known "$work/known-proxy.json" --summary "$summary" \
  --allow 'udp:0.0.0.0/0:53' --allow 'tcp:0.0.0.0/0:53' --allow 'udp:::/0:53' --allow 'tcp:::/0:53' || failed=1
[ "$failed" -eq 0 ] || die "something left beside the tunnel, or the check could not see"
say "passed"
