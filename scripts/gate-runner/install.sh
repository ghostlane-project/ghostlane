#!/bin/bash
# Installs the release gate's own runner on a Linux host (x86-64, systemd 257
# or newer, nftables, slirp4netns, util-linux' unshare): its user, its file
# tree, the guard on its traffic and its units. Run as root from this
# directory; running it again puts the files in place anew and changes nothing
# else. It does not register the runner (register.sh) and starts nothing but
# the guard. docs/dev/release-gate.md, "Where the legs run", is the manual.
#
# The runner serves a public repository, so the host is protected from the
# job, not the other way round:
#   - the job runs as an unprivileged user of its own, uid 0 only inside user
#     namespaces that map to that user alone;
#   - it sees a root of its own: the system's programs read-only, the
#     certificate stores, the runner read-only, a work volume of a fixed size
#     that is made anew before every job, and nothing else of the host;
#   - it has a network namespace of its own; the one way out is slirp4netns,
#     and the guard (an nftables table that matches this user's sockets only)
#     lets those packets reach public IPv4 addresses through the uplink and
#     nothing else: no address of the host, no container, no tunnel, no
#     private range;
#   - the runner takes one job and exits, and the job-started hook ends every
#     job that is not a workflow in allowed-workflows.
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "run as root" >&2; exit 1; }
here="$(cd "$(dirname "$0")" && pwd)"
base=/var/lib/glgate

for tool in nft slirp4netns unshare mkfs.ext4 jq curl; do
  command -v "${tool}" >/dev/null || { echo "missing: ${tool}" >&2; exit 1; }
done

id glgate >/dev/null 2>&1 || useradd --system --home-dir "${base}" --no-create-home --shell /sbin/nologin --comment "Ghostlane gate runner" glgate
install -d -o root -g root -m 0755 "${base}" "${base}/sbin" "${base}/etc" "${base}/root" "${base}/work"
install -d -o root -g root -m 0700 "${base}/diag"
install -o root -g root -m 0755 "${here}"/{outer,mid,inner,job-started,fresh,probe,check,register,runner-update}.sh "${base}/sbin/"
install -o root -g root -m 0644 "${here}/allowed-workflows" "${base}/etc/"

uplink="$(ip -4 route show default | sed -n 's/.* dev \([^ ]*\).*/\1/p' | head -1)"
[ -n "${uplink}" ] || { echo "no default route, so no uplink interface to name in the guard" >&2; exit 1; }
sed -e "s/@UID@/$(id -u glgate)/" -e "s/@UPLINK@/${uplink}/" "${here}/guard.nft.in" > "${base}/etc/guard.nft"
chmod 0644 "${base}/etc/guard.nft"

# The root the unit runs in: mount points and the few files of /etc a program
# needs. The unit binds the host's /usr and certificate stores over them.
r="${base}/root"
install -d -m 0755 "${r}"/{usr,etc,proc,sys,dev,run,tmp,var/tmp} "${r}${base}"/{sbin,etc,runner,work} \
  "${r}"/etc/{pki/tls/certs,pki/tls/openssl.d,pki/ca-trust/extracted,crypto-policies,alternatives,ld.so.conf.d,ssl}
for l in bin sbin lib lib64; do [ -L "${r}/${l}" ] || ln -s "usr/${l}" "${r}/${l}"; done
[ -L "${r}/etc/ssl/certs" ] || ln -s ../pki/tls/certs "${r}/etc/ssl/certs"
for f in pki/tls/openssl.cnf pki/tls/ct_log_list.cnf pki/tls/fips_local.cnf ld.so.cache ld.so.conf; do [ -e "${r}/etc/${f}" ] || : > "${r}/etc/${f}"; done
printf 'root:x:0:0:root:%s/work/home:/bin/bash\nnobody:x:65534:65534:nobody:/:/sbin/nologin\n' "${base}" > "${r}/etc/passwd"
printf 'root:x:0:\nnobody:x:65534:\n' > "${r}/etc/group"
printf '127.0.0.1 localhost\n' > "${r}/etc/hosts"
printf 'passwd: files\ngroup: files\nhosts: files dns\n' > "${r}/etc/nsswitch.conf"
# Public resolvers: the host's own may be a local or a private address, which
# the guard does not let this user reach.
[ -e "${r}/etc/resolv.conf" ] || printf 'nameserver 1.1.1.1\nnameserver 8.8.8.8\noptions timeout:2 attempts:2\n' > "${r}/etc/resolv.conf"

install -o root -g root -m 0644 "${here}"/glgate-{guard,fresh,runner,update}.service "${here}/glgate-update.timer" /etc/systemd/system/
systemctl daemon-reload
systemctl enable --now glgate-guard.service
systemctl enable --now glgate-update.timer

cat <<NEXT
installed. Next, as root:
  ${base}/sbin/runner-update.sh          the newest runner release, checked against its published checksum
  ${base}/sbin/register.sh               reads a registration token on standard input (repository Settings, Actions, Runners)
  ${base}/sbin/check.sh                  proves the sandbox
  systemctl enable --now glgate-runner.service
The unit's MemoryMax and AllowedCPUs are this project's host's; fit them to another host.
NEXT
