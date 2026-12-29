#!/usr/bin/env bash
# fetch.sh <work-dir> <old-tag> <new-tag-or-empty>
#
# Downloads, for the benchmark (scripts/bench/README is this header):
#   - ghostlane-cli-<ver>-linux-amd64.tar.gz of the two release tags, each held
#     to the release's ghostlane-cli-<ver>-SHA256SUMS, unpacked to
#     <work>/old and <work>/new;
#   - the official Xray-core and Hysteria 2 server builds, each held to the
#     sha256 pinned below.
# Writes <work>/tags.env (OLD_TAG, NEW_TAG, OLD_VER, NEW_VER, XRAY_BIN, HYSTERIA_BIN).
# Nothing here runs a downloaded program.
set -euo pipefail

REPO="ghostlane-project/ghostlane"
XRAY_VERSION="26.4.25"
XRAY_ZIP_SHA256="a4ec9c037933b6730fb29e4f7a6674647f40b0b9f40870411071dd6382ea87a8"
HYSTERIA_TAG="app/v2.14.1"
HYSTERIA_SHA256="365d2ad2c8c3c5318930ed85f9ed2c204154af4159da327d44253f66fc200115"

work="${1:?usage: fetch.sh <work-dir> <old-tag> <new-tag-or-empty>}"
old_tag="${2:?old tag}"
new_tag="${3:-}"
mkdir -p "$work"
work="$(cd "$work" && pwd)"

fetch() { curl -fsSL --retry 5 --retry-delay 5 --retry-all-errors -o "$1" "$2"; }

if [ -z "$new_tag" ]; then
  new_tag="$(python3 -I - "$REPO" <<'PY'
import json, os, sys, urllib.request
req = urllib.request.Request("https://api.github.com/repos/%s/releases/latest" % sys.argv[1],
                             headers={"Accept": "application/vnd.github+json"})
tok = os.environ.get("GH_TOKEN")
if tok:
    req.add_header("Authorization", "Bearer " + tok)
print(json.load(urllib.request.urlopen(req, timeout=60))["tag_name"])
PY
)"
fi
case "$old_tag$new_tag" in *[!A-Za-z0-9.v]*) echo "bad tag" >&2; exit 2 ;; esac

client() { # label tag
  local label="$1" tag="$2" ver="${2#v}"
  local name="ghostlane-cli-${ver}-linux-amd64.tar.gz" sums="ghostlane-cli-${ver}-SHA256SUMS"
  local dir="$work/dl-$label"
  mkdir -p "$dir" "$work/$label"
  fetch "$dir/$name" "https://github.com/$REPO/releases/download/$tag/$name"
  fetch "$dir/$sums" "https://github.com/$REPO/releases/download/$tag/$sums"
  local want got
  want="$(awk -v n="$name" '$2 == n {print $1}' "$dir/$sums")"
  got="$(sha256sum "$dir/$name" | cut -d' ' -f1)"
  [ -n "$want" ] || { echo "$sums has no line for $name" >&2; exit 1; }
  [ "$want" = "$got" ] || { echo "$name hashes to $got, the release's sums say $want" >&2; exit 1; }
  echo "$label: $name matches $sums ($got)"
  tar -xzf "$dir/$name" -C "$work/$label"
  chmod +x "$work/$label/ghostlane"
}
client old "$old_tag"
client new "$new_tag"

# the servers
mkdir -p "$work/servers"
fetch "$work/servers/xray.zip" "https://github.com/XTLS/Xray-core/releases/download/v${XRAY_VERSION}/Xray-linux-64.zip"
got="$(sha256sum "$work/servers/xray.zip" | cut -d' ' -f1)"
[ "$got" = "$XRAY_ZIP_SHA256" ] || { echo "Xray ${XRAY_VERSION}: the archive hashes to $got, pinned $XRAY_ZIP_SHA256" >&2; exit 1; }
unzip -oq "$work/servers/xray.zip" xray -d "$work/servers"
chmod +x "$work/servers/xray"
echo "Xray-core ${XRAY_VERSION} matches the pinned sha256 ($got)"

fetch "$work/servers/hysteria" "https://github.com/apernet/hysteria/releases/download/${HYSTERIA_TAG}/hysteria-linux-amd64"
got="$(sha256sum "$work/servers/hysteria" | cut -d' ' -f1)"
[ "$got" = "$HYSTERIA_SHA256" ] || { echo "Hysteria ${HYSTERIA_TAG}: the file hashes to $got, pinned $HYSTERIA_SHA256" >&2; exit 1; }
chmod +x "$work/servers/hysteria"
echo "Hysteria ${HYSTERIA_TAG} matches the pinned sha256 ($got)"

cat > "$work/tags.env" <<ENV
OLD_TAG=$old_tag
NEW_TAG=$new_tag
OLD_VER=${old_tag#v}
NEW_VER=${new_tag#v}
XRAY_VERSION=$XRAY_VERSION
HYSTERIA_TAG=$HYSTERIA_TAG
XRAY_BIN=$work/servers/xray
HYSTERIA_BIN=$work/servers/hysteria
ENV
