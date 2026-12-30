# Link parameters

Everything the app reads from a link to a server, scheme by scheme.

A parameter that is not on this page is not read: the app connects without it. The ones other apps know are listed [at the end](#what-is-not-read). The link of an olcRTC room has [a page of its own](rooms.md).

## Writing a link

```text
<scheme>://<user or password>@<server>:<port>?<parameter>=<value>&<parameter>=<value>#<name>
```

- Write the scheme in small letters. The names of the parameters are read in any case: `serviceName`, `servicename`.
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

- **Certificate not checked**: the link turns the check off (`allowInsecure=1` or `insecure=1`) and gives no pin and no `vcn`.
- **Not encrypted**: SOCKS5, or VLESS with `security=none` and no VLESS Encryption.

## What is not read

The app connects without these, so a server that insists on one of them does not answer.

| In the link | What happens |
| --- | --- |
| `ech` | TLS connects without ECH |
| `noises` outside Hysteria2 | Not applied |

What the app knows it cannot do, it does not try: the server is listed and says why when it is connected. So it is with another `headerType`, an `extra` that is not a JSON object, a pin or a `pqv` that is not one, another mask in `fm` (Salamander over XHTTP with `alpn=h3` too), `type=kcp` and other unknown transports.

The command-line client reads links the same way and [connects fewer kinds](routers.md).
