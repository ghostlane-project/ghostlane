#!/usr/bin/env bash
# Fails when an iPhone build was made with an SDK older than the one App Store
# Connect takes (ITMS-90725: from April 2027, the iOS 27 SDK, Xcode 27 or later).
# Reads what Xcode wrote into the built Info.plist: DTSDKName (iphoneos27.2),
# DTPlatformVersion and DTXcode, for the app and for every extension in it.
#
#   scripts/check-ios-sdk.sh <Info.plist | Something.app | Something.ipa> [...]
#
# The lowest SDK is XCODE_MIN_IOS_SDK in scripts/xcode-pin.sh. Needs python3.
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
[ "$#" -ge 1 ] || { echo "usage: $0 <Info.plist|.app|.ipa>..." >&2; exit 2; }
min="$(bash -c ". '$here/xcode-pin.sh'; echo \"\$XCODE_MIN_IOS_SDK\"")"
exec python3 -I - "$min" "$@" <<'PY'
import glob, os, plistlib, re, sys, tempfile, zipfile

minimum = int(sys.argv[1])
bad = False


def plists(path):
    """(label, bytes) for the Info.plist files a path stands for."""
    if os.path.isdir(path):
        found = [os.path.join(path, "Info.plist")]
        found += sorted(glob.glob(os.path.join(path, "PlugIns", "*.appex", "Info.plist")))
        return [(p, open(p, "rb").read()) for p in found if os.path.isfile(p)]
    if zipfile.is_zipfile(path):
        with zipfile.ZipFile(path) as z:
            names = [n for n in z.namelist()
                     if re.fullmatch(r"Payload/[^/]+\.app/(PlugIns/[^/]+\.appex/)?Info\.plist", n)]
            return [(f"{path}!{n}", z.read(n)) for n in sorted(names)]
    if os.path.isfile(path):
        return [(path, open(path, "rb").read())]
    return []


for arg in sys.argv[2:]:
    entries = plists(arg)
    if not entries:
        print(f"::error::{arg}: no Info.plist to read", file=sys.stderr)
        bad = True
        continue
    for label, raw in entries:
        try:
            info = plistlib.loads(raw)
        except Exception as e:  # noqa: BLE001 - any parse failure is a failure of the check
            print(f"::error::{label}: not a property list ({e})", file=sys.stderr)
            bad = True
            continue
        sdk = info.get("DTSDKName")
        if not sdk:
            print(f"::error::{label}: DTSDKName is missing; the build was not made by Xcode, or the plist is not the built one", file=sys.stderr)
            bad = True
            continue
        m = re.fullmatch(r"iphoneos(\d+)(?:\.\d+)*", sdk)
        if not m:
            print(f"::error::{label}: DTSDKName is {sdk}, not a device SDK (iphoneosNN.N)", file=sys.stderr)
            bad = True
            continue
        major = int(m.group(1))
        line = f"{label}: DTSDKName={sdk} DTPlatformVersion={info.get('DTPlatformVersion')} DTXcode={info.get('DTXcode')} DTXcodeBuild={info.get('DTXcodeBuild')} DTSDKBuild={info.get('DTSDKBuild')}"
        if major < minimum:
            print(f"::error::{line}: built with the {sdk} SDK; App Store Connect needs the iOS {minimum} SDK (Xcode {minimum} or later), ITMS-90725", file=sys.stderr)
            bad = True
        else:
            print(f"ok {line}")
sys.exit(1 if bad else 0)
PY
