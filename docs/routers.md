# Ghostlane on a router

The router package is the headless Ghostlane (`ghostlane`, the same program as
the [Linux CLI](cli.md)) and its engine (`ghostlane-engine`, with the olcRTC
rooms). It holds your subscription, its lines and its rooms, fails over between
them, and offers one local proxy port: SOCKS5 and HTTP on `127.0.0.1:1080`.

It does not route the router's traffic itself. The router's own tools do that,
and they already do it well: XKeen on Keenetic, Podkop on OpenWrt. You point
them at Ghostlane's port, and they decide which sites and devices go through
it.

Packages, on the [Releases](https://github.com/ghostlane-project/ghostlane/releases) page:

| File | For |
|---|---|
| `ghostlane-cli-<version>-router-mipsel.ipk` | Entware on mipsel routers (Keenetic, most MT7621 boxes): Entware's `mipsel-3.4` |
| `ghostlane-cli-<version>-router-aarch64.ipk` | Entware on ARM64 routers: Entware's `aarch64-3.10` |
| `ghostlane-cli-<version>-router-<arch>.tar.gz` | the two programs, the init script and the config, for any other firmware (OpenWrt) |
| `ghostlane-cli-<version>-router-<arch>-engine.upx` | the same engine packed with UPX, for a router short of flash |
| `ghostlane-cli-<version>-router-<arch>-SHA256SUMS` (`.sig`) | the checksums, signed with the CLI's release key |

Which architecture: `opkg print-architecture` on Entware, or `uname -m`
(`mips` on a little-endian MT7621 Keenetic means mipsel; `aarch64` means aarch64).
Big-endian MIPS routers are not covered.

What it needs: about 19 MB of storage for the two programs (about 6 MB with the
UPX engine) and about 20 to 30 MB of RAM while a line is busy. A router with
128 MB of RAM carries it; on one with 64 MB it competes with the router's own
work. The UPX engine unpacks itself into RAM at every start, about 10 MB more.

## Keenetic with Entware

Entware on a USB stick or the internal storage, as Keenetic's own guide sets it
up, and SSH into Entware (port 222 by default).

```sh
opkg update
opkg install /tmp/ghostlane-cli-<version>-router-mipsel.ipk   # copied there with scp, or:
# opkg install https://github.com/ghostlane-project/ghostlane/releases/download/v<version>/ghostlane-cli-<version>-router-mipsel.ipk

ghostlane add 'https://…/sub/…'     # the subscription URL your provider gave you
ghostlane list                     # the lines and rooms in it
ghostlane connect DE               # a country, a label or a number from the list
ghostlane status                   # the connected line, and the proxy address
```

The package installs `/opt/bin/ghostlane` and `/opt/bin/ghostlane-engine`, the
service `/opt/etc/init.d/S99ghostlane` (Entware starts it with the router) and
its settings, `/opt/etc/ghostlane/ghostlane.conf`. The selection is kept: after
a reboot Ghostlane connects the same line again. The log is
`/opt/var/log/ghostlane.log`.

```sh
/opt/etc/init.d/S99ghostlane status     # also start, stop, restart
```

Settings (`/opt/etc/ghostlane/ghostlane.conf`, an upgrade keeps your edits):

- `GHOSTLANE_PROXY_LISTEN`, `GHOSTLANE_PROXY_PORT`: where the proxy listens,
  `127.0.0.1` and `1080`. XKeen and Podkop run on the router, so loopback is
  right for them. For devices of the LAN to use the proxy directly, set the
  router's LAN address (for example `192.168.1.1`, never `0.0.0.0`) and a
  `GHOSTLANE_PROXY_USER` and `GHOSTLANE_PROXY_PASS`: Ghostlane refuses a proxy
  reachable from the network without them.
- `GHOSTLANE_SUBSCRIPTION`, `GHOSTLANE_CONNECT`: a list and a selector to
  connect at start, instead of `ghostlane add` and `ghostlane connect` by hand.

Restart the service after a change.

ASUS routers with Merlin firmware and Entware take the same package, the same
way.

### With XKeen

XKeen runs Xray on the router and routes by its own rules. Add Ghostlane as an
outbound, in XKeen's outbounds file (`/opt/etc/xray/configs/04_outbounds.json`):

```json
{
  "tag": "ghostlane",
  "protocol": "socks",
  "settings": {
    "servers": [{ "address": "127.0.0.1", "port": 1080 }]
  }
}
```

Then send what should go through Ghostlane to the `ghostlane` tag in XKeen's
routing rules (`05_routing.json`), for example:

```json
{ "type": "field", "domain": ["geosite:youtube"], "outboundTag": "ghostlane" }
```

and restart XKeen (`xkeen -restart`). XKeen keeps its own outbounds: Ghostlane
is one more, the one that carries the rooms.

## OpenWrt with Podkop

Podkop routes chosen domains and subnets through a proxy with sing-box. Unpack
the tarball for your architecture and start Ghostlane:

```sh
mkdir -p /usr/libexec/ghostlane
tar -C /usr/libexec/ghostlane -xzf ghostlane-cli-<version>-router-mipsel.tar.gz
ln -s /usr/libexec/ghostlane/ghostlane /usr/bin/ghostlane
/usr/libexec/ghostlane/ghostlane run >> /tmp/ghostlane.log 2>&1 &   # or a line in /etc/rc.local
ghostlane add 'https://…/sub/…'
ghostlane connect DE
```

On OpenWrt the router profile keeps the state in `/etc/ghostlane` and the
socket at `/var/run/ghostlane.sock`, so no setting is needed. Then point Podkop
at the port: in LuCI, Services, Podkop, the section's connection type is
`Proxy` with an outbound configuration, and the outbound is Ghostlane's SOCKS
port:

```json
{ "type": "socks", "server": "127.0.0.1", "server_port": 1080 }
```

Podkop's domain and subnet lists then go through Ghostlane, and everything
else stays direct.

## Without XKeen or Podkop

Any program that speaks SOCKS5 or HTTP proxy can use the port: on the router
itself, or, with the LAN address and a user and password set, from the LAN.

## Not covered

- OpenWrt packages (`.ipk` for 23.05 and 24.10, `.apk` for 25.x) with a procd
  service, and a LuCI page;
- a container image for MikroTik RouterOS;
- big-endian MIPS and 32-bit ARM routers.
