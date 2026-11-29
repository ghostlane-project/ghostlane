#!/usr/bin/env bash
# Refuses a beta, RC or seed Xcode by the names on its path, so a later bump of
# scripts/xcode-pin.sh (or an image whose Xcode.app points at a beta) cannot put
# one into a release: App Store Connect refuses uploads built with a beta Xcode
# or SDK. The images name a pre-release Xcode_27.3_beta.app (actions/runner-images);
# a released one is Xcode_27.2.app.
#
#   scripts/check-xcode-release.sh <Xcode.app | its Developer dir | a symlink to either>
#   scripts/check-xcode-release.sh --version <the pinned XCODE_VERSION>
#
# The path is judged as given and after every symlink is followed. Needs python3.
set -euo pipefail
exec python3 -I - "$@" <<'PY'
import os, re, sys

# beta, rc and seed as words of their own, or "release candidate"
PRE = re.compile(r"(^|[^a-z])(beta|rc|seed)([^a-z]|$)|release[ _.-]?candidate", re.I)
args = sys.argv[1:]
bad = False

if len(args) == 2 and args[0] == "--version":
    v = args[1]
    if not re.fullmatch(r"\d+\.\d+(\.\d+)?", v):
        print(f"::error::XCODE_VERSION '{v}' is not a plain released version (N.N or N.N.N): no beta, RC, range or empty", file=sys.stderr)
        sys.exit(1)
    print(f"ok pinned Xcode {v} is a plain version")
    sys.exit(0)

if len(args) != 1:
    print("usage: check-xcode-release.sh <Xcode.app|Developer dir> | --version <v>", file=sys.stderr)
    sys.exit(2)

path = args[0]
if not os.path.exists(path):
    print(f"::error::{path}: no such Xcode", file=sys.stderr)
    sys.exit(1)
for label, p in (("as given", path), ("after its symlinks", os.path.realpath(path))):
    for part in p.split(os.sep):
        if part and PRE.search(part):
            print(f"::error::{path} is a pre-release Xcode ({label}: '{part}' names a beta, release candidate or seed); App Store Connect refuses uploads built with one", file=sys.stderr)
            bad = True
            break
if not bad:
    print(f"ok {path} -> {os.path.realpath(path)} is a released Xcode")
sys.exit(1 if bad else 0)
PY
