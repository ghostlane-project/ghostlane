### Windows: a network adapter named in the system's language

On a Windows whose adapters carry names in its own language (a Russian Windows calls Wi-Fi "Беспроводная сеть"), no line of any kind started: the log ended with "interface ... does not exist" and unreadable letters in place of the name. The app read the adapter's name in the wrong encoding. It now reads it as it is written ([#315](https://github.com/ghostlane-project/ghostlane/issues/315)).

### Windows: the tunnel waits for the DNS Client service

In the tunnel mode a connection could fail right after the adapter came up, with "No MSFT_DNSClientServerAddress objects found ... 'Ghostlane-Tun'", mostly on machines with many virtual adapters. The app now waits, up to 30 seconds, until Windows' DNS Client service knows the adapter before it gives it the tunnel's resolver ([#310](https://github.com/ghostlane-project/ghostlane/issues/310)).

### Desktop: Settings name the SOCKS port that is really open

In the Proxy mode, Settings → Connection named `127.0.0.1:10808` as the SOCKS address and the PAC target, while a line other than a room listens on another port (10810 unless it is taken). While the proxy is on, both rows now name the port that is open, so it can be typed into a program that does not follow the system's proxy ([#311](https://github.com/ghostlane-project/ghostlane/issues/311)).

### Lowest latency: Leave disconnects

With Lowest latency selected, Leave measured the servers again and connected again. It now disconnects and keeps Lowest latency selected; a tap on the Lowest latency card still measures and reconnects. Thanks to @grixan482 ([#313](https://github.com/ghostlane-project/ghostlane/issues/313), [#309](https://github.com/ghostlane-project/ghostlane/pull/309)).
