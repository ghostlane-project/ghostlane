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

The folder has the app's former name, so that an update does not lose your lists.

## Connecting

<a id="line-carries-nothing"></a>

### This server does not work on your network. Try another one.

The tunnel opened and nothing came back through it: on your network this server is blocked or broken.

1. Choose another server, or another protocol of the same one.
2. Refresh the list: your provider may have moved the server.
3. Try another network, mobile data instead of Wi-Fi for example. If the server works there, the first network stops it.

With **Smart connect** on, the app looks for a working protocol by itself.

<a id="failure-generic"></a>

### Could not connect. Try another server, or open the log for details.

The connection did not start, and the app knows no closer reason.

1. Press **Connect** once more.
2. Choose another server, or another protocol of the same one.
3. Refresh the list.
4. Check that sites open without the VPN.

If nothing connects, the log has the details: [what to do with it](#report-a-fault-in-the-app).

<a id="failure-too-slow"></a>

### The server took too long to answer. Connect again, or try another server.

The server said nothing in time: it is off or overloaded, or the network is slow or does not let it through.

1. Press **Measure latency** on the list's title row and choose a server that answers.
2. Refresh the list.
3. Try another network, mobile data instead of Wi-Fi for example.

### No internet connection. Check your network and connect again.

The device has no network to connect through. Check Wi-Fi or mobile data, then connect again.

<a id="failure-not-prepared"></a>

### Could not prepare the connection. Refresh the server list, or try another server.

iPhone: something in this server's settings is wrong or missing, so the app did not start it. Refresh the list: your provider may have corrected it. If the message comes back, choose another server and tell your provider which one it was.

### Could not connect with Lowest latency. Tried up to … servers. Choose a server yourself or try again.

**Lowest latency** tried up to three servers, the quickest first, and none connected. Choose a server yourself, or try again.

### The previous VPN is still stopping. Retry once it disconnects.

**Lowest latency** could not start because the last connection is still closing. Wait a moment and press **Connect** again.

<a id="failure-no-server"></a>

### No server is picked. Choose one from the list, then connect.

Press a server in the list, then **Connect**. If the list is empty, add the link your provider gave you: [how to add servers](add-servers.md).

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

<a id="failure-still-closing"></a>

### The last connection has not closed yet. Wait a moment and connect again. If it repeats, close Ghostlane and open it.

Android: the last VPN is still being taken down. Wait ten seconds and press **Connect** again. If it repeats, close the app from the list of recent apps and open it. If that does not help either, restart the phone.

<a id="failure-port-taken"></a>

### Another program is using what Ghostlane needs to connect. Close other VPN apps, then connect again.

The app speaks to its engine through a port inside the device, and another program answers there. As a rule it is another VPN or proxy app.

1. Close other VPN and proxy apps. On a computer, quit them from their icons by the clock too.
2. Press **Connect** again.
3. If it repeats, restart the device.

<a id="failure-taken-over"></a>

### Another program on this PC takes over Ghostlane's connections, an antivirus for example. Add ghostlane-engine.exe from Program Files\\Ghostlane Runtime to its exceptions, or switch to Proxy in Settings.

Windows only. A program on the computer, often an antivirus, takes over the app's connections.

1. Open that program's settings and find its exceptions (they may be called exclusions).
2. Add `ghostlane-engine.exe` from the folder Program Files\\Ghostlane Runtime.
3. Press **Connect** again.

Or choose **Proxy** in Settings, **Connection mode**: the connections go through there.

<a id="failure-app-incomplete"></a>

### A part of the app is missing. Install Ghostlane again.

Android: this copy of the app came without a part it needs. [Download the app](install.md) again and install it over the present one. Do not remove the app first: your lists would go with it.

<a id="failure-proxy-address"></a>

### In proxy mode the address must be 127.0.0.1. Change it in Settings, or use VPN mode.

Android, **Proxy** mode: the proxy may listen on this phone only, so that nobody else on the network can use it. In Settings open **More connection settings**, **SOCKS5 proxy**, set **Listen address** to `127.0.0.1` and connect. Or choose **TUN**: then the whole phone goes through the VPN.

<a id="failure-vpn-mode-only"></a>

### This server works only in VPN mode. Switch to VPN mode in Settings.

This server cannot run as a proxy. In Settings open **Connection mode** and choose **TUN** (Android) or **System-wide tunnel** (a computer), then connect. Or choose a server of another protocol.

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

<a id="olcrtc-failure-silent"></a>

### This room's server did not answer. It may be offline, out of date, or no longer hold your key. Try another room, or refresh the server list.

A server is in the room and did not answer: it may be off, out of date, or may no longer hold your key.

1. Refresh the list: if your key was changed, the new one comes with it.
2. Try another room.
3. If no room answers, turn on **Chrome-like olcRTC handshake** on the **Log** page and connect again: some networks stop the usual one.

If only one room stays silent, tell your provider.

<a id="olcrtc-failure-no-peer"></a>

### Nobody is serving this room right now.

The room is there and no server is in it: your provider's server is off or is being restarted. Choose another room, or try this one again in a few minutes. If it stays empty, tell your provider.

### KEY NO LONGER VALID · REFRESH THIS LIST

On a room's card: the key your list holds for this room is no longer valid. Refresh the list.

<a id="olcrtc-failure-key-gone"></a>

### Your key for this room is no longer valid. Refresh the server list, then try again.

Your provider withdrew the key you had for this room, or gave you a new one. Refresh the list, then connect again. If the message stays, ask your provider whether your access is still on.

<a id="olcrtc-failure-not-the-server"></a>

### The server in this room is not the one from your link. Refresh the server list, or try another server.

Something in the room answered, but it did not prove it is the server your link names. The server may have been set up anew: refresh the list. If the message comes back, choose another server and tell your provider.

<a id="olcrtc-failure-key"></a>

### The key does not match this server. Import the link again.

The key in the link does not fit the room's server. Refresh the list. If you added the room by a link of its own, copy that link from your provider again: a part of it may have been lost on the way.

<a id="olcrtc-failure-protocol"></a>

### This room's server runs a different olcRTC version. Update the app, or ask your provider to update the server.

The app and the room's server run different versions of olcRTC. [Update the app](update.md) first. If you have the newest one, the server is the older of the two: ask your provider to update it, and use another room or server until then.

## What the system must allow

<a id="failure-android-not-allowed"></a>

### Android did not allow the VPN. Press Connect again and choose OK.

Android did not give the permission, or another VPN app holds it.

1. Press **Connect** again and choose **OK** in Android's question.
2. If no question comes, open Android's settings, find **VPN** there and turn off **Always-on VPN** for the other VPN app.
3. Press **Connect** again.

<a id="failure-ios-not-allowed"></a>

### iOS did not let Ghostlane add a VPN. Press Connect again and choose Allow.

The iPhone asks whether Ghostlane may add a VPN, and without a yes no app can connect. Press **Connect** again, choose **Allow** and enter the iPhone's passcode.

<a id="failure-ios-not-started"></a>

### iOS did not start the VPN. Connect again. If it repeats, delete the Ghostlane VPN in iPhone Settings.

1. Connect again.
2. If it repeats, open the iPhone's Settings, **General**, **VPN & Device Management**, **VPN**. Press the mark beside Ghostlane and delete the VPN. Your lists stay.
3. Open Ghostlane, press **Connect** and choose **Allow**.
4. If that does not help either, restart the iPhone.

<a id="failure-ios-stopped"></a>

### The connection stopped right after it started. Connect again, or try another server.

The iPhone started the VPN and it stopped at once.

1. Connect again.
2. If it repeats, choose another server, or another protocol of the same one.
3. If every server ends like this, restart the iPhone.

If that does not help, the log has the details: [what to do with it](#report-a-fault-in-the-app).

<a id="admin-rights-refused"></a>

### Ghostlane needs administrator rights to protect the whole computer. Press Connect and allow it, or switch to Proxy in Settings, which needs none.

Windows asked whether Ghostlane may make changes, and the answer was No. Press **Connect** again and choose **Yes**. If the computer is not yours to administer, choose **Proxy** in Settings, **Connection mode**: it needs no rights, and [covers the programs that follow the system proxy](kill-switch.md#what-a-proxy-does-not-cover).

<a id="admin-rights-refused-no-proxy"></a>

### Ghostlane needs administrator rights to protect the whole computer. Press Connect and allow it.

Linux: the password window was closed, or the password was not accepted. Press **Connect** again and type the password of your user. That user must be allowed to administer the computer.

<a id="java-options-refused"></a>

### A Java options variable is set for this user, so the tunnel was not started with administrator rights. Remove JAVA_TOOL_OPTIONS, _JAVA_OPTIONS and JDK_JAVA_OPTIONS from your environment variables, then start Ghostlane again.

Windows: a variable that hands options to Java is set among your own environment variables, so the tunnel was not started.

1. Open Start, type `environment variables` and choose **Edit environment variables for your account**.
2. In the upper list delete `JAVA_TOOL_OPTIONS`, `_JAVA_OPTIONS` and `JDK_JAVA_OPTIONS`, whichever are there.
3. Quit Ghostlane and start it again.

A variable an administrator set for the whole computer does not stop it.

<a id="windows-hold-refused"></a>

### Windows did not allow the block that keeps every program inside the tunnel, so some programs may go around it. The log says why.

Windows only. The VPN is up, but Windows refused the rules that stop programs from going around it. A program that picks a network adapter by itself, for example a torrent client set to use one, may go outside the VPN. Disconnect and connect again. If it repeats, an antivirus or a policy of your computer may be the reason: the log has the answer of Windows itself.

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

<a id="failure-apps-not-picked"></a>

### No apps are chosen for the VPN. Choose them in Split tunneling, then connect.

Android: **Selected apps only** is on and no app is chosen, so nothing would use the VPN. Open **Split tunneling** in Settings and choose apps, or choose **All apps**. Then connect.

<a id="failure-apps-gone"></a>

### The chosen apps are no longer on this phone. Choose apps again in Split tunneling.

Android: every app you chose for the VPN was removed from the phone. Open **Split tunneling** in Settings and choose other apps, or choose **All apps**. Then connect.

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
