# How to use Ghostlane

Ghostlane is a free, open-source VPN app. Your provider gives you a server list and the app connects to its servers. It has no servers of its own, no account and nothing to buy. [По-русски](support.ru.md).

## Install and connect the first time

| System | Get it |
| --- | --- |
| Android 7 and newer, Android TV | [Google Play](https://play.google.com/store/apps/details?id=org.proofkit.app) or the [APK](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-universal.apk) (allow your browser to install apps) |
| iPhone and iPad, iOS 15 and newer | [App Store](https://apps.apple.com/app/id6795355210) |
| Mac, macOS 11 and newer | [Apple chips](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-mac-arm64.dmg) or [Intel](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-mac-x64.dmg): open the file and drag Ghostlane to Applications |
| Windows | [Installer](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-win-x64.exe) |
| Linux | [AppImage](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-linux-x64.AppImage): allow it to run (Properties, or `chmod +x`) and open it |

Other files are on the [releases page](https://github.com/ghostlane-project/ghostlane/releases). For a server without a screen or a router, see [the command line](cli.md) and [routers](routers.md).

At the first start the app shows a short welcome. Add a list, choose a server and press **Connect**. The system then asks for permission:

- **Android.** Read **How the VPN connection works**, press **I understand**, then **OK** in Android's window. After the first connection, Android 13 and newer also asks whether the app may show notifications.
- **iPhone and iPad.** Press **I understand**, then **Allow** in the system's window.
- **Android TV.** As on Android, without the notification question.
- **Windows.** Press **Continue**. Windows asks for administrator rights and Ghostlane opens again.
- **Linux.** Press **Continue**. Your system asks for your password.
- **Mac.** At first the app works as a proxy. To protect the whole Mac (macOS 13 and newer): open **Settings**, **Connection mode**, press **System-wide tunnel**, and if asked, switch Ghostlane on in System Settings › General › Login Items. Then choose **System-wide tunnel**.

**Proxy** mode (**Use proxy instead** on Windows) protects only programs that use the system proxy. Other programs connect as before, and so do calls in the browser (WebRTC), through which a site can see your real address. On Android, Proxy opens a proxy on the phone and takes no traffic by itself; keep **TUN** (**Connection mode**).

## Add a server list

If your provider's page has a Ghostlane button, press it. The app asks before it adds anything. Otherwise press **+** and choose:

- **Paste a link**: a list address, one server link (`vless://`, `hysteria2://`, `trojan://` and others) or an olcRTC room link. A link made for another app works too.
- **Scan a QR code** (phones): the camera is on only on that screen.
- **Open a file**: a list saved as a file.
- **From your phone** (TV, or a device without a camera): scan the code with your phone on the same network, paste the link and press **Send**.
- **Update server lists**: fetches the lists you already have.

Lists also refresh by themselves while the app runs, at your interval or a shorter one your provider asks for. A refresh that fails keeps the old list.

On Android you can also share a link from a chat or browser to Ghostlane. To pass your list to another device, open **Settings**, **My server lists**, **QR/share**.

## Choose and connect

Pick a server and press **Connect**. The strip at the top shows the time, the traffic and the delay.

- **Find a server.** Use **Search servers**, the protocol chips, or **Change sorting** (provider's order, latency, name). Press a list's title to fold it. **Pin to the top** keeps a server in sight even when its list is folded.
- **Latency.** **Measure latency** on a list's title row measures its servers, **MEASURE** on a card one server. A room has no address, so it is measured only while you are connected to it.
- **Lowest latency** is a row at the top of a list. Press it and connect: the app measures for up to six seconds and takes the fastest. If that one fails, it tries the next, three at most. It does not join rooms to measure them.
- **Smart connect** (on at first) uses the first protocol of your server that works. If none does, it takes another server from the list, of the same country first, with an olcRTC room last. If your server stops answering during a session, it moves to another of the same country. It says when it moves. On a computer in Proxy mode it does not notice a server that has only gone quiet. See [protocols](protocols.md#smart-connect).

If one protocol does not work, try another. **WebTunnel** looks like a visit to an ordinary website and can work where Reality or Hysteria2 is cut.

## Rooms

An olcRTC room is a video call on a public meeting service, used as a tunnel. Each room has a limited number of seats. The card shows how many are free; **ROOM IS FULL** means you cannot join, so choose another. A room is joined only when you connect to it.

## Which sites go through the VPN

**Settings**, **Routing**:

- **Mode**: everything through the tunnel, **Bypass Russia**, **Bypass Iran**, **Bypass China**, or **Only blocked sites through the tunnel**.
- **From your provider**: rules that came with the list. You can switch them off.
- **Your rules**: choose **Direct** or **Through tunnel**, type a site or paste a list, press **+**. Yours come before all others.

A change reconnects. A bypass does not work in every connection; see [routing](routing.md).

**Apps outside the VPN.** On Android, **Settings**, **Split tunneling**: **All apps**, **Selected apps only** or **Bypass selected**, with **Show system apps** and **Bypass RU apps** in the list. It applies when settings close, in VPN mode. On Windows, press **Apps outside the VPN** (the shield button, or in Settings), then pick running or installed programs, or **Choose a file...** or **Choose a folder...**. It works with the system-wide tunnel. Those programs show your real address.

## Kill switch

A kill switch blocks traffic when the VPN is down, instead of letting it go out directly.

| System | Turn it on | To get the network back |
| --- | --- | --- |
| Android, TV | **Settings**, **More connection settings**, **Always-on VPN**, then in Android's settings switch on Always-on and **Block connections without VPN** | Connect, or switch these off |
| iPhone and iPad | **Settings**, **More connection settings**, **Kill switch** | Connect, or turn the VPN off in the iPhone's Settings |
| Mac (with the system-wide tunnel installed) | the same row | Connect again, or turn the switch off |
| Linux | the same row | Connect again, or turn the switch off; both ask for the administrator password |
| Windows | none | |

On Mac and Linux the block does not survive a restart of the computer. On Linux it blocks your home network too, and does not cover programs running as root.

## Notifications, tile, tray and menu bar

Android shows a notification with a **Stop** button while connected (not on TV):

| It says | Meaning |
| --- | --- |
| Connecting..., Checking the connection… | Wait |
| Connected to …, VPN connected, Proxy connected | The VPN is on |
| Reconnecting... | The app is restoring the connection |
| Reconnecting. Apps on the VPN wait. Press Stop to use them without it. | They have no network meanwhile. **Stop** releases them |
| Waiting for network... | The phone is offline |
| Looking for a working route… | It is trying other ways through |
| Connected. The new app list could not be applied; the VPN keeps the previous one. | Check Split tunneling |
| Could not connect. Open Ghostlane., Could not use your app list. Open Ghostlane. | Open the app to see why |
| Add a server first, Pick a server | Open the app and do so |

Android phones can also warn you that a list is about to expire.

- **Android tile:** open Quick Settings, press the edit button, add **Ghostlane**. Until you have allowed the VPN, it opens the app.
- **iPhone and iPad, iOS 18 and newer:** add the **Ghostlane** switch to Control Centre, the Lock Screen or the Action button. See also [Shortcuts and Siri](automation.md).
- **Computers:** the tray or menu bar icon offers the state, **Open**, **Connect** or **Disconnect**, **Settings** and **Quit**. Closing the window keeps Ghostlane running there. Where there is no tray, closing while connected asks **Disconnect and quit** or **Keep running**, and **Quit** is in Settings. Windows and Linux notify you if the VPN drops while the window is hidden.

## Updates

Google Play and the App Store update the app themselves. The APK, Mac, Windows and Linux builds check GitHub: **Settings**, **Application updates**, choose 1, 6, 12 or 24 hours, or **Check now**. When **Update available** appears, press **Download**. On Android, allow Ghostlane to install updates, then press **Download** again. On Linux the app replaces its own file; quit and open it again.

## All settings

| Setting (in **Settings** unless stated) | What it does | At first | Systems |
| --- | --- | --- | --- |
| **Connect on launch** | Connects when the app opens | off | all |
| **Check servers on launch** | Measures servers when the app opens | off | all |
| **Smart connect** | Picks a protocol that works and moves off a dead server | on | all |
| **Application updates** | How often it looks for a new version | 24 hours | APK, Mac, Windows, Linux |
| **Leave the Dock when closed** | No Dock icon while the window is closed | off | Mac |
| **Theme** | **Dark**, **Light** or **Like the system** | Dark | all |
| **Connection mode** | **TUN** (Android) or **System-wide tunnel**, or **Proxy** | the whole device; on a Mac Proxy, until its helper is installed | Android, Mac, Windows |
| **Routing** | Which sites use the VPN | everything; a country bypass on Android, iOS and Mac if your system region is Russia, Iran or China | all |
| **Split tunneling** | Which apps use the VPN | all apps | Android, TV |
| **Apps outside the VPN** | Programs that go around it | none | Windows |
| **More connection settings**: **Always-on VPN** | Opens Android's VPN screen | system's | Android, TV |
| same: **Control from other apps** | Automation apps may [connect and disconnect](automation.md) | off | Android, TV |
| same: **System-wide tunnel** | Installs the Mac helper | not installed | Mac |
| same: **SOCKS5 and LAN sharing** | [Lends the VPN](lan-sharing.md) to your home network | off | Mac, Windows, Linux |
| same: **Kill switch** | Blocks traffic without the VPN | off | iPhone, Mac, Linux |
| **My server lists** | Share, refresh, remove, or copy a server for a router | | all; the copy not on iPhone |
| **List updates**: **Auto update**, **Update interval** | Fetches lists by itself | on, every hour | all |
| same: **Notify about updates**, **Update on open** | A message; a fetch at each start | on; off | all |
| same: sort, **Prevent duplicates**, **Collapsible server lists** | How lists look and merge | provider's order; on; on | all |
| **Log** | Save or share the log | | all |
| Log page: **Detailed debug logs**, **Chrome-like olcRTC handshake** | For troubleshooting; try the second if rooms fail to connect | off | all |
| **Help and feedback**, **Privacy policy**, **Source code**, **Show the welcome screen** | Pages and the welcome | | all |

The app follows the system's language: English, Russian, Chinese or Persian.

## Messages and what to do

| The app says | What it means and what to do |
| --- | --- |
| Could not connect. Try another server, or open the log for details. | Try another server or protocol |
| This server does not work on your network. Try another one. | The tunnel carried nothing. Choose another |
| No internet connection. Check your network and connect again. | Check Wi-Fi or mobile data |
| The server took too long to answer. Connect again, or try another server. | As it says |
| Another program is using what Ghostlane needs to connect. Close other VPN apps, then connect again. | Close other VPNs |
| Another program on this PC takes over Ghostlane's connections, an antivirus for example. … | Add `ghostlane-engine.exe` (Program Files\Ghostlane Runtime) to the antivirus exceptions, or use **Proxy** |
| Ghostlane needs administrator rights to protect the whole computer. … | Press **Connect** and allow it, or use **Proxy** |
| The VPN is down and the kill switch is blocking traffic. … | Connect again, or turn the kill switch off |
| Android did not allow the VPN. Press Connect again and choose OK. | As it says |
| iOS did not let Ghostlane add a VPN. Press Connect again and choose Allow. | As it says |
| iOS did not start the VPN. Connect again. If it repeats, delete the Ghostlane VPN in iPhone Settings. | As it says |
| No apps are chosen for the VPN. Choose them in Split tunneling, then connect. | Choose apps |
| This server works only in VPN mode. Switch to VPN mode in Settings. | Change **Connection mode** |
| A part of the app is missing. Install Ghostlane again. | Reinstall |
| Your key for this room is no longer valid. Refresh the server list, then try again. | Refresh the list |
| This room's server did not answer. … | Try another room, or refresh |
| Nobody is serving this room right now. | Try later or another room |
| This room's server runs a different olcRTC version. … | Update the app, or ask your provider |
| This list has ended. Ask your provider. / This list's traffic is used up. Ask your provider. | Renew with your provider, then refresh |
| Your provider has paused this list. / Your provider has closed access to this list. Ask your provider. | Ask your provider |
| This list has no place for this device. Ask your provider. | The list is at its device limit |
| Could not reach the server that holds your list. Check your internet connection and try again. | Try again later or ask your provider |
| There is no server link in this text. Copy the link from your provider again. | Copy the whole link |
| Link not recognised. Open your provider's bot and copy the server list link again. | As it says |

A list with no servers shows its reason under its name. Where the provider gave a contact, the list has a support button.

## Log and help

1. Refresh the list, and try another server or protocol.
2. Check that sites open without the VPN.
3. Ask your provider first: it runs the servers.
4. If it looks like a fault of the app, save the log: the clock button at the top opens **Log** (also under **Settings**). Press **Save** or **Share**. Addresses and keys are removed from it. Then [open an issue](https://github.com/ghostlane-project/ghostlane/issues) with your system, app version, protocol and network, and attach the log. Never paste your list link there: it can be used to connect.

Where else to ask: [SUPPORT.md](../SUPPORT.md). What the app sends: [privacy](privacy.md).
