#!/usr/bin/env bash
# build-arch.sh <amd64|arm64|arm7>: builds ghostlane for one architecture as a
# static musl program and stages it under dist/linux-<arch>/ with what it
# starts beside it:
#
#   ghostlane          this crate, built here
#   ghostlane-engine   the Core build's program at the pin
#   ghostlane-ext      the external module's program, only when EXT_MODULE_DIR
#                      holds one for this target
#
# The engine is not built here: the Core build makes it (core-build.yml's Linux
# job, scripts/build-ghostlane-core-host.sh) and the release job restores or
# makes it first. CORE_OUT is where it is written (bin/<target>/ghostlane-engine),
# out/linux of the repository by default.
#
# The C of ring (under rustls) is built with the cross compiler of
# scripts/build-hev-linux.sh --toolchain, as the core's own build does, unless
# CC_<target> is already set. VERSION and CRYPT_KEY_V1 reach the program as
# GHOSTLANE_VERSION and GHOSTLANE_CRYPT_KEY_V1 at build time.
set -euo pipefail

arch="${1:?usage: build-arch.sh <amd64|arm64|arm7>}"
cli="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
root="$(cd "$cli/.." && pwd)"
case "$arch" in
  amd64) target=x86_64-unknown-linux-musl ;;
  arm64) target=aarch64-unknown-linux-musl ;;
  arm7) target=armv7-unknown-linux-musleabihf ;;
  *) echo "build-arch.sh: no architecture $arch" >&2; exit 2 ;;
esac
core_out="${CORE_OUT:-$root/out/linux}"
engine="$core_out/bin/$target/ghostlane-engine"
[ -s "$engine" ] || { echo "build-arch.sh: no ghostlane-engine for $target at $engine (the Core build makes it)" >&2; exit 1; }

low="${target//-/_}"
cc_var="CC_${low}"
if [ -z "${!cc_var:-}" ]; then
  env_file="$(mktemp)"
  bash "$root/scripts/build-hev-linux.sh" --toolchain \
    "${GHOSTLANE_MUSL_TOOLCHAIN_DIR:-${TMPDIR:-/tmp}/ghostlane-musl-toolchain}" "$target" > "$env_file"
  while IFS= read -r line; do
    [ -z "$line" ] || export "${line?}"
  done < "$env_file"
  rm -f "$env_file"
fi

export GHOSTLANE_VERSION="${VERSION:-dev}"
export GHOSTLANE_CRYPT_KEY_V1="${CRYPT_KEY_V1:-}"
( cd "$cli" && "$root/scripts/rustup-again.sh" target add "$target" && cargo build --locked --release --target "$target" )

out="$cli/dist/linux-$arch"
mkdir -p "$out"
install -m 0755 "$cli/target/$target/release/ghostlane" "$out/ghostlane"
install -m 0755 "$engine" "$out/ghostlane-engine"
rm -f "$out/ghostlane-hev"
# The external module's program (EXT_MODULE_DIR/<target>/ghostlane-ext), staged by
# scripts/ext-module.sh fetch in a signed run that pins it; beside the engine.
rm -f "$out/ghostlane-ext"
if [ -n "${EXT_MODULE_DIR:-}" ] && [ -f "$EXT_MODULE_DIR/$target/ghostlane-ext" ]; then
  install -m 0755 "$EXT_MODULE_DIR/$target/ghostlane-ext" "$out/ghostlane-ext"
fi

# the pin the engine says is the pin this build was asked for, where it can be run here
if [ -n "${GHOSTLANE_CORE_COMMIT:-}" ] && [ "$arch" = amd64 ] && [ "$(uname -m)" = x86_64 ]; then
  said="$("$out/ghostlane-engine" version | sed -n 's/.*"pin":"\([0-9a-f]*\)".*/\1/p' | head -n 1)"
  [ "$said" = "$GHOSTLANE_CORE_COMMIT" ] || { echo "build-arch.sh: the engine says pin '$said', not $GHOSTLANE_CORE_COMMIT" >&2; exit 1; }
fi
echo "== $arch ($target): $(ls -l "$out" | tail -n +2 | awk '{print $5, $9}' | tr '\n' ' ')"
