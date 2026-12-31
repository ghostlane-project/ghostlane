# Coming from Clash

What of your Clash or Mihomo setup Ghostlane takes, how to bring it over, and what it does not do yet.

## Bring your servers

Take whichever you have. Nothing has to be converted.

| You have | What to do |
| --- | --- |
| The address of your subscription | Copy it and press **Paste a link** |
| A `clash://install-config?url=…` link or its QR code | Paste it or scan it |
| A button **Import to Clash** on your provider's page | On Android press it and choose Ghostlane. On an iPhone or a computer copy its link and paste it |
| A `config.yaml` | **Open a file**, or copy its text and press **Paste a link** |

The address is the best of them: the list then refreshes by itself and brings its rules. A file is added once.

The same address goes on working in Clash. You can keep both apps, one of them connected at a time.

## What is taken

| In the Clash file | In Ghostlane |
| --- | --- |
| `proxies` | Servers of VLESS, VMess, Trojan, Shadowsocks, Hysteria2, TUIC, AnyTLS, WireGuard, AmneziaWG and MASQUE, under the names they have. Cloudflare WARP's MASQUE is listed and does not connect |
| `rules` | [Your provider's rules](routing.md#your-own-rules-and-your-providers), when the list comes from an `https://` address |
| `geox-url` | The provider's own site and address lists |
| `proxy-providers` | Not followed. Add its `url` as a list of its own |
| `dns`, `tun`, `hosts` and the ports | Not used. The app sets these by itself |

A rule sends a site to one of three places: through the tunnel, straight out, or nowhere. A rule that names a group goes where the group's first member does. `RULE-SET`, and rules by program, port or network, are left out; **Settings**, **Routing** says how many. On Windows the rules work in proxy mode, on Linux in rooms alone: [where it applies](routing.md#where-it-applies). The details are on [the providers' page](../providers/routing.md#rules-of-a-clash-config).

## What works in another way

- **One server at a time.** There are no groups that send one site to one server and another site to another. Everything that goes through the tunnel goes through the server you chose.
- **`url-test` and `fallback` groups** are not needed: [Smart connect](protocols.md#smart-connect) checks the server before it connects, tries the others when it does not answer, and moves you when it dies. **Lowest latency** connects the server that answers fastest.
- **Programs outside the VPN** are chosen in the app, not in a rule: [Apps outside the VPN](kill-switch.md#apps-outside-the-vpn).
- **A dashboard and an outside controller** are not there. Traffic, the time connected and the log are in the app.

## What Ghostlane does not have yet

- Snell, SSR, the first Hysteria, and SOCKS and HTTP proxies. Such servers of a file are left out of the list.
- Different servers for different sites at once.
- Ready rule sets by link (`rule-providers`).

If your list has only such servers, stay on Clash for now, or ask your provider for a line over one of the [protocols](protocols.md) above.

## What you get here

- [olcRTC](protocols.md#olcrtc-and-the-meeting-services), a tunnel inside a video call, and [Hysteria2 through a relay](protocols.md#hysteria2-through-a-relay).
- The same app on iPhone, Android, Android TV, Windows, Mac and Linux, free and with open source.
