#!/usr/bin/env bash
# cli/packaging/repo/resign-apt.sh: the apt index is signed again with a new
# Valid-Until, the sums of the packages unchanged; a release writes one too
# (build-repos.sh). A throw-away key, made here and removed.
#
#   scripts/p6-tests/repo-resign.sh
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
command -v gpg >/dev/null || { echo "skip: no gpg here"; exit 0; }
work="$(mktemp -d)"
export GNUPGHOME="$work/g"
trap 'gpgconf --kill all >/dev/null 2>&1 || true; rm -rf "$work"' EXIT
mkdir -m 700 "$GNUPGHOME"
fail() { echo "FAIL $1"; exit 1; }
grep -qx 'ValidFor: 90d' "$root/cli/packaging/repo/build-repos.sh" || fail "a release's apt index names no time it is valid for"
gpg --batch --quiet --passphrase '' --quick-gen-key 'test <test@example.invalid>' ed25519 sign never 2>/dev/null
gpg --batch --armor --export-secret-keys > "$work/key.asc"
dist="$work/repo/apt/dists/stable"
mkdir -p "$dist"
printf 'Origin: Ghostlane\nDate: Mon, 01 Jan 2024 00:00:00 UTC\nValid-Until: Tue, 02 Jan 2024 00:00:00 UTC\nSHA256:\n abc 1 main/binary-amd64/Packages\n' > "$dist/Release"
sh "$root/cli/packaging/repo/resign-apt.sh" "$work/repo" "$work/key.asc" >/dev/null
gpg --batch --quiet --verify "$dist/InRelease" 2>/dev/null || fail "InRelease does not verify"
gpg --batch --quiet --verify "$dist/Release.gpg" "$dist/Release" 2>/dev/null || fail "Release.gpg does not verify"
until_s="$(date -u -d "$(sed -n 's/^Valid-Until: //p' "$dist/Release")" +%s)"
ahead=$(( (until_s - $(date -u +%s)) / 86400 ))
[ "$ahead" -ge 89 ] && [ "$ahead" -le 90 ] || fail "Valid-Until is $ahead days ahead, not 90"
[ "$(grep -c '^Valid-Until:' "$dist/Release")" = 1 ] || fail "not one Valid-Until"
grep -qx ' abc 1 main/binary-amd64/Packages' "$dist/Release" || fail "the sums changed"
printf 'Origin: Ghostlane\n' > "$dist/Release"
if sh "$root/cli/packaging/repo/resign-apt.sh" "$work/repo" "$work/key.asc" >/dev/null 2>&1; then fail "an index without a date was signed"; fi
echo "ok   the apt index is signed again for 90 days, and one that cannot be read is refused"
