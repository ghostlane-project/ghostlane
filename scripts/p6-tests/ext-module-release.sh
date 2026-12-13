#!/usr/bin/env bash
# The external module in the iPhone release (scripts/ext-module.sh, release.yml):
#   - fetch, on made-up pins only (--pin) and a made-up module repository
#     (file://; git may use no other protocol here, so nothing reaches the
#     network): no secret, or an empty pin, is `external module: not present`
#     and a pass; with both, the zip at the pinned ref is unpacked when its
#     SHA-256 is the pin's, and refused, with nothing left behind, when it is
#     not; the log names the file and the hash and never the repository;
#   - dsyms: the module's dSYM is left out, the others kept;
#   - the repository's own pin, by its format only (set or not): both names
#     once, both empty or both well formed;
#   - release.yml's build-ios job fetches before its first build, with the secret
#     (read by a signed run only) and the variable by name, checks the archived
#     app against the fetch and the unsigned app against none, and uploads the
#     filtered dSYMs; the app target embeds the module in its last build phase; the
#     notices name it.
#
#   scripts/p6-tests/ext-module-release.sh [root]     root defaults to the repository
# Needs bash, git and python3.
#
# ai-generated: the whole file.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
tool="$root/scripts/ext-module.sh"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
fail=0
bad() { echo "FAIL $*"; fail=1; }
ok() { echo "ok   $*"; }

bash -n "$tool" || bad "scripts/ext-module.sh does not parse"

# No fetch below may leave this machine, whatever the pins say.
export GIT_ALLOW_PROTOCOL=file

# A made-up module repository with the zip at ios/.
mkdir -p "$tmp/src/GhostlaneExt.xcframework/ios-arm64/GhostlaneExt.framework" "$tmp/mod/ios"
echo "not a binary" > "$tmp/src/GhostlaneExt.xcframework/ios-arm64/GhostlaneExt.framework/GhostlaneExt"
(cd "$tmp/src" && python3 -I -c 'import shutil; shutil.make_archive("../z", "zip", ".", "GhostlaneExt.xcframework")')
cp "$tmp/z.zip" "$tmp/mod/ios/GhostlaneExt.xcframework.zip"
git init -q "$tmp/mod"
git -C "$tmp/mod" add -A
git -C "$tmp/mod" -c user.email=t@example.invalid -c user.name=t commit -qm module
ref="$(git -C "$tmp/mod" rev-parse HEAD)"
hash="$(python3 -I -c 'import hashlib, sys; print(hashlib.sha256(open(sys.argv[1], "rb").read()).hexdigest())' "$tmp/z.zip")"
printf 'EXT_MODULE_REF=%s\nEXT_MODULE_SHA256=%s\n' "$ref" "$hash" > "$tmp/pin"
printf 'EXT_MODULE_REF=%s\nEXT_MODULE_SHA256=%s\n' "$ref" "$(printf '0%.0s' $(seq 64))" > "$tmp/wrong"
printf 'EXT_MODULE_REF=\nEXT_MODULE_SHA256=\n' > "$tmp/empty"
repo="file://$tmp/mod"

out="$(env -u EXT_MODULE_DEPLOY_KEY -u EXT_MODULE_REPO GITHUB_OUTPUT="$tmp/o1" bash "$tool" fetch --pin "$tmp/pin" "$tmp/d1" 2>&1)" || bad "no secret: the fetch failed"
[ "$out" = "external module: not present" ] && grep -qx 'present=false' "$tmp/o1" && ok "no secret: not present" || bad "no secret said: $out"
out="$(EXT_MODULE_DEPLOY_KEY=k EXT_MODULE_REPO="$repo" GITHUB_OUTPUT="$tmp/o2" bash "$tool" fetch --pin "$tmp/empty" "$tmp/d2" 2>&1)" || bad "an empty pin: the fetch failed"
[ "$out" = "external module: not present" ] && grep -qx 'present=false' "$tmp/o2" && ok "an empty pin: not present" || bad "an empty pin said: $out"
out="$(EXT_MODULE_DEPLOY_KEY=k EXT_MODULE_REPO="$repo" GITHUB_OUTPUT="$tmp/o3" bash "$tool" fetch --pin "$tmp/pin" "$tmp/d3" 2>&1)" || bad "the pinned zip was refused: $out"
if [ -f "$tmp/d3/GhostlaneExt.xcframework/ios-arm64/GhostlaneExt.framework/GhostlaneExt" ] && grep -qx 'present=true' "$tmp/o3"; then
  ok "the pinned zip: unpacked, present"
else
  bad "the pinned zip was not unpacked"
fi
[ "$out" = "external module: GhostlaneExt.xcframework.zip sha256 $hash" ] && ok "the log: the file and its hash, nothing else" || bad "the log said: $out"
if out="$(EXT_MODULE_DEPLOY_KEY=k EXT_MODULE_REPO="$repo" bash "$tool" fetch --pin "$tmp/wrong" "$tmp/d4" 2>&1)"; then
  bad "a zip of another hash was taken"
else
  [ ! -e "$tmp/d4/GhostlaneExt.xcframework" ] && ok "a zip of another hash fails the build, nothing unpacked" || bad "a zip of another hash left a module behind"
fi
grep -q "$tmp/mod" <<< "$out" && bad "the log names the repository: $out"
if env -u EXT_MODULE_REPO EXT_MODULE_DEPLOY_KEY=k bash "$tool" fetch --pin "$tmp/pin" "$tmp/d5" > /dev/null 2>&1; then
  bad "a pin and a secret with no EXT_MODULE_REPO passed"
else
  ok "a pin and a secret with no EXT_MODULE_REPO fail"
fi

mkdir -p "$tmp/ds/iosApp.app.dSYM" "$tmp/ds/PacketTunnel.appex.dSYM" "$tmp/ds/GhostlaneExt.framework.dSYM"
if bash "$tool" dsyms "$tmp/ds" "$tmp/ds-out" > /dev/null && [ -d "$tmp/ds-out/iosApp.app.dSYM" ] \
   && [ -d "$tmp/ds-out/PacketTunnel.appex.dSYM" ] && [ ! -e "$tmp/ds-out/GhostlaneExt.framework.dSYM" ]; then
  ok "the dSYMs keep the app's and the extension's, not the module's"
else
  bad "the dSYMs were not filtered"
fi

python3 -I - "$root" <<'PY' || fail=1
import re, sys
root = sys.argv[1]
bad = []
def read(rel):
    return open(f"{root}/{rel}", encoding="utf-8").read()

pin = read("scripts/ext-module-pin.sh")
ref = re.findall(r"^EXT_MODULE_REF=(.*)$", pin, re.M)
sha = re.findall(r"^EXT_MODULE_SHA256=(.*)$", pin, re.M)
if len(ref) != 1 or len(sha) != 1:
    bad.append("scripts/ext-module-pin.sh names EXT_MODULE_REF and EXT_MODULE_SHA256 once each")
elif bool(ref[0].strip()) != bool(sha[0].strip()):
    bad.append("the pin's ref and hash are set together or not at all")
elif sha[0].strip():
    # The forms scripts/ext-module.sh fetch takes.
    if not re.fullmatch(r"[0-9a-fA-F]{64}", sha[0].strip()):
        bad.append("the pin's hash is not a SHA-256")
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._/-]*", ref[0].strip()):
        bad.append("the pin's ref is not a ref the fetch takes")

wf = read(".github/workflows/release.yml")
m = re.search(r"^  build-ios:\n(.*?)(?=^  [A-Za-z0-9_-]+:\n)", wf, re.S | re.M)
job = m.group(1) if m else ""
steps = re.split(r"^      - ", job, flags=re.M)
def first(pred):
    return next((i for i, s in enumerate(steps) if pred(s)), None)
fetch = first(lambda s: "ext-module.sh fetch" in s)
build = first(lambda s: "xcodebuild" in s)
if fetch is None:
    bad.append("build-ios does not fetch the external module")
else:
    st = steps[fetch]
    if "needs.plan.outputs.signed == 'true' && secrets.EXT_MODULE_DEPLOY_KEY" not in st or "vars.EXT_MODULE_REPO" not in st or "id: ext_module" not in st:
        bad.append("the fetch step does not take the secret and the variable by name, as step ext_module")
    if build is not None and fetch > build:
        bad.append("the module is fetched after the first build")
if job.count("ext-module.sh check") != 2 or job.count("steps.ext_module.outputs.present") != 1 \
        or 'ext-module.sh check "$app_path" false' not in job:
    bad.append("the archived app is not checked against the fetch, or the unsigned app against none")
dsym_step = first(lambda s: "Ghostlane-ios-dSYMs" in s)
if dsym_step is None or "runner.temp }}/ios-dsyms" not in steps[dsym_step]:
    bad.append("the dSYM artifact is not the filtered copy")
if first(lambda s: "ext-module.sh dsyms" in s) is None:
    bad.append("the dSYMs are not filtered")

pbx = read("iosApp/iosApp.xcodeproj/project.pbxproj")
app = re.search(r"/\* iosApp \*/ = \{\s*isa = PBXNativeTarget;.*?buildPhases = \((.*?)\);", pbx, re.S)
phases = re.findall(r"/\* (.*?) \*/", app.group(1)) if app else []
if not phases or phases[-1] != "Embed the external module":
    bad.append(f"the app target's last build phase is not the module's embed: {phases}")
if 'ext-module.sh\\" embed' not in pbx:
    bad.append("no build phase runs scripts/ext-module.sh embed")

if "GhostlaneExt" not in read("THIRD_PARTY_NOTICES.md"):
    bad.append("THIRD_PARTY_NOTICES.md does not name the external module")
for b in bad:
    print("FAIL " + b)
if not bad:
    print("ok   the pin, the release's iOS job, the app target's phase and the notices agree")
sys.exit(1 if bad else 0)
PY

exit "$fail"
