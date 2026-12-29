#!/usr/bin/env bash
# desktop-check-os: macos
# desktop-check-paths: sharedUI/src/jvmMain/kotlin/org/olcbox/app/desktop/MacAppKit.kt sharedUI/src/jvmMain/kotlin/org/olcbox/app/desktop/DockPresence.kt sharedUI/src/jvmTest/kotlin/org/olcbox/app/desktop/MacAppKitRealTest.kt sharedUI/src/jvmMain/kotlin/org/olcbox/app/vpn/desktop/MacNativeBridge.kt desktopApp/nativebridge/OlcboxTunnelDaemon.swift
#
# The Mac app's way out of the Dock, proved on a real macOS: MacAppKitRealTest
# (which this script runs and holds to: every test run, none skipped, none
# failed) sets the accessory activation policy through the code the app uses,
# reads it back from the application object and from NSRunningApplication (the
# system's record of the process), sets the regular policy and reads both
# again. A call that did nothing leaves the readings where they were. The app's
# appearance, set through the same bridge, is read back the same way.
#
# The bridge is built here with the Gradle task's own swiftc line
# (desktopApp/gradle/native-macos.gradle.kts, buildMacosTunnelDaemonBridge),
# because the sharedUI tests do not depend on the desktop app's build, and
# handed to the test as OLCBOX_NATIVE_BRIDGE. The script then reads the
# library's exports, so an old one cannot pass for this one.
#
# It needs no engine and no network. Run by rust-desktop.yml on the macOS leg:
#   bash scripts/desktop-checks/mac-dock.sh
# with DESKTOP_CHECK_OS and DESKTOP_CHECK_WORK as proxy.sh has them.
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "$here/../.." && pwd)"

os="${DESKTOP_CHECK_OS:?macos: DESKTOP_CHECK_OS}"
work="${DESKTOP_CHECK_WORK:?a directory for this check alone: DESKTOP_CHECK_WORK}"
mkdir -p "$work"
summary="${GITHUB_STEP_SUMMARY:-/dev/null}"
say() { echo "mac-dock: $*"; }
die() { echo "mac-dock: $*" >&2; echo "- mac-dock: $*" >> "$summary"; exit 1; }
[ "$os" = macos ] || die "this check is for macOS, not $os"

py=""
for candidate in python3 python; do
  if command -v "$candidate" > /dev/null && "$candidate" -c 'import sys; sys.exit(sys.version_info < (3, 8))' 2> /dev/null; then
    py="$candidate"
    break
  fi
done
[ -n "$py" ] || die "no Python 3"

bridge="$work/libolcboxtunneld.dylib"
swiftc -O -target "$(uname -m)-apple-macos13.0" -emit-library \
  -framework ServiceManagement -framework AppKit -framework Foundation \
  -o "$bridge" "$root/desktopApp/nativebridge/OlcboxTunnelDaemon.swift" || die "swiftc did not build the bridge"
nm -gU "$bridge" > "$work/exports.txt" || die "nm could not read the bridge"
for symbol in olcbox_dock_request olcbox_dock_policy olcbox_dock_app_policy olcbox_appearance_set olcbox_appearance; do
  grep -q " _$symbol\$" "$work/exports.txt" || die "the bridge does not export $symbol"
done
say "bridge built: $bridge"

# --rerun: what the test reads is no input Gradle knows of, and a result from
# the build cache ran nothing.
results="$root/sharedUI/build/test-results/jvmTest"
class=org.olcbox.app.desktop.MacAppKitRealTest
rm -f "$results/TEST-$class.xml"
set +e
(
  cd "$root"
  MAC_DOCK_CHECK=1 OLCBOX_NATIVE_BRIDGE="$bridge" ./gradlew :sharedUI:jvmTest --rerun --tests "$class" --stacktrace
)
gradle=$?
set -e

source="$root/sharedUI/src/jvmTest/kotlin/org/olcbox/app/desktop/MacAppKitRealTest.kt"
verdict="$("$py" -I - "$results/TEST-$class.xml" "$source" <<'PY'
import re, sys
import xml.etree.ElementTree as ET
xml, source = sys.argv[1], sys.argv[2]
written = len(re.findall(r"^\s*@Test\b", open(source, encoding="utf-8").read(), re.M))
try:
    suite = ET.parse(xml).getroot()
except (OSError, ET.ParseError) as e:
    sys.exit("no result of MacAppKitRealTest (%s)" % e)
n = {k: int(suite.get(k, "0")) for k in ("tests", "skipped", "failures", "errors")}
bad = []
if n["tests"] != written:
    bad.append("%d tests ran of the %d written" % (n["tests"], written))
for k in ("skipped", "failures", "errors"):
    if n[k]:
        bad.append("%d %s" % (n[k], k))
for case in suite.iter("testcase"):
    for kind in ("failure", "error", "skipped"):
        for e in case.iter(kind):
            bad.append("%s: %s %s" % (case.get("name"), kind, (e.get("message") or "").splitlines()[0][:200] if e.get("message") else ""))
print("; ".join(bad) if bad else "%d of %d tests passed" % (n["tests"], written))
sys.exit(1 if bad else 0)
PY
)" && held=0 || held=1

{
  echo "#### the Dock policy on a real Mac ($os)"
  echo
  echo "- MacAppKitRealTest: $verdict"
} >> "$summary"
say "MacAppKitRealTest: $verdict"
[ "$gradle" -eq 0 ] || die "Gradle failed ($gradle)"
[ "$held" -eq 0 ] || die "MacAppKitRealTest did not pass whole: $verdict"
say "passed"
