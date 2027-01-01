# The console

The same subscription links on a Linux server, a virtual machine or a router, with no screen.

`ghostlane` is a static program with the Rust core's engine and the tun helper beside it, run as a systemd service (OpenRC on Alpine). It takes `https://` lists, olcRTC rooms, VLESS with Reality, XHTTP, Hysteria2, TUIC, AnyTLS, WireGuard, AmneziaWG and MASQUE. It works as a local proxy (SOCKS5 and HTTP on `127.0.0.1:1080`) or sends the whole machine through a tun. Source: `cli/` in the repository, MIT.

In tun mode the tun stays while the program changes lines: until the next line answers, traffic waits or is refused. While a line is up a list is fetched through it; a list at a private address (such as `192.168.x.x`, or a name without a dot or ending in `.lan`, `.local`, `.home.arpa` or `.internal`) is read directly. When the tunnel is up but names still go outside it, `status --json` has `names_outside`, and a `connect` followed on a terminal ends with exit code 4. The packages recommend nftables.

- [Install, commands, modes and containers](../../../cli.md)
- [Routers: Keenetic, OpenWrt, MikroTik](../../../routers.md)

Build and test it with `make -C cli build test lint`.
