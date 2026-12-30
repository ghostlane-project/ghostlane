# Routing you can send with a list

You can send rules that say which sites go direct and which through the tunnel.

The `routing` header holds a link in Happ's spelling, `happ://routing/add/<base64>` or `happ://routing/onadd/<base64>`, where the base64 is the profile's JSON. It says which sites go direct, which through the tunnel and which are blocked, and can name your own geo files (`Geositeurl`, `Geoipurl`). `happ://routing/off` or `routing-enable: 0` takes it back. The same links that begin with `incy://`, and the base64 alone, are read as well.

The customer sees it under **From your provider** in **Routing** and can switch it off. The customer's own rules win.

S-UI, 3x-ui and Remnawave can all send it. The fields of a profile, the limits of geo files and where to set it in each panel: [routing profiles](routing-profiles.md).

## An example

A profile that sends Russian sites direct, keeps one of your sites in the tunnel and blocks an ad network:

```json
{"Name":"Example VPN","GlobalProxy":"true",
 "DirectSites":["geosite:category-ru","bank.example.com"],"DirectIp":["geoip:ru"],
 "ProxySites":["video.example.com"],"BlockSites":["ads.example.com"],
 "LastUpdated":"1798675200"}
```

Encode it in base64 and put it behind `happ://routing/onadd/`.

## Rules of a Clash config

A list that is a Clash config, fetched over `https://`, brings its own `rules`. A `routing` header goes before them where there are both.

- Domains, suffixes, keywords, patterns, `GEOSITE`, `GEOIP` and addresses are read. Each goes where its group's first member sends it: direct for `DIRECT`, nowhere for `REJECT`, through the tunnel for the rest.
- End the rules with `MATCH`. With `MATCH` to a server or a group, what no rule names follows the customer's own mode, which is everything through the tunnel unless they chose another. With `MATCH,DIRECT`, or without `MATCH`, only what your rules send to a server goes through the tunnel, and the rest goes direct.
- Rules by program, port or network, `RULE-SET` and rules made of others are not read. When a rule for the tunnel is not read, the customer's own mode stays.
- `geox-url` with `geosite` and `geoip` names your own geo files, at `https://` addresses.
- With `mode: global` or `mode: direct` no rules are taken.

**Routing** in Settings says how many rules were left out, and switches the list's rules off.
