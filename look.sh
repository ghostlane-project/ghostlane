#!/usr/bin/env bash
# Whose resolver does the system ask while the console version's rules are in?
# The same rules and table as cli/crates/gl-routes lays, on a tun nobody reads;
# what matters is only by which interface each question leaves.
set -u
dev=$(ip -4 route show default | awk '{print $5; exit}'); own=$(ip -4 -o addr show dev "$dev" | awk '{split($4,a,"/"); print a[1]; exit}')
echo "RESULT | $(. /etc/os-release; echo $PRETTY_NAME) | $(resolvectl --version | head -1) | way out $dev | resolv.conf: $(grep -m1 ^nameserver /etc/resolv.conf)"
echo "RESULT | resolvers by link: $(resolvectl dns | tr '\n' ';')"
up() {
  python3 hold.py >/tmp/held & holder=$!; for _ in $(seq 30); do ip link show ghostlane0 >/dev/null 2>&1 && break; sleep 0.1; done
  ip addr add 198.18.0.1/30 dev ghostlane0; ip link set ghostlane0 up
  ip route add default dev ghostlane0 table 2022
  for a in $(ip -4 -o addr show scope global | grep -v ghostlane0 | awk '{split($4,x,"/"); print x[1]}'); do ip rule add from "$a" lookup main priority 8990; done
  ip rule add uidrange 64000-64000 lookup main priority 9000
  ip rule add lookup 2022 priority 9010
}
down() { ip rule del priority 9010; ip rule del priority 9000; while ip rule del priority 8990 2>/dev/null; do :; done; kill "$holder"; }
ask() { # what, command with NAME in it
  local name="q$RANDOM$RANDOM.example.com" out=/tmp/cap-out tun=/tmp/cap-tun
  resolvectl flush-caches
  timeout 7 tcpdump -lni "$dev" port 53 >$out 2>/dev/null & local a=$!; timeout 7 tcpdump -lni ghostlane0 port 53 >$tun 2>/dev/null & local b=$!
  sleep 1.5; timeout 4 bash -c "${2//NAME/$name}" >/dev/null 2>&1; wait "$a" "$b"
  echo "RESULT | $1 | past the tunnel: $(grep -c "$name" $out) questions $(grep -m1 "$name" $out | awk '{print "to",$5}') | into the tunnel: $(grep -c "$name" $tun) $(grep -m1 "$name" $tun | awk '{print "to",$5}')"
}
up
echo "RESULT | routes: to 1.1.1.1 $(ip route get 1.1.1.1 | head -1) ; to 192.168.77.1 $(ip route get 192.168.77.1 | head -1)"
ask "an ordinary program, by the system" "getent ahosts NAME"
ask "a program that asks 1.1.1.1 itself" "dig +tries=1 +time=2 @1.1.1.1 NAME"
resolvectl dns ghostlane0 1.1.1.1; resolvectl domain ghostlane0 '~.'; resolvectl default-route ghostlane0 true
echo "RESULT | link: $(ip -br link show ghostlane0) ; $(resolvectl status ghostlane0 | tr -s "\n " " " | cut -c1-200)"
ask "with the tunnel named to the system's resolver, an ordinary program" "getent ahosts NAME"
resolvectl domain ghostlane0 ''; resolvectl default-route ghostlane0 true
ask "named, but without the catch-all" "getent ahosts NAME"
resolvectl domain ghostlane0 '~.'
ask "a program of root with the catch-all, IPv4 only" "getent ahostsv4 NAME"
sudo -u nobody bash -c "resolvectl dns ghostlane0 9.9.9.9" >/tmp/deny 2>&1; echo "RESULT | an ordinary user naming a resolver: exit $? $(head -c 150 /tmp/deny)"
setpriv --reuid 64000 --regid 64000 --clear-groups --inh-caps +net_admin --ambient-caps +net_admin resolvectl dns ghostlane0 9.9.9.9 >/tmp/deny 2>&1 </dev/null; echo "RESULT | the service's user with CAP_NET_ADMIN naming a resolver: exit $? $(head -c 150 /tmp/deny)"
resolvectl revert ghostlane0; down
resolvectl flush-caches; getent ahosts example.com >/dev/null && echo "RESULT | after: names work as before"
