#!/usr/bin/env bash
# Says whether a Dependabot pull request may merge by itself.
#
#   scripts/dependabot-merge-ok.sh <head branch>  < commit messages
#
# Exit 0 only when the branch is not a GitHub Actions or Python update and the
# commit messages name at least one update, every one of them a patch update
# (Dependabot writes `update-type: version-update:semver-patch` per dependency).
# Anything else waits for a person.
set -euo pipefail
branch="${1:-}"
case "$branch" in
  dependabot/github_actions/*) echo "an update to a GitHub Action waits for a person"; exit 1 ;;
  dependabot/pip/*) echo "a Python package installed beside a store credential waits for a person"; exit 1 ;;
  dependabot/*) ;;
  *) echo "not a Dependabot branch: ${branch}"; exit 1 ;;
esac
types="$(grep -oE 'update-type: *[A-Za-z:_-]+' | sed -E 's/update-type: *//' | sort -u || true)"
if [ -z "$types" ]; then
  echo "no update type named: waits for a person"
  exit 1
fi
if [ "$types" != "version-update:semver-patch" ]; then
  echo "not only patch updates (${types//$'\n'/, }): waits for a person"
  exit 1
fi
echo "patch updates only"
