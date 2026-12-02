#!/usr/bin/env bash
# A build's download tries again on any answer that is not the file.
#
# On 2026-12-01 github.com answered three release-asset downloads with a
# status 618 within two hours (nfpm twice, a router job's tools once), and each
# failed its job: plain curl gives up at once, and --retry alone tries again
# only on a short list of statuses (408, 429, 500, 502, 503, 504).
#
# Fails while a curl command that saves a download to a file, in a workflow or
# in a script a workflow runs, lacks --retry-all-errors, or lacks --fail (-f):
# without it an error page is saved under the file's name.
#
# Left alone, each for its reason:
#   cli/packaging/install.sh     runs on a customer's machine, with a curl of any age
#   scripts/gate-api.sh          the gate's API helper reads statuses as answers
#   scripts/gate-runner/         run by hand on the build box
#   scripts/update-rule-sets.sh  run by hand
#   scripts/mac-checks/, scripts/macos-helper-check/   their curl must be refused
#
#   scripts/p6-tests/ci-downloads-retry.sh [root]     root defaults to the repository
set -euo pipefail
root="${1:-$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)}"

python3 -I - "$root" <<'PY'
import glob, os, re, sys
root = sys.argv[1]
files = []
for pattern in (".github/workflows/*.yml", "scripts/*.sh", "scripts/desktop-checks/*.sh",
                "cli/packaging/*.sh", "cli/packaging/router/*.sh"):
    files += sorted(glob.glob(os.path.join(root, pattern)))
skip = {"cli/packaging/install.sh", "scripts/gate-api.sh", "scripts/update-rule-sets.sh"}
bad, seen = [], 0
for path in files:
    rel = os.path.relpath(path, root)
    if rel in skip:
        continue
    lines = open(path, encoding="utf-8", errors="replace").read().split("\n")
    i = 0
    while i < len(lines):
        start, cmd = i, lines[i]
        while cmd.rstrip().endswith("\\") and i + 1 < len(lines):
            i += 1
            cmd = cmd.rstrip()[:-1] + " " + lines[i].strip()
        i += 1
        text = cmd.strip()
        if text.startswith("#"):
            continue
        m = re.search(r"(^|[\s;&|(])curl\s", text)
        if not m:
            continue
        call = text[m.start():]
        saves = re.search(r"\s(-o|--output)\s+(\S+)", call)
        if not saves or saves.group(2).strip("\"'") == "/dev/null":
            continue
        if "http" not in call and "URL" not in call.upper():
            continue
        seen += 1
        if "--retry-all-errors" not in call:
            bad.append(f"{rel}:{start + 1}: a download with no --retry-all-errors")
        if not re.search(r"\s(-[A-Za-z]*f[A-Za-z]*|--fail)\s", call):
            bad.append(f"{rel}:{start + 1}: a download with no --fail: an error page would be saved as the file")
for line in bad:
    print("FAIL", line)
if seen < 15:
    print(f"FAIL only {seen} downloads were found: this test no longer reads the commands it is about")
    sys.exit(1)
if bad:
    sys.exit(1)
print(f"ci-downloads-retry: ok, {seen} downloads")
PY
