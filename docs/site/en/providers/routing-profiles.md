# Routing profiles: the full rules

What the app takes from a `routing` profile, rule by rule. The short form is on the [Routing page](routing.md). The headers are read by the app on Android, iOS and desktop; the command-line client and routers do not read them.

The `routing` header holds a link in Happ's spelling: `happ://routing/onadd/<base64>` or `happ://routing/add/<base64>`, where the base64 is the profile's JSON, and at most 32768 characters in all. INCY's spelling of the same links, `incy://routing/…`, and the base64 alone are read too. `happ://routing/off` takes a profile back that an earlier answer set, and so does `routing-enable: 0` (or `false`). An answer without either header leaves the list's routing as it was. A link that cannot be read says nothing, and the list keeps what it had. The headers are read only over https.

## The fields

| Field | What to write |
| --- | --- |
| `DirectSites`, `DirectIp` | What goes direct |
| `ProxySites`, `ProxyIp` | What goes through the tunnel |
| `BlockSites`, `BlockIp` | What is blocked |
| `GlobalProxy` | `true`, or absent: what no list names goes through the tunnel. `false`: it goes direct |
| `RouteOrder` | The order the lists are asked in, such as `block-direct-proxy`. Without it `block-proxy-direct` |
| `Geositeurl`, `Geoipurl` | Your own geo files, at `https://` addresses |
| `LastUpdated` | A whole number, such as a Unix time. A larger one than before has the geo files downloaded again |

Each of the six lists is a list of strings: `["example.com", "geosite:category-ru"]`. A plain domain covers its subdomains. Write the names of the fields with the same capitals. When a list is not a list of strings, the whole profile is not read, and the list keeps what it had.

## How each item is read

The app reads the profile into a plan of its own and keeps it with the list. A set the app has a list for is known by its name. Any other set is taken out of the profile's geo files, as described [below](#sets-from-your-geo-files).

| In the profile | What the app does |
| --- | --- |
| A region's sets in the direct lists, with `GlobalProxy` true: `geosite:category-ru` or `geoip:ru`, `geosite:category-ir` or `geoip:ir`, `geosite:cn`, `geosite:geolocation-cn` or `geoip:cn` | Takes the app's own bypass mode for Russia, Iran or China. Where the profile gives a file of its own (`Geositeurl`, `Geoipurl`), the file's set of that name is added to it. Sets of two regions at once name no mode. |
| Only Re:filter's sets (`geosite:refilter`, `geoip:refilter`) in the proxy lists, with `GlobalProxy` false | Takes the "only blocked sites" mode. |
| `GlobalProxy` false with any other set or rule in the proxy lists | Only what the profile names goes through the tunnel, and everything else connects directly. Until the sets are downloaded the customer's own mode stays, and so it does while anything of the proxy lists is missing or left out: that would connect directly. |
| Any other `geosite:` or `geoip:` set, with attributes too (`geosite:google@cn`), and `full:`, `keyword:` and `regexp:` items | Followed in the list they are in: blocked, through the tunnel or direct. At most 100 of each. |
| Plain domains and address ranges, with or without `domain:` | Become the list's own rules: blocked, through the tunnel or direct, at most 100 of each. A rule in two lists belongs to the one that is asked first. |
| `RouteOrder` | The order the three lists are asked in: `block-proxy-direct` unless the profile names another order of the three. |
| Private and local ranges, `geosite:private`, `geoip:private` | Always direct: a profile cannot block them or send them through the tunnel. No rule of their own under a mode or beside another rule: the app then sends every private range direct by itself. When they are all the profile leaves, the plan keeps the local network direct (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`), so it holds for a customer who sends everything through the tunnel too. |
| A region's whole top-level name in the direct lists, when that region's mode is taken: `domain:ru`, `domain:ir`, `domain:cn` | Nothing to add: the mode's own lists take every name under it. Anywhere else a whole top-level name is followed as the sets are. |
| A pattern with anything beyond groups, alternatives, classes, anchors and repeats, a direct or blocked range wider than a /8 (in IPv6, wider than a /16), `ext:` items, `geoip:!cn`, and items past the 100th | Not followed. The routing screen says how many were left out. |
| DNS settings, the hosts table, `FakeDNS`, `DomainStrategy` | Not read. |

The user's own rules win: a rule of the plan that the customer sent the other way is left out, and the customer's own mode stays when the plan names none, or names one the device does not have. The customer sees the plan on the routing screen under "From your provider", with the list's name, and can switch the list's routing off. The plan never changes what the customer saved: it is added only when the tunnel starts.

Android, iOS and desktop apply the plan within their [routing limits](../guide/routing.md#where-it-applies).

## Sets from your geo files

`Geositeurl` and `Geoipurl` say where the sets are. A profile that names no file means the usual ones, [v2ray-rules-dat](https://github.com/Loyalsoldier/v2ray-rules-dat). An address that is not `https://`, or has a login in it, is not asked, and its sets are left out.

- The app keeps only the sets the profile names. A file of 95 MB may be named: where its server answers `Range` requests and sends a strong `ETag`, as GitHub releases do, large sets nobody asked for are not even downloaded. A server without either is read through, up to 128 MB.
- The sets are downloaded after the list, through the tunnel when it is up. A connection never waits for them: it starts without them, and they apply from the next connection on.
- They are asked for again after a week, and at once when `LastUpdated` is later than it was. A file that has not changed costs one short answer. With the largest public site list a phone downloads about 43 MB, and again only after one of the profile's two files has changed. While the customer has the list's routing switched off nothing is asked for.
- A file that cannot be reached is tried again after ten minutes, then less and less often, at least every hour. One that was reached and is of no use (missing, over the limit, not a geo file) is left alone for up to a day.
- An address range wider than a /4 (in IPv6, a /8) inside a direct or blocked set is left out: such a file would send nearly everything past the tunnel, or nowhere.
- One profile may bring 2,000,000 names and 300,000 ranges. On iPhone it is 1,800,000 names and 120,000 ranges, and all together no more than 18,000,000 bytes, a name counted as 9, a range as 57, a keyword as 200 and a pattern as 16,384: a list of 1,774,040 names leaves room for about 35,000 ranges. At most 80,000 of the names may be keywords and patterns, 2,000 of them patterns, and all of the profile's sets together may take 120 MB as they stand in the files. A set that does not fit is left out whole. Sets for the tunnel are given room first, then the direct ones, then the blocked ones.
- In an olcRTC room on Android and iPhone the sets do not apply: a room takes the mode and the profile's plain rules, direct, proxied and blocked, in the profile's order.

The request for a file says `Ghostlane` and nothing else: not the customer, the device, the list or the sets.

The routing screen says how many sets are in use and how many are still to download, never which. The log says the same. For a list that [hides its settings](encrypted.md#hiding-the-address-and-the-settings), or an encrypted one, nothing on the screen or in the log tells which sets you use or where your files are.

## From a panel

Tried on 2026-12-01 with 3x-ui v3.12.0 and Remnawave 3.4.11, and on 2026-12-30 with S-UI 1.7.2. Each sends the profile to every app once it is set, and none until then.

| Panel | Where | What to know |
| --- | --- | --- |
| S-UI | Settings, the subscription tab: a line `routing: happ://routing/...` in the field "Custom HTTP Headers". | Restart the panel after a change. The profile goes to every client. |
| 3x-ui | Settings, the Happ section: the field "Routing rules" (`subRoutingRules`), filled by a preset or with a `happ://routing/...` link of your own. | Restart the panel after a change: the settings are read when it starts. The presets "Iran Bypass" and "China Direct" take the app's own modes. "Global Bypass Local Network" keeps the local network direct and leaves the customer's own mode. "Full Proxy" asks for nothing, so nothing is kept. Paste the link, not the profile's JSON: raw JSON in that field is sent as it is, and this app does not read it. |
| Remnawave | Subscription settings, a custom response header named `routing` with the link as its value. | It goes to every app. A response rule can send it to chosen apps only, by their `User-Agent`. Give the link as it is: a value put through the `rwEncodeBase64:` template arrives as `base64:...` and is not read. |

To take a profile back, clear the field or send `happ://routing/off`. In 3x-ui, switching "Enable routing" off does not take it back: the panel still sends the profile to every app, and says the switch is off only to Happ (`Routing-Enable: 0`), and only with "Happ Header Auto-Detection" on.
