# Link parameters

Everything the app reads from a link to a server, scheme by scheme.

A parameter that is not on this page is not read: the app connects without it. The ones other apps know are listed [at the end](#what-is-not-read). The link of an olcRTC room has [a page of its own](rooms.md).

## Writing a link

```text
<scheme>://<user or password>@<server>:<port>?<parameter>=<value>&<parameter>=<value>#<name>
```

- Write the scheme in small letters. The names of the parameters are read in any case: `serviceName`, `servicename`. In the links of TUIC, AnyTLS, WireGuard and MASQUE `-` and `_` in a name are also the same, or left out: `udp_relay_mode`, `udp-relay-mode`.
- Percent-encode the name and the values. In them `+` is read as a space: write `%2B`.
- In a password before `@` write `#` as `%23`, `?` as `%3F` and `%` as `%25`. `+` stays a plus there.
- The server is an address or a domain. IPv6 goes in brackets: `[2001:db8::1]`. The app looks a domain up before it connects, and uses it as the TLS name and the `Host` where the link names none.
- Without `#<name>` the server is shown by its address.

## VLESS

```text
vless://<uuid>@<server>:443?type=tcp&security=reality&sni=www.example.com&pbk=<public key>&sid=<short id>&fp=chrome&flow=xtls-rprx-vision#DE
```

| Parameter | What to write | If you leave it out |
| --- | --- | --- |
| `type` | The transport: `tcp` (or `raw`), `ws`, `httpupgrade`, `grpc`, `xhttp`, `http` (HTTP/2, or `h2`) | `tcp` |
| `security` | `reality`, `tls` or `none` | Reality where the link has `pbk`, otherwise TLS |
| `pbk`, `sid` | The Reality public key and short id | There is no Reality |
| `sni` | The TLS name. Reality does not connect without it | The server's own domain |
| `fp` | The browser the TLS hello looks like: `chrome`, `firefox`, `safari`, `edge`, `ios`, `android`, `360`, `qq`, `random`, `randomized` | `chrome` |
| `flow` | `xtls-rprx-vision` | No flow |
| `path`, `host` | For `ws`, `httpupgrade`, `http` and `xhttp` | `/` and the TLS name |
| `serviceName`, `authority` | For `grpc` | Empty |
| `mode` | For `xhttp`: `auto`, `packet-up`, `stream-up` or `stream-one`. For `grpc`: `multi` | `auto`; one stream |
| `extra` | For `xhttp`: Xray's `extra` as JSON, percent-encoded, with padding, `xmux`, `downloadSettings` and the rest, up to 16 KB ([what is read of it](#the-extra-of-xhttp)) | Xray's own defaults |
| `headerType` | For `tcp`: `http`, a disguise as plain HTTP. `host` and `path` go into it, several of them through a comma | No disguise |
| `alpn` | Over TLS: `h2%2Chttp%2F1.1`, the offer a browser makes. Not for `http` | `http/1.1` alone for `ws` and `httpupgrade`, what the transport needs for the others |
| `allowInsecure` | `1` does not check the certificate. Not with Reality, and not beside `pcs` or `vcn` | The certificate is checked |
| `pcs` | The SHA-256 of a certificate of your own, 64 hex characters, several through a comma. The app connects to these certificates only | No pin |
| `vcn` | The names the certificate may be for, through a comma, where they are not the `sni` | The `sni` |
| `spx`, `pqv` | For Reality: the path of the page it opens, and the server's ML-DSA-65 key. With `pqv` the app connects only to a server that proves it | No path; the server is checked by `pbk` |
| `fragment` | [The first packet in pieces](#the-first-packet-in-pieces) | One piece |
| `encryption` | VLESS Encryption, `mlkem768x25519plus.…`, as Xray prints it | The line has none |

What goes together:

- Reality runs over `tcp`, `grpc`, `xhttp` and `http`. Over `ws` or `httpupgrade` the server is listed and does not connect.
- `security=none` connects only to a server on a private network, such as `192.168.1.10`. To a public server use Reality, TLS or VLESS Encryption.
- Vision (`flow`) runs on `tcp` with Reality or TLS. With VLESS Encryption it runs on the other transports too, except `http`. Elsewhere the app drops it.
- `headerType=http` goes with `tcp` over Reality, over TLS or alone, and without Vision.
- `httpupgrade` with TLS is [WebTunnel](../guide/protocols.md#webtunnel).

### The extra of XHTTP

Copy `extra` from your panel as it is.

- A key the app does not know is passed over, as in Xray. The older names `sessionPlacement` and `sessionKey` are read too.
- The Host header is the link's `host`. A `Host` under `headers` is passed over.
- `downloadSettings` names a second address, the one the answers come from. The app reads its `address`, `port`, `security`, `tlsSettings` or `realitySettings`, and `xhttpSettings`. It has to be reached over XHTTP and be protected as the line is, and its certificate is always checked. `echConfigList` there is not supported. A line that breaks one of these rules is listed and says why when it is connected.
- With `mode=stream-one` the answers come the same way as the requests, and `downloadSettings` is not used.
- On iPhone and iPad a second address given as another domain name than the server's is left out, and the server's own address answers instead. An IP address works.

## Hysteria2

```text
hysteria2://<password>@<server>:443?sni=example.com&obfs=salamander&obfs-password=<password>&mport=20000-30000#DE · Hysteria2
```

`hy2://` is the same. Without a port it is 443. Where your server has user names, write `<user>:<password>@`.

| Parameter | What to write | If you leave it out |
| --- | --- | --- |
| `sni` | The TLS name | The server's own domain |
| `insecure` | `1` does not check the certificate. Not beside `pinSHA256`, `pcs` or `vcn` | The certificate is checked |
| `pinSHA256` or `pcs` | The SHA-256 of a certificate of your own, 64 hex characters, colons allowed. Safer than `insecure=1`: the app connects to that certificate only | No pin |
| `vcn` | The names the certificate may be for, through a comma, where they are not the `sni` | The `sni` |
| `obfs-password` | The obfuscation password, 4 characters or more | No obfuscation, whatever `obfs` says |
| `obfs` | `salamander` or `gecko` | `salamander` |
| `mport` | The ports to hop between: `20000-30000` or `443,8443-8445`. The same list may stand in place of the port | One port |
| `relay` | `dion:<room>`: go through a relay of that service ([List format](list.md#one-line-per-server)) | Straight to the server |
| `noises` | [Packets of noise](#the-first-packet-in-pieces) before the connection | No noise |
| `fm` | Xray's `finalmask` as JSON. Salamander, Gecko, noise and port hopping are read from it | Nothing |

The time between hops goes only into `fm`, in seconds, from 5 up; it is 30 when you do not set it: `{"udp":[{"type":"udphop","settings":{"remotePorts":"20000-30000","interval":"30"}}]}`, percent-encoded.

## Trojan

```text
trojan://<password>@<server>:443?sni=example.com&type=ws&path=%2Fws#DE · Trojan
```

Always over TLS. `type` is `tcp`, `ws`, `httpupgrade` or `grpc`. `sni`, `fp`, `alpn`, `path`, `host`, `serviceName`, `authority`, `mode`, `headerType`, `pcs`, `vcn`, `fragment` and `allowInsecure` are as in VLESS; `peer` is read as `sni`. Trojan over Reality, XHTTP, mKCP or QUIC is left out of the list; over HTTP/2 it is listed and does not connect.

## Shadowsocks

```text
ss://<base64 of method:password>@<server>:8388#DE
ss://<method>:<password>@<server>:8388#DE
```

| Kind | Methods |
| --- | --- |
| AEAD | `aes-128-gcm`, `aes-256-gcm`, `chacha20-ietf-poly1305`, `xchacha20-ietf-poly1305` |
| 2022 | `2022-blake3-aes-128-gcm`, `2022-blake3-aes-256-gcm`, `2022-blake3-chacha20-poly1305` |

The password of a 2022 method is a key in ordinary base64 with its `=`: 16 bytes for `aes-128`, 32 for the others. With the two `aes` methods several keys can be joined by `:`, eight at most. `aes-192-gcm` is listed and says when it is connected that the app does not support it. A line with another method or with a `plugin` is left out.

## VMess

`vmess://` and the base64 of one JSON object, with nothing after it: a `#name` there makes the app leave the line out. The name is `ps`.

```json
{"v":"2","ps":"DE · VMess","add":"203.0.113.9","port":"443","id":"<uuid>","aid":"0","scy":"auto",
 "net":"ws","host":"example.com","path":"/ws","tls":"tls","sni":"example.com","fp":"chrome"}
```

| Field | What to write | If you leave it out |
| --- | --- | --- |
| `add`, `port`, `id` | The server, its port and the user's id | The line is left out |
| `net` | `tcp`, `ws`, `httpupgrade` or `grpc` | `tcp` |
| `type` | For `tcp`: `http`, the disguise. For `grpc`: `multi` | No disguise, one stream |
| `host`, `path` | As in VLESS. For `grpc` the service name goes into `path`, the authority into `host` | `/` |
| `tls` | `tls` | No TLS |
| `sni`, `alpn`, `fp`, `pcs`, `vcn` | As in VLESS | `sni` is `host`, then the server |
| `allowInsecure` | `1` does not check the certificate | The certificate is checked |
| `scy` | `auto`, `aes-128-gcm` or `chacha20-poly1305` | `auto` |

## SOCKS5

```text
socks5://<user>:<password>@<server>:1080#DE
```

The login may be left out, or be the base64 of `user:password`. The app does not encrypt what goes to a SOCKS5 server and says so on its card, and Smart connect never picks one by itself.

## TUIC

```text
tuic://<uuid>:<password>@<server>:443?congestion_control=bbr&udp_relay_mode=native&sni=example.com#DE · TUIC
```

TUIC version 5, always over TLS on QUIC. The port has to be written.

| Parameter | What to write | If you leave it out |
| --- | --- | --- |
| `congestion_control` (or `congestion_controller`, `congestion`) | `bbr`, `cubic` or `new_reno` | `bbr` |
| `udp_relay_mode` | How UDP goes: `native`, QUIC datagrams, or `quic`, a stream for each packet | `native` |
| `zero_rtt_handshake` (or `reduce_rtt`, `zero_rtt`) | `1`: send early data, for a server that asks for it | No early data |
| `sni` (or `peer`) | The TLS name | The server's own domain |
| `alpn` | Several through a comma | `h3` |
| `allow_insecure` (or `insecure`, `skip_cert_verify`) | `1` does not check the certificate. Ignored beside `pcs` or `vcn` | The certificate is checked |
| `pcs` | The SHA-256 of a certificate of your own, as in VLESS | No pin |
| `vcn` | The names the certificate may be for, as in VLESS | The `sni` |
| `security` | `tls` or nothing | TLS |

The UUID may be written without its hyphens. A link of version 4 (a token and no UUID) is listed and says why when it is connected.

## AnyTLS

```text
anytls://<password>@<server>:443/?sni=example.com&fp=chrome#DE · AnyTLS
```

Over TCP, with TLS or REALITY. Without a port it is 443.

| Parameter | What to write | If you leave it out |
| --- | --- | --- |
| `security` | `tls` or `reality` | Reality where the link has `pbk`, otherwise TLS |
| `sni` (or `peer`) | The TLS name. Reality does not connect without it | The server's own domain |
| `fp` | The browser the TLS hello looks like, as in VLESS | `chrome` |
| `alpn` | Over TLS | Nothing from the link |
| `insecure` (or `allowInsecure`, `skip_cert_verify`) | `1` does not check the certificate. Not with Reality; ignored beside `pcs` | The certificate is checked |
| `pcs` | The SHA-256 of a certificate of your own, over TLS | No pin |
| `pbk`, `sid`, `spx`, `pqv` | For Reality, as in VLESS | There is no Reality |

## WireGuard and AmneziaWG

```text
wireguard://<private key>@<server>:51820?publickey=<server key>&address=10.0.0.2%2F32&allowedips=0.0.0.0%2F0%2C%3A%3A%2F0#DE · WireGuard
```

`wg://`, `awg://` and `amneziawg://` are the same. The port has to be written. Keys are base64 (percent-encoded or not) or 64 hex digits.

A whole `.conf` file can also stand in the link, as panels that serve the INCY app write it:

```text
amneziawg://<the whole .conf in base64>#DE · AmneziaWG
```

All four schemes take this form. The base64 is the URL-safe or the standard one, with or without `=`. The file is read as a [`.conf` file](../guide/add-servers.md#a-conf-file-and-a-vpn-key) is, and the name after `#` is the server's. A file with several `[Peer]`s names them as a `vpn://` key does.

A list that writes one WireGuard or AmneziaWG server twice, for example as a link and as a `vpn://` key, shows it once, under the first name. It is one server when the private key, the server's key, the preshared key, the address and port it is dialled at, `reserved` and the AmneziaWG values are the same. The tunnel address, DNS, MTU, keepalive and allowed IPs may differ.

| Parameter | What to write | If you leave it out |
| --- | --- | --- |
| `publickey` (or `peer_public_key`) | The server's public key. Required | The server does not connect |
| `presharedkey` (or `pre_shared_key`, `psk`) | The preshared key | None |
| `address` (or `ip`, `local_address`) | The device's addresses in the tunnel, through a comma: one IPv4 and one IPv6 are used | The app's own |
| `dns` | Addresses of the resolvers to ask through the tunnel, through a comma, up to 8. Names are passed over | Nothing from the link |
| `mtu` | 1280 to 1420; a value outside is brought to the nearer end | 1420 |
| `keepalive` (or `persistentkeepalive`, `persistent_keepalive`) | Seconds, or a range such as `22-30` | No keepalive |
| `reserved` | Three bytes, `1,2,3`, or their base64 | None |
| `allowedips` | What goes into the tunnel, through a comma, up to 256 | Everything |

A link with any of the following that changes something is an AmneziaWG server. The values are the server's: write them as it has them.

| Parameter | What to write |
| --- | --- |
| `jc`, `jmin`, `jmax` | Junk packets: how many, and their smallest and largest size |
| `s1` to `s4` | Padding of the messages |
| `h1` to `h4` | The message types: a number or a range `from-to` |
| `i1` to `i5` | The packets sent before the handshake, in AmneziaWG's notation, percent-encoded |
| `headerprotectionkey` | 32 bytes in base64. Then `s1` to `s4` are 12 or more each |
| `contentpaddingaddition` | Bytes: a number or a range |
| `rekeyaftertime`, `rekeytimeout`, `rejectaftertime`, `keepalivetimeout` | Seconds: a number or a range |
| `maxhandshakeattempts` | A number or a range |
| `randomtrailers`, `disablecookies` | `1`, `true`, `on` or `yes` to switch on |

A value that cannot be read leaves the server listed, and it says why when it is connected.

A `vpn://` link holds a `.conf` or AmneziaVPN's own key: see [add your servers](../guide/add-servers.md#a-conf-file-and-a-vpn-key).

## MASQUE

```text
masque://<user>:<password>@<server>:443?sni=example.com&alpn=h3#DE · MASQUE
```

The MASQUE that Xray serves, always over TLS. The port has to be written, and the login may be left out. The user name cannot hold a `:`.

| Parameter | What to write | If you leave it out |
| --- | --- | --- |
| `alpn` | `h3`, over UDP, or `h2` alone, over TCP | `h3` |
| `sni` (or `peer`) | The TLS name | The server's own domain |
| `path` | The request's path, beginning with `/` | The app's own |
| `host` | The request's `Host` | The TLS name |
| `headers` | A JSON object of texts, percent-encoded, up to 64 of them. Not `Host` or `Capsule-Protocol` | None |
| `allowInsecure` (or `insecure`) | `1` does not check the certificate. Ignored beside `pcs` | The certificate is checked |
| `pcs` | The SHA-256 of a certificate of your own | No pin |
| `security` | `tls` or nothing | TLS |

`security=warp`, Cloudflare WARP's MASQUE, is listed and does not connect.

## The first packet in pieces

`fragment` sends the first packet of the connection in several pieces. Some filters read the server's name in it and close the connection; whether pieces help depends on the network, so try it on the one your customers use before you send it to all.

```text
fragment=<length>,<pause>,<packets>,<most pieces>
```

| Part | What to write |
| --- | --- |
| Length | Bytes in a piece: `100` or `50-100`, up to 16384 |
| Pause | Milliseconds between pieces: `10` or `10-20`, up to 1000 |
| Packets | `tlshello` cuts the TLS hello only; `1-3` cuts the first three packets |
| Most pieces | May be left out. Up to 4096 |

For example `fragment=100,10,tlshello`. VLESS, Trojan, Shadowsocks and SOCKS5 links take it; in VMess it is a field of the JSON, `"fragment":"100,10,tlshello"`. A line without TLS or Reality has no TLS hello to cut: give it numbers. The same for all links of a list is asked for with [headers](headers.md#the-first-packet-in-pieces). Something the app cannot read here is dropped, and the line is dialled whole.

`noises=<type>,<packet>,<pause>` sends packets of noise before a Hysteria2 connection: `rand,10-20,10-16`.

## What the customer sees

- **Certificate not checked**: the link turns the check off (`allowInsecure=1`, `insecure=1` or `allow_insecure=1`) and gives no pin and no `vcn`.
- **Not encrypted**: SOCKS5, or VLESS with `security=none` and no VLESS Encryption.

## What is not read

The app connects without these, so a server that insists on one of them does not answer.

| In the link | What happens |
| --- | --- |
| `ech` | TLS connects without ECH |
| `noises` outside Hysteria2 | Not applied |
| `disable_sni`, `heartbeat` of TUIC, `fp` of TUIC and MASQUE | Not applied |
| `vcn` of AnyTLS and MASQUE | The certificate is checked against the `sni` |
| `type` of AnyTLS | It runs over TCP |
| AnyTLS's idle session settings | The app's own are used |

What the app knows it cannot do, it does not try: the server is listed and says why when it is connected. So it is with another `headerType`, an `extra` that is not a JSON object, a pin or a `pqv` that is not one, another mask in `fm` (Salamander over XHTTP with `alpn=h3` too), `type=kcp` and other unknown transports.

The command-line client reads links the same way and [connects fewer kinds](routers.md).
