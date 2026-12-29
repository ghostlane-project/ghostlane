# Server lists

How a server list gets into Ghostlane, which links it opens and what a list may hold. [Back to the README](../README.MD).

You bring the list; the app turns it into servers.

## Add a list

Press **+**, then choose:

| Button | What it takes |
| --- | --- |
| **Paste a link** | A list's address, one server link, or the text of a whole config. |
| **Scan a QR code** | The code your provider shows you (on phones). |
| **Open a file** | A server list or settings saved in a file. |
| **From your phone** | Shows a code: scan it with your phone and paste the link there (Android TV, and devices without a camera). |

On Android you can also share a link to Ghostlane from another app.

When a link comes from another app or from a scanned code, the app first asks **Add server list?** and shows where the list comes from. Nothing is fetched until you press **Add**.

A list added by its address is kept up to date. **Update server lists** in the same menu fetches all of them again.

## One-tap links

A provider's page or bot can hand over a link that opens the app:

```text
ghostlane://add/<server-list URL>
ghostlane://add?url=<server-list URL>
```

The first is the one to use. The address goes in as it is, or percent-encoded. Links made under the app's former name still work.

## A link made for another app

A button made for another app works too, pasted or scanned. Such a link is the list's address with that app's name in front of it, and Ghostlane reads the address out of it:

```text
happ://add/<address>
clash://install-config?url=<address>
sing-box://import-remote-profile?url=<address>
```

The same goes for the links of v2RayTun, Streisand, Hiddify, INCY, V2Box, v2rayNG, Stash, Shadowrocket and the forks of Clash. The address is read on your device and asked of nobody but the list's own host. What comes back has to be a list the app reads.

On Android a press on a button made for v2rayNG, Hiddify, sing-box, Clash, Clash Meta or FlClashX can open Ghostlane, and Android asks which app when there are several. On an iPhone and on a computer copy such a link and paste it.

## Hidden and encrypted links

| Link | What happens |
| --- | --- |
| `ghostlane://crypt2/…` | A list whose address the provider hid for Ghostlane. Open, paste or scan it like any other. The app shows **Encrypted link** instead of the address, shares the link and never what is in it, and offers no router export. |
| `happ://crypt5/…` and other hidden links of Happ | Only their maker knows what is in them. The app sends such a link to the project's own server, which opens it only for providers who arranged that ([Privacy](privacy.md)). |

The [command-line client](cli.md) does not open `ghostlane://crypt2` links. How a provider makes one is in the [provider's guide](providers.md#a-link-that-hides-your-address).

## What a list may hold

| Format | Notes |
| --- | --- |
| Links, one to a line | `vless://`, `hysteria2://` or `hy2://`, `trojan://`, `ss://`, `vmess://`, `socks://`, `socks5://`, `olcrtc://`. Plain or base64. |
| Xray JSON | One config or an array of them, such as 3x-ui's `/json/…` or Remnawave's Xray JSON. |
| sing-box config | The servers are taken out of it. |
| Clash config (YAML) | The servers and the rules. |

Which transports each link may use is on the [Protocols](protocols.md) page. A list the app can only partly read gives the servers it can read.

The command-line client connects fewer kinds: see [cli.md](cli.md#what-a-list-may-hold).

## A list of whole configs

The servers are taken out of a whole config, under the names the config gives them. The DNS, the inbounds and the routing of the other app are its own, and are not used. The text of such a config can be pasted too.

- A config that holds several servers is a group of the other app's. Its servers are listed one by one, without those the list also names on their own.
- A server is left out when a link could not say what it needs: a chain through another server, an HTTP disguise over TCP, mKCP, QUIC as a transport, a Shadowsocks plugin, ECH.
- VLESS encryption is read from an Xray config and from a Clash one, as it is from a [link](protocols.md).
- Of a Clash config the servers under `proxies` are read, anchors and merges (`<<`) included. Servers a `proxy-providers` entry points to are a list of their own: add its address.
- The `rules` of a Clash config fetched over `https://` become the list's routing. A routing profile sent with the list goes first where there are both. Names, words, patterns, `GEOSITE`, `GEOIP` and addresses are read. Each goes where its group's first member sends it: straight out for `DIRECT`, nowhere for `REJECT`, through the tunnel for the rest. Rules by program, port or network, `RULE-SET` and rules made of others are not read. **Routing** in Settings says how many were left out, and switches the list's rules off.

## What a provider can send with a list

A provider can name the list, show your traffic and end date, add buttons and notes, hide the address, send routing and move a blocked list to a new address. All of this is in headers of the list's answer: see [For providers](providers.md).

A provider may also close a list, or limit it to a number of devices. The list then shows no servers and says why.
