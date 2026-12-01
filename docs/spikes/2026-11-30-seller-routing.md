# Spike: a seller's routing profile, translated into Ghostlane's plan

Status: read-only research, 2026-11-30, tree `088a0b67`. No code was run. [V] = read on the cited line; [I] = inferred, from what is said.
`H:<n>` = line n of the saved copy of Happ's public documentation (`llms-full.txt`, English part). In this file a seller's "list" is the thing the app calls a server list.
Paths are under `sharedUI/src/commonMain/kotlin/org/olcbox/app/` unless they start with `docs/`, `cli/`, `scripts/`, `iosApp/`, `sharedUI/src/<platform>/`.

## 1. Happ's routing profile

### 1.1 Delivery forms

- HTTP response header `routing`, whose value is a `happ://routing/...` link: "For HTTP headers, the `routing` parameter is used" [V H:3888]. Example `routing: happ://routing/onadd/ewog...` [V H:4023].
- Line in the subscription body: "for subscription bodies, simply including the link is sufficient" [V H:3888]. Example: the same `happ://routing/onadd/...` as a line before the server lines [V H:4029].
- Other carriers the doc names: clipboard, deeplink, QR code [V H:3883-3885]. Links are made on a Happ site, `routing.happ.su` [V H:3879].
- `happ://routing/add/{base64}`: "Adds a profile to the profile list. The first added profile becomes active only after geo files are successfully downloaded. If a profile with the same name already exists, it is overwritten." [V H:3929]
- `happ://routing/onadd/{base64}`: "Adds and automatically activates a profile, even if other profiles are active. If a profile with the same name already exists, it is overwritten." [V H:3930]
- `happ://routing/off`: "Disable the routing function" [V H:3931].
- `{base64}` is "a JSON profile converted into a Base64-encoded text format" [V H:3933]. The doc does not say which alphabet or padding [I: its example has `=` padding, standard alphabet].
- `routing-enable: 0`: a separate header, or `#routing-enable: 0` as a body comment line: "A global parameter for disabling routing in the application" [V H:1208, H:1213-1236]. Only `0` is shown; what other values do is not said.
- Per list: "Every subscription ... now has its own isolated set of rules and routing profiles" [V H:3860]. Changes apply "only after a connection restart" [V H:3861]. Deleting a list deletes its profiles and cached geo files [V H:3862].
- Several profiles per list are possible (a "profile list"); a JSON-config list has 0 or 1, and its profile comes only with the list from the provider [V H:3868-3869]. For such a list the user cannot switch routing off, unless the provider sent the off command [V H:3871]; the doc's "Tunnel DNS" fields are local to the system tunnel [V H:3873].
- Error text: "Wrong data for import routing profile: The routing profile contains errors or invalid parameters." [V H:704-706]. Which errors, not said.

### 1.2 The profile's JSON fields

The doc gives two examples and no field table. Types below are read from the examples; "allowed values" and meanings are given only where the doc states them.

| Field | Type in example | Value in example | What the doc says |
| --- | --- | --- | --- |
| `Name` | string | `"China"` H:3976 | Identity: "If a profile with the same name already exists, its data is updated" [V H:4011]. Absent from the default profile. |
| `GlobalProxy` | string | `"true"` H:3945, H:3977 | Nothing beyond the example. Quoted string, not a boolean. Meaning of `"false"` not stated. |
| `RemoteDNSType` | string | `"DoH"` H:3946 | Nothing. The only other value shown anywhere is `"DoU"` (H:3981). |
| `RemoteDNSDomain` | string | `"https://cloudflare-dns.com/dns-query"` H:3947 | Nothing. |
| `RemoteDNSIP` | string | `"1.1.1.1"` H:3948 | Nothing. |
| `DomesticDNSType` / `DomesticDNSDomain` / `DomesticDNSIP` | string | `"DoH"`, `"https://dns.google/dns-query"`, `"8.8.8.8"` H:3949-3951; custom: `"DoU"`, `""`, `"8.8.8.8"` H:3981-3983 | Nothing. |
| `Geoipurl` / `Geositeurl` | string (URL) | `https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/geoip.dat` (and `geosite.dat`) H:3952-3953 | Nothing about semantics; the app "downloads" geofiles on import [V H:3911] and in the background, stopping after 3 minutes [V H:3894]. |
| `LastUpdated` | string | `""` H:3986 | "If the profile has a parameter "LastUpdated": "", and it contains a date in unix format that is higher than the previous value." [V H:4013]. The sentence has no main clause: what happens then is not stated. |
| `DnsHosts` | object name to address | `{"cloudflare-dns.com": "1.1.1.1", "dns.google": "8.8.8.8"}` H:3954-3957 | Nothing. Example shows it pins the names of the DoH servers. |
| `DirectSites` | array of string | `["geosite:cn", "geosite:geolocation-cn"]` H:3990 | Nothing beyond the name. Default profile: `[]`. |
| `DirectIp` | array of string | `["geoip:cn", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "224.0.0.0/4", "255.255.255.255"]` H:3991-3999 | Default profile holds the same six non-geo entries [V H:3959-3965]. |
| `ProxySites` | array of string | `["geosite:cn"]` H:4000 | Nothing. The example puts `geosite:cn` in both `DirectSites` and `ProxySites`; which wins is not said. |
| `ProxyIp` | array of string | `["geoip:amazon"]` H:4001 | Nothing. |
| `BlockSites` | array of string | `["geosite:ads"]` H:4002 | Nothing. |
| `BlockIp` | array of string | `["geoip:ads"]` H:4003 | Nothing. |
| `DomainStrategy` | string | `"IPIfNonMatch"` H:3967, H:4004 | Nothing. The base64 example uses `"AsIs"` (see 1.4). Xray's own words; the doc does not list values. |
| `FakeDNS` | string | `"false"` H:3968 | Nothing. |

- "The default profile contains basic settings used to fill in missing or incorrect parameters." [V H:3939]. So an absent or bad field takes the default profile's value: `GlobalProxy "true"`, DoH to `1.1.1.1` for remote and `8.8.8.8` for domestic, `FakeDNS "false"`, `DomainStrategy "IPIfNonMatch"`, the six private ranges direct [V H:3941-3969].
- The base64 example's keys are `RemoteDns` and `DomesticDns` (decoded in 1.4), where the structure section's keys are `RemoteDNSType/Domain/IP` and `DomesticDNSType/Domain/IP`. The doc does not say which spelling a client reads [V H:3946 vs the decoded example].
- Order of rules: the doc says nothing about block before direct before proxy, or any order [V: no such sentence in H:3850-4040]. Not answered.

### 1.3 Item syntax inside the six lists

Every form the doc shows (H:3941-4006):
- `geosite:<name>`: `geosite:cn`, `geosite:geolocation-cn`, `geosite:ads` (H:3990, H:4000, H:4002).
- `geoip:<name>`: `geoip:cn`, `geoip:amazon`, `geoip:ads` (H:3991, H:4001, H:4003).
- IPv4 CIDR: `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `169.254.0.0/16`, `224.0.0.0/4` (H:3992-3996).
- A bare IPv4 address: `255.255.255.255` (H:3997).

Not shown anywhere in the English doc: `domain:`, `full:`, `keyword:`, `regexp:`, a plain domain, an IPv6 prefix [V grep over H:1-4463 finds `domain:` only in `new-domain`, H:1475]. Whether Happ accepts them is not answered (the core is Xray, so [I] it takes Xray's forms; the doc does not say so).

### 1.4 One decoded example

The base64 in the `onadd` link (H:4023, same text at H:4029) decodes (python3 -I, base64 only, nothing executed) to:

```
{ "Name": "test", "GlobalProxy": "true", "RemoteDns": "", "DomesticDns": "",
  "Geoipurl": "", "Geositeurl": "", "DnsHosts": {},
  "DirectSites": [], "DirectIp": [], "ProxySites": [], "ProxyIp": [],
  "BlockSites": [], "BlockIp": [], "DomainStrategy": "AsIs" }
```

An empty profile: no rules, `GlobalProxy "true"`, no geo URLs.

### 1.5 Update and overwrite

- Same `Name` = update, not a second profile [V H:4011, H:3929-3930].
- Update: new geofiles download in the background; "the `Current` state remains unchanged"; when all arrive the old files are replaced and `Current` is overwritten with the import [V H:3913-3925].
- "Geo files are updated no more than once a week, even if the profile is updated every hour." [V H:4012]
- The doc does not say what a refresh does when the header is absent (keep or drop the profile). Not answered.

## 2. Ghostlane's routing today

### 2.1 Model

- One enum, `RoutingMode`: `Global`, `BypassRussia`, `BypassIran`, `BypassChina`, `BlockedOnly` [V data/model/RoutingSettings.kt:9-33]. English words for logs in RoutingSettings.kt:43-67; on screen in `composeResources/values/strings.xml:340-368` (on screen).
- `RoutingSettings`: `mode`, `verboseDebugLogs`, `olcrtcChromeDtls`, `directRules: List<String>`, `tunnelRules: List<String>`, `killSwitch` [V RoutingSettings.kt:75-112]. User rules win over the mode's lists [V :92-98].
- A user rule is one of two kinds only: `RoutingRule.Domain` (suffix, covers subdomains) and `RoutingRule.Cidr` (IPv4 or IPv6 prefix) [V net/RoutingRule.kt:13-24]. Parse: lowercase, `https://x/y`, `*.x`, ports stripped, IDN to `xn--` [V :27-58]; a domain needs at least two labels, so a bare TLD is refused [V :46]; a last label of digits is refused [V :50]; a CIDR takes any length 0..32 or 0..128, so `0.0.0.0/0` is a valid rule [V :63-72].
- No rule kind for: exact (`full:`) name, keyword, regexp, geo set by name, app or package, port, protocol, process [V: RoutingRule.kt has two subtypes only]. Per-app split tunnelling on Android is a separate setting (`splitTunnelMode`, `splitTunnelProxyApps`, `splitTunnelBypassApps`, `sharedUI/src/androidMain/kotlin/org/olcbox/app/vpn/service/OlcboxVpnService.kt:195-197`), not in the plan.
- Builder-level model `Routing`: `Global` or `Rules(ruleSetDir, directDns, policy, custom)` with policy `Tunnel`, `Bypass(region)`, `BlockedOnly`; `CustomRules(direct, tunnel)` [V net/Routing.kt:15-87]. A rule is in one list only; the tunnel list wins a clash [V :81-85].
- "Global with none of the user's direct rules" is built as `Global` whatever the tunnel rules say [V net/core/CoreRouting.kt:22-29].

### 2.2 Order of decisions in the core's config (Rust core)

`putRouting` [V net/core/CoreRouting.kt:52-80]: system DNS queries to the core's DNS; the core's direct resolver's own queries out; the private ranges direct (`XrayConfig.PRIVATE_RANGES`, net/XrayConfig.kt:56-60); user direct names; user direct addresses; user tunnel names; user tunnel addresses; the mode's lists direct. Everything else falls to the line (the first outbound) [V :46-50]. First match wins. `domainStrategy` is `AsIs` [V :55]. Blocked-only appends its listed names and addresses to the line and a last rule `0.0.0.0/0, ::/0` direct, with `IPIfNonMatch` [V net/core/CoreBlockedOnly.kt:77-91].
So: private ranges, then user direct, then user tunnel, then the mode. Direct beats tunnel only by position among user rules, but the app removes any entry from the other list when added [V RoutingSettings.kt:119-124].

### 2.3 "Blocked" outcome

None in the plan. The routing writes only two outcomes, `direct` and the line [V CoreRouting.kt:69-80, CoreBlockedOnly.kt:82-89]; no `block`/`blackhole` outbound in `net/core` or `cli/crates/gl-coreconfig` [V grep]. The only refusals are DNS answers: HTTPS queries get REFUSED for every name, and Re:filter's names in blocked-only get REFUSED for non-A types [V net/core/CoreDns.kt:140-144, CoreBlockedOnly.kt:111-115]. These are not user-addressable. Whether the Rust core binary supports a blackhole outbound: not established (the core is a separate binary, not in this tree).

### 2.4 Geo sets the app ships

Two forms of the same data, both pinned by hash:
- Go-core binary rule-sets, `sharedUI/src/commonMain/composeResources/files/rules/*.srs`: `geosite-category-ru`, `geosite-tld-ru`, `geoip-ru`, `geosite-category-ir`, `geoip-ir`, `geosite-cn`, `geosite-tld-cn`, `geoip-cn`, `refilter-domains`, `refilter-ips` [V net/RuleSets.kt:26-56, :75]. Hashes in `scripts/rule-sets.lock` (header and 10 lines, sources: SagerNet sing-geosite/sing-geoip, `refilter 01082026`) [V]; refreshed by `scripts/update-rule-sets.sh` [V RuleSets.kt:19].
- Text lists for the Rust core and the olcRTC engine, `composeResources/files/xray/*.txt` (one rule per line: 7,630 `domain:`, 266 `full:`, 3 `regexp:` lines in total [V grep -c]), plus `refilter.dat` [V net/XrayGeodata.kt:30-96]. Trimmed from v2fly's own releases by `tools/xray-geodata.sh` and pinned in `tools/xray-geodata.lock` [V XrayGeodata.kt:15-16, :19-28]. IPv6 prefixes are left out of the iOS inline lists [V :26-28].
- Regions: `ru` = category-ru + tld-ru + geoip-ru; `ir` = category-ir + geoip-ir; `cn` = cn + tld-cn + geoip-cn [V RuleSets.kt:77-82, XrayGeodata.kt:99-104].
- These are selected only through a mode. A rule cannot name a geo set; there is no general `geosite.dat` or `geoip.dat` and no `ads`, `amazon`, `geolocation-cn`, `private`, `google`, `netflix` set [V file list above]. The core gets no `.dat` on the phone, so no `geosite:`/`geoip:` in a config [V CoreRouting.kt:29-36]; only `refilter.dat` is read from a directory, on the tun session of Android [V net/core/CoreBlockedOnly.kt:24-29, androidMain/.../engine/RustEngineSession.kt:194-210].
- Size limit named in the code: the core counts names against a matcher budget of 250,000 per config [V XrayGeodata.kt:74-75]. A cap on the number of user rules: not found.

### 2.5 Where it is stored and how it reaches the core

- One copy per device: `LocationBundleV4.routing: RoutingSettings`, serial name `routing` [V data/model/LocationConfig.kt:726-728]; read and written by `getRoutingSettings`/`saveRoutingSettings` [V data/datasource/LocationsDatasource.kt:884-889]. It is global: not per list, not per session.
- Per-list state that already exists, keyed by the list's address in `SubscriptionSettings`: `lowestSubscriptionUrls`, `foldedSubscriptionUrls`, `pinnedLocations`, removed together with the list by `withoutSubscription` [V data/model/SubscriptionSettings.kt:74, :133, :223-230; LocationsDatasource.kt:788-790]. What a seller said lives in each entry's `SubscriptionMetadata` (`hideSettings`, `infoText`, ...) [V LocationConfig.kt:379-440].
- A session's list: `LocationEntry.subscriptionUrl` of the active entry [V LocationConfig.kt:558-559]; `bundle.activeLocationId` names the entry [V :706-709].
- Changing the settings restarts a running tunnel [V ui/features/home/HomeScreenModel.kt:414-420].
- Android: `OlcboxVpnService` reads `stored.routing` at start next to the active location [V sharedUI/src/androidMain/.../OlcboxVpnService.kt:640-651], builds `routingSettings.toRules(...)` with the physical network's resolvers [V :2164-2173] and `RustEngineSession.startRustLine` builds core.json with it (`CoreConfig.build`) [V androidMain/.../engine/RustEngineSession.kt:194-210]. Proxy mode refuses blocked-only [V same file :213].
- iPhone: `IosVpnManager` reads `getRoutingSettings()` at start [V sharedUI/src/iosMain/kotlin/org/olcbox/app/vpn/IosVpnManager.kt:502]; only `Global` and `BypassRussia` are mapped, every other mode becomes `Global` [V :575-587]; the user's own rules are not passed (`Routing.BypassRussia` has `CustomRules.NONE`) [V net/Routing.kt:42-48]. The iOS screen offers two modes and no rules card [V iosMain/.../MainViewController.kt:346-350, ui/components/ApplicationSettingsSheet.kt:775-830]. The Swift side takes only the written core.json and replaces the direct resolver placeholder [V net/core/CoreDns.kt:24-31; iosApp/PacketTunnel/DirectResolver.swift:42]; no plan logic in Swift [I: grep of `iosApp/PacketTunnel/*.swift` finds no rule handling beyond `directRules` text for rooms, OlcrtcEngine.swift:33].
- Desktop: `DesktopVpnManager` reads settings per start and builds `toRules(...)` when `needsRules` [V sharedUI/src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt:842-860, desktop/engine/RulesHome.kt:37]. Windows tun carries everything; the screen says to use proxy mode [V docs/routing.md:35, strings.xml:104]; Linux applies only to rooms [V docs/routing.md:36].
- olcRTC rooms: the engine takes "these go direct" only (`direct_rules` text of `domain:`, `full:`, CIDR); `keyword:` and `regexp:` make it refuse the start [V net/OlcrtcDirectRules.kt:66-79]; a tunnel rule can only remove an entry from a region's list [V :46-50].
- CLI (Rust, `cli/`): no plan. "The CLI has no routing modes", core.json as under Global, and rooms get `PRIVATE_DIRECT_RULES` [V cli/crates/gl-coreconfig/src/lib.rs:7; cli/src/engine.rs:47, :329]. It does parse the seller headers (`hide-settings`) [V cli/crates/gl-links/src/list.rs:323].

### 2.6 DNS in the plan

- Always fake addresses for names bound for the tunnel: `fakeIp` on, pool `198.18.0.0/15`, IPv4 only, `queryStrategy UseIPv4` [V net/core/CoreDns.kt:20-22, :77-83]. Not selectable.
- Tunnelled names: A gets a fake address, AAAA nothing, HTTPS refused, every other type forwarded through the line to `1.1.1.1` [V CoreDns.kt:94-107, :145-150; net/XrayConfig.kt:47].
- Direct names: asked of the network's own resolver (Android: the physical network's; iOS: the extension's substitution; a fixed fallback `77.88.8.8` when none) [V net/Routing.kt:97-139, :161-167; CoreDns.kt:63-67].
- No DoH/DoT/DoU resolver choice, no hosts table anywhere in the config [V grep `hosts`, `dns-query` in `net/core`: none].

### 2.7 The routing screen and the connect screen

- Screen: `ui/components/RoutingSettingsScreen.kt` (compact, Android and desktop) and `SharedRoutingSettingsContent` in `ui/components/ApplicationSettingsSheet.kt:775-830` (iOS). The user sets: the mode (a dialog of `availableModes`) and, in the compact screen, two lists of own rules with one field and two buttons "Direct" and "Through tunnel" [V RoutingSettingsScreen.kt:120-196, strings.xml:357-365]. Every change goes to `onChanged` and restarts a running tunnel [V HomeScreenModel.kt:414-420].
- Words on the screen: titles `routing_*_title` (strings.xml:343, 347, 350, 353, 368), summaries (:342, 346, 349, 352, 367), hub lines (:340, 345, 348, 351, 366), mode label in the row (`region_*`, :313-317), notes (:341, :344, :354, :363).
- The connect (home) screen does not name the mode: `HomeScreen.kt` and `HomeScreenModel.kt` use `routingSettings` only for the debug-logs switch [V HomeScreen.kt:751-753]; no `RoutingMode` reference under `ui/features/` [V grep]. The mode shows in the settings hub (`routingSummary`, ApplicationSettingsSheet.kt:399) and in the log line `Routing: <hubSummary>` [V OlcboxVpnService.kt:2173, DesktopVpnManager.kt:849]. The Android chip "RU bypass on" is the per-app Russian apps setting, not the plan [V AndroidAppSettingsSheets.kt:2181].

## 3. Mapping table

Size: S = a few lines; M = a new rule kind or setting in the plan and its writers; L = new data or a new core capability.

| Happ item | Result | Detail |
| --- | --- | --- |
| `routing` header, body link, `add`/`onadd` | maps, S-M | Read where seller headers are read (`LocationsDatasource.kt:2012-2034`, secure = HTTPS, which matches the decided rule). The base64 and JSON decode are new. Body lines: the olcRTC body parser ignores unknown lines (`LocationsDatasource.kt:1665-1700`); the xray-link body path was not read [not established]. |
| `onadd` vs `add` | maps as one | The plan has one profile per list; "activate" has no meaning. Several profiles per list: dropped. |
| `off` link, `routing-enable: 0` | maps, S | A seller's profile off for that list: the same flag as the user's off [I]. |
| `Name` | dropped | One profile per list; name could be stored for the screen. |
| `GlobalProxy` | needs semantics | The doc does not define it; `"true"` is the default. If `"false"` means "everything direct", the plan has no such mode; only the rule `0.0.0.0/0` direct would do it [V RoutingRule.kt:63-66]. Unknown, so dropped and named in the log until the meaning is established. |
| `DirectSites` plain domain | maps, S | `RoutingRule.Domain` in direct list (suffix). |
| `DirectSites` `full:x` | dropped or widened | Plan matches suffix only; exact-name is a new rule kind (M, core and room engine: `full:` is accepted by the engine, OlcrtcDirectRules.kt:78-79). |
| `*Sites` `domain:x` | maps, S | Same as plain domain (core's inline spelling is `domain:`, CoreRouting.kt:39-41). |
| `*Sites` `keyword:`, `regexp:` | dropped | No kind; the core's inline lists carry 3 `regexp:` lines but the engine refuses `keyword:`/`regexp:` (OlcrtcDirectRules.kt:66-73). Cost in matching is the seller's, not ours, if admitted (M + a cap). |
| `*Sites` bare TLD (`domain:ru`) | dropped | `RoutingRule.parse` refuses one label (RoutingRule.kt:46). `geosite:tld-ru`/`tld-cn` cover `ru`, `cn`. |
| `DirectIp`/`ProxyIp`/`BlockIp` CIDR or bare IPv4 | maps, S | `RoutingRule.Cidr`; bare address becomes /32 (RoutingRule.kt:64). IPv6 prefixes map too. |
| `DirectIp` private ranges (`10.0.0.0/8` ...) | maps, already there | The plan always sends them direct (XrayConfig.kt:56-60, CoreRouting.kt:69). |
| `ProxySites` / `ProxyIp` | maps, S | User tunnel list. Meaningful only when the mode sends something direct; under `Global` tunnel rules alone change nothing (CoreRouting.kt:22-29). On iOS user rules are not applied at all (Routing.kt:42-48): needs M. |
| `BlockSites` / `BlockIp` | dropped, M-L | No blocked outcome (2.3). Needs a block outcome in the plan, a rule or outbound in the core config and in the room engine's rules. Whether the core supports it: not established. |
| `geosite:cn`, `geoip:cn` | maps to a set, M | `geosite-cn` (+ `geosite-tld-cn`) and `geoip-cn` ship (RuleSets.kt:43-45, :77-82). Only as a whole region through a mode today; a rule naming a set is a new kind (M). Content is v2fly's `cn` trimmed, not necessarily the file a seller means by `geosite:cn` (their URL is never fetched) [I]. |
| `geosite:geolocation-cn` | not shipped | L (new data). |
| `geoip:ru`, `geosite:category-ru`, `geosite:tld-ru`, `geoip:ir`, `geosite:category-ir` | ship, but not in the doc's examples | Same as `cn` (M). Names a seller likely uses: only the doc's own are known; other names are not established. |
| `geosite:ads`, `geoip:ads`, `geoip:amazon` | not shipped | L (new data; ads also needs a block outcome). |
| `geoip:private` | not named in the doc | Covered by `PRIVATE_RANGES` [I]. |
| `Geoipurl`, `Geositeurl` | dropped | Never fetched (decided). Content falls back to the shipped sets; the profile's sets of other names are dropped and named. |
| `RemoteDNS*`, `DomesticDNS*` | dropped | Resolvers are fixed: direct = network's, tunnel = fake IP plus `1.1.1.1` through the line (2.6). A new setting would be needed (L) and is the seller's pick of a resolver: see 5. |
| `DnsHosts` | dropped | No hosts table in the plan or core config (2.6). |
| `FakeDNS` | dropped | Always on for tunnelled names (CoreDns.kt:80). |
| `DomainStrategy` | dropped | `AsIs` fixed, `IPIfNonMatch` fixed under blocked-only (CoreRouting.kt:55, CoreBlockedOnly.kt:68-69). |
| `LastUpdated` | maps, S, meaning unknown | Could order two answers; the doc's sentence is incomplete (H:4013). |
| Geo update rate (weekly) | not applicable | Nothing is downloaded. |
| Mode of the plan chosen by a profile | needs a rule | A profile does not name one of the five modes. A translation such as "direct list holds `geosite:cn`/`geoip:cn`, rest tunnel" is `BypassChina` only if the lists are equal to the shipped set [I]; otherwise the profile's own rules over `Global`, which the connect screen must call a partial tunnel. |
| `happ://routing/*` as an import link | not handled | `ImportLink.payloadOf` takes only add/import links (net/ImportLink.kt:36-50 region); no `routing` code exists [V grep `happ://routing` in the tree: none]. |

## 4. "Only on that seller's list"

What exists today: one `RoutingSettings` per device, read by each platform at tunnel start; the active location's `subscriptionUrl` is known next to it (2.5). Per-list user state already has a home: `SubscriptionSettings`, keyed by the list's address, kept across refreshes and removed with the list (2.5). Seller-sent state has a home too: `SubscriptionMetadata` per entry, merged over what the list kept on a refresh (`LocationsDatasource.kt:560-575`, `:2123-2134`).

Needed (what must exist, no design):
- A stored seller plan, per list: parsed rules and mode as the plan's own types, written from an HTTPS answer only, replaced by an answer that says one, cleared by `off`, kept by an answer that says nothing (the same "kept" rule as `SellerControls.over`, `SellerControls.kt:46-51`). Files: `data/datasource/SellerControls.kt`, `data/model/LocationConfig.kt` (`SubscriptionMetadata`), `data/datasource/LocationsDatasource.kt` (read at `:2012-2034`, merged at `:560-575` and `:2123-2134`); the CLI's twin `cli/crates/gl-links/src/list.rs:323` if the CLI is to hear it.
- A per-list "off" the user sets: it must not live in `SubscriptionMetadata`, which a seller's answer rewrites; `SubscriptionSettings` is the existing per-list place and survives a refresh [I: refresh replaces entries, not settings; `withoutSubscription` is the only remover]. Files: `data/model/SubscriptionSettings.kt` (`withoutSubscription`, `normalized`, `addresses`).
- A merge at start: today every platform builds from `RoutingSettings.toRules` (`net/Routing.kt:149-155`). The session's list's plan must be combined with the user's own rules before it; the callers are `OlcboxVpnService.kt:2164`, `DesktopVpnManager.kt:854` and `:2817`, `IosVpnManager.kt:502-587`, and `LineSupervision.kt` (carries `routing: RoutingSettings`, `:43`, `:174`). The user's rules and mode: which of the two wins is a decision, not found written.
- The list a session is on must be known at those callers: `LocationEntry.subscriptionUrl` is, for an entry from a list. A single imported server has none; a list moved by `new-url` changes the key [I: settings keyed by the old address; how `movedTo` carries per-list settings was not traced].
- The screen says which list set it: `RoutingSettingsScreen.kt`, `ApplicationSettingsSheet.kt` (both routing contents) need the plan's source and the off switch; strings in `composeResources/values/strings.xml` (and its translations).
- The connect screen's mode word: `HomeScreen.kt` shows no mode today (2.7); a place and the strings are new.
- iOS: seller rules would not reach the core without `IosVpnManager.routing()` and `Routing.BypassRussia` taking custom rules (Routing.kt:42-48, IosVpnManager.kt:575-587); the iOS screen has no rules card.
- Windows tun, Linux non-room lines: the plan is not applied there at all (docs/routing.md:35-36).
- A change to the plan must restart a running tunnel as a user's change does (HomeScreenModel.kt:414-420 is the user path); a refresh that changes the seller's plan has no restart path today [I: `restartsRunningTunnel` at HomeScreenModel.kt:685 is decided from the report; whether it counts routing was not read].

## 5. What a seller could do to a user with a translated profile

| Threat | Would the plan let it through |
| --- | --- |
| Everything direct (no protection) | Yes by two routes: a direct CIDR `0.0.0.0/0` (and `::/0`) parses as a valid rule (RoutingRule.kt:63-72) and sits ahead of the line (CoreRouting.kt:74); `GlobalProxy: "false"` if it were mapped. A guard on prefix length, or refusing a rule that covers every address, is not present. The connect screen must then say it is not full protection. |
| Only some sites through the tunnel | Yes, as user rules over `Global`. Same as the user's own tunnel rules, which today do nothing under `Global` (CoreRouting.kt:22-29): the translation would need a mode that sends the rest direct, which exists only as `BlockedOnly` (Re:filter) and bypass modes. |
| Blocking sites | No: no outcome exists (2.3). If added, a seller could block anything: needs its own cap and a screen line. |
| DNS to a resolver of the seller's choice | No: resolvers are fixed (2.6) and the fields are dropped. The tunnelled name's answers are fake addresses by the core, so a name never leaves unresolved by us. A direct name goes to the network's resolver, as today. |
| `DnsHosts` pinning a name to an address | No: no hosts table; the field is dropped. Pinning by a direct CIDR to a seller's own address is not a thing, since rules decide path, not address. |
| An expensive regexp | No: no regexp rule kind; `regexp:` items are dropped. If admitted, the Rust core matches it on every connection and the olcRTC engine refuses `keyword:`/`regexp:` and fails the start (OlcrtcDirectRules.kt:66-73). |
| Very many rules | Open: no cap on the user's own rule count found; the core's budget is 250,000 matchers per config (XrayGeodata.kt:74-75), and a config over it is refused by the core, the effect on the start not traced. |
| A rule that sends a seller-chosen domain direct or tunnelled | Yes, by design; a direct rule is also a way to leak a name to the network's resolver. |
| Geo URLs pointing to a hostile file | No: never fetched (decided). |
| A profile from a plain-HTTP answer | Not read: seller headers are believed from HTTPS only (SellerControls.kt:69-70). |
| Seller's rules over the user's own | Depends on the merge (section 4); today's user rules "win over the mode's lists" (RoutingSettings.kt:92-98). |

## 6. Not found / not answered

1. What `GlobalProxy: "false"` does, what values `DomainStrategy` and `*DNSType` take, what `FakeDNS: "true"` does, what `routing-enable` accepts other than `0`: the doc gives examples only.
2. Whether Happ applies block, direct and proxy in a fixed order, and which of two lists wins when an item is in both (the China example lists `geosite:cn` in both direct and proxy, H:3990, H:4000).
3. What `LastUpdated` does (the sentence at H:4013 has no result), and what happens to a profile when a later answer carries no routing header.
4. The base64 alphabet and padding Happ reads; whether Happ accepts `domain:`, `full:`, `keyword:`, `regexp:`, plain domains, IPv6 prefixes in the six lists.
5. Which `geosite:`/`geoip:` names sellers use beyond the doc's `cn`, `geolocation-cn`, `ads`, `amazon`; the doc has no catalogue.
6. Whether the Rust core binary (`ghostlane-engine`, not in this tree) supports a blackhole outbound or a block routing action, and what it does on a config over its matcher budget.
7. How the xray-link subscription body path treats a `happ://routing/...` line or a `#routing-enable` comment (only the olcRTC body parser, `LocationsDatasource.kt:1659-1700`, was read); whether such a line would be taken as a server or dropped.
8. How a list's per-list settings follow a `new-url` move (`SubscriptionSettings` is keyed by address).
9. Whether a refresh that changes a stored per-list value restarts a running tunnel (the refresh's `restartsRunningTunnel` rule was not read).
10. Whether the Swift packet tunnel holds any routing logic beyond the placeholder substitution and the rooms' `directRules`: only grepped, not read file by file.
11. The Android per-app split's persistence and its interaction with the plan (a separate setting, not read).
12. Whether v2fly's `cn` as trimmed here equals the `geosite:cn` of a seller's own geosite file; the app's sets are pinned, the seller's are never fetched.

## 7. What two panels send (lab, 2026-12-01)

3x-ui v3.12.0 (`ghcr.io/mhsanaei/3x-ui@sha256:5c7afa41…c9ed5`) and Remnawave backend 3.4.11 (`remnawave/backend@sha256:a5b9f81f…0135b`), each in a container on localhost with made-up users; a list fetched once as `Ghostlane/1.0.510 (olcbox)` and once as Happ (`Happ/2.8.0`, for Remnawave `Happ/2.8.0/ios`); settings changed through each panel's API; everything removed afterwards. 104 answers were recorded. 17 of them are cases of `vectors/seller-routing.json`, named for the panel, with the headers as sent.

What the answers say:

- With its default settings neither panel sends a routing header to anyone.
- **3x-ui.** The value of "Routing rules" (`subRoutingRules`) goes out as `Routing` to every app, whatever the other switches say. "Enable routing" (`subEnableRouting`) on adds `Routing-Enable: true`, also to every app. With it off nothing is added, unless "Happ Header Auto-Detection" (`subHappAutoDetect`) is on and the fetch is Happ's (its `User-Agent` matches the word `happ`): then Happ alone is sent `Routing-Enable: 0`, with `Hide-Settings`, `Http-Auth-Mode` and `Socks-Auth-Mode`. So the panel's off switch reaches Happ and no other app, and this app follows the profile it was sent. The settings are read when the panel starts.
- 3x-ui's presets make `happ://routing/onadd/` with standard, padded base64 of compact JSON. "Iran Bypass" reads as the Iran mode; "China Direct" as the China mode; "Full Proxy" (empty lists) as nothing to keep; "Global Bypass Local Network" (the private sets only) as the local network direct; the off preset is `happ://routing/off`.
- 3x-ui sends an inline value as it is: 16 KiB passed through whole (its 8 KiB bound is for a profile it fetches from a URL, by its source; not tried), raw JSON goes out as raw JSON, and a line break in the value arrives as a space, so the first-token rule reads the link and ignores the rest. With the field empty and "JSON subscription routing profile" (`subJsonRoutingRules`) set, the panel makes the link from that JSON itself.
- **Remnawave.** There is no routing field in this version: a seller adds a response header named `routing` to the subscription settings, and it goes to every app, its name spelt as typed (lower case here, where 3x-ui sends `Routing`). `routing-enable` is one more header of the seller's, with whatever value was typed. Two headers that differ only in case come out as one. A value with a line break makes the fetch a 500. A value put through the `rwEncodeBase64:` template arrives as `base64:…` and is not a link. A response rule can keep the headers for one app by its `User-Agent`.
- Neither panel bounds the value, which is why the app's bound was raised from 8192 to 32768 characters.
- "Global Bypass Local Network" showed a hole in the rule "private ranges need no rule". The core sends private ranges direct only once a rule or a mode is in force (`CoreRouting.putRouting`: with no rule plan everything rides the line), so for a customer in the everything-through-the-tunnel mode a profile of private ranges alone changed nothing, and the seller had asked for the local network direct. Now, when the local network is all a profile leaves, the plan keeps it as three rules (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`); under a mode or beside another rule it still adds nothing.
- "Iran Bypass" names `domain:ir`, a whole top-level name, beside the Iran sets. The reader first counted it as a rule left out. The bundled Iran list takes every name under `.ir` (asked of the file itself, `scripts/srs-domain-match.py`), so a region's own top-level name under that region's mode is now no rule and nothing left out; `scripts/p6-tests/region-top-level-names.sh` holds the reader's table to the bundled lists.

Open questions of section 6 this answers in part: (1) `routing-enable` is sent as `true` and `0` by 3x-ui; (4) the base64 a panel's own editor makes is the standard alphabet with padding. What Happ itself does with other spellings is still not known.

Not tried: the panels' JSON and Clash list forms, 3x-ui's profile fetched from a URL, either panel's web interface by hand (the labels are from 3x-ui's own strings at that tag).
