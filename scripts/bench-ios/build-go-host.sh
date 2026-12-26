#!/usr/bin/env bash
# build-go-host.sh <old-tree> <out-dir>: the Go cores of v1.0.472, as a program.
#
# <old-tree> is a checkout of the tag v1.0.472. The program (go-host/main.go)
# is built in a wrapper module made the way that tag's scripts/build-cores-ios.sh
# makes its own: the same pins (scripts/cores-pins.sh at the tag), the same
# patched sing-box (scripts/patched-singbox.sh) and patched Xray-core
# (scripts/patches/xray-core-h2-window.patch), olcrtc from our fork at the
# pinned revision, the same build tags and the same linker flags, over the same
# three packages (sing-box's libbox, libXray, olcrtc's mobile), imported blank
# as that script's cores.go imports them. The one difference is the last step:
# `go build` of a program for macOS arm64, where the tag ran `gomobile bind`
# over the packages for iOS. What the bind adds (the Objective-C glue) is not in
# this program, and the runtime and the engines are the same code.
#
# Prints the pins to <out-dir>/pins.txt and leaves <out-dir>/gohost.
set -euo pipefail

OLD="$(cd "${1:?usage: build-go-host.sh <old-tree> <out-dir>}" && pwd)"
mkdir -p "${2:?usage: build-go-host.sh <old-tree> <out-dir>}"
OUT="$(cd "$2" && pwd)"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# The tag's own pins.
# shellcheck source=/dev/null
. "$OLD/scripts/cores-pins.sh"
OLCRTC_MODULE="github.com/openlibrecommunity/olcrtc"
OLCRTC_FORK="github.com/ghostlane-project/olcrtc"
GOMOBILE_VERSION="v0.1.13"
TAGS="with_gvisor,with_quic,with_utls,with_clash_api,olcrtc_lean"

go_have="$(go env GOVERSION)"
case "$go_have" in
  "go${GO_VERSION%.*}."*) ;;
  *) echo "FAIL Go $go_have on the PATH, the tag pins $GO_VERSION" >&2; exit 1 ;;
esac

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/cores/cmd/gohost"
cd "$work/cores"

cat > go.mod << 'GOMOD'
module github.com/ghostlane-project/olcbox-cores

go 1.26.3
GOMOD
cat > cores.go << 'GOEOF'
// Package cores pulls every engine into one module, as the tag's does.
package cores

import (
	_ "github.com/sagernet/sing-box/experimental/libbox"
	_ "github.com/xtls/libxray"
	_ "github.com/openlibrecommunity/olcrtc/mobile"
)
GOEOF
cp "$HERE/go-host/main.go" cmd/gohost/main.go

export GOFLAGS=-mod=mod
go mod edit \
  -require="${OLCRTC_MODULE}@v0.0.0-00010101000000-000000000000" \
  -replace="${OLCRTC_MODULE}=${OLCRTC_FORK}@${OLCRTC_VERSION}"
go get "github.com/sagernet/sing-box@v${SINGBOX_VERSION}"
go get "github.com/xtls/libxray@${LIBXRAY_VERSION}"

# Xray-core from a patched copy of the module libXray pins.
xray_src="$work/xray-core"
xray_mod_dir="$(go list -m -f '{{.Dir}}' github.com/xtls/xray-core)"
cp -R "$xray_mod_dir" "$xray_src"
chmod -R u+w "$xray_src"
patch -p1 -d "$xray_src" --forward --silent < "$OLD/scripts/patches/xray-core-h2-window.patch"
grep -q "func newH2Transport" "$xray_src/transport/internet/splithttp/dialer.go"
go mod edit -replace "github.com/xtls/xray-core=$xray_src"

# sing-box from the pinned module with the Reality hello patch.
singbox_src="$work/sing-box"
bash "$OLD/scripts/patched-singbox.sh" "$singbox_src"
go mod edit -replace "github.com/sagernet/sing-box=$singbox_src"
cat > reality_patch.go << 'GOEOF'
//go:build with_utls

package cores

import sbtls "github.com/sagernet/sing-box/common/tls"

var _ = sbtls.RealityAnnouncedVersion
GOEOF
go get "github.com/sagernet/gomobile/bind@${GOMOBILE_VERSION}"

resolved="$(go list -m -f '{{if .Replace}}{{.Replace.Version}}{{else}}{{.Version}}{{end}}' "$OLCRTC_MODULE")"
[ "$resolved" = "$OLCRTC_VERSION" ] || { echo "FAIL olcrtc resolved to $resolved, the tag pins $OLCRTC_VERSION" >&2; exit 1; }

{
  echo "go $go_have"
  echo "tags $TAGS"
  go list -m github.com/sagernet/sing-box github.com/xtls/libxray github.com/xtls/xray-core "$OLCRTC_MODULE" github.com/sagernet/sing |
    sed -e 's|=> /.*/sing-box$|=> a copy of that module with the tag'"'"'s patch|' -e 's|=> /.*/xray-core$|=> a copy of that module with the tag'"'"'s patch|'
} > "$OUT/pins.txt"
cat "$OUT/pins.txt"

CGO_ENABLED=1 GOOS=darwin GOARCH=arm64 go build -tags "$TAGS" -ldflags "-s -w" -o "$OUT/gohost" ./cmd/gohost
ls -l "$OUT/gohost"
