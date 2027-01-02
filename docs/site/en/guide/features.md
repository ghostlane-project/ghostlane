# Features

What Ghostlane does on each system, in one table. How to do each thing is on the other pages.

"Console" is the `ghostlane` command for Linux servers and routers ([the command line](../../../cli.md), [routers](../../../routers.md)).

| Feature | Android | Android TV | iPhone, iPad | Mac | Windows | Linux | Console |
| --- | --- | --- | --- | --- | --- | --- | --- |
| Add a list by link | yes | yes | yes | yes | yes | yes | yes |
| Add a list from a file | yes | yes | yes | yes | yes | yes | no |
| Read a config of Xray, sing-box or Clash | yes | yes | yes | yes | yes | yes | from a list's address |
| Add a WireGuard or AmneziaWG `.conf` | yes | yes | yes | yes | yes | yes | yes |
| Scan a QR code | yes | no | yes | no | no | no | no |
| Send a list from your phone | without a camera | yes | no | no | no | no | no |
| VLESS with Reality, Hysteria2 (also [through a relay](protocols.md#hysteria2-through-a-relay)), XHTTP, TUIC, AnyTLS, WireGuard, AmneziaWG, MASQUE, olcRTC rooms | yes | yes | yes | yes | yes | yes | yes |
| VLESS over TLS, WebTunnel, Trojan, Shadowsocks, VMess, SOCKS5 | yes | yes | yes | yes | yes | yes | no |
| Smart connect | yes | yes | yes | yes | yes | yes | own failover |
| Lowest latency | yes | yes | yes | yes | yes | yes | no |
| Country bypass and your own rules | yes | yes | yes | yes | yes | yes | no |
| Provider's routing | yes | yes | yes | yes | yes | yes | no |
| Services by country: [a country for each service](services.md) | yes | yes | yes | yes | yes | yes | no |
| Groups of a Clash list: [a server for each site](routing.md#by-the-lists-rules) | yes | yes | yes | yes | yes | yes | no |
| With either of the two: a page of what goes where, and sites sent by hand | yes | yes | yes | yes | yes | yes | no |
| A list's rules by program | Android 10 and newer | Android 10 and newer | no | yes | yes | yes | no |
| Whole device through the VPN | yes | yes | yes | yes | yes | yes | tun mode |
| Proxy mode | yes | yes | no | yes | yes | no | yes |
| Apps outside the VPN | yes | yes | no | no | yes | no | no |
| Kill switch | Android's own | Android's own | yes | yes | yes | yes | yes |
| Share the VPN with your home network | no | no | no | yes | yes | yes | no |
| Copy a server for your router | yes | yes | no | yes | yes | yes | no |
| Automation | intents | intents | Shortcuts, Siri (iOS 16.4 and newer) | no | no | no | commands |
| Quick switch | tile | no | Control Centre (iOS 18 and newer) | menu bar | tray | tray | no |
| Updates itself from GitHub | APK | APK | no | yes | yes | yes | no |

## Notes

- Lists. A list can be made for another app: see [add your servers](add-servers.md). What the provider says about your plan (traffic, end date, a note, support and website links) shows with the list, and a list with no servers says why. Encrypted links open only in released builds. A list with a hidden or encrypted address has no router copy. A TUIC, AnyTLS, WireGuard, AmneziaWG or MASQUE server is copied for a router as its link only.
- Rooms. olcRTC rooms show how many seats are free, and say when one is full or its key is no longer valid. Rooms are not measured until you are connected to one.
- Servers you do not want. You can search, filter by protocol, sort by latency or name, pin a server, fold a list, remove a list, and remove a server you added on its own.
- Languages. English, Russian, Chinese and Persian, following the system. Persian is laid out right to left on Android. Dark, light or system theme.
- Log. A log you can save or share. Server addresses are replaced by short tags.
- Privacy. No account, no analytics. See the [privacy policy](../../../privacy.md).

## Phones and TV

- Android keeps the VPN interface up through a reconnect, a change of server or a lost network, so apps on the VPN wait instead of going out directly. **Always-on VPN** with **Block connections without VPN** covers the app being stopped.
- Phones use local ports that ask for a login only the app knows, so other apps cannot use them.
- On the iPhone the tunnel takes IPv6 as well as IPv4. An olcRTC room follows the phone from Wi-Fi to mobile data and back.
- On Android, screens that show a key cannot be screenshotted.
- On the iPhone, your lists and keys are not in device backups, so a new phone is given the lists again. A link or a key that the app copies leaves the clipboard after ten minutes. Turning the VPN off from a locked phone asks you to unlock it.

## The desktop

- A core or engine that stops is restarted behind the tunnel, and another server chosen while connected is started behind it too, so there is no moment when traffic goes out directly. Changing the connection mode, routing or proxy settings restarts the connection.
- With smart connect on, a server that stays down or falls silent is replaced by another of the same country. In Proxy mode a server that only falls silent is not noticed.
- Closing the window leaves the app in the tray or menu bar. On a Mac it can also leave the Dock.
- Linux kill switch: it holds what root runs, containers and virtual machines too, and the block does not outlast a restart. The `ghostlane` command has its own ([the command line](../../../cli.md)).
