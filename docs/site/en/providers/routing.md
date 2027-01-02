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

A list that is a Clash config, fetched over `https://`, brings its groups and its rules. The customer sees your groups on the first screen under **By the list's rules**, changes a group's server there, and sees which rule sent a site where ([how it looks to them](../guide/routing.md#by-the-lists-rules)). Nothing has to be changed in a config that works in Clash. How a panel makes such a config, and the smallest one that shows groups: [Groups of servers](groups.md).

| Of the config | What is read |
| --- | --- |
| `proxy-groups` | `select`, `url-test`, `fallback`, and `load-balance` with `consistent-hashing`, `sticky-sessions` and `round-robin`. Groups stand in groups up to eight deep. `default-selected`, `hidden`, `icon` (an `https://` picture), `use`, `include-all`, `include-all-proxies`, `include-all-providers`, `filter`, `exclude-filter`, `exclude-type`, `url`, `interval`, `timeout`, `tolerance`, `lazy`, `expected-status` |
| `proxy-providers` | `http` at an `https://` address, and `inline`. `filter`, `exclude-filter`, `exclude-type`, `interval`, `header`, `health-check` (`enable`, `url`, `interval`, `timeout`), and of `override` `additional-prefix`, `additional-suffix`, `proxy-name` and `skip-cert-verify`. Up to 16: [lists inside a Clash config](list.md#lists-inside-a-clash-config) |
| `rules` | `DOMAIN`, `DOMAIN-SUFFIX`, `DOMAIN-KEYWORD`, `DOMAIN-REGEX`, `DOMAIN-WILDCARD`, `GEOSITE`, `GEOIP`, `IP-CIDR`, `IP-CIDR6`, `DST-PORT`, `SRC-PORT`, `NETWORK`, `PROCESS-NAME`, `PROCESS-PATH` and their `-REGEX` and `-WILDCARD`, `RULE-SET`, `AND`, `OR`, `MATCH`, with `no-resolve`. The first that fits decides |
| `rule-providers` | `http` at an `https://` address, and `inline`; `yaml`, `text` and `mrs`; `domain`, `ipcidr` and `classical`. Up to 64, 20 MB each |
| `geox-url` | `geosite` and `geoip`: your own geo files, at `https://` addresses |

- Left out, and the rest works: `relay` groups, `SUB-RULE`, `NOT`, `IP-ASN`, `SRC-` and `IN-` rules, `DSCP`, `UID`, and `proxy-providers` of `type: file` or with `dialer-proxy` or `override-expr`. On an iPhone rules by program are left out too, and a group holds up to 200 servers of the list.
- A `filter` that repeats a repeat, such as `^(a+)+$`, is not run: there may be more ways to try it than there is time. The group or the list inside that has it is left out.
- A server over an `olcrtc://` link, or Hysteria2 through a relay, cannot stand in a group: each check of it would take a place in a call. One that a list inside brings stands among the servers alone.
- Until a rule set has been downloaded, sites that no rule names go through a server and not directly, and the app connects anew once the set is here.
- A customer may choose one server for everything. Your rules then go by their target alone: `DIRECT` is direct, `REJECT` is nowhere, the rest is the tunnel. Rules by program, port or network, `RULE-SET` and rules made of others do not act in that case, and with `MATCH,DIRECT`, or without `MATCH`, only what your rules send to a server goes through the tunnel.
- With `mode: global` or `mode: direct` neither groups nor rules are taken: the list is its servers, one for everything.
- A `routing` header goes before the config's rules where there are both and one server is chosen.

**Routing** in Settings says how many rules were left out, and switches the list's rules off.
