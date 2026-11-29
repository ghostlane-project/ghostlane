#!/bin/bash
# The gate runner, outer half. It runs as the runner's own user in the host's
# network namespace, inside the unit's file and device sandbox, and does two
# things: it proves the guard holds, and it steps into a user namespace of its
# own where the uplink (slirp4netns) and the runner's namespaces are made.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"

# The guard (glgate-guard.service) lets this user reach public IPv4 addresses
# through the uplink interface and nothing else. sshd listens on every address
# of the host, so a connection that opens means the guard is not loaded.
if timeout 3 bash -c 'exec 3<>/dev/tcp/127.0.0.1/22' 2>/dev/null; then
  echo "glgate: the host's own addresses answer this user, so the guard is not loaded; not starting" >&2
  exit 78
fi

exec unshare --user --map-root-user "${here}/mid.sh" "$@"
