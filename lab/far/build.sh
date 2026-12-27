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
build clock 5142572e6707de1024be4fdb2b17b1be6af99d23
build still 3ff4de88359d9deedc32ec41568d255b47e88148
ls -la "$here/bin"
