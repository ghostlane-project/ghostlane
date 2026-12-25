#!/usr/bin/env bash
# The table at the top of a release's page: which one file is for which device.
# The page below it lists dozens of files, and a newcomer picks a wrong one.
#
#   scripts/release-downloads.sh <base-url>
#
# <base-url> is where this release's assets are; the names are the ones
# scripts/release-stable-names.sh gives them (scripts/p6-tests/release-downloads.sh
# holds the two together).
set -euo pipefail
base="${1:?usage: release-downloads.sh <base-url>}"
base="${base%/}"

row() { printf '| %s | [%s](%s/%s) | %s |\n' "$1" "$2" "$base" "$2" "$3"; }

echo '## Which file to download'
echo
echo '| Your device | File | Then |'
echo '| --- | --- | --- |'
row 'Android phone, tablet or TV' Ghostlane-universal.apk 'Open it and allow the installation. Or take the app from [Google Play](https://play.google.com/store/apps/details?id=org.proofkit.app)'
row 'Windows' Ghostlane-win-x64.exe 'Run it'
row 'Mac with an Apple chip (M1 and later)' Ghostlane-mac-arm64.dmg 'Open it and drag Ghostlane to Applications'
row 'Mac with an Intel processor' Ghostlane-mac-x64.dmg 'Open it and drag Ghostlane to Applications'
row 'Linux desktop (x86_64)' Ghostlane-linux-x64.AppImage 'Make it executable (Properties, or `chmod +x`), then open it'
echo '| iPhone and iPad | [App Store](https://apps.apple.com/app/id6795355210) | |'
echo
echo 'Every other file here is for a special case. The `ghostlane-cli` files and `ghostlane_*.ipk` or `ghostlane_*.apk` are for Linux servers and routers: the `ghostlane_*` packages are for OpenWrt, not for Android.'
