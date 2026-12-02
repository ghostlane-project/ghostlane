#!/bin/sh
# install-upx.sh <dir>: UPX 4.2.4 for linux amd64 into <dir>/upx, checked
# against its pinned checksum (the router release legs pack the engine with it).
set -eu
dir="${1:?usage: install-upx.sh <dir>}"
version=4.2.4
sum=75cab4e57ab72fb4585ee45ff36388d280c7afd72aa03e8d4b9c3cbddb474193
[ -x "$dir/upx" ] && "$dir/upx" --version | head -n 1 | grep -q "upx $version" && exit 0
mkdir -p "$dir"
tmp="$(mktemp -d)"
curl -fsSL --retry 5 --retry-delay 5 --retry-all-errors -o "$tmp/upx.tar.xz" \
  "https://github.com/upx/upx/releases/download/v$version/upx-$version-amd64_linux.tar.xz"
echo "$sum  $tmp/upx.tar.xz" | sha256sum -c -
tar -C "$tmp" -xJf "$tmp/upx.tar.xz"
install -m 0755 "$tmp/upx-$version-amd64_linux/upx" "$dir/upx"
rm -rf "$tmp"
"$dir/upx" --version | head -n 1
