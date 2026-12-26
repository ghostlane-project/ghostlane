### On every system

- The app is one calm column, also on tablets, sideways phones and wide windows. One button: Connect, Connected, Disconnect.
- A failed connection says in your language what happened and what to try.
- Settings are the same everywhere: General, Connection, Server lists, Help.
- The app no longer freezes when you dismiss the explanation before your first connection.
- Words are plainer in all four languages: "server" for what you pick, "server list" for what your provider gives.
- Screen readers name every button, also in questions such as "Add server list?".
- With no server yet, the screen says what to add. Adding a list says whether it worked, and if not, why.
- The app finds a DNS server that works by itself: when one is silent or refuses, the others are asked at once and the one that answers is kept.
- A dark app icon you can see, also at small sizes. Updates and "Remove?" questions look like the rest of the app.

### Android

- A server or a list can be shared to Ghostlane from a chat or a browser. The notification names your server.

### iPhone and iPad

- Sites open in a room also when its server is in a country the first DNS server refuses, such as France.
- The app stays dark in Light mode too, and the camera screen speaks your language.

### Windows, macOS and Linux

- Opening the app again shows the one already running, not a second copy.
- The tray menu says what is connected and can connect, disconnect and quit. On Linux a click on the icon opens the window (a double click on GNOME).
- Linux: the window is dark like the app, and the AppImage starts without installing anything.
- Windows and Linux: server flags are shown as flags.
- Windows: removing Ghostlane also removes the network driver, rules and link handler it had set up. Your lists stay.
- Saying No to the administrator question shows one plain sentence. Linux asks for the password once per connection.
- Linux: the tunnel now starts on systems that run no programs from /run, such as Ubuntu and Debian.

### Command line

- `ghostlane` on its own opens a menu: paste your provider's link, pick a server, connect. Messages say what to type next.
- Scripts should use `--json`; the text for people has changed. In a terminal, `ghostlane connect DE` now waits until connected.
