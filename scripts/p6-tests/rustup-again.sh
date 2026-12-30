#!/usr/bin/env bash
# A build asks rustup again when the compiler's download fails.
#
# 1. scripts/rustup-again.sh repeats a failed rustup, passes its arguments and
#    its output through whole, and ends with rustup's own answer when no try
#    succeeds.
# 2. No script and no workflow installs a toolchain, a target or a component
#    past it. A `rustup component add` for a toolchain already installed is a
#    download too.
#
#   scripts/p6-tests/rustup-again.sh [root]     root defaults to the repository
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
fail() { echo "FAIL $*"; exit 1; }

mkdir "$work/bin"
cat > "$work/bin/rustup" <<'SH'
#!/usr/bin/env bash
printf '%s\n' "$*" >> "$WORK/asked"
[ "$(wc -l < "$WORK/asked")" -ge "$WORKS_AT" ] || exit 7
echo "installed"
SH
chmod +x "$work/bin/rustup"
again() { WORK="$work" WORKS_AT="$1" RUSTUP_PAUSES="0 0 0 0" PATH="$work/bin:$PATH" bash "$root/scripts/rustup-again.sh" "${@:2}"; }

: > "$work/asked"
said="$(again 1 toolchain install 1.2.3 --profile minimal 2> "$work/err")" || fail "a rustup that works was reported as failed"
[ "$said" = installed ] || fail "rustup's output was lost: $said"
[ "$(cat "$work/asked")" = "toolchain install 1.2.3 --profile minimal" ] || fail "the arguments changed: $(cat "$work/asked")"
[ ! -s "$work/err" ] || fail "a first try that works says something: $(cat "$work/err")"

: > "$work/asked"
again 3 target add wasm32-unknown-unknown > /dev/null 2>&1 || fail "the third try works and the script failed"
[ "$(wc -l < "$work/asked")" -eq 3 ] || fail "three tries were due, $(wc -l < "$work/asked") were made"

: > "$work/asked"
answer=0; again 99 toolchain install 1.2.3 > /dev/null 2>&1 || answer=$?
[ "$answer" -eq 7 ] || fail "rustup answered 7 every time and the script answered $answer"
[ "$(wc -l < "$work/asked")" -eq 5 ] || fail "five tries were due, $(wc -l < "$work/asked") were made"

python3 -I - "$root" <<'PY'
import glob, os, re, sys
root = sys.argv[1]
files = []
for pattern in (".github/workflows/*.yml", "scripts/*.sh", "scripts/*/*.sh", "cli/packaging/*.sh",
                "cli/packaging/*/*.sh"):
    files += sorted(glob.glob(os.path.join(root, pattern)))
direct, through = [], 0
for path in files:
    rel = os.path.relpath(path, root)
    if rel in ("scripts/rustup-again.sh", "scripts/p6-tests/rustup-again.sh"):
        continue
    for number, line in enumerate(open(path, encoding="utf-8", errors="replace"), 1):
        if line.lstrip().startswith("#"):
            continue
        if re.search(r"rustup-again\.sh\"? (toolchain install|target add|component add)", line):
            through += 1
        elif re.search(r"\brustup (toolchain install|target add|component add)", line):
            direct.append(f"{rel}:{number}: asks rustup once: scripts/rustup-again.sh asks again")
for line in direct:
    print("FAIL", line)
if through + len(direct) < 15:
    print(f"FAIL only {through + len(direct)} installs were found: this test no longer reads the commands it is about")
    sys.exit(1)
if direct:
    sys.exit(1)
print(f"rustup-again: ok, {through} installs ask again")
PY
