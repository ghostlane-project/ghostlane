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
| `ghostlane_<version>_<openwrt-arch>.ipk` | OpenWrt 24.10 and older (opkg), with a procd service: [OpenWrt](#openwrt) |
| `ghostlane_<version>_<openwrt-arch>.apk` | OpenWrt 25.12 and snapshots (apk), the same |
| `ghostlane-cli-<version>-router-<arch>.tar.gz` | the two programs, the init script and the config, for any other firmware |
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

## OpenWrt

OpenWrt gets native packages: a `.ipk` for opkg (OpenWrt 24.10 and older) and
an `.apk` for apk (OpenWrt 25.12 and snapshots). They install the two programs
in `/usr/bin`, a procd service, `/etc/init.d/ghostlane`, that starts with the
router and is restarted if it dies, and the settings in
`/etc/ghostlane/ghostlane.conf`.

These packages are checked in an emulated OpenWrt root filesystem (the release
installs each file into OpenWrt's own root filesystem under qemu-user, runs
the program from `/usr/bin`, and removes the package). They are not yet checked
on a physical router. Treat the first install as a test, and tell us what your
router does.

### Which file

OpenWrt installs a package only if its architecture is one of the router's.
Read yours:

```sh
opkg print-architecture      # OpenWrt 24.10 and older: the name that is not `all` or `noarch`
cat /etc/apk/arch            # OpenWrt 25.12 and snapshots
```

Take the file with that name in it. The programs are the same in every file of
one CPU family; only the name differs.

| The router says | CPU | Typical routers |
|---|---|---|
| `mipsel_24kc` | MIPS little-endian | MT7621 and MT7628/MT7688 routers (most cheap ones) |
| `mipsel_74kc` | MIPS little-endian | some Broadcom and Ralink boxes |
| `aarch64_cortex-a53` | ARM64 | MediaTek Filogic and MT7622 routers, Qualcomm IPQ807x routers, Raspberry Pi 3 |
| `aarch64_cortex-a72` | ARM64 | mvebu (Armada 8040), Raspberry Pi 4 |
| `aarch64_cortex-a76` | ARM64 | Raspberry Pi 5 |
| `aarch64_generic` | ARM64 | Rockchip boards (RK33xx, RK35xx) and other generic ARM64 boards |

Any other name (`mips_24kc`, `arm_cortex-a7_neon-vfpv4`, `x86_64`, and also
`mipsel_mips32`) has no package. Big-endian MIPS and 32-bit ARM are not
covered. `mipsel_mips32` is an old Broadcom CPU our build does not run on.

### Install

Copy the file to the router (`scp` to `/tmp`), or download it there, then:

```sh
opkg install /tmp/ghostlane_<version>_<openwrt-arch>.ipk              # 24.10 and older
apk add --allow-untrusted /tmp/ghostlane_<version>_<openwrt-arch>.apk # 25.12 and snapshots
```

The `.apk` is not signed with an OpenWrt key, so apk needs `--allow-untrusted`.
The release's `SHA256SUMS` file (signed) has the checksums: compare before you
install.

The install enables the service and starts it. Then:

```sh
ghostlane add 'https://…/sub/…'     # the subscription URL your provider gave you
ghostlane list
ghostlane connect DE
ghostlane status
```

### Run and stop

```sh
/etc/init.d/ghostlane start      # also stop, restart, status, enable, disable
/etc/init.d/ghostlane reload     # restarts it only if the config file changed
logread -e ghostlane             # the log is the system log
```

The service starts with the router (`enable` is done at install; `disable`
turns it off). The selection is kept: after a reboot Ghostlane connects the
same line again.

### Settings

`/etc/ghostlane/ghostlane.conf`, the same settings as on Entware:
`GHOSTLANE_PROXY_LISTEN`, `GHOSTLANE_PROXY_PORT` (the proxy, `127.0.0.1:1080`),
`GHOSTLANE_PROXY_USER` and `GHOSTLANE_PROXY_PASS` (needed once the proxy
listens on a LAN address, never `0.0.0.0`), `GHOSTLANE_SUBSCRIPTION` and
`GHOSTLANE_CONNECT`. An upgrade keeps your edits. Run `/etc/init.d/ghostlane
reload` after a change.

### Point the devices at it

Ghostlane offers a proxy, it does not route. On the router, Podkop or another
tool that takes a SOCKS5 outbound sends the traffic you choose to
`127.0.0.1:1080`: see [OpenWrt with Podkop](#openwrt-with-podkop). A device of
the LAN can use the proxy directly once you set the router's LAN address, a
user and a password in the config: the device's proxy setting is SOCKS5 or
HTTP at `<router address>:1080`.

### Remove

```sh
opkg remove ghostlane      # or: apk del ghostlane
```

The service is stopped and disabled, and the programs go. opkg keeps
`/etc/ghostlane/ghostlane.conf` if you changed it. The state (your lists and the
selection) stays in `/etc/ghostlane`: delete that directory to forget them.

### Flash and RAM

The package is about 10 MB to download. Installed, the two programs take about
21 MB on a MIPS router and 19 MB on an ARM64 one (measured in the release's
OpenWrt root filesystem; the release's job summary prints both figures for
each file). That does not fit the 8 to 16 MB flash of a small router: use a router
with 32 MB or more, or extroot (the overlay on a USB stick). The engine packed
with UPX (about 6 MB for the two programs) is a file of its own, `-engine.upx`
in the table above, for an install by hand from the `.tar.gz`: it is not in
these packages. In use Ghostlane takes about 20 to 30 MB of RAM while a line is
busy: fine on 128 MB, tight on 64 MB.

## OpenWrt with Podkop

Podkop routes chosen domains and subnets through a proxy with sing-box. Install
Ghostlane first, from the packages above. Without them (a firmware that is not
OpenWrt's own, or an architecture name that has no package) unpack the tarball
for your architecture and start Ghostlane by hand:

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

- a LuCI page and UCI settings for OpenWrt;
- OpenWrt packages in a feed (`opkg update` and `apk update` do not find
  Ghostlane yet: install the file);
- a container image for MikroTik RouterOS;
- big-endian MIPS and 32-bit ARM routers.
