<p align="center">
  <img src="androidApp/src/main/res/playstore_icon.png" alt="Ghostlane" width="112" height="112">
</p>

<h1 align="center">Ghostlane</h1>

<p align="center">
  <b>A tunnel inside a video call.</b><br>
  An open-source VPN client for Android, iOS, macOS, Windows, Linux and routers.<br>
  Free, with no account, no tracking and nothing to buy.
</p>

<!-- The small badges are files of this repository: one drawn by another service is a
     broken image here whenever that service is down. The version is not among them;
     GitHub shows the latest release beside this page. -->
<!-- Store badges: the owners' official artwork, unmodified (docs/badges/). The App
     Store badge comes first and in black, as Apple asks when other stores' badges
     are beside it. Widths, not heights: GitHub sets height:auto on README images.
     168 px shows Apple's badge 56 px tall; Google's PNG carries a transparent
     margin, so 217 px shows its badge 56 px tall too, as Google asks (the same
     size or larger). -->
<p align="center">
  <a href="https://apps.apple.com/app/id6795355210"><img src="docs/badges/app-store-badge.svg" alt="Download on the App Store" width="168" align="middle"></a>
  &nbsp;
  <a href="https://play.google.com/store/apps/details?id=org.proofkit.app"><img src="docs/badges/google-play-badge.png" alt="Get it on Google Play" width="217" align="middle"></a>
  &nbsp;
  <a href="https://opencollective.com/ghostlane/donate"><img src="docs/badges/support-project.webp" alt="Support the project" width="216" align="middle"></a>
</p>

<p align="center">
  macOS, Windows, Linux, Android APKs, the Linux CLI and the router packages: <a href="https://github.com/ghostlane-project/ghostlane/releases">GitHub Releases</a>
</p>

<p align="center">
  <a href="LICENSE"><img src="docs/badges/license-mit.svg" alt="License: MIT"></a>
  <a href="https://github.com/ghostlane-project/ghostlane/actions/workflows/pr-checks.yml"><img src="https://github.com/ghostlane-project/ghostlane/actions/workflows/pr-checks.yml/badge.svg?branch=main" alt="PR checks"></a>
  <a href="https://opencollective.com/ghostlane"><img src="docs/badges/funding.svg" alt="Funding: Open Collective"></a>
</p>

<!-- One picture and not six: a row of six on a phone is six unreadable strips. A wide
     page gets the row, a phone and the GitHub app get two rows of three (the <img>,
     for whatever does not read <source>). Both are made from docs/screenshots by
     scripts/store-pictures.py. -->
<p align="center">
  <picture>
    <source media="(min-width: 768px)" srcset="docs/readme/gallery-wide.webp">
    <img src="docs/readme/gallery-phone.webp" width="100%" alt="Six screens of the app. A tunnel inside a video call: a session in a room, its time and its traffic. A tunnel that looks like a website: WebTunnel, Reality, Hysteria2 and XHTTP servers in one list. The seats of every room before you join. Your own rules for what goes through. No account, no analytics, no ads. Your own server list by a code, a link or a file.">
  </picture>
</p>

<!-- The providers who test the app, with the badges and the words of the olcRTC and core
     repositories. The badges are docs/badges/partners/, drawn for these pages; their text is
     outlines, so they look the same everywhere. Widths, not heights, as for the store badges
     above: 138 px and 159 px show both 40 px tall. The two link out, so the App Store
     listing's Marketing URL is docs/features.md and not this page. -->
<p align="center">Thanks to these VPN providers, who help test Ghostlane. Their server lists open in the app as they are.</p>

<p align="center">
  <a href="https://proofkit.org/?utm_source=github"><img src="docs/badges/partners/proofkit-testing-partner.svg" width="138" align="middle" alt="Testing partner: proofkit.org"></a>
  &nbsp;
  <a href="https://xrayreality.org"><img src="docs/badges/partners/xrayreality-testing-partner.svg" width="159" align="middle" alt="Testing partner: xrayreality.org"></a>
</p>

## Three doors

- **Use it.** Install it, add the server list your provider gave you, connect: [how to use it](https://ghostlane-project.github.io/guide/install/), [по-русски](https://ghostlane-project.github.io/ru/guide/install/).
- **Offer it to your customers.** The list you already serve opens in it: [for providers](https://ghostlane-project.github.io/providers/start/), [по-русски](https://ghostlane-project.github.io/ru/providers/start/).
- **Build it or check it.** [Build from source](https://ghostlane-project.github.io/dev/building/), [security](SECURITY.md), [contributing](CONTRIBUTING.md).

Every document is in [the index](docs/README.md).

## What it does

- **olcRTC, a tunnel inside a video call**: for networks that drop ordinary tunnels by their shape.
- **One tap to connect**, with the session's time and traffic on screen.
- **Your provider's list** by link, QR code or file, with quota and end date ([server lists](https://ghostlane-project.github.io/guide/add-servers/)).
- **Smart connect**: another transport when one does not get through, then another server of your list, with an olcRTC room last.
- **Routing**: everything through the tunnel, one country's sites direct, or only what a list names ([routing](https://ghostlane-project.github.io/guide/routing/)).
- **A kill switch** on iPhone, Mac and the Linux desktop; on Android the system's always-on VPN.
- **Phones, computers, Android TV, Linux servers and [routers](docs/routers.md)**, in English, Russian, Chinese and Persian.

The app is a client, not a service: it has no servers of its own, so a list has to come from a provider. More in [features](https://ghostlane-project.github.io/guide/features/).

## Download

| Platform | Where it comes from |
| --- | --- |
| iOS | The [App Store](https://apps.apple.com/app/id6795355210), or [TestFlight](https://testflight.apple.com/join/sU7aTHQv) |
| Android | [Google Play](https://play.google.com/store/apps/details?id=org.proofkit.app), or the [APK](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-universal.apk) (`armeabi-v7a` alone: on [Releases](https://github.com/ghostlane-project/ghostlane/releases)). The same app installs on Android TV |
| macOS | A signed and notarised DMG for [Apple chips](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-mac-arm64.dmg) (M1 and later) or for [Intel](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-mac-x64.dmg) |
| Windows | The [installer](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-win-x64.exe) or the [MSI](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-win-x64.msi); a portable zip is on [Releases](https://github.com/ghostlane-project/ghostlane/releases) |
| Linux | The [AppImage](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-linux-x64.AppImage). Allow the file to run (Properties → Executable, or `chmod +x`) and open it |
| Linux servers | `ghostlane-cli`, a headless daemon: [docs/cli.md](docs/cli.md) |
| Routers | [Releases](https://github.com/ghostlane-project/ghostlane/releases): the same daemon as packages for Entware (Keenetic) and for OpenWrt (the `.ipk` and `.apk` files that start with `ghostlane_` are for OpenWrt, not for Android), on mipsel and ARM64; MikroTik RouterOS 7 runs the container image. Which file for which router: [docs/routers.md](docs/routers.md) |

TestFlight gets a release first; the App Store follows after Apple's review. The Linux
command also comes from signed [apt and dnf repositories](https://ghostlane-project.github.io/ghostlane/)
and as a Docker image (`ghcr.io/ghostlane-project/ghostlane-cli`). The router packages are
checked under emulation and not yet on a physical router: treat the first install as a test.
Everything except the App Store build is made by the release workflow on GitHub and published
with SHA256 sums and a build provenance attestation.

## Protocols

| Protocol | Looks like |
| --- | --- |
| olcRTC | a video call on a meeting service: Sber SaluteJazz, VK Calls, MTS Link, DION, Kontur Talk, VK Teams, Bitrix24 or Jitsi |
| [WebTunnel](https://ghostlane-project.github.io/guide/protocols/#webtunnel) | a visit to an ordinary website |
| VLESS with Reality or TLS, XHTTP, Hysteria2, Trojan, Shadowsocks, VMess, SOCKS5 | the protocol your server runs |

Which services let a guest in, and what each protocol needs: [protocols](https://ghostlane-project.github.io/guide/protocols/).

## Security and privacy

- No account, no analytics, no ads. When the app refreshes a list, it tells the list's provider which device it is: [privacy policy](docs/privacy.md).
- A security problem goes through the private channel in [SECURITY.md](SECURITY.md), never an issue.
- A tunnel hides what you do from the network. It does not make you anonymous.

## The project

Three repositories: the [app](https://github.com/ghostlane-project/ghostlane) (this one),
the [core](https://github.com/ghostlane-project/xray-rust), in Rust, that carries the traffic
in every build, and the [engine](https://github.com/ghostlane-project/olcrtc), olcRTC in Go,
which servers run. The app grew out of [olcbox](https://github.com/alananisimov/olcbox).

Before a release is built, a test moves real traffic through real meeting services: Jitsi and
MTS Link, and with the app's own core also DION, Kontur Talk, VK Teams and Bitrix24. Its report
is attached to the release. A release made without it says so, and why, in its notes.

Questions and bugs: [SUPPORT.md](SUPPORT.md). Who runs it: [GOVERNANCE.md](GOVERNANCE.md).

## Funding

<!-- The wide card for a wide page, the tall one for a phone and the GitHub app, as for
     the gallery above. The same card is on the organisation's page. -->
<p align="center">
  <a href="https://opencollective.com/ghostlane/donate">
    <picture>
      <source media="(min-width: 768px)" srcset="docs/readme/support-wide.webp">
      <img src="docs/readme/support-phone.webp" width="100%" alt="Free for everyone. Kept going by you. Gifts go to test phones, the servers every release is checked on, and audits. Support it, once or monthly.">
    </picture>
  </a>
</p>

The app is free: nothing in it is sold. Gifts go through
**[Open Collective](https://opencollective.com/ghostlane)**, where every contribution and expense
is public. Globvent Inc. publishes the mobile apps and receives none of it: [FUNDING.md](FUNDING.md).

> **Здесь ничего не продаётся.** Ни приложение, ни доступ, ни конфигурации, ни
> списки серверов, ни поддержка. Проект принимает только добровольное
> финансирование, через [Open Collective](https://opencollective.com/ghostlane), и
> тратит его открыто: см. [FUNDING.md](FUNDING.md).

## Licence and legal

MIT, `cli/` included: [LICENSE](LICENSE). The core is MPL-2.0 (its olcRTC crates Apache-2.0),
the engine Apache-2.0. What ships inside: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

### Legal Notice
This software is intended for development, testing and research purposes only.

The project does not provide any guarantees regarding:
- availability of network access
- compatibility with specific services
- compliance with any external restrictions

Users are solely responsible for how they use this software and must comply with applicable laws.

### Usage Restrictions
This software is not intended to be used for bypassing access restrictions or violating applicable laws.
The project does not support or encourage such use.

### Trademarks

App Store is a trademark of Apple Inc., registered in the U.S. and other
countries. Google Play and the Google Play logo are trademarks of Google LLC.
The store badges above are their owners' official artwork, used unmodified to
link to this app's pages.
