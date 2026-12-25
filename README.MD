<p align="center">
  <img src="androidApp/src/main/res/playstore_icon.png" alt="Ghostlane" width="112" height="112">
</p>

<h1 align="center">Ghostlane</h1>

<p align="center">
  <b>A tunnel inside a video call.</b><br>
  An open-source VPN client for Android, iOS, macOS, Windows, Linux and routers.<br>
  Free, with no account, no tracking and nothing to buy.
</p>

<!-- The release badge takes no include_prereleases/sort/filter: with any of them
     shields.io lists every release of this repository (about 150, 30 assets each)
     and answers 408, which the GitHub app shows as a broken image. The plain
     endpoint reads GitHub's own "latest" release, which the release workflow
     marks. -->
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
  <a href="LICENSE"><img src="https://img.shields.io/github/license/ghostlane-project/ghostlane?color=b5f23d&labelColor=07080d" alt="License: MIT"></a>
  <a href="https://github.com/ghostlane-project/ghostlane/releases"><img src="https://img.shields.io/github/v/release/ghostlane-project/ghostlane?color=b5f23d&labelColor=07080d&label=release" alt="Latest release"></a>
  <a href="https://github.com/ghostlane-project/ghostlane/actions/workflows/pr-checks.yml"><img src="https://github.com/ghostlane-project/ghostlane/actions/workflows/pr-checks.yml/badge.svg?branch=main" alt="PR checks"></a>
  <a href="https://opencollective.com/ghostlane"><img src="https://img.shields.io/badge/funding-Open_Collective-b5f23d?labelColor=07080d&logo=opencollective&logoColor=white" alt="Funding: Open Collective"></a>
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

<p align="center">
  <a href="docs/features.md">Features</a> · <a href="docs/protocols.md">Protocols</a> · <a href="docs/routing.md">Routing</a> · <a href="docs/server-lists.md">Server lists</a> · <a href="docs/routers.md">Routers</a> · <a href="docs/automation.md">Automation</a> · <a href="docs/providers.md">For providers</a> · <a href="#download">Download</a> · <a href="docs/support.md">How to use it</a> · <a href="SUPPORT.md">Help</a> · <a href="docs/building.md">Build</a>
</p>

<p align="center">
  По-русски: <a href="docs/support.ru.md">как пользоваться приложением</a> · <a href="docs/providers.ru.md">провайдерам: как подключить своих клиентов</a>
</p>

## Why it exists

**olcRTC** is why this exists. Most tunnels are recognisable, and a network that inspects
what crosses it drops them on shape rather than on content. olcRTC opens a WebRTC media
session to a public meeting service and moves traffic inside it, so what stays on the
wire is a call the network already carries.

Ghostlane speaks the ordinary protocols too, because a call-shaped tunnel costs bandwidth
and is not needed until it is, and the moment you need the fallback is the worst possible
moment to be installing a second app.

The app is a client, not a service: you bring a server list from your provider, and the
app turns it into servers you can connect to. It is free, there is no account, nothing to
sign up for, and nothing to buy here.

## Getting started

1. Install it from the [table below](#download).
2. Add the server list your provider gave you: press its button, paste the link, scan the
   QR code or open the file. A link made for another client works too.
3. Pick a server and connect.

The app has no servers of its own, so the list has to come from a provider. The two at the
top of this page test Ghostlane with us; any other provider's list works the same way.

Step by step, and what to do when something does not work: [How to use it](docs/support.md).

## For providers

Your customers can open the list you already serve. Put `ghostlane://add/<server-list URL>`
behind a button, and the headers you send for other clients work here: the list's name,
traffic and end date, a note, a block with a button, a device limit, a routing profile
with your geo files. A list that has ended can say so. There is nothing to register and
no provider id.

Start here: [For providers](docs/providers.md), or [the same in Russian](docs/providers.ru.md).

## What it does

- **One tap to connect**, with the session's elapsed time and traffic on screen.
- **Rooms that show how full they are**: each olcRTC room's occupancy, before you join one.
- **Smart connect**: another transport when one does not get through, then olcRTC in the same country.
- **Your provider's list** by link, QR code or file, with the plan's quota and expiry. It can be a list of links, a set of Xray or sing-box configs, or a Clash config, and the link can be one made for another client. See [server lists](docs/server-lists.md).
- **Routing**: everything through the tunnel; Russia, Iran or China direct; or only the sites a list names. Your provider can send its own rules and site lists, and yours come before them. See [routing](docs/routing.md).
- **Large site lists on a phone**: the app takes the sets a profile names out of the geo files and gives the tunnel those alone, not the files.
- **On a router**: the headless client runs on Keenetic with Entware, on OpenWrt and, as a container, on MikroTik RouterOS 7. It holds your list and offers one proxy port, and the router's own tools (XKeen, Podkop, RouterOS's redirect) send the devices you choose through it. See [routers](docs/routers.md).
- **A tunnel that holds**: a kill switch on iPhone and the Linux desktop, always-on VPN on Android.
- **No account, no analytics, no ads**. See the [privacy policy](docs/privacy.md).

Android TV, exports for routers (Podkop on OpenWrt, XKeen on Keenetic), TUN and proxy
modes where the platform has both, four languages (English, Russian, Chinese, Persian) and
the rest, platform by platform: [docs/features.md](docs/features.md).

## Protocols

| Protocol | Carried by |
| --- | --- |
| olcRTC, a tunnel inside a WebRTC video call | the olcRTC client in Ghostlane's Rust core |
| VLESS with Reality or TLS, Hysteria2, Trojan, Shadowsocks, VMess, SOCKS5 | the Rust core |
| [WebTunnel](docs/protocols.md#webtunnel), a tunnel that looks like a visit to an ordinary website | the Rust core |
| XHTTP | the Rust core |

The core is [ghostlane-project/xray-rust](https://github.com/ghostlane-project/xray-rust), a
fork of xray-rust that also holds the olcRTC client in Rust. The app names one commit of it,
and `scripts/check-no-go.sh` reads every shipped file for a Go core. How the work moves to it
is in [docs/rust-core.md](docs/rust-core.md).

olcRTC rides ten meeting services: Yandex Telemost, WB Stream, Sber SaluteJazz, VK Calls,
MTS Link, DION, Kontur Talk, VK Teams, Bitrix24 and Jitsi. Which of them let a guest in, and what
the iPhone carries: [docs/protocols.md](docs/protocols.md).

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

TestFlight gets every release the day it is cut; the App Store follows after App Review,
so it can be a version or two behind. `ghostlane-cli` runs in tun (optional kill switch)
and proxy modes, and comes as deb, rpm, apk, Arch packages and tarballs for
amd64/arm64/armv7 with a signed installer, from signed
[apt and dnf repositories](https://ghostlane-project.github.io/ghostlane/) and as a Docker
image (`ghcr.io/ghostlane-project/ghostlane-cli`). On a router it runs in proxy mode, with
the engine and its olcRTC rooms. The router packages are checked under emulation and the
MikroTik guide on a virtual router, none of them yet on a physical one: treat the first
install as a test, and tell us what your router does.

Everything except the App Store build is produced by the release workflow on public
GitHub Actions runners and published with SHA256 sums and a build provenance attestation.
The APKs are the channel nobody can revoke; the Play bundle is the one Play updates, and
it carries no self-updater for that reason. To build it yourself: [docs/building.md](docs/building.md).

## The project

Ghostlane is open source and actively maintained: Kotlin Multiplatform and Compose, one
codebase for Android, iOS, macOS, Windows and Linux; the headless client for servers and
routers (`cli/`) is Rust. It grew out of the open-source
[olcbox](https://github.com/alananisimov/olcbox) client. It is developed together with
**[olcRTC](https://github.com/ghostlane-project/olcrtc)**, the transport engine it is
built around; the two repositories are one project, released separately and pinned to
each other. A release is gated on a suite that moves real traffic through real
relays, on Jitsi, MTS Link, DION and Kontur Talk, and the report of that run is attached to the release;
a release cut without the gate says so, and why, in its notes.

- How it is run, and by whom: [GOVERNANCE.md](GOVERNANCE.md) and [MAINTAINERS.md](MAINTAINERS.md). For funders and packagers: [docs/open-source-collective.md](docs/open-source-collective.md)
- Contributing: [CONTRIBUTING.md](CONTRIBUTING.md) and the [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)
- Getting help: bug reports, questions and feature requests go to the [issue tracker](https://github.com/ghostlane-project/ghostlane/issues). [SUPPORT.md](SUPPORT.md) says what makes a report useful and what must never be pasted into a public issue
- Security problems: the private channel in [SECURITY.md](SECURITY.md), never an issue
- Licence: MIT, the Linux CLI in `cli/` included (it was GPL-3.0-or-later up to 1.0.521). The copyrights and licences of what ships inside are in [LICENSE](LICENSE) and [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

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

The app is free and stays free: nothing in it is sold, there is no account, and no
feature waits behind a payment. Ghostlane and olcRTC take their funding through
**[Open Collective](https://opencollective.com/ghostlane)**, where anyone can give once
or monthly, and every contribution and every expense is public and itemised.

**Publishing and funding are separate things.** Globvent Inc. publishes the mobile
applications on the App Store and Google Play and holds those developer accounts; that
is its only role here. Open Source Collective holds the project's funding as fiscal host,
and Globvent Inc. neither receives nor controls it: see [FUNDING.md](FUNDING.md).

> **Здесь ничего не продаётся.** Ни приложение, ни доступ, ни конфигурации, ни
> списки серверов, ни поддержка. Проект принимает только добровольное
> финансирование, через [Open Collective](https://opencollective.com/ghostlane), и
> тратит его открыто: см. [FUNDING.md](FUNDING.md).

## Legal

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
