# Install and connect for the first time

Get the app for your system, add your list and press Connect. Ghostlane is a free, open-source VPN app. Your provider gives you a server list and the app connects to its servers. It has no servers of its own, no account and nothing to buy.

## Install

<!-- tabs -->
#### Android

Android 7 and newer, Android TV: [Google Play](https://play.google.com/store/apps/details?id=org.proofkit.app) or the [APK](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-universal.apk) (allow your browser to install apps).

Permission. Read **How the VPN connection works**, press **I understand**, then **OK** in Android's window. After the first connection, Android 13 and newer also asks whether the app may show notifications.

Android TV. As on Android, without the notification question.

#### iPhone

iPhone and iPad, iOS 15 and newer: [App Store](https://apps.apple.com/app/id6795355210).

Permission. Press **I understand**, then **Allow** in the system's window.

#### Mac

Mac, macOS 11 and newer: [Apple chips](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-mac-arm64.dmg) or [Intel](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-mac-x64.dmg): open the file and drag Ghostlane to Applications.

Permission. At first the app works as a proxy. To protect the whole Mac (macOS 13 and newer): open **Settings**, **Connection mode**, press **System-wide tunnel**, and if asked, switch Ghostlane on in System Settings › General › Login Items. Then choose **System-wide tunnel**.

#### Windows

Windows: [Installer](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-win-x64.exe).

Permission. Press **Continue**. Windows asks for administrator rights and Ghostlane opens again.

The installer makes a folder named Ghostlane inside the folder you choose, and only an administrator can write there.

#### Linux

Linux: [AppImage](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-linux-x64.AppImage): allow it to run (Properties, or `chmod +x`) and open it.

Permission. Press **Continue**. Your system asks for your password. The system-wide tunnel needs nftables (the `nftables` package).

#### Router

Keenetic, ASUS with Merlin firmware, OpenWrt, MikroTik with RouterOS 7: [Ghostlane on a router](../../../routers.md). The whole home then uses the VPN, also a TV or a console that cannot run the app.

If one server is enough, [copy it from the app](../../../routers.md#copy-one-server-from-the-app) into the router's own tool. Ghostlane is not needed on the router then.

#### Linux server

A server without a screen: [the command-line client](../../../cli.md), from its package repository, as a package or [in Docker](../../../cli.md#containers).
<!-- /tabs -->

Other files are on the [releases page](https://github.com/ghostlane-project/ghostlane/releases).

## Connect

At the first start the app shows a short welcome.

1. [Add your servers](add-servers.md).
2. Choose a server in the list.
3. Press **Connect**. The first time, the system asks for permission.
4. To stop, press **Disconnect**.

## Proxy mode covers less

**Proxy** mode (**Use proxy instead** on Windows) protects only programs that use the system proxy. Other programs connect as before, and so do calls in the browser (WebRTC), through which a site can see your real address. On Android, Proxy opens a proxy on the phone and takes no traffic by itself; keep **TUN** (**Connection mode**).
