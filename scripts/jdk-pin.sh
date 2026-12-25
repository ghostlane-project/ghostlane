#!/usr/bin/env bash
# The Java every job builds with, and the one the desktop packages carry, named
# once: a Temurin JDK as its own release on GitHub has it, by SHA-256. Used by
# .github/actions/setup-jdk, held by scripts/p6-tests/jdk-pin.sh.
#
# Not "the newest 21" of a vendor's API: which bytes that is changes without a
# commit here, and on 2026-12-24 the API was taken offline over a security
# incident and every Mac job stopped with it.
#
# To move it: the release's files at
#   https://github.com/adoptium/temurin21-binaries/releases
# the SHA-256 of each from its own .sha256.txt, compared with the digest GitHub
# shows for the file, and one dry release.
#
#   scripts/jdk-pin.sh url <Linux|Windows|macOS> <X64|ARM64>      where it is
#   scripts/jdk-pin.sh sha256 <Linux|Windows|macOS> <X64|ARM64>   what it must be
JDK_VERSION=21.0.13.1+2

set -euo pipefail
[ $# -eq 3 ] || { echo "usage: jdk-pin.sh url|sha256 <os> <arch>" >&2; exit 2; }
case "$2-$3" in
  Linux-X64)   name=x64_linux;     ext=tar.gz; sha=bb8a93f9ae6e7a693b2b721e85dbeff26ae1a77447985a8d7afcdd9c7cf6222e ;;
  Linux-ARM64) name=aarch64_linux; ext=tar.gz; sha=8c72816a6b308842d5ed1f13e5826b69c567da4784f7238d7e800efa71fe54b1 ;;
  Windows-X64) name=x64_windows;   ext=zip;    sha=bbebea1469996b276683c9299c227b294f85c847039c82633218186a4ad4fbf2 ;;
  macOS-ARM64) name=aarch64_mac;   ext=tar.gz; sha=48067f2b7c958ed104a9d8a5749be7d25220b0a356b4d2d1bcfaab3e16ad0b14 ;;
  macOS-X64)   name=x64_mac;       ext=tar.gz; sha=1b5eff1741bb83d32e2e19aade71452bb42e40f047c01d3e178d438304c9a26d ;;
  *) echo "jdk-pin.sh: no JDK is pinned for $2 $3" >&2; exit 1 ;;
esac
case "$1" in
  url) echo "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-${JDK_VERSION/+/%2B}/OpenJDK21U-jdk_${name}_hotspot_${JDK_VERSION/+/_}.$ext" ;;
  sha256) echo "$sha" ;;
  *) echo "jdk-pin.sh: url or sha256, not $1" >&2; exit 2 ;;
esac
