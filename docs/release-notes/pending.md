### Removing the app on Windows

Removing Ghostlane now also takes away what it had set up outside its own folder: the network driver and rules, the links it opens, and a system proxy that still pointed at it. Your lists and settings stay, so an app installed again finds them. An installer that runs without a window can no longer restart the computer on its own.

### The window on Linux and Windows

On Linux the window's title bar and border are now the app's own dark ones, whatever colours the desktop uses. It still snaps, tiles and resizes like any other window; starting the app with `OLCBOX_LINUX_FRAME=system` brings the desktop's frame back. On Windows and Linux the title bar, the taskbar and the window switcher show Ghostlane's icon in place of Java's.
