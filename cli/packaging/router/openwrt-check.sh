#!/usr/bin/env bash
# openwrt-check.sh <ipk|apk> <mipsel|aarch64> <dist dir> <version> <qemu-user program>
#
# Installs every OpenWrt package of one CPU (<dist dir>/ghostlane_<version>_
# <arch name>.<ipk|apk>) into a real OpenWrt root filesystem and proves it:
#
#   ipk   OpenWrt 24.10.8, `opkg install`, `opkg remove`
#   apk   OpenWrt 25.12.6, `apk add --allow-untrusted`, `apk del`
#
# The root filesystem is OpenWrt's own release tarball for the CPU (malta/le,
# mipsel_24kc; armsr/armv8, aarch64_generic), checked against its pinned
# checksum, unpacked, and entered with chroot: its programs run under
# qemu-user (binfmt). The package's architecture name is put in the list of the
# root filesystem (opkg's `arch` lines, apk's /etc/apk/arch) so that one root
# filesystem takes every name of its CPU: the check of each name is the
# package manager's own refusal or acceptance, nothing more.
#
# After the install: the programs are in /usr/bin and run (OPENWRT_RUN_CHECKS,
# default `ghostlane version --json` and `ghostlane help run`, which must say
# the version and "On a router"), the init script is there, executable and
# passes `sh -n`, the service is enabled (/etc/rc.d/S99ghostlane), the config
# is there, the package manager lists the package. After the removal: no
# program, no init script, no rc.d link. Needs root (sudo when not root).
# (apk, a name that is not the image's own: see the comment in the apk case.)
# shellcheck disable=SC2015 # "a && ok || bad": ok never fails
set -euo pipefail

usage="usage: openwrt-check.sh <ipk|apk> <mipsel|aarch64> <dist dir> <version> <qemu-user program>"
format="${1:?$usage}"
cpu="${2:?$usage}"
dist="${3:?$usage}"
version="${4:?$usage}"
qemu="${5:?$usage}"
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=/dev/null
. "$here/openwrt-common.sh"
names="$(openwrt_arches "$cpu")"

case "$format:$cpu" in
  ipk:mipsel) rel=24.10.8; path=targets/malta/le; file=openwrt-24.10.8-malta-le-default-rootfs.tar.gz; sum=a93c86a7a08744a7e32d1dcd0f22046ff2fed28416074fe671d73963fa00bf5b ;;
  ipk:aarch64) rel=24.10.8; path=targets/armsr/armv8; file=openwrt-24.10.8-armsr-armv8-rootfs.tar.gz; sum=eab7e31f508ff0af1d47afc779eb08f237bb0f1cec5014592afe4893a06318a3 ;;
  apk:mipsel) rel=25.12.6; path=targets/malta/le; file=openwrt-25.12.6-malta-le-default-rootfs.tar.gz; sum=9a62f76e09293e473a8bbeb574c5d2e66f88f1c5db1009b90c016f298ce00e63 ;;
  apk:aarch64) rel=25.12.6; path=targets/armsr/armv8; file=openwrt-25.12.6-armsr-armv8-rootfs.tar.gz; sum=8fcb00eb886d9add37e111a4ec43d47d57aa74742281c6a8f348a7a7ec37edb7 ;;
  *) echo "$usage" >&2; exit 2 ;;
esac
qemu_path="$(command -v "$qemu")" || { echo "openwrt-check.sh: no $qemu" >&2; exit 1; }

root_run() { if [ "$(id -u)" = 0 ]; then "$@"; else sudo "$@"; fi; }
work="$(mktemp -d)"
rootfs="$work/rootfs"
unmount() {
  for m in dev proc; do
    if mountpoint -q "$rootfs/$m" 2> /dev/null; then root_run umount -l "$rootfs/$m" || true; fi
  done
}
cleanup() { unmount; root_run rm -rf "$work"; }
trap cleanup EXIT

curl -fsSL --retry 5 --retry-delay 5 --retry-all-errors -o "$work/$file" "https://downloads.openwrt.org/releases/$rel/$path/$file"
echo "$sum  $work/$file" | sha256sum -c -

fail=0
bad() { echo "FAIL $*"; fail=1; }
ok() { echo "ok   $*"; }
in_root() { root_run chroot "$rootfs" /bin/sh -c "$1"; }

for name in $names; do
  pkg="$dist/ghostlane_${version}_$name.$format"
  [ -s "$pkg" ] || { bad "$name: no $pkg"; continue; }
  unmount
  root_run rm -rf "$rootfs"
  mkdir -p "$rootfs"
  root_run tar -C "$rootfs" -xzf "$work/$file"
  root_run install -m 0755 "$qemu_path" "$rootfs/usr/bin/$(basename "$qemu_path")"
  root_run mount --bind /dev "$rootfs/dev"
  root_run mount -t proc proc "$rootfs/proc"
  root_run mkdir -p "$rootfs/tmp/lock"
  root_run cp "$pkg" "$rootfs/tmp/"
  pf="/tmp/$(basename "$pkg")"
  echo "== $name: $(basename "$pkg") into OpenWrt $rel ($path)"
  case "$format" in
    ipk)
      in_root "echo 'arch $name 300' >> /etc/opkg.conf; opkg print-architecture" || true
      install_cmd="opkg install $pf"
      list_cmd="opkg list-installed ghostlane"
      remove_cmd="opkg remove ghostlane"
      ;;
    apk)
      # apk takes one architecture, the image's own (/etc/apk/arch). The image
      # is native for one name of the CPU only (mipsel_24kc, aarch64_generic):
      # there the package is installed into the image itself. For another name
      # apk is run on a new, empty root of its own (--initdb, --arch <name>):
      # it accepts the package or not on that architecture alone, installs the
      # files and removes them again, without scripts (the empty root has no
      # shell). The image is never told another architecture: that makes apk
      # purge the image's own packages.
      native="$(in_root "cat /etc/apk/arch")"
      if [ "$native" = "$name" ]; then
        install_cmd="apk add --allow-untrusted --no-network $pf"
        list_cmd="apk info -e ghostlane"
        remove_cmd="apk del ghostlane"
        sub=""
      else
        sub=/tmp/apk-root
        in_root "rm -rf $sub; mkdir -p $sub"
        # the native architecture's package is refused by the image: the gate works
        if in_root "apk add --allow-untrusted --no-network $pf" > "$work/refusal.log" 2>&1; then
          bad "$name: the image (architecture $native) took a package of $name"
          in_root "apk del ghostlane" || true
        else ok "$name: the image's own architecture ($native) refuses it"; fi
        install_cmd="apk --root $sub --initdb --arch $name add --allow-untrusted --no-network --no-scripts $pf"
        list_cmd="apk --root $sub --arch $name info -e ghostlane"
        remove_cmd="apk --root $sub --arch $name del --no-scripts ghostlane"
      fi
      ;;
  esac
  if ! in_root "$install_cmd"; then bad "$name: $install_cmd failed"; continue; fi
  ok "$name: installed"
  in_root "$list_cmd" | grep -q ghostlane && ok "$name: the package manager lists it" || bad "$name: not listed after the install"
  r="${sub:-}"
  for f in /usr/bin/ghostlane /usr/bin/ghostlane-engine /etc/init.d/ghostlane; do
    if in_root "[ -x $r$f ]"; then ok "$name: $f is there and executable"; else bad "$name: no executable $f"; fi
  done
  # The external module's program (EXT_MODULE_PRESENT=true): beside the engine when it was
  # fetched, and nowhere in a package built without it.
  if [ "${EXT_MODULE_PRESENT:-false}" = true ]; then
    if in_root "[ -x $r/usr/bin/ghostlane-ext ]"; then ok "$name: /usr/bin/ghostlane-ext is there and executable"; else bad "$name: no executable /usr/bin/ghostlane-ext"; fi
  else
    if in_root "[ -e $r/usr/bin/ghostlane-ext ]"; then bad "$name: a package built without the module holds /usr/bin/ghostlane-ext"; else ok "$name: no external module program, as built"; fi
  fi
  in_root "[ -f $r/etc/ghostlane/ghostlane.conf ]" && ok "$name: /etc/ghostlane/ghostlane.conf is there" || bad "$name: no config file"
  in_root "sh -n $r/etc/init.d/ghostlane" && ok "$name: the init script passes sh -n" || bad "$name: the init script does not parse"
  in_root "head -n 1 $r/etc/init.d/ghostlane | grep -q '^#!/bin/sh /etc/rc.common' && grep -q '^USE_PROCD=1' $r/etc/init.d/ghostlane" && ok "$name: the init script is a procd one" || bad "$name: the init script is not a procd script"
  if [ -z "$r" ]; then
    in_root "ls /etc/rc.d/S99ghostlane" > /dev/null 2>&1 && ok "$name: the service is enabled (/etc/rc.d/S99ghostlane)" || bad "$name: the service is not enabled"
  fi
  # the programs, from where the package put them
  out="$(in_root "${OPENWRT_RUN_CHECKS:-$r/usr/bin/ghostlane version --json; $r/usr/bin/ghostlane help run}" 2>&1)" || { bad "$name: the programs do not run: $out"; out=""; }
  if grep -q "\"version\": \"$version\"" <<<"$out" && grep -q 'On a router' <<<"$out"; then
    ok "$name: /usr/bin/ghostlane runs under $qemu: version $version, the router help"
  else bad "$name: the programs' answer lacks the version or the router help: $out"; fi
  echo "size $name: $(root_run du -k "$rootfs$r/usr/bin/ghostlane" "$rootfs$r/usr/bin/ghostlane-engine" | tr '\n' ' ')installed (KiB), package $(wc -c < "$pkg") bytes"
  if ! in_root "$remove_cmd"; then bad "$name: $remove_cmd failed"; continue; fi
  left=""
  for f in /usr/bin/ghostlane /usr/bin/ghostlane-engine /usr/bin/ghostlane-ext /etc/init.d/ghostlane /etc/rc.d/S99ghostlane; do
    if in_root "[ -e $r$f ]"; then left="$left $r$f"; fi
  done
  if [ -z "$left" ]; then ok "$name: removed, no program, init script or rc.d link left"; else bad "$name: left behind:$left"; fi
done

if [ "$fail" != 0 ]; then
  echo "openwrt-check: FAILED"
  exit 1
fi
echo "openwrt-check: $format $cpu: every package installed, ran and was removed"
