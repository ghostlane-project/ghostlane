#!/usr/bin/env bash
# When the iPhone's tunnel asks its server whether it is there, and which server the
# session goes over to when it is not (iosApp/PacketTunnel/SpareLines.swift): compiled with
# its test (iosApp/Tests/LineMoveTests.swift) by xcrun on a Mac, by any swift.org
# toolchain's swiftc elsewhere (SWIFTC=/path/to/swiftc), and run. Nothing is dialled.
#
#   scripts/p6-tests/ios-line-move.sh [root]     root defaults to the repository
# Needs bash. With no Swift toolchain it fails on CI and skips elsewhere.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

swiftc="${SWIFTC:-}"
if [ -z "$swiftc" ]; then
  if command -v xcrun >/dev/null 2>&1; then
    swiftc="xcrun swiftc"
  elif command -v swiftc >/dev/null 2>&1; then
    swiftc="swiftc"
  elif [ -x /usr/share/swift/usr/bin/swiftc ]; then
    swiftc=/usr/share/swift/usr/bin/swiftc
  fi
fi
if [ -z "$swiftc" ]; then
  if [ -n "${CI:-}" ]; then
    echo "FAIL no Swift toolchain on this runner"
    exit 1
  fi
  echo "SKIP the line move's Swift test: no Swift toolchain here (SWIFTC=/path/to/swiftc runs it)"
  exit 0
fi

$swiftc -swift-version 6 -parse-as-library -o "$tmp/move-test" \
  "$root/iosApp/PacketTunnel/SpareLines.swift" "$root/iosApp/Tests/LineMoveTests.swift"
"$tmp/move-test"
