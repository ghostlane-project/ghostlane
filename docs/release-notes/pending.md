### Uploads through a Jitsi room no longer stall

Since the move to the Rust core a large upload through a Jitsi room (a video, a backup) could stop and never go on when the connection lost a packet. A Jitsi bridge keeps at most 50 messages of a participant waiting and drops the oldest without a word; after one lost packet everything sent behind the gap reaches that queue at once, and the app could have 70 to 90 messages on the way. It now keeps at most 40 on the way.

### A VLESS link over WebSocket that waives certificate checks connects again

A VLESS link over WebSocket or HTTP upgrade with `allowInsecure=1` (a server with a self-signed certificate) was refused since the move to the Rust core. It is carried now, as VLESS over TCP, gRPC and XHTTP, Trojan and Hysteria2 links already were, and the app's log says that the server's certificate is not verified. A pin beside the flag still wins, and a Reality line never reads it.

### Lines over HTTP upgrade reach sing-box servers again

Since the move to the Rust core a line over HTTP upgrade (`type=httpupgrade` in a link) did not connect to a server run by sing-box. The core sends the upgrade request with a `Sec-WebSocket-Key` header, as current Xray does, and a sing-box server answers such a request with 404. When a server refuses the upgrade (a 4xx answer, or a close before any answer), the app now opens one more connection and sends the request without that header, as Xray up to v26.4.25 did, and remembers the server for ten minutes, so later connections start that way and cost one connection. A network change forgets what it remembered. Servers run by Xray were not affected.

### MikroTik

`docs/routers.md` has a guide for RouterOS 7: the CLI's container image runs on a MikroTik as it is, with the router sending its devices to the container's proxy port. Checked on a Cloud Hosted Router 7.25.2. A container in tun mode is not a gateway for other devices; `docs/cli.md` said otherwise and is corrected.

### A leftover proxy address of our own is cleaned up on macOS and Windows

An older build that was quit, updated or crashed in proxy mode could leave the system's automatic proxy configuration pointing at the app's own address, `http://127.0.0.1:10809/proxy.pac`, and every later proxy session put it back. The app no longer restores that address, on macOS or on Windows, and on macOS it switches it off before the tunnel starts. A proxy configuration of the user's, or of another program, is left as it is.

### For providers: the app names itself Ghostlane, and a page of its own

A provider's panel saw the app as `olcbox/<version>`, the name it had before, in its list of devices and in its rules. It now sends `Ghostlane/<version> (olcbox)`; the old word stays in the comment for a rule that looks for it. `docs/providers.md` is new: the link a provider's page writes, the headers the app reads and sends, how a device limit is answered, and a ready entry for a Remnawave page's list of apps (`docs/providers/remnawave-app-config.json`: iPhone, Android, Android TV and macOS, in the page's five languages).

### The app says so when a provider turns your device away, on more kinds of panels

When a provider turns a device away, because too many devices use the list or because the device is blocked, the app says so, with the provider's reason when there is one, and shows no servers until the provider lets the device in again. Before, some providers' answers were taken for an error, or for an empty list, and the old servers stayed. A blocked device now has its own sentence: "Your provider has blocked this device. Ask your provider."
