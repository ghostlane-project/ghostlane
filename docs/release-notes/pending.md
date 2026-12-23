### Links made for other apps

A subscription button made for another app now works in Ghostlane: copy the link or scan its QR code, and the app takes the list's address out of it. This covers `happ://add/…`, `clash://install-config?url=…`, `sing-box://import-remote-profile?url=…` and the links of v2RayTun, Streisand, Hiddify, INCY, V2Box, v2rayNG, Stash and Shadowrocket. `ghostlane://` links can be pasted as well as opened. The Linux command line client reads the same links.

### Lists that are whole configs

A subscription that answers with Xray's JSON configs, one or many, with a sing-box config or with a Clash config in YAML now loads: the app and the Linux command line client take the servers out of it under the names it gives them. 3x-ui's `/json/` address and Remnawave's Xray JSON are such lists. A Clash config can also be pasted as text. Its groups and rules are not read.

### A rating request on the iPhone

The app may ask for a rating in the App Store after five days on which a connection held, at most once in four months, and never in a run that saw a connection fail. The request is the system's own; the count stays on the device.

### Fixed

Over Hysteria2 the app refused every new connection while 64 were already open, so on a busy phone a speed test or a page with many hosts failed although the tunnel was up. It now opens up to 1024 at once, as many as a stock server takes.

A Hysteria2 password with characters escaped in the link (`%2F`, `%3A`) was sent to the server as written, so the connection was refused. It is now decoded. A `+` in a Trojan, Shadowsocks or Hysteria2 password stays a `+`.

A pasted `happ://add/…` link used to be taken for a provider's hidden link: the import failed, and the link was sent to the service that opens hidden links. It is now read on the device and sent to nobody.
