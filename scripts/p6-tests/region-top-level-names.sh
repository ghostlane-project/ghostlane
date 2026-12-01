#!/usr/bin/env bash
# A seller's routing profile may name a region's whole top-level name beside the
# region's sets (3x-ui's "Iran Bypass" has `domain:ir`). The reader takes such a
# name as covered by the region's mode: no rule of its own, nothing left out
# (REGION_TOP_LEVEL in SellerRouting.kt). That is true only while the bundled
# lists of that mode take every name under it. Fails when
#   - a name the reader lists for a mode is not taken, whole, by one of the
#     bundled name lists of that mode (a refreshed list that lost it);
#   - the reader lists a name this script does not ask about, or the other way;
#   - the script that asks the lists says yes to a name no list has.
#
#   scripts/p6-tests/region-top-level-names.sh [root]     root defaults to the repository
# Needs bash and python3; nothing is fetched.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
rules="$root/sharedUI/src/commonMain/composeResources/files/rules"
reader="$root/sharedUI/src/commonMain/kotlin/org/olcbox/app/data/datasource/SellerRouting.kt"
ask() { python3 -I "$root/scripts/srs-domain-match.py" "$@"; }
probe="pk-no-such-name-0a1b2c"

# mode | the mode's bundled name lists | the names the reader may take as covered
table="
BypassRussia|geosite-category-ru.srs geosite-tld-ru.srs|ru su xn--p1ai
BypassIran|geosite-category-ir.srs|ir xn--mgba3a4f16a
BypassChina|geosite-cn.srs geosite-tld-cn.srs|cn xn--fiqs8s xn--fiqz9s
"
fail=0
while IFS='|' read -r mode files names; do
  [ -n "$mode" ] || continue
  # What the reader's table says for this mode, in its own order.
  listed=$(grep -E "RoutingMode\.$mode to setOf\(" "$reader" | grep -v "geosite:\|geoip:" | grep -o '"[^"]*"' | tr -d '"' | tr '\n' ' ' | sed 's/ $//')
  if [ "$listed" != "$names" ]; then
    echo "FAIL $mode: the reader lists '$listed', this script asks about '$names'"; fail=1
  fi
  for name in $names; do
    taken=no
    for file in $files; do
      if [ "$(ask "$rules/$file" "$probe.$name")" = "$probe.$name: yes" ]; then taken=yes; fi
    done
    if [ "$taken" != yes ]; then
      echo "FAIL $mode: no bundled list of the mode takes every name under .$name"; fail=1
    fi
  done
  for file in $files; do
    # A name nothing lists: a yes here means the asking script is wrong, not the lists.
    if [ "$(ask "$rules/$file" "$probe.example")" != "$probe.example: no" ]; then
      echo "FAIL $file: says yes to a name it cannot hold"; fail=1
    fi
  done
done <<< "$table"
[ "$fail" -eq 0 ] || exit 1
echo "region-top-level-names: ok"
