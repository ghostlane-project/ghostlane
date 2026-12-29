### Every system

- A light theme: Settings, Theme. Dark, light or like the system. It stays dark until you choose.
- A guide that opens from the app: Settings, Guide. While you have no servers, the home screen leads to the page on adding them.
- A server list in JSON or Clash format gives its VLESS servers with encryption too.
- Adding a list says how many servers were left out and why.
- Pasting, scanning or opening something only adds servers. Restoring a copy is a question of its own.
- The home screen says when the rules of a list send some sites directly, without the VPN.
- A list from a plain `http://` address can be changed on the way: the app asks before it takes one.
- While connected, the app loads lists and updates through the connection.

### Windows, macOS and Linux

- With the system-wide tunnel, site names are asked for through the VPN only. Devices of your local network stay reachable by their addresses.
- On Windows and macOS programs cannot go around the tunnel.

### Windows

- On a computer with several network connections, for example a cable and Wi-Fi, the system-wide tunnel uses the one Windows uses. It could pick a Wi-Fi that was not connected, and then nothing connected.
- The installer gives the app a folder of its own that only an administrator can change.
- If Java options are set for your Windows account, the app asks you to remove them before it starts the tunnel.

### macOS

- When a session restarts, traffic waits for it instead of going out by itself.
- In proxy mode the web proxies you had set are switched off, and come back when you disconnect.

### Linux

- The app needs `nftables`. Programs that run as root and containers use the tunnel too.

### iPhone and iPad

- Lists and keys are not part of a backup. On a new phone, add your lists again.
- On a locked phone the VPN is switched off only after you unlock it.
- A link or key the app copies leaves the clipboard after ten minutes.

### Android

- After Android restarts the VPN by itself, traffic waits until the line is up.
- Screens that show keys cannot be captured.
- In proxy mode the app asks other programs for the login shown in the settings.

### Command line

- With `connect --tun` the tunnel stays while lines change, and lists are loaded through the line.
- In a terminal, `connect` ends with code 4 when the VPN is up but site names go outside it. Scripts read `names_outside` in `status --json`.

The documentation has a site now: https://ghostlane-project.github.io/, in English and in Russian, and for users in Persian.
