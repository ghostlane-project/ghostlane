#!/usr/bin/env bash
# The external module an iPhone or an Android release embeds, when it embeds one.
#
# The module is a closed component (GhostlaneExt.framework in the tunnel
# extension; the open side is iosApp/PacketTunnel/ExtModule.swift). The release
# job fetches GhostlaneExt.xcframework.zip at EXT_MODULE_REF from the repository
# named by the repo variable EXT_MODULE_REPO, with the deploy key in the secret
# EXT_MODULE_DEPLOY_KEY, and embeds it only when its SHA-256 is EXT_MODULE_SHA256;
# any other file fails the build (scripts/ext-module.sh fetch).
#
# Both empty: no release embeds a module, and the build is the one without it.
# The two move together, in one commit.
#
# Android has a pair of its own (EXT_MODULE_ANDROID_REF, EXT_MODULE_ANDROID_SHA256):
# android/glext-android.zip of the same repository, holding libglext.so for the
# three ABIs (scripts/ext-module.sh fetch --platform android). Empty, no Android
# build carries the module. The platforms are pinned independently.
#
# ai-generated: the whole file.

# The ref (a commit, preferably) of the module's repository.
EXT_MODULE_REF=module-11
# The SHA-256 of ios/GhostlaneExt.xcframework.zip at that ref, 64 hex characters.
EXT_MODULE_SHA256=f688316e4a129bba4cd9f2dc5e8fb632604a720e073381a54aa3ac166696c0fb

# The ref of the module's repository for Android; empty: no module in Android builds.
EXT_MODULE_ANDROID_REF=module-12
# The SHA-256 of android/glext-android.zip at that ref; empty with the ref.
EXT_MODULE_ANDROID_SHA256=0658091be9d7013392ea14e2b62337aee2da7801b67a9104fd8e9c7da78850b0

# The desktop apps, the Linux CLI and the router packages carry the module as a
# program, `ghostlane-ext` (`ghostlane-ext.exe` on Windows), beside the room
# program. desktop/ghostlane-ext-<target>.zip of the same repository, at the ref
# below, holds that one file for one Rust target
# (scripts/ext-module.sh fetch --platform desktop --target <target>). A target
# whose hash is empty carries no module, whatever the others say; the ref and
# the hashes move together, in one commit. All empty: no desktop, CLI or router
# build carries a module. The hash of target T is
# EXT_MODULE_DESKTOP_SHA256_<T upper-cased, - as _>.
EXT_MODULE_DESKTOP_REF=module-13
EXT_MODULE_DESKTOP_SHA256_X86_64_PC_WINDOWS_MSVC=ff6f6cd9e959a565ed4d0f682c1841692aa4d0760feed872d2e125c48f3515c5
EXT_MODULE_DESKTOP_SHA256_AARCH64_APPLE_DARWIN=8f617640ae0282929dbe7bbaec5242a1a5a9958f4fef711b1b64a9458d8da133
EXT_MODULE_DESKTOP_SHA256_X86_64_APPLE_DARWIN=e46ca65a862731751acc9f2a03566c74ec6f95e2be424176dce22a0ba25cb91a
EXT_MODULE_DESKTOP_SHA256_X86_64_UNKNOWN_LINUX_MUSL=9680eb55cb5bfd047f9ca2f06a371e9cae89cd0f922c1d4de282acecb958d98f
EXT_MODULE_DESKTOP_SHA256_AARCH64_UNKNOWN_LINUX_MUSL=a54864fb1fed0748421d3bd584323140777db03cd1e5976d3145a0b4f4ac0012
EXT_MODULE_DESKTOP_SHA256_ARMV7_UNKNOWN_LINUX_MUSLEABIHF=94f520c8cdfb40dc45a6557f374231aeba969dac9f8400dd0ad13b62ff09b7e4
EXT_MODULE_DESKTOP_SHA256_MIPSEL_UNKNOWN_LINUX_MUSL=06f17e2fcbd5d3b4457678974e8ec96407766f3699a1c0b3a448ed0a40242128
