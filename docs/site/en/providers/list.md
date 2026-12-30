# List format

What the body of your list may hold, with an example for every scheme.

The body is a list of links, one to a line, plain or base64. It can also be a whole config of another client.

The app takes at most 2000 servers from one list and leaves out a server that points at the customer's own device (such as `127.0.0.1`). It tells the customer what it left out. Serve the list over `https://`: for a plain `http://` address outside the customer's own network the app asks before adding it, and it sends no device headers over `http://`.

## One line per server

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

The text after `#` is the server's name; in an `olcrtc://` line it is the text after `$`. Which transports each kind may use, and the parameters each link takes, are on the [Protocols](../guide/protocols.md) page. A server that asks for a transport the app does not have says so at connect.

A Hysteria2 line may carry `relay=dion:<room>`:

```text
hysteria2://<password>@203.0.113.9:443?sni=example.com&relay=dion:<room>#DE · Relay
```

The app then reaches your ordinary Hysteria2 server through a relay it asks that service for. Only Ghostlane reads this, so give other apps a list without such lines. The app tries a relay line after your direct ones.

## olcRTC lines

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
- A service can stop letting guests in ([Protocols](../guide/protocols.md#olcrtc-and-the-meeting-services)).
- The app lists rooms above your other servers.

The server side of a room is [olcRTC](https://github.com/ghostlane-project/olcrtc), which you run yourself.

### The server's own key

Everyone who holds the room's key could answer in the room like a server. A server with olcRTC 0.22.0 or newer can prove that it is yours, and the link says whom to expect:

```text
olcrtc://ktalk?datachannel@acme.ktalk.ru/first#<key>%server-key=<server key>$DE · olcRTC
```

1. In the server's configuration set `crypto.identity_file` to a file name. The server makes the file on its first start.
2. Run `olcrtc -server-key server.yaml`. It prints the server's key, 64 hex characters.
3. Write it into the link behind the room's key, as above. Rooms in `##rooms:` take the key of their line.

The app then connects to that server only, and says so when another one answers. Keep a copy of the file: with a new one the server has another key, and the link has to change. Ghostlane before 1.0.564 reads past the server's key.

## Comment lines and spare rooms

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

## Whole configs

Xray's JSON (one config or an array), a sing-box config and a Clash config are read too, and the servers are taken out of them.
What is taken and what is left out is [below](#what-is-taken-from-a-whole-config); the rules of a Clash config become [routing](routing.md).

## What is taken from a whole config

The servers are taken out of a whole config, under the names the config gives them. The DNS, the inbounds and the routing of the other app are its own, and are not used. The text of such a config can be pasted too.

- A config that holds several servers is a group of the other app's. Its servers are listed one by one, without those the list also names on their own.
- A server is left out when a link could not say what it needs: a chain through another server, an HTTP disguise over TCP, mKCP, QUIC as a transport, a Shadowsocks plugin, ECH.
- VLESS encryption is read from an Xray config and from a Clash one, as it is from a [link](../guide/protocols.md).
- Of a Clash config the servers under `proxies` are read, anchors and merges (`<<`) included. Servers a `proxy-providers` entry points to are a list of their own: add its address.
- The `rules` of a Clash config fetched over `https://` become the list's routing. A routing profile sent with the list goes first where there are both. Names, words, patterns, `GEOSITE`, `GEOIP` and addresses are read. Each goes where its group's first member sends it: straight out for `DIRECT`, nowhere for `REJECT`, through the tunnel for the rest. Rules by program, port or network, `RULE-SET` and rules made of others are not read. **Routing** in Settings says how many were left out, and switches the list's rules off.
