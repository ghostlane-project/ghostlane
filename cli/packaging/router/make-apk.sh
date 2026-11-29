#!/usr/bin/env bash
# make-apk.sh <mipsel|aarch64> <router tarball> <out-dir>: the OpenWrt packages
# for apk-tools 3 (OpenWrt 25.12 and snapshots), one per OpenWrt architecture
# name (openwrt-common.sh), from a release leg's router tarball:
#
#   <out-dir>/ghostlane_<ver>_<openwrt-arch>.apk
#
# The same files as the .ipk (/usr/bin, /etc/init.d/ghostlane, /etc/ghostlane/
# ghostlane.conf, /usr/share/doc/ghostlane) and the same scripts: post-install
# and post-upgrade (enable and restart the service), pre-deinstall (stop and
# disable it). The format is ADB, made by `apk mkpkg` of apk-tools 3 (APK=
# names the program, default `apk`; install-apk-tools.sh fetches the pinned
# static one). Unsigned: a router installs it with
#   apk add --allow-untrusted ./ghostlane_<ver>_<arch>.apk
# apk keeps a changed file under /etc (protected paths) on an upgrade.
# Version <ver>-r1. SOURCE_DATE_EPOCH, when set, is every file's time; the
# same input makes the same file. Files in a package are owned by who owns
# them on disk, so the tree is made root's first (with sudo when not root).
set -euo pipefail

usage="usage: make-apk.sh <mipsel|aarch64> <router tarball> <out-dir>"
arch="${1:?$usage}"
tarball="${2:?$usage}"
out="${3:?$usage}"
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=/dev/null
. "$here/openwrt-common.sh"
version=""
openwrt_arches "$arch" > /dev/null || exit 2
apk="$(command -v "${APK:-apk}" || true)"
[ -n "$apk" ] || { echo "make-apk.sh: no apk program (APK=<path>; install-apk-tools.sh fetches apk-tools 3)" >&2; exit 1; }
"$apk" --version | grep -q '^apk-tools 3' || { echo "make-apk.sh: $apk is not apk-tools 3" >&2; exit 1; }
mtime="${SOURCE_DATE_EPOCH:-0}"

root_run() { if [ "$(id -u)" = 0 ]; then "$@"; else sudo "$@"; fi; }
work="$(mktemp -d)"
trap 'root_run rm -rf "$work"' EXIT

openwrt_unpack "$arch" "$tarball" "$work" || { echo "make-apk.sh: the tarball is not usable" >&2; exit 1; }
cp "$here/openwrt-postinst.sh" "$work/post-install"
cp "$here/openwrt-postinst.sh" "$work/post-upgrade"
cp "$here/openwrt-prerm.sh" "$work/pre-deinstall"
chmod 0755 "$work/post-install" "$work/post-upgrade" "$work/pre-deinstall"
touch -d "@$mtime" "$work/post-install" "$work/post-upgrade" "$work/pre-deinstall"
root_run chown -R 0:0 "$work/data" "$work/post-install" "$work/post-upgrade" "$work/pre-deinstall"

mkdir -p "$out"
for name in $(openwrt_arches "$arch"); do
  file="$out/ghostlane_${version}_$name.apk"
  root_run env SOURCE_DATE_EPOCH="$mtime" "$apk" mkpkg \
    -I name:ghostlane -I "version:$version-r1" -I "arch:$name" \
    -I "description:Ghostlane for routers: olcRTC rooms, VLESS Reality, Hysteria2 and XHTTP lines of a subscription, with failover, as a local SOCKS5/HTTP proxy" \
    -I "license:GPL-3.0-or-later AND MPL-2.0" -I "url:https://github.com/ghostlane-project/ghostlane" \
    -s "post-install:$work/post-install" -s "post-upgrade:$work/post-upgrade" -s "pre-deinstall:$work/pre-deinstall" \
    -F "$work/data" -o "$file"
  root_run chown "$(id -u):$(id -g)" "$file"
  echo "$file ($(wc -c < "$file" | tr -d ' ') bytes)"
done
