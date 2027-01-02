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

The address is the best of them: the list then refreshes by itself and brings its rules. A file is added once, and only the servers written in it are taken.

The same address goes on working in Clash. You can keep both apps, one of them connected at a time.

## A config of your own

One file with your rules and the addresses of two or three subscriptions works too:

```yaml
proxy-providers:
  Home: {type: http, url: "https://home.example.com/sub/<key>", interval: 43200}
  Work: {type: http, url: "https://work.example.net/sub/<key>", interval: 43200}
proxy-groups:
  - {name: Auto, type: url-test, include-all-providers: true}
  - {name: Office, type: select, use: [Work]}
rules:
  - DOMAIN-SUFFIX,corp.example.net,Office
  - MATCH,Auto
```

- Put the file where it has an `https://` address that nobody else knows, and add that address. The addresses of your subscriptions are in it, and each of them is a key.
- The servers of all the subscriptions stand in one list and are refreshed together. One that does not answer keeps the servers it brought last.
- Opened as a file, or pasted as text, such a config brings only the servers written in it. Its groups, its rules and the lists it names stay out.

What else is read of them: [lists inside a Clash config](../providers/list.md#lists-inside-a-clash-config).

## What is taken

| In the Clash file | In Ghostlane |
| --- | --- |
| `proxies` | Servers of VLESS, VMess, Trojan, Shadowsocks, Hysteria2, TUIC, AnyTLS, WireGuard, AmneziaWG and MASQUE, under the names they have. Cloudflare WARP's MASQUE is listed and does not connect |
| `proxy-groups` | Groups of servers: `select`, `url-test`, `fallback` and `load-balance`, groups inside groups too |
| `rules` | Which group opens which site, in the order of the file |
| `rule-providers` | Ready sets of rules by link, downloaded and kept fresh |
| `geox-url` | The provider's own site and address lists |
| `proxy-providers` | The servers of each address come into the same list, and groups take them by `use` and `include-all` |
| `dns`, `tun`, `hosts` and the ports | Not used. The app sets these by itself |

Groups and rules come with a list from an `https://` address. The details are on [the providers' page](../providers/routing.md#rules-of-a-clash-config).

## Your groups

A list with groups gets a card of its own above its servers: **By the list's rules**. It shows each group and the server it uses now.

- Press a group to choose another of its servers. It changes at once, with no reconnect, and is remembered.
- A group that chooses by itself says **Auto** and the server it took. Choose one by hand and it stays there until you press **As the list decides**.
- **Measure** asks every server of the group how fast it answers.
- **What goes where** lists the sites your apps open, with the server each went through and the rule that decided. Press a site to send it another way.

The servers stand below the card as in any list. Choose one of them and everything goes through it; press the card to go back to the groups. More on [which sites go through the VPN](routing.md#by-the-lists-rules).

## What works in another way

- **Groups of your own** need no file. [Services by country](services.md) sends each service through a country of its own, with the servers of any list.
- **One server for everything** needs no group. Press the server; [Smart connect](protocols.md#smart-connect) then checks it, and moves you to another when it dies.
- **Rules by program** work on Windows, Mac and Linux, and on Android 10 and newer by the name of the app's package. An iPhone tells no app what program a connection comes from. Whole programs are left outside the VPN in the app itself: [Apps outside the VPN](kill-switch.md#apps-outside-the-vpn).
- **A dashboard and an outside controller** are not there. Traffic, the time connected and the log are in the app.

## What Ghostlane does not have yet

- Snell, SSR, the first Hysteria, and SOCKS and HTTP proxies. Such servers of a file are left out of the list.
- `proxy-providers` of `type: file`, and those whose servers go through another one (`dialer-proxy`). They are left out.
- `SUB-RULE`, and rules by the sender's address, by an AS number or by DSCP. They are left out, the rest of the list works.
- A meeting room or Hysteria2 through a relay as a member of a group.

If your list has only such servers, stay on Clash for now, or ask your provider for a line over one of the [protocols](protocols.md) above.

## What you get here

- [olcRTC](protocols.md#olcrtc-and-the-meeting-services), a tunnel inside a video call, and [Hysteria2 through a relay](protocols.md#hysteria2-through-a-relay).
- The same app on iPhone, Android, Android TV, Windows, Mac and Linux, free and with open source.
