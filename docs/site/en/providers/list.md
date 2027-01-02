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
tuic://<uuid>:<password>@203.0.113.9:443?sni=example.com#DE · TUIC
anytls://<password>@203.0.113.9:443?sni=example.com#DE · AnyTLS
wireguard://<private key>@203.0.113.9:51820?publickey=<server key>&address=10.0.0.2%2F32#DE · WireGuard
masque://<user>:<password>@203.0.113.9:443?sni=example.com#DE · MASQUE
vpn://<key of AmneziaVPN or 3x-ui>
olcrtc://ktalk?datachannel@acme.ktalk.ru/abcdefghijkl#<64 hex characters>$DE · olcRTC
```

The text after `#` is the server's name; in an `olcrtc://` line it is the text after `$`. Every parameter of every link, and the ones the app does not read, are on the [Link parameters](links.md) page. A server that asks for a transport the app does not have says so at connect.

A Hysteria2 line may carry `relay=dion:<room>`:

```text
hysteria2://<password>@203.0.113.9:443?sni=example.com&relay=dion:<room>#DE · Relay
```

The app then reaches your ordinary Hysteria2 server through a relay it asks that service for. Only Ghostlane reads this, so give other apps a list without such lines. The app tries a relay line after your direct ones.

## A .conf file

The body may be a WireGuard or AmneziaWG `.conf`, as plain text. Each `[Peer]` with an `Endpoint` is a server of its own, named by `# Name = …`, or else by a comment right above or right below `[Peer]`; with neither, by its host. A `vpn://` line may stand in a list too and gives every server it holds: [Add your servers](../guide/add-servers.md#a-conf-file-and-a-vpn-key).

## olcRTC lines

```text
olcrtc://<carrier>?<transport>@<room>#<key>$<name>
```

A server whose traffic rides inside a video call. The services, the server's own key and the `##` lines with spare rooms are on the [olcRTC rooms](rooms.md) page.

## A caption under a name

```text
vless://<uuid>@203.0.113.9:443?type=tcp&security=reality&sni=www.example.com&pbk=<public key>#DE?serverDescription=For%20video
```

Write `?serverDescription=` after the server's name, and your words stand under it in the list, where the protocol's name would be. Up to 60 characters, as plain text or in base64, percent-encoded like the name. A base64 shorter than 8 characters may be taken for a plain word: begin it with `base64:`. In a `vmess://` link they go into `ps`, in a whole Xray config into `meta.serverDescription`. An `olcrtc://` line takes no caption.

## What a list says of itself

Where you cannot send [headers](headers.md), write them into the list, one to a line:

```text
#profile-title: Example VPN
#profile-update-interval: 12
#support-url: https://example.com/help
happ://routing/onadd/<base64>
vless://…
```

- The names and the values are those of the headers, and where both are there the header wins. `sub-closed`, `sub-closed-until`, `x-hwid-…` and `Retry-After` work as headers only.
- A [routing](routing.md) link may stand on a line of its own.
- They are read in a list of links, plain or base64, that the app fetches from its address. Of two lines with one name the first counts, and at most 200 are read. Any other line with a single `#` is a comment.

## When you change the list

The app replaces the whole list at each refresh. What the customer had chosen is kept like this:

- **The chosen server.** A link is known by its address and port, so you can change its name, its id or its password. When the address changes, the app looks for the name it first got the server under. An `olcrtc://` line is known by its service, transport, room and key. A server that is not found again gives way to the first one of your list.
- **A pinned server** is known by its name and protocol. A new name loses the pin, and so does a new address of the list.
- Lines that share one address and port are told apart by their order: keep it.
- A new name or caption does not touch a connection that is up.
- So do not write what changes, such as the traffic left, into a server's name. On routers a customer connects by that name.

A new customer starts on the first server of the list, and on the first olcRTC room where there is one. Put your best server first.

Do not write `crypt=1` anywhere in the list's address: the app would then expect an encrypted answer and refuse a plain one.

## Whole configs

Xray's JSON (one config or an array), a sing-box config, a Clash config and a `.conf` are read too, and the servers are taken out of them. Send such a config as plain text: base64 is read only for a list of links.
What is taken and what is left out is [below](#what-is-taken-from-a-whole-config); the rules of a Clash config become [routing](routing.md).

## What is taken from a whole config

The servers are taken out of a whole config, under the names the config gives them: `name` in Clash, `tag` in Xray and sing-box, or `remarks` where the config holds one server or its tags say nothing (`proxy`, `proxy-1`). The DNS, the inbounds and the routing of the other app are its own, and are not used. A customer can also paste the text of such a config or open it as a file; it is then added once, does not refresh, and neither the rules of a Clash config nor the lists inside it are taken.

- A config that holds several servers is a group of the other app's. Its servers are listed one by one, without those the list also names on their own.
- VLESS, VMess, Trojan, Shadowsocks, Hysteria2, TUIC, AnyTLS, WireGuard and MASQUE servers are taken; AmneziaWG's values come from a Clash config (`amnezia-wg-option`) or an Xray one (`amnezia`). sing-box's WireGuard endpoints are read too. SOCKS and HTTP entries are left out; a SOCKS5 proxy can be sent as a `socks5://` link.
- A server is left out when a link could not say what it needs: a chain through another server, mKCP, QUIC as a transport, a Shadowsocks plugin, ECH.
- The rest comes with the server: `extra` of XHTTP, a header disguise, the mode of gRPC, a certificate pin (`pinnedPeerCertSha256`, Clash's `fingerprint`) and `skip-cert-verify`. An outbound that only cuts the first packet (`freedom` with `fragment`, named in `dialerProxy`) becomes the server's own [`fragment`](links.md#the-first-packet-in-pieces).
- VLESS encryption is read from an Xray config and from a Clash one, as it is from a [link](../guide/protocols.md).
- Of a Clash config the servers under `proxies` are read, anchors and merges (`<<`) included, and behind them those of the [lists inside it](#lists-inside-a-clash-config).
- The `proxy-groups`, `rules` and `rule-providers` of a Clash config fetched over `https://` send each site through the server of its group: [Rules of a Clash config](routing.md#rules-of-a-clash-config).

## Lists inside a Clash config

A Clash config fetched over `https://` may leave its servers to other lists, by `proxy-providers`. The app asks each `http` one at its own `https://` address and reads an `inline` one from the config. Their servers stand in the same list, behind the config's own, and come, stay and go with it.

- A list inside may be a Clash config or links, plain or in base64. Only its servers are taken: not its groups, its rules, its title and plan, nor the lists it names itself.
- The config's groups take these servers by `use`, `include-all` and `include-all-providers`, in the order Mihomo gives them. A list's `filter`, `exclude-filter` and `exclude-type` look at the names it came with, and a group's at the names `override` made of them.
- An address that does not answer keeps the servers it brought last, and the rest is refreshed. The app's log names such a list as the config does, and never its address. A list its provider closes with `sub-closed` loses its servers.
- A group all of whose servers are in a list that has not answered yet lets nothing through until it does. Its sites do not go past the VPN meanwhile, nor through another group.
- Of two servers with one name the later gets its list's name behind it: `Germany (Work)`.
- The whole is refreshed as often as the shortest `interval` asks, and at most once an hour.
- The request names Clash and not the device: `User-Agent: clash.meta/…`, or what the list's `header` or the config's `global-ua` says. Of `header` the app also sends `Authorization`, `Accept` and the names that begin with `X-`. No device id goes out, so a panel that counts devices refuses the request: add its list by itself.
- Left out and counted: `type: file`, an address at plain `http://`, `dialer-proxy`, `override-expr`, what is over 16 lists, and what is over 2,000 servers in all. Each list has its share of them: a long one does not push out a short one.
- The `ghostlane` command for Linux and routers takes only the servers under `proxies`.
