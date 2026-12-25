#!/usr/bin/env bash
# The download table of a release page names only files the release really has
# under those names: every one is a stable name of release-stable-names.sh, and
# every desktop or Android stable name a person would pick is in the table.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
table="$(bash "$root/scripts/release-downloads.sh" https://example.invalid/v/)"
fail=0
named="$(grep -oE 'https://example\.invalid/v/[^)]+' <<<"$table" | sed 's#.*/##' | sort)"
# The MSI is for administrators: the table offers the one installer.
stable="$(grep -oE 'Ghostlane-(mac|win|linux|universal)[A-Za-z0-9.-]*"' "$root/scripts/release-stable-names.sh" |
  tr -d '"' | grep -v '\.msi$' | sort)"
[ -n "$stable" ] && [ "$named" = "$stable" ] || { echo "FAIL the table names [$named], the stable names are [$stable]"; fail=1; }
grep -q 'for OpenWrt, not for Android' <<<"$table" || { echo "FAIL nothing says the router packages are not Android's"; fail=1; }
grep -q 'release-downloads\.sh' "$root/.github/workflows/release.yml" || { echo "FAIL release.yml does not put the table on the page"; fail=1; }
[ "$fail" -eq 0 ] && echo "release-downloads: ok"
