### Rooms on Bitrix24

Rooms on Bitrix24 (olcRTC over its video conferences, the lane `datachannel`). A room is written as `<portal>/<alias>` or as the conference's link.

### Connecting on a computer that runs another proxy program

A room no longer fails with "Address already in use" when another VPN or proxy program holds ports 10808 and 10809: Ghostlane takes free ones for the session. A line that comes up and carries nothing now says so in your language, and what to do.

### A first connect that leaves a silent server

When the server you tap does not answer, Smart connect now takes another one from the same list, of the same country first, and says so. A country is also read from the flag in a server's name.

### Android 7 or newer

The build on the releases page now needs Android 7, as the one on Google Play did already.

### The iPhone app on a Mac

Quitting the app now turns its VPN off, as quitting the Mac version does. With the kill switch on, it stays.

### The name in Settings, on an iPhone

A VPN profile made before the app was called Ghostlane kept its first name in Settings. It is renamed at the next connection.

### A list without an end date

A list whose provider sends a date many years away no longer says "Traffic · resets in 2862d". It says "Traffic".

### Signed on Windows

The Windows installers and the program in them are signed now. Windows names the publisher when it asks for administrator rights, where it said that the publisher is unknown.

### Removing the app on Windows

Removing Ghostlane now also takes away what it had set up outside its own folder: the network driver and rules, the links it opens, and a system proxy that still pointed at it. Your lists and settings stay, so an app installed again finds them. An installer that runs without a window can no longer restart the computer on its own.
