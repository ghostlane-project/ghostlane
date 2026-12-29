#!/usr/bin/env bash
# release-secrets.sh NAME...
#
# A run that signs has every secret it is about to use, or stops here with the
# names of those it lacks: a missing one never ends in an unsigned or
# throw-away-signed file that looks like a release. The step that calls this is
# told only whether each is set (HAS_<NAME>=true), never the secret.
# release.yml runs it first in every job that signs or publishes, and
# scripts/test-release-dry.sh holds the list of each job to what the job reads.
set -euo pipefail
[ $# -gt 0 ] || { echo "usage: release-secrets.sh NAME..." >&2; exit 2; }
missing=""
for name in "$@"; do
  has="HAS_$name"
  [ "${!has:-}" = true ] || missing="$missing $name"
done
if [ -n "$missing" ]; then
  echo "::error::this run signs, and these secrets are not set:$missing"
  exit 1
fi
echo "the secrets this job signs with are set: $*"
