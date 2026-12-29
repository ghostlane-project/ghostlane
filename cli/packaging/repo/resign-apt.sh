#!/bin/sh
# resign-apt.sh <repo dir> <private key (armored)>
#
# The apt index says until when it may be believed (Valid-Until), so that an old
# signed index cannot be served to somebody for ever. A release writes it; this
# moves it on between releases: the same packages and sums, a new Date and
# Valid-Until, signed again (InRelease and Release.gpg).
# .github/workflows/cli-repo-resign.yml runs it weekly.
set -eu
[ $# -eq 2 ] || { echo "usage: $0 <repo> <private-key.asc>" >&2; exit 2; }
dist="$1/apt/dists/stable"
[ -s "$dist/Release" ] || { echo "no $dist/Release to sign" >&2; exit 1; }
days=90

GNUPGHOME=$(mktemp -d)
export GNUPGHOME
trap 'gpgconf --kill all >/dev/null 2>&1 || true; rm -rf "$GNUPGHOME"' EXIT INT TERM
chmod 700 "$GNUPGHOME"
gpg --batch --quiet --import "$2" 2>/dev/null
fpr=$(gpg --batch --list-secret-keys --with-colons | awk -F: '/^fpr/{print $10; exit}')
[ -n "$fpr" ] || { echo "no secret key in $2" >&2; exit 1; }

now=$(LC_ALL=C date -u '+%a, %d %b %Y %H:%M:%S UTC')
until=$(LC_ALL=C date -u -d "+$days days" '+%a, %d %b %Y %H:%M:%S UTC')
awk -v now="$now" -v until="$until" '
  /^Valid-Until:/ { next }
  /^Date:/ { print "Date: " now; print "Valid-Until: " until; seen = 1; next }
  { print }
  END { if (!seen) exit 3 }
' "$dist/Release" > "$dist/Release.new" || { rm -f "$dist/Release.new"; echo "$dist/Release has no Date line" >&2; exit 1; }
mv "$dist/Release.new" "$dist/Release"
rm -f "$dist/InRelease" "$dist/Release.gpg"
gpg --batch --quiet --local-user "$fpr" --digest-algo SHA512 --clearsign -o "$dist/InRelease" "$dist/Release"
gpg --batch --quiet --local-user "$fpr" --digest-algo SHA512 --armor --detach-sign -o "$dist/Release.gpg" "$dist/Release"
echo "apt index signed again, believed until $until"
