# The console

The same subscription links on a Linux server, a virtual machine or a router, with no screen.

`ghostlane` is a static program with the Rust core's engine and the tun helper beside it, run as a systemd service (OpenRC on Alpine). It takes `https://` lists, olcRTC rooms, VLESS with Reality, XHTTP and Hysteria2. It works as a local proxy (SOCKS5 and HTTP on `127.0.0.1:1080`) or sends the whole machine through a tun. Source: `cli/` in the repository, MIT.

- [Install, commands, modes and containers](../../../cli.md)
- [Routers: Keenetic, OpenWrt, MikroTik](../../../routers.md)

Build and test it with `make -C cli build test lint`.
