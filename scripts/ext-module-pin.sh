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
EXT_MODULE_REF=module-ios-s0-11-stage0
# The SHA-256 of ios/GhostlaneExt.xcframework.zip at that ref, 64 hex characters.
EXT_MODULE_SHA256=f688316e4a129bba4cd9f2dc5e8fb632604a720e073381a54aa3ac166696c0fb

# The ref of the module's repository for Android; empty: no module in Android builds.
EXT_MODULE_ANDROID_REF=module-12
# The SHA-256 of android/glext-android.zip at that ref; empty with the ref.
EXT_MODULE_ANDROID_SHA256=0658091be9d7013392ea14e2b62337aee2da7801b67a9104fd8e9c7da78850b0
