# Protocols

Which protocols the app connects over, and how it moves from one to another when one stops working.

| Protocol |
| --- |
| olcRTC: a tunnel inside a WebRTC video call |
| VLESS + Reality, over TCP, gRPC or HTTP/2 (`type=http`) |
| [Relay](#hysteria2-through-a-relay): Hysteria2 that reaches its server through a meeting service |
| [WebTunnel](#webtunnel): a tunnel that looks like a visit to an ordinary website |
| VLESS over TLS, incl. behind a CDN, over TCP, WebSocket, HTTPUpgrade or HTTP/2; a link's `allowInsecure` is honoured, and `security=none` is VLESS with no TLS, only to a server on a private network or to one with VLESS Encryption |
| Hysteria2, with Salamander obfuscation or its newer form, Gecko |
| Trojan |
| Shadowsocks, AEAD and 2022 |
| VMess |
| SOCKS5, with a login or without; the app does not encrypt it |
| XHTTP |
| TUIC, AnyTLS, WireGuard, AmneziaWG and MASQUE: [how they differ](#tuic-anytls-wireguard-amneziawg-and-masque) |

Two of them are Ghostlane's own work. The [relay](#hysteria2-through-a-relay) was written here.
[olcRTC](#olcrtc-and-the-meeting-services) was begun by another project that has since closed:
we took it over, added meeting services to it and wrote its client anew in Rust. The rest are
the protocols servers everywhere speak.

A link that asks for something the app cannot carry is left out at import
rather than added as a server that can never connect: a Shadowsocks plugin or
stream cipher, Trojan over Reality or XHTTP, VMess over XHTTP, mKCP or QUIC, SOCKS5 over TLS.
So is a TUIC, AnyTLS, WireGuard or MASQUE link with no user or password where it needs one,
or with no port (AnyTLS means 443). One that has them and still asks for what the app cannot
do, such as TUIC version 4, Cloudflare WARP's MASQUE or a key that is none, is listed and
says why when you connect it.
Every parameter a link may have, and the ones the app does not read, are on
[Link parameters](../providers/links.md).

A link may put a `/` between the port and the `?`, as Hysteria 2's own links do. A
Hysteria2 link with no port means 443.

Hysteria2 hops between the server's ports where the server says which: a link's
`mport=20000-30000` (or `443,8443-8445`), a list of ports where the port stands
(`443,20000-50000`), the `udphop` mask of its `fm=`, Clash's `ports` and
`hop-interval`, sing-box's `server_ports` and `hop_interval`, and Xray's
`udphop` mask or its older `quicParams.udpHop`. An interval under 5 seconds is
left out, and the core's 30 used. The CLI reads a link the same way.

A `vless`, `trojan` or `hysteria2` link may carry Xray's `finalmask` as JSON in
`fm=`, as 3x-ui writes it. Salamander, Gecko, noise and port hopping are read from
it, and on lines over TCP the first packet in pieces (`fragment`). A line whose server asks for another disguise, and a VLESS line with a transport
the app does not have (`type=kcp`), is listed, and says why when you connect it
instead of being tried without it.

A VMess link with an older panel's `aid` above 0, or with a cipher such as `none`, `zero`
or `aes-128-cfb`, works where the server also takes VMess AEAD, which is what Ghostlane
speaks: it leaves `aid` out and asks for the `auto` cipher. A server that takes only the old
handshake does not answer.

A VLESS link with `encryption=mlkem768x25519plus.…`, Xray's VLESS Encryption (Xray 25.8.29
and later), is dialled with it, with Reality, TLS or neither: such a line may use
`security=none` to a public server, and keeps its `flow` on the transports other than TCP too.
HTTP/2 still needs Reality or TLS and takes no `flow`. A value the core cannot read leaves that
one server refused; it is never dialled without the encryption. The router export offers such a
server as a link or in Xray's form, since sing-box has no VLESS Encryption.

A **SOCKS5** proxy (`socks5://user:password@host:port`, or `socks://` as v2rayN writes
it) is for a program that does the encryption itself, such as one that listens on this
device, or for a proxy on a network you trust. What the app sends to it is not
encrypted, the login included, and the server's card says so. It is connected when you
pick it; smart connect and the lowest-latency choice do not move you to one.

The table is what the apps connect with; a line the core refuses is not started,
and the connect says why. The Linux command names its own set in
[the command line](../../../cli.md#first-connection).

## TUIC, AnyTLS, WireGuard, AmneziaWG and MASQUE

Like the app's other protocols, these are written in Rust, in Ghostlane's own core.

| Protocol | What it is | Needs UDP |
| --- | --- | --- |
| TUIC (version 5) | A proxy over QUIC. The link says the congestion control, the way datagrams go and whether to send early data | yes |
| AnyTLS | A proxy over TCP, inside TLS or REALITY | no |
| WireGuard | A plain VPN tunnel. Its handshake is easy to recognise, so a network that filters can block it by that | yes |
| AmneziaWG | WireGuard disguised so that it is not recognised: junk packets, padding, headers of its own, packets before the handshake, and, in 3.x, header protection, random trailers and ranges of times. Every version up to 3.1 | yes |
| MASQUE | An IP tunnel inside HTTP/3 or HTTP/2, of the kind Xray serves. Not Cloudflare WARP's | over HTTP/3 |

Which one to choose is mostly a matter of what your server runs. Where a network lets no UDP
through, TUIC, WireGuard, AmneziaWG and MASQUE over HTTP/3 do not work; AnyTLS does, and so
does MASQUE with `alpn=h2`.

A WireGuard or AmneziaWG server comes from a link, the text of a `.conf`, or a Clash,
sing-box or Xray config; AmneziaWG's own values are read from a `.conf`, a link, a Clash or
Xray config, or a `vpn://` key: AmneziaVPN's own (the WireGuard, AmneziaWG and Xray servers
in it; a server with several ways to it gives several rows, the one in use first) or
3x-ui's. A key of Amnezia's own service opens only in their app.
[Add your servers](add-servers.md#a-conf-file-and-a-vpn-key) says how. Every parameter is on
[Link parameters](../providers/links.md#tuic).

## WebTunnel

A WebTunnel line goes to a web address: a domain of the server's operator, with a certificate
of its own, on port 443. The browser-shaped TLS connection is opened first, and an HTTP upgrade
on a secret path then turns it into the tunnel. Somebody watching the network sees HTTPS to a
website, and there is no borrowed name to check, as there is with Reality. It runs over TCP, so
it works where UDP is cut and Hysteria2 with it.

In a link it is VLESS with `security=tls` and `type=httpupgrade`:
`vless://<uuid>@<address>:443?security=tls&type=httpupgrade&sni=<domain>&host=<domain>&path=<path>&fp=chrome&alpn=h2%2Chttp%2F1.1#<name>`.
Any server that speaks VLESS over HTTPUpgrade behind TLS can serve it. The app shows such a
line as **WebTunnel**, with a filter of its own. The name is the one the Tor Project gave its
bridges of this shape; the app does not connect to Tor bridges.

A list that names one server's lines `DE`, `DE · Hysteria2`, `DE · WebTunnel`, `DE · XHTTP` and `DE · Relay`
gets all of them tried as one server by smart connect.

## olcRTC and the meeting services

olcRTC opens a WebRTC media session to a public meeting service and moves
traffic inside it, so what stays on the wire is a call the network already
carries. Its rooms hold a fixed number of seats. For the rooms of the project's own servers the app shows how full each one is
before you join. We maintain the engine at
[ghostlane-project/olcrtc](https://github.com/ghostlane-project/olcrtc).

olcRTC rides nine meeting services: Sber SaluteJazz, VK Calls, MTS Link, DION,
Kontur Talk, VK Teams, Bitrix24, Yandex Telemost and Jitsi. WB Stream rooms
are not carried: connecting to one says so. A server list says which one each room is on, and
a provider that offers one exit over several of them shows up as a server per
service. SaluteJazz admits a guest to a call's data channels only, so its rooms
always run over `datachannel`; a VK Calls room is its call's join link and an
MTS Link room its meeting's, and both run over `vp8channel`; a DION room is its
event, written as the event's link or as the bare slug a list carries, and runs
over `vp8channel` too; a Kontur Talk room is its room's link, with or without
the `https://`, and runs over `datachannel`; a VK Teams room is its call's join link, or the bare hash, and runs over `vp8channel`; a Bitrix24 room is
its portal and alias, `<portal>/<alias>`, or the conference's link, and runs over `datachannel`;
a Telemost room is its meeting's link, or the number in it, and runs over `vp8channel`.

A meeting service can stop letting guests in, and then no room on it opens,
whatever the app. That is so for VK Calls and SaluteJazz.

An experimental switch on the **Log** page (**Chrome-like olcRTC handshake**)
opens olcRTC's encrypted connection the way Chrome does, for networks that
refuse the WebRTC library's own.

## Hysteria2 through a relay

A meeting service keeps relay servers for the callers whose networks do not let them reach
each other. This line uses one: the app asks the service for a relay, and Hysteria2 goes through
it to your server. Your connection goes to an address of the meeting service, and the server sees
the relay's address, not yours. The requests to the relay are not encrypted, so a network that
reads them can find your server's address there. What you send is encrypted by Hysteria2.

`hysteria2://password@203.0.113.9:443?sni=example.com&relay=<service>:<room>`

- The server is an ordinary Hysteria2 server. Nothing is installed or changed on it.
- The core asks for a relay each time it dials. DION is the service it knows today.
- The room is as secret as the password.
- The service sees the address you connect from and how much traffic passes, not what is in it.
- A link that names a service the app does not know, or no room, says so. It is not dialled
  without the relay.
- The app tries such a line after the direct ones of the same server.

The app calls such a line Relay. It carries them since 1.0.559.

## Several transports in one list

One server list usually carries several. The app groups them by provider,
filters by protocol, and remembers the exit last used.

Hysteria2, TUIC, WireGuard, AmneziaWG and MASQUE over HTTP/3 go over UDP, and a
carrier that throttles or drops UDP leaves them connected and carrying nothing. On iOS the app asks the tunnel twice whether a
few hundred bytes reach a well-known endpoint. On two failures it moves, once
per connect, to a server that rides TCP (VLESS, AnyTLS, or MASQUE over HTTP/2): the same exit first, otherwise another
one of the same country in the same list, never another country. It says so in
the log.

## Smart connect

**Smart connect** (**Settings**, on at first) checks a server before a connect, in the app
on every system. Through each of its transports it asks for a
`204` and then for 64 KB whole: Russian DPI lets a connection to a foreign
address carry its first 16 to 20 KB and then freezes it, so one small request
passes exactly where browsing then stalls. It takes the first transport that
passes, starting with the one that worked last time. One that is silent for two
and a half seconds has the next one checked beside it, three at a time at most,
so a blocked transport does not hold the connection up.

When none passes, up to eight other servers of the same list are checked, those of the
same country first, and olcRTC comes last. Servers and rooms of other countries are tried only
when the server's own country has no room in the list. The app says which server it took.
When only domestic sites answer, a mobile "whitelist" shutdown, it
goes to olcRTC first. A room on a service this version of the app does not join is
passed over. A server with one transport that worked last time is connected without a check.

On the iPhone the check is made when you press **Connect**, not when iOS starts
the VPN by itself.

The same switch covers a server that dies during a session, on Android and the
desktop (the iPhone is below). After two failed reconnects and half a minute without the server, with
a network present, the app tries the other transports of the same exit, then the
other servers of the same country in the same list, then olcRTC of that country.
A candidate is checked by an engine of its own first, so a dead one costs a check
and not a reconnect, and all of it happens behind the tunnel the session keeps
up. The first line that carries traffic becomes the active one, and the app says
which. It never changes the country or the list, and nothing moves back by
itself.

On the iPhone the tunnel does this itself, because iOS suspends the app. When the
phone sends and nothing comes back, the tunnel asks its server through the line, and
after two questions without an answer it tries the others, up to twelve of them, one
after another. Once one answers, its own server is asked once more and keeps the
session if it is back: then it was the network that was gone. The app learns of a
move when you open it next, makes that server the active one and says which it is. A
session on the iPhone does not move into an olcRTC room, or out of one.

A server can also go quiet while everything on your device keeps running. Android
and the desktop notice that by the traffic of the tunnel: when it sends for ten
seconds and next to nothing comes back, the app asks the server for a page of a few
bytes through the line, and two questions in a row without an answer count as the
first failed reconnect. An idle device asks nothing. An olcRTC room is watched by
its own engine instead, and in proxy mode nothing counts the traffic, so there a
quiet server is not noticed.

The desktop differs in two things. olcRTC does not go first on a
whitelisted network: from behind its own tunnel the app cannot ask which kind of
network it is on, and "a network is present" means the machine still has a
default route of its own. And on Linux, where an olcRTC engine runs as root and
starting one asks for the administrator's password, no dialog is opened for a
move nobody asked for: a session on any other server goes only to servers whose
cores ask for nothing, and a session in a room moves only once that room's
engine has stopped, when its own restart is asking already.
