### Removing the app on Windows

Removing Ghostlane now also takes away what it had set up outside its own folder: the network driver and rules, the links it opens, and a system proxy that still pointed at it. Your lists and settings stay, so an app installed again finds them. An installer that runs without a window can no longer restart the computer on its own.

### The app icon

The lanes of the icon can now be seen, also at small sizes and on a dark taskbar. On a Mac it is no longer larger than its neighbours, on round Android icons it is no longer cut, and it follows themed icons on Android and the dark and tinted styles on iPhone.

### The tray and menu bar icon

On a Mac the menu bar icon is no longer faint while the VPN is off: it is at full strength, with an open front dot when off and a filled one when connected. On Linux the tray shows the app's own rounded icon, framed in green while connected.

### iPhone and iPad

The app stays dark in Light mode too: no white flash at launch, a readable clock and battery, dark system sheets. The camera question, the scanner and its messages are now in your language, Persian included. Closing a file picker or a share sheet no longer brings up an alert. If the camera is off, a button takes you to the app's settings. The system now calls the app's VPN part Ghostlane.

### Installing and updating

- Linux: the AppImage now starts on current systems without installing anything. Allow the file to run, then open it.
- Linux: an update takes the old file's place. Quit Ghostlane and open it again to start the new version.
- Windows: Task Manager, the question before administrator rights and the file's properties now say Ghostlane, not Java.
- Windows: the installer has its own pictures, can open Ghostlane when it is done, and the list of installed programs links to help.
- macOS: About names who made the app, and macOS older than 11 now says it cannot run it.
- Macs older than macOS 13: the app says that the system-wide tunnel needs a newer macOS.

### Android

The clock and battery can be read when the phone is in light mode, and the app no longer starts on a grey screen.

Permission for notifications is asked after your first Connect, with one line that says what it is for.

The notification names the server you are on, says nothing about being protected before you are, and can be swiped away after a connection that failed. On Wi-Fi, the VPN no longer makes the phone behave as if on mobile data.

The Quick Settings tile speaks your language, and a tap while it is connecting stops the connection.

A server or a server list can be shared to Ghostlane from a chat or a browser. The app's language can be chosen in the phone's settings.

Folding the phone, split screen or the switch to dark mode no longer closes what you had open. On a TV the highlight stays visible.

### When something goes wrong

A failed connection now says in your language what happened and what to try, instead of an engineer's sentence in English. The details are still in the log.

### Adding a server list

Adding a list from a file or a QR code now says whether it worked, and if it did not, why. A link that cannot be reached says so instead of calling the link wrong, and the screen says while a list is loading.

### Administrator rights on computers

- Answering No to the administrator question now shows one plain sentence about what to do, instead of the system's error.
- On Linux the password is asked once per connection: disconnecting asks nothing, and the app says what the question is for.
- On Linux the network list now shows Ghostlane's own name (ghostlane-app0).

### The tray icon on Linux

The icon by the clock on Linux now opens the window on a click (a double click on GNOME), and its menu looks like the rest of your desktop.

### One column in every window

The app is now a single column on every screen. On a tablet, a phone held sideways or a wide window on a computer it stays an easy width in the middle, and the list still scrolls from the empty sides. The settings keep the same width as the list.

### The status strip and the main button

One pair of words for every server: Connect, Connected, Disconnect. The strip at the top now names the server you are on, shows its whole name, and gives the delay in your language. What the app is trying while it connects stands there quietly, no longer in a red box. With Lowest latency chosen, no more names cut in half.

### Proxy mode on a computer

While connected through the system proxy, a line under the strip says that only apps using the proxy are covered, and opens the connection mode.

### The name beside the logo

The small engine name beside Ghostlane is gone on Android and on computers.

### The window on Linux and Windows

On Linux the window's title bar and border are now the app's own dark ones, whatever colours the desktop uses. It still snaps, tiles and resizes like any other window; starting the app with `OLCBOX_LINUX_FRAME=system` brings the desktop's frame back. On Windows and Linux the title bar, the taskbar and the window switcher show Ghostlane's icon in place of Java's.

### Flags on Windows and Linux

A server's flag is now a flag on Windows, where it was two dark letters, and on a Linux desktop with no emoji font, where it was an empty box. A list that names its servers by country code alone gets its flags there too, as it already did on the phones and the Mac.
### The command line on Linux servers and routers

`ghostlane` on its own now opens a simple menu: paste your provider's link, pick a country or a server by its number, and it connects while telling you what it tries. Servers named only with a flag, like "🇩🇪 Germany", can be connected by country. Messages say what is wrong and what to type next, for example when a command needs `sudo`. A link is not shown while you paste it, and `ghostlane add -` asks for one, so that it stays out of the shell's history. The packages for servers also bring completions for bash, zsh and fish and a man page.

For scripts, `--json`, the exit codes and the commands keep their meaning. The text for people has changed, so a script that reads it should use `--json`. On a terminal, and that includes `ssh -t` and `docker exec -t`, `ghostlane connect DE` now stays until a server is connected and fails when none is; anywhere else it returns at once, as before.

### Search keys and long settings pages

On a computer, Ctrl+F (Cmd+F on a Mac) and / now open the search whenever the list is in front of you, also after you have been in the settings. A long set of server lists in the settings uses the whole height of the window, where it used to stop halfway down.
A server's flag is now a flag on Windows, where it was two dark letters, and on a Linux desktop with no emoji font, where it was an empty box. A list that names its servers by country code alone gets its flags there too, as it already did on the phones and the Mac. The other signs people put in front of a name, a shield or a bolt, are pictures on such a desktop as well.

### The button you are on

With a keyboard or a mouse, the card or button you are on now lights up. On the dark cards the mark was dark and could not be seen.

### The app on a computer

- Opening Ghostlane again brings back the window of the one that is running, instead of starting a second copy.
- The tray menu says what is connected, and offers Open, Connect or Disconnect, Settings and Quit. On Windows a click on the icon opens the window.
- The first time the window goes to the tray, a notification says that Ghostlane keeps running there.
- On Windows and Linux a notification says so when the VPN drops while the window is away.
- Without a tray (GNOME), closing the window while connected asks first, and Settings has a Quit row.
- The window fits the screen it opens on, and comes back where you left it.
- Messages at the foot of the window stay long enough to be read, and a click sends them away.
- macOS: the Dock icon brings the window back, a server list link shows the window, and Settings (Cmd+comma), Close (Cmd+W) and Minimize (Cmd+M) work.
- Linux: the AppImage puts Ghostlane in the applications menu, with its icon.
- Windows: the first connection in the system-wide mode no longer leaves the old window behind.

### Sheets and questions

The app no longer freezes when you tap beside the first Connect explanation, or swipe it away, or press Back. That now means "Not now".

On a computer the welcome screen no longer promises a QR code that cannot be scanned there.

On a computer the explanation before the first Connect is a few short lines about what will really happen, with a button to use the proxy instead where that is possible.

On a computer, messages stay long enough to read (a press closes them), and the QR window fits the smallest window and closes with Escape.

Plainer words where you add a server, choose a connection mode and check a connection. The experimental olcRTC switch moved to Diagnostics, beside Debug.

The offer of a new version and every "Remove?" or "Add?" question now look like the rest of the app. The offer names the version and its size, shows how far the download is, and can be hidden while it downloads.

With very large text the two choices in your own routing rules stand one under the other instead of breaking their words.

The Android QR scanner shows where to put the code, and after a refused camera it stays, says what to do and opens the app's settings.

### The main screen

- With no server yet, the screen now says what to add: the link, QR code or file from your provider.
- The small grey text is brighter and can be read, and the error mark has its dot.
- What the mouse, the Tab key or a TV remote is on is now plain to see. On a computer, resting the mouse on an icon shows its name, the list has a scrollbar and all the filters are in sight.
- The sort button opens the three orders by name: the provider's order, by latency, by name. Measuring has a dial icon.
- Pressing a full room says that it is full. Holding your own server no longer flashes an empty screen.
- Your own servers are under "My servers", and a selected server says "Looks like" before how its traffic looks.

### Settings

- The settings are the same on every platform, in four groups: General, Connection, Server lists and Help. Connect on launch and checking servers on launch are on the first page now.
- Help has the log, help and feedback, the privacy policy, the source code and the welcome screen.
- Escape, and on iPhone a swipe from the edge, goes back one page. Pages are no longer cut short on a phone held sideways or on a tablet.
- The log has Save and Share, and says whether it worked without closing.
- How often server lists are updated is chosen from a list: every hour, every day, every week and so on. Times are shown in your own time zone.
- On a Mac, pressing the system-wide tunnel card installs it. Showing the welcome screen again now works from the settings.
- A failed update download is shown in the update window.
