#!/bin/bash
# The tunnel that the engine serves itself, the Mac helper's seventh protocol,
# on a Mac: a `tun` request with no SOCKS port and no mapdns makes a utun of the
# helper's own, and `take` over the helper's socket hands its descriptor to
# whoever serves it. The helper here is its own code with the check's main
# (scripts/macos-helper-check/main.swift), which listens on a socket of the
# check's and takes whoever connects for the engine: the team's signature cannot
# be asked for here. The engine's part is played by taker.py.
#
# What it asks: the utun and its addresses, the routes through it, that the
# descriptor comes to the user who put the tunnel up and to one taker at a time,
# that a ping into the tunnel reaches the taker and its answer comes back, that a
# new `tun` under a taker, a `stop` and the helper's own end each close the
# taker's connection and leave no interface, and that no hev runs.
#
# Run as root, on a machine that can lose its network for a moment.
#
#   sudo scripts/mac-checks/own-tunnel.sh ./helper-check ./hev-socks5-tunnel "$USER" [<stand-in-line>]
set -u
HELPER="$1"
HEV="$2"
WHO="$3"
WHO_UID="$(id -u "$WHO")"
WHO_GID="$(id -g "$WHO")"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
TAKER_SOURCE="$root/scripts/macos-helper-check/taker.py"
FIXTURE="$root/sharedUI/src/jvmTest/resources/macos-helper/tun-request.json"
ANCHOR='com.apple/100.org.olcbox.app.hold'
KEY='State:/Network/Service/org.olcbox.app.tunnel/DNS'
TUN=utun234
work="$(cd /tmp && pwd -P)/ghostlane-own-check.$$"
mkdir -p "$work"
chmod 755 "$work"
SOCKET="$work/helper.sock"
# The user need not be able to read the checkout.
cp "$TAKER_SOURCE" "$work/taker.py"
chmod 644 "$work/taker.py"

failed=0
say() { printf '\n== %s\n' "$*"; }
# expect <what is expected> <what was found> <a pattern it has to match>
expect() {
  if [[ "$2" =~ $3 ]]; then
    printf '   ok    %s: %s\n' "$1" "$2"
  else
    printf '   FAIL  %s: found "%s", expected to match %s\n' "$1" "$2" "$3"
    failed=1
  fi
}
# A command as the unprivileged user, without sudo: sudo looks its host's name up first.
BECOME='import os,sys; os.setgid(int(sys.argv[2])); os.setuid(int(sys.argv[1])); os.execvp(sys.argv[3], sys.argv[3:])'
as_user() { python3 -c "$BECOME" "$WHO_UID" "$WHO_GID" "$@"; }

leave() {
  exec 3>&- 2>/dev/null
  [ -n "${DAEMON:-}" ] && kill -9 "$DAEMON" 2>/dev/null
  [ -n "${TAKER:-}" ] && kill "$TAKER" 2>/dev/null
  printf 'remove %s\n' "$KEY" | scutil >/dev/null 2>&1
  pfctl -a "$ANCHOR" -F all >/dev/null 2>&1
  sleep 0.5
  local left=0
  if ifconfig "$TUN" >/dev/null 2>&1; then echo "LEFT: $TUN is still there"; left=1; fi
  rm -rf "$work"
  [ "$left" -eq 0 ] && [ "$failed" -eq 0 ] || exit 1
}
trap leave EXIT

gone() {
  local n
  # The taker's end of it is closed a moment after the helper's.
  for n in $(seq 1 50); do ifconfig "$TUN" >/dev/null 2>&1 || { echo gone; return; }; sleep 0.1; done
  echo there
}
up_holding() { ifconfig "$TUN" 2>/dev/null | awk '/flags=/{up=($0 ~ /<UP/)} /inet 172\.19\.0\.1 /{v4=1} /inet6 fdfe:dcba:9876::1 /{v6=1} /mtu /{for(i=1;i<NF;i++) if($i=="mtu") m=$(i+1)} END{printf "up=%s ipv4=%s ipv6=%s mtu=%s", up?"yes":"no", v4?"yes":"no", v6?"yes":"no", m?m:"none"}'; }
via() { route -n get "$@" 2>/dev/null | awk '/interface:/{print $2; found=1} END{if(!found) print "none"}'; }
key_there() { printf 'show %s\n' "$KEY" | scutil 2>/dev/null | grep -c ServerAddresses; }

# request tun [hold] | request <verb>
request() {
  python3 -I - "$FIXTURE" "$TUN" "$@" <<'PY'
import json, sys
fixture, name, verb, rest = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4:]
if verb != "tun":
    print(json.dumps({"verb": verb})); sys.exit(0)
r = json.load(open(fixture))
for key in ("socks", "mapdns", "hold"):
    r.pop(key, None)
r["tun"].update(name=name, mtu=65535)
if "hold" in rest: r["hold"] = {"interface": name, "pass": []}
print(json.dumps(r))
PY
}

mkfifo "$work/ask"
HELPER_SOCKET="$SOCKET" "$HELPER" /nonexistent/sing-box "$WHO_UID" "$HEV" <"$work/ask" >"$work/said" 2>"$work/helper.err" &
DAEMON=$!
exec 3>"$work/ask"
for _ in $(seq 1 50); do [ -S "$SOCKET" ] && break; sleep 0.1; done

ask() {
  local before end
  before=$(wc -l <"$work/said")
  end=$(( $(date +%s) + 60 ))
  printf '%s\n' "$1" >&3
  while [ "$(wc -l <"$work/said")" -le "$before" ] && [ "$(date +%s)" -lt "$end" ]; do sleep 0.05; done
  if [ "$(wc -l <"$work/said")" -le "$before" ]; then echo "no reply in a minute"; return; fi
  tail -1 "$work/said" | python3 -I -c '
import json,sys
r=json.loads(sys.stdin.readline())
print("ok=%s state=%s hold=%s protocol=%s tunnel=%s routes=%s error=%s" % (r.get("ok"), r.get("state"), r.get("hold"), r.get("protocol"), r.get("tunnel", "none"), r.get("routes", "none"), r.get("error")))'
}
once() { as_user python3 -I "$work/taker.py" "$SOCKET" "${1:-$TUN}" once 2>&1 | head -1; }
# A taker that keeps the tunnel, in the background, saying into $work/<name>.
serve() {
  : > "$work/$1"
  # Not through as_user: $! is to be the taker itself, which the check kills.
  python3 -c "$BECOME" "$WHO_UID" "$WHO_GID" python3 -I "$work/taker.py" "$SOCKET" "$TUN" serve >"$work/$1" 2>&1 &
  TAKER=$!
}
# What the taker of that name was answered.
answer() { waits_for "$1" '^answer '; }
waits_for() { local n; for n in $(seq 1 100); do grep -q "$2" "$work/$1" 2>/dev/null && break; sleep 0.1; done; grep -m1 "$2" "$work/$1" || echo "not said"; }

say "at rest"
expect "the helper speaks the seventh protocol" "$(ask "$(request status)")" '^ok=True state=idle hold=False protocol=7 tunnel=none routes=0 '
expect "nothing to take" "$(once)" '^answer ok=False state=idle mtu=None fds=0 '

say "a tunnel with no SOCKS port is the helper's own"
expect "it runs" "$(ask "$(request tun)")" '^ok=True state=running hold=False protocol=7 tunnel=core routes=[1-9]'
expect "the utun is up, with its addresses" "$(up_holding)" '^up=yes ipv4=yes ipv6=yes mtu=65535$'
expect "and the way out goes into it" "$(via 192.0.2.1)" "^$TUN\$"
expect "the system asks it for names" "$(key_there)" '^1$'
expect "no hev runs" "$(pgrep -f 'hev-socks5-tunnel /Library' >/dev/null && echo running || echo none)" '^none$'

say "who is given it"
expect "not another user, root among them" "$(python3 -I "$work/taker.py" "$SOCKET" "$TUN" once)" '^answer ok=False .* fds=0 error=the tunnel was put up by another user$'
expect "not under another name" "$(once utun233)" '^answer ok=False state=idle .* fds=0 '
expect "and the socket takes no other request from an engine" "$(as_user python3 -I "$work/taker.py" "$SOCKET" '{"verb":"stop"}' say)" '^answer ok=False .* error=an engine may only take the tunnel$'
expect "which left the tunnel running" "$(ask "$(request status)")" '^ok=True state=running '
serve first
expect "the user who put it up takes it" "$(answer first)" '^answer ok=True state=None mtu=65535 fds=1 '
expect "a second is refused while the first has it" "$(once)" '^answer ok=False .* fds=0 error=another engine has it$'

say "what goes into the tunnel comes out of the descriptor, and back"
expect "a ping is answered through it" "$(ping -c 3 -t 10 172.19.0.2 2>&1 | grep 'packets received')" ' [1-3] packets received'
expect "the taker saw it" "$(waits_for first '^a ping ')" '^a ping from 172\.19\.0\.1 to 172\.19\.0\.2$'

say "a taker that goes frees it"
kill "$TAKER" 2>/dev/null; wait "$TAKER" 2>/dev/null
expect "the next is given it" "$(once)" '^answer ok=True .* fds=1 '

say "a new tunnel under a taker, of the same name"
serve second
answer second >/dev/null
expect "it runs" "$(ask "$(request tun)")" '^ok=True state=running hold=False protocol=7 tunnel=core '
expect "the taker was told" "$(waits_for second '^closed ')" '^closed by the helper$'
serve third
expect "and the new one is there to take" "$(answer third)" '^answer ok=True .* fds=1 '

say "a stop"
expect "stopped" "$(ask "$(request stop)")" '^ok=True state=idle hold=False protocol=7 tunnel=none routes=0 '
expect "the taker was told" "$(waits_for third '^closed ')" '^closed by the helper$'
expect "no interface is left" "$(gone)" '^gone$'
expect "no names" "$(key_there)" '^0$'
expect "nothing to take" "$(once)" '^answer ok=False state=idle '

say "behind the block"
expect "it runs" "$(ask "$(request tun hold)")" '^ok=True state=running hold=True protocol=7 tunnel=core '
serve fourth
expect "and is taken" "$(answer fourth)" '^answer ok=True .* fds=1 '
expect "stopped, and the block with it" "$(ask "$(request stop)")" '^ok=True state=idle hold=False protocol=7 '
expect "no interface is left" "$(gone)" '^gone$'

say "the helper ends, as launchd ends it"
expect "a tunnel runs" "$(ask "$(request tun)")" '^ok=True state=running '
serve fifth
answer fifth >/dev/null
kill -TERM "$DAEMON"
expect "the taker was told" "$(waits_for fifth '^closed ')" '^closed by the helper$'
expect "no interface is left" "$(gone)" '^gone$'
expect "no names" "$(key_there)" '^0$'

[ "$failed" -eq 0 ] || { echo; echo "what the helper wrote:"; cat "$work/helper.err"; }
exit "$failed"
