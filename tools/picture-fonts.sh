#!/usr/bin/env bash
# Makes the two small fonts of pictures the Windows and Linux packages carry
# (desktopApp/carried/fonts): the flags, which the emoji font of Windows does not
# have, and the few signs a Linux desktop with no emoji font would show as empty
# boxes. Both are cut out of Mozilla's build of Twemoji by
# tools/picture-fonts/subset.py: colour layers over plain outlines (COLR version 0),
# the one kind of colour font that Windows, FreeType and Skia have all drawn for years.
#
# Pinned to a release and a sha256 of what is downloaded, the tool that cuts it
# included, so a re-run makes the same bytes. Writes tools/picture-fonts.lock with
# what it fetched and made; CarriedPicturesTest holds the two files to it.
# Needs Python 3.10+ and a network.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
dest="$root/desktopApp/carried/fonts"
lock="$root/tools/picture-fonts.lock"

TWEMOJI_TAG=v0.7.0
TWEMOJI_SHA=6d90152ee0d29e82fe2a87793af5aa4b7ad13e6538360889e141e81ed299ee8e
FONTTOOLS_VERSION=4.63.0
FONTTOOLS_SHA=445af2eab030a16b9171ea8bdda7ebf7d96bda2df88ee182a464252f6e05e20d

work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT

curl -fsSL -o "$work/Twemoji.Mozilla.ttf" \
  "https://github.com/mozilla/twemoji-colr/releases/download/$TWEMOJI_TAG/Twemoji.Mozilla.ttf"
echo "$TWEMOJI_SHA  $work/Twemoji.Mozilla.ttf" | sha256sum -c --quiet

python3 -m venv "$work/venv"
echo "fonttools==$FONTTOOLS_VERSION --hash=sha256:$FONTTOOLS_SHA" > "$work/requirements.txt"
# The build of it that has no compiled parts: one file for every system.
"$work/venv/bin/pip" install -q --disable-pip-version-check --no-deps --require-hashes \
  --only-binary=:all: --platform any --implementation py --abi none --target "$work/fonttools" \
  -r "$work/requirements.txt"

mkdir -p "$dest"
PYTHONPATH="$work/fonttools" "$work/venv/bin/python" "$root/tools/picture-fonts/subset.py" \
  "$work/Twemoji.Mozilla.ttf" "$dest"

{
  echo "# Written by tools/picture-fonts.sh. Do not edit by hand."
  echo "twemoji-colr $TWEMOJI_TAG Twemoji.Mozilla.ttf $TWEMOJI_SHA"
  echo "fonttools $FONTTOOLS_VERSION $FONTTOOLS_SHA"
  (cd "$dest" && sha256sum ghostlane-flags.ttf ghostlane-marks.ttf)
} > "$lock"
cat "$lock"
