#!/usr/bin/env bash
# The macOS build's signing tries again when Apple's timestamp server is away,
# and only then. Fails while
#   - scripts/codesign-stamped.sh gives up at the first "The timestamp service
#     is not available", tries again after any other failure, tries without
#     end, or hands codesign other arguments than it was given;
#   - a place that signs with a timestamp calls codesign itself and not the
#     script: the bridge's signing and the embed step of
#     native-macos.gradle.kts, the engine's signing in release.yml.
#
#   scripts/p6-tests/codesign-stamped.sh [root]     root defaults to the repository
# Needs bash and the usual text tools; a stand-in plays codesign.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
fail=0
bad() { echo "FAIL $*"; fail=1; }

script="$root/scripts/codesign-stamped.sh"
[ -f "$script" ] || { echo "FAIL no scripts/codesign-stamped.sh"; exit 1; }

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/bin"
# One line of the plan per call: ok, stamp (the server is away) or other.
cat > "$work/bin/codesign" <<'FAKE'
#!/usr/bin/env bash
n=$(( $(cat "$FAKE_COUNT" 2> /dev/null || echo 0) + 1 ))
echo "$n" > "$FAKE_COUNT"
printf '%s\n' "$@" > "$FAKE_ARGS"
case "$(sed -n "${n}p" "$FAKE_PLAN")" in
  ok) echo "/x/My App.app: replacing existing signature" >&2; exit 0 ;;
  stamp) echo "/x/My App.app: The timestamp service is not available." >&2; exit 1 ;;
  *) echo "/x/My App.app: errSecInternalComponent" >&2; exit 1 ;;
esac
FAKE
chmod +x "$work/bin/codesign"

# try <tries> <plan line>...: prints "<exit code> <calls made>"; what the
# script said is left in $work/said, the last call's arguments in $work/args.
try() {
  local tries="$1" code=0
  shift
  printf '%s\n' "$@" > "$work/plan"
  rm -f "$work/count" "$work/args"
  PATH="$work/bin:$PATH" FAKE_PLAN="$work/plan" FAKE_COUNT="$work/count" FAKE_ARGS="$work/args" \
    CODESIGN_TRIES="$tries" CODESIGN_WAIT=0 \
    bash "$script" --force --timestamp --sign "Developer ID Application: A B" "/x/My App.app" \
    > "$work/said" 2>&1 || code=$?
  echo "$code $(cat "$work/count" 2> /dev/null || echo 0)"
}

got="$(try 5 stamp stamp ok)"
[ "$got" = "0 3" ] || bad "the server away twice, then there: wanted exit 0 after 3 calls, got '$got'"
wanted_args="$(printf '%s\n' --force --timestamp --sign "Developer ID Application: A B" "/x/My App.app")"
[ "$(cat "$work/args")" = "$wanted_args" ] || bad "codesign was handed other arguments than the script was given"

got="$(try 3 stamp stamp stamp stamp stamp)"
[ "$got" = "1 3" ] || bad "the server away for good: wanted exit 1 after the 3 tries allowed, got '$got'"

got="$(try 5 other ok)"
[ "$got" = "1 1" ] || bad "a failure that is not the timestamp server: wanted exit 1 after 1 call, got '$got'"
grep -q 'errSecInternalComponent' "$work/said" || bad "what codesign said about its failure is not passed on"

got="$(try 5 ok)"
[ "$got" = "0 1" ] || bad "a signing that works: wanted exit 0 after 1 call, got '$got'"

gradle="$root/desktopApp/gradle/native-macos.gradle.kts"
if grep -nE '^[[:space:]]*codesign --force|"codesign", "--force"' "$gradle"; then
  bad "native-macos.gradle.kts signs with codesign itself: a timestamp server away for a minute fails the build"
fi
[ "$(grep -c 'bash "\${.\$.}stamped" --force' "$gradle")" = 3 ] \
  || bad "native-macos.gradle.kts: the embed step's three signings do not go through the script"
grep -q '"bash", stampedSign, "--force", "--timestamp"' "$gradle" \
  || bad "native-macos.gradle.kts: the bridge's signing does not go through the script"

for workflow in "$root"/.github/workflows/*.yml; do
  if grep -nE '(^|[^-[:alnum:]])codesign[[:space:]].*--timestamp([[:space:]]|$)' "$workflow" | grep -v 'codesign-stamped\.sh'; then
    bad "$(basename "$workflow") signs with a timestamp without scripts/codesign-stamped.sh"
  fi
done
grep -q 'bash scripts/codesign-stamped.sh --force --timestamp' "$root/.github/workflows/release.yml" \
  || bad "release.yml: the engine's signing does not go through the script"

[ "$fail" = 0 ] || exit 1
echo "codesign-stamped: ok"
