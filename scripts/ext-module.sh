#!/usr/bin/env bash
# The external module in the iPhone and Android releases: fetched, embedded, checked.
#
# The module (GhostlaneExt.framework) is a closed component the tunnel extension
# loads at run time when it is there (iosApp/PacketTunnel/ExtModule.swift); a
# build without it is the app as it always was. Nothing here reads what is
# inside it, and the log names only the file and its hash.
#
#   scripts/ext-module.sh fetch [--pin FILE] DEST
#       With the secret EXT_MODULE_DEPLOY_KEY (the private key, in the
#       environment) and the pin of scripts/ext-module-pin.sh both set: fetches
#       ios/GhostlaneExt.xcframework.zip at EXT_MODULE_REF from the repository
#       EXT_MODULE_REPO (owner/name on GitHub, or a git URL) over SSH with that
#       key, fails unless its SHA-256 is EXT_MODULE_SHA256, and unpacks
#       DEST/GhostlaneExt.xcframework. Without the secret or with an empty pin it
#       prints `external module: not present`, removes DEST/GhostlaneExt.xcframework
#       and succeeds. Writes present=true|false to $GITHUB_OUTPUT when set.
#
#   scripts/ext-module.sh fetch --platform android [--pin FILE] DEST
#       The Android module: the same secret, repository and rules, with the
#       second pair of the pin (EXT_MODULE_ANDROID_REF, EXT_MODULE_ANDROID_SHA256).
#       Fetches android/glext-android.zip at that ref, fails unless its SHA-256
#       is the pinned one and its members are exactly arm64-v8a/libglext.so,
#       armeabi-v7a/libglext.so and x86_64/libglext.so (nothing else, no path
#       that leaves the folder), and stages them as DEST/jniLibs/<abi>/libglext.so,
#       which the build's jniLibs takes (-PextModuleDir=DEST). Without the secret
#       or with an empty pin: `external module: not present`, DEST/jniLibs removed,
#       success, present=false. `--platform ios` is the default and the fetch above.
#
#   scripts/ext-module.sh check-android PACKAGE PRESENT [ABI...]
#       The built APK or AAB carries libglext.so for each ABI named (all three
#       when none is) exactly when PRESENT is true, each exporting the slot's
#       version function, and no other library in it exports a `glext_` symbol.
#
#   scripts/ext-module.sh embed
#       The app target's last build phase. For a device build, copies the device
#       slice of build/ext-module/GhostlaneExt.xcframework, when the fetch left
#       one, into the app's Frameworks and signs it with the app's identity;
#       otherwise makes sure no module from an earlier build is there. An
#       unsigned build never carries it: its IPA is kept as a public artifact. The app's
#       Frameworks and not the extension's: App Store Connect refuses an app
#       extension that holds a Frameworks folder (ITMS-90206), and an
#       extension loads what its containing app embeds (ExtModule.embedded).
#
#   scripts/ext-module.sh check APP PRESENT
#       The built app (iosApp.app) carries the module exactly when PRESENT is
#       true, in its Frameworks and nowhere in its extension, and its own
#       binaries define none of the slot's functions (the module is never linked
#       into them).
#
#   scripts/ext-module.sh dsyms FROM TO
#       Copies the archive's dSYMs FROM to TO without any of the module's, and
#       fails if one is left: the dSYM artifact of a release holds none of it.
#
# Needs bash, git, python3 and ssh (fetch); Xcode's codesign (embed); nm (check).
#
# ai-generated: the whole file.
set -euo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
NAME="GhostlaneExt"
ZIP="$NAME.xcframework.zip"
ANDROID_ZIP="glext-android.zip"
ANDROID_ABIS="arm64-v8a armeabi-v7a x86_64"

die() { echo "::error::external module: $*" >&2; exit 1; }

sha256_of() {
  if command -v sha256sum > /dev/null 2>&1; then
    sha256sum "$1" | cut -d' ' -f1
  else
    shasum -a 256 "$1" | cut -d' ' -f1
  fi
}

output() {
  if [ -n "${GITHUB_OUTPUT:-}" ]; then echo "$1" >> "$GITHUB_OUTPUT"; fi
}

# The device slice's framework inside an xcframework, or nothing.
device_slice() {
  local slice
  for slice in "$1"/ios-arm64*; do
    case "$slice" in *simulator*) continue ;; esac
    if [ -f "$slice/$NAME.framework/$NAME" ]; then
      echo "$slice/$NAME.framework"
      return 0
    fi
  done
  return 1
}

fetch() {
  local pin="$here/ext-module-pin.sh" dest platform=ios
  while [ "${1:-}" = "--pin" ] || [ "${1:-}" = "--platform" ]; do
    if [ "$1" = "--pin" ]; then pin="${2:?usage: ext-module.sh fetch [--platform ios|android] [--pin FILE] DEST}"; else platform="${2:?usage: ext-module.sh fetch [--platform ios|android] [--pin FILE] DEST}"; fi
    shift 2
  done
  case "$platform" in
    ios) ;;
    android) fetch_android "$pin" "${1:?usage: ext-module.sh fetch --platform android [--pin FILE] DEST}"; return ;;
    *) die "the platform is ios or android" ;;
  esac
  dest="${1:?usage: ext-module.sh fetch [--pin FILE] DEST}"
  local EXT_MODULE_REF="" EXT_MODULE_SHA256=""
  # shellcheck source=scripts/ext-module-pin.sh
  . "$pin"
  mkdir -p "$dest"
  rm -rf "${dest:?}/$NAME.xcframework"
  if [ -z "${EXT_MODULE_DEPLOY_KEY:-}" ] || [ -z "$EXT_MODULE_REF" ] || [ -z "$EXT_MODULE_SHA256" ]; then
    echo "external module: not present"
    output "present=false"
    return 0
  fi
  [[ "$EXT_MODULE_SHA256" =~ ^[0-9a-fA-F]{64}$ ]] || die "EXT_MODULE_SHA256 in the pin is not a SHA-256"
  [[ "$EXT_MODULE_REF" =~ ^[A-Za-z0-9][A-Za-z0-9._/-]*$ ]] || die "EXT_MODULE_REF in the pin is not a ref"
  local repo="${EXT_MODULE_REPO:-}" url
  [ -n "$repo" ] || die "the repository variable EXT_MODULE_REPO is not set"
  case "$repo" in
    *:*) url="$repo" ;;
    *) [[ "$repo" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || die "EXT_MODULE_REPO is neither owner/name nor a git URL"
       url="git@github.com:$repo.git" ;;
  esac

  work="$(mktemp -d)"
  trap 'rm -rf "$work"' EXIT
  (umask 077 && printf '%s\n' "$EXT_MODULE_DEPLOY_KEY" > "$work/key")
  # The host is taken on first sight: the file's integrity is the pinned hash,
  # not the connection's.
  export GIT_SSH_COMMAND="ssh -i '$work/key' -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=accept-new -o UserKnownHostsFile='$work/known_hosts'"
  git init -q "$work/repo" > /dev/null 2>&1
  # Quiet on purpose: git's own lines name the repository.
  if ! git -C "$work/repo" fetch -q --depth 1 --no-tags "$url" "$EXT_MODULE_REF" > /dev/null 2>&1; then
    die "the module's repository could not be fetched at the pinned ref"
  fi
  if ! git -C "$work/repo" cat-file blob "FETCH_HEAD:ios/$ZIP" > "$work/$ZIP" 2> /dev/null; then
    die "$ZIP is not in the module's repository at the pinned ref"
  fi
  local got want
  got="$(sha256_of "$work/$ZIP")"
  want="$(printf '%s' "$EXT_MODULE_SHA256" | tr 'A-F' 'a-f')"
  echo "external module: $ZIP sha256 $got"
  [ "$got" = "$want" ] || die "$ZIP sha256 $got is not the pinned $want"

  # Every member inside GhostlaneExt.xcframework/, none outside it.
  python3 -I - "$work/$ZIP" "$NAME.xcframework/" <<'PY' || die "$ZIP holds files outside $NAME.xcframework"
import sys, zipfile
prefix = sys.argv[2]
names = zipfile.ZipFile(sys.argv[1]).namelist()
bad = [n for n in names if not n.startswith(prefix) or ".." in n.split("/") or n.startswith("/")]
sys.exit(1 if bad or not names else 0)
PY
  if command -v ditto > /dev/null 2>&1; then
    ditto -x -k "$work/$ZIP" "$dest"
  else
    python3 -I -c 'import sys, zipfile; zipfile.ZipFile(sys.argv[1]).extractall(sys.argv[2])' "$work/$ZIP" "$dest"
  fi
  device_slice "$dest/$NAME.xcframework" > /dev/null || die "$ZIP has no device slice of $NAME.framework"
  output "present=true"
}

# The Android module: android/glext-android.zip at the second pair of the pin,
# staged as DEST/jniLibs/<abi>/libglext.so.
fetch_android() {
  local pin="$1" dest="$2"
  local EXT_MODULE_ANDROID_REF="" EXT_MODULE_ANDROID_SHA256=""
  # shellcheck source=scripts/ext-module-pin.sh
  . "$pin"
  mkdir -p "$dest"
  rm -rf "${dest:?}/jniLibs"
  if [ -z "${EXT_MODULE_DEPLOY_KEY:-}" ] || [ -z "$EXT_MODULE_ANDROID_REF" ] || [ -z "$EXT_MODULE_ANDROID_SHA256" ]; then
    echo "external module: not present"
    output "present=false"
    return 0
  fi
  [[ "$EXT_MODULE_ANDROID_SHA256" =~ ^[0-9a-fA-F]{64}$ ]] || die "EXT_MODULE_ANDROID_SHA256 in the pin is not a SHA-256"
  [[ "$EXT_MODULE_ANDROID_REF" =~ ^[A-Za-z0-9][A-Za-z0-9._/-]*$ ]] || die "EXT_MODULE_ANDROID_REF in the pin is not a ref"
  local repo="${EXT_MODULE_REPO:-}" url
  [ -n "$repo" ] || die "the repository variable EXT_MODULE_REPO is not set"
  case "$repo" in
    *:*) url="$repo" ;;
    *) [[ "$repo" =~ ^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$ ]] || die "EXT_MODULE_REPO is neither owner/name nor a git URL"
       url="git@github.com:$repo.git" ;;
  esac

  work="$(mktemp -d)"
  trap 'rm -rf "$work"' EXIT
  (umask 077 && printf '%s\n' "$EXT_MODULE_DEPLOY_KEY" > "$work/key")
  export GIT_SSH_COMMAND="ssh -i '$work/key' -o IdentitiesOnly=yes -o BatchMode=yes -o StrictHostKeyChecking=accept-new -o UserKnownHostsFile='$work/known_hosts'"
  git init -q "$work/repo" > /dev/null 2>&1
  if ! git -C "$work/repo" fetch -q --depth 1 --no-tags "$url" "$EXT_MODULE_ANDROID_REF" > /dev/null 2>&1; then
    die "the module's repository could not be fetched at the pinned ref"
  fi
  if ! git -C "$work/repo" cat-file blob "FETCH_HEAD:android/$ANDROID_ZIP" > "$work/$ANDROID_ZIP" 2> /dev/null; then
    die "$ANDROID_ZIP is not in the module's repository at the pinned ref"
  fi
  local got want
  got="$(sha256_of "$work/$ANDROID_ZIP")"
  want="$(printf '%s' "$EXT_MODULE_ANDROID_SHA256" | tr 'A-F' 'a-f')"
  echo "external module: $ANDROID_ZIP sha256 $got"
  [ "$got" = "$want" ] || die "$ANDROID_ZIP sha256 $got is not the pinned $want"

  # Exactly the three libraries (and their folders), each written by its own
  # fixed name: nothing the zip says about a path is used.
  python3 -I - "$work/$ANDROID_ZIP" "$dest/jniLibs" $ANDROID_ABIS <<'PY' || die "$ANDROID_ZIP does not hold exactly the module's libraries"
import os, sys, zipfile
zf = zipfile.ZipFile(sys.argv[1])
out = sys.argv[2]
abis = sys.argv[3:]
want = {f"{abi}/libglext.so" for abi in abis}
dirs = {f"{abi}/" for abi in abis}
files = [i for i in zf.infolist() if not i.filename.endswith("/")]
names = {i.filename for i in files}
stray = [i.filename for i in zf.infolist() if i.filename.endswith("/") and i.filename not in dirs]
if names != want or len(files) != len(want) or stray:
    sys.exit(1)
for abi in abis:
    data = zf.read(f"{abi}/libglext.so")
    if not data.startswith(b"\x7fELF"):
        sys.exit(1)
    os.makedirs(f"{out}/{abi}", exist_ok=True)
    with open(f"{out}/{abi}/libglext.so", "wb") as f:
        f.write(data)
PY
  output "present=true"
}

check_android() {
  local pkg="${1:?usage: ext-module.sh check-android PACKAGE PRESENT [ABI...]}" present="${2:?usage: ext-module.sh check-android PACKAGE PRESENT [ABI...]}"
  shift 2
  local abis="${*:-$ANDROID_ABIS}"
  [ -f "$pkg" ] || die "no package at $pkg"
  python3 -I - "$pkg" "$present" $abis <<'PY' || exit 1
import struct, sys, zipfile

pkg, present = sys.argv[1], sys.argv[2] == "true"
abis = sys.argv[3:]
errors = []

def exports(data):
    """The defined dynamic symbols of an ELF shared object, or None when unreadable."""
    try:
        if data[:4] != b"\x7fELF" or data[5] != 1:
            return None
        is64 = data[4] == 2
        if is64:
            shoff, = struct.unpack_from("<Q", data, 0x28)
            shentsize, shnum = struct.unpack_from("<HH", data, 0x3A)
        else:
            shoff, = struct.unpack_from("<I", data, 0x20)
            shentsize, shnum = struct.unpack_from("<HH", data, 0x2E)
        if not shoff or not shnum:
            return None
        sections = []
        for i in range(shnum):
            base = shoff + i * shentsize
            if is64:
                typ, = struct.unpack_from("<I", data, base + 4)
                off, size, link = struct.unpack_from("<QQI", data, base + 0x18)
                entsize, = struct.unpack_from("<Q", data, base + 0x38)
            else:
                typ, = struct.unpack_from("<I", data, base + 4)
                off, size, link = struct.unpack_from("<III", data, base + 0x10)
                entsize, = struct.unpack_from("<I", data, base + 0x24)
            sections.append((typ, off, size, link, entsize))
        found = set()
        for typ, off, size, link, entsize in sections:
            if typ != 11:  # SHT_DYNSYM
                continue
            stroff = sections[link][1]
            step = entsize or (24 if is64 else 16)
            for pos in range(off, off + size, step):
                if is64:
                    name, info, other, shndx = struct.unpack_from("<IBBH", data, pos)
                else:
                    name, value, symsize, info, other, shndx = struct.unpack_from("<IIIBBH", data, pos)
                if shndx == 0:
                    continue
                end = data.index(b"\0", stroff + name)
                found.add(data[stroff + name:end].decode("latin-1"))
        return found
    except (struct.error, IndexError, ValueError):
        return None

with zipfile.ZipFile(pkg) as zf:
    modules = {}
    for info in zf.infolist():
        if not info.filename.endswith(".so"):
            continue
        data = zf.read(info.filename)
        syms = exports(data)
        if syms is None:
            # Sections stripped: the plain text of the name is the next best look.
            hit = b"glext_abi_version" in data
            syms = {"glext_abi_version"} if hit else set()
        glext = sorted(s for s in syms if s.startswith("glext_"))
        parts = info.filename.split("/")
        if parts[-1] == "libglext.so":
            modules[info.filename] = glext
        elif glext:
            errors.append(f"{info.filename} exports {len(glext)} of the slot's functions")

if present:
    for abi in abis:
        hits = [n for n in modules if n.endswith(f"lib/{abi}/libglext.so")]
        if len(hits) != 1:
            errors.append(f"the package holds {len(hits)} copies of the module for {abi}, not one")
        elif "glext_abi_version" not in modules[hits[0]]:
            errors.append(f"the module for {abi} does not export the slot's version function")
    stray = [n for n in modules if not any(n.endswith(f"lib/{abi}/libglext.so") for abi in abis)]
    if stray:
        errors.append(f"the package holds the module for an ABI it was not built for: {stray}")
elif modules:
    errors.append("a build without the module carries one")

for e in errors:
    print(f"::error::external module: {e}", file=sys.stderr)
if not errors:
    print("external module: carried in the package for " + ", ".join(abis) if present else "external module: not carried")
sys.exit(1 if errors else 0)
PY
}

embed() {
  local src="$SRCROOT/../build/ext-module/$NAME.xcframework"
  local frameworks="$TARGET_BUILD_DIR/$FRAMEWORKS_FOLDER_PATH"
  # A module an earlier build left here is not this build's.
  rm -rf "${frameworks:?}/$NAME.framework"
  if [ "${PLATFORM_NAME:-}" != "iphoneos" ]; then
    return 0
  fi
  local framework
  if ! framework="$(device_slice "$src")"; then
    echo "external module: not present"
    return 0
  fi
  if [ "${CODE_SIGNING_ALLOWED:-YES}" != "YES" ] || [ -z "${EXPANDED_CODE_SIGN_IDENTITY:-}" ]; then
    echo "external module: not embedded in an unsigned build"
    return 0
  fi
  mkdir -p "$frameworks"
  ditto "$framework" "$frameworks/$NAME.framework"
  # Nothing in the extension reads the module's headers.
  rm -rf "$frameworks/$NAME.framework/Headers" "$frameworks/$NAME.framework/Modules"
  codesign --force --sign "$EXPANDED_CODE_SIGN_IDENTITY" --timestamp=none \
    --preserve-metadata=identifier "$frameworks/$NAME.framework"
  echo "external module: $NAME.framework embedded"
}

check() {
  local app="${1:?usage: ext-module.sh check APP PRESENT}" present="${2:?usage: ext-module.sh check APP PRESENT}"
  local module="$app/Frameworks/$NAME.framework"
  if [ "$present" = "true" ]; then
    [ -f "$module/$NAME" ] || die "the build fetched the module and the app does not carry it"
    echo "external module: carried in the app's Frameworks"
  else
    [ ! -e "$module" ] || die "a build without the module carries one"
    echo "external module: not carried"
  fi
  if find "$app/PlugIns" -path "*.appex/Frameworks" 2> /dev/null | grep -q .; then
    die "an extension holds a Frameworks folder (ITMS-90206)"
  fi
  # The module is reached by dlopen only: the app's and the extension's own
  # binaries define none of the slot's functions.
  local bin defined
  for bin in "$app/$(basename "$app" .app)" "$app/PlugIns/PacketTunnel.appex/PacketTunnel"; do
    [ -f "$bin" ] || continue
    defined="$(nm -gU "$bin" 2> /dev/null | grep -c ' _glext_' || true)"
    [ "${defined:-0}" -eq 0 ] || die "$(basename "$bin") defines $defined of the slot's functions"
  done
}

dsyms() {
  local from="${1:?usage: ext-module.sh dsyms FROM TO}" to="${2:?usage: ext-module.sh dsyms FROM TO}"
  mkdir -p "$to"
  local entry
  if [ -d "$from" ]; then
    for entry in "$from"/*; do
      [ -e "$entry" ] || continue
      case "$(basename "$entry")" in "$NAME".*) continue ;; esac
      cp -R "$entry" "$to/"
    done
  fi
  if find "$to" -iname "*$NAME*" | grep -q .; then
    die "the dSYMs still hold an entry of the module"
  fi
  echo "dSYMs: $(find "$to" -maxdepth 1 -mindepth 1 | wc -l | tr -d ' ') kept, none of the external module"
}

cmd="${1:-}"
shift || true
case "$cmd" in
  fetch) fetch "$@" ;;
  embed) embed ;;
  check) check "$@" ;;
  check-android) check_android "$@" ;;
  dsyms) dsyms "$@" ;;
  *) echo "usage: ext-module.sh fetch [--platform ios|android] [--pin FILE] DEST | embed | check APP PRESENT | check-android PACKAGE PRESENT [ABI...] | dsyms FROM TO" >&2; exit 2 ;;
esac
