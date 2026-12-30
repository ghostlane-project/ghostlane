#!/usr/bin/env bash
# build-router.sh <mipsel|aarch64>: the router package of one architecture.
#
#   ghostlane            this crate for the router target, built here with the
#                        core's router recipe (scripts/build-ghostlane-router.sh
#                        --env: the same nightly, cross compiler and flags) and
#                        GHOSTLANE_BUILD_PROFILE=router, so its defaults are
#                        the router's: config under /etc/ghostlane, the socket
#                        /var/run/ghostlane.sock, the proxy and not the tun
#   ghostlane-engine     the core's engine with the rooms, from
#                        scripts/build-ghostlane-router.sh (CORE_OUT, default
#                        out/router: bin/<target>/ghostlane-engine)
#
# Under cli/dist/:
#   ghostlane-cli-<ver>-router-<arch>.tar.gz       the two programs, the
#                                                  Entware init script, the
#                                                  default config, the guide
#   ghostlane-cli-<ver>-router-<arch>-engine.upx   the same engine packed
#                                                  with UPX (about a third of
#                                                  the size on flash; it
#                                                  unpacks into RAM, ~+10 MB)
#   ghostlane-cli-<ver>-router-<arch>.ipk          the Entware package, made
#                                                  from that tarball
#                                                  (make-ipk.sh)
#   ghostlane_<ver>_<openwrt-arch>.ipk             OpenWrt's packages for opkg
#   ghostlane_<ver>_<openwrt-arch>.apk             (24.10 and older) and for
#                                                  apk-tools 3 (25.12), one
#                                                  file per OpenWrt
#                                                  architecture name of the
#                                                  CPU, with a procd init
#                                                  script (make-ipk.sh
#                                                  openwrt, make-apk.sh)
#
#   ghostlane-ext        the external module's program, only in a build that
#                        fetched one (EXT_MODULE_DIR, scripts/ext-module.sh);
#                        beside the engine in the tarball and in every package
#
# No ghostlane-hev: a router routes with its own tools (XKeen, Podkop), and
# the tun stays off. VERSION and CRYPT_KEY_V1 as for the other packages;
# GHOSTLANE_UPX names the upx program (default: upx on PATH, install-upx.sh
# fetches it). Not UPX: upx itself reads that variable as its options.
# APK names the apk-tools 3 program that makes the .apk files (default: apk
# on PATH, install-apk-tools.sh fetches it); a build without one stops, it
# never writes an .apk of another format.
set -euo pipefail

arch="${1:?usage: build-router.sh <mipsel|aarch64>}"
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cli="$(cd "$here/../.." && pwd)"
root="$(cd "$cli/.." && pwd)"
case "$arch" in
  mipsel) target=mipsel-unknown-linux-musl ;;
  aarch64) target=aarch64-unknown-linux-musl ;;
  *) echo "build-router.sh: no router architecture $arch (mipsel, aarch64)" >&2; exit 2 ;;
esac
version="${VERSION:-dev}"
core_out="${CORE_OUT:-$root/out/router}"
engine="$core_out/bin/$target/ghostlane-engine"
[ -s "$engine" ] || { echo "build-router.sh: no ghostlane-engine for $target at $engine (scripts/build-ghostlane-router.sh makes it)" >&2; exit 1; }
upx="${GHOSTLANE_UPX:-upx}"

# the core's router environment for this target, from the same checkout
export GHOSTLANE_CORE_SRC="${GHOSTLANE_CORE_SRC:-$core_out/src}"
eval "$(bash "$root/scripts/build-ghostlane-router.sh" --env "$target")"
"$root/scripts/rustup-again.sh" toolchain install "$ROUTER_NIGHTLY" --profile minimal --component rust-src --no-self-update > /dev/null
[ -n "$ROUTER_BUILD_STD" ] || "$root/scripts/rustup-again.sh" target add --toolchain "$ROUTER_NIGHTLY" "$target" > /dev/null

(
  cd "$cli"
  export GHOSTLANE_VERSION="$version" GHOSTLANE_CRYPT_KEY_V1="${CRYPT_KEY_V1:-}" GHOSTLANE_BUILD_PROFILE=router
  # shellcheck disable=SC2086
  CARGO_PROFILE_RELEASE_OPT_LEVEL=z CARGO_PROFILE_RELEASE_LTO=fat \
    cargo "+$ROUTER_NIGHTLY" build --locked --release --target "$target" $ROUTER_BUILD_STD
)

stage="$cli/dist/router-$arch"
rm -rf "$stage"
mkdir -p "$stage"
install -m 0755 "$cli/target/$target/release/ghostlane" "$stage/ghostlane"
"$ROUTER_STRIP" --strip-all "$stage/ghostlane"
install -m 0755 "$engine" "$stage/ghostlane-engine"
# The external module's program for this target (EXT_MODULE_DIR/<target>/ghostlane-ext, which
# scripts/ext-module.sh fetch stages in a signed run that pins it), beside the engine. Not UPX-packed.
if [ -n "${EXT_MODULE_DIR:-}" ] && [ -f "$EXT_MODULE_DIR/$target/ghostlane-ext" ]; then
  install -m 0755 "$EXT_MODULE_DIR/$target/ghostlane-ext" "$stage/ghostlane-ext"
fi
install -m 0755 "$here/S99ghostlane" "$stage/S99ghostlane"
install -m 0644 "$here/ghostlane.conf" "$stage/ghostlane.conf"
install -m 0644 "$root/docs/routers.md" "$stage/routers.md"
install -m 0644 "$cli/LICENSE" "$cli/COPYRIGHT" "$stage/"

dist="$cli/dist"
name="ghostlane-cli-$version-router-$arch"
tar -C "$stage" --owner=0 --group=0 --numeric-owner -czf "$dist/$name.tar.gz" .
cp "$engine" "$dist/$name-engine.upx"
env -u UPX "$upx" -q --best --lzma "$dist/$name-engine.upx" > /dev/null
bash "$here/make-ipk.sh" "$arch" "$dist/$name.tar.gz" "$dist"
bash "$here/make-ipk.sh" "$arch" "$dist/$name.tar.gz" "$dist" openwrt
bash "$here/make-apk.sh" "$arch" "$dist/$name.tar.gz" "$dist"
echo "== router $arch ($target):"
for f in "$dist/$name"* "$dist"/ghostlane_"${version}"_*; do echo "$(wc -c < "$f" | tr -d ' ') $f"; done
