#!/usr/bin/env bash
# Compiles GroupsMessages.swift with its test and runs it: what the packet
# tunnel's extension reads of the app's messages about a session's groups, and
# the bound on what it sends back. `xcrun` on a Mac; any swift.org toolchain's
# swiftc elsewhere (SWIFTC=/path/to/swiftc).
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
  "$root/iosApp/PacketTunnel/GroupsMessages.swift" \
  "$root/iosApp/PacketTunnel/SecretFile.swift" \
  "$root/iosApp/Tests/GroupsMessagesTests.swift" \
  -o "$test_dir/groups-messages-tests"
"$test_dir/groups-messages-tests"
