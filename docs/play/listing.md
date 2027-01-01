# Google Play store listing text

Read by scripts/play-listing.py: the first code block under each bold heading.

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

Most tunnels are recognisable. On a network that inspects what passes through it
and drops anything shaped like a VPN, they stop working — not because the
encryption failed, but because the shape of the connection gave it away.

olcRTC is a different answer. It opens a WebRTC media session to a public
meeting service — the same kind of call the network already carries all day —
and moves your traffic inside it. What stays on the wire is a video call.

ROOMS, AND HOW FULL THEY ARE

An olcRTC relay holds a fixed number of slots, and a full room cannot take you.
So the app asks each room how full it is and shows that in the list, before you
pick one.

IT ALSO SPEAKS THE ORDINARY PROTOCOLS

A call-shaped tunnel costs bandwidth, and it is not needed until it is. The same
app connects over the standard transports too, and you move between them as the
network around you changes:

• WebTunnel, which looks like a visit to an ordinary website
• VLESS with Reality, and VLESS over TLS, including through a CDN
• XHTTP, WebSocket and gRPC
• Hysteria2, with Salamander obfuscation, and TUIC
• AnyTLS, Trojan, Shadowsocks and VMess
• WireGuard, AmneziaWG and MASQUE

One app, because the moment you need the fallback is the worst possible moment
to be installing another one.

BRINGING YOUR OWN SERVERS

Add a server list by pasting its link, scanning its QR code, or importing a
file. The app groups servers by where they came from, filters them by protocol,
remembers which exit you last used, and refreshes the list on a schedule you
choose.

Connecting routes the whole device through the exit you picked, using Android's
own VpnService. Apps you choose can stay outside the tunnel. The status screen
shows how long the session has been up and how much has gone through it.

MEASURED IN THE OPEN

The engine under the app is written in Rust. With every release its memory, its
speed and its processor time are measured on Linux beside other open engines.
The results, the script that makes them and what they do not show are at
ghostlane-project.github.io/benchmarks

MEASURING YOUR SERVERS

Latency is measured where it can honestly be measured: through the tunnel for
the connection you are on, and by ICMP or a TCP connect for a server you are not
connected to. Where neither is possible the app says so instead of showing a
number it guessed.

PRIVACY

No account, no analytics, no advertising identifier, no crash reporting service.
Your server lists and the app's own log stay on the device and are never sent
anywhere.

When the app refreshes a server list, it tells the list's provider which device
it is: a random identifier the app makes the first time it needs one, the device
model, and the system's name and version, so the provider can count the devices
that use one server list. Nothing else about the device or its owner is sent.

Besides the server lists you add and the servers in them, the app makes a few
small checks that carry nothing about you: whether the tunnel works and how fast
it answers, which kind of connection gets through when a server offers several,
and how full each olcRTC room is. The privacy policy names every address.

REQUIREMENTS

A server configuration from a VPN provider: a server-list URL, a QR code, or a
pasted link. Ghostlane does not sell one and does not include one. Any provider
that speaks the protocols above will work.

OPEN SOURCE

github.com/ghostlane-project/ghostlane
```
