#!/usr/bin/env bash
# Every `uses:` in the workflows and the composite actions names a full commit
# (40 hex) with its version in a trailing comment, never a tag or a branch; a
# local `./` action is the one exception. Dependabot keeps updating the
# `github-actions` ecosystem, which moves the commit and the comment together.
# Also: the gate runner's job-started hook is started by the runner as
# `bash <file>`, which ignores the `-p` on its first line, so its first
# statement runs the file again under an empty environment (`env -i`, a fixed
# PATH, `bash -p`); nothing the job sets in its environment reaches the hook's
# own checks.
#
# Then it proves itself: a planted tag, branch and short hash must each be found.
#
#   scripts/p6-tests/actions-pinned.sh [root]     root defaults to the repository
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"
exec python3 -I - "$root" <<'PY'
import glob, os, re, sys, tempfile
root = sys.argv[1]
USES = re.compile(r"^\s*(?:-\s+)?uses:\s*(\S+?)(?:\s+#\s*(\S.*))?\s*$")
PIN = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_./-]+@[0-9a-f]{40}$")

def problems(base):
    bad = []
    files = sorted(glob.glob(os.path.join(base, ".github/workflows/*.yml")) +
                   glob.glob(os.path.join(base, ".github/actions/*/action.yml")))
    for path in files:
        for n, line in enumerate(open(path, encoding="utf-8").read().split("\n"), 1):
            m = USES.match(line)
            if not m:
                continue
            ref, comment = m.group(1), m.group(2)
            if ref.startswith("./"):
                continue
            rel = os.path.relpath(path, base)
            if not PIN.match(ref):
                bad.append("%s:%d: %s is not pinned by a full commit hash" % (rel, n, ref))
            elif not comment:
                bad.append("%s:%d: %s has no version comment" % (rel, n, ref))
    return bad

def hook_problems(base):
    bad = []
    p = os.path.join(base, "scripts/gate-runner/job-started.sh")
    lines = open(p, encoding="utf-8").read().split("\n")
    if lines[0] != "#!/bin/bash -p":
        bad.append("job-started.sh: the first line must be #!/bin/bash -p, it is %r" % lines[0])
    code = [l for l in lines[1:] if l.strip() and not l.lstrip().startswith("#")]
    text = "\n".join(lines)
    if not code or code[0] != 'if [ -z "${GLGATE_HOOK_CLEAN:-}" ]; then':
        bad.append("job-started.sh: the first statement must be the re-run under an empty environment")
    if "exec /usr/bin/env -i GLGATE_HOOK_CLEAN=1 PATH=/usr/sbin:/usr/bin:/sbin:/bin" not in text:
        bad.append("job-started.sh: the re-run must clear the environment (env -i) and set PATH")
    if '/bin/bash --noprofile --norc -p "$0"' not in text:
        bad.append("job-started.sh: the re-run must start bash with -p")
    if "export PATH=/usr/sbin:/usr/bin:/sbin:/bin" not in text:
        bad.append("job-started.sh: the file must still set its own PATH")
    return bad

bad = problems(root) + hook_problems(root)
for b in bad:
    print("FAIL " + b)
if bad:
    sys.exit(1)
print("ok   every action is pinned by a full commit hash with its version; the gate hook takes nothing from the environment")

# it proves itself
def plant(text, expect):
    with tempfile.TemporaryDirectory() as d:
        os.makedirs(os.path.join(d, ".github/workflows"))
        open(os.path.join(d, ".github/workflows/x.yml"), "w").write(text)
        found = problems(d)
        if not any(expect in f for f in found):
            print("FAIL a planted violation was not found: " + text.strip())
            sys.exit(1)
plant("steps:\n  - uses: actions/checkout@v7\n", "not pinned")
plant("steps:\n  - uses: actions/checkout@main\n", "not pinned")
plant("steps:\n  - uses: actions/checkout@3d3c42e\n", "not pinned")
plant("steps:\n  - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1\n", "no version comment")
print("ok   every planted violation was found")
PY
