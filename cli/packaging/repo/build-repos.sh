#!/bin/sh
# build-repos.sh <dist dir> <repo dir> <private key (armored)> <version>
#
# Builds (or updates in place) the apt and dnf repositories the release
# publishes to GitHub Pages: <repo>/apt (reprepro: distribution stable,
# component main, amd64 arm64 armhf) and <repo>/rpm (createrepo_c; packages
# signed with rpmsign), both under one GPG key. The public
# key and the two sources snippets go to the repo root. Runs natively where
# reprepro and createrepo_c exist (the release runner), else in containers
# (debian:bookworm, rockylinux:9) with the same code, re-invoking itself with
# --inner; REPOS_IN_CONTAINERS=1 builds in the containers whatever this machine
# has (the PR check proves that path: a release takes it when its runner's
# package archive does not answer). reprepro (5.3 everywhere) serves the newest version of a package,
# so the apt repository is rebuilt from scratch each time (no database to
# carry, no orphaned pool files); the rpm repository keeps the newest
# RPM_VERSIONS_KEPT versions (packages are ~25 MB each and GitHub Pages is
# 1 GB in all); older packages are on the release page.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
RPM_VERSIONS_KEPT="${RPM_VERSIONS_KEPT:-2}"

usage() { echo "usage: $0 <dist> <repo> <private-key.asc> <version>" >&2; exit 2; }

setup_gpg() { # a private GNUPGHOME with the key; sets fpr (no subshell: the export must stick)
  GNUPGHOME=$(mktemp -d)
  export GNUPGHOME
  # the imported private key leaves with the process, whatever happens
  trap 'gpgconf --kill all >/dev/null 2>&1 || true; rm -rf "$GNUPGHOME"' EXIT INT TERM
  chmod 700 "$GNUPGHOME"
  gpg --batch --quiet --import "$KEY" 2>/dev/null
  fpr=$(gpg --batch --list-secret-keys --with-colons | awk -F: '/^fpr/{print $10; exit}')
  [ -n "$fpr" ] || { echo "no secret key in $KEY" >&2; exit 1; }
}

inner_apt() {
  setup_gpg
  rm -rf "$REPO/apt"
  mkdir -p "$REPO/apt/conf"
  cat > "$REPO/apt/conf/distributions" <<DIST
Origin: Ghostlane
Label: Ghostlane CLI
Codename: stable
Architectures: amd64 arm64 armhf
Components: main
Description: Ghostlane CLI for Linux
SignWith: $fpr
ValidFor: 90d
DIST
  for deb in "$DIST"/ghostlane-cli-"$VERSION"-linux-*.deb; do
    [ -f "$deb" ] || { echo "no deb for $VERSION in $DIST" >&2; exit 1; }
    reprepro -b "$REPO/apt" --ignore=undefinedtarget includedeb stable "$deb"
  done
  reprepro -b "$REPO/apt" export stable
  reprepro -b "$REPO/apt" list stable
  rm -rf "$REPO/apt/db" "$REPO/apt/conf" # the published tree is dists/ and pool/ only
}

inner_rpm() {
  setup_gpg
  export GPG_TTY=""
  HOME="$GNUPGHOME/home"; mkdir -p "$HOME" # rpm's macros, nowhere near the caller's
  mkdir -p "$REPO/rpm"
  cat > "$HOME/.rpmmacros" <<MACROS
%_signature gpg
%_gpg_name $fpr
%_gpg_path $GNUPGHOME
%__gpg $(command -v gpg)
MACROS
  # the public half goes into a private rpm keyring (no root needed) so every
  # signature is verified here before it is published
  gpg --batch --armor --export "$fpr" > "$GNUPGHOME/pub.asc"
  rpm --dbpath "$GNUPGHOME/rpmdb" --import "$GNUPGHOME/pub.asc"
  for rpm in "$DIST"/ghostlane-cli-"$VERSION"-linux-*.rpm; do
    [ -f "$rpm" ] || { echo "no rpm for $VERSION in $DIST" >&2; exit 1; }
    cp -f "$rpm" "$REPO/rpm/"
    rpmsign --addsign "$REPO/rpm/$(basename "$rpm")" >/dev/null 2>&1
    rpm --dbpath "$GNUPGHOME/rpmdb" -K "$REPO/rpm/$(basename "$rpm")" | grep -qi 'signatures OK' || { rpm --dbpath "$GNUPGHOME/rpmdb" -Kv "$REPO/rpm/$(basename "$rpm")"; exit 1; }
  done
  prune_rpms
  createrepo_c --update --quiet "$REPO/rpm"
  rm -f "$REPO/rpm/repodata/repomd.xml.asc"
  gpg --batch --detach-sign --armor "$REPO/rpm/repodata/repomd.xml"
  ls "$REPO/rpm"
}

# prune_rpms keeps the newest RPM_VERSIONS_KEPT versions (by version sort).
prune_rpms() {
  ls "$REPO/rpm"/ghostlane-cli-*-linux-*.rpm 2>/dev/null | sed 's#.*/ghostlane-cli-##; s#-linux-.*##' | sort -uV > "$GNUPGHOME/versions"
  keep=$(tail -n "$RPM_VERSIONS_KEPT" "$GNUPGHOME/versions")
  while read -r v; do
    [ -n "$v" ] || continue
    case "
$keep
" in *"
$v
"*) ;; *) rm -f "$REPO/rpm"/ghostlane-cli-"$v"-linux-*.rpm; echo "pruned $v" ;; esac
  done < "$GNUPGHOME/versions"
}

if [ "${1:-}" = "--inner" ]; then
  shift; which="$1"; DIST="$2"; REPO="$3"; KEY="$4"; VERSION="$5"
  case "$which" in apt) inner_apt ;; rpm) inner_rpm ;; *) usage ;; esac
  exit 0
fi

[ $# -eq 4 ] || usage
DIST=$(cd "$1" && pwd); REPO="$2"; KEY=$(cd "$(dirname "$3")" && pwd)/$(basename "$3"); VERSION="$4"
mkdir -p "$REPO"; REPO=$(cd "$REPO" && pwd)

# The images by digest: the key is mounted into what was looked at, not into
# whatever a tag names that day.
DEBIAN_IMAGE=debian:bookworm@sha256:b67460dbc208490b4a9bc304fbf64bdbba683ac535343686e2fe5639eeffd9e6
ROCKY_IMAGE=rockylinux:9@sha256:03303863808e9cd79f0c58c833db3e5f9cde9f2abe16804a267b05dc54af86e4
ALPINE_IMAGE=alpine:3.20@sha256:d9e853e87e55526f6b2917df91a2115c36dd7c696a35be12163d44e6e2a4b6bc

run_in() { # <image> <packages> <which>
  # Two containers. The first installs the tools and sees no key. The second
  # has the key and no network.
  # The tools' set-up is quiet when it works and shown when it does not.
  tools="ghostlane-repo-tools-$3-$$"
  docker run --name "$tools" "$1" \
    sh -c "{ $2; } >/tmp/setup.log 2>&1 || { cat /tmp/setup.log >&2; echo 'build-repos.sh: the tools did not install in $1' >&2; exit 1; }"
  docker commit "$tools" "$tools" >/dev/null
  docker rm "$tools" >/dev/null
  docker run --rm --network none -v "$DIST:/dist:ro" -v "$REPO:/repo" -v "$KEY:/key.asc:ro" -v "$here/build-repos.sh:/build-repos.sh:ro" "$tools" \
    sh /build-repos.sh --inner "$3" /dist /repo /key.asc "$VERSION"
  docker rmi "$tools" >/dev/null
}
if [ -z "${REPOS_IN_CONTAINERS:-}" ] && command -v reprepro >/dev/null 2>&1; then
  sh "$0" --inner apt "$DIST" "$REPO" "$KEY" "$VERSION"
else
  run_in "$DEBIAN_IMAGE" "apt-get update && apt-get install -y --no-install-recommends reprepro gnupg" apt
fi
if [ -z "${REPOS_IN_CONTAINERS:-}" ] && command -v createrepo_c >/dev/null 2>&1 && command -v rpmsign >/dev/null 2>&1; then
  sh "$0" --inner rpm "$DIST" "$REPO" "$KEY" "$VERSION"
else
  run_in "$ROCKY_IMAGE" "dnf install -y createrepo_c rpm-sign gnupg2" rpm
fi
# the public key and the sources snippets at the root; a tiny index
cp -f "$here/ghostlane-repo.gpg.asc" "$REPO/ghostlane-repo.gpg.asc"
cp -f "$here/sources/ghostlane.list" "$REPO/ghostlane.list"
cp -f "$here/sources/ghostlane.repo" "$REPO/ghostlane.repo"
cp -f "$here/index.html" "$REPO/index.html"
touch "$REPO/.nojekyll"
# the containers wrote as root; the caller owns the result
if [ "$(id -u)" != 0 ] && command -v docker >/dev/null 2>&1; then
  docker run --rm -v "$REPO:/repo" "$ALPINE_IMAGE" chown -R "$(id -u):$(id -g)" /repo >/dev/null 2>&1 || true
fi
echo "repositories in $REPO: apt (stable/main) and rpm, signed by the key in ghostlane-repo.gpg.asc"
