# Ghostlane CLI for Linux

A headless Ghostlane for servers, VPS boxes, routers and anything else that runs
Linux without a screen: a static program with the Rust core's engine beside
it, a systemd service, and the same
subscription links the app takes: olcRTC rooms, VLESS Reality, Hysteria2,
XHTTP, TUIC, AnyTLS, WireGuard, AmneziaWG and MASQUE lines. Source: `cli/` in this repository; its
licence is MIT, as the app's (see `THIRD_PARTY_NOTICES.md` for the programs
that ship beside it).

## Install

```sh
curl -fsSL https://github.com/ghostlane-project/ghostlane/releases/download/<tag>/install.sh | sh
```

The script picks the package for the distribution (deb, rpm, apk, Arch) or a
tarball for everything else, verifies the release's `SHA256SUMS` against the
release signing key embedded in the script, verifies the package against the
sums, installs it, creates the `ghostlane` user and enables the service. Flags:
`--version`, `--base-url` (a mirror, for networks where GitHub is slow or
blocked), `--family deb|rpm|apk|pacman|tar`, `--no-service` (the tarball only:
the service is then yours to start). It ends with what to type next, or, where
the service did not start, with where its log is.

Packages and tarballs are also on the release page as
`ghostlane-cli-<version>-linux-<amd64|arm64|arm7>.<deb|rpm|apk|pkg.tar.zst|tar.gz>`.
`ghostlane version` prints the version, the engine, the commit of the core the
engine beside it reports, whether this build reads encrypted (crypt1) lists,
and the sha256 of the public key every release is signed with. Completions for
bash, zsh and fish and a man page (`man ghostlane`) come with every package and
tarball but the routers'.

**Package repositories** (updates with the system's package manager; signed
with the key in `cli/packaging/repo/ghostlane-repo.gpg.asc`, fingerprint
`862C 1829 3437 3928 03AD BF47 E168 6027 7F51 A4DE`):

Debian, Ubuntu and derivatives (amd64, arm64, armhf):

```sh
sudo install -d -m 0755 /etc/apt/keyrings
curl -fsSL https://ghostlane-project.github.io/ghostlane/ghostlane-repo.gpg.asc | sudo gpg --dearmor -o /etc/apt/keyrings/ghostlane.gpg
sudo curl -fsSL https://ghostlane-project.github.io/ghostlane/ghostlane.list -o /etc/apt/sources.list.d/ghostlane.list
sudo apt-get update && sudo apt-get install ghostlane-cli
```

Fedora, RHEL, Rocky, Alma (x86_64, aarch64, armv7hl):

```sh
sudo curl -fsSL https://ghostlane-project.github.io/ghostlane/ghostlane.repo -o /etc/yum.repos.d/ghostlane.repo
sudo dnf install ghostlane-cli
```

The apt repository serves the newest version; the dnf repository keeps the
newest two (`dnf install ghostlane-cli-<version>`); older packages stay on the
release page. Alpine (apk), Arch and the tarballs come from the release page
or `install.sh`.

**Docker:** `ghcr.io/ghostlane-project/ghostlane-cli` (amd64, arm64, arm/v7;
distroless, the released binary and nothing else), see [Containers](#containers).

## First connection

```sh
sudo ghostlane
```

On a terminal that is a menu: paste the link your provider gave you, pick a
country or a server by its number, and choose how it should work, as a proxy on
the machine or for the whole machine. Its other items are the commands below.
The link is a credential, so the terminal does not show it as you paste it where
the menu asks for it. It is plain numbered lines, so it works over a slow
session, on a serial console and with busybox. An empty line goes back one step,
and out at the top; Ctrl+C leaves. After a connect it leaves by itself, so that
the proxy's lines can be pasted into the shell.

The same by commands:

```sh
sudo ghostlane add -                      # asks for the link, and does not show it
sudo ghostlane list                       # every line with its country and carrier
sudo ghostlane connect DE --proxy         # or --tun
sudo ghostlane status
```

What the link can be is under [What a list may hold](#what-a-list-may-hold).
`ghostlane add 'https://…/sub/…'` takes it in the
command as well, but there it stays in the shell's history, and `sudo` writes
the whole command into the system's log. In a script, hand it over on the input:
`ghostlane add - < link.txt`.

The service takes commands from root and from members of the group `ghostlane`,
which the packages make. To do without `sudo`, join the group once and sign in
again: `sudo usermod -aG ghostlane "$USER"` (Alpine: `addgroup "$USER"
ghostlane`). A member can read and change what the service connects, so add only
people who may. On a system without `sudo`, `su - root -c 'ghostlane status'`
runs one command as root. The commands in the rest of this page leave `sudo` out.

`connect` takes a country (`DE`: all of that country's lines, rooms and
servers alike, tried in the list's order with failover between them), an
exact label from `list` (`"🇩🇪 DE · SJ"`: that one line), or an index (`6`;
`list` numbers the lines of every subscription continuously). A line's country
is the code its label begins with, or else the flag in it (`🇩🇪 Germany`). Lines
with neither, or with two different flags (such as `🇷🇺 EKB · Hy2 → 🇪🇺`),
are selected by label or index. The selection is stored: the service reconnects it after a
reboot; `disconnect` clears it. A selector that matches nothing today (the
country is not in the list yet) is retried when a refresh changes the list.

On a terminal `connect` without a selector asks for one, and `connect` stays
until a line is up: it says which line is tried and why one did not work, and
ends with the proxy's lines to paste and a command that checks them (on a
router, with where its own tools are pointed at the proxy). The service does one
thing at a time: another command that comes while a line is being brought up
waits for the end of that step, up to a minute, and says so; `status` is
answered at once. `connect` returns
0 when a line is up and 1 when none worked (the service goes on trying);
Ctrl+C, or three minutes, leave the rest to the service. In a script, a pipe or
a cron job nothing is asked and `connect` returns at once, as before; `status`
tells the outcome.

**For programs.** `--json` prints what the service answered; a refusal is then
`code: message` on stderr. The exit codes are 0 done, 1 refused or failed, 2 a
command line that says nothing usable, 3 the service is not running or does not
take commands from this user, 4 a `connect` that is followed on a terminal ended
with the line up in tun mode but names going outside the tunnel (in a script,
read `names_outside` in `status --json`). In the answer to `status`, `runs_as_root` stands
where the service runs as root (see the tun mode below). The text without
`--json` is for people and may change. `NO_COLOR` turns colour off; there is
none outside a terminal.

## Commands

| Command | What it does |
|---|---|
| `ghostlane` | On a terminal: the menu. |
| `ghostlane add <source>` | Adds a list or one server line and fetches it. |
| `ghostlane list` | Every line with its number, country, kind and name; a note beside a line it cannot connect. |
| `ghostlane connect <selector>` | Connects a country, a name or a number. `--proxy` or `--tun`, and `--kill-switch`. |
| `ghostlane status` | The state, the line, the proxy lines, and each list with its traffic and last error. |
| `ghostlane disconnect` | Stops the tunnel and forgets the selection. |
| `ghostlane refresh` | Fetches every list again now. |
| `ghostlane remove <list>` | Removes a list or a server, by its title or its address (the start of the address `status` shows is enough). Removing the one in use disconnects first. |
| `ghostlane version` | The version, the engine, and whether this build reads encrypted lists. |
| `ghostlane run` | The service itself, in the foreground (containers, other init systems). |
| `ghostlane help [command]` | The help of a command, with examples. |

## What a list may hold

`add` takes:

- `-`: it asks for the link, or reads it from the input;
- an `https://` list (an `http://` list is refused, its token would travel in
  the clear);
- a `ghostlane://add/…` link, or another app's add link (`happ://add/…`,
  `clash://install-config?url=…`);
- one `olcrtc://`, `vless://`, `hysteria2://`, `hy2://`, `tuic://`, `anytls://`,
  `wireguard://` (`wg://`, `awg://`, `amneziawg://`), `masque://` or `vpn://` line;
- the text of a WireGuard or AmneziaWG `.conf`: `ghostlane add - < wg.conf`;
- an encrypted `olcrtc://crypt1/…` link or a list whose body is encrypted, when `ghostlane version` says `crypt1
  lists available` (release builds do).

It does not open `ghostlane://crypt2/…` links: ask your provider for the list's
own address. A web add link (`https://…/add#…`) is not read either; use the
`ghostlane://` link or the list's address.

What the client takes from a list and its headers:

| From the list | The command-line client |
|---|---|
| olcRTC rooms, VLESS with Reality (tcp), XHTTP, Hysteria2 (also through a relay, `relay=`), TUIC, AnyTLS, WireGuard, AmneziaWG, MASQUE | connects them |
| Trojan, Shadowsocks, VMess, SOCKS, VLESS over WebSocket, gRPC or HTTPUpgrade (so WebTunnel) | lists them with a note |
| Xray, sing-box and Clash configs and a WireGuard or AmneziaWG `.conf`, as plain text | takes the servers out of them |
| `profile-title`, `subscription-userinfo` | shows the name, and the traffic when there is a limit; no end date |
| `profile-update-interval` | refreshes the list that often, or every hour without it ([The service](#the-service)) |
| A caption behind a name (`?serverDescription=`) | shows it in the DESCRIPTION column of `ghostlane list` |
| Lines such as `#profile-title: …` in the list | reads them like the headers; a header wins |
| A spare address inside the list's own (`…#Name?fallback-url=…`) | asks it when the main one does not answer |
| A refusal (`sub-closed`, `x-hwid-*`) | shows the provider's `announce`, or its own words, and keeps no lines |
| Notes, buttons, the block, routing, `fragmentation-*`, spare rooms (`##rooms`), the `fallback-url` header, `new-url` | does not use them |

A list larger than 4 MiB is refused.

A `vpn://` key holds a `.conf`, as 3x-ui shares a server, or is AmneziaVPN's
own: its WireGuard, AmneziaWG and Xray servers are taken, the one in use first.
A key of Amnezia's own service is listed with a note, for only their app is let
in there. A server of a `.conf` is named by `# Name = …`, or else by a comment
right above or right below its `[Peer]`; with neither, by its host.

A room on Yandex Telemost or WB Stream is listed but not joined, and so is the
`seichannel` transport.

**Which core carries what.** Every line runs in the program `ghostlane-engine`,
which the daemon starts. An olcRTC room and an XHTTP line each get an engine
process of their own, behind a login of that start. In front of it, or alone for
any other line, runs the engine that serves the proxy or the tun, and
its way out is the line or that engine's SOCKS port. A release
may also carry the external module's program, `ghostlane-ext`, beside the engine
(or at `GHOSTLANE_EXT`): a line on a provider the engine does not carry, which
that program takes (its `check-config` says so), is listed and connected like a
room, run by `ghostlane-ext run --session <file> --state-dir <state>/ext-module`.
Without it such a line is listed with a note.

## Modes

**proxy** (default) serves SOCKS5 and HTTP on `127.0.0.1:1080` and needs no
privileges. `status` prints the lines to paste:

```sh
export ALL_PROXY=socks5h://127.0.0.1:1080
export http_proxy=http://127.0.0.1:1080 https_proxy=http://127.0.0.1:1080
```

**tun** routes the whole machine. The daemon makes `ghostlane0`, the engine takes
that interface and serves it itself, and the daemon's policy rules send
everything the machine itself opens into it, private and link-local destinations
included. The engine answers the names asked in the tunnel with addresses of
198.18.0.0/15 and hands each name to the line. On an olcRTC room it dials
private, CGNAT and link-local ranges directly from the machine; any other line
carries them to its server like the rest. What stays as
it was:

- **Inbound services keep working.** Before the tun comes up the daemon adds a
  policy rule per public address of the host, `from <address> lookup main`,
  ahead of the tun's rules. Replies of accepted connections (SSH, web, a
  database) keep their normal route, also with strict reverse-path filtering.
  The rules follow address changes and go away with the tun. They go by the
  address alone, so the tun also puts in an nftables table that refuses what a
  program bound to the host's address or to an interface (`curl --interface`, a
  client with a bind setting) starts towards the outside. The packages recommend
  `nftables`; without it such a program goes direct, and the log says so.
- **The daemon's own traffic** to the carriers never enters the tun: the
  service runs as user `ghostlane` and the tun excludes that uid. A service that
  runs as root (a container, `ghostlane run` by hand) excludes root's: all that
  root runs then goes direct, outside the tun and the kill switch. `status`, the
  menu and a finished `connect` say so.
- **IPv6 is refused, not leaked**: the tun claims IPv6 and rejects it, so
  dual-stack hosts fall back to IPv4 through the tunnel.
- **Fail-open by default, closed with `--kill-switch`.** Stopping the service
  or `disconnect` removes the tun and the rules; traffic flows directly again.
  `connect DE --tun --kill-switch` adds a kill switch to the selection: while
  it stands and no line is up (at boot before the first room answers, between
  failovers, during a dead-server backoff), connections that are not for the
  tunnel are refused at once (`EHOSTUNREACH`) instead of leaking. The local
  network's private and link-local ranges keep working where the machine has a
  route of its own to them (Docker's networks among them); any other route does
  not pass, and neither do ports 53 and 853. Inbound services keep answering, and
  the daemon reaches the carriers.
  `disconnect` and a clean stop of the service open the box again; after a crash
  the next start replaces the leftover rules at once. A
  connection opened directly before the switch keeps its path. `status`
  shows `kill switch on`.
- **The tun stays while lines change.** It is the daemon's interface, not an
  engine's: it stands while one engine goes and the next takes it, and what is
  sent into it meanwhile goes nowhere. While a line is up, a list is fetched through it;
  a list on this machine or at a private address is read directly.
- **A dead server never gets the tun.** Any line but a room or XHTTP is first
  proven through a local proxy-only front; only then are the tun and its
  rules made. Rooms and XHTTP lines are proven through their engine first.
- **Names are asked through the tunnel.** A question a program sends to port 53
  of any resolver, public or on a private range, goes into the tun and is
  answered there. systemd-resolved (Ubuntu, Fedora) is different: it asks a
  resolver by the network link it belongs to, which passes by the tun's rules.
  So while the service's tun is up it is told to ask through `ghostlane0`
  (resolver 1.1.1.1, for every name), by `ghostlane-names.service`: a unit that
  runs as root when the device appears, since the service's user may not set
  it. It forgets when the device goes. A daemon that runs as root (`ghostlane
  run` by hand) tells resolved itself. An olcRTC room's engine is given the
  machine's own resolvers, read before the tun, and public ones behind them.
  `resolvectl status ghostlane0` shows it (`DNS Servers: 1.1.1.1`,
  `DNS Domain: ~.`). Once it was told, the daemon's nftables table also refuses
  ports 53 and 853 outside the tunnel: while no engine holds the tun, resolved
  would otherwise ask by the network link. Where it was not told within 3 s of the device appearing,
  the connect goes on and the log says that names are still asked outside the
  tunnel. A domain that the network's own link claims (its search domain) is
  still asked of that link's resolver.
- Nothing else is touched: not `/etc/resolv.conf`, not global sysctls, and no
  nftables table but the two of its own (`ghostlane_tun`, `ghostlane_ks`).

## The service

```sh
systemctl status ghostlane
journalctl -u ghostlane -f
```

`ghostlane.service` runs `ghostlane run` as user `ghostlane` with
`CAP_NET_ADMIN` (tun and rules) and `CAP_NET_BIND_SERVICE`, `ProtectSystem=strict`,
`NoNewPrivileges`. Beside it the packages install and enable
`ghostlane-names.service`, which the tun's device starts (see [Modes](#modes));
it does nothing where `/run/systemd/resolve` is absent. Its files live in
`/var/lib/ghostlane/` (root-only):
`config.yaml` (subscriptions, selection, proxy settings; the list URL is a
credential), the cached lists, the device id, the last working room per
selection. The control socket is `/run/ghostlane/ghostlane.sock`, group
`ghostlane`; root and members of that group may drive the daemon. Keys and
list tokens never appear in logs or in `status`.

The service fetches a list when you add it, and then by itself: as often as the
provider asks (`profile-update-interval`), or every hour. `status` shows when the
next refresh is due, and `ghostlane refresh` asks at once. A refresh that fails, or
an answer with no servers in it, keeps the list you have; the service tries again
after 5 minutes, then less and less often. A list that is due while a line is being
connected waits for the line; if that line fails, the list is asked before the next
one is tried. A refresh never disconnects by itself: a new address, port, key or room
of the running line connects it again, while a new name, a new caption and a new
`sni`, `sid` or `spx` count from the next connection on.

**The device id.** Every list fetch names the machine to the list's host, as
the app does: `x-hwid` is the content of `device-id` in the state directory (a
random UUID the daemon makes at its first start; a room's session is given the
same id), and `x-device-os` (`Linux`), `x-ver-os` (the
kernel release) and `x-device-model` (`PC`) say what it is. A provider's device
limit counts a machine by that id; deleting the file makes the next start a new
device. An id that cannot be read or made (a full disk, a file in the way) is
never replaced by one made up for the occasion: the fetch goes out without
`x-hwid`, the log says why once, and the next fetch asks again. A host that
turns the machine away (the link is in use on all the devices the provider
allows, the provider removed this device, or it could not read the id) answers
with its sentence and no list: `ghostlane status` shows it on the list's line
(`ERROR: device refused: …`), `ghostlane list` prints it under the table,
`ghostlane refresh` and a `connect` that matches nothing name the list too, and
the list stays on record with no lines until the provider makes room and a
refresh finds it served. A tunnel that is up stays up. A line chosen by its
label or index stays that line, in its own list: while that list is refused the
selection waits (`status` says `failed` and why) and never moves to another
list's line.

**Proxy settings.** The proxy's address, port and credentials are the `proxy:`
block of `/var/lib/ghostlane/config.yaml` (edit as root, then
`systemctl restart ghostlane`):

```yaml
proxy:
  listen: 127.0.0.1   # anything else needs user and pass
  port: 1080
  user: ""
  pass: ""
```

**Alpine / OpenRC.** The apk and the tarball ship `/etc/init.d/ghostlane`
(`supervise-daemon`, user `ghostlane` with ambient `cap_net_admin` and
`cap_net_bind_service`, log in `/var/log/ghostlane.log`); the package enables
and starts it, the tarball installer does where `openrc-run` exists:

```sh
rc-service ghostlane status
rc-update show default | grep ghostlane
```

Installing the `.apk` by hand needs `apk add --allow-untrusted` (the installer
verifies the release signature itself; the package carries no apk signature).
**Other init systems** (runit, s6): run `ghostlane run` yourself, or wrap that
command in your init. Tun mode needs root or `CAP_NET_ADMIN`; run it as a user of
its own with that capability where root's programs are to use the tunnel too.

## Containers

The image `ghcr.io/ghostlane-project/ghostlane-cli:<version>` (and `:latest`;
amd64, arm64, arm/v7) is the released binary on a distroless base; its state
lives on `/data`. A local proxy for the host:

```sh
docker run -d --name ghostlane --restart unless-stopped \
  -p 127.0.0.1:1080:1080 \
  -e GHOSTLANE_PROXY_LISTEN=0.0.0.0 -e GHOSTLANE_PROXY_USER=u -e GHOSTLANE_PROXY_PASS=p \
  -e GHOSTLANE_SUBSCRIPTION='https://…' \
  -v ghostlane:/data \
  ghcr.io/ghostlane-project/ghostlane-cli \
  run --connect DE --mode proxy
curl -x socks5h://u:p@127.0.0.1:1080 https://api.ipify.org
docker exec ghostlane ghostlane status
docker exec -it ghostlane ghostlane      # the menu
```

The list's address is a credential, and a command line is shown to every user
of the machine. Give it in the environment (`GHOSTLANE_SUBSCRIPTION`) or in a
file only you can read (`--subscription-file <path>`, or `GHOSTLANE_SUBSCRIPTION_FILE`
naming one); `--subscription` still works and is read first.

The proxy is set through the environment: `GHOSTLANE_PROXY_LISTEN` (`0.0.0.0`
to publish the port), `GHOSTLANE_PROXY_PORT`, `GHOSTLANE_PROXY_USER`,
`GHOSTLANE_PROXY_PASS`. A listen that is not loopback without credentials is
refused at start: a published proxy without a password is open to whoever
reaches the port. The list and selection given once are stored on the volume;
a restart with no arguments reconnects them. For `--mode tun` (route the
container's network namespace, or another container's with
`--network container:ghostlane`) add `--cap-add NET_ADMIN --device /dev/net/tun`
and, if wanted, `--kill-switch`.

**Tun mode in a container routes non-root processes only.** The image runs as
root (Docker grants `NET_ADMIN` to root), and the tun excludes the daemon's
uid, which is root's. So a root process in the same namespace (the default
user of most images, including a sidecar on `--network container:ghostlane`)
goes **direct**, outside the tun and outside the kill switch. Run the workload
as a non-root user (`--user 1000` or the image's own), or use proxy mode, which
routes exactly what you point at it.

**The container is not a gateway.** Packets it forwards for other machines
(a router whose route points at the container) are not carried either: the
kernel counts a forwarded packet as root's, so it takes the daemon's own
exclusion and leaves outside the tun. Seen with the image under Docker and as
a RouterOS container, where such packets went back and forth between the
router and the container. Send other machines' traffic to the proxy port
instead ([MikroTik](routers.md#mikrotik-routeros-7-container) does it with the
router's own redirect).

`ghostlane run` is the daemon in the foreground, usable in any container or
init: `--state-dir` (or `GHOSTLANE_STATE_DIR`), `--socket` (or
`GHOSTLANE_SOCKET`, which the commands read too), `--subscription`,
`--connect`, `--mode tun|proxy`, `--kill-switch`, `--probe-url`.

On a router, `GHOSTLANE_PROFILE=router` (the router packages are built with it)
keeps the state in `/etc/ghostlane` and the socket at
`/var/run/ghostlane.sock`; see [Ghostlane on a router](routers.md).

## Troubleshooting

- `the ghostlane service does not take commands from this user`: it runs, and
  its socket is for root and the group `ghostlane`. Use `sudo`, or join the
  group ([First connection](#first-connection)).
- `the ghostlane service is not running`: the message says how it is started on
  this machine.
- `status` says `failed` with a last error: the list could not be fetched, or
  no room of the selection answered. The daemon keeps retrying with backoff
  (10 s to 5 min) while the selection stands.
- `no traffic through the line`: the room or server was reached but nothing came
  back within 45 s; the next line of the selection is tried. A room that is full
  or rotated shows up the same way.
- `probe n/3 failed` in the log: the liveness probe through the tunnel failed;
  three in a row move to the next line of the selection.

## What it does not do

VLESS over grpc/ws/httpupgrade, trojan, shadowsocks, vmess, socks5; IPv6 through
the tunnel; per-application split tunnelling. Encrypted (crypt1) lists need a
release build (`ghostlane version` says whether this one reads them).
