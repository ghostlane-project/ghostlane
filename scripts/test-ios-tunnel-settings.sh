#!/usr/bin/env bash
# What the iPhone's tunnel hands to iOS, and the one request its extension makes
# by itself. On a Mac (NetworkExtension and Network are Apple's).
#
#   1. The tun's routes and names (TunPlatform), the profile's flags
#      (ProfileFlags), and that a file with keys stays out of backups
#      (SecretFile).
#   2. The room keeper's request (LineFetch) against a line and a web server on
#      this machine: it arrives through the line's SOCKS port and nowhere else.
#      With LINE_FETCH_DIRECT=1 the test makes the request the system's usual
#      way instead, and must then fail.
#   3. No other file of the extension opens a URLSession of its own.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
test_dir="$(mktemp -d)"
servers=""
trap 'if [ -n "$servers" ]; then kill "$servers" 2>/dev/null || true; fi; rm -rf "$test_dir"' EXIT

others="$(grep -lE 'URLSession(\.shared|\(configuration)' "$root"/iosApp/PacketTunnel/*.swift | grep -v '/LineFetch\.swift$' || true)"
if [ -n "$others" ]; then
  echo "FAIL: a request beside the line: $others"
  exit 1
fi

xcrun swiftc \
  -parse-as-library \
  "$root/iosApp/PacketTunnel/TunPlatform.swift" \
  "$root/iosApp/PacketTunnel/PhysicalInterface.swift" \
  "$root/iosApp/PacketTunnel/NetworkDiagnostics.swift" \
  "$root/iosApp/PacketTunnel/ProfileFlags.swift" \
  "$root/iosApp/PacketTunnel/SecretFile.swift" \
  "$root/iosApp/Tests/TunnelSettingsTests.swift" \
  -o "$test_dir/tunnel-settings-tests"
"$test_dir/tunnel-settings-tests"

# The system's transport rules hold a tool to https unless its plist says
# otherwise, and the test's server speaks http.
cat > "$test_dir/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
  <key>CFBundleIdentifier</key><string>test.line-fetch</string>
  <key>NSAppTransportSecurity</key><dict><key>NSAllowsArbitraryLoads</key><true/></dict>
</dict></plist>
PLIST
xcrun swiftc \
  -parse-as-library \
  "$root/iosApp/PacketTunnel/LineFetch.swift" \
  "$root/iosApp/PacketTunnel/LineAnswer.swift" \
  "$root/iosApp/PacketTunnel/LineProbeClient.swift" \
  "$root/iosApp/Tests/LineFetchTests.swift" \
  -Xlinker -sectcreate -Xlinker __TEXT -Xlinker __info_plist -Xlinker "$test_dir/Info.plist" \
  -o "$test_dir/line-fetch-tests"

python3 -I "$root/iosApp/Tests/line_fetch_servers.py" "$test_dir/ready" "$test_dir/hits" &
servers=$!
for _ in $(seq 300); do
  [ -s "$test_dir/ready" ] && break
  sleep 0.1
done
read -r socks web address < "$test_dir/ready"
"$test_dir/line-fetch-tests" "$socks" "$web" "$address" "$test_dir/hits"
