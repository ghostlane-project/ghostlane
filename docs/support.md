# Ghostlane support

Ghostlane is a free, open-source VPN client. You bring a server list from your
provider; the app connects to it. It has no account and nothing to buy.
[По-русски](support.ru.md).

## Install

- iPhone and iPad: the [App Store](https://apps.apple.com/app/id6795355210).
- Android and Android TV: [Google Play](https://play.google.com/store/apps/details?id=org.proofkit.app) or the [APK](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-universal.apk).
- Mac: [for Apple chips](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-mac-arm64.dmg) (M1 and later) or [for Intel](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-mac-x64.dmg).
- Windows: the [installer](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-win-x64.exe).
- Linux: the [AppImage](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-linux-x64.AppImage). Allow the file to run (Properties → Executable, or `chmod +x`) and open it.
- Everything else: the [releases page](https://github.com/ghostlane-project/ghostlane/releases).

## Getting a server list into the app

Tap **+** on the home screen, then one of:

- **Paste a link**: a server-list URL, a single server link (`vless://`,
  `hysteria2://`, `trojan://` and others), or an olcRTC room link. A link made
  for another client works too: paste it as it is.
- **Scan a QR code**: the camera opens only while you are on that screen.
- **Open a file**: a server list saved as a file.

If your provider's page has a Ghostlane button, press it: the app opens and asks
before it adds the list. On a TV choose **From your phone** and scan the code.

The list appears grouped by where it came from. Pick a server and tap **Connect**.

## Transports

- **olcRTC**: a tunnel inside a WebRTC video call to a public meeting service.
  Rooms have a fixed number of slots; the occupancy bar shows how full each one
  is before you join.
- **VLESS with Reality**, **VLESS over TLS** (including through a CDN),
  **Hysteria2** (with Salamander obfuscation) and **XHTTP**.
- **WebTunnel**: from outside it is a visit to an ordinary website, with its own
  domain and certificate. Worth trying where Reality or Hysteria2 is cut.

Move between them as the network around you changes. If a transport does not
connect, try another one from the same list before changing servers.

**Smart connect** does this for you: when a server is published over several
protocols, the app checks them before it connects and takes the first that gets
through. It is on unless you switch it off in Settings, under General.

## Which sites go through the tunnel

Settings → **Routing**:

- **Mode**: everything through the tunnel, or a country's own sites direct.
- **From your provider**: shown when the list brings rules of its own. The
  switch turns them off for that list; press the line under it for the numbers.
- **Your rules**: choose **Direct** or **Through tunnel**, type a site or paste
  a whole list, press **+**. Yours come before everything else.

A change reconnects the tunnel. More on the [Routing](routing.md) page.

## A list with no servers

The app says why under the list's name: it has ended, its traffic is used up,
your provider paused it or closed access, or it has no place for this device.
Refresh the list after your provider has put it right, and the servers are back.
The support button on the list, where there is one, leads to your provider.

## Automatic server choice

The **Lowest latency** row at the top of a measurable server list makes that
choice local to the list. Connect gives the probes a six-second budget, displays
and sorts the answers that arrived, then starts with the fastest available
server. It never joins an olcRTC room just to rank it, and it moves to the next
server only after a connection fails outright.

## Latency

A server with an address (VLESS, XHTTP, TLS, Hysteria2) can be measured at any
time: the dial button in the list header measures the whole list, **Measure** on the
selected card measures one server, and the result shows at the right of the
card's title. An olcRTC room has no address to probe; measuring one would mean
joining it and taking a seat. So a room is measured only while you are in it:
the strip at the top shows the delay, such as `245 ms` (a small HTTPS request
through the tunnel, every 30 s while the home screen is open), and **Measure** on the connected card
measures it on demand. The sort button next to the heading (provider's order, by latency,
by name) only orders the list. Annotated screenshots (captions in Russian):
[connected](screenshots/help/latency-connected.ru.png),
[not connected](screenshots/help/latency-disconnected.ru.png).

## When something does not work

1. Check that the server list is current: pull to refresh, or open the list's
   settings and refresh it.
2. Try a different transport or server from the same list.
3. Save the log: the first button at the top of the home screen (a clock with
   an arrow) opens **Log**; **Save** saves a file, **Share** sends it. The same
   page is in Settings, under Help. The log is scrubbed of addresses and credentials. On iOS it also contains the packet tunnel's own
   trace, which is the part that explains a dropped tunnel.
4. Open an issue in this repository and attach the export. Say which platform,
   which transport, and what the network was (Wi-Fi or cellular, which country).

## Privacy

The app has no account and collects nothing for itself. When it refreshes a
server list, it tells the list's provider which device it is, so the provider can
count the devices that use one server list. See [privacy.md](privacy.md).

## Source

Everything the app does is in this repository. The olcRTC engine is at
[ghostlane-project/olcrtc](https://github.com/ghostlane-project/olcrtc).
