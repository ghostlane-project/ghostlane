#!/usr/bin/env bash
# The external module in the iPhone, Android and desktop releases (scripts/ext-module.sh, release.yml):
#   - fetch, on made-up pins only (--pin) and a made-up module repository
#     (file://; git may use no other protocol here, so nothing reaches the
#     network): no secret, or an empty pin, is `external module: not present`
#     and a pass; with both, the zip at the pinned ref is unpacked when its
#     SHA-256 is the pin's, and refused, with nothing left behind, when it is
#     not; the log names the file and the hash and never the repository;
#   - the same for Android (fetch --platform android): the zip at android/ holds
#     exactly the three libraries, is checked against the Android pin's hash and
#     staged for jniLibs; an extra member, a missing ABI or another hash is
#     refused, with nothing left behind; check-android reads a package: the
#     module exactly when fetched, once for each ABI, no other library
#     exporting a symbol of the slot;
#   - the same for the desktop apps, the CLI and the routers (fetch --platform desktop
#     --target): the zip at desktop/ holds exactly the one program, a hash per target,
#     all targets of a job or none; check-files and check-jars read packages and jars;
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

# ---- Android: the same repository shape, with android/glext-android.zip. ----
cc="${CC:-cc}"
mkdir -p "$tmp/lib"
printf 'unsigned glext_abi_version(void) { return 1; }\nint glext_accepts(const char *p) { (void)p; return 0; }\n' > "$tmp/lib/m.c"
printf 'int other_function(void) { return 7; }\n' > "$tmp/lib/o.c"
printf 'int other_function(void) { return 7; }\nunsigned glext_abi_version(void) { return 1; }\n' > "$tmp/lib/x.c"
if $cc -shared -fPIC -o "$tmp/lib/libglext.so" "$tmp/lib/m.c" && $cc -shared -fPIC -o "$tmp/lib/libother.so" "$tmp/lib/o.c" \
   && $cc -shared -fPIC -o "$tmp/lib/libleak.so" "$tmp/lib/x.c"; then
  mkdir -p "$tmp/amod/android" "$tmp/az"
  for abi in arm64-v8a armeabi-v7a x86_64; do mkdir -p "$tmp/az/$abi"; cp "$tmp/lib/libglext.so" "$tmp/az/$abi/libglext.so"; done
  (cd "$tmp/az" && python3 -I -c 'import shutil; shutil.make_archive("../a", "zip", ".", ".")')
  cp "$tmp/a.zip" "$tmp/amod/android/glext-android.zip"
  git init -q "$tmp/amod"
  git -C "$tmp/amod" add -A
  git -C "$tmp/amod" -c user.email=t@example.invalid -c user.name=t commit -qm module
  aref="$(git -C "$tmp/amod" rev-parse HEAD)"
  ahash="$(python3 -I -c 'import hashlib, sys; print(hashlib.sha256(open(sys.argv[1], "rb").read()).hexdigest())' "$tmp/a.zip")"
  printf 'EXT_MODULE_ANDROID_REF=%s\nEXT_MODULE_ANDROID_SHA256=%s\n' "$aref" "$ahash" > "$tmp/apin"
  printf 'EXT_MODULE_ANDROID_REF=%s\nEXT_MODULE_ANDROID_SHA256=%s\n' "$aref" "$(printf '0%.0s' $(seq 64))" > "$tmp/awrong"
  printf 'EXT_MODULE_REF=%s\nEXT_MODULE_SHA256=%s\n' "$ref" "$hash" > "$tmp/ios-only"
  arepo="file://$tmp/amod"

  out="$(EXT_MODULE_DEPLOY_KEY=k EXT_MODULE_REPO="$arepo" GITHUB_OUTPUT="$tmp/ao1" bash "$tool" fetch --platform android --pin "$tmp/ios-only" "$tmp/ad1" 2>&1)" || bad "android, an iPhone-only pin: the fetch failed"
  [ "$out" = "external module: not present" ] && grep -qx 'present=false' "$tmp/ao1" && [ ! -e "$tmp/ad1/jniLibs" ] && ok "android: an empty Android pin is not present, whatever the iPhone's says" || bad "android, an empty pin said: $out"
  out="$(env -u EXT_MODULE_DEPLOY_KEY GITHUB_OUTPUT="$tmp/ao2" bash "$tool" fetch --platform android --pin "$tmp/apin" "$tmp/ad2" 2>&1)" || bad "android, no secret: the fetch failed"
  [ "$out" = "external module: not present" ] && grep -qx 'present=false' "$tmp/ao2" && ok "android: no secret, not present" || bad "android, no secret said: $out"
  out="$(EXT_MODULE_DEPLOY_KEY=k EXT_MODULE_REPO="$arepo" GITHUB_OUTPUT="$tmp/ao3" bash "$tool" fetch --platform android --pin "$tmp/apin" "$tmp/ad3" 2>&1)" || bad "android: the pinned zip was refused: $out"
  all=1
  for abi in arm64-v8a armeabi-v7a x86_64; do [ -s "$tmp/ad3/jniLibs/$abi/libglext.so" ] || all=0; done
  if [ "$all" = 1 ] && grep -qx 'present=true' "$tmp/ao3" && [ "$(find "$tmp/ad3" -type f | wc -l | tr -d ' ')" = 3 ]; then
    ok "android: the pinned zip is staged as jniLibs/<abi>/libglext.so, three files"
  else
    bad "android: the pinned zip was not staged"
  fi
  [ "$out" = "external module: glext-android.zip sha256 $ahash" ] && ok "android: the log names the file and its hash only" || bad "android, the log said: $out"
  if out="$(EXT_MODULE_DEPLOY_KEY=k EXT_MODULE_REPO="$arepo" bash "$tool" fetch --platform android --pin "$tmp/awrong" "$tmp/ad4" 2>&1)"; then
    bad "android: a zip of another hash was taken"
  else
    [ ! -e "$tmp/ad4/jniLibs" ] && ok "android: a zip of another hash fails the build, nothing staged" || bad "android: another hash left files behind"
  fi
  grep -q "$tmp/amod" <<< "$out" && bad "android: the log names the repository: $out"
  if env -u EXT_MODULE_REPO EXT_MODULE_DEPLOY_KEY=k bash "$tool" fetch --platform android --pin "$tmp/apin" "$tmp/ad5" > /dev/null 2>&1; then
    bad "android: a pin and a secret with no EXT_MODULE_REPO passed"
  else
    ok "android: a pin and a secret with no EXT_MODULE_REPO fail"
  fi

  # A zip with a member beyond the three, one with a path out of the folder, one short of an ABI.
  i=0
  for variant in extra escape short; do
    i=$((i + 1))
    rm -rf "$tmp/v$i" && mkdir -p "$tmp/v$i/z" "$tmp/v$i/repo/android"
    python3 -I - "$variant" "$tmp/lib/libglext.so" "$tmp/v$i/repo/android/glext-android.zip" <<'PY'
import sys, zipfile
variant, lib, out = sys.argv[1:4]
abis = ["arm64-v8a", "armeabi-v7a", "x86_64"]
if variant == "short":
    abis = abis[:2]
with zipfile.ZipFile(out, "w") as z:
    for abi in abis:
        z.write(lib, f"{abi}/libglext.so")
    if variant == "extra":
        z.write(lib, "x86_64/libother.so")
    if variant == "escape":
        z.write(lib, "../libglext.so")
PY
    git init -q "$tmp/v$i/repo"
    git -C "$tmp/v$i/repo" add -A
    git -C "$tmp/v$i/repo" -c user.email=t@example.invalid -c user.name=t commit -qm module
    vref="$(git -C "$tmp/v$i/repo" rev-parse HEAD)"
    vhash="$(python3 -I -c 'import hashlib, sys; print(hashlib.sha256(open(sys.argv[1], "rb").read()).hexdigest())' "$tmp/v$i/repo/android/glext-android.zip")"
    printf 'EXT_MODULE_ANDROID_REF=%s\nEXT_MODULE_ANDROID_SHA256=%s\n' "$vref" "$vhash" > "$tmp/v$i/pin"
    if EXT_MODULE_DEPLOY_KEY=k EXT_MODULE_REPO="file://$tmp/v$i/repo" bash "$tool" fetch --platform android --pin "$tmp/v$i/pin" "$tmp/v$i/d" > /dev/null 2>&1; then
      bad "android: a zip with the wrong members ($variant) was taken"
    else
      [ ! -e "$tmp/v$i/d/jniLibs" ] && [ ! -e "$tmp/v$i/libglext.so" ] && ok "android: a zip with the wrong members ($variant) is refused, nothing staged" || bad "android: ($variant) left files behind"
    fi
  done

  # check-android on made-up packages.
  mkpkg() { # NAME PREFIX WITH_MODULE ABIS... (OTHER names the other library)
    local name="$1" prefix="$2" with="$3" other="${OTHER:-libother.so}"; shift 3
    python3 -I - "$tmp/$name" "$prefix" "$with" "$tmp/lib/libglext.so" "$tmp/lib/$other" "$@" <<'PY'
import sys, zipfile
out, prefix, with_module, module, other, *abis = sys.argv[1:]
with zipfile.ZipFile(out, "w") as z:
    z.writestr("classes.dex", b"dex")
    for abi in abis:
        z.write(other, f"{prefix}lib/{abi}/libother.so")
        if with_module == "yes":
            z.write(module, f"{prefix}lib/{abi}/libglext.so")
PY
  }
  three="arm64-v8a armeabi-v7a x86_64"
  mkpkg with.apk "" yes $three
  mkpkg with.aab "base/" yes $three
  mkpkg without.apk "" no $three
  mkpkg v7a.apk "" yes armeabi-v7a
  mkpkg short.apk "" yes arm64-v8a armeabi-v7a
  OTHER=libleak.so mkpkg leak.apk "" yes $three
  OTHER=libleak.so mkpkg leak-none.apk "" no $three
  bash "$tool" check-android "$tmp/with.apk" true > /dev/null 2>&1 && bash "$tool" check-android "$tmp/with.aab" true > /dev/null 2>&1 \
    && ok "check-android: an APK and an AAB with the module in each ABI pass when it was fetched" || bad "check-android refused a package with the module"
  bash "$tool" check-android "$tmp/v7a.apk" true armeabi-v7a > /dev/null 2>&1 && ok "check-android: the armeabi-v7a APK carries that ABI alone" || bad "check-android refused the armeabi-v7a package"
  bash "$tool" check-android "$tmp/without.apk" false > /dev/null 2>&1 && ok "check-android: a package without the module passes when none was fetched" || bad "check-android refused a package without the module"
  bash "$tool" check-android "$tmp/with.apk" false > /dev/null 2>&1 && bad "check-android: a module that was not fetched passed" || ok "check-android: a module that was not fetched fails"
  bash "$tool" check-android "$tmp/without.apk" true > /dev/null 2>&1 && bad "check-android: a fetched module that is missing passed" || ok "check-android: a fetched module that is missing fails"
  bash "$tool" check-android "$tmp/short.apk" true > /dev/null 2>&1 && bad "check-android: a missing ABI passed" || ok "check-android: a missing ABI fails"
  bash "$tool" check-android "$tmp/v7a.apk" true > /dev/null 2>&1 && bad "check-android: one ABI of three passed" || ok "check-android: a package short of the default ABIs fails"
  bash "$tool" check-android "$tmp/leak.apk" true > /dev/null 2>&1 && bad "check-android: another library exporting the slot passed" || ok "check-android: another library that exports the slot's functions fails"
  bash "$tool" check-android "$tmp/leak-none.apk" false > /dev/null 2>&1 && bad "check-android: a leak with no module passed" || ok "check-android: a library exporting the slot fails a build without the module too"
else
  bad "android: the test libraries do not build"
fi

# ---- Desktop, CLI and router: desktop/ghostlane-ext-<target>.zip, one member. ----
mkzip() { # mkzip OUT NAME:MAGICHEX... : a zip of the members named
  python3 -I - "$@" <<'PY'
import sys, zipfile
out, *members = sys.argv[1:]
with zipfile.ZipFile(out, "w") as z:
    for m in members:
        name, magic = m.split(":", 1)
        z.writestr(name, bytes.fromhex(magic) + b"program")
PY
}
sha_of() { python3 -I -c 'import hashlib, sys; print(hashlib.sha256(open(sys.argv[1], "rb").read()).hexdigest())' "$1"; }
elf=7f454c46
mz=4d5a
macho=cffaedfe
mkdir -p "$tmp/dmod/desktop"
mkzip "$tmp/dmod/desktop/ghostlane-ext-x86_64-unknown-linux-musl.zip" "ghostlane-ext:$elf"
mkzip "$tmp/dmod/desktop/ghostlane-ext-aarch64-unknown-linux-musl.zip" "ghostlane-ext:$elf"
mkzip "$tmp/dmod/desktop/ghostlane-ext-x86_64-pc-windows-msvc.zip" "ghostlane-ext.exe:$mz"
mkzip "$tmp/dmod/desktop/ghostlane-ext-aarch64-apple-darwin.zip" "ghostlane-ext:$macho"
git init -q "$tmp/dmod"
git -C "$tmp/dmod" add -A
git -C "$tmp/dmod" -c user.email=t@example.invalid -c user.name=t commit -qm module
dref="$(git -C "$tmp/dmod" rev-parse HEAD)"
drepo="file://$tmp/dmod"
hx="$(sha_of "$tmp/dmod/desktop/ghostlane-ext-x86_64-unknown-linux-musl.zip")"
ha="$(sha_of "$tmp/dmod/desktop/ghostlane-ext-aarch64-unknown-linux-musl.zip")"
hw="$(sha_of "$tmp/dmod/desktop/ghostlane-ext-x86_64-pc-windows-msvc.zip")"
hm="$(sha_of "$tmp/dmod/desktop/ghostlane-ext-aarch64-apple-darwin.zip")"
zero="$(printf '0%.0s' $(seq 64))"
printf 'EXT_MODULE_DESKTOP_REF=%s\nEXT_MODULE_DESKTOP_SHA256_X86_64_UNKNOWN_LINUX_MUSL=%s\nEXT_MODULE_DESKTOP_SHA256_AARCH64_UNKNOWN_LINUX_MUSL=%s\nEXT_MODULE_DESKTOP_SHA256_X86_64_PC_WINDOWS_MSVC=%s\nEXT_MODULE_DESKTOP_SHA256_AARCH64_APPLE_DARWIN=%s\nEXT_MODULE_DESKTOP_SHA256_X86_64_APPLE_DARWIN=\n' "$dref" "$hx" "$ha" "$hw" "$hm" > "$tmp/dpin"
printf 'EXT_MODULE_DESKTOP_REF=%s\nEXT_MODULE_DESKTOP_SHA256_X86_64_UNKNOWN_LINUX_MUSL=%s\n' "$dref" "$zero" > "$tmp/dwrong"
printf 'EXT_MODULE_DESKTOP_REF=\nEXT_MODULE_DESKTOP_SHA256_X86_64_UNKNOWN_LINUX_MUSL=\n' > "$tmp/dempty"
dfetch() { EXT_MODULE_DEPLOY_KEY=k EXT_MODULE_REPO="$drepo" bash "$tool" fetch --platform desktop "$@"; }

out="$(env -u EXT_MODULE_DEPLOY_KEY GITHUB_OUTPUT="$tmp/do1" bash "$tool" fetch --platform desktop --target x86_64-unknown-linux-musl --pin "$tmp/dpin" "$tmp/dd1" 2>&1)" || bad "desktop, no secret: the fetch failed"
grep -qx 'present=false' "$tmp/do1" && [ ! -e "$tmp/dd1/x86_64-unknown-linux-musl" ] && ok "desktop: no secret, not present" || bad "desktop, no secret said: $out"
GITHUB_OUTPUT="$tmp/do2" dfetch --target x86_64-unknown-linux-musl --pin "$tmp/dempty" "$tmp/dd2" > /dev/null 2>&1 && grep -qx 'present=false' "$tmp/do2" && ok "desktop: an empty pin is not present" || bad "desktop, an empty pin"
GITHUB_OUTPUT="$tmp/do2b" dfetch --target x86_64-apple-darwin --pin "$tmp/dpin" "$tmp/dd2b" > /dev/null 2>&1 && grep -qx 'present=false' "$tmp/do2b" && ok "desktop: a target with no hash carries none, whatever the others say" || bad "desktop, a target with no hash"
out="$(GITHUB_OUTPUT="$tmp/do3" dfetch --target x86_64-unknown-linux-musl --target aarch64-unknown-linux-musl --pin "$tmp/dpin" "$tmp/dd3" 2>&1)" || bad "desktop: the pinned zips were refused: $out"
if [ -x "$tmp/dd3/x86_64-unknown-linux-musl/ghostlane-ext" ] && [ -x "$tmp/dd3/aarch64-unknown-linux-musl/ghostlane-ext" ] && grep -qx 'present=true' "$tmp/do3" && [ "$(find "$tmp/dd3" -type f | wc -l | tr -d ' ')" = 2 ]; then
  ok "desktop: each target's program is staged as <target>/ghostlane-ext, and nothing else"
else
  bad "desktop: the programs were not staged"
fi
[ "$(grep -c '^external module: ghostlane-ext-.*sha256 ' <<< "$out")" = 2 ] && ! grep -q "$tmp/dmod" <<< "$out" && ok "desktop: the log names each file and its hash, never the repository" || bad "desktop, the log said: $out"
GITHUB_OUTPUT="$tmp/do4" dfetch --target x86_64-pc-windows-msvc --pin "$tmp/dpin" "$tmp/dd4" > /dev/null 2>&1 && [ -f "$tmp/dd4/x86_64-pc-windows-msvc/ghostlane-ext.exe" ] && ok "desktop: a Windows target stages ghostlane-ext.exe" || bad "desktop, the Windows program"
GITHUB_OUTPUT="$tmp/do4b" dfetch --target aarch64-apple-darwin --pin "$tmp/dpin" "$tmp/dd4b" > /dev/null 2>&1 && [ -f "$tmp/dd4b/aarch64-apple-darwin/ghostlane-ext" ] && ok "desktop: a macOS target stages a Mach-O program" || bad "desktop, the macOS program"
if out="$(dfetch --target x86_64-unknown-linux-musl --pin "$tmp/dwrong" "$tmp/dd5" 2>&1)"; then
  bad "desktop: a zip of another hash was taken"
else
  [ ! -e "$tmp/dd5/x86_64-unknown-linux-musl" ] && ok "desktop: a zip of another hash fails the build, nothing staged" || bad "desktop: another hash left a program behind"
fi
grep -q "$tmp/dmod" <<< "$out" && bad "desktop: the log names the repository: $out"
if dfetch --target x86_64-unknown-linux-musl --target x86_64-apple-darwin --pin "$tmp/dpin" "$tmp/dd6" > /dev/null 2>&1; then
  bad "desktop: the module for some targets and not others passed"
else
  [ ! -e "$tmp/dd6/x86_64-unknown-linux-musl" ] && ok "desktop: the module for some targets and not others fails, nothing staged" || bad "desktop: a half-pinned set left a program behind"
fi
if env -u EXT_MODULE_REPO EXT_MODULE_DEPLOY_KEY=k bash "$tool" fetch --platform desktop --target x86_64-unknown-linux-musl --pin "$tmp/dpin" "$tmp/dd7" > /dev/null 2>&1; then
  bad "desktop: a pin and a secret with no EXT_MODULE_REPO passed"
else
  ok "desktop: a pin and a secret with no EXT_MODULE_REPO fail"
fi
if dfetch --target ../x-y-z --pin "$tmp/dpin" "$tmp/dd8" > /dev/null 2>&1; then bad "desktop: a target that is not a triple passed"; else ok "desktop: a target that is not a Rust triple is refused"; fi

# A zip with the wrong members: an extra file, the wrong name, a program of another format.
i=0
for variant in extra name format; do
  i=$((i + 1))
  rm -rf "$tmp/dv$i" && mkdir -p "$tmp/dv$i/repo/desktop"
  case "$variant" in
    extra) mkzip "$tmp/dv$i/repo/desktop/ghostlane-ext-x86_64-unknown-linux-musl.zip" "ghostlane-ext:$elf" "other:$elf" ;;
    name) mkzip "$tmp/dv$i/repo/desktop/ghostlane-ext-x86_64-unknown-linux-musl.zip" "../ghostlane-ext:$elf" ;;
    format) mkzip "$tmp/dv$i/repo/desktop/ghostlane-ext-x86_64-unknown-linux-musl.zip" "ghostlane-ext:$mz" ;;
  esac
  git init -q "$tmp/dv$i/repo"
  git -C "$tmp/dv$i/repo" add -A
  git -C "$tmp/dv$i/repo" -c user.email=t@example.invalid -c user.name=t commit -qm module
  printf 'EXT_MODULE_DESKTOP_REF=%s\nEXT_MODULE_DESKTOP_SHA256_X86_64_UNKNOWN_LINUX_MUSL=%s\n' "$(git -C "$tmp/dv$i/repo" rev-parse HEAD)" "$(sha_of "$tmp/dv$i/repo/desktop/ghostlane-ext-x86_64-unknown-linux-musl.zip")" > "$tmp/dv$i/pin"
  if EXT_MODULE_DEPLOY_KEY=k EXT_MODULE_REPO="file://$tmp/dv$i/repo" bash "$tool" fetch --platform desktop --target x86_64-unknown-linux-musl --pin "$tmp/dv$i/pin" "$tmp/dv$i/d" > /dev/null 2>&1; then
    bad "desktop: a zip with the wrong members ($variant) was taken"
  else
    [ ! -e "$tmp/dv$i/d/x86_64-unknown-linux-musl" ] && [ ! -e "$tmp/dv$i/ghostlane-ext" ] && ok "desktop: a zip with the wrong members ($variant) is refused, nothing staged" || bad "desktop: ($variant) left files behind"
  fi
done

# check-files and check-jars on made-up packages.
mkdir -p "$tmp/pk/with/usr/bin" "$tmp/pk/without/usr/bin"
for d in with without; do printf '#!/bin/sh\n' > "$tmp/pk/$d/usr/bin/ghostlane"; printf '#!/bin/sh\n' > "$tmp/pk/$d/usr/bin/ghostlane-engine"; done
printf '#!/bin/sh\n' > "$tmp/pk/with/usr/bin/ghostlane-ext"
tar -C "$tmp/pk/with" -czf "$tmp/pk/with.tar.gz" .
tar -C "$tmp/pk/without" -czf "$tmp/pk/without.tar.gz" .
python3 -I - "$tmp/pk" <<'PY'
import gzip, io, sys, tarfile, zipfile
d = sys.argv[1]
def tar_bytes(names):
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w") as t:
        for n in names:
            info = tarfile.TarInfo(n)
            info.size = 3
            t.addfile(info, io.BytesIO(b"abc"))
    return buf.getvalue()
def ipk(path, names):
    outer = io.BytesIO()
    with tarfile.open(fileobj=outer, mode="w") as t:
        for n, b in (("./debian-binary", b"2.0\n"), ("./data.tar.gz", gzip.compress(tar_bytes(names)))):
            info = tarfile.TarInfo(n); info.size = len(b); t.addfile(info, io.BytesIO(b))
    open(path, "wb").write(gzip.compress(outer.getvalue()))
def deb(path, names):
    body = gzip.compress(tar_bytes(names))
    out = b"!<arch>\n"
    for n, b in (("debian-binary", b"2.0\n"), ("data.tar.gz", body)):
        out += n.ljust(16).encode() + b"0".ljust(12) + b"0".ljust(6) + b"0".ljust(6) + b"100644".ljust(8) + str(len(b)).ljust(10).encode() + b"`\n" + b + (b"\n" if len(b) & 1 else b"")
    open(path, "wb").write(out)
def apk(path, names):
    # three gzip members, the first two with their end-of-archive blocks cut off
    out = b""
    for part in (["./.PKGINFO"], ["./.post-install"], names):
        raw = tar_bytes(part)
        if part is not names:
            raw = raw[:-1024]
        out += gzip.compress(raw)
    open(path, "wb").write(out)
for kind, fn in (("ipk", ipk), ("deb", deb), ("apk", apk)):
    fn(f"{d}/with.{kind}", ["./usr/bin/ghostlane", "./usr/bin/ghostlane-engine", "./usr/bin/ghostlane-ext"])
    fn(f"{d}/without.{kind}", ["./usr/bin/ghostlane", "./usr/bin/ghostlane-engine"])
with zipfile.ZipFile(f"{d}/with.jar", "w") as z:
    z.writestr("native/ghostlane-ext", b"x"); z.writestr("native/ghostlane-engine", b"x")
with zipfile.ZipFile(f"{d}/without.jar", "w") as z:
    z.writestr("native/ghostlane-engine", b"x")
with zipfile.ZipFile(f"{d}/twice.jar", "w") as z:
    z.writestr("native/ghostlane-ext", b"x")
PY
withs=("$tmp/pk/with.tar.gz" "$tmp/pk/with.ipk" "$tmp/pk/with.deb" "$tmp/pk/with.apk")
withouts=("$tmp/pk/without.tar.gz" "$tmp/pk/without.ipk" "$tmp/pk/without.deb" "$tmp/pk/without.apk")
bash "$tool" check-files true ghostlane-ext "${withs[@]}" > /dev/null 2>&1 && ok "check-files: a tarball, an ipk, a deb and an apk that carry the program pass when it was fetched" || bad "check-files refused packages with the program"
bash "$tool" check-files false ghostlane-ext "${withouts[@]}" > /dev/null 2>&1 && ok "check-files: packages without the program pass when none was fetched" || bad "check-files refused packages without the program"
bash "$tool" check-files false ghostlane-ext "${withs[@]}" > /dev/null 2>&1 && bad "check-files: a program that was not fetched passed" || ok "check-files: a program that was not fetched fails"
bash "$tool" check-files true ghostlane-ext "${withouts[0]}" > /dev/null 2>&1 && bad "check-files: a fetched program that is missing passed" || ok "check-files: a fetched program that is missing fails"
bash "$tool" check-files true ghostlane-ext "${withs[0]}" "${withouts[2]}" > /dev/null 2>&1 && bad "check-files: one package short of the program passed" || ok "check-files: one package short of the program fails the set"
mkdir -p "$tmp/jd/a" "$tmp/jd/b" "$tmp/jd/c"
cp "$tmp/pk/with.jar" "$tmp/jd/a/app.jar"; cp "$tmp/pk/without.jar" "$tmp/jd/b/app.jar"; cp "$tmp/pk/with.jar" "$tmp/jd/c/one.jar"; cp "$tmp/pk/twice.jar" "$tmp/jd/c/two.jar"
bash "$tool" check-jars true ghostlane-ext "$tmp/jd/a" > /dev/null 2>&1 && bash "$tool" check-jars false ghostlane-ext "$tmp/jd/b" > /dev/null 2>&1 && ok "check-jars: the jar carries the program exactly when it was fetched" || bad "check-jars refused a right jar"
bash "$tool" check-jars false ghostlane-ext "$tmp/jd/a" > /dev/null 2>&1 && bad "check-jars: a program that was not fetched passed" || ok "check-jars: a program that was not fetched fails"
bash "$tool" check-jars true ghostlane-ext "$tmp/jd/b" > /dev/null 2>&1 && bad "check-jars: a fetched program that is missing passed" || ok "check-jars: a fetched program that is missing fails"
bash "$tool" check-jars true ghostlane-ext "$tmp/jd/c" > /dev/null 2>&1 && bad "check-jars: two copies passed" || ok "check-jars: two copies fail"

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

apin = [re.findall(rf"^{n}=(.*)$", pin, re.M) for n in ("EXT_MODULE_ANDROID_REF", "EXT_MODULE_ANDROID_SHA256")]
if any(len(x) != 1 for x in apin):
    bad.append("scripts/ext-module-pin.sh names EXT_MODULE_ANDROID_REF and EXT_MODULE_ANDROID_SHA256 once each")
elif bool(apin[0][0].strip()) != bool(apin[1][0].strip()):
    bad.append("the Android pin's ref and hash are set together or not at all")
elif apin[1][0].strip():
    if not re.fullmatch(r"[0-9a-fA-F]{64}", apin[1][0].strip()):
        bad.append("the Android pin's hash is not a SHA-256")
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._/-]*", apin[0][0].strip()):
        bad.append("the Android pin's ref is not a ref the fetch takes")

wf = read(".github/workflows/release.yml")
ma = re.search(r"^  build-android:\n(.*?)(?=^  [A-Za-z0-9_-]+:\n)", wf, re.M | re.S)
ajob = ma.group(1) if ma else ""
asteps = re.split(r"^      - ", ajob, flags=re.M)
afetch = next((i for i, st in enumerate(asteps) if "ext-module.sh fetch --platform android" in st), None)
abuild = next((i for i, st in enumerate(asteps) if "assembleGithubRelease" in st), None)
if afetch is None:
    bad.append("build-android does not fetch the external module")
else:
    st = asteps[afetch]
    if "needs.plan.outputs.signed == 'true' && secrets.EXT_MODULE_DEPLOY_KEY" not in st or "vars.EXT_MODULE_REPO" not in st or "id: ext_module" not in st:
        bad.append("the Android fetch step does not take the secret and the variable by name, as step ext_module")
    if abuild is not None and afetch > abuild:
        bad.append("the Android module is fetched after the first build")
gradles = [st for st in asteps if "./gradlew" in st and "assemble" in st]
if not gradles or any('-PextModuleDir="${GITHUB_WORKSPACE}/olcbox/build/ext-module-android"' not in st for st in gradles):
    bad.append("an Android build does not take the staged module (-PextModuleDir)")
if ajob.count("ext-module.sh check-android") != 3 or "steps.ext_module.outputs.present" not in ajob:
    bad.append("the Android packages are not checked against the fetch (APK, AAB, armeabi-v7a APK)")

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
    print("ok   the pins, the release's iOS and Android jobs, the app target's phase and the notices agree")
sys.exit(1 if bad else 0)
PY

exit "$fail"
