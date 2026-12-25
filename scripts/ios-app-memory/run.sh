#!/usr/bin/env bash
# The app's own memory in an iPhone simulator: the real home screen over a
# tunnel that is not there, one launch per leg, a sample every ten seconds.
# No phone, no server, no secret.
#
#   run.sh <shared-ui-framework-dir> <compose-resources-dir> <out-dir>
#
# <shared-ui-framework-dir> holds SharedUI.framework linked with
# -Polcbox.memoryProbe=true; <compose-resources-dir> is the output of
# :sharedUI:iosSimulatorArm64AggregateResources (it holds composeResources/).
# LEGS (default "home idle logs gc") and LEG_SECONDS (default 600) narrow a run.
# Needs Xcode on an Apple silicon Mac and python3. bash 3.2 safe.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ID=org.proofkit.memoryprobe
LEGS="${LEGS:-home idle logs gc}"
LEG_SECONDS="${LEG_SECONDS:-600}"

[ "$#" -eq 3 ] || { echo "usage: run.sh <framework-dir> <resources-dir> <out-dir>" >&2; exit 2; }
shared="$(cd "$1" && pwd)"
resources="$(cd "$2" && pwd)"
mkdir -p "$3"
out="$(cd "$3" && pwd)"
[ -d "$shared/SharedUI.framework" ] || { echo "no SharedUI.framework in $shared" >&2; exit 1; }
[ -d "$resources/composeResources" ] || { echo "no composeResources in $resources" >&2; exit 1; }

app="$out/build/MemoryProbe.app"
rm -rf "$app"
mkdir -p "$app/compose-resources"
cp "$HERE/Info.plist" "$app/Info.plist"
cp -R "$resources/composeResources" "$app/compose-resources/"
xcrun -sdk iphonesimulator swiftc -target arm64-apple-ios15.0-simulator -parse-as-library -O \
  "$HERE/Probe.swift" -o "$app/MemoryProbe" -F "$shared" -framework SharedUI -Xlinker -ObjC \
  -lresolv -lc++ -lz -framework Security -framework SystemConfiguration -framework UIKit -framework SwiftUI \
  -framework CoreGraphics -framework CoreText -framework QuartzCore -framework Metal \
  -framework AVFoundation -framework NetworkExtension -framework Combine -framework UniformTypeIdentifiers
codesign --force --sign - "$app"

# The newest iOS runtime's first available iPhone, as the app's room check picks it.
udid="$(xcrun simctl list devices available -j | python3 -I -c '
import json, re, sys
best = None
for runtime, entries in json.load(sys.stdin)["devices"].items():
    m = re.search(r"SimRuntime\.iOS-(\d+)-(\d+)(?:-(\d+))?$", runtime)
    if not m:
        continue
    version = tuple(int(x or 0) for x in m.groups())
    phones = [d for d in entries if d.get("isAvailable", True) and d["name"].startswith("iPhone")]
    if phones and (best is None or version > best[0]):
        best = (version, phones[0]["udid"], phones[0]["name"])
if best is None:
    sys.exit("no available iPhone simulator")
print(best[1])
sys.stderr.write("simulator: %s (iOS %s)\n" % (best[2], ".".join(map(str, best[0]))))
')"
xcrun simctl bootstatus "$udid" -b > "$out/boot.log" 2>&1 || { tail -n 20 "$out/boot.log"; exit 1; }
xcrun simctl install "$udid" "$app"

failed=0
for leg in $LEGS; do
  echo "== leg $leg"
  : > "$out/$leg.out"
  : > "$out/$leg.err"
  launched="$(SIMCTL_CHILD_GL_PROBE_LEG="$leg" xcrun simctl launch --terminate-running-process \
    --stdout="$out/$leg.out" --stderr="$out/$leg.err" "$udid" "$ID")"
  echo "$launched"
  # "org.proofkit.memoryprobe: 12345": a simulator's process is the Mac's own.
  pid="${launched##* }"
  if ! python3 -I "$HERE/memory.py" sample "$leg" "$pid" "$udid" "$LEG_SECONDS" "$out"; then
    failed=1
    echo "-- the end of $leg's output"
    tail -n 30 "$out/$leg.out"
    echo "-- the end of $leg's errors"
    tail -n 60 "$out/$leg.err"
  fi
  xcrun simctl terminate "$udid" "$ID" > /dev/null 2>&1 || true
done
exit "$failed"
