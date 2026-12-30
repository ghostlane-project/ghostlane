### Android, Windows, macOS and Linux

- When the app cannot check for updates, it says so in your language and what to try.

### Command line

- Rooms on Telemost and WB Stream, and rooms over the SEI lane, are listed with a note. `connect` no longer tries them.

### iPhone and iPad

- When Hysteria2 carries nothing, the app moves to a line over TCP to the same country, also in lists that put the protocol in the middle of a name.
- When a connection fails, **What to do** under the message opens the guide where that message is explained.
- Meeting rooms: each connection has keys of its own when the room's server runs olcRTC 0.22.0 or newer. Whoever learns the room's key later cannot read what was recorded before.
- A room's link can name the key of its server. The app then connects to that server only, and says so when another one answers.
- In a room, the app sooner leaves a relay server that has stopped answering.

### iPhone and iPad

- In 1.0.561 the VPN could connect and pass no traffic. Fixed.
