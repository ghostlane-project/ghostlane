#!/usr/bin/env bash
# Names in tun mode, on a machine whose names are looked up by systemd-resolved:
# with ghostlane-names.service of cli/packaging installed and enabled, no
# question for a name leaves by the machine's own link, and it goes into the
# tun. The device is one a small program holds open and nobody reads, with the
# rules `install_tun_rules` lays, for the seconds of the check: what matters is
# only by which link a question leaves. First with the unit installed and no
# ghostlane.service running, where it must not fire and the same question must
# be seen leaving by the machine's link: a check that cannot fail proves
# nothing. Then with a stand-in for that service (the unit fires only while the
# service of its name runs).
#
# This takes the machine's traffic into a dead tun for some seconds, and is
# meant for a throwaway machine (the CI runner).
#
#   bash scripts/cli-checks/names.sh
# Needs root or passwordless sudo, iproute2, tcpdump, python3 and systemd with
# systemd-resolved.
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

if [ "$(uname -s)" != Linux ]; then
  echo "names.sh: not Linux, nothing to check here"
  exit 0
fi
if [ ! -d /run/systemd/resolve ] || [ ! -d /run/systemd/system ] ||
  ! command -v resolvectl > /dev/null 2>&1 || ! systemctl is-active --quiet systemd-resolved.service; then
  echo "names.sh: this machine does not look names up with systemd-resolved (no /run/systemd/resolve, or the service does not run): nothing to check"
  exit 0
fi
if [ "$(id -u)" -ne 0 ]; then
  exec sudo -n bash "${BASH_SOURCE[0]}"
fi
for need in ip tcpdump python3 getent timeout; do
  command -v "$need" > /dev/null 2>&1 || { echo "::error::names.sh needs $need"; exit 1; }
done

unit=ghostlane-names.service
installed="/etc/systemd/system/$unit"
dev=ghostlane0
way="$(ip -4 route show default | awk '{print $5; exit}')"
[ -n "$way" ] || { echo "::error::no default route"; exit 1; }
# A machine with the program on it is left as it is.
service=ghostlane.service
stand_in="/etc/systemd/system/$service"
if ip link show "$dev" > /dev/null 2>&1 || systemctl cat "$unit" > /dev/null 2>&1 ||
  systemctl cat "$service" > /dev/null 2>&1; then
  echo "::error::this machine has $dev, $unit or $service already: the check does not touch them"
  exit 1
fi

work="$(mktemp -d)"
holder=""
captures=()
rules=0
# the rules install_tun_rules lays, and the own-address rules ahead of them
up_rules() {
  local address
  rules=1
  for address in $(ip -o addr show scope global | awk -v tun="$dev" '$2 != tun {split($4, a, "/"); print a[1]}'); do
    ip rule add from "$address" lookup main priority 8990
    printf '%s\n' "$address" >> "$work/own"
  done
  ip route add default dev "$dev" table 2022
  ip rule add uidrange 64000-64000 lookup main priority 9000
  ip rule add lookup 2022 priority 9010
  if [ -e /proc/net/if_inet6 ]; then
    ip -6 route add blackhole default table 2022
    ip -6 rule add uidrange 64000-64000 lookup main priority 9000
    ip -6 rule add lookup 2022 priority 9010
  fi
}
down_rules() {
  [ "$rules" -eq 1 ] || return 0
  local family address
  for family in -4 -6; do
    ip "$family" rule del priority 9010 2> /dev/null || true
    ip "$family" rule del priority 9000 2> /dev/null || true
    ip "$family" route flush table 2022 2> /dev/null || true
  done
  if [ -f "$work/own" ]; then
    while IFS= read -r address; do
      ip rule del from "$address" lookup main priority 8990 2> /dev/null || true
    done < "$work/own"
    rm -f "$work/own"
  fi
  rules=0
}
up() {
  python3 -I "$work/hold.py" &
  holder=$!
  for _ in $(seq 50); do
    ip link show "$dev" > /dev/null 2>&1 && break
    sleep 0.1
  done
  ip addr add 10.0.88.88/32 dev "$dev"
  ip link set "$dev" up
  up_rules
}
down() {
  down_rules
  if [ -n "$holder" ]; then
    kill "$holder" 2> /dev/null || true
    wait "$holder" 2> /dev/null || true
    holder=""
  fi
  for _ in $(seq 50); do
    ip link show "$dev" > /dev/null 2>&1 || break
    sleep 0.1
  done
}
cleanup() {
  local pid
  for pid in ${captures[@]+"${captures[@]}"}; do kill "$pid" 2> /dev/null || true; done
  down
  if [ -f "$work/installed" ]; then
    systemctl stop "$unit" > /dev/null 2>&1 || true
    systemctl disable "$unit" > /dev/null 2>&1 || true
    systemctl stop "$service" > /dev/null 2>&1 || true
    rm -f "$installed" "$stand_in"
    systemctl daemon-reload || true
  fi
  resolvectl flush-caches || true
  rm -rf "$work"
}
trap cleanup EXIT
trap 'exit 1' INT TERM

# Holds a tun open, as the engine does, so that the system sees its carrier; answers nothing.
cat > "$work/hold.py" <<'PY'
import fcntl, os, struct
tun = os.open("/dev/net/tun", os.O_RDWR)
fcntl.ioctl(tun, 0x400454CA, struct.pack("16sH22x", b"ghostlane0", 0x1001))  # TUNSETIFF: tun, no header
while True:
    os.read(tun, 65536)
PY

# Asks one name nobody has asked and counts the questions for it on both links:
# sets `past` (by the machine's link) and `into` (into the tun).
ask() {
  local name link pid
  name="q$RANDOM$RANDOM$RANDOM.example.com"
  resolvectl flush-caches
  captures=()
  for link in "$way" "$dev"; do
    timeout 20 tcpdump -lnni "$link" port 53 > "$work/$link.out" 2> "$work/$link.err" &
    captures+=($!)
  done
  for link in "$way" "$dev"; do
    for _ in $(seq 100); do
      grep -q 'listening on' "$work/$link.err" && break
      sleep 0.1
    done
    grep -q 'listening on' "$work/$link.err" || { echo "::error::tcpdump does not listen on $link"; cat "$work/$link.err"; exit 1; }
  done
  # nobody answers in the tun: the lookup ends by its bound
  timeout 4 getent ahostsv4 "$name" > /dev/null 2>&1 || true
  sleep 1
  # by their ids: a bare `wait` would wait for the tun's holder too
  for pid in "${captures[@]}"; do
    kill "$pid" 2> /dev/null || true
    wait "$pid" 2> /dev/null || true
  done
  captures=()
  past="$(grep -c -F "$name" "$work/$way.out" || true)"
  into="$(grep -c -F "$name" "$work/$dev.out" || true)"
  echo "$1: $past questions past the tunnel (by $way), $into into it"
}

status=0
install -m 0644 "$root/cli/packaging/$unit" "$installed"
: > "$work/installed"
printf '[Service]\nExecStart=/bin/sleep 600\n' > "$stand_in"
systemctl daemon-reload
systemctl enable "$unit"

up
# time for the unit to have fired, had it been going to
sleep 3
ask "without the service"
if [ "$past" -eq 0 ]; then
  echo "::error::with no $service no question left by $way: the unit fired, or this check cannot see what it is for"
  resolvectl status --no-pager || true
  exit 1
fi
down

systemctl start "$service"
# the device starts it
up
told=0
for _ in $(seq 100); do
  if resolvectl domain "$dev" 2> /dev/null | grep -q -F '~.'; then
    told=1
    break
  fi
  sleep 0.1
done
if [ "$told" -ne 1 ]; then
  echo "::error::$unit did not name the tun to systemd-resolved"
  systemctl status --no-pager "$unit" || true
  journalctl --no-pager -u "$unit" -n 30 || true
  exit 1
fi
resolvectl status --no-pager "$dev"
ask "with the unit"
[ "$past" -eq 0 ] || { echo "::error::$past questions left by $way with the unit"; status=1; }
[ "$into" -gt 0 ] || { echo "::error::no question went into the tunnel"; status=1; }
exit "$status"
