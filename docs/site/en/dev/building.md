# Building from source

What each system runs, what a build needs, how to get one that connects, and where the files land.

Everything below is for building the app yourself; the [downloads](../../../../README.MD#download) need none of it.

## Platform Matrix

| Platform and modes | What carries the packets | Engine |
| --- | --- | --- |
| Android: TUN, proxy | `VpnService`; the core reads the tun itself for a server's line, `hev-socks5-tunnel` for a room and the external module | `ghostlane-core`, one Rust library in the app: its core runs every kind of line, its olcRTC client the rooms |
| iOS: System VPN | the core reads the packet tunnel itself for a server's line; `hev-socks5-tunnel` in front of a room and of the external module | `ghostlane-core`, one Rust library inside the extension |
| macOS: TUN, proxy | root daemon via `SMAppService` that makes the `utun` the engine's core serves (hev for a line of the external module); OS proxy settings and a PAC otherwise | `ghostlane-engine`, a child of the app, and of the daemon with the kill switch on |
| Windows: TUN, proxy | Wintun, served by the engine's core (hev for a line of the external module), the line leaving by the interface the machine leaves by; the tunnel answers every name itself and the firewall refuses port 53 beside it; OS proxy settings otherwise | `ghostlane-engine`, a child of the app; a second run of it keeps the adapter while the tunnel stands |
| Linux: TUN | an interface the engine's core serves (hev for a line of the external module and for a room with no core in front of it) + policy routes; an optional kill switch on a dummy device | `ghostlane-engine`, a child of the app |
| Linux CLI | an interface the engine's core serves + policy routes, or a local proxy | `ghostlane-engine`, a child of the CLI |

On Windows the system-wide tunnel asks for UAC elevation when it starts and uses the bundled
Wintun. On Linux it asks for the password through `pkexec` and needs `iproute2` and
`/dev/net/tun`; a server other than an olcRTC room needs Linux 5.7 or later, and the kill switch
needs the kernel's `dummy` device.

No package carries a Go program; `scripts/check-no-go.sh` reads every package for one. The
Rust core is built at the commit in `scripts/ghostlane-core-pin.sh`
([how the pin works](../../../dev/rust-core.md)). On iPhone the packet tunnel gets about 50 MB, so it
links one engine library and `hev-socks5-tunnel`, nothing else.

## What you need

| For | Needs |
| --- | --- |
| everything | git, JDK 21 (CI uses the build `scripts/jdk-pin.sh` names); the Android level of the code is 17 |
| the core, everywhere | `rustup`, `cmake`, a C and C++ compiler, libclang |
| Android | SDK 37, NDK 28.2.13676358, `ANDROID_HOME` set |
| iPhone and macOS | a Mac with the Xcode `scripts/xcode-pin.sh` names |
| Linux | on top of the core's needs: `clang lld llvm libclang-dev`; the core's script makes its own musl toolchain |
| Windows | an MSVC environment (a Developer prompt), clang, GNU make 4.4, git, python3, curl, `sha256sum` (Git for Windows has it); WiX for the installers |

## A build that connects

A plain Gradle build has no engine and connects nothing. Build the core first. All commands
run from the repository root.

### Android

```bash
export ANDROID_NDK_VERSION=28.2.13676358
bash scripts/build-ghostlane-core-android.sh "$PWD/out/core"
./gradlew :androidApp:installGithubDebug -PghostlaneCoreDir="$PWD/out/core"
```

### macOS, Linux and Windows

1. Build `ghostlane-engine` for your computer:

   | System | Command |
   | --- | --- |
   | Mac, Apple chip | `bash scripts/build-ghostlane-core-host.sh out/core aarch64-apple-darwin` |
   | Mac, Intel | `bash scripts/build-ghostlane-core-host.sh out/core x86_64-apple-darwin` |
   | Linux x86_64 | `bash scripts/build-ghostlane-core-host.sh out/core x86_64-unknown-linux-musl` |
   | Windows | `bash scripts/build-ghostlane-core-host.sh out/core x86_64-pc-windows-msvc` |

2. Copy `out/core/bin/<target>/ghostlane-engine` (`.exe` on Windows) into
   `desktopApp/src/main/resources/native/` (do not commit it). For a run from Gradle you may set
   `GHOSTLANE_ENGINE_BINARY` to the file instead.
3. `./gradlew :desktopApp:run`, or package (below).

On Windows the Gradle build makes `hev.exe` and fetches Wintun itself
(`scripts/build-hev-windows.sh`), so run it from the Developer prompt. `GHOSTLANE_HEV_DIR`
names a folder that already holds both.

On a Mac the package needs hev as well. Build it before you package:

```bash
bash scripts/build-hev-macos.sh androidApp/src/main/jni/hev-socks5-tunnel out/hev-macos
```

The tunnel's daemon works only in an app signed with a team identity and notarised. A local
build is signed ad hoc, so use proxy mode there ([the daemon](../../../dev/macos-tunnel-daemon.md)).

### iPhone

```bash
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -sdk iphonesimulator -configuration Debug build
```

The build compiles the core at the pin (`scripts/build-ghostlane-core-ios.sh`) and fetches
`HevSocks5Tunnel.xcframework` from this repository's release tags. A real device needs your
own signing team.

### Linux command

`make -C cli build test lint`; the engine is built as above. The packages are described in
[cli.md](console.md).

## Commands

| Task | Command |
| --- | --- |
| Android debug APK, no engine | `./gradlew :androidApp:assembleDebug` |
| Desktop app with hot reload | `./gradlew :desktopApp:hotRun --auto` |
| Desktop native assets | `./gradlew :desktopApp:buildDesktopNativeAssets` |
| Package for this computer | `./gradlew :desktopApp:packageReleaseDistributionForCurrentOS` |
| Tests of the shared code | `./gradlew :sharedUI:jvmTest` |
| The main checks of a pull request | `./gradlew :sharedUI:jvmTest :desktopApp:compileKotlin :androidApp:assembleDebug` |
| Stop and start the Android tun's native code in one process (Linux) | `scripts/test-android-hev-restart.sh` |

## Build Outputs

| Target | Command | Output |
| --- | --- | --- |
| Android debug | `./gradlew :androidApp:assembleDebug` | `androidApp/build/outputs/apk/github/debug/androidApp-github-debug.apk` |
| Android release | `./gradlew :androidApp:assembleGithubRelease` | `androidApp/build/outputs/apk/github/release/androidApp-github-release.apk` |
| Android App Bundle for Play | `./gradlew :androidApp:bundlePlayRelease` | `androidApp/build/outputs/bundle/playRelease/androidApp-play-release.aab` |
| iOS simulator | `xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -sdk iphonesimulator -configuration Debug build` | Xcode DerivedData app product |
| macOS DMG | `./gradlew :desktopApp:packageReleaseDmg` | `desktopApp/build/compose/binaries/main-release/dmg/Ghostlane-<version>.dmg` |
| Windows EXE | `.\gradlew.bat :desktopApp:packageReleaseExe` | `desktopApp\build\compose\binaries\main-release\exe\Ghostlane-<version>.exe` |
| Windows MSI | `.\gradlew.bat :desktopApp:packageReleaseMsi` | `desktopApp\build\compose\binaries\main-release\msi\Ghostlane-<version>.msi` |
| Windows portable zip | `.\gradlew.bat :desktopApp:packageReleasePortableZip` | `desktopApp\build\compose\binaries\main-release\portable\Ghostlane-<version>-windows-amd64-portable.zip` |
| Linux AppImage | `./gradlew :desktopApp:packageReleaseLinuxAppImage` (needs `appimagetool`; `release.yml` pins it and the static runtime) | `desktopApp/build/compose/binaries/main-release/appimage/Ghostlane-<version>-amd64.AppImage` |

## Native assets

`buildDesktopNativeAssets` writes into `desktopApp/build/generated/desktopNativeResources/`
and checks the set the computer needs: the macOS tunnel bridge `native/libolcboxtunneld.dylib`,
`native/hev.exe` and `native/wintun.dll` on Windows, `native/hev-socks5-tunnel-linux-<arch>` on
Linux (hev is for a line of the external module). It does not make `ghostlane-engine`.

## Notes

- Android native ABIs: `armeabi-v7a`, `arm64-v8a`, `x86_64`, picked with
  `-Polcbox.android.abiFilters`. The release builds a universal APK and a
  separate `armeabi-v7a` one.
- The symbols of the Android native libraries are not shipped in the APK; a
  release run keeps them in its `android-native-symbols` artifact.
- The `github` flavor carries the in-app updater, which looks at this
  repository's releases; the `play` flavor drops it along with the two
  permissions Play refuses.
- Android release builds require `keystore.properties` in the repository root.
- The release workflow signs and notarises every macOS build, published or not:
  `SMAppService` refuses to register the tunnel daemon from an un-notarised
  bundle. A local `packageReleaseDmg` is neither unless `MACOS_SIGN_IDENTITY`
  and the notary credentials are set.
- Windows installers must be built on Windows with `jpackage` and WiX available.
- Linux TUN interface: `ghostlane-app0`; the kill switch's dummy device: `ghostlane-ks0`.
  A leftover under the earlier names `olcbox0` and `olcboxks0` is found and removed.
- Linux stop removes policy routes and reverts `systemd-resolved` settings when
  `resolvectl` is available. With the kill switch on, that is so for a running
  tunnel you disconnect. When the tunnel's process stops by itself they stay in
  place, which is the block, and until you are connected again only turning
  the switch off removes them.

`keystore.properties`:

```properties
storeFile=/absolute/path/to/release.keystore
storePassword=...
keyAlias=...
keyPassword=...
```

On Windows the engine's core serves the tunnel. `ghostlane-engine interface` makes
the Wintun adapter (addresses, MTU 65535) from the folder only administrators
write, where `wintun.dll` lies beside it, and keeps it until its input closes; the
session's `ghostlane-engine run` takes it (`tunnel` in the session) and serves it.
The app lays the routes, the DNS guard and the kill switch's filters, and waits
until the engine says it took the adapter before it lays a route. Another server
is another `run` on the same adapter. A line of the external module has no core
to serve a tunnel with: there hev makes the adapter and hands the traffic to the
module's SOCKS port.

On Linux one root program lasts as long as a connection: it makes `ghostlane-app0`
for the user the app runs as, lays the routes into it, waits on its standard input,
and takes the tunnel down itself on a stop or when the app is gone (the kill
switch's block stays), so a connection asks for the password once. The engine,
which has no right of its own, takes the interface by its name and says when it
has it and when it is gone; the app calls the tunnel up only then. A change of
server leaves the interface and its routes standing for the next engine, and
between the two nothing leaves. An interface that is gone ends the tunnel. The
core answers the tunnel's DNS itself, with addresses of its own in 198.18.0.0/15.
For a line of the external module, which has no core, the same program starts hev instead.

Linux privilege override. The supported way to get root is the system prompt (`pkexec`). Every root step runs through the shell (`/bin/sh -c <program>` with the program text as arguments), so a `sudo` rule that let the app run without a password would have to allow the shell with any arguments, which is root for every process of that user: that is not recommended, and `sudo` is meant for development only.

```bash
OLCBOX_LINUX_PRIVILEGE=pkexec ./gradlew :desktopApp:run
OLCBOX_LINUX_PRIVILEGE=sudo ./gradlew :desktopApp:run   # development only
```

Linux window frame. The app draws its own title bar and border on Linux, in its own colours, and hands moving and resizing to the window manager. To have the window manager's frame around the window instead, start the app (the AppImage as well) with:

```bash
OLCBOX_LINUX_FRAME=system ./gradlew :desktopApp:run
```
