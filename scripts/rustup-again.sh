#!/usr/bin/env bash
# rustup, asked again when a download fails.
#
# rustup reads a toolchain's manifest in one try. On 2026-12-30 a build machine
# could not look up static.rust-lang.org for a moment, and the release of
# 1.0.564 lost its Mac build for Intel there, in its first minute.
#
#   scripts/rustup-again.sh toolchain install <toolchain> [...]
#   scripts/rustup-again.sh target add <target>
#
# The arguments are rustup's own. Five tries, with the pauses below between
# them (RUSTUP_PAUSES, in seconds); the last answer is the script's.
set -uo pipefail
answer=0
for pause in ${RUSTUP_PAUSES-5 15 30 60} last; do
  rustup "$@" && exit 0
  answer=$?
  [ "$pause" = last ] && break
  echo "rustup $1 $2 failed ($answer): again in $pause s" >&2
  sleep "$pause"
done
echo "rustup $1 $2 failed every time" >&2
exit "$answer"
