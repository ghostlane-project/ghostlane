#!/bin/bash
# Registers the gate runner with the repository, once: run as root with a
# registration token on standard input (Settings, Actions, Runners, "New
# self-hosted runner", or POST /repos/{owner}/{repo}/actions/runners/registration-token;
# it lasts an hour). The token goes to the runner through the environment, not
# the command line. The runner's files stay root's and read-only to the job;
# only its key is the runner user's, to read.
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "run as root" >&2; exit 1; }
base=/var/lib/glgate
url="${GATE_RUNNER_URL:-https://github.com/ghostlane-project/ghostlane}"
name="${GATE_RUNNER_NAME:-gl-gate-1}"

IFS= read -r token
[ -n "${token}" ] || { echo "no token on standard input" >&2; exit 1; }
cd "${base}/runner"
# No update of its own: the directory is read-only to it. runner-update.sh
# (glgate-update.timer) keeps it current.
RUNNER_ALLOW_RUNASROOT=1 ACTIONS_RUNNER_INPUT_TOKEN="${token}" ./config.sh --unattended --url "${url}" \
  --name "${name}" --labels gl-gate --work "${base}/work/_work" --disableupdate --replace
unset token
chown root:root .runner .credentials
chmod 0644 .runner .credentials
chown glgate:glgate .credentials_rsaparams
chmod 0400 .credentials_rsaparams
