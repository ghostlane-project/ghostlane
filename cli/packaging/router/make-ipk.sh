#!/usr/bin/env bash
# make-ipk.sh <mipsel|aarch64> <router tarball> <out-dir>: the Entware package
# (Keenetic, ASUS Merlin) from a release leg's router tarball, nothing rebuilt.
#
#   <out-dir>/ghostlane-cli-<ver>-router-<arch>.ipk
#
# Entware's architectures: mipsel-3.4 (mipsel routers, kernel 3.4+) and
# aarch64-3.10. The package is the ipkg format opkg reads: a gzipped tar of
# debian-binary, data.tar.gz and control.tar.gz. It installs
#   /opt/bin/ghostlane, /opt/bin/ghostlane-engine
#   /opt/etc/init.d/S99ghostlane          (Entware starts it at boot)
#   /opt/etc/ghostlane/ghostlane.conf     (a conffile: an upgrade keeps edits)
#   /opt/share/doc/ghostlane/             (the guide and the licences)
# The version is the tarball's, `-1` added. SOURCE_DATE_EPOCH, when set, is
# every file's time; the archives are made the same from the same input.
set -euo pipefail

arch="${1:?usage: make-ipk.sh <mipsel|aarch64> <router tarball> <out-dir>}"
tarball="${2:?usage: make-ipk.sh <mipsel|aarch64> <router tarball> <out-dir>}"
out="${3:?usage: make-ipk.sh <mipsel|aarch64> <router tarball> <out-dir>}"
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
mkdir -p "$work/src" "$work/data" "$work/control" "$work/ipk"
tar -C "$work/src" -xzf "$tarball"
for f in ghostlane ghostlane-engine S99ghostlane ghostlane.conf routers.md LICENSE COPYRIGHT; do
  [ -f "$work/src/$f" ] || { echo "make-ipk.sh: $base has no $f" >&2; exit 1; }
done

d="$work/data/opt"
install -d "$d/bin" "$d/etc/init.d" "$d/etc/ghostlane" "$d/share/doc/ghostlane"
install -m 0755 "$work/src/ghostlane" "$work/src/ghostlane-engine" "$d/bin/"
install -m 0755 "$work/src/S99ghostlane" "$d/etc/init.d/S99ghostlane"
install -m 0600 "$work/src/ghostlane.conf" "$d/etc/ghostlane/ghostlane.conf"
install -m 0644 "$work/src/routers.md" "$work/src/LICENSE" "$work/src/COPYRIGHT" "$d/share/doc/ghostlane/"

size_kb=$(( ($(du -sk "$work/data" | cut -f1)) ))
cat > "$work/control/control" <<EOF
Package: ghostlane
Version: $version-1
Depends:
Source: https://github.com/ghostlane-project/ghostlane
SourceName: ghostlane
License: GPL-3.0-or-later AND MPL-2.0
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
echo "Ghostlane: add your list with  ghostlane add '<subscription URL>'  then  ghostlane connect <country>"
echo "Ghostlane: the proxy is on 127.0.0.1:1080 (settings: /opt/etc/ghostlane/ghostlane.conf)"
exit 0
EOF
cat > "$work/control/prerm" <<'EOF'
#!/bin/sh
/opt/etc/init.d/S99ghostlane stop >/dev/null 2>&1 || true
exit 0
EOF
chmod 0755 "$work/control/postinst" "$work/control/prerm"
echo "2.0" > "$work/ipk/debian-binary"

pack() { # pack <dir> <archive>: a tar.gz of ./ with root as owner, made the same each time
  tar -C "$1" --sort=name --owner=0 --group=0 --numeric-owner --mtime="@$mtime" -cf - . | gzip -9n > "$2"
}
pack "$work/data" "$work/ipk/data.tar.gz"
pack "$work/control" "$work/ipk/control.tar.gz"
touch -d "@$mtime" "$work/ipk/debian-binary"
mkdir -p "$out"
ipk="$out/ghostlane-cli-$version-router-$arch.ipk"
tar -C "$work/ipk" --owner=0 --group=0 --numeric-owner --mtime="@$mtime" \
  -cf - ./debian-binary ./data.tar.gz ./control.tar.gz | gzip -9n > "$ipk"
echo "$ipk ($entware, $(wc -c < "$ipk" | tr -d ' ') bytes)"
