# Protocols

Which protocols Ghostlane connects over, which engine carries each, and how the app moves between them. [Back to the README](../README.MD).

| Protocol | Carried by |
| --- | --- |
| olcRTC: a tunnel inside a WebRTC video call | the olcRTC client in the Rust core |
| VLESS + Reality, over TCP, gRPC or HTTP/2 (`type=http`) | the Rust core |
| [WebTunnel](#webtunnel): a tunnel that looks like a visit to an ordinary website | the Rust core |
| VLESS over TLS, incl. behind a CDN, over TCP, WebSocket, HTTPUpgrade or HTTP/2; a link's `allowInsecure` is honoured, and `security=none` is VLESS with no TLS | the Rust core |
| Hysteria2, with Salamander obfuscation or its newer form, Gecko | the Rust core |
| Trojan | the Rust core |
| Shadowsocks, AEAD and 2022 | the Rust core |
| VMess | the Rust core |
| SOCKS5, with a login or without; the app does not encrypt it | the Rust core |
| XHTTP | the Rust core |

A link that asks for something the app cannot carry is left out at import
rather than added as a server that can never connect: a Shadowsocks plugin or
stream cipher, Trojan over Reality, VMess over mKCP or QUIC, SOCKS5 over TLS.

A link may put a `/` between the port and the `?`, as Hysteria 2's own links do. A
Hysteria2 link with no port means 443.

Hysteria2 hops between the server's ports where the server says which: a link's
`mport=20000-30000` (or `443,8443-8445`), a list of ports where the port stands
(`443,20000-50000`), the `udphop` mask of its `fm=`, Clash's `ports` and
`hop-interval`, sing-box's `server_ports` and `hop_interval`, and Xray's
`udphop` mask or its older `quicParams.udpHop`. An interval under 5 seconds is
left out, and the core's 30 used. The CLI reads a link the same way.

A `vless`, `trojan` or `hysteria2` link may carry Xray's `finalmask` as JSON in
`fm=`, as 3x-ui writes it. Salamander, Gecko and port hopping are read from it. A
line whose server asks for another disguise, and a VLESS line with a transport
the app does not have (`type=kcp`), is listed, and says why when you connect it
instead of being tried without it.

A Hysteria2 link may ask to go through a relay:
`hysteria2://password@203.0.113.9:443?sni=example.com&relay=<service>:<room>`. The core asks the
named service for a relay each time it dials, and the server is an ordinary Hysteria2 server.
The room is as secret as the password. A link naming a service the app does not know, or no
room, says so instead of being dialled without the relay.
Where the system's resolver would be the tunnel's own (the iPhone, the desktop's and the CLI's
tunnel), the names on the way to the relay are asked of public resolvers, and in the app of your
network's too.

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

The table is the set the apps start. The iPhone runs the same core behind its
packet tunnel, and the lines it refuses are named under [On iPhone](#on-iphone);
the Linux command names its own set in [cli.md](cli.md#first-connection).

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
carries. Its relays hold a fixed number of slots, and the app shows how full
each room is before you join one. We maintain the engine at
[ghostlane-project/olcrtc](https://github.com/ghostlane-project/olcrtc); it has
our own UDP wire, multi-key support and metering.

olcRTC rides ten meeting services: Yandex Telemost, WB Stream, Sber SaluteJazz,
VK Calls, MTS Link, DION, Kontur Talk, VK Teams, Bitrix24 and Jitsi. A server list says which one each room is on, and
a provider that offers one exit over several of them shows up as a server per
service. SaluteJazz admits a guest to a call's data channels only, so its rooms
always run over `datachannel`; a VK Calls room is its call's join link and an
MTS Link room its meeting's, and both run over `vp8channel`; a DION room is its
event, written as the event's link or as the bare slug a list carries, and runs
over `vp8channel` too; a Kontur Talk room is its room's link, with or without
the `https://`, and runs over `datachannel`; a VK Teams room is its call's join link, or the bare hash, and runs over `vp8channel`; a Bitrix24 room is
its portal and alias, `<portal>/<alias>`, or the conference's link, and runs over `datachannel`.

A meeting service can stop letting guests in, and then no room on it opens, whatever the app.
In December 2026 that is so for VK Calls and for SaluteJazz.

An experimental
switch in the connection settings opens olcRTC's encrypted connection the way
Chrome does, for networks that refuse the WebRTC library's own.

## Several transports in one list

One server list usually carries several. The app groups them by provider,
filters by protocol, and remembers the exit last used.

Hysteria2 rides QUIC, and a carrier that throttles or drops UDP leaves it
connected and carrying nothing. On iOS the app asks the tunnel twice whether a
few hundred bytes reach a well-known endpoint, and on two failures moves to the
same exit over a transport that rides TCP: once per connect, never to another
exit, and it says so in the log.

## Smart connect

**Smart connect** checks before a connect instead, on every platform with a screen,
for a server published over several transports. Through each one it asks for a
`204` and then for 64 KB whole: Russian DPI lets a connection to a foreign
address carry its first 16 to 20 KB and then freezes it, so one small request
passes exactly where browsing then stalls. It takes the first transport that
passes, starting with the one that worked last time. One that is silent for two
and a half seconds has the next one checked beside it, three at a time at most,
so a blocked transport does not hold the connection up. It ends on olcRTC in the
same country. When only domestic sites answer, a mobile "whitelist" shutdown, it
goes to olcRTC first. A room on a service this version of the app does not join is
passed over. It never changes the country, and it can be turned off in the
server-list settings.

On the iPhone the check runs in the app, with a core of its own and no tunnel up,
so it is made when you press Connect and not when iOS starts the tunnel by itself.

The same switch covers a server that dies during a session, on Android and the
desktop. After two failed reconnects and half a minute without the server, with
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

## One engine at a time

One engine runs at a time. What hands it the packets is the platform's business,
and the platforms differ: the [platform matrix](building.md#platform-matrix)
says how.

## On iPhone

The iPhone's packet tunnel carries no sing-box and no Xray. One Rust library,
`ghostlane-core`, runs there behind `hev-socks5-tunnel`: its core carries VLESS
over Reality (TCP or gRPC), VLESS over TLS on WebSocket or HTTPUpgrade,
Hysteria2 and XHTTP with Reality, and its olcRTC client carries the rooms. A
line outside that set, or one the core refuses, is not started: the connect
fails with the reason. The cases are `IosCore.refusal` in the shared Kotlin
sources.
