# For providers

How to put Ghostlane in front of your customers: the link your page writes, what the app reads from your list's answer, how it names a device, and a ready config for a Remnawave page. [Back to the README](../README.MD). [По-русски](providers.ru.md).

Ghostlane is a client. It runs the list you serve and reports nothing about your customers to anyone: there is no provider id to register and no statistics server. What you learn about a device is what the app sends to your own list address, below.

## Start here

1. **Give your customers a button.** Its link is `ghostlane://add/` and your list's address after it: `ghostlane://add/https://sub.example.com/abc123`. On a Remnawave page, [import our config](#a-remnawave-page) instead.
2. **Check that the list opens.** Paste its address in the app. A list served for another client usually opens as it is: links, Xray or sing-box configs, a Clash config.
3. **Send a name and an end date**, if your panel does not yet: `profile-title` and `subscription-userinfo`. Remnawave sends both. 3x-ui sends the second; for the name, fill in the title in its subscription settings.

A [button made for another app](server-lists.md#a-link-made-for-another-app) works too. On Android a press on one for v2rayNG, Hiddify, sing-box, Clash, Clash Meta or FlClashX can open Ghostlane, and Android asks which app when there are several; on an iPhone and on a computer the customer copies the link and pastes it.

That is all it takes. The rest is what you can add:

| You want | Send | More |
| --- | --- | --- |
| The list's name, traffic and end date | `profile-title`, `subscription-userinfo` | [Headers](#what-the-app-reads-from-your-list) |
| A button to your support or your site | `support-url`, `profile-web-page-url` | [Headers](#what-the-app-reads-from-your-list) |
| A note to every customer | `announce` | [Headers](#what-the-app-reads-from-your-list) |
| A coloured block with a button, or a reminder that the list ends | `sub-info-text`, `sub-expire` | [The block](#the-block-under-your-list) |
| Some sites direct, some through the tunnel, ads blocked | `routing` | [Routing](#routing-you-can-send-with-a-list) |
| Your own geo files | `Geositeurl` and `Geoipurl` in the profile | [Geo files](#sets-from-your-geo-files) |
| A limit on devices | the `x-hwid-*` answers | [Devices](#devices) |
| To say that a list has ended, is out of traffic or paused | `sub-closed` | [A closed list](#a-list-that-is-closed) |
| To keep customers when your address is blocked | `fallback-url`, `new-url` | [Headers](#what-the-app-reads-from-your-list) |
| Not to show the list's address on the screen | `hide-settings` | [Hidden details](#a-list-whose-details-you-hide) |
| To hide the address in the link itself | `ghostlane://crypt2/…` | [A hidden link](#a-link-that-hides-your-address) |

An answer with several of them:

```text
HTTP/2 200
content-type: text/plain; charset=utf-8
profile-title: Example VPN
subscription-userinfo: upload=0; download=5368709120; total=107374182400; expire=1798675200
profile-update-interval: 12
support-url: https://example.com/help
fallback-url: https://spare.example.com/abc123
sub-expire: true

vless://...#Netherlands
hysteria2://...#Germany
```

To see what you send, ask your list as the app does:

```text
curl -sD - -o /dev/null -A 'Ghostlane/1.0.544 (olcbox)' -H 'x-hwid: test-device' https://sub.example.com/abc123
```

A panel that counts devices will count this one: remove `test-device` afterwards.

### Where the platforms differ

| | iPhone | Android from Google Play | Android from the releases page, and the desktop |
| --- | --- | --- | --- |
| `announce` | not shown | shown | shown |
| The block under the list | not shown | without its button | with its button |
| Your words in a refusal | the app's words instead | shown | shown |
| Support and site buttons | shown | shown | shown |
| "Only blocked sites" mode | yes | yes | yes; on Windows in proxy mode, not on Linux |
| Trying another protocol by itself | only from Hysteria2 | yes | yes |

## The link your page writes

```text
ghostlane://add/<server-list URL>
```

The URL goes in as it is, or percent-encoded. A tap on it opens the app and adds the list on iPhone, Android, Android TV, macOS, Windows and Linux. On Windows the app registers the link for the current user the first time it starts (and again if its program moves). On Linux it does so when it runs from its AppImage, so the link works after the app has been started once from that file. A link clicked while the app is already running is handed to that window, which comes forward. A customer can always copy the list's URL and paste it in the app instead. The other forms of the link are on the [Server lists](server-lists.md) page.

## What the app reads from your list

The body is best a list of links, plain or base64: `vless://`, `hysteria2://` or `hy2://`, `trojan://`, `ss://`, `vmess://` and `olcrtc://`. Which transports each one may ask for is on the [Protocols](protocols.md) page; a link that asks for something the app cannot carry is left out at import, not shown as a server that never connects. Whole configs are read too, and the servers taken out of them: Xray's JSON, a sing-box config, a Clash config. What is left out of those is on the [Server lists](server-lists.md#a-list-of-whole-configs) page. The rules of a Clash config are read too, without its `RULE-SET`s: a [routing profile](#routing-you-can-send-with-a-list) says more, and goes first.

A Hysteria2 line may carry `relay=dion:<room>`, for example
`hysteria2://password@203.0.113.9:443?sni=example.com&relay=dion:<room>`: the app reaches your
ordinary Hysteria2 server through a relay it asks that service for. Only Ghostlane reads it, so
give other apps a list without such lines. The app tries a relay line after your direct ones.

With the body, these response headers:

| Header | What the customer sees |
| --- | --- |
| `profile-title` | The list's name, plain or base64. |
| `subscription-userinfo` | Traffic used and allowed, and the day the list ends. |
| `support-url` | A support button. |
| `profile-web-page-url` | A button to your site. |
| `profile-update-interval` | How often the list is fetched again, in hours. |
| `announce` | A note of at most 200 characters under the list, on Android and the desktop; `0` takes it down. |
| `sub-info-text` | A block under the list with your words, at most 200 characters, on Android and the desktop; `0` takes it down. [More below](#the-block-under-your-list). |
| `sub-info-color` | The block's colour: `red`, `blue` or `green`. |
| `sub-info-button-text`, `sub-info-button-link` | A button in the block: its words, at most 25 characters, and the `https://` address it opens in the browser. |
| `sub-expire` | `true` or `1`: in the list's last three days, and once it has ended, the block says so in the app's words. |
| `notification-subs-expire` | `true` or `1`: the Android app posts a notice in each of the list's last three days. [More below](#the-block-under-your-list). |
| `sub-expire-button-link` | A Renew button beside those words, to an `https://` address. |
| `hide-settings` | `true` or `1`: the app does not show the list's address and offers no share, QR code or router export for it. [More below](#a-list-whose-details-you-hide). |
| `routing`, `routing-enable` | A routing profile for the list, in Happ's spelling: which sites go direct and which through the tunnel. [More below](#routing-you-can-send-with-a-list). |
| `fallback-url` | A spare address the app asks when the list's own does not answer. The app keeps the last one it was given; `0` takes it back. |
| `new-url`, `new-domain` | Where the list lives from now on. |

The support button and the button to your site open an `http://` or `https://` address in the customer's browser.

`fallback-url`, `new-url` and `new-domain` are honoured only from an HTTPS answer and only to an HTTPS address. The `sub-info-*` and `sub-expire` headers, `hide-settings` and the routing headers are read only from an HTTPS answer too: over plain HTTP the list loads without them.

## The block under your list

These are the names Happ reads, so a panel that sets them for Happ can send Ghostlane the same headers. The app reads them in a response's headers, not in the body.

`sub-info-text` is plain text, or `base64:` and the text in base64 for anything that is not ASCII. It is shown as plain text: line breaks become spaces, nothing in it is made into a link, and what goes past 200 characters is cut. The block is one thing: the answer that brings `sub-info-text` brings its colour and its button with it, and a colour or a button sent without the text changes nothing. An answer without `sub-info-text` leaves the block as it was; `0` or an empty value takes it down.

The button needs both its words and its link. The link has to start with `https://`, name a host and carry no user name or password, at most 2048 characters of ASCII; any other link gives no button, and the text stays. A press opens the address in the customer's browser. Nothing is opened inside the app.

With `sub-expire` on, the app takes the list's end from `expire` of `subscription-userinfo`. When three days or fewer are left, and after the end, the block says how long is left or that the list has ended, in the app's own words and the customer's language, in place of your text. `sub-expire-button-link` puts a Renew button there, under the same rule for links. `sub-expire: false` switches it off again.

With `notification-subs-expire: true` the Android app also posts a notice in each of the list's last three days, at most one a day, in the app's own words and the customer's language, with the list's name. It is posted only while the app is open or connected, only when the customer allows the app's notifications, and only from a list fetched within the last day. There is no notice on a television, on iPhone or in the desktop apps. `false` switches it off; an answer without the header leaves it as it was.

On iPhone the block is not shown, neither your words nor the app's, and there is no button.

The Android app from Google Play shows the block without a button: your words are there, and so are the app's words about the list's end, and nothing in the block opens a link. Google Play's rules for the apps it distributes do not allow such a button. The Android app from the releases page and the desktop apps show the button. The support button and the button to your site are shown on every platform.

## A list whose details you hide

With `hide-settings: true` the app does not show the list's address: where it would stand, the settings say that the provider hid the details, and a list without a `profile-title` is named "Server list", not by its host. The list offers no share, no QR code and no router export. Of a server the app shows a customer its name, its protocol and transport and its latency, for any list, and the log names a server by a tag. `hide-settings: false` shows the address again; an answer without the header leaves the list as it was.

This hides from the screen. It is not a secret: the list is on your customer's own device, and whoever asks your address with the same link gets the same body.

## A link that hides your address

`ghostlane://crypt2/…` is a list's address encrypted for the app. You make it yourself, on your server, one for each customer, and ask nobody:

```sh
php hide-link.php 'https://sub.example.com/abc'
python3 hide-link.py 'https://sub.example.com/abc'
```

The two programs are [`providers/hide-link.php`](providers/hide-link.php) and [`providers/hide-link.py`](providers/hide-link.py), some twenty lines each: copy the function into your bot. The link is about 200 characters long, fits in a QR code and opens the app when tapped. In a Telegram button, which takes web addresses only, put a page of yours that leads to it.

A list that came this way is treated as hidden everywhere: no address, no router export, and what a customer shares is the link, not the address in it. You do not need `hide-settings` for it. Give your customers the plain address as well if they use other apps: only Ghostlane 1.0.544 and later opens these links, on every system, and the command-line client does not.

It keeps the address from being read, copied or passed on by hand. It is not a safe: the app can open the link, so a person who takes the app apart can too. Keep counting [devices](#devices) if you sell by the device.

To write it in another language: the link is base64url, without padding, of `E | IV | text | tag`, where `E` is the public key of an X25519 pair made for this one link, `IV` is 16 random bytes, `text` is the address in AES-256-CBC with PKCS #7 padding, and `tag` is HMAC-SHA256 of `IV | text`. With `S` the X25519 secret of your pair and the app's key and `A` the app's public key, the AES key is `SHA-256("ghostlane-crypt2-enc" | S | E | A)` and the HMAC key `SHA-256("ghostlane-crypt2-mac" | S | E | A)`. The app's public key, in base64:

```text
wTJrFbsBqTQ+QwCODPXAPFMYMuVCopdNDJeWmvwnSjI=
```

## Routing you can send with a list

The `routing` header holds a link in Happ's spelling: `happ://routing/onadd/<base64>` or `happ://routing/add/<base64>`, where the base64 is the profile's JSON, and at most 32768 characters in all. `happ://routing/off` takes a profile back that an earlier answer set, and so does `routing-enable: 0` (or `false`). An answer without either header leaves the list's routing as it was. A link that cannot be read says nothing, and the list keeps what it had. The headers are read only over https.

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

Android, iOS and desktop apply the plan within their [routing limits](routing.md#where-it-applies).

### Sets from your geo files

`Geositeurl` and `Geoipurl` say where the sets are. A profile that names no file means the usual ones, [v2ray-rules-dat](https://github.com/Loyalsoldier/v2ray-rules-dat). An address that is not `https://`, or has a login in it, is not asked, and its sets are left out.

- The app keeps only the sets the profile names. A file of 95 MB may be named: where its server answers `Range` requests and sends a strong `ETag`, as GitHub releases do, large sets nobody asked for are not even downloaded. A server without either is read through, up to 128 MB.
- The sets are downloaded after the list, through the tunnel when it is up. A connection never waits for them: it starts without them, and they apply from the next connection on.
- They are asked for again after a week, and at once when `LastUpdated` is later than it was. A file that has not changed costs one short answer. With the largest public site list a phone downloads about 43 MB, and again only after one of the profile's two files has changed. While the customer has the list's routing switched off nothing is asked for.
- A file that cannot be reached is tried again after ten minutes, then less and less often, at least every hour. One that was reached and is of no use (missing, over the limit, not a geo file) is left alone for up to a day.
- An address range wider than a /4 (in IPv6, a /8) inside a direct or blocked set is left out: such a file would send nearly everything past the tunnel, or nowhere.
- One profile may bring 2,000,000 names and 300,000 ranges. On iPhone it is 1,800,000 names and 120,000 ranges, and all together no more than 18,000,000 bytes, a name counted as 9, a range as 57, a keyword as 200 and a pattern as 16,384: a list of 1,774,040 names leaves room for about 35,000 ranges. At most 80,000 of the names may be keywords and patterns, 2,000 of them patterns, and all of the profile's sets together may take 120 MB as they stand in the files. A set that does not fit is left out whole. Sets for the tunnel are given room first, then the direct ones, then the blocked ones.
- In an olcRTC room on Android and iPhone the sets do not apply: a room takes the mode and the profile's plain rules, direct, proxied and blocked, in the profile's order.

The request for a file says `Ghostlane` and nothing else: not the customer, the device, the list or the sets.

The routing screen says how many sets are in use and how many are still to download, never which. The log says the same. For a list that [hides its settings](#a-list-whose-details-you-hide), or an encrypted one, nothing on the screen or in the log tells which sets you use or where your files are.

### From a panel

Tried on 2026-12-01 with 3x-ui v3.12.0 and Remnawave 3.4.11. Both send the profile to every app once it is set, and neither sends one until then.

| Panel | Where | What to know |
| --- | --- | --- |
| 3x-ui | Settings, the Happ section: the field "Routing rules" (`subRoutingRules`), filled by a preset or with a `happ://routing/...` link of your own. | Restart the panel after a change: the settings are read when it starts. The presets "Iran Bypass" and "China Direct" take the app's own modes. "Global Bypass Local Network" keeps the local network direct and leaves the customer's own mode. "Full Proxy" asks for nothing, so nothing is kept. Paste the link, not the profile's JSON: raw JSON in that field is sent as it is, and this app does not read it. |
| Remnawave | Subscription settings, a custom response header named `routing` with the link as its value. | It goes to every app. A response rule can send it to chosen apps only, by their `User-Agent`. Give the link as it is: a value put through the `rwEncodeBase64:` template arrives as `base64:...` and is not read. |

To take a profile back, clear the field or send `happ://routing/off`. In 3x-ui, switching "Enable routing" off does not take it back: the panel still sends the profile to every app, and says the switch is off only to Happ (`Routing-Enable: 0`), and only with "Happ Header Auto-Detection" on.

## Devices

Every fetch of the list carries:

| Header | Value |
| --- | --- |
| `User-Agent` | `Ghostlane/<version> (olcbox)`. Up to 1.0.507 it was `olcbox/<version>`, the name the app had before; the word stays in the comment for a rule that looks for it. The command-line client sends `Ghostlane-cli/<version> (linux)`. |
| `x-hwid` | An identifier of this installation, the same on every fetch. It is not a hardware identifier: [Privacy](privacy.md) says what it is. |
| `x-device-os`, `x-ver-os`, `x-device-model` | The system, its version and the device's model. |

A panel that holds a list to a number of devices answers with `x-hwid-max-devices-reached` when the list is in use on as many devices as it may be, or with `x-hwid-not-supported` when it lets in only an app that names its device. The app then says so to the customer, with your reason if `announce` carries one, and shows no servers until a later answer gives them back. `x-hwid-active` and `x-hwid-limit` may come with them; the app needs neither.

The app takes a refusal in either of two forms, the ones Remnawave 3.4.11 and 3x-ui v3.12.0 were seen to write:

- The flags above, or `x-hwid-blocked` when the owner has blocked the device, on any status. 3x-ui writes them on a 404 with an empty body. When several come, `x-hwid-blocked` is read first, then `x-hwid-max-devices-reached`, then `x-hwid-not-supported`.
- A 2xx answer with `x-hwid-active: true` whose body is one line only, a link whose host is `0.0.0.0` or an address of 192.0.2.0/24. That line is the refusal, with its reason in `announce`, or in the line's fragment when there is no `announce`. The app reads the kind from the reason, ignoring case: `Device limit reached`, `Device blocked` and `HWID required` are the three 3x-ui writes, and any other reason reads as the limit. A body with a real server in it, or with more than one line, is a list.

In either form no second request is made, and the answer that follows a refusal and carries servers gives them back. `x-hwid-active` and `x-hwid-limit` also come with a served list, and refuse nothing.

These are the names Remnawave's device limit uses. Its default response rules answer a `User-Agent` they do not know with the base64 list of links, which is the body Ghostlane reads, so a stock panel needs no rule for it.

## A list that is closed

When a list serves nobody any more, or not now, say why with one header, on any status:

| Header | Value |
| --- | --- |
| `sub-closed` | `ended`: the term is over. `traffic`: the traffic, or the day's part of it, is used up. `paused`: you paused it. `suspended`: you closed access; any other word reads as this one. `0` is the same as no header. |
| `sub-closed-until` | With `paused`, when the list is back: a Unix time in seconds. |

The list stays in the app under its name with no servers, and the app says the reason in the customer's language, on the iPhone too. On Android and the desktop your `announce` stands in place of the app's words. `support-url` gives the customer the way to you. The body of such an answer is not read, no second request is made, and the first answer with servers and without the header opens the list again. When the answer also carries an `x-hwid-*` flag, `sub-closed` is the one the app tells.

Do not write the reason as the name of a server: the app would offer to connect to it.

## A list that is not ready yet

A `503` with `Retry-After: <seconds>` is asked again after that time, also when the list is being added for the first time, as long as the waits come to 30 seconds at most. After any answer that is not a list, a refusal or a closed list aside, there is one more request, with a browser's `User-Agent` and no `x-hwid`.

## A Remnawave page

Since Remnawave 2.4.0 (December 2025) the subscription page takes its apps from a config kept in the panel, under Subscription Page: per platform a list of apps, and for each app its blocks, with their texts in the page's languages and their buttons. An older page read a file of its own, `app-config.json`, in another format.

[`providers/remnawave-subpage-config.json`](providers/remnawave-subpage-config.json) is such a config with one app, Ghostlane, on `ios`, `android`, `androidTV`, `macos`, `windows` and `linux`, in English, Russian, Chinese, Persian and French. Outside the app it is Remnawave's default config as it stood on 2026-12-01: the page's own words, its settings and the icons of the platforms and blocks. Tried on 2026-12-01: a panel 3.4.11 took the file, and its page 8.0.1 showed the app with its three blocks on each of the six platforms.

- To show Ghostlane alone: in the config's editor press "Import config", choose the file and take "Import platforms". That replaces the page's apps, languages and words and adds the file's icons to yours; your branding stays. "Full import" replaces the branding too.
- To show Ghostlane beside the apps you already have: press "Download config" in the editor. Copy Ghostlane's object from each platform's `apps` in this file into the same platform's `apps` in yours, and the `Ghostlane` icon from `svgLibrary` into yours. Bring your file back with "Import config" and "Full import", and set `featured` as you like. The panel wants every text in each of the page's languages: if your page has a language this file lacks, add that language to the copied texts.

Save, and restart the subscription page's container as the panel then asks.

The app's "add" button is of the type `subscriptionLink` and its link is `ghostlane://add/{{SUBSCRIPTION_LINK}}`: the link scheme above, and the page puts the address the customer has open where the template stands, as it is. The install buttons open the stores. Where there is no store build, and for the Android APK, a button downloads the installer itself from this repository's latest stable release, under a name that does not change from release to release: `Ghostlane-universal.apk`, `Ghostlane-mac-arm64.dmg`, `Ghostlane-mac-x64.dmg`, `Ghostlane-win-x64.exe` and `Ghostlane-linux-x64.AppImage`.
