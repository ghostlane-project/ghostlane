#!/usr/bin/env bash
# One JDK, by its bytes: scripts/jdk-pin.sh names it for every system a job runs
# on, .github/actions/setup-jdk is the one thing that fetches it, and it checks
# the SHA-256 before anything runs from it.
#   scripts/p6-tests/jdk-pin.sh [root]
# Needs bash and python3. Touches no network.
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
pin="$root/scripts/jdk-pin.sh"
act="$root/.github/actions/setup-jdk/action.yml"
fail=0
bad() { echo "FAIL $*"; fail=1; }
ok() { echo "ok   $*"; }

[ -f "$pin" ] && [ -f "$act" ] || { bad "scripts/jdk-pin.sh or .github/actions/setup-jdk is not there"; exit 1; }
seen=""
for t in "Linux X64" "Linux ARM64" "Windows X64" "macOS ARM64" "macOS X64"; do
  read -r os arch <<< "$t"
  url="$(bash "$pin" url "$os" "$arch")" sha="$(bash "$pin" sha256 "$os" "$arch")"
  [[ "$url" =~ ^https://github\.com/adoptium/temurin21-binaries/releases/download/jdk-21[0-9.]*%2B[0-9]+/OpenJDK21U-jdk_[a-z0-9_]+_hotspot_21[0-9.]*_[0-9]+\.(tar\.gz|zip)$ ]] &&
    [[ "$sha" =~ ^[0-9a-f]{64}$ ]] && [[ "$seen" != *"$sha"* ]] && ok "$t is pinned" || bad "$t: '$url' '$sha'"
  seen+=" $sha"
done
if bash "$pin" url Linux RISCV64 > /dev/null 2>&1; then bad "an unknown machine got a JDK"; else ok "an unknown machine is refused"; fi

# Nothing else brings a Java: a workflow with its own is a second, unchecked one.
if grep -rnE 'actions/setup-java@|distribution: *(temurin|zulu)' "$root/.github/workflows"; then bad "a workflow sets up a Java of its own"; else ok "every workflow takes the pinned one"; fi
python3 - "$act" << 'EOF' && ok "the bytes are checked before they are used" || fail=1
import re, sys
t = open(sys.argv[1]).read()
check, use = t.find('[ "$got" = "$want" ] || {'), t.find("uses: actions/setup-java@")
good = 0 < check < use and "exit 1" in t[check:use] and "distribution: jdkfile" in t[use:] \
    and re.search(r"setup-java@[0-9a-f]{40} ", t)
if not good:
    print("FAIL setup-jdk does not check the file, stop on another, and only then set it up")
sys.exit(0 if good else 1)
EOF
exit "$fail"
