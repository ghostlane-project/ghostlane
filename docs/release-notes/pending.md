### VK Calls rooms are fast again

Since the move to the Rust core (1.0.503) a VK Calls room downloaded at 2 to 4 Mbit/s. The app kept two paths to VK's media server marked as its chosen one, the direct path and the one through VK's relay, and the server sent the room's traffic over each in turn; about a third of it arrived. The app now marks one path at a time, as browsers do. In the same room, minutes apart: 2.4 Mbit/s before, 16.2 Mbit/s after.

### Ghostlane for routers

The CLI is packaged for routers, for mipsel and aarch64, with the engine and its olcRTC rooms inside:
- OpenWrt packages with a service that starts with the router: `.ipk` for OpenWrt 24.10 and older, `.apk` for OpenWrt 25.12 and snapshots;
- an Entware package (Keenetic, ASUS Merlin) and a plain tarball.

It offers a proxy port on the router; the router's own tools (XKeen, Podkop) send traffic to it. See `docs/routers.md` for which file fits which router. The packages are checked in an emulated OpenWrt, not yet on a physical router: tell us how it runs on yours.

### Built with Xcode 27

The iPhone app and the macOS app for Apple Silicon are built with Xcode 27.2 and the iOS 27 SDK.
