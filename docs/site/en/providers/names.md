# Names, countries and Smart connect

Name your servers so that the app can move a customer to another one when a server is blocked.

## One server over several protocols

Give the lines one name, and end the extra ones with one of these, exactly:

```text
DE
DE · Hysteria2
DE · XHTTP
DE · WebTunnel
DE · Relay
DE · TUIC
DE · AnyTLS
DE · WireGuard
DE · AmneziaWG
DE · MASQUE
```

The dot is `·` (U+00B7) with a space on each side. **Smart connect** treats these as one server and takes the first that works. Any other ending, such as ` · Trojan` or `-HY2`, makes a server of its own, and an olcRTC room is never joined with other lines.

Lines with exactly the same name are one server too, even at different addresses. Give different servers different names, such as `DE 1` and `DE 2`.

## The country

Begin the name with two capital letters as a word of their own (`DE`, `NL Amsterdam`), or put one flag in it (`🇩🇪 Germany`). Then, when a server dies, the app can try another server of the same country. `DE1`, a name with two different flags, or a country in words only has no country.

- Two capital letters at the start count before a flag. A short brand there is read as a country: `VP 🇩🇪` is the country `VP`.
- An emoji before the letters hides them: `⚡ DE` has no country.
- Write one code on all servers of a country. `UK` and `GB` are two countries to the app.

The customer sees the emoji at the start of a name as the server's picture. Without one, a name that begins with a country's code gets its flag. Such a server is also found by searching for the country. The protocol on the card comes from the link, not from the name.

## In what order the app tries

1. The line that worked last time, then the one the customer pressed.
2. The other protocols of that server: Reality, Hysteria2, TUIC, gRPC, WebTunnel, XHTTP, other VLESS over TLS, Trojan, AnyTLS, VMess, Shadowsocks, AmneziaWG, MASQUE, WireGuard, VLESS without TLS, and a relay last. The order of the lines in your list does not matter here.
3. Your other servers of the same country, then an olcRTC room of that country.
4. Servers of other countries, only when your list has no room for this one.

A session that is already running never moves to another country. How the check works: [Protocols](../guide/protocols.md#smart-connect).

A customer can turn **Smart connect** off, or choose **Lowest latency** for your list: the app then measures the list and takes the fastest server, whatever its country. It does not measure olcRTC rooms.

On routers the endings and this order do not count: [Routers and command-line customers](routers.md).
