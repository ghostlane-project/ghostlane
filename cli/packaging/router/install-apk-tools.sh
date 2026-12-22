#!/bin/sh
# install-apk-tools.sh <dir>: apk-tools 3.0.12, the static program, into
# <dir>/apk, checked against its pinned checksum. make-apk.sh runs its
# `apk mkpkg` to write OpenWrt 25.12's package format (ADB, not Alpine's v2
# tarballs). The file is the one the apk-tools project publishes for each
# version in its own GitLab package registry, which keeps every version;
# Alpine's mirror keeps only the current one, and a release stopped each time
# it moved on. To take another version, move `version` and `sum` here together
# (the test openwrt-package.sh makes a package with the new one).
set -eu
dir="${1:?usage: install-apk-tools.sh <dir>}"
version=3.0.12
sum=624f884f2fa0aa63ddeabc598fe2e37674d477a14d4b97fd0376f9102a8adb7b
[ -x "$dir/apk" ] && echo "$sum  $dir/apk" | sha256sum -c - > /dev/null 2>&1 && exit 0
mkdir -p "$dir"
tmp="$(mktemp -d)"
curl -fsSL --retry 5 --retry-delay 5 --retry-all-errors -o "$tmp/apk.static" \
  "https://gitlab.alpinelinux.org/api/v4/projects/alpine%2Fapk-tools/packages/generic/v$version/x86_64/apk.static"
echo "$sum  $tmp/apk.static" | sha256sum -c -
install -m 0755 "$tmp/apk.static" "$dir/apk"
rm -rf "$tmp"
"$dir/apk" --version
