### Links made for other apps

A subscription button made for another app now works in Ghostlane: copy the link or scan its QR code, and the app takes the list's address out of it. This covers `happ://add/…`, `clash://install-config?url=…`, `sing-box://import-remote-profile?url=…` and the links of v2RayTun, Streisand, Hiddify, INCY, V2Box, v2rayNG, Stash and Shadowrocket. `ghostlane://` links can be pasted as well as opened. The Linux command line client reads the same links.

### Lists that are whole configs

A subscription that answers with Xray's JSON configs, one or many, with a sing-box config or with a Clash config in YAML now loads: the app and the Linux command line client take the servers out of it under the names it gives them. 3x-ui's `/json/` address and Remnawave's Xray JSON are such lists. A Clash config can also be pasted as text. The app also reads a Clash list's rules, when the list comes over HTTPS: what it sends straight out, through the tunnel or nowhere, by name, address or site list. Rules by program, by port and from separate rule files are left out, and Settings → Routing says how many.

### Links that hide a list's address

A provider can now hide a list's address in the link itself, `ghostlane://crypt2/…`, with a short program from the [guide for providers](https://github.com/ghostlane-project/ghostlane/blob/main/docs/providers.md#a-link-that-hides-your-address). The app opens such a link by a tap, a paste or a QR code, and neither shows the address nor shares it.

### Routing from your provider

A provider's routing profile now works in full. Its site lists are downloaded from the addresses it gives and apply from the next connection on, what it blocks is blocked, and a profile that sends only its own sites through the tunnel does so. Until now the app followed the few lists it knew by name and left the rest out. Only the lists the profile names are downloaded, not the whole files. Your own rules still come first, and Settings → Routing says what the list adds and switches it off.

### A rating request on the iPhone

The app may ask for a rating in the App Store after five days on which a connection held, at most once in four months, and never in a run that saw a connection fail. The request is the system's own; the count stays on the device.

### Routing and server-list settings take less room

The Routing screen fits one screen of a phone: it says which mode is in force and who set it, the provider's routing is one line that opens to its numbers, and your rules are added from the field itself. Settings that belong together stand on one card, with what they do under their names.

On the home screen, the search button over a list with one kind of server stands beside the sort button and no longer takes a row of its own.

### One welcome screen in place of three

The first launch says whose servers the app uses, what it takes and that it needs no account, with the button that adds a list. Somebody whose first launch is a provider's link goes straight to the list.

### A list that is closed says why

A provider can now answer that a list has ended, has used up its traffic, is paused or is suspended, and the app says so, on the iPhone too, instead of showing servers that do not connect. A list that was bought a moment ago and is not ready yet is asked for again by itself. For providers: `sub-closed` and `Retry-After` in docs/providers.md.

### SOCKS5 servers

A `socks5://` or `socks://` link now adds a server, with a login or without one, for a proxy that does its own encryption (#306). The app does not encrypt what it sends to a SOCKS5 proxy, says so on the server's card, and never switches to one by itself.

### A faster connection where something is blocked

On Android and the desktop a blocked transport used to be waited for, ten seconds each, before the next one was tried. Now the next one is checked beside it after two and a half seconds, and the first that passes is connected. The check for a mobile "whitelist" network runs at the same time and no longer comes before. A server whose exit drops one of the two addresses the app checks a connection with says it is connected after two seconds and not after eight. Every connection on Android is 0.3 seconds shorter.

### Smart connect on the iPhone

When a server is published over several protocols, the iPhone now checks them before it connects, as Android and the desktop do: it takes the first that carries traffic, and when none does, an olcRTC room of the same country. You no longer have to try them one by one. On every platform a room on a service the app no longer joins is passed over. The switch is in the server-list settings.

### The iPhone moves to another server when yours goes silent

With smart connect on, a session on the iPhone whose server stops answering goes over to another server of the same country in the same list by itself, as on Android. The VPN stays up meanwhile, and nothing leaves the phone outside it. The app says which server it is on when you open it. It never changes the country, and stays where it is when only the network was gone.

### Your rules work in olcRTC rooms

On Android and the iPhone a rule "through the tunnel" now holds in an olcRTC room even when the site belongs to a country that goes direct, and what a provider's profile blocks is blocked there too. Until now a room knew only what goes direct, so `news.ru` stayed outside the tunnel under Bypass Russia whatever you had asked for. The rules are asked in the same order as on a server. Thanks to @grixan482 for the engine's part and the report (#323).

### Shortcuts and Siri on the iPhone

The Shortcuts app has three new actions: Connect, Disconnect, and Connect or disconnect. With them the VPN can come up when you open an app and go down when you close it, answer to Siri, or sit on the Action button. They do what the big button does and say how it went. iOS 16.4 or later; see docs/automation.md.

### Only blocked sites, on the iPhone too

The mode "Only blocked sites through the tunnel" is now on the iPhone. Sites blocked in Russia, and services that shut Russian users out, go through the tunnel, and everything else connects directly, so banks and local sites work as if there were no VPN. It is in Settings, Routing. In an olcRTC room this mode still carries everything.

### WebTunnel under its own name

A WebTunnel line, VLESS over an HTTP upgrade on an ordinary website's address, was shown as "TLS" among the others. It is now called WebTunnel and has a filter of its own. Smart connect tries it beside the server's other protocols: until now it never did, because the app took the line for another server.

### A server that goes silent is noticed

On Android and the desktop a server that stopped answering in the middle of a session used to stay "Connected" for as long as the app's own part kept running: nothing loaded, and nothing was tried. When your device sends and nothing comes back, the app now asks the server, and after two questions without an answer it reconnects and, with smart connect on, goes over to another server of the same country.

### Fixed

When a provider's routing sent a site through the tunnel and the domain above it straight out, the site went out directly. The provider's own order now decides, and the tunnel goes first where it names none.

With only blocked sites in the tunnel, and with a provider's profile that sends only its own sites there, a server that carries nothing no longer looks connected. The app asked two sites that such a routing sends past the server, and they answered whatever the server did; the exit shown was your own address. They are asked through the server now, so smart connect moves on when it is dead.

A session on an ordinary server is ended with "Disconnect", and its card says "Connected". The app used the words for a room there, "Leave" and "Your seat", and a server has no seats. On some screens the badge on a server's card broke onto a second line; it now stays on one.

On the iPhone an olcRTC room went silent for 15 to 25 seconds when the phone moved between Wi-Fi and mobile data. It is now opened again on the new network a second and a half after the phone has settled there, as on Android (#59).

Over Hysteria2 the app refused every new connection while 64 were already open, so on a busy phone a speed test or a page with many hosts failed although the tunnel was up. It now opens up to 1024 at once, as many as a stock server takes.

A Hysteria2 password with characters escaped in the link (`%2F`, `%3A`) was sent to the server as written, so the connection was refused. It is now decoded. A `+` in a Trojan, Shadowsocks or Hysteria2 password stays a `+`.

A pasted `happ://add/…` link used to be taken for a provider's hidden link: the import failed, and the link was sent to the service that opens hidden links. It is now read on the device and sent to nobody.
