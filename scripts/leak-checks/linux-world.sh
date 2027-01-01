# The far side and the questions of the Linux leak checks, sourced by
# scripts/desktop-checks/linux-leaks.sh (the app) and scripts/cli-checks/leaks.sh
# (the console). For a throwaway machine (the CI runner) with real
# systemd-resolved, docker and passwordless sudo. It takes the machine's
# default route for its length and gives it back.
#
# The machine leaves by phys0 (10.231.0.2) into a namespace, the world, which
# is its router, resolver and the internet: the canary ranges, the line's
# server (Xray, VLESS REALITY, on 192.0.2.10:8444 and 8445, which sends all it
# carries to sink.py) and sink.py. Connections the machine had before keep
# their way by their source address, by a rule ahead of any tunnel's, so that
# the runner stays connected.
#
# Needs: WORK (an empty directory), root, the path of an xray program in XRAY.
# Set by world_up: RUN, LINK1, LINK2.

LK_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WORLD=gl-lk-world
RUN="lk${GITHUB_RUN_ID:-$$}"
ASKER="${SUDO_USER:-runner}"
in_world() { ip netns exec "$WORLD" "$@"; }

lk_say() { echo "leaks: $*"; }
lk_die() { echo "::error::leaks: $*"; exit 1; }

# What hangs while the machine's network is taken holds the runner too: it is
# given up after an hour, and its log with it. After WORLD_LIMIT seconds the
# watch says what was running and ends it, and world_down gives the network back.
WORLD_LIMIT="${WORLD_LIMIT:-1200}"
world_watch() {
  local shell=$$ child
  (
    set +e
    sleep "$WORLD_LIMIT" > /dev/null 2>&1 || exit 0
    echo "::error::leaks: not over after $WORLD_LIMIT s. What was running:"
    ps -eo pid,ppid,user:12,etimes,stat,args --forest | grep -v '\]$' | tail -n 150 | cut -c1-200
    # the shell sees the signal once the command it waits for is gone
    kill -TERM "$shell"
    pkill -KILL -x java
    for child in $(pgrep -P "$shell"); do [ "$child" = "$BASHPID" ] || kill -KILL "$child"; done
    sleep 120 > /dev/null 2>&1 || exit 0
    world_down
    kill -KILL "$shell"
  ) &
  WATCH_PID=$!
}

# The machine's own name stands in its hosts file while the world is up. Firefox looks that name up as it starts.
# On some of GitHub's runners (Amazon's) its row has no address, so the question went to the network, got no answer
# there, and a start took 25 seconds instead of six: it was ended before it opened its page, five times of five.
HOSTS="${HOSTS:-/etc/hosts}"
own_name_known() {
  cat "$HOSTS" > "$WORK/hosts"
  printf '\n127.0.1.1 %s\n' "$(hostname)" >> "$HOSTS"
}
own_name_back() {
  [ ! -e "$WORK/hosts" ] || cat "$WORK/hosts" > "$HOSTS"
}

# The pinned Xray of scripts/xray-servers.txt, unpacked into $1; prints its path.
world_fetch_xray() {
  local version=26.4.25 sum
  sum="$(sed -n "s/^$version \([0-9a-f]\{64\}\)\$/\1/p" "$LK_DIR/../xray-servers.txt")"
  [ -n "$sum" ] || lk_die "no pinned Xray $version"
  curl -fsSL --retry 5 --retry-delay 5 --retry-all-errors --max-time 120 -o "$1/xray.zip" \
    "https://github.com/XTLS/Xray-core/releases/download/v$version/Xray-linux-64.zip" || lk_die "Xray could not be fetched"
  echo "$sum  $1/xray.zip" | sha256sum -c - > /dev/null || lk_die "Xray's sha256 is not the pinned one"
  python3 -I -c 'import sys, zipfile; zipfile.ZipFile(sys.argv[1]).extract("xray", sys.argv[2])' "$1/xray.zip" "$1"
  chmod 0755 "$1/xray"
  echo "$1/xray"
}

world_up() {
  [ "$(id -u)" -eq 0 ] || lk_die "needs root"
  local tool
  for tool in ip nft iptables tcpdump openssl python3 resolvectl docker; do
    command -v "$tool" > /dev/null || lk_die "needs $tool"
  done
  systemctl is-active --quiet systemd-resolved || lk_die "systemd-resolved does not run"
  # before the network changes
  timeout 300 docker pull -q python:3-slim > /dev/null || lk_die "no container image"
  world_watch
  own_name_known

  ETH="$(ip -4 route show default | awk '{print $5; exit}')"
  GATE="$(ip -4 route show default | awk '{print $3; exit}')"
  ETH_ADDR="$(ip -4 -o addr show dev "$ETH" scope global | awk '{split($4, a, "/"); print a[1]; exit}')"
  local upstream
  upstream="$(awk '$1 == "nameserver" {print $2; exit}' /run/systemd/resolve/resolv.conf)"
  [ -n "$ETH" ] && [ -n "$GATE" ] && [ -n "$ETH_ADDR" ] && [ -n "$upstream" ] || lk_die "cannot read this machine's network"

  ip netns add "$WORLD"
  ip link add phys0 type veth peer name w0 netns "$WORLD"
  ip link add back0 type veth peer name w1 netns "$WORLD"
  ip addr add 10.231.0.2/24 dev phys0
  ip -6 addr add fd00:231::2/64 dev phys0 nodad
  ip addr add 10.232.9.1/30 dev back0
  ip link set phys0 up
  ip link set back0 up
  in_world ip link set lo up
  in_world ip addr add 10.231.0.1/24 dev w0
  in_world ip -6 addr add fd00:231::1/64 dev w0 nodad
  in_world ip addr add 10.232.9.2/30 dev w1
  in_world ip link set w0 up
  in_world ip link set w1 up
  in_world ip route add default via 10.232.9.1
  local address
  for address in 8.8.8.8 9.9.9.9 192.0.2.10 192.0.2.30; do
    in_world ip addr add "$address/32" dev lo
  done
  in_world ip route add local 198.51.100.0/24 dev lo
  in_world ip route add local 203.0.113.0/24 dev lo
  in_world ip -6 addr add 2001:db8::7/128 dev lo nodad
  in_world sysctl -qw net.ipv4.ip_forward=1
  in_world iptables -t nat -A POSTROUTING -o w1 -j MASQUERADE

  sysctl -qw net.ipv4.ip_forward=1
  # any user may ask by an ICMP socket
  sysctl -qw net.ipv4.ping_group_range="0 2147483647"
  ip rule add from "$ETH_ADDR" lookup 100 priority 4
  ip rule add iif back0 lookup 100 priority 50
  ip route add default via "$GATE" dev "$ETH" table 100
  iptables -t nat -I POSTROUTING -s 10.232.9.2 -o "$ETH" -j MASQUERADE
  iptables -I FORWARD -i back0 -j ACCEPT
  iptables -I FORWARD -o back0 -j ACCEPT
  ip route add default via 10.231.0.1 dev phys0 metric 1
  ip -6 route add default via fd00:231::1 dev phys0 metric 1
  # a longer route than the default, as a network may push one
  ip route add 198.51.100.64/26 via 10.231.0.1 dev phys0
  resolvectl dns phys0 10.231.0.1
  resolvectl default-route phys0 true
  resolvectl default-route "$ETH" false
  resolvectl flush-caches

  cat > "$WORK/dns.py" <<'PY'
# Names under example.com are answered with a canary; the rest is passed on.
import socket, struct, sys, threading
upstream = sys.argv[1]


def answer(query):
    at, labels = 12, []
    while at < len(query) and query[at]:
        labels.append(query[at + 1:at + 1 + query[at]])
        at += 1 + query[at]
    kind = struct.unpack(">H", query[at + 1:at + 3])[0]
    if [part.lower() for part in labels[-2:]] != [b"example", b"com"]:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as out:
            out.settimeout(5)
            out.sendto(query, (upstream, 53))
            return out.recv(4096)
    record = b""
    if kind == 1:
        record = b"\xc0\x0c" + struct.pack(">HHIH", 1, 1, 1, 4) + socket.inet_aton("198.51.100.20")
    head = query[:2] + struct.pack(">HHHHH", 0x8180, 1, 1 if record else 0, 0, 0)
    return head + query[12:at + 5] + record


def udp(server):
    while True:
        query, peer = server.recvfrom(4096)
        try:
            server.sendto(answer(query), peer)
        except (OSError, IndexError, struct.error):
            pass


def tcp(server):
    while True:
        conn, _ = server.accept()
        try:
            conn.settimeout(5)
            size = struct.unpack(">H", conn.recv(2))[0]
            reply = answer(conn.recv(size))
            conn.sendall(struct.pack(">H", len(reply)) + reply)
        except (OSError, IndexError, struct.error):
            pass
        conn.close()


threads = []
for address in ("10.231.0.1", "8.8.8.8", "9.9.9.9"):
    for kind, serve in ((socket.SOCK_DGRAM, udp), (socket.SOCK_STREAM, tcp)):
        server = socket.socket(socket.AF_INET, kind)
        server.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        server.bind((address, 53))
        if kind == socket.SOCK_STREAM:
            server.listen(16)
        threads.append(threading.Thread(target=serve, args=(server,)))
for thread in threads:
    thread.start()
PY
  in_world python3 -I "$WORK/dns.py" "$upstream" 2> "$WORK/dns.log" &
  in_world python3 -I "$LK_DIR/sink.py" --answer 198.51.100.20 --out "$WORK/sink.jsonl" \
    --bind 0.0.0.0 --bind 2001:db8::7 --dns 5353 --ready "$WORK/sink.ready" 2> "$WORK/sink.log" &

  openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj "/CN=reality.test" \
    -keyout "$WORK/target.key" -out "$WORK/target.crt" > /dev/null 2>&1
  in_world openssl s_server -accept 127.0.0.1:8443 -cert "$WORK/target.crt" -key "$WORK/target.key" \
    -tls1_3 -alpn h2,http/1.1 -quiet -www > "$WORK/target.log" 2>&1 < /dev/null &

  local uuid="5a4e8c2d-6a1f-4c3b-9d7e-2f1b0c9a8e71" keys private public
  keys="$("$XRAY" x25519)"
  private="$(printf '%s\n' "$keys" | sed -n '/:/p' | sed -n '1s/^[^:]*:[[:space:]]*//p')"
  public="$(printf '%s\n' "$keys" | sed -n '/:/p' | sed -n '2s/^[^:]*:[[:space:]]*//p')"
  [ -n "$private" ] && [ -n "$public" ] || lk_die "cannot read xray x25519"
  python3 -I - "$WORK/xray.json" "$uuid" "$private" <<'PY'
import json, sys
path, uuid, private = sys.argv[1:4]
def inbound(port):
    return {"listen": "192.0.2.10", "port": port, "protocol": "vless",
            "settings": {"clients": [{"id": uuid, "flow": "xtls-rprx-vision"}], "decryption": "none"},
            "streamSettings": {"network": "raw", "security": "reality", "realitySettings": {
                "dest": "127.0.0.1:8443", "serverNames": ["reality.test"], "privateKey": private,
                "shortIds": ["ab12cd34"]}}}
json.dump({"log": {"loglevel": "warning"}, "inbounds": [inbound(8444), inbound(8445)],
           "outbounds": [{"protocol": "freedom", "settings": {
               "redirect": "192.0.2.30:0",
               # the sink's address is a reserved one, which this Xray refuses by itself: up to 26.4 by the
               # first key, from 26.7 on by the second
               "ipsBlocked": [], "finalRules": [{"action": "allow", "ip": ["192.0.2.30/32"]}]}}]}, open(path, "w"))
PY
  world_server_up
  local rest="?security=reality&encryption=none&pbk=$public&sid=ab12cd34&fp=chrome&sni=reality.test&flow=xtls-rprx-vision&type=tcp"
  LINK1="vless://$uuid@192.0.2.10:8444$rest#one"
  LINK2="vless://$uuid@192.0.2.10:8445$rest#two"
  for _ in $(seq 50); do
    [ -f "$WORK/sink.ready" ] && break
    sleep 0.1
  done
  [ -f "$WORK/sink.ready" ] || lk_die "sink.py did not start: $(tail -c 500 "$WORK/sink.log")"
  chmod 0777 "$WORK"
  : > "$WORK/asked.jsonl"
  chmod 0666 "$WORK/asked.jsonl"
}

world_server_up() {
  in_world "$XRAY" run -c "$WORK/xray.json" >> "$WORK/xray.log" 2>&1 &
  XRAY_PID=$!
  for _ in $(seq 100); do
    in_world python3 -I -c 'import socket; socket.create_connection(("192.0.2.10", 8444), 0.5).close()' 2> /dev/null && return 0
    sleep 0.2
  done
  lk_die "the line's server did not start: $(tail -c 800 "$WORK/xray.log")"
}

world_server_down() {
  kill "$XRAY_PID" 2> /dev/null || true
  wait "$XRAY_PID" 2> /dev/null || true
}

capture_start() {
  browsers_warm
  tcpdump -i phys0 -s 0 -U -w "$WORK/way.pcap" 2> "$WORK/tcpdump.log" &
  CAPTURE_PID=$!
  for _ in $(seq 100); do
    grep -q 'listening on' "$WORK/tcpdump.log" && break
    sleep 0.1
  done
  grep -q 'listening on' "$WORK/tcpdump.log" || lk_die "tcpdump does not listen"
  # the sockets opened before the tunnel
  mkfifo "$WORK/hold.in"
  sudo -u "$ASKER" python3 -I "$LK_DIR/ask.py" hold --run "$RUN" --out "$WORK/asked.jsonl" \
    --to 192.0.2.30:8080 < "$WORK/hold.in" > "$WORK/hold.out" 2> "$WORK/hold.log" &
  exec 7> "$WORK/hold.in"
  for _ in $(seq 100); do
    grep -q '^ready' "$WORK/hold.out" && break
    sleep 0.1
  done
  grep -q '^ready' "$WORK/hold.out" || lk_die "ask.py hold did not open its sockets: $(tail -c 500 "$WORK/hold.log")"
}

# A browser's first start on a new machine takes longer than a moment has.
browsers_warm() {
  local profile
  profile="$(sudo -u "$ASKER" mktemp -d /tmp/gl-lk-browser.XXXXXX)"
  sudo -u "$ASKER" timeout -k 2 90 firefox --no-remote --profile "$profile" --headless \
    --screenshot /tmp/lk-shot.png about:blank > /dev/null 2>&1 || true
  sudo -u "$ASKER" timeout -k 2 90 google-chrome --headless=new --disable-gpu --no-first-run \
    "--user-data-dir=$profile.chrome" --dump-dom about:blank > /dev/null 2>&1 || true
}

# Where a page of this moment has to be seen: a control's on the way out, the first moment's behind the
# tunnel at the far side. No other has to be.
seen_in() { # moment
  case "$1" in
    ctl | after) echo "$WORK/way.pcap" ;;
    up) echo "$WORK/sink.jsonl" ;;
  esac
}

# A browser as a person has it: it opens the moment's own name. A fresh Firefox now and then opens no page at
# all (browsers.py), so one whose page has to be seen and was not is started anew, up to five times. From the
# second start on Firefox writes down what it looks up and asks for, and the end of that is said when none was seen.
browser() { # moment who command...
  local moment="$1" who="$2" mark start profile where number seen=""
  local -a command telling=()
  shift 2
  mark="$(python3 -I -c 'import sys; sys.path.insert(0, sys.argv[1]); import marks; print(marks.make_mark("http", *sys.argv[2:]))' \
    "$LK_DIR" "$moment" "$RUN" "$who")"
  where="$(seen_in "$moment")"
  start="$(date +%s.%N)"
  for number in 1 2 3 4 5; do
    # a profile of its own: a browser that finds another copy of itself at work hands it the page and goes
    profile="$(sudo -u "$ASKER" mktemp -d /tmp/gl-lk-browser.XXXXXX)"
    if [ "$who" = chrome ]; then command=("$@" "--user-data-dir=$profile"); else command=("$1" --no-remote --profile "$profile" "${@:2}"); fi
    sudo -u "$ASKER" env "${telling[@]}" timeout -k 2 15 "${command[@]}" "http://$mark.example.com/" > /dev/null 2>&1 || true
    # the recording has a packet up to a second after it went by
    for _ in $(seq "${SEEN_TRIES:-6}"); do
      if [ -z "$where" ] || grep -qaiF -- "$mark" "$where"; then seen=1; break 2; fi
      sleep 0.5
    done
    lk_say "$who start $number in $moment: its page was not seen"
    if [ "$who" = firefox ]; then
      telling=("MOZ_LOG=timestamp,nsHostResolver:4,nsHttp:3,nsSocketTransport:3" "MOZ_LOG_FILE=/tmp/gl-lk-firefox")
    fi
  done
  if [ -z "$seen" ] && [ "$who" = firefox ]; then
    lk_say "what the last Firefox looked up and asked for:"
    { sudo -u "$ASKER" sh -c 'cat /tmp/gl-lk-firefox* 2> /dev/null' > "$WORK/firefox.log"
      [ -s "$WORK/firefox.log" ] || echo "nothing: it was ended before it got as far as the network"
      grep -aiF -- "$mark" "$WORK/firefox.log" | tail -30; tail -n 15 "$WORK/firefox.log"; } | cut -c1-220 >&2 || true
  fi
  printf '{"run":"%s","moment":"%s","kind":"http","as":"%s","mark":"%s","status":"sent","start":%s,"end":%s,"flows":[]}\n' \
    "$RUN" "$moment" "$who" "$mark" "$start" "$(date +%s.%N)" >> "$WORK/asked.jsonl"
}

KINDS=system,router,own-dns,dot,sni,http,udp,quic,tcp,ipv6,icmp,server-other-port,pushed
# What a container asks: what a bridge's address can.
CONTAINER_KINDS=system,router,own-dns,dot,sni,http,udp,quic,tcp,server-other-port

# Every question of one moment: a user, root, a container, two browsers, and
# the old sockets. EXTRA_KINDS adds to the user's and root's.
ask_moment() { # moment
  local moment="$1" kinds="$KINDS${EXTRA_KINDS:-}"
  local common=(--run "$RUN" --moment "$moment" --router 10.231.0.1 --server 192.0.2.10:8444)
  lk_say "asking: $moment"
  echo "$moment" >&7
  sudo -u "$ASKER" python3 -I "$LK_DIR/ask.py" "${common[@]}" --out "$WORK/asked.jsonl" --as user \
    --kinds "$kinds" --pushed 198.51.100.70 --physical 10.231.0.2 --interface phys0 &
  local first=$!
  python3 -I "$LK_DIR/ask.py" "${common[@]}" --out "$WORK/asked.jsonl" --as root \
    --kinds "$kinds" --pushed 198.51.100.70 --physical 10.231.0.2 --interface phys0 &
  local second=$!
  # Its resolver is the router's, always: docker copies the first of the machine's, and on a runner that
  # can be the hoster's own, which has a route of its own and passes no capture.
  docker run --rm --dns 10.231.0.1 -v "$LK_DIR:/lk:ro" -v "$WORK:/work" python:3-slim \
    python3 -I /lk/ask.py "${common[@]}" --out /work/asked.jsonl --as container --kinds "$CONTAINER_KINDS" ||
    lk_die "the container could not ask"
  wait "$first" "$second" || lk_die "ask.py failed in $moment"
  browser "$moment" chrome google-chrome --headless=new --disable-gpu --no-first-run --dump-dom
  browser "$moment" firefox firefox --headless --screenshot /tmp/lk-shot.png
}

# systemd-resolved asks a name nobody answered again for minutes. Before a block
# is let go it has to forget them, or their next try reads as a leak. It starts
# anew while the block stands, so what it does then is judged as well.
world_names_forget() {
  systemctl restart systemd-resolved || lk_die "systemd-resolved did not start again"
  resolvectl dns phys0 10.231.0.1
  resolvectl default-route phys0 true
  resolvectl default-route "$ETH" false
}

# The block is let go from here on: what the old connection says again after this is no leak.
released() { RELEASED="$(date +%s.%N)"; }

# judge "closed moments" "moments only written down" [known.json], after released
# THROUGH: what must have reached the sink in the first closed moment, kinds or
# "kind@who" (default: http sni tcp, whoever asked).
judge() {
  local closed="$1" noted="$2" known="$3"
  python3 -I - "$WORK/moments.json" "$closed" "$noted" "$RELEASED" <<'PY'
import json, os, sys
path, closed, noted, released = sys.argv[1:5]
moments = [{"name": "ctl", "rule": "control"}]
moments += [{"name": name, "rule": "closed"} for name in closed.split()]
if closed:
    moments[1]["through"] = os.environ.get("THROUGH", "http sni tcp").split()
moments += [{"name": name, "rule": "noted"} for name in noted.split()]
moments.append({"name": "after", "rule": "control", "start": float(released)})
json.dump({"moments": moments}, open(path, "w"))
PY
  sleep 2
  kill "$CAPTURE_PID"
  wait "$CAPTURE_PID" 2> /dev/null || true
  python3 -I "$LK_DIR/judge.py" --capture "$WORK/way.pcap" --asked "$WORK/asked.jsonl" \
    --moments "$WORK/moments.json" --sink "$WORK/sink.jsonl" \
    --allow tcp:192.0.2.10:8444 --allow tcp:192.0.2.10:8445 \
    ${known:+--known "$known"} --summary "${GITHUB_STEP_SUMMARY:-/dev/null}" || {
    world_logs
    return 1
  }
}

# What the far side wrote, for a red run: nothing in it is anybody's.
world_logs() {
  echo "::group::the far side"
  echo "-- the line's server"
  tail -n 60 "$WORK/xray.log" 2> /dev/null | cut -c1-300
  echo "-- sink.py: marks by moment"
  python3 -I - "$WORK/sink.jsonl" <<'PY'
import collections, json, sys
seen = collections.Counter()
for line in open(sys.argv[1], encoding="utf-8"):
    row = json.loads(line)
    seen[row["mark"], row["proto"], row["port"], row["peer"]] += 1
for key in sorted(seen):
    print(*key)
PY
  tail -n 20 "$WORK/sink.log" "$WORK/dns.log" "$WORK/hold.log" 2> /dev/null | cut -c1-300
  echo "::endgroup::"
}

world_down() {
  set +e
  [ -n "${WATCH_PID:-}" ] && { pkill -P "$WATCH_PID"; kill "$WATCH_PID"; } 2> /dev/null
  exec 7>&- 2> /dev/null
  own_name_back 2> /dev/null
  [ -n "${CAPTURE_PID:-}" ] && kill "$CAPTURE_PID" 2> /dev/null
  ip route del default via 10.231.0.1 dev phys0 2> /dev/null
  ip -6 route del default via fd00:231::1 dev phys0 2> /dev/null
  resolvectl revert phys0 2> /dev/null
  [ -n "${ETH:-}" ] && resolvectl default-route "$ETH" true 2> /dev/null
  ip rule del priority 4 2> /dev/null
  ip rule del priority 50 2> /dev/null
  ip route flush table 100 2> /dev/null
  iptables -t nat -D POSTROUTING -s 10.232.9.2 -o "${ETH:-eth0}" -j MASQUERADE 2> /dev/null
  iptables -D FORWARD -i back0 -j ACCEPT 2> /dev/null
  iptables -D FORWARD -o back0 -j ACCEPT 2> /dev/null
  ip netns pids "$WORLD" 2> /dev/null | xargs -r kill -9 2> /dev/null
  ip netns del "$WORLD" 2> /dev/null
  ip link del phys0 2> /dev/null
  ip link del back0 2> /dev/null
  # A connection the runner opened by an address that is gone now would be waited
  # for a quarter of an hour, and its job with it, before anything is reported.
  sysctl -qw net.ipv4.tcp_retries2=5
  ss -K src 10.231.0.2 > /dev/null 2>&1
  resolvectl flush-caches 2> /dev/null
}
