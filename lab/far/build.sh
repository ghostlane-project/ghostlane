#!/bin/bash
# The Go pairs of the comparison: today's release, the engine before the change, and the change with its trials.
set -euo pipefail
export GOTOOLCHAIN=go1.26.5
here=$(cd "$(dirname "$0")" && pwd)
mkdir -p "$here/bin"
git clone -q https://github.com/ghostlane-project/olcrtc "$RUNNER_TEMP/engine"
cd "$RUNNER_TEMP/engine"
build() { # <name> <commit> [patch...]
  local name=$1 at=$2; shift 2
  git checkout -qf "$at"; git clean -fdq
  for p in "$@"; do python3 -I "$here/$p" "$PWD"; done
  printf 'package main\n\nimport (\n\t"os"\n\n\t"github.com/openlibrecommunity/olcrtc/internal/hostprofile"\n)\n\nfunc init() {\n\tif os.Getenv("OLC_LAB_PHONE") != "" {\n\t\thostprofile.UseConstrainedBuffers()\n\t}\n}\n' > cmd/olcrtc/zz_lab_phone.go
  CGO_ENABLED=0 go build -tags olcrtc_testhooks -trimpath -ldflags "-s -w" -o "$here/bin/olcrtc-$name" ./cmd/olcrtc
}
if [ "${LAB_TRACE:-}" = 1 ]; then
  git checkout -qf 2308d777bd493671cd26a22593b179b30e135552; git clean -fdq; git apply "$here/trace4.patch"
  CGO_ENABLED=0 go build -tags olcrtc_testhooks -trimpath -ldflags "-s -w" -o "$here/bin/olcrtc-trace" ./cmd/olcrtc
  exit 0
fi
printf 'import sys\np = sys.argv[1] + "/internal/transport/vp8channel/kcp.go"\ns = open(p).read()\na = "\\tkcpConstrainedRcvWnd = 1024\\n"\nassert s.count(a) == 1\nopen(p, "w").write(s.replace(a, "\\tkcpConstrainedRcvWnd = 512\\n"))\n' > "$here/half.py"
printf 'import subprocess, sys\nd = subprocess.run(["git", "show", "96ee77cb", "--", "internal/transport/vp8channel/", ":!*_test.go"], cwd=sys.argv[1], capture_output=True, check=True).stdout\nsubprocess.run(["git", "apply", "-R"], cwd=sys.argv[1], input=d, check=True)\n' > "$here/tick.py"
build still 3ff4de88359d9deedc32ec41568d255b47e88148
build half 3ff4de88359d9deedc32ec41568d255b47e88148 half.py
build tick 3ff4de88359d9deedc32ec41568d255b47e88148 tick.py
ls -la "$here/bin"
