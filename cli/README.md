# ghostlane — Ghostlane for Linux servers

The headless Ghostlane: a static program, the Rust core's engine (`ghostlane-engine`) and
the tun's `ghostlane-hev` beside it, and a systemd service that connect
the lines of your subscription — an olcRTC room (a tunnel inside an ordinary
video call on Yandex Telemost, WB Stream, Sber SaluteJazz, VK Calls or MTS
Link), VLESS Reality, Hysteria2 or XHTTP — with failover between them, and
route a Linux box through the tunnel. Servers, VPS boxes, routers, anything
without a screen.

```sh
curl -fsSL https://github.com/ghostlane-project/ghostlane/releases/latest/download/install.sh | sh
sudo ghostlane                            # a menu: paste your provider's link, pick a server, connect
```

The same by commands:

```sh
sudo ghostlane add -                      # asks for the link your provider gave you: a list, or one vless:// / hy2:// / olcrtc:// line
sudo ghostlane connect DE --proxy         # SOCKS5 + HTTP on 127.0.0.1:1080
sudo ghostlane connect DE --tun           # the whole machine; SSH and your services keep working
sudo ghostlane status
```

`sudo` can be left out by root and by members of the group `ghostlane`.

Packages: deb, rpm, apk, Arch and tarballs for amd64, arm64 and armv7, on the
[Releases](https://github.com/ghostlane-project/ghostlane/releases) page, each
release signed (`install.sh` verifies the signature and the checksum before it
installs anything); signed apt and dnf repositories at
`https://ghostlane-project.github.io/ghostlane/` for updates with the package
manager; a Docker image, `ghcr.io/ghostlane-project/ghostlane-cli`. `ghostlane help`
and `ghostlane help <command>` explain every command with examples, `man ghostlane` holds
the same, and bash, zsh and fish complete them; the full
guide is [docs/cli.md](../docs/cli.md).

Routers (Keenetic and Merlin with Entware, OpenWrt): mipsel and aarch64
packages with an Entware `.ipk`, a local SOCKS5/HTTP port for XKeen or Podkop,
no tun by default: see [docs/routers.md](../docs/routers.md).

What it connects: olcRTC rooms, VLESS Reality, Hysteria2 and XHTTP lines from
the same lists — plain or encrypted (crypt1) — with failover between them,
over tun (with an optional kill switch) or a local proxy; systemd and OpenRC.
Not yet: VLESS over grpc/ws, trojan, shadowsocks, vmess.

Built from `cli/` in this repository: a Rust program (`make build`, `make test`, `make lint`;
`rust-toolchain.toml` names the toolchain; after a change of a command or its help, `make shell-files`
writes the completions and the man page in `packaging/shell` again, and a test fails until it is done). `ghostlane-engine` is the core's program at the pin in
`../scripts/ghostlane-core-pin.sh` and `ghostlane-hev` is hev-socks5-tunnel; the Core build makes
both (`packaging/build-arch.sh` stages them with the program). Licence:
MIT, as the Ghostlane app (GPL-3.0-or-later up to 1.0.521). The engine
([xray-rust](https://github.com/ghostlane-project/xray-rust), MPL-2.0) and hev-socks5-tunnel (MIT) are
separate programs in the package, each under its own licence. See `COPYRIGHT` and `../THIRD_PARTY_NOTICES.md`.
