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
  git checkout -qf 2308d777bd493671cd26a22593b179b30e135552; git clean -fdq; git apply "$here/trace4.patch"; python3 -I "$here/wire.py" "$PWD"
  CGO_ENABLED=0 go build -tags olcrtc_testhooks -trimpath -ldflags "-s -w" -o "$here/bin/olcrtc-trace" ./cmd/olcrtc
  build c3 be732b55 wire.py
  exit 0
fi
cat > "$here/nack.py" <<'PY'
import sys
p = sys.argv[1] + "/internal/engine/interceptors.go"
s = open(p).read()
for a, b in (("nackInterval = 30 * time.Millisecond", "nackInterval = 100 * time.Millisecond"), ("nackTries = 5", "nackTries = 10")):
    assert s.count(a) == 1, a
    s = s.replace(a, b)
open(p, "w").write(s)
PY
build still 3ff4de88359d9deedc32ec41568d255b47e88148
build nack 3ff4de88359d9deedc32ec41568d255b47e88148 nack.py
build today 04e465c935cdce13cd1a966f5f88fa2b3a06a0fa
build c1 93beb9bb
build c2 9ac63e98
build c3 be732b55
build c4 61be9745
ls -la "$here/bin"
