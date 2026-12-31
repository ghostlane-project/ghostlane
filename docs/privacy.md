# Ghostlane privacy policy

Effective 2026-12-29. Applies to the Ghostlane app on iOS, Android, macOS, Windows
and Linux, published from this repository.

## What the app collects

Nothing for itself. The app has no account, no sign-in, no analytics, no
advertising identifier and no crash-reporting service. It does not ask for your
name, e-mail, phone number or location, and it does not read your contacts,
photos or files beyond a server-list file you choose to import.

## What the app tells the provider of a server list

When the app refreshes a server list, it tells the list's provider which device
it is: a random identifier, the device model, and the system's name and version,
so the provider can count the devices that use one server list. Nothing else
about the device or its owner is sent. The iOS packet tunnel's room refresh and
the Linux command-line client send the same. Nothing of this is
sent to a list address that begins with `http://`, where anyone on the way could
read it.

The identifier is made the first time the app needs it: at the first refresh of
a server list, or at the first olcRTC session; the command-line client makes its
own when it first starts. It is not the device's
advertising or hardware identifier, and it is not linked to a name or an account
inside the app (the app has none). On iOS and Android it is kept with the app's
data and goes with it when the app is removed. iPhone and iPad leave it, with your
lists, out of device backups, and Android leaves it out of its cloud backup;
Android's transfer to a new phone carries it over. On a computer it is a file in the app's data folder, which you can
delete: `~/Library/Application Support/Olcbox/device_identity` on macOS,
`%APPDATA%\Olcbox\device_identity` on Windows, `~/.olcbox/device_identity` on
Linux, and `device-id` in the state directory of the command-line client
(`/var/lib/ghostlane` unless it is told another). A new identifier is a new
device to the provider. When the app cannot read the identifier it has, it sends
none rather than a new one.

What a provider keeps is the provider's to say, and deleting it is asked of the
provider.

## What stays on your device

- The server lists you add, and the servers in them.
- Your settings: the selected server, routing mode, and the intervals at which
  lists are refreshed.
- The app's own log and the diagnostics export, which you can share if you choose
  to. Before export the log is scrubbed of addresses and credentials.
- For one of the meeting services, what that service gave the app so that it
  comes back as the same guest, in one file. It holds no name of yours and names
  no room, and keeps at most 64 entries, the oldest going first. Removing a
  server does not remove its entry; removing the app's data does.

None of this leaves the device unless you export and send it yourself.

## Where the app connects

While you are connected, the app's own requests for lists, their routing files and
room checks go through the connection, or are not made.

- **The server-list URL you added**, to download and refresh that list. Each
  refresh carries the device identifier described above.
- **The files a server list's routing names**, when its provider sends routing
  with site lists of its own: the app downloads them from the addresses the
  provider gives, or from GitHub when it gives none, and asks again once a week.
  The request says the app's name and nothing about you, your device or the list.
  Switching the list's routing off in the routing settings stops these requests.
- **The VPN servers in that list**, to carry your traffic. What those servers do
  with it is governed by whoever operates them, not by this app. An olcRTC room
  is joined at its meeting service, which sees your address as it does any guest's,
  and the room's server is told the device identifier when a session starts. A
  list may bring a line that passes through a meeting service's relay: that
  service sees the address you connect from and the amount of traffic, not the
  content.
- **DNS servers**, to look names up. Names that do not go through the tunnel
  (your VPN server's own, the ones the app downloads your server list and its
  updates from, a room's meeting service, sites you open directly, and with
  "Only blocked sites through the tunnel" every name its lists do not have) are
  asked of your network's own servers. When these refuse, fail or are late, public ones
  are asked: Yandex, Quad9, Cloudflare or Google. With a private DNS provider
  chosen on an Android phone, your VPN server's name and the app's downloads are
  asked of that provider alone. On iPhone and iPad the system asks for the
  downloads, of your network's own servers alone. Names you open through the
  tunnel, a room included, go to the server with the connection, and the server
  finds the address itself.
- **A check that the tunnel works**, when a connection starts: one small HTTPS
  request to `1.1.1.1/cdn-cgi/trace` (or `cloudflare.com/cdn-cgi/trace`) through
  the tunnel. Its answer is the exit's address and country, which the app shows.
- **A latency check** while connected: one small HTTPS request to
  `www.gstatic.com/generate_204` through the tunnel every 30 seconds while the
  home screen is in the foreground, so the app can show the channel's response
  time. On a computer, measuring a server you are not connected to sends the same
  request through that server.
- **Smart connect**, before connecting (on by default; switched off in
  Settings). Through each server and each kind of connection it tries: one request to
  `www.gstatic.com/generate_204` and a 64 KB download from `speed.cloudflare.com`,
  or from `ajax.googleapis.com` when that site refuses the server's address.
  When the list has an olcRTC room, outside any tunnel: one request each to
  `www.gstatic.com/generate_204` and `ya.ru`, to recognise a network that lets only
  domestic sites through.
- **Checks during a connection**, so that a server that stopped answering is
  noticed. When your traffic is sent and next to nothing comes back, the app
  sends small HTTPS requests through the tunnel: on Android and a computer to
  `www.gstatic.com/generate_204` and, if that brings nothing, to the tunnel check
  above; on iPhone and iPad, with Smart connect on, to `www.gstatic.com/generate_204` and
  `cp.cloudflare.com/generate_204`. With Smart connect on, the other servers it
  may move to are first checked the same way as before a connection.
- **Room checks** for olcRTC rooms. While your list of servers is open, the app
  asks `proofkit.org` how full each of its rooms is, whoever gave you the list,
  naming the room by a one-way handle derived from its key (the first
  16 hex digits of its SHA-256), never the key itself. When you press **Check the
  connection** on a room's own page, the app joins the room and sends a few small
  requests to `www.google.com/generate_204` through it.
- **A partner link resolver**, only when you open a partner link that has to be
  turned into a server-list URL. That request carries the link.
- **GitHub**, to check for updates on the desktop builds and on the Android build
  published on GitHub. The builds from the App Store and Google Play are updated
  by their stores and never ask. The request fetches the release list and names
  the app's version; it carries no device identifier.

Apart from the device identifier, where this list names it, none of these
requests carries anything that identifies you or your device.

The app has no purchase of any kind, and no screen of it links to `proofkit.org`
or to a shop. The pages it opens for you are this project's pages on GitHub and
the ones your list's provider puts on a button.

## Camera

Used only to scan a server-list QR code, only while you are on the scanner
screen. No photo or video is recorded, stored or uploaded.

## Children

The app is not directed at children. It asks no one's name or age, and the device
identifier says nothing about who uses the device.

## Changes

Changes to this policy are made in this file, in this repository, where the
history is public.

## Contact

Open an issue in this repository.
