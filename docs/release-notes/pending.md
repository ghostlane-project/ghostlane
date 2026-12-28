### Servers

- A Hysteria 2 link can ask to go through a relay (`relay=`): such a line is shown as Relay and tried after the direct ones.
- Hysteria 2 servers with port hopping work: the app moves between the server's ports, as a link, a Clash, sing-box or Xray config says.
- Links with the `fm=` setting that some panels write are read. A server that asks for a disguise or a transport the app does not have says so when you connect it, instead of never answering.
- Pages start to open sooner over Hysteria 2: the first answer of a new connection comes in half the time. On a line of 80 ms that is 81 ms instead of 162, and 93 instead of 188 beside six downloads.
- Right after connecting, or on another network, sites no longer fail to open because many names were asked for at once.
- The first connection after the phone or the computer wakes from sleep no longer fails on servers with VLESS Encryption.
- A long upload over Reality with Vision is no longer encrypted twice.

### On phones

- Android 10 and newer: an app you leave out of the VPN can no longer send its connections through it.
- Many uploads at once, a photo backup for example, share a limit on memory, as downloads already did.

### On every system

- When a server is tried before connecting and does not pass, the log says which request failed and how.
- A meeting room no longer fills up with old guests of the same phone or computer: a connect and a check come back as the guest the room already knows.

### Routing

- On Android, iOS and macOS a new install whose system region is Russia, Iran or China starts with that country's sites and the local network going directly, so banks and state sites see the address they expect. An app already installed keeps its mode, and Settings changes it as before.
