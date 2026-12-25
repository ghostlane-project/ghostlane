#!/usr/bin/env bash
# The F-Droid build (docs/fdroid/) is made from source on a machine we never see,
# months after a change. This fails on what would break it without anyone noticing:
#   - a prebuilt binary tracked in the tree (F-Droid's scanner refuses it);
#   - a maven repository beyond Maven Central, Google and the plugin portal;
#   - a Google Play services, Firebase, ML Kit or billing dependency;
#   - the fdroid flavor no longer keeping the self-updater out;
#   - store texts and pictures (fastlane/) drifting from docs/play/;
#   - the recipe's NDK differing from the app's.
# lab/ is left out: the recipe deletes it.
#
#   scripts/p6-tests/fdroid.sh [root]     root defaults to the repository
# Needs bash, git and the usual text tools. bash 3.2 safe.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
cd "$root"
fail=0
bad() { echo "FAIL $*"; fail=1; }

binaries="$(git ls-files |
  grep -E '\.(so|a|aar|jar|apk|aab|dex|class|wasm|zip|gz|tgz|exe|dll|dylib|bin|out)$' |
  grep -v -x 'gradle/wrapper/gradle-wrapper.jar' || true)"
[ -z "$binaries" ] || bad "prebuilt binaries in the tree: $(echo $binaries)"

gradle_files="$(git ls-files | grep -E '(\.gradle|\.gradle\.kts|libs\.versions\.toml)$' | grep -v '^lab/')"
repos="$(grep -nE '(maven|ivy)[[:space:]]*(\(|\{)|jitpack' $gradle_files | grep -vE '^[^:]+:[0-9]+:[[:space:]]*//' || true)"
[ -z "$repos" ] || bad "a maven repository the F-Droid build was not checked with: $repos"
closed="$(grep -niE 'com\.google\.(android\.gms|firebase|mlkit|android\.play)|play-services|firebase|com\.android\.billingclient|installreferrer' $gradle_files |
  grep -vE '^[^:]+:[0-9]+:[[:space:]]*(//|#)' || true)"
[ -z "$closed" ] || bad "a closed dependency: $closed"

grep -q 'create("fdroid")' androidApp/build.gradle.kts || bad "androidApp has no fdroid flavor"
grep -q '<bool name="store_self_update">false</bool>' androidApp/src/fdroid/res/values/store.xml 2>/dev/null ||
  bad "the fdroid flavor does not turn the self-updater off"
grep -A1 'android.permission.REQUEST_INSTALL_PACKAGES' androidApp/src/fdroid/AndroidManifest.xml 2>/dev/null |
  grep -q 'tools:node="remove"' || bad "the fdroid flavor keeps REQUEST_INSTALL_PACKAGES"

# The code block under a bold heading of docs/play/listing.md.
block() {
  awk -v h="**$1**" '$0 == h { want = 1; next } want && /^```/ { if (inside) exit; inside = 1; next } inside { print }' docs/play/listing.md
}
meta=fastlane/metadata/android/en-US
for pair in "title.txt:App name" "short_description.txt:Short description" "full_description.txt:Full description"; do
  file="$meta/${pair%%:*}"
  [ "$(cat "$file" 2>/dev/null)" = "$(block "${pair#*:}")" ] || bad "$file is not docs/play/listing.md's ${pair#*:}"
done
short="$(cat "$meta/short_description.txt" 2>/dev/null || true)"
[ "${#short}" -le 80 ] || bad "$meta/short_description.txt is longer than 80 characters"
cmp -s docs/play/icon-512.png "$meta/images/icon.png" || bad "$meta/images/icon.png differs from docs/play/"
cmp -s docs/play/feature-graphic.png "$meta/images/featureGraphic.png" || bad "$meta/images/featureGraphic.png differs from docs/play/"
for shot in docs/play/screenshots/*.png; do
  cmp -s "$shot" "$meta/images/phoneScreenshots/${shot##*/}" || bad "$meta/images/phoneScreenshots/${shot##*/} differs from $shot"
done

recipe=docs/fdroid/org.proofkit.app.yml
app_ndk="$(sed -n 's/^ *ndkVersion = "\(.*\)"$/\1/p' androidApp/build.gradle.kts)"
[ -n "$app_ndk" ] || bad "no ndkVersion in androidApp/build.gradle.kts"
grep -q "ndk: $app_ndk\$" "$recipe" 2>/dev/null || bad "$recipe does not name the app's NDK $app_ndk"
grep -q "ANDROID_NDK_VERSION=$app_ndk\$" "$recipe" 2>/dev/null || bad "$recipe builds the core with another NDK than $app_ndk"

[ "$fail" -eq 0 ] && echo "ok   the F-Droid build's conditions hold"
exit "$fail"
