#!/usr/bin/env bash
# Compiles RoomList.swift, RoomMemoryRecord.swift and RoomHandover.swift with their test and runs
# it, then DeviceHeaders.swift with its own, and RoomGuests.swift with its own (a Mac): what the room keeper reads of a
# list, and how its refresh names the device and reads a host's refusal. Then
# ListCrypt.swift, which opens a list that answers encrypted, against the
# crypt1 vectors, where the toolchain has CommonCrypto (a Mac: both CI jobs
# that run this script are on one; a swift.org toolchain elsewhere says it
# skipped it, and RoomListTests covers where the opener stands). Then
# scripts/test-ios-tun-arrangement.sh, from here because both CI jobs that
# run this script are the ones that have to run it too: the extension's
# (TunArrangement.swift) and the shared Kotlin's (the configs it reads).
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
  "$root/iosApp/PacketTunnel/RoomList.swift" \
  "$root/iosApp/PacketTunnel/RoomMemoryRecord.swift" \
  "$root/iosApp/PacketTunnel/RoomHandover.swift" \
  "$root/iosApp/Tests/RoomListTests.swift" \
  -o "$test_dir/room-list-tests"
"$test_dir/room-list-tests"

# The root is read by the test: it holds the Swift copy to the Kotlin it copies.
$swiftc \
  -parse-as-library \
  "$root/iosApp/PacketTunnel/DeviceHeaders.swift" \
  "$root/iosApp/Tests/DeviceHeadersTests.swift" \
  -o "$test_dir/device-headers-tests"
"$test_dir/device-headers-tests" "$root"

# The room guest's file: its backup mark is Apple's, so only on a Mac.
if [ "$(uname -s)" = Darwin ]; then
  $swiftc \
    -parse-as-library \
    "$root/iosApp/PacketTunnel/RoomGuests.swift" \
    "$root/iosApp/Tests/RoomGuestsTests.swift" \
    -o "$test_dir/room-guests-tests"
  "$test_dir/room-guests-tests"
else
  echo "room guests: skipped, not a Mac"
fi

# The list key: CommonCrypto's AES-CBC and HMAC, so only where it is, and
# always on a Mac, where a failure to build it is a failure. The root is read
# by the test: the vectors are the Kotlin's and the CLI's.
printf 'import CommonCrypto\n' > "$test_dir/probe.swift"
if [ "$(uname -s)" = Darwin ] || $swiftc -typecheck "$test_dir/probe.swift" >/dev/null 2>&1; then
  $swiftc \
    -parse-as-library \
    "$root/iosApp/PacketTunnel/ListCrypt.swift" \
    "$root/iosApp/PacketTunnel/RoomList.swift" \
    "$root/iosApp/Tests/ListCryptTests.swift" \
    -o "$test_dir/list-crypt-tests"
  "$test_dir/list-crypt-tests" "$root"
else
  echo "list crypt: skipped, this toolchain has no CommonCrypto (a Mac's has)"
fi

# What owns the tun, decided from the configs the app writes.
"$root/scripts/test-ios-tun-arrangement.sh"

# The messages of a session with groups.
"$root/scripts/test-ios-groups-messages.sh"

# A tunnel that iOS gives no network from its start.
"$root/scripts/test-ios-start-watch.sh"
