# If something does not work

First the three questions people ask most, then every message the app shows, with what to do.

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

| The app says | What to do |
| --- | --- |
| Could not connect. Try another server, or open the log for details. | Try another server or another protocol. The log has the details. |
| This server does not work on your network. Try another one. | The tunnel opened and carried nothing. Choose another server. |
| No internet connection. Check your network and connect again. | Check Wi-Fi or mobile data, then connect again. |
| The server took too long to answer. Connect again, or try another server. | Connect again, or choose another server. |
| Could not prepare the connection. Refresh the server list, or try another server. / Could not start the connection / Could not select a server | Refresh the list, then try another server. |
| Could not connect: … | What follows the colon is the reason. Try another server. |
| Could not connect with Lowest latency. Tried up to … servers. Choose a server yourself or try again. | Choose a server yourself, or try again. |
| No server is picked. Choose one from the list, then connect. / Add a server first / Pick a server | Add a list and choose a server in it. |
| Add a working server first / Finish setting up this server first | Add a working server, or finish the settings of this one. |
| The last connection has not closed yet. Wait a moment and connect again. If it repeats, close Ghostlane and open it. | Wait a moment and connect again. If it repeats, close the app and open it. |
| A part of the app is missing. Install Ghostlane again. | Install the app again. Your lists stay. |
| Another program is using what Ghostlane needs to connect. Close other VPN apps, then connect again. | Close other VPN apps. |
| Another program on this PC takes over Ghostlane's connections, an antivirus for example. Add ghostlane-engine.exe from Program Files\Ghostlane Runtime to its exceptions, or switch to Proxy in Settings. | Add `ghostlane-engine.exe` (Program Files\Ghostlane Runtime) to the antivirus exceptions, or use **Proxy**. |
| In proxy mode the address must be 127.0.0.1. Change it in Settings, or use VPN mode. | Set the address to 127.0.0.1, or use VPN mode. |
| This server works only in VPN mode. Switch to VPN mode in Settings. | Change **Connection mode** in Settings. |

## What the system must allow

| The app says | What to do |
| --- | --- |
| Android did not allow the VPN. Press Connect again and choose OK. | Press **Connect** again and agree in Android's window. |
| iOS did not let Ghostlane add a VPN. Press Connect again and choose Allow. | Press **Connect** again and choose **Allow**. |
| iOS did not start the VPN. Connect again. If it repeats, delete the Ghostlane VPN in iPhone Settings. | Connect again. If it repeats, delete the Ghostlane VPN in iPhone Settings. |
| The connection stopped right after it started. Connect again, or try another server. | Connect again, or try another server. |
| Ghostlane needs administrator rights to protect the whole computer. Press Connect and allow it, or switch to Proxy in Settings, which needs none. / Ghostlane needs administrator rights to protect the whole computer. Press Connect and allow it. | Press **Connect** and allow it. |
| macOS could not install the system-wide tunnel. The log has the details. / Not installed. Click to install / Missing from this build. Install Ghostlane again. / Approve in System Settings › General › Login Items | On a Mac the system-wide tunnel needs its helper. Approve it in System Settings › General › Login Items, or install the app again if it says the helper is missing. |
| No apps are chosen for the VPN. Choose them in Split tunneling, then connect. / The chosen apps are no longer on this phone. Choose apps again in Split tunneling. | Choose the apps again in Split tunneling, then connect. |
| The VPN is down and the kill switch is blocking traffic. Connect again, or turn the kill switch off in the connection settings to unblock it. Either one asks for the administrator password. / The VPN is down and the kill switch is blocking traffic. Connect again, or turn the kill switch off in the connection settings to unblock it. | Connect again, or turn the kill switch off. |

## Rooms

| The app says | What to do |
| --- | --- |
| This room is full. Choose another one. | Choose another room, or try later. |
| The key does not match this server. Import the link again. | Add the link again. |
| Your key for this room is no longer valid. Refresh the server list, then try again. | Refresh the list. |
| This room's server did not answer. It may be offline, out of date, or no longer hold your key. Try another room, or refresh the server list. | Try another room, or refresh the list. |
| Nobody is serving this room right now. | Try later, or another room. |
| This room's server runs a different olcRTC version. Update the app, or ask your provider to update the server. | Update the app, or ask your provider to update the server. |

## A list is refused or empty

| The app says | What to do |
| --- | --- |
| This list has ended. Ask your provider. / This list's traffic is used up. Ask your provider. | Renew with your provider, then refresh the list. |
| Your provider has closed access to this list. Ask your provider. / Your provider's server refused the list…. Ask your provider if it is still valid. | Ask your provider whether the list is still valid. |
| This list has no place for this device. Ask your provider. | The list is at its device limit. Ask your provider to free a place. |
| Your provider has blocked this device. Ask your provider. / The provider could not read this device's id. Refresh the list; if it stays so, ask your provider. | Refresh the list. If it stays so, ask your provider. |
| This list has no servers. Ask your provider. / This list is too large to load. Ask your provider. | Ask your provider. |
| Could not reach the server that holds your list. Check your internet connection and try again. / The server that holds your list has a problem…. Try again later. | Check your internet and try again later, or ask your provider. |
| Updated …, … not updated. %3$s / … server lists were not updated. … | Some lists did not refresh; they keep their old servers. |

## Adding a list

| The app says | What to do |
| --- | --- |
| There is no server link in this text. Copy the link from your provider again. / There are no settings in this text / No server list was found in this text. | Copy the whole link from your provider again. |
| Link not recognised. Open your provider's bot and copy the server list link again. | Open your provider's bot and copy the list link again. |
| Not a Ghostlane import link / Import failed / Could not read the file | Check that it is a link or a file from your provider. |
| This build of Ghostlane cannot open encrypted links. The builds from GitHub, Google Play and the App Store can. | Install a release from GitHub, Google Play or the App Store. |
| Another link is waiting for your answer. Answer it first, then open this one again. | Answer the first link, then open this one again. |
| The camera cannot be used on this device. Go back and paste the link instead. | Paste the link instead. |

## While connected

| The app says | What to do |
| --- | --- |
| … does not answer: connected through … | Your server stopped answering and the app moved. Nothing to do. |
| Could not check this server first: connecting anyway | The server could not be checked first; the app connects anyway. |
| Reconnecting. Apps on the VPN wait. Press Stop to use them without it. | Apps have no network meanwhile. **Stop** releases them. |
| Android is blocking connections without the VPN, so the apps you excluded from it have no network. / Android is blocking connections without the VPN, so every app you did not select for it has no network. | Switch off **Block connections without VPN** in Android's settings, or let those apps use the VPN. |
| Stopped: the VPN check failed / Could not start. The log has the details. | Connect the VPN first, then switch sharing on again. |

## Updates and logs

| The app says | What to do |
| --- | --- |
| Update check failed / Download failed: … | Check the internet and press **Check now** again. |
| Failed to save logs / Failed to share logs | Try the other of **Save** and **Share**. |

## Report a fault in the app

1. Refresh the list and try another server or protocol.
2. Check that sites open without the VPN.
3. Ask your provider first: it runs the servers.
4. If it looks like a fault of the app, save the log: the clock button at the top opens **Log** (also under **Settings**). Press **Save** or **Share**. Addresses and keys are removed from it. Then [open an issue](https://github.com/ghostlane-project/ghostlane/issues) with your system, app version, protocol and network, and attach the log.

> [!CAUTION]
> Never paste your list link into an issue: whoever has it can connect.

Where else to ask: [SUPPORT.md](../../../../SUPPORT.md).
