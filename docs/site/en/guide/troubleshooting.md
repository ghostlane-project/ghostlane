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
- **Android and iPhone:** remove the app as any other. Its data goes with it. Device backups do not hold your lists; moving to a new Android phone with Android's transfer tool carries them over.
- **Mac:** turn the kill switch off first, then move Ghostlane.app to the Trash. The helper of the system-wide tunnel goes with it.
- **Windows:** remove Ghostlane in the system's list of installed apps. Your lists and settings stay in `%APPDATA%\Olcbox`; delete that folder if you want them gone.
- **Linux:** turn the kill switch off, quit, delete the AppImage. Your lists and settings are in `~/.olcbox`.

## Connecting

### This server does not work on your network. Try another one.

The tunnel opened and nothing came back through it: this server is blocked or broken on your network. Choose another one.

### Could not connect. Try another server, or open the log for details.

The connection did not start and the app has no closer reason. Choose another server or another protocol of the same server. The log has the details.

### The server took too long to answer. Connect again, or try another server.

The server did not answer in time. Connect again, or choose another server.

### No internet connection. Check your network and connect again.

The device has no network to connect through. Check Wi-Fi or mobile data, then connect again.

### Could not prepare the connection. Refresh the server list, or try another server.

The app could not get this server ready. Refresh the list, or choose another server.

### Could not connect with Lowest latency. Tried up to … servers. Choose a server yourself or try again.

**Lowest latency** tried up to three servers, the quickest first, and none connected. Choose a server yourself, or try again.

### The previous VPN is still stopping. Retry once it disconnects.

**Lowest latency** could not start because the last connection is still closing. Wait a moment and press **Connect** again.

### No server is picked. Choose one from the list, then connect.

No server is chosen. Choose one in the list and connect.

### “Add a server first”

There is no server to connect to yet. [Add your list](add-servers.md) first.

### “Pick a server”

No server is chosen. Choose one in the list.

### Add a working server first

The chosen server cannot be used as it is. Choose another one, or add a working one.

### Finish setting up this server first

Some settings of this server are empty. Fill them in, or take the link from your provider again.

### This link asks for …, and Ghostlane runs … rooms over …. Set the server's transport to …, then connect.

The room's link asks for a transport this app cannot use on that meeting service. The server has to be set to the transport named; ask whoever runs it.

### Could not start the connection (the start failed)

The start failed and no reason came with it. Try again, then another server.

### Could not select a server (choosing by itself failed)

The app could not choose a server by itself. Refresh the list and choose one yourself.

### Could not connect: … (the reason follows the colon)

On a computer with the kill switch holding traffic, a new attempt to connect failed. The words after the colon say why.

### The last connection has not closed yet. Wait a moment and connect again. If it repeats, close Ghostlane and open it.

The last connection is still closing. Wait a moment and connect again. If it repeats, close the app and open it.

### Another program is using what Ghostlane needs to connect. Close other VPN apps, then connect again.

Another program holds something the app needs. Close other VPN and proxy apps and connect again.

### Another program on this PC takes over Ghostlane's connections, an antivirus for example. Add ghostlane-engine.exe from Program Files\\Ghostlane Runtime to its exceptions, or switch to Proxy in Settings.

Windows only. A program on the computer, often an antivirus, takes over the app's connections. Add `ghostlane-engine.exe` (in Program Files\\Ghostlane Runtime) to its exceptions, or choose **Proxy** in Settings.

### A part of the app is missing. Install Ghostlane again.

A part of the installation is missing. Install the app again; your lists stay.

### In proxy mode the address must be 127.0.0.1. Change it in Settings, or use VPN mode.

Android, **Proxy** mode: the proxy may listen on this phone only. Set its address to 127.0.0.1, or choose the VPN mode.

### This server works only in VPN mode. Switch to VPN mode in Settings.

This server cannot run as a proxy. Change **Connection mode** in Settings.

### Could not connect. Open Ghostlane.

Android: the notification of a connection that did not start. Open the app to see why.

### Waiting for network...

Android: the device has no network. The app connects again when the network is back.

### Open Ghostlane and connect once first

A widget, a shortcut or another app asked to connect before the app has ever been used. Open it, connect once, then the command works.

## Rooms

### This room is full. Choose another one.

You pressed a room that has no free seat. Choose another one.

### “this room is full” on the status line

Every seat of the room is taken. Choose another room, or try later.

### This room's server did not answer. It may be offline, out of date, or no longer hold your key. Try another room, or refresh the server list.

A server is in the room and did not answer: it may be off, out of date, or may no longer hold your key. Try another room, or refresh the list.

### Nobody is serving this room right now.

Nobody serves the room now. Try later, or another room.

### KEY NO LONGER VALID · REFRESH THIS LIST

On a room's card: the key your list holds for this room is no longer valid. Refresh the list.

### Your key for this room is no longer valid. Refresh the server list, then try again.

Your key for this room was withdrawn. Refresh the list, then connect again.

### The server in this room is not the one from your link. Refresh the server list, or try another server.

Something in the room answered, but it did not prove it is the server your link names. The server may have been set up anew: refresh the list. If the message comes back, choose another server and tell your provider.

### The key does not match this server. Import the link again.

The key in the link does not fit the room's server. Refresh the list, or add the link again.

### This room's server runs a different olcRTC version. Update the app, or ask your provider to update the server.

The app and the room's server run different versions of olcRTC. Update the app, or ask your provider to update the server.

## What the system must allow

### Android did not allow the VPN. Press Connect again and choose OK.

Android did not give the permission, or another VPN app took it. Press **Connect** again and agree.

### iOS did not let Ghostlane add a VPN. Press Connect again and choose Allow.

iOS was not allowed to add the VPN. Press **Connect** again and choose **Allow**.

### iOS did not start the VPN. Connect again. If it repeats, delete the Ghostlane VPN in iPhone Settings.

The iPhone did not start the VPN. Connect again. If it repeats, delete the Ghostlane VPN in iPhone Settings and connect.

### The connection stopped right after it started. Connect again, or try another server.

The VPN stopped right after it started. Connect again, or choose another server.

### Ghostlane needs administrator rights to protect the whole computer. Press Connect and allow it, or switch to Proxy in Settings, which needs none.

Windows: the administrator question was answered with No. Press **Connect** and allow it, or choose **Proxy** in Settings.

### Ghostlane needs administrator rights to protect the whole computer. Press Connect and allow it.

Linux: the password window was closed or refused. Press **Connect** again and type your password.

### A Java options variable is set for this user, so the tunnel was not started with administrator rights. Remove JAVA_TOOL_OPTIONS, _JAVA_OPTIONS and JDK_JAVA_OPTIONS from your environment variables, then start Ghostlane again.

Windows: a variable that hands options to Java is set among your own environment variables, so the tunnel was not started. Remove `JAVA_TOOL_OPTIONS`, `_JAVA_OPTIONS` and `JDK_JAVA_OPTIONS`, then start Ghostlane again. A variable an administrator set for the whole computer does not stop it.

### nft is not installed (the nftables package), and without it names could leave outside the tunnel

Linux: the system-wide tunnel needs nftables. Install the `nftables` package and connect again.

### Your system will ask for your password. Ghostlane needs it to turn the VPN on.

Linux says this before it asks for your password, which the app needs to turn the VPN on. Type it in the system's window.

### macOS could not install the system-wide tunnel. The log has the details.

The Mac did not install the helper of the system-wide tunnel. Try again; the log has the details.

### Approve in System Settings › General › Login Items

Mac: macOS waits for your yes. Switch Ghostlane on in System Settings, General, Login Items.

### Not installed. Click to install

Mac: the system-wide tunnel needs its helper. Press the row to install it.

### Missing from this build. Install Ghostlane again.

Mac: this copy of the app has no helper. Install the app again.

### No apps are chosen for the VPN. Choose them in Split tunneling, then connect.

Android: **Selected apps only** is on and no app is chosen. Choose apps in **Split tunneling**, then connect.

### The chosen apps are no longer on this phone. Choose apps again in Split tunneling.

Android: the chosen apps are no longer on the phone. Choose again in **Split tunneling**.

### Could not use your app list. Open Ghostlane.

Android: the list of apps could not be applied. Open the app and choose the apps again.

### Connected. The new app list could not be applied; the VPN keeps the previous one.

Android: the VPN runs with the old list of apps. Disconnect and connect to apply the new one.

### The VPN is down and the kill switch is blocking traffic. Connect again, or turn the kill switch off in the connection settings to unblock it. Either one asks for the administrator password.

Linux: the VPN is down and the kill switch holds all traffic. Connect again, or switch it off in **More connection settings**. Either asks for the administrator password.

### The VPN is down and the kill switch is blocking traffic. Connect again, or turn the kill switch off in the connection settings to unblock it.

Mac: the same, without a password: connect again, or switch the kill switch off.

### The VPN is down and the kill switch is blocking traffic on this PC. Connect again, or turn the kill switch off in the connection settings to unblock it.

Windows: the VPN is down and the kill switch holds the traffic. Connect again, switch it off in **More connection settings**, or quit Ghostlane.

## A list is refused or empty

### This list has ended. Ask your provider.

The list's time is over. Renew with your provider, then refresh it.

### This list's traffic is used up. Ask your provider.

The traffic of your plan is used up. Renew with your provider, then refresh.

### Could not reach the server that holds your list. Check your internet connection and try again.

The provider's server did not answer. Check your internet and try later.

### Your provider's server refused the list…. Ask your provider if it is still valid.

The provider's server refused the request. Ask your provider whether the link is still valid.

### This list has no place for this device. Ask your provider.

The list allows a number of devices and there is no place for this one. Ask your provider to free one.

### Your provider has closed access to this list. Ask your provider.

The provider closed access to this list. Ask them.

### Your provider has paused this list.

The provider paused the list. Ask them.

### Your provider has paused this list until ….

The provider paused the list until the time shown. Refresh it after that.

### This server list has expired.

Under a list whose provider asks the app to warn about the end date, once that date has passed. Not shown on the iPhone. Renew with your provider.

### This list has no servers. Ask your provider.

The answer holds no server. Ask your provider.

### Your provider has blocked this device. Ask your provider.

The provider blocked this device. Ask them.

### The provider could not read this device's id. Refresh the list; if it stays so, ask your provider.

The provider could not read this device's identifier. Refresh the list; if it stays, ask them.

### The server that holds your list has a problem…. Try again later.

The provider's server has a fault. Try later, or tell your provider.

### This list is too large to load. Ask your provider.

The answer is larger than the app reads. Tell your provider.

### Updated …, … not updated. …

Some lists did not refresh and keep their old servers. The last part is the first reason.

### … server lists were not updated. …

No list refreshed. The words after the count are the first reason.

### No server lists to update

There is no list added by an address yet, so there is nothing to refresh.

### “not refreshed yet” under a list

In the list of your lists in Settings: this one has not been fetched since it was added. Refresh it.

### This list has no server a router can use: olcRTC rooms need the app.

The list holds only rooms, and a router cannot use them.

## Adding a list

### There is no server link in this text. Copy the link from your provider again.

Nothing in what you added could be read. Copy the whole link from your provider again.

### There are no settings in this text

There was nothing to add. Copy the link again.

### Link not recognised. Open your provider's bot and copy the server list link again.

A hidden `happ://crypt` link could not be opened. Open your provider's bot and copy the list link again.

### This build of Ghostlane cannot open encrypted links. The builds from GitHub, Google Play and the App Store can.

A build made from the source code cannot open encrypted links. Install a release from GitHub, Google Play or the App Store.

### Not a Ghostlane import link

A `ghostlane://` link that was opened from outside is not one the app knows. Copy the list's address and paste it instead.

### Import failed (the list was not added)

The list could not be added. Check that the link is from your provider and try again.

### Could not read the file

The file could not be read. Check that it is the file your provider gave.

### No server list was found in this text.

Android: what was shared with the app holds no server list.

### Another link is waiting for your answer. Answer it first, then open this one again.

The app is still asking about another link. Answer it, then open this one again.

### This address is not protected: anyone on the way can change the servers in this list.

The list's address begins with `http://`. Add it only if you trust the way it takes; better ask your provider for an `https://` address.

### Added: …. Left out: … (…).

Some entries of the list were not added: the words in brackets say why (not supported, damaged, or naming this device).

### Only the first … servers were added. The list names more.

A list brings at most 2000 servers. Ask your provider for a shorter one.

### The camera cannot be used on this device. Go back and paste the link instead.

This device has no camera the app can use. Paste the link instead.

### Camera unavailable (scanning a code)

iPhone: the camera cannot be used now. Try again, or paste the link.

## While connected

### … does not answer: connected through …

**Smart connect** found your server silent and connected through the one named. There is nothing to do.

### This server stopped answering. Moved to …

While you were connected the server stopped answering and the app moved to the one named. It does not move back by itself.

### Could not check this server first: connecting anyway

The server could not be checked first. The app connects anyway.

### Reconnecting. Apps on the VPN wait. Press Stop to use them without it.

Android: the VPN is reconnecting and the apps on it have no network meanwhile. **Stop** lets them out without the VPN.

### “No answer” after measuring

The measurement got no answer. The server may be blocked or down: choose another, or try to connect.

### “no ping” on a server

A server's card says this when its measurement got no answer.

### Latency cannot be measured here: these servers have no address to reach

You pressed measure with nothing connected, and none of these servers can be measured that way. Connect first.

### Latency is measured on the connected server

While connected, only the server in use is measured.

### “Rules not followed here” on the Routing screen

On the Routing screen: rules of the provider that this device cannot follow.

### It names a mode this device does not have. Your own mode stays.

The provider asks for a mode this device does not have. Your own mode stays.

### “Site lists that could not be used” on the Routing screen

Site lists of the provider could not be downloaded or used. The rest of the routing works.

### Not understood, left in the field: …

These lines were not read as a site or an address and stayed in the field. Correct them.

### Android is blocking connections without the VPN, so the apps you excluded from it have no network.

Android blocks everything outside the VPN, so the apps you left out have no network. Switch off **Block connections without VPN** in Android's settings, or let those apps use the VPN.

### Android is blocking connections without the VPN, so every app you did not select for it has no network.

The same for apps you did not select.

### Stopped: the VPN check failed

The check of the shared proxy found the VPN not working, so sharing stopped. Connect the VPN, then switch sharing on again.

### Could not start. The log has the details (sharing the proxy)

The shared proxy could not start. The log says why.

### The selected server cannot leave programs outside. While it is in use, every program goes through the VPN.

Windows: with this server every program goes through the VPN. Choose another server to leave programs out.

### “Not found on this computer” next to a program

Windows: a program you chose is no longer where it was. Choose it again.

### Could not read this list. You can still choose a file or a folder.

Windows: the list of programs could not be read. Choose a file or a folder instead.

### The list is full: up to … programs.

Windows: no more programs can be added. Remove one, or choose a folder.

### That is not a program. Choose an .exe file or a folder.

Windows: only an .exe file or a folder can be chosen.

### The change could not be saved. The list is as it was.

Windows: the change was not written. Try again.

## Updates and logs

### Update check failed

The app could not ask for a new version. Check the internet and press **Check now** again.

### Download failed: … (a new version)

The new version did not download; the words after the colon are the reason, and "unknown error" means the system gave none. Check the internet and try again.

### Update service unavailable

The place updates come from does not answer. Try later.

### Allow Ghostlane to install updates, then tap Download again

Android asks to allow installing from this app. Allow it, then tap **Download** again.

### Quit Ghostlane and open it again to start the new version.

The new version is in place. Quit the app and open it.

### No browser available

Android: the device has no browser to open the page. Install one, or open the address on another device.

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
