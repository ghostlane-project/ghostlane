#!/usr/bin/env bash
# The iPhone harness, as far as it goes without a Mac. rust-ios.yml runs on
# rust/all only, so a pull request that breaks what that suite asks first was
# seen after its merge (batch 18: two references with no server, and a line a
# Mac's bash cannot read, which cost the Mac job its 22 minutes of building
# before it said so). The parts that need no Mac run here, on every pull request:
#
#   1. the selftest of each script (the plan, the lines, a server for every
#      reference, the packages, the workflow's paths);
#   2. each script read by bash 3.2, the /bin/bash a Mac job runs it under.
#      That bash stops where a newer one does not: an apostrophe in a comment
#      inside a command substitution is an open quote to it.
#
# 2 needs a bash 3.2. MAC_BASH names one; else the image below through docker,
# pulled only on a runner. Where there is neither, a runner fails and any other
# machine says the part was skipped.
#
#   scripts/p6-tests/ios-harness-no-mac.sh
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "$here/../.." && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
failed=0
fail() { echo "FAIL: $*"; failed=1; }
pass() { echo "ok: $*"; }

# The official image of bash 3.2.57, by digest.
IMAGE="bash:3.2@sha256:2556c2da19c32c1614d318645c73a7bf64d38be21cf69e98e3ca51f053983719"
harness=(test-ios-engine-on-mac.sh test-ios-app-room-check.sh)

cd "$root"
for name in "${harness[@]}"; do
  if bash "scripts/$name" selftest > "$work/selftest.out" 2>&1; then
    pass "scripts/$name selftest ($(grep -c '^ok ' "$work/selftest.out") checks)"
  else
    grep -v '^ok ' "$work/selftest.out" | tail -n 20
    fail "scripts/$name selftest"
  fi
done

# What bash 3.2 must refuse, or its reading of the scripts proves nothing.
mkdir "$work/in"
cat > "$work/in/planted.sh" <<'PLANTED'
names="$(for f in a b; do
  # the folder's own names
  echo "$f"
done)"
PLANTED
for name in "${harness[@]}"; do cp "scripts/$name" "$work/in/$name"; done

# Run by the bash that is asked: its version, then one line per file,
# "<file> parses" or "<file> <its first complaint>".
cat > "$work/in/ask.sh" <<'ASK'
"$BASH" --version | sed -n 1p
for f in "$@"; do
  if complaint="$("$BASH" -n "$f" 2>&1)"; then
    echo "$(basename "$f") parses"
  else
    echo "$(basename "$f") $(echo "$complaint" | sed -n 1p)"
  fi
done
ASK
chmod -R a+rX "$work"

answer=""
if [ -n "${MAC_BASH:-}" ]; then
  answer="$("$MAC_BASH" "$work/in/ask.sh" "$work/in/planted.sh" "${harness[@]/#/$work/in/}" 2> /dev/null)" || true
  [ -n "$answer" ] || fail "MAC_BASH gave no answer: $MAC_BASH"
elif command -v docker > /dev/null 2>&1 &&
  { [ "${GITHUB_ACTIONS:-}" = true ] || docker image inspect "$IMAGE" > /dev/null 2>&1; }; then
  # Its standard output only: on a runner docker first says, on the other
  # stream, that it pulls the image.
  answer="$(docker run --rm --network none -v "$work/in:/w:ro" "$IMAGE" \
    bash /w/ask.sh /w/planted.sh "${harness[@]/#//w/}" 2> "$work/docker.err")" || true
  [ -n "$answer" ] || { tail -n 5 "$work/docker.err"; fail "docker gave no answer from $IMAGE"; }
elif [ "${GITHUB_ACTIONS:-}" = true ]; then
  fail "no bash 3.2 on this runner: neither MAC_BASH nor docker"
else
  echo "skipped: no bash 3.2 here (MAC_BASH=<a bash 3.2>, or docker holding $IMAGE); a runner reads the scripts with it"
fi

if [ -n "$answer" ]; then
  echo "$answer" | sed 's/^/     /'
  if echo "$answer" | grep -q '^GNU bash, version 3\.2\.'; then pass "the bash asked is a 3.2"; else fail "the bash asked is not a 3.2"; fi
  if echo "$answer" | grep -q '^planted\.sh parses$'; then
    fail "this bash reads an apostrophe in a comment inside a substitution: it is not the one a Mac has"
  elif echo "$answer" | grep -q '^planted\.sh '; then
    pass "it refuses an apostrophe in a comment inside a substitution, as a Mac does"
  else
    fail "no answer about the planted file"
  fi
  for name in "${harness[@]}"; do
    if echo "$answer" | grep -qx "$name parses"; then pass "scripts/$name is read by a Mac's bash"; else fail "scripts/$name is not read by a Mac's bash (above)"; fi
  done
fi

[ "$failed" = 0 ] || exit 1
echo "the iPhone harness holds as far as it goes without a Mac"
