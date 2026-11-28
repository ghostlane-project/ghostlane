#!/usr/bin/env bash
# build-ghostlane-router.sh: the core's engine for routers.
#
#   build-ghostlane-router.sh <output-dir> <rust target>...
#   build-ghostlane-router.sh --supported
#   build-ghostlane-router.sh --env <rust target>
#
# The targets are the router ones (openspec change ghostlane-router-client):
#   mipsel-unknown-linux-musl    most cheap routers: Keenetic, OpenWrt (MT7621)
#   aarch64-unknown-linux-musl   ARM routers
# build-ghostlane-core-host.sh builds the desktop and server targets with the
# pin's stable toolchain; these need a pinned nightly (mipsel is tier 3:
# -Zbuild-std), musl.cc's cross compilers (soft-float for mipsel) and flags
# the core itself knows. So the recipe lives in the core, in
# scripts/ghostlane/router-build.sh (xray-rust, from p6/t/router-atomics), and
# this script runs it from the core's checkout at the pin in
# scripts/ghostlane-core-pin.sh or at GHOSTLANE_CORE_PIN_OVERRIDE.
#
# Per target, under <output-dir> (what router-build.sh writes):
#   bin/<target>/ghostlane-engine       stripped, static, with the rooms
#   symbols/<target>/ghostlane-engine   the same before the strip
#   report/<target>.txt                 BUILD, SIZE, LINK and VERSION lines
# The engine's `version` is run under qemu-user, and the rooms and BoringSSL
# must be in it.
#
#   --supported          prints yes when the core commit carries the router
#                        recipe, no when it does not (a pin older than the
#                        router atomics: move the pin, or dispatch with a
#                        pin=<sha> that has it). Exit 0 either way.
#   --env <target>       prints, for `eval`, the cross environment of the same
#                        recipe for building another crate for the target (the
#                        CLI: cli/packaging/router/build-router.sh).
#
# GHOSTLANE_CORE_SRC is the core's checkout (default <output-dir>/src, or
# ${TMPDIR:-/tmp}/ghostlane-router-core for --supported and --env).
# ROUTER_TOOLCHAINS, ROUTER_JOBS, ROUTER_TARGET_DIR, QEMU_MIPSEL and
# QEMU_AARCH64 reach router-build.sh as they are.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RECIPE="scripts/ghostlane/router-build.sh"

usage() {
  sed -n '3,6p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//' >&2
  exit 2
}

GHOSTLANE_CORE_COMMIT=""
GHOSTLANE_CORE_REPO=""
resolve() {
  local env_file
  env_file="$(mktemp)"
  bash "$HERE/ghostlane-core-resolve.sh" "${GHOSTLANE_CORE_PIN_OVERRIDE:-}" > "$env_file"
  GHOSTLANE_CORE_COMMIT="$(sed -n 's/^GHOSTLANE_CORE_COMMIT=//p' "$env_file")"
  GHOSTLANE_CORE_REPO="$(sed -n 's/^GHOSTLANE_CORE_REPO=//p' "$env_file")"
  rm -f "$env_file"
}

# checkout <dir>: the core at the commit, fetched once.
checkout() {
  local src="$1"
  if [ "$(git -C "$src" rev-parse HEAD 2>/dev/null || true)" != "$GHOSTLANE_CORE_COMMIT" ]; then
    rm -rf "$src"
    git init -q "$src"
    git -C "$src" fetch -q --depth 1 "https://github.com/${GHOSTLANE_CORE_REPO}.git" "$GHOSTLANE_CORE_COMMIT"
    git -C "$src" -c advice.detachedHead=false checkout -q FETCH_HEAD
  fi
  test "$(git -C "$src" rev-parse HEAD)" = "$GHOSTLANE_CORE_COMMIT"
}

need_recipe() {
  [ -f "$1/$RECIPE" ] && return 0
  echo "build-ghostlane-router.sh: the core at $GHOSTLANE_CORE_COMMIT has no $RECIPE: the router build needs xray-rust's router atomics (p6/t/router-atomics); move the pin, or set GHOSTLANE_CORE_PIN_OVERRIDE to a commit that has them" >&2
  return 1
}

case "${1:-}" in
--supported)
  [ $# -eq 1 ] || usage
  resolve
  src="${GHOSTLANE_CORE_SRC:-${TMPDIR:-/tmp}/ghostlane-router-core}"
  checkout "$src"
  if [ -f "$src/$RECIPE" ]; then echo yes; else echo no; fi
  ;;
--env)
  [ $# -eq 2 ] || usage
  resolve
  src="${GHOSTLANE_CORE_SRC:-${TMPDIR:-/tmp}/ghostlane-router-core}"
  checkout "$src" >&2
  need_recipe "$src"
  bash "$src/$RECIPE" --env "$2"
  ;;
"" | -*) usage ;;
*)
  [ $# -ge 2 ] || usage
  out="$1"
  shift
  mkdir -p "$out"
  out="$(cd "$out" && pwd)"
  resolve
  src="${GHOSTLANE_CORE_SRC:-$out/src}"
  checkout "$src"
  need_recipe "$src"
  echo "PIN $GHOSTLANE_CORE_COMMIT (router build$([ -z "${GHOSTLANE_CORE_PIN_OVERRIDE:-}" ] || echo ", an override of the pin"))"
  bash "$src/$RECIPE" "$out" "$@"
  for target in "$@"; do
    bash "$src/$RECIPE" --version "$out" "$target"
    # the engine says the commit it was built from
    if ! grep -q "\"pin\":\"$GHOSTLANE_CORE_COMMIT\"" "$out/report/$target.txt"; then
      echo "build-ghostlane-router.sh: the $target engine does not say pin $GHOSTLANE_CORE_COMMIT" >&2
      grep '^VERSION' "$out/report/$target.txt" >&2 || true
      exit 1
    fi
  done
  ;;
esac
