#!/usr/bin/env bash
# What rust-core-checkout.sh refuses, offline: the tree checks (--check-tree)
# on stand-in trees, the commits it will not take, and the directories it will
# not replace. No network: every case here is refused before the fetch.
# Needs bash, awk, sed, grep, git; Linux or macOS; under a second.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
script="${root}/scripts/rust-core-checkout.sh"
work="$(mktemp -d)"
trap 'rm -rf "${work}"' EXIT
# The toolchain the pin file names, as the checkout reads it.
toolchain="$(bash "${root}/scripts/ghostlane-core-resolve.sh" | sed -n 's/^GHOSTLANE_CORE_TOOLCHAIN=//p')"

failures=0
pass() { echo "ok   $1"; }
fail() { echo "FAIL $1"; failures=$((failures + 1)); }
said() { grep -qF -- "$1" "${work}/out"; }

ours="https://github.com/ghostlane-project/shaped-rustls"
theirs="https://github.com/another-owner/shaped-rustls"
# A stand-in revision, made here: a 40-hex value written in a script under
# scripts/ that names the core is a second copy of a pin (scripts/p6-tests/pin.sh).
rev="$(printf 'd%.0s' {1..40})"

# tree <dir> <channel> <rustls repo in Cargo.toml> <rustls repo in Cargo.lock> [extra lock source]
# The TLS package has a name of its own; `named=rustls tree ...` makes the older
# shape, in which our fork stands in for the crate rustls itself.
tree() {
    local dir="$1" named="${named:-shaped-rustls}" dependency
    if [ "${named}" = rustls ]; then dependency='version = "0.23"'
    else dependency="package = \"${named}\", version = \"0.23.4600\""; fi
    rm -rf "${dir}"
    mkdir -p "${dir}"
    printf '[toolchain]\nchannel = "%s"\nprofile = "minimal"\n' "$2" > "${dir}/rust-toolchain.toml"
    cat > "${dir}/Cargo.toml" <<EOF
[workspace]
members = ["crates/xray-ffi"]

[workspace.dependencies]
rustls = { ${dependency}, default-features = false }

[patch.crates-io]
quinn = { path = "vendor/quinn" }
${named} = { git = "$3", rev = "${rev}" }

[profile.release]
lto = "thin"
EOF
    cat > "${dir}/Cargo.lock" <<EOF
version = 4

[[package]]
name = "quinn"
version = "0.11.9"

[[package]]
name = "${named}"
version = "0.23.4600"
source = "git+$4?rev=${rev}#${rev}"
dependencies = [
 "ring",
]

[[package]]
name = "rustls-pki-types"
version = "1.12.0"
source = "registry+https://github.com/rust-lang/crates.io-index"
checksum = "0000000000000000000000000000000000000000000000000000000000000000"
EOF
    if [ -n "${5:-}" ]; then
        printf '\n[[package]]\nname = "other"\nversion = "0.1.0"\nsource = "%s"\n' "$5" >> "${dir}/Cargo.lock"
    fi
}
check() { bash "${script}" --check-tree "$1" > "${work}/out" 2>&1; }

# 1. The pin's shape: rustls from our fork in both files.
tree "${work}/t1" "${toolchain}" "${ours}" "${ours}"
if check "${work}/t1"; then pass "a tree taking rustls from ghostlane-project/shaped-rustls passes"
else fail "a tree taking rustls from ghostlane-project/shaped-rustls passes"; cat "${work}/out"; fi
named=rustls tree "${work}/t1b" "${toolchain}" "${ours}" "${ours}"
if check "${work}/t1b"; then pass "a tree of before the fork's own name passes"
else fail "a tree of before the fork's own name passes"; cat "${work}/out"; fi

# 2. Upstream's shape: rustls from another owner's repository.
tree "${work}/t2" "${toolchain}" "${theirs}" "${theirs}"
if ! check "${work}/t2" && said "does not take rustls from ${ours}"; then
    pass "a tree taking rustls from another owner's shaped-rustls is refused"
else fail "a tree taking rustls from another owner's shaped-rustls is refused"; cat "${work}/out"; fi

# 3. Cargo.toml moved, Cargo.lock not.
tree "${work}/t3" "${toolchain}" "${ours}" "${theirs}"
if ! check "${work}/t3" && said "Cargo.lock" && said "not ${ours}"; then
    pass "a Cargo.lock still recording the upstream rustls is refused"
else fail "a Cargo.lock still recording the upstream rustls is refused"; cat "${work}/out"; fi

# 3b. The fork has a published copy on crates.io: without our patch line cargo
#     takes that one, and a dependency may bring the plain rustls beside ours.
tree "${work}/t3b" "${toolchain}" "${ours}" "${ours}"
sed -i.bak '/^shaped-rustls = /d' "${work}/t3b/Cargo.toml"
if ! check "${work}/t3b" && said "says 'nothing'"; then pass "the published shaped-rustls is refused"
else fail "the published shaped-rustls is refused"; cat "${work}/out"; fi
tree "${work}/t3c" "${toolchain}" "${ours}" "${ours}"
sed -i.bak 's|^source = "git+.*|source = "registry+https://github.com/rust-lang/crates.io-index"|' "${work}/t3c/Cargo.lock"
if ! check "${work}/t3c" && said "Cargo.lock" && said "not ${ours}"; then
    pass "a Cargo.lock recording the published shaped-rustls is refused"
else fail "a Cargo.lock recording the published shaped-rustls is refused"; cat "${work}/out"; fi
tree "${work}/t3d" "${toolchain}" "${ours}" "${ours}"
printf '\n[[package]]\nname = "rustls"\nversion = "0.23.46"\n' >> "${work}/t3d/Cargo.lock"
if ! check "${work}/t3d" && said "a second rustls"; then pass "a second rustls beside ours is refused"
else fail "a second rustls beside ours is refused"; cat "${work}/out"; fi

# 4. A repository merely named like ours (a prefix) is not ours.
tree "${work}/t4" "${toolchain}" "${ours}-mirror" "${ours}-mirror"
if ! check "${work}/t4"; then pass "a repository whose name only starts like ours is refused"
else fail "a repository whose name only starts like ours is refused"; cat "${work}/out"; fi

# 5. Another git source anywhere in the lock file.
tree "${work}/t5" "${toolchain}" "${ours}" "${ours}" "git+https://github.com/someone/other?rev=1#1"
if ! check "${work}/t5" && said "git sources outside ghostlane-project"; then
    pass "a git source outside ghostlane-project is refused"
else fail "a git source outside ghostlane-project is refused"; cat "${work}/out"; fi

# 6. Another toolchain.
tree "${work}/t6" "1.95.0" "${ours}" "${ours}"
if ! check "${work}/t6" && said "asks for '1.95.0'"; then pass "another toolchain channel is refused"
else fail "another toolchain channel is refused"; cat "${work}/out"; fi

# 7. Commits it will not take, before any fetch: the resolver's rule.
for commit in abc123 "$(printf 'A%.0s' {1..40})" "$(printf 'e%.0s' {1..41})"; do
    if ! bash "${script}" "${work}/never" "${commit}" > "${work}/out" 2>&1 && said "40 lowercase hex" \
        && [ ! -e "${work}/never" ]; then
        pass "refuses the commit '${commit:0:12}...' before touching the directory"
    else fail "refuses the commit '${commit:0:12}...' before touching the directory"; cat "${work}/out"; fi
done

# 8. Directories it must never replace; each refused before any fetch, and a
#    directory of something else keeps its contents.
mkdir -p "${work}/home/.config" "${work}/other"
echo keep > "${work}/other/file"
git -C "${work}/other" init --quiet
git -C "${work}/other" remote add origin https://github.com/someone/else.git
if ! bash "${script}" "" > "${work}/out" 2>&1 && said "usage:"; then pass "refuses an empty directory name"
else fail "refuses an empty directory name"; cat "${work}/out"; fi
for dir in / . .. "${work}/home" "${work}/other" "${work}/other/file"; do
    if ! HOME="${work}/home" bash "${script}" "${dir}" > "${work}/out" 2>&1 \
        && said "will not replace" && [ "$(cat "${work}/other/file")" = keep ]; then
        pass "refuses to replace '${dir}'"
    else fail "refuses to replace '${dir}'"; cat "${work}/out"; fi
done

if [ "${failures}" -ne 0 ]; then
    echo "${failures} case(s) failed"
    exit 1
fi
echo "all cases passed"
