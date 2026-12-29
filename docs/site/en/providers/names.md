# Names, countries and Smart connect

Name your servers so that the app can move a customer to another one when a server is blocked.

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

A customer can turn **Smart connect** off. How it works: [Protocols](../guide/protocols.md#smart-connect).
