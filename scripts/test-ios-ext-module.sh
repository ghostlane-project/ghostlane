#!/usr/bin/env bash
# Compiles the extension's external module loader (iosApp/PacketTunnel/ExtModule.swift)
# with its test (iosApp/Tests/ExtModuleTests.swift), builds the test double module
# (iosApp/Tests/ExtModule/ext-double.c) as a shared library, and runs the test
# against it: the slot's functions found, providers asked, a line started on a
# loopback port, its log and events back, the handle freed.
# `xcrun` on a Mac; any swift.org toolchain's swiftc and a C compiler elsewhere
# (SWIFTC=/path/to/swiftc, CC=/path/to/cc).
#
# ai-generated: the whole file.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
test_dir="$(mktemp -d)"
trap 'rm -rf "$test_dir"' EXIT

swiftc="${SWIFTC:-}"
if [ -z "$swiftc" ]; then
  if command -v xcrun >/dev/null 2>&1; then swiftc="xcrun swiftc"; else swiftc="swiftc"; fi
fi
cc="${CC:-cc}"

case "$(uname -s)" in
  Darwin) lib="$test_dir/libext-double.dylib" ;;
  *) lib="$test_dir/libext-double.so" ;;
esac
$cc -Wall -Wextra -Werror -O2 -U_FORTIFY_SOURCE -D_FORTIFY_SOURCE=2 -shared -fPIC -pthread \
  -o "$lib" "$root/iosApp/Tests/ExtModule/ext-double.c"

$swiftc \
  -parse-as-library \
  "$root/iosApp/PacketTunnel/ExtModule.swift" \
  "$root/iosApp/Tests/ExtModuleTests.swift" \
  -o "$test_dir/ext-module-tests"
mkdir -p "$test_dir/state"
"$test_dir/ext-module-tests" "$lib" "$test_dir/state"
