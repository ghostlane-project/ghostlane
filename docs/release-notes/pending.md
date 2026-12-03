### macOS: leave the Dock while the window is closed

There is a new setting on the Mac app, "Leave the Dock when closed", off by default. Closing the window already left Ghostlane running in the menu bar. With the setting on, it also leaves the Dock and the app switcher until you open it again from the menu bar icon, with a second launch, or with a `ghostlane://` link; it then comes back to the Dock with its window in front. If the menu bar icon could not be made, the app stays in the Dock whatever the setting says. The row is shown on a Mac only. Asked for in #146.

### The log page redraws less

Once the log list was full, every new line made the app throw away and redraw every visible line. Each line now keeps one id for as long as it is in the list, and on the iPhone and the desktop the main screen no longer reads the log at all, only the page that shows it. This is the first, cheap part of the iPhone memory growth in #140; the rest waits for a measurement on a phone.

### Providers: the Remnawave page downloads the installer

In the config a provider brings into a Remnawave panel ([providers](../providers.md)), the buttons for macOS, Windows, Linux and the Android APK now download the installer itself, from the latest stable release, where they used to open the list of every file of a release. The Mac has two buttons, one for Apple silicon and one for Intel.

### Build

Gradle 9.9.1, the Android Gradle Plugin 9.5.1 and Ktor 3.6.1. DataStore stays at 1.2.1: its 1.3.0 asks for Android 7, and the app still runs on Android 6.

The macOS packages are signed with a second try when Apple's timestamp server does not answer; one such moment failed a build of 1.0.511.

### Rooms on Kontur Talk

Rooms on Kontur Talk (olcRTC over its meetings' Jitsi bridge, the lane `datachannel`). A room is written as the room's link, with or without the `https://`.

### Rooms on DION

Rooms on DION (olcRTC over its video calls, the lane `vp8channel`). A room is written as the event's link or as the bare slug a list carries. A carrier name this version does not know is no longer read as another carrier: it is refused with a line that says to update the app.
