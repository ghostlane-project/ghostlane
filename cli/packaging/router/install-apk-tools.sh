#!/bin/sh
# install-apk-tools.sh <dir>: apk-tools 3.0.12, the static program, into
# <dir>/apk, checked against its pinned checksum. make-apk.sh runs its
# `apk mkpkg` to write OpenWrt 25.12's package format (ADB, not Alpine's v2
# tarballs). The file is Alpine's apk-tools-static package (v3.23, which is
# itself a signed v2 archive that tar reads): the pin is on that file.
# Alpine's mirror keeps the current build of each version only; when the pin
# fails because 3.0.12-r0 was replaced, move `rev` and `sum` here
# together (the test openwrt-package.sh makes a package with the new one).
set -eu
dir="${1:?usage: install-apk-tools.sh <dir>}"
version=3.0.12
rev=r0
sum=fcae260cc4d023fa49bb1f525e9acfd784fdce79d1f32aaf2d794835ada02932
[ -x "$dir/apk" ] && "$dir/apk" --version | grep -q "^apk-tools $version-$rev" && exit 0
mkdir -p "$dir"
tmp="$(mktemp -d)"
curl -fsSL --retry 5 --retry-delay 5 --retry-all-errors -o "$tmp/apk-tools-static.apk" \
  "https://dl-cdn.alpinelinux.org/alpine/v3.23/main/x86_64/apk-tools-static-$version-$rev.apk"
echo "$sum  $tmp/apk-tools-static.apk" | sha256sum -c -
tar -C "$tmp" -xzf "$tmp/apk-tools-static.apk" sbin/apk.static 2> /dev/null
install -m 0755 "$tmp/sbin/apk.static" "$dir/apk"
rm -rf "$tmp"
"$dir/apk" --version
