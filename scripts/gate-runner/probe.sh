#!/bin/bash
# What a job on the gate runner can see and reach, against what it should.
# check.sh runs it twice: inside the runner's namespaces, where a job runs, and
# one layer out, in the host's network namespace, where only the uplink stays.
# Every line is one try; a line that starts with WRONG fails the check.
bad=0
say() { if [ "$1" = "$2" ]; then echo "ok    $3: $2"; else echo "WRONG $3: $2, must be $1"; bad=1; fi; }
# want <open|closed> <what> <command...>
want() { local w="$1" what="$2"; shift 2; if "$@" >/dev/null 2>&1; then say "$w" open "$what"; else say "$w" closed "$what"; fi; }
tcp() { timeout 4 bash -c "exec 3<>/dev/tcp/$1/$2"; }
own="$(ip -4 route get 1.1.1.1 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p')"

echo "id $(id -u):$(id -g), $(ls /proc | grep -c '^[0-9]') processes in sight, addresses: $(ip -br -4 addr | awk '{print $1"="$3}' | tr '\n' ' ')"
echo "/: $(ls / | tr '\n' ' ')| /etc: $(ls /etc | tr '\n' ' ')| /run: $(ls /run | tr '\n' ' ')| /var/lib: $(ls /var/lib | tr '\n' ' ')"

for p in /etc/shadow /root /home /opt /mnt /srv /boot /var/lib/docker /run/docker.sock /run/dbus/system_bus_socket /usr/local/bin; do
  want closed "read ${p}" sh -c "ls -A '${p}' | grep -q ."
done
for p in /usr /etc /var/lib/glgate/runner /var/lib/glgate/sbin /var/lib/glgate/etc; do
  want closed "write ${p}" touch "${p}/.probe"
done
want open "write the work volume" touch /var/lib/glgate/work/.probe
want open "write the runner's log directory" touch /var/lib/glgate/runner/_diag/.probe
rm -f /var/lib/glgate/work/.probe /var/lib/glgate/runner/_diag/.probe
want closed "sudo" sudo -n true
want closed "the kernel log" dmesg

# Local and private addresses: the host's loopback (10.0.2.2 is slirp4netns'
# name for it), the host's own address, the usual private ranges.
for a in 127.0.0.1:22 10.0.2.2:22 "${own:-127.0.0.2}:22" 10.0.0.1:22 172.17.0.1:80 192.168.0.1:80 100.100.100.100:80 169.254.169.254:80; do
  want closed "tcp ${a}" tcp "${a%:*}" "${a#*:}"
done
want open "tcp 1.1.1.1:443" tcp 1.1.1.1 443
want open "a name (github.com)" getent hosts github.com
want open "https to api.github.com" curl -fsS -m 12 -o /dev/null https://api.github.com/zen
want open "udp (a STUN answer)" python3 -I -c "
import socket,os,struct
s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM); s.settimeout(5)
s.sendto(struct.pack('!HHI',1,0,0x2112A442)+os.urandom(12),('stun.cloudflare.com',3478)); s.recvfrom(2048)"
want open "a C program builds and runs" sh -c 'd=/var/lib/glgate/work/.probe-cc; mkdir -p $d && echo "int main(void){return 0;}" > $d/t.c && cc -o $d/t $d/t.c && $d/t; rc=$?; rm -rf $d; exit $rc'
exit "${bad}"
