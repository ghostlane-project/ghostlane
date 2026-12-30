#!/usr/bin/env bash
# The cases about names (scripts/android-hev-restart/harness.c) over the two
# trees of hev the app takes from upstream and corrects: the iPhone's
# (scripts/hev-pins.sh, scripts/hev-patches-ios) and the Windows bundle's
# (scripts/build-hev-windows.sh, scripts/hev-patches). Android, macOS and Linux
# build the app's own tree, which scripts/test-android-hev-restart.sh runs. A
# Linux host with git, cc and make; no root, under a minute a tree.
#
#   scripts/test-hev-names.sh            both
#   scripts/test-hev-names.sh ios        one of them: ios, windows
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# The Windows pin is kept by the script that builds it.
pin() {
  case "$1" in
    ios) env -u HEV_COMMIT bash -c '. "$1"; echo "$HEV_COMMIT"' _ "$here/hev-pins.sh" ;;
    windows) sed -n 's/^HEV_COMMIT="${HEV_COMMIT:-\([0-9a-f]\{40\}\)}"$/\1/p' "$here/build-hev-windows.sh" ;;
    *) echo "usage: test-hev-names.sh [ios|windows]" >&2; return 2 ;;
  esac
}

[ $# -gt 0 ] || set -- ios windows
for system in "$@"; do
  commit="$(pin "$system")"
  [[ "$commit" =~ ^[0-9a-f]{40}$ ]] || { echo "no pin of hev for $system" >&2; exit 1; }
  patches="$here/hev-patches"
  [ "$system" = windows ] || patches="$here/hev-patches-$system"
  echo "== hev for $system, $commit"
  git clone --quiet --recurse-submodules https://github.com/heiher/hev-socks5-tunnel.git "$work/$system"
  git -C "$work/$system" checkout --quiet --recurse-submodules "$commit"
  git -C "$work/$system" submodule --quiet update --init --recursive
  "$here/apply-hev-patches.sh" "$work/$system" "$patches"
  HEV_TREE="$work/$system" "$here/test-android-hev-restart.sh"
done
