### Ghostlane runs on its Rust core on every platform

Every package (Android, iOS, macOS, Windows, Linux and the CLI) now carries ghostlane-engine, built from the Rust core named below, with hev-socks5-tunnel as the tunnel. None carries sing-box, Xray or the Go olcRTC client anymore.
- VLESS Reality, Hysteria2, WebTunnel and olcRTC rooms all run in the core, with the same routing rules on every platform.
- Reality hellos are shaped like Chrome's by shaped-rustls; olcRTC's DTLS is BoringSSL, as in browsers.
- LAN sharing, probes and the room checks run on the engine; on Windows and macOS the desktop app runs it by default.

### Ghostlane for routers

The CLI is packaged for routers: a tarball and an Entware package (Keenetic, ASUS Merlin) for mipsel and aarch64, with the engine and its olcRTC rooms inside. It offers a proxy port on the router; the router's own tools (XKeen, Podkop) send traffic to it. See `docs/routers.md`. Not yet tried on real hardware: tell us how it runs on yours.
