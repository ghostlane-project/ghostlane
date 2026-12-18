#!/usr/bin/env bash
# openwrt-common.sh: what make-ipk.sh (openwrt) and make-apk.sh share. Sourced.
#
# OpenWrt names a package's architecture by the CPU sub-target, and opkg (the
# device's `opkg print-architecture`) or apk (its /etc/apk/arch) installs only
# a package that names one of its own. The programs are static (musl, no
# libraries), so one binary serves every name of its CPU. The names are the
# ones in downloads.openwrt.org/releases/24.10.x and 25.12.x/packages/ that a
# router has:
#   mipsel   mipsel_24kc   MT7621, MT7628/MT7688 and the other ramips, mips32r2
#            mipsel_74kc   mips32r2 as well (BCM47xx 74K, ramips RT3883)
#   aarch64  aarch64_cortex-a53   MediaTek Filogic and MT7622, Raspberry Pi 3
#            aarch64_cortex-a72   mvebu Armada 8040, Raspberry Pi 4
#            aarch64_cortex-a76   Raspberry Pi 5 (bcm27xx/bcm2712)
#            aarch64_generic      Rockchip and other generic arm64 boards
# Left out: mipsel_mips32 (old Broadcom, mips32 release 1: our binary is
# mips32r2), mipsel_24kc_24kf (one development board), every big-endian MIPS.

openwrt_arches() { # openwrt_arches <mipsel|aarch64>
  case "$1" in
    mipsel) echo "mipsel_24kc mipsel_74kc" ;;
    aarch64) echo "aarch64_cortex-a53 aarch64_cortex-a72 aarch64_cortex-a76 aarch64_generic" ;;
    *) echo "no router architecture $1 (mipsel, aarch64)" >&2; return 2 ;;
  esac
}

# openwrt_unpack <cpu> <tarball> <work>: the tarball's files into <work>/src,
# and the data tree of the package into <work>/data (every file at <mtime>).
openwrt_unpack() {
  local cpu="$1" tarball="$2" work="$3" here mtime f d
  here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
  mtime="${SOURCE_DATE_EPOCH:-0}"
  base="$(basename "$tarball")"
  version="${base#ghostlane-cli-}"
  version="${version%-router-"$cpu".tar.gz}"
  [ "$version" != "$base" ] && [ -n "$version" ] || { echo "$base is not ghostlane-cli-<version>-router-$cpu.tar.gz" >&2; return 2; }
  mkdir -p "$work/src" "$work/data"
  tar -C "$work/src" -xzf "$tarball"
  for f in ghostlane ghostlane-engine routers.md LICENSE COPYRIGHT; do
    [ -f "$work/src/$f" ] || { echo "$base has no $f" >&2; return 1; }
  done
  d="$work/data"
  install -d "$d/usr/bin" "$d/etc/init.d" "$d/etc/ghostlane" "$d/usr/share/doc/ghostlane"
  install -m 0755 "$work/src/ghostlane" "$work/src/ghostlane-engine" "$d/usr/bin/"
  # the external module's program, when the tarball carries one
  if [ -f "$work/src/ghostlane-ext" ]; then install -m 0755 "$work/src/ghostlane-ext" "$d/usr/bin/"; fi
  install -m 0755 "$here/ghostlane.procd" "$d/etc/init.d/ghostlane"
  install -m 0600 "$here/ghostlane.openwrt.conf" "$d/etc/ghostlane/ghostlane.conf"
  install -m 0644 "$work/src/routers.md" "$work/src/LICENSE" "$work/src/COPYRIGHT" "$d/usr/share/doc/ghostlane/"
  find "$d" -exec touch -h -d "@$mtime" {} +
}
