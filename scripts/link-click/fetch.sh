#!/usr/bin/env bash
# The package of a published release that the click is tried on, taken from
# the release and held to the release's own SHA256SUMS.txt.
#
#   scripts/link-click/fetch.sh <windows|linux> <directory>
#
# TAG names the release (vMAJOR.MINOR.PATCH); empty takes the newest one,
# prerelease or not. Needs gh with GH_TOKEN and GITHUB_REPOSITORY. Writes
# LINK_CLICK_PACKAGE and LINK_CLICK_TAG into GITHUB_ENV when there is one.
set -euo pipefail

os="${1:?windows or linux}"
dir="${2:?a directory}"
repo="${GITHUB_REPOSITORY:?}"
tag="${TAG:-}"

case "$os" in
    windows) pattern='Ghostlane-*-windows-amd64-portable.zip' ;;
    linux) pattern='Ghostlane-*-linux-amd64.AppImage' ;;
    *) echo "fetch: $os is neither windows nor linux" >&2; exit 2 ;;
esac

if [ -z "$tag" ]; then
    tag="$(gh release list --repo "$repo" --exclude-drafts --limit 30 --json tagName \
        --jq '[.[].tagName | select(test("^v[0-9]+\\.[0-9]+\\.[0-9]+$"))][0] // ""')"
    [ -n "$tag" ] || { echo "fetch: $repo has no release named vMAJOR.MINOR.PATCH" >&2; exit 1; }
fi
[[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "fetch: '$tag' is not a release tag" >&2; exit 2; }

mkdir -p "$dir"
gh release download "$tag" --repo "$repo" --dir "$dir" --clobber --pattern "$pattern" --pattern SHA256SUMS.txt

shopt -s nullglob
found=("$dir"/$pattern)
[ "${#found[@]}" -eq 1 ] || { echo "fetch: $tag has ${#found[@]} files named $pattern, not one" >&2; exit 1; }
name="$(basename "${found[0]}")"

line="$(awk -v n="$name" '$2 == n' "$dir/SHA256SUMS.txt")"
[ -n "$line" ] || { echo "fetch: SHA256SUMS.txt of $tag does not list $name" >&2; exit 1; }
(cd "$dir" && printf '%s\n' "$line" | sha256sum -c -)

package="${found[0]}"
# pwsh reads a path the Windows way; bash made this one its own.
if command -v cygpath > /dev/null 2>&1; then package="$(cygpath -w "$package")"; fi
echo "fetch: $name of $tag, as SHA256SUMS.txt says"
if [ -n "${GITHUB_ENV:-}" ]; then
    {
        echo "LINK_CLICK_PACKAGE=$package"
        echo "LINK_CLICK_TAG=$tag"
    } >> "$GITHUB_ENV"
fi
