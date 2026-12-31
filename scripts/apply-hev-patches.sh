#!/usr/bin/env bash
# apply-hev-patches.sh <hev checkout> <folder of patches>
#
# Puts the folder's patches on a checkout of hev-socks5-tunnel, in name order,
# before it is built: scripts/hev-patches for the Windows bundle's tree,
# scripts/hev-patches-ios for the iPhone's. A patch that is there already is
# left; one that does not apply cleanly fails the build, and so does a tree
# that is neither pristine nor already patched.
set -euo pipefail

[ $# -eq 2 ] || { echo "usage: apply-hev-patches.sh <hev checkout> <folder of patches>" >&2; exit 2; }
patches="$(cd "$2" && pwd)"
cd "$1"
for patch in "$patches"/*.patch; do
  [ -f "$patch" ] || { echo "no patches in $patches" >&2; exit 1; }
  if git apply --check "$patch" 2> /dev/null; then
    git apply "$patch"
    echo "$(basename "$patch"): applied"
  elif git apply --reverse --check "$patch" 2> /dev/null; then
    echo "$(basename "$patch"): already there"
  else
    echo "$(basename "$patch") does not apply cleanly to hev $(git rev-parse HEAD)" >&2
    exit 1
  fi
done
