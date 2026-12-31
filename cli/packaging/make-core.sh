#!/usr/bin/env bash
# make-core.sh <rust target>...: makes what the CLI's packages carry and the
# caches did not hold, for each target given: the Core build's ghostlane-engine
# (scripts/build-ghostlane-core-host.sh, under $CORE_OUT, default out/linux).
# What is there already is kept.
#
# A pull request's job restores core-build.yml's cache first and this builds
# what it did not hold; a release restores none and this builds all of it. With
# GITHUB_OUTPUT set it writes engine_built=true|false, which tells a job whether
# there is something to keep.
#
# Needs what that script needs: cmake, clang, lld, llvm, libclang-dev and
# docker; GHOSTLANE_CORE_SRC and GHOSTLANE_MUSL_TOOLCHAIN_DIR name where the
# core's source and the cross compiler go (both default under $TMPDIR).
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
core_out="${CORE_OUT:-$root/out/linux}"

engines=()
for target in "$@"; do
  [ -s "$core_out/bin/$target/ghostlane-engine" ] || engines+=("$target")
done

engine_built=false
if [ "${#engines[@]}" -gt 0 ]; then
  echo "== ghostlane-engine for ${engines[*]}: not there yet"
  bash "$root/scripts/build-ghostlane-core-host.sh" "$core_out" "${engines[@]}"
  engine_built=true
fi
for target in "$@"; do
  [ -s "$core_out/bin/$target/ghostlane-engine" ] || { echo "make-core.sh: no ghostlane-engine for $target" >&2; exit 1; }
done
if [ -n "${GITHUB_OUTPUT:-}" ]; then
  echo "engine_built=$engine_built" >> "$GITHUB_OUTPUT"
fi
