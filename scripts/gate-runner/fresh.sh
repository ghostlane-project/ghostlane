#!/bin/bash
# Runs as root before every start of the runner (glgate-fresh.service, which
# the runner's unit requires): the guard must be loaded, and the runner starts
# on an empty work volume of a fixed size. The listener's and the worker's logs of the job before are kept, a
# few small files of them, in a directory the runner's user cannot write.
set -euo pipefail
base=/var/lib/glgate
size=8G

# Never under a running runner: its work volume would be made anew beneath it.
if systemctl is-active --quiet glgate-runner.service; then
  echo "glgate: the runner is active and its work volume is in use" >&2
  exit 1
fi

nft list table inet glgate_guard >/dev/null 2>&1 || { echo "glgate: the guard table is not loaded" >&2; exit 1; }

if mountpoint -q "${base}/work"; then
  if [ -d "${base}/work/_diag" ] && [ ! -L "${base}/work/_diag" ]; then
    keep="${base}/diag/$(date -u +%Y%m%dT%H%M%SZ)"
    n=0
    while IFS= read -r -d '' f; do
      [ "${n}" -lt 12 ] || break
      install -D -m 0600 -- "${f}" "${keep}/$(basename -- "${f}")" && n=$((n + 1))
    done < <(find "${base}/work/_diag" -xdev -maxdepth 1 -type f \( -name '*.log' \) -size -5M -print0 2>/dev/null)
  fi
  umount "${base}/work"
fi
# The newest 15 job logs stay.
find "${base}/diag" -mindepth 1 -maxdepth 1 -type d -printf '%T@ %p\0' 2>/dev/null | sort -z -rn | tail -z -n +16 | cut -z -d' ' -f2- | xargs -0 -r rm -rf --

uid="$(id -u glgate)"; gid="$(id -g glgate)"
truncate -s "${size}" "${base}/work.img"
chmod 0600 "${base}/work.img"
mkfs.ext4 -q -F -m 0 -E "root_owner=${uid}:${gid}" "${base}/work.img"
mount -o loop,nosuid,nodev "${base}/work.img" "${base}/work"
chmod 0700 "${base}/work"
# The unit binds this directory over the runner's own _diag, so it is there first.
install -d -o "${uid}" -g "${gid}" -m 0700 "${base}/work/_diag"
