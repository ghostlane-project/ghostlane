#!/bin/bash -p
# Runs before the first step of every job this runner is handed. The runner
# exists for the release gate's live legs and takes nothing else: a job of
# another event, another workflow or another branch is ended here. Ending it
# means killing the job's worker, because a failed hook alone still lets a
# step marked `if: always()` run.
# The runner does not execute this file: it starts `bash --noprofile --norc -e
# -o pipefail <this file>`, so the `-p` above is not applied and `set -p` cannot
# be turned on once bash has started. What can be done from inside is to start
# over: the file runs itself once more under an empty environment, with only the
# few variables the checks below read, an explicit PATH and `bash -p`.
if [ -z "${GLGATE_HOOK_CLEAN:-}" ]; then
  exec /usr/bin/env -i GLGATE_HOOK_CLEAN=1 PATH=/usr/sbin:/usr/bin:/sbin:/bin \
    GITHUB_REPOSITORY="${GITHUB_REPOSITORY:-}" GITHUB_EVENT_NAME="${GITHUB_EVENT_NAME:-}" \
    GITHUB_WORKFLOW_REF="${GITHUB_WORKFLOW_REF:-}" GITHUB_ACTOR="${GITHUB_ACTOR:-}" \
    GITHUB_RUN_ID="${GITHUB_RUN_ID:-}" \
    /bin/bash --noprofile --norc -p "$0"
fi
export PATH=/usr/sbin:/usr/bin:/sbin:/bin
set -u
allow=/var/lib/glgate/etc/allowed-workflows

refuse() {
  echo "::error::this runner takes the release gate's legs only: $1"
  echo "glgate refused a job: $1 (repository=${GITHUB_REPOSITORY:-} event=${GITHUB_EVENT_NAME:-} workflow=${GITHUB_WORKFLOW_REF:-} actor=${GITHUB_ACTOR:-} run=${GITHUB_RUN_ID:-})" >> /var/lib/glgate/work/_diag/refused.log
  sleep 4
  pkill -KILL -x Runner.Worker
  kill -KILL "${PPID}" 2>/dev/null
  sleep 30
  exit 1
}

[ "${GITHUB_REPOSITORY:-}" = "ghostlane-project/ghostlane" ] || refuse "repository ${GITHUB_REPOSITORY:-unknown}"
case "${GITHUB_EVENT_NAME:-}" in
  workflow_dispatch|schedule|push) ;;
  *) refuse "event ${GITHUB_EVENT_NAME:-unknown}" ;;
esac
[ -n "${GITHUB_WORKFLOW_REF:-}" ] || refuse "no workflow reference"
grep -qxF -- "${GITHUB_WORKFLOW_REF}" "${allow}" || refuse "${GITHUB_WORKFLOW_REF} is not in the runner's list"
echo "glgate: ${GITHUB_WORKFLOW_REF} (${GITHUB_EVENT_NAME})"
