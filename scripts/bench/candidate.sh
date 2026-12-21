#!/usr/bin/env bash
# candidate.sh keys | build | assemble
#
# The candidate client: the Linux CLI of CAND_REF (checked out under cand-src),
# built as the release builds it (release.yml, build-cli): the Core build's engine
# at the pin and hev through cli/packaging/make-core.sh, then the CLI program
# through cli/packaging/build-arch.sh. Nothing is signed and no secret is read.
# The engine in the package is the stripped copy the release's build makes, with
# no profile setting changed; the symbolized engine (the same build before its
# strip) and a symbolized program are kept apart for perf only.
set -euo pipefail
cd "${GITHUB_WORKSPACE:-$PWD}"
src=cand-src
out=cand-pkg
target=x86_64-unknown-linux-musl
case "${1:-}" in
  keys)
    commit="$(git -C "$src" rev-parse HEAD)"
    bash "$src/scripts/ghostlane-core-resolve.sh" "${CANDIDATE_CORE_COMMIT:-}" > "$RUNNER_TEMP/core.env"
    . "$RUNNER_TEMP/core.env"
    {
      echo "CANDIDATE_COMMIT=$commit"
      echo "CANDIDATE_CORE=$GHOSTLANE_CORE_COMMIT"
      echo "KEY_PKG=bench-candidate-$commit-$GHOSTLANE_CORE_COMMIT-v2"
      echo "KEY_X86=core-build-$target-$GHOSTLANE_CORE_COMMIT-rust-$GHOSTLANE_CORE_TOOLCHAIN-$SCRIPTS_HASH"
      echo "KEY_HEV=core-build-hev-linux-$(git -C "$src" rev-parse HEAD:androidApp/src/main/jni/hev-socks5-tunnel)-$HEV_SCRIPT_HASH"
    } | tee -a "$GITHUB_ENV"
    ;;
  build)
    sudo apt-get update -q || echo "apt-get update reported errors (a source that could not be fetched); going on with the package lists that were"
    sudo apt-get install -y -q --no-install-recommends cmake clang lld llvm libclang-dev qemu-user-static
    [ -z "${CANDIDATE_CORE_COMMIT:-}" ] || export GHOSTLANE_CORE_PIN_OVERRIDE="$CANDIDATE_CORE_COMMIT"
    export CORE_OUT="$PWD/$src/out/linux" HEV_OUT="$PWD/$src/out/hev-linux"
    export GHOSTLANE_CORE_SRC="$RUNNER_TEMP/core-src" GHOSTLANE_MUSL_TOOLCHAIN_DIR="$RUNNER_TEMP/musl"
    (cd "$src" && bash cli/packaging/make-core.sh "$target")
    (cd "$src/cli" && VERSION=bench bash packaging/build-arch.sh amd64)
    # the program the timed rows run: the release's own build, stripped as the release strips it
    rm -rf "$src/cli/dist-timed"
    cp -a "$src/cli/dist/linux-amd64" "$src/cli/dist-timed"
    # the same program linked with its symbols, for perf only (the engine's symbols are already kept by the Core build)
    (cd "$src/cli" && CARGO_PROFILE_RELEASE_STRIP=false VERSION=bench bash packaging/build-arch.sh amd64)
    cp "$src/cli/target/$target/release/ghostlane" "$src/ghostlane-symbols"
    ;;
  assemble)
    rm -rf "$out"
    mkdir -p "$out/pkg" "$out/symbols"
    cp -a "$src/cli/dist-timed/." "$out/pkg/"
    cp "$src/out/linux/symbols/$target/ghostlane-engine" "$out/symbols/ghostlane-engine"
    cp "$src/ghostlane-symbols" "$out/symbols/ghostlane"
    ls -l "$out/pkg" "$out/symbols"
    ;;
  *) echo "usage: candidate.sh keys|build|assemble" >&2; exit 2 ;;
esac
