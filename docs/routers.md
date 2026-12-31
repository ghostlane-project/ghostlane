# Ghostlane on a router

On a router Ghostlane works for the whole home, also for the devices that cannot
run an app.

| Your router | What to do |
|---|---|
| Keenetic, or ASUS with Merlin firmware | Install [the Entware package](#keenetic-with-entware) and point XKeen at it |
| OpenWrt | Install [the OpenWrt package](#openwrt) and point [Podkop](#openwrt-with-podkop) at it |
| MikroTik with RouterOS 7 | Run [the container](#mikrotik-routeros-7-container) |
| Any router, and one server is enough | [Copy that server from the app](#copy-one-server-from-the-app). No Ghostlane on the router |

The router package is the headless Ghostlane (`ghostlane`, the same program as
the [Linux CLI](cli.md)) and its engine (`ghostlane-engine`, with the olcRTC
rooms). It holds your subscription, its lines and its rooms, fails over between
them, and offers one local proxy port: SOCKS5 and HTTP on `127.0.0.1:1080`.

It does not route the router's traffic itself. The router's own tools do that,
and they already do it well: XKeen on Keenetic, Podkop on OpenWrt, the
firewall's own redirect on MikroTik. You point them at Ghostlane's port, and
they decide which sites and devices go through it.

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

ghostlane add -                    # asks for the link your provider gave you, and does not show it
ghostlane list                     # the lines and rooms in it
ghostlane connect DE               # a country, a label or a number from the list
ghostlane status                   # the connected line, and the proxy address
```

Or type `ghostlane` alone: a menu of numbered lines asks for the link and the
server and connects.

The package installs `/opt/bin/ghostlane` and `/opt/bin/ghostlane-engine` (and
`/opt/bin/ghostlane-ext` in a release that carries the external module's
program; see [the CLI](cli.md)), the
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
ghostlane add -                    # asks for the link your provider gave you, and does not show it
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

## MikroTik (RouterOS 7 container)

RouterOS 7 runs containers, and Ghostlane's CLI is published as one:
`ghcr.io/ghostlane-project/ghostlane-cli` (amd64, arm64 and arm/v7, the same
image as [Docker](cli.md#containers)). The container runs Ghostlane in proxy
mode. RouterOS then sends the devices you choose into its SOCKS5 port with its
own `socksify` redirect, so no device needs a proxy setting.

This was checked on RouterOS 7.25.2, the CHR (x86_64 virtual router, free
licence) under QEMU, with a line to a local test server. It is not yet checked
on a physical MikroTik or on ARM: the image for arm64 and arm/v7 is the same
build, but treat the first install on a device as a test, and tell us what your
router does. Every command below is one that was run on that router; the disk
is called `pcie1` there, on a router with a USB stick it is `usb1` or `disk1`
(`/disk/print` shows it).

### Which MikroTik

- Containers need the `container` package, and it exists for **arm, arm64 and
  x86** only. `/system/resource/print` shows `architecture-name`. Routers that
  say `mipsbe`, `mmips`, `smips`, `ppc` or `tile` (the small and old ones, for
  example hAP lite, hEX and hEX S) cannot run containers at all, with any image.
- MikroTik says the hEX Refresh (EN7562CT) runs only 32-bit ARM v5 images, which
  ours is not (it needs v7): not for this image.
- It needs a disk. The image is a 49 MB download and 47 MiB on disk once
  unpacked, so the router's internal flash (16 to 128 MB on most models) is not
  the place: use a USB stick or an NVMe/SATA disk. MikroTik recommends an
  external disk of about 100 MB/s.
- RAM: RouterOS showed the container at 3 to 4 MiB when started by hand, and 35
  MiB after a boot, with six downloads running. The CHR's free licence holds
  every interface to 1 Mbit/s, so a line at full speed was not measured: expect
  more. RouterOS itself takes a share of the router's RAM that differs by model:
  read `free-memory` in `/system/resource/print` before you start. The routers
  usually named for containers are arm64 ones (hAP ax2 and ax3, RB5009,
  CCR2004) and arm ones (hAP ac2 and ac3); that list is from MikroTik users, not
  from a check of ours: your own `architecture-name` decides.
- RouterOS 7. The redirect used below (`socksify`) is in RouterOS since 7.20.

### Enable containers (once)

The `container` package is an extra package: download `container-<version>.npk`
for your architecture and version from MikroTik's download page, copy it to the
router (WinBox Files, or `scp`), and reboot. The router installs it at the boot.

```routeros
/system/reboot
/system/package/print       # container is in the list
```

Then switch containers on in the device mode. It is a protection against
somebody turning them on from the network: RouterOS asks for a physical act.

```routeros
/system/device-mode/update container=yes
```

It prints a countdown (`turn off power in 3m36s`). Within that time pull the
power of the router and plug it back (on a CHR: stop the virtual machine and
start it again). MikroTik's page says the reset button
works on a router that has one; only the CHR was checked here. After the start:

```routeros
/system/device-mode/print     # container: yes
/disk/format pcie1 file-system=ext4 label=data
```

(`/disk/format` is the spelling on 7.25.2; format the disk in WinBox, Disks, if
your RouterOS does not know it.)

### Network for the container

A virtual ethernet pair joins the container to a bridge of its own, and the
router masquerades what leaves it:

```routeros
/interface/veth/add name=veth1 address=172.17.0.2/24 gateway=172.17.0.1
/interface/bridge/add name=containers
/ip/address/add address=172.17.0.1/24 interface=containers
/interface/bridge/port/add bridge=containers interface=veth1
/ip/firewall/nat/add chain=srcnat action=masquerade src-address=172.17.0.0/24 comment=containers
```

The router needs a DNS server of its own to pull an image:
`/ip/dns/set servers=1.1.1.1`. Without one the pull fails with `check registry
failed: resolving error`.

### Install: pull from ghcr

The image pulls without an account.

```routeros
/container/config/set registry-url=https://ghcr.io tmpdir=pcie1/pull
/container/envs/add list=gl key=GHOSTLANE_PROXY_LISTEN value=0.0.0.0
/container/envs/add list=gl key=GHOSTLANE_PROXY_USER value=lan
/container/envs/add list=gl key=GHOSTLANE_PROXY_PASS value=<a password of your own>
/container/envs/add list=gl key=GHOSTLANE_SUBSCRIPTION value=<subscription URL>
/container/mounts/add list=gl src=/pcie1/gl-data dst=/data
/container/add remote-image=ghostlane-project/ghostlane-cli:<version> interface=veth1 root-dir=pcie1/gl name=ghostlane logging=yes start-on-boot=yes envlist=gl mountlists=gl cmd="run --connect DE --mode proxy"
/container/print              # wait for S (stopped): the image is pulled
/container/start ghostlane
```

The number after the colon is the version: take the newest release. `cmd`
replaces the image's `run`: it is the same arguments as in
[Containers](cli.md#containers), `--connect` takes a country, a label or a
number. The proxy listens on every address of the container, which
Ghostlane allows only with a user and a password: the three variables above.
The state (your list, the selection, the device id) is the mount: it stays when
you remove the container and add it again.

Put the subscription URL in quotes.

### Install: from a file

Where the router cannot reach ghcr, take the image to a computer that can
(Docker or Podman), save the platform of your router and copy the file to the
router's disk (`scp`, or WinBox Files):

```sh
docker pull --platform linux/arm64 ghcr.io/ghostlane-project/ghostlane-cli:<version>   # linux/amd64, linux/arm/v7
docker save ghcr.io/ghostlane-project/ghostlane-cli:<version> -o ghostlane-cli.tar
```

The file is about 43 MB for arm64 and arm/v7, 50 MB for amd64. Then, in place
of the `remote-image=` of the step above (the envs, the mount and the network
are the same):

```routeros
/container/add file=pcie1/ghostlane-cli.tar interface=veth1 root-dir=pcie1/gl name=ghostlane logging=yes start-on-boot=yes envlist=gl mountlists=gl cmd="run --connect DE --mode proxy"
/container/print
/container/start ghostlane
```

The CHR (amd64) took the file and ran it. The arm64 and arm/v7 files were saved
the same way but not run.

### Read the log and the state

The image is distroless: it has no shell, `/container/shell ghostlane` answers
`no shell found`. Two ways to see what Ghostlane does:

```routeros
/log/print where topics~"container"                        # logging=yes sends its output to the router's log
/container/shell ghostlane cmd="/usr/bin/ghostlane status" no-sh timeout=15
/container/shell ghostlane cmd="/usr/bin/ghostlane list" no-sh timeout=15
```

The log says `up: DE test (vless)` once a line is connected. `status` is
the same as `ghostlane status` anywhere else: the line, the selection, the
proxy address. A start can begin with `list ... fetch: io: Host is
unreachable` while the veth comes up; the next try succeeds.

### Send a device's traffic into it

**A device with a proxy setting.** The container's port is on the container's
address (172.17.0.2), which the LAN does not see. Publish it on the router's LAN
address (here 192.168.88.1):

```routeros
/ip/firewall/nat/add chain=dstnat action=dst-nat dst-address=192.168.88.1 dst-port=1080 protocol=tcp to-addresses=172.17.0.2 to-ports=1080 comment=ghostlane-proxy
```

A device's proxy is then SOCKS5 or HTTP at `192.168.88.1:1080` with the user and
the password of the variables (`curl -x socks5h://lan:<password>@192.168.88.1:1080 …`
and `curl -x http://lan:<password>@192.168.88.1:1080 …` both went through the
line; without the password the proxy refuses).

**A device with no setting: the router's `socksify`.** RouterOS 7.20 and newer
can redirect TCP connections of chosen devices to a SOCKS5 server, with no
setting on the device:

```routeros
/ip/socksify/add name=gl socks5-server=172.17.0.2 socks5-port=1080 connection-timeout=10 disabled=no
/ip/socksify/set 0 socks5-user=lan socks5-password=<the password of the variables>
/ip/socksify/disable 0
/ip/socksify/enable 0
/ip/firewall/filter/add chain=input action=accept protocol=tcp dst-port=952 src-address=192.168.88.0/24 comment=socksify
/ip/firewall/nat/add chain=dstnat action=socksify socksify-service=gl protocol=tcp dst-port=80,443 dst-address-type=!local src-address=192.168.88.10 comment=socksify-lan
```

The device `192.168.88.10` now reaches ports 80 and 443 of the internet through
the line, with nothing set on it (a connection of that device to a test address
came out of the line's server). Notes:

- The user and password are needed because Ghostlane refuses a proxy on a
  non-loopback address without them. RouterOS 7.25.2 has `socks5-user` and
  `socks5-password` on `/ip/socksify`; MikroTik's page for it does not name them.
  A record changes only after `disable` and `enable` (a number, not the name,
  goes to `set`, `disable` and `enable`).
- The `input` rule is needed if your `input` chain drops what is not yours: the
  redirected connections arrive at the router's port 952. Without it, with a
  drop rule behind it, the device's connections timed out. Put it before the
  drop.
- TCP only. A device's DNS (UDP) and everything on UDP go out the router's own
  way, not through the line. The line sees addresses, not names: the device
  resolves them first. That includes HTTP/3: a browser tries UDP 443 first
  where a site offers it, and those packets do not take the line. A browser
  falls back to TCP when UDP 443 does not answer, so dropping UDP 443 from
  those devices in the router's `forward` chain keeps their browsing on the
  line (the rule itself was not run in this check).
- It does not carry connections to private addresses (192.168.x.x, 10.x.x.x…):
  the router logs `cannot socksify LAN destination` (add `/system/logging/add
  topics=socksify action=memory` to see it) and the connection is closed.
- The redirect does not wait for the container: with the container stopped, the
  device's connections on those ports hang and fail. They do not leak out the
  router's own way.
- `src-address` is the matcher. One device was tested.

### Update

A new release is a new tag. The container, its envs and its state stay:

```routeros
/container/stop ghostlane
/container/set ghostlane remote-image=ghostlane-project/ghostlane-cli:<version>
/container/repull ghostlane
/container/start ghostlane
/container/shell ghostlane cmd="/usr/bin/ghostlane version" no-sh timeout=15
```

A move from 1.0.472 to 1.0.503 kept the list and the selection and the line came
up again. For a container made from a file, remove it and add it again with the
new file.

### What does not work

- **Ghostlane as the router's gateway** (`--mode tun`, a routing table with the
  container as the next hop). The container accepts forwarded packets but sends
  them straight back, outside the tunnel: they loop between the router and the
  container until they die. Do not use it; use `socksify`.
- **UDP, DNS and IPv6** of the devices through the line (see `socksify` above).
- **Routers without arm, arm64 or x86** (see above), and routers whose only
  storage is the internal flash.
- A shell in the container.

## Copy one server from the app

The app, except on an iPhone, can hand a server to XKeen or Podkop, which then dial it themselves.
No Ghostlane on the router, and no failover between servers. Rooms and servers
behind a relay are not offered: they need Ghostlane.

1. In the app open **Settings**, then **My server lists**.
2. Press **Router** on the list.
3. Under the server, press **Link**, **sing-box** or **Xray**. The text is
   copied.
4. Paste it into your router's tool.

| Button | For |
|---|---|
| **Link** | Podkop's link mode. |
| **sing-box** | Podkop's outbound mode (a sing-box outbound). |
| **Xray** | XKeen on Keenetic (an Xray outbound, `"tag": "proxy"`). |

A button is missing where that program cannot run the server:

- a TUIC, AnyTLS, WireGuard, AmneziaWG or MASQUE server has only the **Link** button;
- no **sing-box** button for XHTTP, for VLESS encryption, for a line disguised as
  plain HTTP, and for a certificate the link pins or names (`pcs`, `vcn`);
- no **Xray** button for HTTP/2, and for a Hysteria2 server that skips the
  certificate check and has no pin.

Where the server needs a newer program, the button names it, for example
`Xray 26.3+` or `sing-box 1.14+`. The first packet in pieces (`fragment` in a link)
goes with the Xray form only; sing-box has settings of its own for it.

olcRTC rooms and relay lines have no router form: they need Ghostlane. A list
that hides its settings, and an encrypted one, has no **Router** button.
What you copy is the server's key: keep it to your own router.

## Without XKeen or Podkop

Any program that speaks SOCKS5 or HTTP proxy can use the port: on the router
itself, or, with the LAN address and a user and password set, from the LAN.

## Not covered

- a LuCI page and UCI settings for OpenWrt;
- OpenWrt packages in a feed (`opkg update` and `apk update` do not find
  Ghostlane yet: install the file);
- MikroTik: a package for RouterOS (it takes the container only), the container as
  a gateway, a check on a physical router;
- big-endian MIPS and 32-bit ARM routers.
