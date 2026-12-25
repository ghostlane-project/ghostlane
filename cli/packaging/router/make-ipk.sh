#!/usr/bin/env bash
# make-ipk.sh <mipsel|aarch64> <router tarball> <out-dir> [openwrt]: the .ipk
# packages from a release leg's router tarball, nothing rebuilt. Two flavours,
# one archive writer:
#
#   (none)    the Entware package (Keenetic, ASUS Merlin):
#             <out-dir>/ghostlane-cli-<ver>-router-<arch>.ipk
#   openwrt   OpenWrt's (24.10 and older, opkg), one file per OpenWrt
#             architecture name (openwrt-common.sh lists them):
#             <out-dir>/ghostlane_<ver>_<openwrt-arch>.ipk
#
# Entware's architectures: mipsel-3.4 (mipsel routers, kernel 3.4+) and
# aarch64-3.10. The package is the ipkg format opkg reads: a gzipped tar of
# debian-binary, data.tar.gz and control.tar.gz (OpenWrt's is the same shape).
# The Entware package installs
#   /opt/bin/ghostlane, /opt/bin/ghostlane-engine (and /opt/bin/ghostlane-ext,
#   when the tarball carries the external module's program)
#   /opt/etc/init.d/S99ghostlane          (Entware starts it at boot)
#   /opt/etc/ghostlane/ghostlane.conf     (a conffile: an upgrade keeps edits)
#   /opt/share/doc/ghostlane/             (the guide and the licences)
# The OpenWrt package installs
#   /usr/bin/ghostlane, /usr/bin/ghostlane-engine (and /usr/bin/ghostlane-ext)
#   /etc/init.d/ghostlane                 (procd; the postinst enables it)
#   /etc/ghostlane/ghostlane.conf         (a conffile)
#   /usr/share/doc/ghostlane/
# The version is the tarball's, `-1` (Entware) or `-r1` (OpenWrt) added.
# SOURCE_DATE_EPOCH, when set, is every file's time; the archives are made
# the same from the same input.
set -euo pipefail

usage="usage: make-ipk.sh <mipsel|aarch64> <router tarball> <out-dir> [openwrt]"
arch="${1:?$usage}"
tarball="${2:?$usage}"
out="${3:?$usage}"
flavour="${4:-entware}"
case "$flavour" in
  entware | openwrt) ;;
  *) echo "make-ipk.sh: no flavour $flavour (openwrt, or none for Entware)" >&2; exit 2 ;;
esac
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
case "$arch" in
  mipsel) entware=mipsel-3.4 ;;
  aarch64) entware=aarch64-3.10 ;;
  *) echo "make-ipk.sh: no router architecture $arch (mipsel, aarch64)" >&2; exit 2 ;;
esac
base="$(basename "$tarball")"
version="${base#ghostlane-cli-}"
version="${version%-router-"$arch".tar.gz}"
[ "$version" != "$base" ] && [ -n "$version" ] || { echo "make-ipk.sh: $base is not ghostlane-cli-<version>-router-$arch.tar.gz" >&2; exit 2; }
mtime="${SOURCE_DATE_EPOCH:-0}"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

pack() { # pack <dir> <archive>: a tar.gz of ./ with root as owner, made the same each time
  tar -C "$1" --sort=name --owner=0 --group=0 --numeric-owner --mtime="@$mtime" -cf - . | gzip -9n > "$2"
}

write_ipk() { # write_ipk <data dir> <control dir> <out file>
  local ipk="$work/ipk"
  rm -rf "$ipk"
  mkdir -p "$ipk" "$(dirname "$3")"
  echo "2.0" > "$ipk/debian-binary"
  pack "$1" "$ipk/data.tar.gz"
  pack "$2" "$ipk/control.tar.gz"
  touch -d "@$mtime" "$ipk/debian-binary"
  tar -C "$ipk" --owner=0 --group=0 --numeric-owner --mtime="@$mtime" \
    -cf - ./debian-binary ./data.tar.gz ./control.tar.gz | gzip -9n > "$3"
}

if [ "$flavour" = openwrt ]; then
  # shellcheck source=/dev/null
  . "$here/openwrt-common.sh"
  openwrt_unpack "$arch" "$tarball" "$work" || { echo "make-ipk.sh: the tarball is not usable" >&2; exit 1; }
  size_kb="$(du -sk "$work/data" | cut -f1)"
  mkdir -p "$work/control"
  cp "$here/openwrt-postinst.sh" "$work/control/postinst"
  cp "$here/openwrt-prerm.sh" "$work/control/prerm"
  chmod 0755 "$work/control/postinst" "$work/control/prerm"
  echo "/etc/ghostlane/ghostlane.conf" > "$work/control/conffiles"
  for name in $(openwrt_arches "$arch"); do
    cat > "$work/control/control" <<EOF
Package: ghostlane
Version: $version-r1
Source: https://github.com/ghostlane-project/ghostlane
SourceName: ghostlane
License: MIT AND MPL-2.0
Section: net
URL: https://github.com/ghostlane-project/ghostlane
Maintainer: Ghostlane <https://github.com/ghostlane-project/ghostlane/issues>
Architecture: $name
Installed-Size: $((size_kb * 1024))
Description: Ghostlane for routers: olcRTC rooms, VLESS Reality, Hysteria2 and
 XHTTP lines of a subscription, with failover, as a local SOCKS5/HTTP proxy
 for Podkop or the router's own routing.
EOF
    ipk="$out/ghostlane_${version}_$name.ipk"
    write_ipk "$work/data" "$work/control" "$ipk"
    echo "$ipk ($(wc -c < "$ipk" | tr -d ' ') bytes)"
  done
  exit 0
fi

mkdir -p "$work/src" "$work/data" "$work/control"
tar -C "$work/src" -xzf "$tarball"
for f in ghostlane ghostlane-engine S99ghostlane ghostlane.conf routers.md LICENSE COPYRIGHT; do
  [ -f "$work/src/$f" ] || { echo "make-ipk.sh: $base has no $f" >&2; exit 1; }
done

d="$work/data/opt"
install -d "$d/bin" "$d/etc/init.d" "$d/etc/ghostlane" "$d/share/doc/ghostlane"
install -m 0755 "$work/src/ghostlane" "$work/src/ghostlane-engine" "$d/bin/"
# the external module's program, when the tarball carries one
if [ -f "$work/src/ghostlane-ext" ]; then install -m 0755 "$work/src/ghostlane-ext" "$d/bin/"; fi
install -m 0755 "$work/src/S99ghostlane" "$d/etc/init.d/S99ghostlane"
install -m 0600 "$work/src/ghostlane.conf" "$d/etc/ghostlane/ghostlane.conf"
install -m 0644 "$work/src/routers.md" "$work/src/LICENSE" "$work/src/COPYRIGHT" "$d/share/doc/ghostlane/"

size_kb="$(du -sk "$work/data" | cut -f1)"
cat > "$work/control/control" <<EOF
Package: ghostlane
Version: $version-1
Depends:
Source: https://github.com/ghostlane-project/ghostlane
SourceName: ghostlane
License: MIT AND MPL-2.0
Section: net
URL: https://github.com/ghostlane-project/ghostlane
Maintainer: Ghostlane <https://github.com/ghostlane-project/ghostlane/issues>
Architecture: $entware
Installed-Size: $((size_kb * 1024))
Description: Ghostlane for routers: olcRTC rooms, VLESS Reality, Hysteria2 and
 XHTTP lines of a subscription, with failover, as a local SOCKS5/HTTP proxy
 for XKeen or the router's own routing.
EOF
echo "/opt/etc/ghostlane/ghostlane.conf" > "$work/control/conffiles"
cat > "$work/control/postinst" <<'EOF'
#!/bin/sh
/opt/etc/init.d/S99ghostlane restart >/dev/null 2>&1 || true
echo "Ghostlane: type  ghostlane  for a menu that asks for your provider's link and connects"
echo "Ghostlane: or  ghostlane add -  (it asks for the link)  and then  ghostlane connect"
echo "Ghostlane: the proxy is on 127.0.0.1:1080 (settings: /opt/etc/ghostlane/ghostlane.conf)"
exit 0
EOF
cat > "$work/control/prerm" <<'EOF'
#!/bin/sh
/opt/etc/init.d/S99ghostlane stop >/dev/null 2>&1 || true
exit 0
EOF
chmod 0755 "$work/control/postinst" "$work/control/prerm"
ipk="$out/ghostlane-cli-$version-router-$arch.ipk"
write_ipk "$work/data" "$work/control" "$ipk"
echo "$ipk ($entware, $(wc -c < "$ipk" | tr -d ' ') bytes)"
