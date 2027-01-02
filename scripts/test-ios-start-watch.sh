#!/usr/bin/env bash
# Compiles StartWatch.swift with its test and runs it: when the tunnel extension
# ends a tunnel that iOS gives no network from its start, and how often it may.
# `xcrun` on a Mac; any swift.org toolchain's swiftc elsewhere
# (SWIFTC=/path/to/swiftc).
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
test_dir="$(mktemp -d)"
trap 'rm -rf "$test_dir"' EXIT

swiftc="${SWIFTC:-}"
if [ -z "$swiftc" ]; then
  if command -v xcrun >/dev/null 2>&1; then swiftc="xcrun swiftc"; else swiftc="swiftc"; fi
fi

$swiftc \
  -parse-as-library \
  "$root/iosApp/PacketTunnel/StartWatch.swift" \
  "$root/iosApp/Tests/StartWatchTests.swift" \
  -o "$test_dir/start-watch-tests"
"$test_dir/start-watch-tests"
