# Google Play store listing text

Read by scripts/play-listing.py: the first code block under each bold heading.
The store keeps every line break, so a paragraph is one line here.

**App name**

```
Ghostlane
```

**Short description**

```
A tunnel inside a video call. olcRTC, WebTunnel, Reality and Hysteria2 in one.
```

**Full description**

```
Ghostlane carries your traffic inside a video call.

Most tunnels are recognisable. On a network that inspects what passes through it and drops anything shaped like a VPN, they stop working: not because the encryption failed, but because the shape of the connection gave it away.

olcRTC is a different answer. It opens a WebRTC media session to a public meeting service, the same kind of call the network already carries all day, and moves your traffic inside it. What stays on the wire is a video call.

ROOMS, AND HOW FULL THEY ARE

An olcRTC relay holds a fixed number of slots, and a full room cannot take you. So the app asks each room how full it is and shows that in the list, before you pick one.

IT ALSO SPEAKS THE OTHER PROTOCOLS

A call-shaped tunnel costs bandwidth, and it is not needed until it is. The same app connects over the other protocols too, and you move between them as the network around you changes:

• WebTunnel, which looks like a visit to an ordinary website
• VLESS with Reality, with XHTTP, or over TLS through a CDN
• Hysteria2 and TUIC, which run over QUIC
• Trojan, AnyTLS, VMess and Shadowsocks
• WireGuard, AmneziaWG and MASQUE, by a link or by the text of a .conf file

One app, because the moment you need the fallback is the worst possible moment to be installing another one.

BRINGING YOUR OWN SERVERS

Add a server list by pasting its link, scanning its QR code, or importing a file. A list made for another app works as it is: its servers, the captions under them, its settings and its rules. The app refreshes the list on a schedule you choose and remembers the server you last used.

Connecting routes the whole device through the server you picked, using Android's own VpnService. A list can also bring groups of servers with rules of their own. Apps you choose can stay outside the tunnel, and so can sites. The status screen shows the session's time and traffic.

A COUNTRY FOR EVERY SERVICE

One server for everything is one press. Or send each service through a country of its own: video through one, messages through another, your bank directly. It is all one connection, with the servers of any list you have. A change acts at once, with no reconnect, and a page shows what goes where: every site your apps open, the country it went through and why.

MEASURED IN THE OPEN

Ghostlane runs on an engine of its own, written in Rust. Its speed, its memory and the processor time it takes are measured on a computer for every release. The numbers are published together with the script that takes them, so that anyone can repeat the measurement:
ghostlane-project.github.io/benchmarks

On the phone, latency is measured where it can honestly be measured: through the tunnel for the connection you are on, and by ICMP or a TCP connect for a server you are not connected to. Where neither is possible the app says so instead of showing a number it guessed.

PRIVACY

No account, no analytics, no advertising identifier, no crash reporting service. Your server lists and the app's own log stay on the device and are never sent anywhere.

When the app refreshes a server list, it tells the list's provider which device it is: a random identifier the app makes the first time it needs one, the device model, and the system's name and version, so the provider can count the devices that use one server list. Nothing else about the device or its owner is sent.

Besides the server lists you add and the servers in them, the app makes a few small checks that carry nothing about you: whether the tunnel works and how fast it answers, which kind of connection gets through when a server offers several, and how full each olcRTC room is. The privacy policy names every address.

REQUIREMENTS

A server configuration from a VPN provider: a server-list URL, a QR code, or a pasted link. Ghostlane does not sell one and does not include one. Any provider that speaks the protocols above will work.

OPEN SOURCE

github.com/ghostlane-project/ghostlane
```
