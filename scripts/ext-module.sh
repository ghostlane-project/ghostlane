#!/usr/bin/env bash
# The external module in the iPhone, Android and desktop releases: fetched, embedded, checked.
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
#   scripts/ext-module.sh fetch --platform desktop --target TARGET [--target TARGET...] [--pin FILE] DEST
#       The program of the desktop apps, the Linux CLI and the router packages:
#       the same secret, repository and rules, with the desktop pair of the pin
#       (EXT_MODULE_DESKTOP_REF and, per target, EXT_MODULE_DESKTOP_SHA256_<TARGET>).
#       For each TARGET (a Rust triple) fetches desktop/ghostlane-ext-TARGET.zip at
#       that ref, fails unless its SHA-256 is the target's and the zip holds exactly
#       one member, ghostlane-ext (ghostlane-ext.exe for a Windows target), a program
#       of the target's format, and stages it as DEST/TARGET/ghostlane-ext[.exe].
#       Without the secret, or with no hash for the target: `external module: not
#       present`, DEST/TARGET removed, success. present=true when every target was
#       staged, present=false when none was; some and not others fails, so a job
#       never ships half of its packages with the module.
#
#   scripts/ext-module.sh check-files PRESENT NAME PACKAGE...
#       Each package (tar.gz, zip, deb, ipk, Alpine apk, rpm, Arch zst) holds a
#       file named NAME exactly once when PRESENT is true and not at all when it
#       is false.
#
#   scripts/ext-module.sh check-jars PRESENT NAME DIR
#       The jars under DIR (an unpacked AppImage, a copy of a DMG's app, an
#       unpacked zip) hold native/NAME in exactly one jar when PRESENT is true
#       and in none when it is false.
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
  local -a targets=()
  while [ "${1:-}" = "--pin" ] || [ "${1:-}" = "--platform" ] || [ "${1:-}" = "--target" ]; do
    case "$1" in
      --pin) pin="${2:?usage: ext-module.sh fetch [--platform ios|android|desktop] [--target TARGET] [--pin FILE] DEST}" ;;
      --platform) platform="${2:?usage: ext-module.sh fetch [--platform ios|android|desktop] [--target TARGET] [--pin FILE] DEST}" ;;
      --target) targets+=("${2:?usage: ext-module.sh fetch --platform desktop --target TARGET [--pin FILE] DEST}") ;;
    esac
    shift 2
  done
  case "$platform" in
    ios) ;;
    android) fetch_android "$pin" "${1:?usage: ext-module.sh fetch --platform android [--pin FILE] DEST}"; return ;;
    desktop) fetch_desktop "$pin" "${targets[@]}" "${1:?usage: ext-module.sh fetch --platform desktop --target TARGET [--pin FILE] DEST}"; return ;;
    *) die "the platform is ios, android or desktop" ;;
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
  [ -n "$repo" ] || die "the repository secret EXT_MODULE_REPO is not set"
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
  [ -n "$repo" ] || die "the repository secret EXT_MODULE_REPO is not set"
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

# The desktop, CLI and router program: desktop/ghostlane-ext-<target>.zip at the
# desktop ref, one member, staged as DEST/<target>/ghostlane-ext[.exe].
fetch_desktop() {
  local pin="$1"; shift
  local dest="${!#}"
  local -a targets=("${@:1:$#-1}")
  [ "${#targets[@]}" -gt 0 ] || die "fetch --platform desktop needs at least one --target"
  local EXT_MODULE_DESKTOP_REF=""
  # shellcheck source=scripts/ext-module-pin.sh
  . "$pin"
  mkdir -p "$dest"
  local target var want staged=0 name
  for target in "${targets[@]}"; do
    [[ "$target" =~ ^[a-z0-9_]+(-[a-z0-9_]+){2,3}$ ]] || die "$target is not a Rust target"
    rm -rf "${dest:?}/$target"
  done
  local have_secret=0
  [ -n "${EXT_MODULE_DEPLOY_KEY:-}" ] && have_secret=1
  local -a todo=()
  for target in "${targets[@]}"; do
    var="EXT_MODULE_DESKTOP_SHA256_$(printf '%s' "$target" | tr 'a-z-' 'A-Z_')"
    want="${!var:-}"
    if [ "$have_secret" = 1 ] && [ -n "$EXT_MODULE_DESKTOP_REF" ] && [ -n "$want" ]; then
      todo+=("$target")
    else
      echo "external module: not present for $target"
    fi
  done
  if [ "${#todo[@]}" -eq 0 ]; then
    echo "external module: not present"
    output "present=false"
    return 0
  fi
  [[ "$EXT_MODULE_DESKTOP_REF" =~ ^[A-Za-z0-9][A-Za-z0-9._/-]*$ ]] || die "EXT_MODULE_DESKTOP_REF in the pin is not a ref"
  local repo="${EXT_MODULE_REPO:-}" url
  [ -n "$repo" ] || die "the repository secret EXT_MODULE_REPO is not set"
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
  if ! git -C "$work/repo" fetch -q --depth 1 --no-tags "$url" "$EXT_MODULE_DESKTOP_REF" > /dev/null 2>&1; then
    die "the module's repository could not be fetched at the pinned ref"
  fi
  for target in "${todo[@]}"; do
    var="EXT_MODULE_DESKTOP_SHA256_$(printf '%s' "$target" | tr 'a-z-' 'A-Z_')"
    want="${!var}"
    [[ "$want" =~ ^[0-9a-fA-F]{64}$ ]] || die "$var in the pin is not a SHA-256"
    local zip="ghostlane-ext-$target.zip"
    if ! git -C "$work/repo" cat-file blob "FETCH_HEAD:desktop/$zip" > "$work/$zip" 2> /dev/null; then
      die "$zip is not in the module's repository at the pinned ref"
    fi
    local got
    got="$(sha256_of "$work/$zip")"
    want="$(printf '%s' "$want" | tr 'A-F' 'a-f')"
    echo "external module: $zip sha256 $got"
    [ "$got" = "$want" ] || die "$zip sha256 $got is not the pinned $want"
    # Exactly one member, by its own fixed name, a program of the target's format:
    # nothing the zip says about a path is used.
    case "$target" in *windows*) name="ghostlane-ext.exe" ;; *) name="ghostlane-ext" ;; esac
    mkdir -p "$dest/$target"
    python3 -I - "$work/$zip" "$dest/$target/$name" "$name" "$target" <<'PY' || { rm -rf "${dest:?}/$target"; die "$zip does not hold exactly $name, a program of $target"; }
import sys, zipfile
src, out, name, target = sys.argv[1:5]
zf = zipfile.ZipFile(src)
infos = zf.infolist()
if len(infos) != 1 or infos[0].filename != name or infos[0].is_dir():
    sys.exit(1)
data = zf.read(name)
if "windows" in target:
    ok = data[:2] == b"MZ"
elif "apple" in target:
    ok = data[:4] in (b"\xcf\xfa\xed\xfe", b"\xce\xfa\xed\xfe", b"\xfe\xed\xfa\xcf", b"\xfe\xed\xfa\xce", b"\xca\xfe\xba\xbe")
else:
    ok = data[:4] == b"\x7fELF"
if not ok:
    sys.exit(1)
with open(out, "wb") as f:
    f.write(data)
PY
    chmod 0755 "$dest/$target/$name"
    staged=$((staged + 1))
  done
  if [ "$staged" -ne "${#targets[@]}" ]; then
    for target in "${targets[@]}"; do rm -rf "${dest:?}/$target"; done
    die "the pin lists the module for $staged of ${#targets[@]} targets: a job carries it for all or for none"
  fi
  output "present=true"
}

# The member paths of a package, one a line.
list_package() {
  case "$1" in
    *.pkg.tar.zst) zstd -dc "$1" | tar -t ;;
    *.rpm) rpm -qlp "$1" ;;
    *.tar.gz | *.tgz | *.zip | *.jar | *.deb | *.ipk | *.apk)
      python3 -I - "$1" <<'PY'
import gzip, io, sys, tarfile, zipfile
path = sys.argv[1]

def tar_names(data):
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:", ignore_zeros=True) as t:
        return [m.name for m in t.getmembers()]

def gunzip_all(data):
    # Every gzip member in turn (an Alpine package is three of them).
    out = b""
    while data:
        d = __import__("zlib").decompressobj(31)
        out += d.decompress(data)
        data = d.unused_data
    return out

raw = open(path, "rb").read()
if path.endswith((".zip", ".jar")):
    names = zipfile.ZipFile(path).namelist()
elif path.endswith(".deb"):
    names = []
    i = 8
    while i + 60 <= len(raw):
        name = raw[i:i + 16].decode().strip()
        size = int(raw[i + 48:i + 58].decode().strip())
        body = raw[i + 60:i + 60 + size]
        if name.startswith("data.tar"):
            if name.endswith(".gz"):
                body = gunzip_all(body)
            elif name.endswith(".xz"):
                import lzma
                body = lzma.decompress(body)
            elif name.endswith(".tar"):
                pass
            else:
                sys.exit("a deb whose data is " + name)
            names = tar_names(body)
        i += 60 + size + (size & 1)
elif path.endswith(".ipk"):
    names = []
    with tarfile.open(fileobj=io.BytesIO(gunzip_all(raw)), mode="r:", ignore_zeros=True) as t:
        for m in t.getmembers():
            if m.name.endswith("data.tar.gz"):
                names = tar_names(gunzip_all(t.extractfile(m).read()))
else:
    names = tar_names(gunzip_all(raw))
print("\n".join(names))
PY
      ;;
    *) die "no way to list $1" ;;
  esac
}

check_files() {
  local present="${1:?usage: ext-module.sh check-files PRESENT NAME PACKAGE...}" name="${2:?usage: ext-module.sh check-files PRESENT NAME PACKAGE...}"
  shift 2
  [ "$#" -gt 0 ] || die "check-files names no package"
  local pkg n bad=0
  for pkg in "$@"; do
    [ -f "$pkg" ] || die "no package at $pkg"
    n="$(list_package "$pkg" | awk -v want="$name" '{ sub(/\/$/, ""); k = split($0, p, "/"); if (p[k] == want) c++ } END { print c + 0 }')"
    if [ "$present" = "true" ]; then
      [ "$n" = 1 ] || { echo "::error::external module: $(basename "$pkg") holds $n copies of $name, not one" >&2; bad=1; }
    else
      [ "$n" = 0 ] || { echo "::error::external module: a build without the module: $(basename "$pkg") holds $name" >&2; bad=1; }
    fi
  done
  [ "$bad" = 0 ] || exit 1
  if [ "$present" = "true" ]; then echo "external module: $name carried in $# package(s)"; else echo "external module: $name not carried in $# package(s)"; fi
}

check_jars() {
  local present="${1:?usage: ext-module.sh check-jars PRESENT NAME DIR}" name="${2:?usage: ext-module.sh check-jars PRESENT NAME DIR}" dir="${3:?usage: ext-module.sh check-jars PRESENT NAME DIR}"
  [ -d "$dir" ] || die "no directory at $dir"
  local jar n=0
  while IFS= read -r -d '' jar; do
    if python3 -I -c 'import sys, zipfile; sys.exit(0 if sys.argv[2] in zipfile.ZipFile(sys.argv[1]).namelist() else 1)' "$jar" "native/$name" 2> /dev/null; then
      n=$((n + 1))
    fi
  done < <(find "$dir" -type f -name '*.jar' -print0)
  if [ "$present" = "true" ]; then
    [ "$n" = 1 ] || die "the jars hold native/$name in $n places, not one"
    echo "external module: native/$name carried in the app's jar"
  else
    [ "$n" = 0 ] || die "a build without the module carries native/$name in $n jar(s)"
    echo "external module: native/$name not carried"
  fi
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
  # The module is reached by dlopen only: the app's and the extensions' own
  # binaries define none of the slot's functions.
  local bin defined
  for bin in "$app/$(basename "$app" .app)" "$app/PlugIns/PacketTunnel.appex/PacketTunnel" \
    "$app/PlugIns/Controls.appex/Controls"; do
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
  check-files) check_files "$@" ;;
  check-jars) check_jars "$@" ;;
  dsyms) dsyms "$@" ;;
  *) echo "usage: ext-module.sh fetch [--platform ios|android|desktop] [--target TARGET] [--pin FILE] DEST | check-files PRESENT NAME PACKAGE... | check-jars PRESENT NAME DIR | embed | check APP PRESENT | check-android PACKAGE PRESENT [ABI...] | dsyms FROM TO" >&2; exit 2 ;;
esac
