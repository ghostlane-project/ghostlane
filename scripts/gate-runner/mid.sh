#!/bin/bash
# The gate runner, middle half: uid 0 of a user namespace that maps to the
# runner's user alone, still in the host's network namespace. It starts the
# runner in namespaces of its own (user, network, pid, mount, ipc, uts) and
# gives that network namespace its one way out: slirp4netns, which carries the
# packets through ordinary sockets of this user, where the guard reads them.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"

unshare --user --map-root-user --net --pid --fork --kill-child \
        --mount --mount-proc --ipc --uts "${here}/inner.sh" "$@" &
ns=$!

host_net="$(readlink /proc/self/ns/net)"
for _ in $(seq 100); do
  its_net="$(readlink "/proc/${ns}/ns/net" 2>/dev/null || true)"
  [ -n "${its_net}" ] && [ "${its_net}" != "${host_net}" ] && break
  sleep 0.1
done
[ -n "${its_net:-}" ] && [ "${its_net}" != "${host_net}" ] || { echo "glgate: the runner's network namespace was not made" >&2; kill "${ns}" 2>/dev/null || true; exit 75; }

# No path to the host's loopback (10.0.2.2), no name server of its own: the
# runner asks public resolvers. The sandbox and the seccomp filter are
# slirp4netns' own; it reads packets written by whatever the job runs.
slirp4netns --configure --mtu=1500 --disable-host-loopback --disable-dns \
            --enable-sandbox --enable-seccomp "${ns}" tap0 &
uplink=$!

rc=0
wait "${ns}" || rc=$?
kill "${uplink}" 2>/dev/null || true
wait "${uplink}" 2>/dev/null || true
exit "${rc}"
