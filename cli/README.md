# ghostlane: Ghostlane for Linux servers

The headless Ghostlane: a program and a systemd service that connect the lines
of your server list (olcRTC rooms, VLESS Reality, Hysteria2 and XHTTP) with
failover between them, as a local proxy or for the whole machine. For servers,
routers and anything without a screen.

```sh
curl -fsSL https://github.com/ghostlane-project/ghostlane/releases/latest/download/install.sh | sh
sudo ghostlane        # a menu: paste your provider's link, pick a server, connect
```

The full guide (install, commands, what a list may hold, modes, containers) is
[docs/cli.md](../docs/cli.md); routers (Entware, OpenWrt, MikroTik) are in
[docs/routers.md](../docs/routers.md).

## Building

Rust, in this directory: `make build`, `make test`, `make lint`;
`rust-toolchain.toml` names the toolchain. After a change of a command or its
help, `make shell-files` writes the completions and the man page in
`packaging/shell` again, and a test fails until it is done.

`ghostlane-engine` is the core's program at the pin in
`../scripts/ghostlane-core-pin.sh`, and `ghostlane-hev` is hev-socks5-tunnel; the
Core build makes both, and `packaging/build-arch.sh` stages them with the program.

## Licence

MIT, as the Ghostlane app (GPL-3.0-or-later up to 1.0.521). The engine
([xray-rust](https://github.com/ghostlane-project/xray-rust), MPL-2.0) and
hev-socks5-tunnel (MIT) are separate programs in the package, each under its own
licence. See `COPYRIGHT` and `../THIRD_PARTY_NOTICES.md`.
