#!/bin/bash
# Puts the newest Actions runner release beside the one in use and switches to
# it between jobs; with no runner yet, it fetches the first. Run as root
# (glgate-update.timer runs it daily). The runner cannot update itself: its
# directory is read-only to it, so that a job cannot change the runner the
# next job starts. GitHub stops handing jobs to a runner about 30 days after a
# newer release, so this must keep working: a leg that waits for a runner and
# never starts is the sign it has not (journalctl -u glgate-update).
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "run as root" >&2; exit 1; }
base=/var/lib/glgate
die() { echo "glgate: $*" >&2; exit 1; }

release="$(curl -fsS -m 30 -H 'Accept: application/vnd.github+json' https://api.github.com/repos/actions/runner/releases/latest)"
tag="$(jq -r '.tag_name // empty' <<<"${release}")"
v="${tag#v}"
[[ "${v}" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "the newest release has no version I can read ('${tag}')"
sum="$(jq -r '.body // empty' <<<"${release}" | grep -o 'BEGIN SHA linux-x64 -->[0-9a-f]\{64\}' | head -1 | grep -o '[0-9a-f]\{64\}$' || true)"
[ -n "${sum}" ] || die "release ${tag} names no checksum for linux-x64; not installing what cannot be checked"

current=""
if [ -L "${base}/runner" ]; then current="$(readlink "${base}/runner")"; current="${current#runner-}"; fi
if [ "${v}" = "${current}" ]; then echo "glgate: runner ${v} is the newest"; exit 0; fi

new="${base}/runner-${v}"
if [ ! -e "${new}/.complete" ]; then
  tmp="$(mktemp -d)"; trap 'rm -rf "${tmp}"' EXIT
  curl -fsSL -m 600 -o "${tmp}/runner.tgz" "https://github.com/actions/runner/releases/download/${tag}/actions-runner-linux-x64-${v}.tar.gz"
  echo "${sum}  ${tmp}/runner.tgz" | sha256sum -c - >/dev/null || die "runner ${v}: the download does not match the published checksum"
  rm -rf "${new}"
  install -d -o root -g root -m 0755 "${new}"
  tar xzf "${tmp}/runner.tgz" -C "${new}" --no-same-owner
  install -d -m 0755 "${new}/_diag"
  chown -R root:root "${new}"
  : > "${new}/.complete"
fi

if [ -n "${current}" ]; then
  # The registration moves with it.
  for f in .runner .credentials .credentials_rsaparams; do
    [ -e "${base}/runner/${f}" ] && cp -a "${base}/runner/${f}" "${new}/${f}"
  done
  if pgrep -u glgate -x Runner.Worker >/dev/null 2>&1; then
    echo "glgate: runner ${v} is ready; a job is running, the switch waits for the next run"
    exit 0
  fi
fi
ln -sfn "runner-${v}" "${base}/runner.new"
mv -T "${base}/runner.new" "${base}/runner"
echo "glgate: runner ${current:-none} -> ${v}"
if systemctl is-active --quiet glgate-runner.service; then systemctl restart glgate-runner.service; fi
# The one before stays for a way back; older ones go.
for d in "${base}"/runner-[0-9]*; do
  case "${d}" in "${new}" | "${base}/runner-${current}") ;; *) rm -rf "${d}" ;; esac
done
