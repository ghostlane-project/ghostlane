# For providers

How to give your customers Ghostlane: the button on your page, the list you serve, the headers you can send with it, and what your customers then see. [Back to the README](../README.MD). [По-русски](providers.ru.md).

Ghostlane is a client. It runs the list you serve. There is nothing to register and no provider id.

The app sends no statistics about your customers. It does ask the project's own server how full an olcRTC room is, by a one-way handle of the room's key, and it sends an encrypted link of another client there to be opened ([Privacy](privacy.md)).

## Start in five steps

1. **Serve your list at an `https://` address.** One address for each customer. A list made for another client usually works as it is.
2. **Try it.** In the app press **+**, then **Paste a link**. Check that your servers are there.
3. **Send a name and an end date**, the headers `profile-title` and `subscription-userinfo`. Remnawave sends both. 3x-ui sends the second; for the name, fill in the title in its subscription settings.
4. **Put a button on your page or in your bot.** Its link is `ghostlane://add/` and then the list's address.
5. **Tell your customers what to press.** Copy [the text at the end](#a-text-for-your-customers).

To check the headers, ask your list as the app does:

```text
curl -sD - -o /dev/null -A 'Ghostlane/1.0.544 (olcbox)' -H 'x-hwid: test-device' https://sub.example.com/abc123
```

A panel that counts devices counts this one too. Remove `test-device` afterwards.

## The button and the link

```text
ghostlane://add/<server-list URL>
```

The address goes in as it is, or percent-encoded. A tap opens the app on iPhone, Android, Android TV, macOS, Windows and Linux.

The app then asks **Add server list?** and shows the host of your address. Nothing is fetched until the customer presses **Add**. Say so in your instructions.

| Where | What to know |
| --- | --- |
| Windows | The app registers the link the first time it starts. |
| Linux | The app registers the link when it runs from its AppImage, so the link works after the app has been started once from that file. |
| A Telegram button | It takes web addresses only: put a page of yours behind it that leads to the link. |
| Any platform | The customer can copy the list's address and paste it in the app instead. On Android the address can also be shared to Ghostlane from another app. |

The other forms of the link are on the [Server lists](server-lists.md) page. A [button made for another app](server-lists.md#a-link-made-for-another-app) works too.

## Try your list

1. Paste the address in the app.
2. Count the servers against what you send. A server the app cannot read at all is left out, and the app does not list what it left out.
3. Press **Connect** on each kind of server. A server the app shows but cannot run says why.

The command-line client helps to find a bad line: `ghostlane add -`, then `ghostlane list` shows a note beside each line it cannot connect. It runs fewer kinds than the app ([below](#what-customers-on-the-command-line-and-routers-get)).

The usual reasons a server is left out:

- the link lacks a host or a port, or an `ss://` link names a plugin;
- a `trojan://` link with Reality;
- a `vmess://` link with an HTTP disguise over TCP, mKCP or QUIC;
- in a whole config, a chain through another server or a transport no link can say ([Server lists](server-lists.md#a-list-of-whole-configs)).

If an answer is not a list (and is not a refusal), the app asks once more with a browser's `User-Agent` and no `x-hwid`.

## List format

The body is a list of links, one to a line, plain or base64. It can also be a whole config of another client.

### One line per server

```text
vless://<uuid>@203.0.113.9:443?type=tcp&security=reality&sni=www.example.com&pbk=<public key>&sid=<short id>&flow=xtls-rprx-vision#DE
hysteria2://<password>@203.0.113.9:443?sni=example.com#DE · Hysteria2
hy2://<password>@[2001:db8::1]:443?sni=example.com#NL
trojan://<password>@203.0.113.9:443?security=tls&sni=example.com#US
ss://<base64 of method:password>@203.0.113.9:8388#FI
vmess://<base64 of the JSON that v2rayN shares>
socks5://<user>:<password>@203.0.113.9:1080#SE
olcrtc://ktalk?datachannel@acme.ktalk.ru/abcdefghijkl#<64 hex characters>$DE · olcRTC
```

The text after `#` is the server's name; in an `olcrtc://` line it is the text after `$`. Which transports each kind may use, and the parameters each link takes, are on the [Protocols](protocols.md) page. A server that asks for a transport the app does not have says so at connect.

A Hysteria2 line may carry `relay=dion:<room>`:

```text
hysteria2://<password>@203.0.113.9:443?sni=example.com&relay=dion:<room>#DE · Relay
```

The app then reaches your ordinary Hysteria2 server through a relay it asks that service for. Only Ghostlane reads this, so give other apps a list without such lines. The app tries a relay line after your direct ones.

### olcRTC lines

```text
olcrtc://<carrier>?<transport>@<room>#<key>$<name>
```

| Part | What to write |
| --- | --- |
| `<carrier>` | The meeting service, from the table below. |
| `<transport>` | How traffic rides inside the call, from the same table. |
| `<room>` | The room, in the form the table gives. |
| `<key>` | The key of your olcRTC server: 64 hex characters. |
| `<name>` | The server's name. Without it the room is the name. |

| Service | `<carrier>` | `<transport>` | `<room>` |
| --- | --- | --- | --- |
| Jitsi | `jitsi` | `datachannel` | `https://meet.example.com/room` |
| Sber SaluteJazz | `salutejazz` or `jazz` | `datachannel` | `<room id>:<password>` |
| VK Calls | `vkcalls` or `vk` | `vp8channel` | the call's join link, `https://vk.ru/call/join/<id>` |
| MTS Link | `mtslink` or `mts` | `vp8channel` | the meeting's link, `https://my.mts-link.ru/j/<owner>/<event>` |
| DION | `dion` | `vp8channel` | `https://dion.vc/event/<slug>`, or the slug alone |
| Kontur Talk | `ktalk` | `datachannel` | `<space>.ktalk.ru/<room>`, with or without `https://` |
| VK Teams | `vkteams` or `myteam` | `vp8channel` | `https://calls.myteam.mail.ru/join/<hash>`, or the hash alone |
| Bitrix24 | `bitrix24` | `datachannel` | `<portal>.bitrix24.ru/<alias>`, or the conference's link |

- Write the transport with no options after it. The app and the command-line client spell options differently.
- Yandex Telemost and WB Stream rooms (`telemost`, `wbstream`) are read from a list but not joined. The `seichannel` transport is not joined either.
- A service can stop letting guests in ([Protocols](protocols.md#olcrtc-and-the-meeting-services)).
- The app lists rooms above your other servers.

The server side of a room is [olcRTC](https://github.com/ghostlane-project/olcrtc), which you run yourself.

### Comment lines and spare rooms

Under an `olcrtc://` line you can add lines that begin with `##`:

```text
olcrtc://ktalk?datachannel@acme.ktalk.ru/first#<key>$DE · olcRTC
##rooms: acme.ktalk.ru/second, acme.ktalk.ru/third
##name: DE · olcRTC
##icon: 🇩🇪
```

| Line | What it does |
| --- | --- |
| `##rooms:` | Spare rooms, separated by commas or spaces. They must be on the same service, with the same key and transport. The app moves to one when the room in use stops working. |
| `##name:` | The server's name, instead of the one after `$`. |
| `##icon:` | A picture beside the name, when the name has none. |

Spare rooms work in the app on Android, iPhone and iPad and computers. The command-line client does not use them, and it shows each `##` line as a row it cannot connect.

A line that begins with a single `#`, such as `#name:`, has no effect in a list the app downloads. Name the list with `profile-title`.

### Whole configs

Xray's JSON (one config or an array), a sing-box config and a Clash config are read too, and the servers are taken out of them.
What is left out is on the [Server lists](server-lists.md#a-list-of-whole-configs) page; the rules of a Clash config become [routing](#routing-you-can-send-with-a-list).

## Names, Smart connect, countries and flags

Name your servers by these rules, and the app can move a customer to another one when a server is blocked.

**One server over several protocols.** Give the lines one name, and end the extra ones with one of these, exactly:

```text
DE
DE · Hysteria2
DE · XHTTP
DE · WebTunnel
DE · Relay
```

The dot is `·` (U+00B7) with a space on each side. **Smart connect** treats these five as one server and takes the first that works. If none does, it tries your other servers, those of the same country first, and an olcRTC room last.

**Country.** Begin the name with two capital letters as a word of their own (`DE`, `NL Amsterdam`), or put one flag in it (`🇩🇪 Germany`). Then, when a server dies, the app can try another server of the same country. `DE1`, a name with two different flags, or a country in words only has no country.

A customer can turn **Smart connect** off. How it works: [Protocols](protocols.md#smart-connect).

## Headers

Send these with the list, as HTTP response headers. "Console" means the command-line client, which is also what runs on [routers](routers.md).

| Header | Example | What the customer sees | App | Console |
| --- | --- | --- | --- | --- |
| `profile-title` | `Example VPN` or `base64:…` | The list's name. | yes | yes |
| `subscription-userinfo` | `upload=0; download=5368709120; total=107374182400; expire=1798675200` | Traffic used and allowed, and the end date. Bytes and Unix seconds, whole numbers. `total=0` is unlimited, `expire=0` is no end date. | yes | traffic only, when there is a limit |
| `profile-update-interval` | `12` | Nothing. How often the list is fetched again, in hours. [More below](#limits). | yes | yes |
| `support-url` | `https://example.com/help` | A support button. `http://` or `https://`. | yes | no |
| `profile-web-page-url` | `https://example.com` | A button to your site. | yes | no |
| `announce` | `Maintenance on Sunday` | A [note](#notices-the-block-and-reminders) under the list. | yes, not on iPhone | only in a refusal |
| `sub-info-text` | `Renew for a month` | A [block](#notices-the-block-and-reminders) under the list. | yes, not on iPhone | no |
| `sub-info-color` | `red`, `blue` or `green` | The block's colour. | yes, not on iPhone | no |
| `sub-info-button-text` | `Open` | The words on the block's button. | yes, see [platforms](#where-the-platforms-differ) | no |
| `sub-info-button-link` | `https://example.com/renew` | Where that button leads. | the same | no |
| `sub-expire` | `true` | The block says the list is ending. | yes, not on iPhone | no |
| `sub-expire-button-link` | `https://example.com/renew` | A **Renew** button beside it. | yes, see [platforms](#where-the-platforms-differ) | no |
| `notification-subs-expire` | `true` | A notice on Android before the list ends. | Android phones and tablets | no |
| `hide-settings` | `true` | The list's address is [not shown](#hiding-the-address-and-the-settings). | yes | no |
| `routing` | `happ://routing/onadd/<base64>` | Which sites go [direct or through the tunnel](#routing-you-can-send-with-a-list). | yes | no |
| `routing-enable` | `0` | Takes the routing back. | yes | no |
| `fallback-url` | `https://spare.example.com/abc123` | Nothing. A spare address for the list. `0` takes it back. | yes | no |
| `new-url` | `https://new.example.com/abc123` | Nothing. The list has moved. | yes | no |
| `new-domain` | `new.example.com` | Nothing. The same, a new host name only. | yes | no |
| `sub-closed` | `ended` | Why there are [no servers](#a-list-that-is-closed). | yes | yes |
| `sub-closed-until` | `1798675200` | Until when a paused list is closed. | yes | no |
| `x-hwid-max-devices-reached`, `x-hwid-not-supported`, `x-hwid-blocked`, `x-hwid-active` | `true` | A [device limit](#devices). | yes | yes |
| `Retry-After` (with status `503`) | `5` | Nothing. The list is [not ready yet](#a-list-that-is-not-ready-yet). | yes | no |

Read from an `https://` answer only: `sub-info-*`, `sub-expire*`, `notification-subs-expire`, `hide-settings`, `routing*`, `fallback-url`, `new-url`, `new-domain`. Over plain HTTP the list loads without them. `fallback-url`, `new-url` and `new-domain` must point to an `https://` address.

The app asks the spare address when your own does not answer during a refresh. It does not ask it when the list is first added.

## A list that is closed

When a list serves nobody, say why with one header, on any status:

| Header and value | What the customer reads |
| --- | --- |
| `sub-closed: ended` | **This list has ended. Ask your provider.** |
| `sub-closed: traffic` | **This list's traffic is used up. Ask your provider.** |
| `sub-closed: paused` | **Your provider has paused this list.** With `sub-closed-until` (Unix time in seconds) the date is added. |
| `sub-closed: suspended`, or any other word | **Your provider has closed access to this list. Ask your provider.** |
| `sub-closed: 0` | The same as no header. |

The list stays in the app under its name, with no servers. On Android and computers your `announce` stands in place of these words. `support-url` gives the customer the way to you. The first answer with servers and without the header opens the list again.

Send `announce` too if you have customers on the command-line client: without it they see only the word, such as `ended`.

Do not write the reason as the name of a server: the app would offer to connect to it.

## Devices

Every fetch of the list carries:

| Header | Value |
| --- | --- |
| `User-Agent` | `Ghostlane/<version> (olcbox)`. The command-line client sends `Ghostlane-cli/<version> (linux)`. |
| `x-hwid` | An identifier of this installation, the same on every fetch. It is not a hardware identifier ([Privacy](privacy.md)). |
| `x-device-os`, `x-ver-os`, `x-device-model` | The system, its version and the device's model. |

A panel that limits devices refuses with one header, on any status:

| Header | What the customer reads |
| --- | --- |
| `x-hwid-max-devices-reached: true` | **This list has no place for this device. Ask your provider.** |
| `x-hwid-not-supported: true` | **The provider could not read this device's id. Refresh the list; if it stays so, ask your provider.** |
| `x-hwid-blocked: true` | **Your provider has blocked this device. Ask your provider.** |

On Android and computers your `announce` replaces these words. Then the list shows no servers until a later answer gives them back. When several flags come, `x-hwid-blocked` is read first, then the limit.

A second form is read as well: a successful answer with `x-hwid-active: true` whose body is one link only, to `0.0.0.0` or an address of `192.0.2.0/24`. The reason is `announce`, or the link's name. `Device limit reached`, `Device blocked` and `HWID required` are recognised; any other reason reads as the limit. `x-hwid-active` with a real server in the body refuses nothing. `x-hwid-limit` may come too and is not needed.

These are the names Remnawave's device limit uses, so its stock settings need no extra rule for Ghostlane.

## A list that is not ready yet

A `503` with `Retry-After: <seconds>` is asked again after that time, also when the list is first added, as long as the waits come to 30 seconds at most. The command-line client does not wait.

## Notices, the block and reminders

**A note.** `announce` is at most 200 characters, plain or `base64:`. It stands under the list on Android and computers, and is hidden while the list is folded. `0` takes it down. A note that stops being sent stays.

**The block.** `sub-info-text` puts a coloured block under the list, at most 200 characters, shown as plain text. A button needs both `sub-info-button-text` (at most 25 characters) and `sub-info-button-link`, an `https://` address with no user name in it; it opens in the browser. The text, the colour and the button are one thing: each answer with `sub-info-text` replaces all of them. `0` or an empty value takes the block down.

**The end of the list.** With `sub-expire: true` the app takes the end date from `subscription-userinfo`. In the last three days, and after the end, the block says so in the app's own words, in place of yours. `sub-expire-button-link` adds **Renew**.

**A reminder on Android.** With `notification-subs-expire: true` the app posts a notice in each of the last three days, once a day. It needs the app to be open or connected, notifications allowed, and a list fetched within the last day. There is none on a television, iPhone or computers.

## Hiding the address and the settings

With `hide-settings: true` the app says **Details hidden by the provider** instead of the list's address. The list offers no share, no QR code and no **Router** button. A list without `profile-title` is then named "Server list".

This hides from the screen only. The list is on your customer's device, and whoever asks your address with the same link gets the same body.

A hidden link of another client (`happ://crypt5/…`) is opened only for providers who arranged it: the app sends the link to the project's own server, which returns a link the app can read. To hide an address yourself, use the next section.

## A link that hides your address

`ghostlane://crypt2/…` is your list's address encrypted for the app. You make it on your server, one for each customer:

```sh
php hide-link.php 'https://sub.example.com/abc'
python3 hide-link.py 'https://sub.example.com/abc'
```

The two programs are [`providers/hide-link.php`](providers/hide-link.php) and [`providers/hide-link.py`](providers/hide-link.py), some twenty lines each: copy the function into your bot. The link is about 200 characters, fits in a QR code and opens the app when tapped.

The app treats such a list as hidden: it shows **Encrypted link**, offers no router export, and shares the link, not the address. You do not need `hide-settings`. Only Ghostlane 1.0.544 and later opens these links; the command-line client does not. Give the plain address as well to customers who use other apps.

It stops the address being read or copied by hand. It is not a safe: a person who takes the app apart can open the link. If you sell by the device, keep counting [devices](#devices).

To write it in another language: the link is base64url, without padding, of `E | IV | text | tag`, where `E` is the public key of an X25519 pair made for this one link, `IV` is 16 random bytes, `text` is the address in AES-256-CBC with PKCS #7 padding, and `tag` is HMAC-SHA256 of `IV | text`. With `S` the X25519 secret of your pair and the app's key and `A` the app's public key, the AES key is `SHA-256("ghostlane-crypt2-enc" | S | E | A)` and the HMAC key `SHA-256("ghostlane-crypt2-mac" | S | E | A)`. The app's public key, in base64:

```text
wTJrFbsBqTQ+QwCODPXAPFMYMuVCopdNDJeWmvwnSjI=
```

## Routing you can send with a list

The `routing` header holds a link in Happ's spelling, `happ://routing/add/<base64>` or `happ://routing/onadd/<base64>`, where the base64 is the profile's JSON. It says which sites go direct, which through the tunnel and which are blocked, and can name your own geo files (`Geositeurl`, `Geoipurl`). `happ://routing/off` or `routing-enable: 0` takes it back.

The customer sees it under **From your provider** in **Routing** and can switch it off. The customer's own rules win.

3x-ui and Remnawave can both send it. What is read from a profile, the limits of geo files and where to set it in each panel: [routing profiles](providers/routing-profiles.md).

## Limits

| What | Limit |
| --- | --- |
| Size of the list | 8 MiB in the app, 4 MiB in the command-line client. |
| Time to answer | The app allows 3 seconds to connect and 8 seconds for a request; the command-line client 30 seconds in all. |
| Refresh | The app fetches a list every hour unless the customer chooses another time in **List updates**. Your `profile-update-interval` can only make it more often, and only while the app is running. The command-line client follows your header, or 24 hours. |
| While connected | The app also fetches the list through the tunnel. Let your list's server answer requests that come from your exit servers' addresses. |
| Notes and button | `announce` and the block: 200 characters; the button: 25. |

## What customers on the command line and routers get

The [command-line client](cli.md) runs on Linux servers and on [routers](routers.md). It takes:

- the list's name, traffic used and allowed, and every refusal;
- olcRTC rooms, VLESS with Reality, XHTTP and Hysteria2.

It lists but does not connect Trojan, Shadowsocks, VMess, SOCKS, and VLESS over WebSocket, gRPC or HTTPUpgrade (so WebTunnel). It does not use notes, the block, reminders, buttons, routing, spare rooms, `fallback-url`, `new-url` or `new-domain`, and it cannot open `ghostlane://crypt2` links.

A customer who has no use for the client can take one server at a time from the app to the router: [the app's router export](routers.md#copy-one-server-from-the-app).

## Where the platforms differ

| | iPhone | Android from Google Play | Android from the releases page, and computers | Command line, routers |
| --- | --- | --- | --- | --- |
| `announce` | not shown | shown | shown | only in a refusal |
| The block under the list | not shown | without its button | with its button | none |
| Your words in a refusal | the app's words instead | shown | shown | shown |
| Support and site buttons | shown | shown | shown | none |
| "Only blocked sites through the tunnel" mode | yes | yes | yes; on Windows in proxy mode, not on Linux | none |
| Another server when one stops working | yes | yes; not for a silent server in proxy mode | the same | yes, among the lines the customer picked |

These are store rules and what each system allows. For customers on iPhone, say what matters with `sub-closed` and the support button.

## A text for your customers

Copy it whole:

> 1. Install Ghostlane for your phone or computer: [downloads](https://github.com/ghostlane-project/ghostlane#readme).
> 2. Press the **Ghostlane** button on our page. When the app asks **Add server list?**, press **Add**.
> 3. If the app did not open, copy the link to your list. In the app press **+**, then **Paste a link**.
> 4. Choose a server and connect. The first time, allow the app to add a VPN.
> 5. If a server does not connect, refresh the list and try another.

More for customers: [How to use Ghostlane](support.md).

## A Remnawave page

[`providers/remnawave-subpage-config.json`](providers/remnawave-subpage-config.json) is a subscription page config with Ghostlane on `ios`, `android`, `androidTV`, `macos`, `windows` and `linux`. Its "add" button is `ghostlane://add/{{SUBSCRIPTION_LINK}}`. How to import it: [A Remnawave page](providers/remnawave.md).

A question, or something missing? [Open an issue](https://github.com/ghostlane-project/ghostlane/issues). Do not paste real list links there: they let anyone connect.
