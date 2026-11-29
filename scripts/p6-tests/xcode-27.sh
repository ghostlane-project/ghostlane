#!/usr/bin/env bash
# Apple builds use Xcode 27 (iOS 27 SDK), and the release says so:
#   - scripts/check-ios-sdk.sh reads DTSDKName, DTPlatformVersion and DTXcode from
#     the built app's Info.plist (a plist, an .app or an .ipa) and fails below the
#     SDK scripts/xcode-pin.sh names; run here on fixtures;
#   - every job that builds something shipped to Apple runs on XCODE_RUNNER and
#     selects the pinned Xcode through the one composite action; no job names an
#     Xcode of its own;
#   - what an Xcode builds is cached under keys that carry hashFiles of the pin;
#   - release.yml runs the check on the built app, signed and unsigned.
#   scripts/p6-tests/xcode-27.sh [root]
# Needs bash and python3.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
fx="$root/scripts/p6-tests/fixtures/xcode27"
chk="$root/scripts/check-ios-sdk.sh"
wf="$root/.github/workflows"
fail=0
bad() { echo "FAIL $*"; fail=1; }
ok() { echo "ok   $*"; }

# --- the check, on fixtures ---------------------------------------------------
[ -f "$chk" ] || { bad "scripts/check-ios-sdk.sh does not exist"; exit 1; }
passes() { bash "$chk" "$1" >"${tmp:-/dev/null}" 2>&1; }
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
out="$tmp/out"
run() { bash "$chk" "$@" >"$out" 2>&1; }

if run "$fx/Info-ios27.2.plist"; then ok "iOS 27.2 passes"; else bad "iOS 27.2 refused: $(cat "$out")"; fi
if run "$fx/Info-ios27.0.plist"; then ok "iOS 27.0 passes"; else bad "iOS 27.0 refused: $(cat "$out")"; fi
if run "$fx/Info-ios100.plist"; then ok "iOS 100 passes (a compare by number, not by text)"; else bad "iOS 100 refused: $(cat "$out")"; fi
if run "$fx/Info-ios26.5.plist"; then bad "iOS 26.5 was accepted"; else
  grep -q 'iphoneos26.5' "$out" && grep -q '27' "$out" && ok "iOS 26.5 fails and says which SDK and what is needed" || bad "iOS 26.5 failed without naming the SDK: $(cat "$out")"
fi
if run "$fx/Info-no-dt.plist"; then bad "a plist with no DT keys was accepted"; else grep -q 'DTSDKName' "$out" && ok "no DT keys fails, naming DTSDKName" || bad "no DT keys: $(cat "$out")"; fi
if run "$fx/Info-simulator27.plist"; then bad "a simulator SDK was accepted as a device build"; else ok "a simulator SDK is refused"; fi
if run "$tmp/missing.plist"; then bad "a missing file was accepted"; else ok "a missing file fails"; fi

# the built app, and the IPA that holds it
mkdir -p "$tmp/ipa26/Payload/iosApp.app" "$tmp/ipa27/Payload/iosApp.app" "$tmp/ipa27/Payload/iosApp.app/PlugIns/PacketTunnel.appex"
cp "$fx/Info-ios26.5.plist" "$tmp/ipa26/Payload/iosApp.app/Info.plist"
cp "$fx/Info-ios27.2.plist" "$tmp/ipa27/Payload/iosApp.app/Info.plist"
cp "$fx/Info-ios27.2.plist" "$tmp/ipa27/Payload/iosApp.app/PlugIns/PacketTunnel.appex/Info.plist"
if run "$tmp/ipa27/Payload/iosApp.app"; then ok "an .app at 27 passes"; else bad "an .app at 27 refused: $(cat "$out")"; fi
if run "$tmp/ipa26/Payload/iosApp.app"; then bad "an .app at 26.5 was accepted"; else ok "an .app at 26.5 fails"; fi
(cd "$tmp/ipa27" && python3 -I -m zipfile -c "$tmp/ok.ipa" Payload >/dev/null)
(cd "$tmp/ipa26" && python3 -I -m zipfile -c "$tmp/old.ipa" Payload >/dev/null)
if run "$tmp/ok.ipa"; then ok "an IPA at 27 passes (app and extension)"; else bad "an IPA at 27 refused: $(cat "$out")"; fi
if run "$tmp/old.ipa"; then bad "an IPA at 26.5 was accepted"; else ok "an IPA at 26.5 fails"; fi
# an extension left behind on the old SDK sinks the build too
cp "$fx/Info-ios26.5.plist" "$tmp/ipa27/Payload/iosApp.app/PlugIns/PacketTunnel.appex/Info.plist"
if run "$tmp/ipa27/Payload/iosApp.app"; then bad "an extension at 26.5 inside an app at 27 was accepted"; else ok "an extension at 26.5 fails the app"; fi

# --- the pin and the workflows ------------------------------------------------
pin="$root/scripts/xcode-pin.sh"
[ -f "$pin" ] || { bad "scripts/xcode-pin.sh does not exist"; exit 1; }
eval "$(bash -c ". '$pin'; printf 'XV=%s XR=%s XM=%s' \"\$XCODE_VERSION\" \"\$XCODE_RUNNER\" \"\$XCODE_MIN_IOS_SDK\"")"
case "$XV" in 27.*) ok "the pin is Xcode $XV";; *) bad "XCODE_VERSION is $XV, not 27.x";; esac
[ "$XM" = 27 ] && ok "the lowest iOS SDK is 27" || bad "XCODE_MIN_IOS_SDK is $XM"
[ -f "$root/.github/actions/select-xcode/action.yml" ] || bad "the select-xcode action is missing"

if grep -rnE "xcode-version: *'?\^?2[0-9]|Select Xcode 26|\^26\.0" "$wf" "$root/.github/actions" >"$out" 2>&1; then
  bad "an Xcode is named outside the pin: $(cat "$out")"; else ok "no workflow names an Xcode of its own"; fi


# --- a beta or RC Xcode is refused by its path name, so a bump cannot pick one --
rel="$root/scripts/check-xcode-release.sh"
if [ ! -f "$rel" ]; then bad "scripts/check-xcode-release.sh does not exist"; else
  apps="$tmp/apps"; mkdir -p "$apps"
  for n in Xcode_27.2.app Xcode_27.app Xcode_27.2.0.app Xcode_27.3_beta.app Xcode_27.3_Beta_2.app Xcode-27.3-beta2.app Xcode_27.2_RC.app Xcode_27.2_Release_Candidate.app Xcode_27.3_seed.app; do
    mkdir -p "$apps/$n/Contents/Developer"
  done
  ln -s "$apps/Xcode_27.3_beta.app" "$apps/Xcode.app"          # the default symlink points at a beta
  ln -s "$apps/Xcode_27.2.app" "$apps/Xcode_ok_link.app"
  for n in Xcode_27.2.app Xcode_27.app Xcode_27.2.0.app Xcode_ok_link.app; do
    if bash "$rel" "$apps/$n" >"$out" 2>&1; then ok "$n is a release"; else bad "$n refused: $(cat "$out")"; fi
    if bash "$rel" "$apps/$n/Contents/Developer" >"$out" 2>&1; then ok "$n/Contents/Developer (xcode-select -p) is a release"; else bad "$n developer dir refused: $(cat "$out")"; fi
  done
  for n in Xcode_27.3_beta.app Xcode_27.3_Beta_2.app Xcode-27.3-beta2.app Xcode_27.2_RC.app Xcode_27.2_Release_Candidate.app Xcode_27.3_seed.app Xcode.app; do
    if bash "$rel" "$apps/$n" >"$out" 2>&1; then bad "$n was accepted"; else grep -qi 'beta\|release candidate\|RC\|seed' "$out" && ok "$n is refused, and says why" || bad "$n refused without a reason: $(cat "$out")"; fi
    if bash "$rel" "$apps/$n/Contents/Developer" >"$out" 2>&1; then bad "$n developer dir was accepted"; else ok "$n/Contents/Developer is refused"; fi
  done
  # the pin itself is a plain version
  for v in 27.2 27.1 27.2.1; do
    if bash "$rel" --version "$v" >"$out" 2>&1; then ok "pin $v is plain"; else bad "pin $v refused: $(cat "$out")"; fi
  done
  for v in 27.3_beta 27.3-beta2 27.2_RC '^27.0' 27 ''; do
    if bash "$rel" --version "$v" >"$out" 2>&1; then bad "pin '$v' was accepted"; else ok "pin '$v' is refused"; fi
  done
  bash "$rel" "$apps/Xcode_27.2.app" --version "$XV" >/dev/null 2>&1 && ok "the pinned $XV and its app pass together" || true
fi
grep -q 'check-xcode-release.sh' "$root/.github/actions/select-xcode/action.yml" && ok "the select-xcode action runs the release check" || bad "the select-xcode action does not run scripts/check-xcode-release.sh"

# jobs that build for Apple: (file, job) must run on the pin's image and use the action
python3 -I - "$wf" "$XR" <<'PY' || fail=1
import re, sys
wf, runner = sys.argv[1], sys.argv[2]
# job name -> where it is
jobs = {
 "release.yml": ["build-ios"],
 "rust-ios.yml": ["mac", "app"],
 "pr-checks.yml": ["ios-extension", "mac-hev", "apple-compile"],
 "hev-tunnel.yml": ["build"],
 "core-build.yml": ["apple"],
}
bad = 0
for f, names in jobs.items():
    text = open(f"{wf}/{f}").read()
    for n in names:
        m = re.search(rf"^  {re.escape(n)}:\n(.*?)(?=^  [A-Za-z0-9_-]+:\n|\Z)", text, re.S | re.M)
        if not m:
            print(f"FAIL {f}: job {n} not found"); bad = 1; continue
        body = m.group(1)
        r = re.search(r"^    runs-on: (\S+)", body, re.M)
        if not r or r.group(1) != runner:
            print(f"FAIL {f}:{n} runs on {r.group(1) if r else None}, not {runner}"); bad = 1
        if "select-xcode" not in body:
            print(f"FAIL {f}:{n} does not select Xcode through the select-xcode action"); bad = 1
        if not bad:
            pass
if not bad:
    print("ok   the Apple-building jobs run on", runner, "and select the pinned Xcode")
sys.exit(bad)
PY

# cache keys of what an Xcode builds carry the pin
for f in core-build.yml rust-ios.yml release.yml rust-desktop.yml pr-checks.yml; do
  while IFS= read -r line; do
    case "$line" in
      *xcode-pin.sh*) ;;
      *) bad "$f: a key without the Xcode pin: $(echo "$line" | sed 's/^ *//' | cut -c1-140)";;
    esac
  done < <(grep -E "^ *(key|restore-keys): .*(core-build-apple-|core-build-hev-macos-|ghostlane-core-ios-|rust-ios-darwin-)" "$wf/$f" || true)
done
[ "$fail" = 0 ] && ok "every key for what an Xcode builds carries the pin"

# the release reads the built app
n="$(grep -c 'check-ios-sdk.sh' "$wf/release.yml" || true)"
[ "$n" -ge 2 ] && ok "release.yml checks the built iOS app ($n places: archive and unsigned)" || bad "release.yml runs check-ios-sdk.sh $n time(s), needs the archive and the unsigned build"

# the macOS app's arm64 leg is on the pin's image; the Intel leg has none
grep -q "legs='{\"runner\":\"$XR\",\"arch\":\"arm64\"}'" "$wf/release.yml" && ok "the macOS arm64 leg runs on $XR" || bad "the macOS arm64 leg is not on $XR"

exit "$fail"
