#!/usr/bin/env bash
# The one version HevSocks5Tunnel.xcframework is built from, in one place.
#
# hev-socks5-tunnel (MIT, C, lwIP) is the tun2socks the tunnel extension puts
# in front of Xray and olcRTC on iOS, in place of sing-box's gVisor stack. It
# is pinned by commit rather than by release because the framework build
# clones the repository with its four submodules; a tag would name the same
# tree, a commit cannot move.
#
# Same discipline as cores-pins.sh: the workflow keeps a copy of these in
# `env:` because a job-level cache key cannot be computed from a sourced shell
# file, and checks the copy against this one.

# heiher/hev-socks5-tunnel main as of 2026-09-06 ("Build: Add android aar build
# with default JNI contract (#329)"), the head when this integration was
# written. Library API: hev_socks5_tunnel_main_from_str (since 2.6.7),
# hev_socks5_tunnel_quit, hev_socks5_tunnel_stats.
HEV_COMMIT="${HEV_COMMIT:-941c758101385d145c66210ac88991daaf27d4b6}"

# Bumped when the framework changes while the commit does not: another patch in
# scripts/hev-patches-ios (0001 and 0002 came with 2), a slice added or removed,
# different minimum OS versions.
HEV_BUILD="${HEV_BUILD:-2}"

# What the patches were at that build, by `cat scripts/hev-patches-ios/*.patch |
# sha256sum`. A patch changed under the same build number would be in the tree
# and not in the library the app takes: scripts/p6-tests/fetch-hev-ios.sh
# compares the two.
HEV_PATCHES_SHA256=a0e9b813f94bb24c4e8afe0f3c278dac2b3da8e98ea8b8649cfb6c5c858bfde7

# The tag the workflow publishes to and fetch-hev-ios.sh downloads from. The
# short commit keeps it readable; the build number keeps it distinct.
HEV_TAG="hev-socks5-tunnel-${HEV_COMMIT:0:12}-b${HEV_BUILD}"
