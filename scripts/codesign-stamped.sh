#!/usr/bin/env bash
# codesign, tried again when Apple's timestamp server is away.
#   codesign-stamped.sh <codesign arguments>
#
# "The timestamp service is not available" is that server not answering for a
# minute. It failed the Intel macOS build of a release with nothing wrong in
# the build (release run 46671867680, 2026-12-01). Only that answer is tried
# again: CODESIGN_TRIES times in all (default 5), CODESIGN_WAIT seconds apart
# (default 30). Any other failure is the signing's own and ends at once, with
# what codesign said.
set -euo pipefail
tries="${CODESIGN_TRIES:-5}"
pause="${CODESIGN_WAIT:-30}"
n=1
while :; do
  if said="$(codesign "$@" 2>&1)"; then
    [ -z "$said" ] || printf '%s\n' "$said"
    exit 0
  fi
  printf '%s\n' "$said" >&2
  case "$said" in
    *"timestamp service is not available"*) ;;
    *) exit 1 ;;
  esac
  if [ "$n" -ge "$tries" ]; then
    echo "codesign-stamped: the timestamp service did not answer in $tries tries" >&2
    exit 1
  fi
  echo "codesign-stamped: no timestamp service, try $n of $tries; waiting $pause s" >&2
  sleep "$pause"
  n=$((n + 1))
done
