#!/usr/bin/env bash
# Copies each installer a person downloads from a button to a name without the
# version, next to the original, so that
#   https://github.com/<owner>/<repo>/releases/latest/download/<name>
# works as it does for other apps. Copies, not renames: the versioned names stay.
#
#   scripts/release-stable-names.sh <dist> <version>
#
# <dist> is the release staging directory: actions/download-artifact leaves each
# artifact in a directory of its own, so an original is found by name under it.
# An original that is missing, or found twice, stops the run: a release without
# its twin would 404 the button, and nobody would see it until a person pressed it.
#
# The names are public URLs and never change again. None of them holds the words
# the in-app updater matches an asset on ("macos", "windows", "linux" with an
# architecture, "android"; sharedUI .../update/AppUpdateService.kt), so no updater
# can take a file with no version for an update. scripts/test-release-dry.sh holds
# both lists to that.
set -euo pipefail
dist="${1:?usage: release-stable-names.sh <dist> <version>}"
version="${2:?usage: release-stable-names.sh <dist> <version>}"

pairs=(
  "Ghostlane-${version}-macos-arm64.dmg Ghostlane-mac-arm64.dmg"
  "Ghostlane-${version}-macos-amd64.dmg Ghostlane-mac-x64.dmg"
  "Ghostlane-${version}-windows-amd64.exe Ghostlane-win-x64.exe"
  "Ghostlane-${version}-windows-amd64.msi Ghostlane-win-x64.msi"
  "Ghostlane-${version}-linux-amd64.AppImage Ghostlane-linux-x64.AppImage"
  "Ghostlane-${version}-android-release.apk Ghostlane-universal.apk"
)

for pair in "${pairs[@]}"; do
  read -r original twin <<< "$pair"
  mapfile -t found < <(find "$dist" -type f -name "$original")
  if [ "${#found[@]}" -ne 1 ]; then
    echo "::error::expected exactly one ${original} under ${dist}, found ${#found[@]}; its stable name ${twin} would not exist" >&2
    exit 1
  fi
  if [ -n "$(find "$dist" -type f -name "$twin")" ]; then
    echo "::error::${twin} is already under ${dist}" >&2
    exit 1
  fi
  cp "${found[0]}" "$(dirname "${found[0]}")/${twin}"
  echo "${original} -> ${twin}"
done
