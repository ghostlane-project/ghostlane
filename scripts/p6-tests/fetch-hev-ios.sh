#!/usr/bin/env bash
# fetch-hev-ios.sh takes the iOS tunnel library only if the zip it downloaded has
# the pinned SHA-256: a replaced release asset is refused and leaves nothing in
# the destination. A fake curl serves the zips; nothing leaves the machine.
#
#   scripts/p6-tests/fetch-hev-ios.sh
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
tool="$root/scripts/fetch-hev-ios.sh"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
failed=0
fail() { echo "FAIL: $*"; failed=1; }
pass() { echo "ok: $*"; }

mkzip() { # <name> <marker>: a zip with the files the script checks, plus a marker
  local d="$work/src-$1/HevSocks5Tunnel.xcframework"
  for slice in ios-arm64 ios-arm64_x86_64-simulator macos-arm64_x86_64; do
    mkdir -p "$d/$slice"; echo "$2" > "$d/$slice/libhev-socks5-tunnel.a"
  done
  mkdir -p "$d/ios-arm64/Headers/HevSocks5Tunnel"; : > "$d/ios-arm64/Headers/HevSocks5Tunnel/module.modulemap"
  (cd "$work/src-$1" && python3 -I -c 'import shutil,sys; shutil.make_archive(sys.argv[1],"zip",".")' "$work/$1")
}
mkzip good one
mkzip bad two
mkdir -p "$work/bin"
cat > "$work/bin/curl" <<'SH'
#!/usr/bin/env bash
out=""; while [ $# -gt 0 ]; do [ "$1" = "-o" ] && out="$2"; shift; done
cp "$FAKE_ZIP" "$out"
SH
chmod +x "$work/bin/curl"
want="$(sha256sum "$work/good.zip" | cut -d' ' -f1)"
run() { # <zip> <sha> <dest>
  PATH="$work/bin:$PATH" FAKE_ZIP="$1" HEV_IOS_ZIP_SHA256="$2" HEV_CACHE_DIR="$work/cache-$3" bash "$tool" "$work/dest-$3" >"$work/out-$3" 2>&1
}

if run "$work/good.zip" "$want" a; then pass "the pinned zip is taken"; else fail "the pinned zip was refused: $(cat "$work/out-a")"; fi
if run "$work/bad.zip" "$want" b; then fail "a zip with another hash was taken"; else
  grep -q "refusing it" "$work/out-b" && [ ! -e "$work/dest-b/HevSocks5Tunnel.xcframework" ] \
    && pass "a zip with another hash is refused and nothing is unpacked" || fail "refused without the message, or something was unpacked"
fi
# no hash known for the tag and none given: refused too
if PATH="$work/bin:$PATH" FAKE_ZIP="$work/good.zip" HEV_RELEASE_TAG=hev-unknown HEV_CACHE_DIR="$work/cache-c" bash "$tool" "$work/dest-c" >/dev/null 2>&1; then
  fail "a tag with no pinned hash was taken"; else pass "a tag with no pinned hash is refused"; fi
# the real pin names a hash, and was made of the patches that are here
# shellcheck source=scripts/hev-pins.sh
. "$root/scripts/hev-pins.sh"
grep -q "$HEV_TAG) WANT_SHA256=\"[0-9a-f]\{64\}\"" "$tool" && pass "the current tag has a 64-hex pin" || fail "the current tag, $HEV_TAG, has no pin"
sum="$(cat "$root"/scripts/hev-patches-ios/*.patch | sha256sum | cut -d' ' -f1)"
[ "$sum" = "$HEV_PATCHES_SHA256" ] && pass "the patches are the ones of build $HEV_BUILD" \
  || fail "scripts/hev-patches-ios has the sum $sum, build $HEV_BUILD was made with $HEV_PATCHES_SHA256: another build number, and the library built anew"
exit "$failed"
