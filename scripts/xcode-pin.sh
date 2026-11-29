#!/usr/bin/env bash
# The Xcode every job that builds something for Apple uses, named once.
# Sourced by .github/actions/select-xcode (which selects it), by
# scripts/check-ios-sdk.sh (the lowest SDK an IPA may be built with) and held
# in agreement with the workflows by scripts/p6-tests/xcode-27.sh.
#
#   XCODE_VERSION  the Xcode the jobs select, exactly.
#   XCODE_RUNNER   the hosted image that carries it. Not macos-latest, not
#                  macos-15: only this image has Xcode 27 (actions/runner-images,
#                  images/macos/xcode-27-arm64-Readme.md). A job's `runs-on`
#                  cannot read this file, so it names the label itself and the
#                  test holds it to this line.
#   XCODE_MIN_IOS_SDK  App Store Connect (ITMS-90725) takes uploads from April
#                  2027 only when built with the iOS 27 SDK.
# The cache keys of what an Xcode builds (core-build-apple, core-build-hev-macos,
# ghostlane-core-ios) carry hashFiles of this file, so a library built with
# another Xcode is never restored under the new one.
XCODE_VERSION=27.2
XCODE_RUNNER=xcode-27
XCODE_MIN_IOS_SDK=27
