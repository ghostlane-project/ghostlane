# If something does not work

First the three questions people ask most, then every message the app shows, each under its own words, with what it means and what to do.

## Connected, but no site opens

1. Try another server, or another protocol of the same server. **WebTunnel** looks like a visit to an ordinary website and can work where Reality or Hysteria2 is cut.
2. Pull the list down to refresh it.
3. Check that sites open without the VPN. If they do not, the network itself is down.
4. Check **Routing** and **Split tunneling**: the site or the app may be set to go straight out.
5. In **Proxy** mode only programs that use the system proxy go through the VPN. See [what a proxy does not cover](kill-switch.md#what-a-proxy-does-not-cover).

## A list is refused or has no servers

The reason stands under the name of the list: it has ended, its traffic is used up, the provider paused or closed it, or there is no place for this device. All of them are decided by your provider. Where the list has a support button, use it. The messages are [below](#a-list-is-refused-or-empty).

## How to remove

- **A list:** press the trash button on the list's title row and confirm **Remove**.
- **Android and iPhone:** remove the app as any other. Its data goes with it, though a backup of the device can bring it back.
- **Mac:** turn the kill switch off first, then move Ghostlane.app to the Trash. The helper of the system-wide tunnel goes with it.
- **Windows:** remove Ghostlane in the system's list of installed apps. Your lists and settings stay in `%APPDATA%\Olcbox`; delete that folder if you want them gone.
- **Linux:** turn the kill switch off, quit, delete the AppImage. Your lists and settings are in `~/.olcbox`.

## Connecting

### Could not connect. Try another server, or open the log for details.

The connection did not start, and the app has no closer reason. Choose another server or another protocol of the same server. The log has the details.

### This server does not work on your network. Try another one.

The tunnel opened and nothing got through it: this server is blocked or broken on your network. Choose another one.

### No internet connection. Check your network and connect again.

The device has no internet. Check Wi-Fi or mobile data, then connect again.

### The server took too long to answer. Connect again, or try another server.

The server did not answer in time. Connect again, or choose another server.

### Could not prepare the connection. Refresh the server list, or try another server.

The app could not get this server ready. Refresh the list, or choose another server.

### Could not start the connection

The connection did not start. Try again, then another server.

### Could not select a server

The server could not be chosen. Refresh the list and choose it again.

### Could not connect: …

The words after the colon are the reason. Try another server.

### unknown error

The app could not tell what went wrong. Try again; the log has what it saw.

### Could not connect with Lowest latency. Tried up to … servers. Choose a server yourself or try again.

**Lowest latency** tried the fastest servers and none connected. Choose a server yourself, or try again.

### No server is picked. Choose one from the list, then connect.

No server is chosen. Choose one in the list and connect.

### Add a server first

There is no server to connect to. [Add your list](add-servers.md) first.

### Pick a server

No server is chosen. Choose one in the list.

### Add a working server first

The chosen server cannot be used as it is. Add a working one.

### Finish setting up this server first

Some settings of a server added by hand are empty. Fill them in.

### The last connection has not closed yet. Wait a moment and connect again. If it repeats, close Ghostlane and open it.

The last connection is still closing. Wait a moment and connect again. If it repeats, close the app and open it.

### A part of the app is missing. Install Ghostlane again.

The installation is damaged. Install the app again; your lists stay.

### Another program is using what Ghostlane needs to connect. Close other VPN apps, then connect again.

Another program holds what the app needs. Close other VPN apps and connect again.

### Another program on this PC takes over Ghostlane's connections, an antivirus for example. Add ghostlane-engine.exe from Program Files\\Ghostlane Runtime to its exceptions, or switch to Proxy in Settings.

A program on the PC, often an antivirus, intercepts the app's connections. Add `ghostlane-engine.exe` (in Program Files\Ghostlane Runtime) to its exceptions, or choose **Proxy**.

### In proxy mode the address must be 127.0.0.1. Change it in Settings, or use VPN mode.

Proxy mode listens on this computer only. Set the address to 127.0.0.1, or choose the VPN mode.

### This server works only in VPN mode. Switch to VPN mode in Settings.

This server cannot run as a proxy. Change **Connection mode** in Settings.

### Could not connect. Open Ghostlane.

The notification of a connection that did not start. Open the app to see why.

### Waiting for network...

The device has no network. The app connects when the network is back.

## What the system must allow

### Android did not allow the VPN. Press Connect again and choose OK.

You did not agree in Android's window. Press **Connect** again and agree.

### iOS did not let Ghostlane add a VPN. Press Connect again and choose Allow.

iOS was not allowed to add the VPN. Press **Connect** again and choose **Allow**.

### iOS did not start the VPN. Connect again. If it repeats, delete the Ghostlane VPN in iPhone Settings.

The system did not start the VPN. Connect again. If it repeats, delete the Ghostlane VPN in iPhone Settings and connect.

### The connection stopped right after it started. Connect again, or try another server.

The VPN stopped right after it started. Connect again, or choose another server.

### Ghostlane needs administrator rights to protect the whole computer. Press Connect and allow it, or switch to Proxy in Settings, which needs none.

Windows did not give the rights. Press **Connect** and allow it, or use **Proxy**.

### Ghostlane needs administrator rights to protect the whole computer. Press Connect and allow it.

Windows did not give the rights. Press **Connect** and allow it.

### macOS could not install the system-wide tunnel. The log has the details.

The Mac's helper for the system-wide tunnel was not installed. Try again; the log has the details.

### Not installed. Click to install

The system-wide tunnel needs its helper. Press the row to install it.

### Missing from this build. Install Ghostlane again.

This copy of the app has no helper. Install the app again.

### Approve in System Settings › General › Login Items

macOS waits for your yes. Switch Ghostlane on in System Settings, General, Login Items.

### No apps are chosen for the VPN. Choose them in Split tunneling, then connect.

**Selected apps only** is on and no app is chosen. Choose apps in **Split tunneling**, then connect.

### The chosen apps are no longer on this phone. Choose apps again in Split tunneling.

The chosen apps are no longer on the phone. Choose again in **Split tunneling**.

### Could not use your app list. Open Ghostlane.

The list of apps could not be applied. Open the app and choose the apps again.

### Connected. The new app list could not be applied; the VPN keeps the previous one.

The VPN is up with the old list of apps. Disconnect and connect to apply the new one.

### The VPN is down and the kill switch is blocking traffic. Connect again, or turn the kill switch off in the connection settings to unblock it. Either one asks for the administrator password.

The VPN is down and the kill switch holds all traffic. Connect again, or switch it off in **More connection settings**.

### The VPN is down and the kill switch is blocking traffic. Connect again, or turn the kill switch off in the connection settings to unblock it.

The same on a Mac: connect again, or switch the kill switch off.

## Rooms

### this room is full

The room has no free seat. Choose another room, or try later.

### This room is full. Choose another one.

The room filled up before you got in. Choose another one.

### KEY NO LONGER VALID · REFRESH THIS LIST

The room's key has changed. Refresh the list.

### The key does not match this server. Import the link again.

The key in the link does not fit the room. Add the link again.

### Your key for this room is no longer valid. Refresh the server list, then try again.

The key is no longer valid. Refresh the list.

### This room's server did not answer. It may be offline, out of date, or no longer hold your key. Try another room, or refresh the server list.

The server in the room does not answer. Try another room, or refresh the list.

### Nobody is serving this room right now.

There is no server in the room. Try later, or another room.

### This room's server runs a different olcRTC version. Update the app, or ask your provider to update the server.

The app and the server are of different versions. Update the app, or ask your provider to update the server.

## A list is refused or empty

### This list has ended. Ask your provider.

The list has ended. Renew with your provider, then refresh it.

### This list's traffic is used up. Ask your provider.

The traffic of your plan is used up. Renew with your provider, then refresh.

### This server list has expired.

Your provider says the list has expired. Renew with them.

### Your provider has closed access to this list. Ask your provider.

The provider paused the list. Ask them.

### Your provider's server refused the list…. Ask your provider if it is still valid.

The provider's server refused the request. Ask your provider whether the link is still valid.

### Server list not found

There is nothing at this address. Get the link from your provider again.

### This list has no place for this device. Ask your provider.

The list allows a number of devices, and all places are taken. Ask your provider to free one.

### Your provider has blocked this device. Ask your provider.

The provider blocked this device. Ask them.

### The provider could not read this device's id. Refresh the list; if it stays so, ask your provider.

The provider could not read this device's identifier. Refresh the list; if it stays, ask them.

### This list has no servers. Ask your provider.

The provider's answer holds no server. Ask your provider.

### This list is too large to load. Ask your provider.

The answer is larger than the app reads. Ask your provider.

### Could not reach the server that holds your list. Check your internet connection and try again.

The provider's server did not answer. Check your internet and try later.

### The server that holds your list has a problem…. Try again later.

The provider's server has a fault. Try later, or ask your provider.

### Updated …, … not updated. …

Some lists did not refresh. They keep their old servers; try again later.

### … server lists were not updated. …

No list refreshed. Check your internet and try again.

### No server lists to update

There is no list added by an address yet.

### not refreshed yet

The list has not been fetched since it was added. Press refresh on its title row.

### This list has no server a router can use: olcRTC rooms need the app.

The list holds only rooms, and a router cannot use them.

## Adding a list

### There is no server link in this text. Copy the link from your provider again.

Nothing in what you added could be read. Copy the whole link from your provider again.

### There are no settings in this text

There was nothing to add. Copy the link again.

### No server list was found in this text.

What was shared holds no server list.

### Link not recognised. Open your provider's bot and copy the server list link again.

A hidden link could not be opened. Open your provider's bot and copy the list link again.

### Not a Ghostlane import link

What you pasted is not a link. Copy it again.

### Import failed

The list could not be added. Check that the link is from your provider and try again.

### Could not read the file

The file could not be read. Check that it is the file your provider gave.

### This build of Ghostlane cannot open encrypted links. The builds from GitHub, Google Play and the App Store can.

This build cannot open such a link. Install a release from GitHub, Google Play or the App Store.

### Another link is waiting for your answer. Answer it first, then open this one again.

The app is still asking about another link. Answer it, then open this one again.

### The camera cannot be used on this device. Go back and paste the link instead.

This device has no camera. Paste the link instead.

### Camera unavailable

The camera cannot be used now. Allow the camera for the app, or paste the link.

## While connected

### … does not answer: connected through …

Your server stopped answering and the app moved to another. There is nothing to do.

### This server stopped answering. Moved to …

The same, said on an iPhone when you open the app.

### Could not check this server first: connecting anyway

The server could not be checked first. The app connects anyway.

### Reconnecting. Apps on the VPN wait. Press Stop to use them without it.

The VPN is reconnecting and the apps on it have no network meanwhile. **Stop** lets them out without the VPN.

### No answer

The server did not answer the measurement. It may still be blocked or down: choose another.

### no ping

No delay is known for this server yet. Press measure.

### Latency cannot be measured here: these servers have no address to reach

Rooms have no address to measure. Their delay shows while you are in one.

### Rules not followed here

Some of the provider's routing rules cannot be followed on this device.

### It names a mode this device does not have. Your own mode stays.

The provider asks for a mode this device does not have. Your own mode stays.

### Site lists that could not be used

Site lists of the provider could not be downloaded or used. The rest of the routing works.

### Not understood, left in the field: …

These lines were not read as a site or an address. Correct them.

### Android is blocking connections without the VPN, so the apps you excluded from it have no network.

Android blocks everything outside the VPN, so apps you left out have no network. Switch off **Block connections without VPN** in Android's settings, or let those apps use the VPN.

### Android is blocking connections without the VPN, so every app you did not select for it has no network.

The same for apps you did not select.

### Stopped: the VPN check failed

The check of the shared proxy failed and it stopped. Connect the VPN, then switch sharing on again.

### Could not start. The log has the details.

The shared proxy could not start. The log says why.

### Not found on this computer

A program you chose is no longer where it was. Choose it again.

### Could not read this list. You can still choose a file or a folder.

The list of programs could not be read. Choose a file or a folder instead.

### The selected server cannot leave programs outside. While it is in use, every program goes through the VPN.

With this server every program goes through the VPN. Choose another server to leave programs out.

### The list is full: up to … programs.

No more programs can be added. Remove one, or choose a folder.

### That is not a program. Choose an .exe file or a folder.

Only an .exe file or a folder can be chosen.

### The change could not be saved. The list is as it was.

The change was not written. Try again.

## Updates and logs

### Update check failed

The app could not ask for a new version. Check the internet and press **Check now** again.

### Download failed: …

The new version did not download. Check the internet and try again.

### Update service unavailable

The place updates come from does not answer. Try later.

### Allow Ghostlane to install updates, then tap Download again

Android asks to allow installing from this app. Allow it, then tap **Download** again.

### Quit Ghostlane and open it again to start the new version.

The new version is in place. Quit the app and open it.

### No browser available

The device has no browser to open the page. Install one, or open the address on another device.

### Failed to save logs

The log was not saved. Use **Share** instead.

### Failed to share logs

The log was not shared. Use **Save** instead.

## Report a fault in the app

1. Refresh the list and try another server or protocol.
2. Check that sites open without the VPN.
3. Ask your provider first: it runs the servers.
4. If it looks like a fault of the app, save the log: the clock button at the top opens **Log** (also under **Settings**). Press **Save** or **Share**. Addresses and keys are removed from it. Then [open an issue](https://github.com/ghostlane-project/ghostlane/issues) with your system, app version, protocol and network, and attach the log.

> [!CAUTION]
> Never paste your list link into an issue: whoever has it can connect.

Where else to ask: [SUPPORT.md](../../../../SUPPORT.md).
