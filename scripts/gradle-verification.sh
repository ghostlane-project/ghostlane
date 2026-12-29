#!/usr/bin/env bash
# gradle-verification.sh: writes gradle/verification-metadata.xml with what the
# builds of this system take from the repositories. Run by
# .github/workflows/gradle-verification.yml on each system; the parts are put
# together by gradle-verification.py.
#
# Gradle writes down every configuration it can resolve by itself. Some tools it
# asks for only while a task runs (the packers of the desktop app, Android's
# resource compiler, the shrinker), so those tasks run here too. A task may fail
# for want of a program of ours that no job built: what it took is written all
# the same, and a build that misses a sum later says which.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

# From nothing: a sum nobody takes any more must not stay.
rm -f gradle/verification-metadata.xml

run() {
  echo "::group::$*"
  ./gradlew --write-verification-metadata sha256 --no-configuration-cache --no-build-cache --continue "$@" || echo "::warning::$1 did not end well"
  echo "::endgroup::"
}

case "$(uname -s)" in
  Linux)
    # A core of nothing: the names it brings are not needed to resolve what goes with it.
    core="$PWD/build/no-core"
    mkdir -p "$core/jniLibs" "$core/kotlin"
    run help
    run :sharedUI:jvmTestClasses :sharedUI:compileKotlinIosArm64
    run :sharedUI:jvmTest --tests 'org.olcbox.app.vpn.HevTunnelConfigTest'
    run :androidApp:assembleGithubDebug :androidApp:assembleGithubDebugAndroidTest :androidApp:testGithubDebugUnitTest "-PghostlaneCoreDir=$core"
    run :androidApp:assembleGithubRelease :androidApp:bundlePlayRelease "-PghostlaneCoreDir=$core"
    run help -Polcbox.store=fdroid
    run :desktopApp:packageReleaseLinuxAppImage
    ;;
  Darwin)
    run help
    run :sharedUI:compileKotlinIosArm64 :sharedUI:compileKotlinMacosArm64 :sharedUI:jvmTestClasses
    run :sharedUI:linkDebugFrameworkIosSimulatorArm64
    run :desktopApp:packageReleaseDmg
    ;;
  *)
    run help
    run :sharedUI:jvmTestClasses
    run :desktopApp:createReleaseDistributable :desktopApp:packageReleaseExe :desktopApp:packageReleaseMsi
    ;;
esac

[ -s gradle/verification-metadata.xml ] || { echo "::error::Gradle wrote no gradle/verification-metadata.xml"; exit 1; }
python3 -I scripts/gradle-verification.py count gradle/verification-metadata.xml
