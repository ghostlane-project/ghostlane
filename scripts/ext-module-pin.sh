#!/usr/bin/env bash
# The external module an iPhone release embeds, when it embeds one.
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
# ai-generated: the whole file.

# The ref (a commit, preferably) of the module's repository.
EXT_MODULE_REF=module-ios-s0-10-stage0
# The SHA-256 of ios/GhostlaneExt.xcframework.zip at that ref, 64 hex characters.
EXT_MODULE_SHA256=12af9af7c863854779a32ed04960cf54cb0f606ac719df9d775c486514c1ddd6
