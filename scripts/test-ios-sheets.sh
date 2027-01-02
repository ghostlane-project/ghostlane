#!/usr/bin/env bash
# test-ios-sheets.sh <iosApp.app> <work-dir>: a sheet of the app, closed by short swipes in an iPhone simulator.
#
# The app is the one built for the simulator; the swipes and what they should do stand in ios-ui/SheetSwipeTest.swift.
# Each swipe prints a line; the run leaves with 1 after one that did not do what it should. Needs Xcode. bash 3.2 safe.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
app="$1"
work="$2"
mkdir -p "$work"
work="$(cd "$work" && pwd)"
: > "$work/swipes.txt"

udid="$(xcrun simctl list devices available -j | "${PYTHON:-python3}" -I -c '
import json, re, sys
found = []
for runtime, devices in json.load(sys.stdin)["devices"].items():
    version = re.search(r"iOS-(\d+)-(\d+)", runtime)
    for device in devices:
        if version and device["name"].startswith("iPhone"):
            found.append(([int(n) for n in version.groups()], device["name"], device["udid"]))
if not found:
    sys.exit("no available iPhone simulator")
best = max(found, key=lambda one: one[0])
print("simulator: iOS %d.%d, %s" % (*best[0], best[1]), file=sys.stderr)
print(best[2])')"
xcrun simctl bootstatus "$udid" -b > "$work/boot.log" 2>&1 || { tail -n 5 "$work/boot.log"; exit 1; }
xcrun simctl install "$udid" "$app"

rc=0
TEST_RUNNER_OUT="$work" xcodebuild test -project "$ROOT/scripts/ios-ui/SheetSwipes.xcodeproj" -scheme SheetSwipes \
  -destination "id=$udid" -derivedDataPath "$work/derived" > "$work/xcodebuild.log" 2>&1 || rc=$?
cat "$work/swipes.txt"
if [ "$rc" -ne 0 ]; then
  grep -E 'error:|\*\* ' "$work/xcodebuild.log" | head -n 40 || true
  exit 1
fi
[ -s "$work/swipes.txt" ] || { echo "no swipe was made"; tail -n 40 "$work/xcodebuild.log"; exit 1; }
