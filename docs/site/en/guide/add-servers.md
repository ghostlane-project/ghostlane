# Add your servers

Every way to get a server list into the app. You bring the list from your provider, and the app turns it into servers.

![The Add connection screen with the ways to add a list](../../pictures/add-en-dark.webp) ![The Add connection screen with the ways to add a list](../../pictures/add-en-light.webp)

If your provider's page has a Ghostlane button, press it. The app asks before it adds anything. Otherwise press <kbd>+</kbd> at the top of the first screen and choose:

| What you have | Press |
| --- | --- |
| A link to a server list, one server link (`vless://`, `hysteria2://`, `trojan://`, `wireguard://`, `vpn://` and others) or an olcRTC room link | **Paste a link** |
| A config made for another app: Xray JSON, sing-box JSON or Clash YAML | Copy the whole text and press **Paste a link**, or save it as a file and press **Open a file** |
| A WireGuard or AmneziaWG `.conf`, or a `vpn://` key | [The same two ways](#a-conf-file-and-a-vpn-key) |
| A QR code (phones) | **Scan a QR code**. The camera is on only on that screen. |
| A list saved as a file | **Open a file** |
| A TV or a device without a camera, and a phone in your hand | **From your phone**: scan the code with the phone on the same network, paste the link and press **Send** |
| Lists you added before | **Update server lists** fetches them again |

A link made for another app works too. Paste it as it is. If you used Clash or Mihomo until now, see [Coming from Clash](from-clash.md). On Android you can also share a link, or the text of a config up to 64 KB, from another app to Ghostlane.

A list added by its address also refreshes by itself while the app runs, at your interval or a shorter one your provider asks for. A refresh that fails keeps the old list. Text you pasted and files you opened are added once and do not refresh: when the provider changes them, add them again. To pass your list to another device, open **Settings**, **My server lists**, **QR/share** ([more](sharing.md#give-your-list-to-another-device)).

Pasting, scanning, opening a file or pressing a link only adds: your other lists stay as they are. Older versions of the app could save a copy of your servers to a file. When you open one, the app asks on its own (**Restore saved servers?**): restoring can replace servers you have, so do it only with a file you saved yourself.

One list brings at most 2000 servers, and none that points at your own device. The app says what it left out, and why. A list at an `http://` address outside your own network can be changed by anyone on the way: the app asks before adding it, and sends nothing about your device to it.

## Links from another app or a code

When a link comes from another app or from a scanned code, the app first asks **Add server list?** and shows where the list comes from. Nothing is fetched until you press **Add**.

![The question before a list is added: where it comes from, Cancel and Add](../../pictures/question-en-dark.webp) ![The question before a list is added: where it comes from, Cancel and Add](../../pictures/question-en-light.webp)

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
| `happ://crypt5/…` and other hidden links of Happ | Only their maker knows what is in them. The app sends such a link to the project's own server, which opens it only for providers who arranged that ([Privacy](../../../privacy.md)). |

The [command-line client](../../../cli.md) does not open `ghostlane://crypt2` links.

## A .conf file and a vpn:// key

For a WireGuard or AmneziaWG `.conf`, copy its whole text and press **Paste a link**, or press **Open a file**. Each `[Peer]` with an `Endpoint` is a server of its own. It is named by `# Name = …`, or else by a comment right above or right below `[Peer]`; with neither, by its host.

A `vpn://` key is pasted like a link. It may be AmneziaVPN's own, from which the app takes the WireGuard, AmneziaWG and Xray servers, or the one 3x-ui makes. A server with several ways to it gives several rows, the one in use first. A key of Amnezia's own service opens only in their app.

## What a list may hold

| Format | Notes |
| --- | --- |
| Links, one to a line | `vless://`, `hysteria2://` or `hy2://`, `trojan://`, `ss://`, `vmess://`, `socks://`, `socks5://`, `tuic://`, `anytls://`, `wireguard://` (or `wg://`, `awg://`, `amneziawg://`), `masque://`, `vpn://`, `olcrtc://`. Plain or base64. |
| WireGuard or AmneziaWG `.conf` | One server for each `[Peer]` with an `Endpoint`. |
| Xray config (JSON) | One config or an array of them, such as 3x-ui's `/json/…` or Remnawave's Xray JSON. |
| sing-box config (JSON) | The servers are taken out of it. |
| Clash config (YAML) | The servers, and the [groups and rules](routing.md#by-the-lists-rules) when the list comes from an `https://` address. |

From a config of another app only the servers are taken: VLESS, VMess, Trojan, Shadowsocks, Hysteria2, TUIC, AnyTLS, WireGuard, AmneziaWG and MASQUE. Its DNS, inbounds and routing are not used, and a server the app cannot use is left out without a message. The JSON has to be a whole config with its `outbounds`; one outbound on its own is not read. The details are on [the providers' page](../providers/list.md#what-is-taken-from-a-whole-config).

Which transports each link may use is on the [Protocols](protocols.md) page. A list the app can only partly read gives the servers it can read. The command-line client connects fewer kinds: see [the command line](../../../cli.md#what-a-list-may-hold).

A provider can name the list, show your traffic and end date, add buttons and notes, hide the address, send routing and move a blocked list to a new address. A provider may also close a list, or limit it to a number of devices. The list then shows no servers and says why.

## Remove a list or a server

To remove a list, press the trash button on the list's title row and confirm **Remove**. A server you added on its own has its own remove button on its card.

A provider: how to send all of this is on [the button and the link](../providers/button.md).
