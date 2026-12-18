### The Linux CLI is MIT, as the app

The command-line program for Linux servers and routers (`cli/`, the deb, rpm, apk, Arch, OpenWrt and Entware packages and the container image) is now under the MIT licence, the same as the Ghostlane app. It was GPL-3.0-or-later because it once linked sing-box, which it no longer carries. Releases up to 1.0.521 keep the licence they were published under.

### VK Teams

A room can be a VK Teams call: an olcRTC line with the provider `vkteams` (also read as `myteam`), the lane `vp8channel`, and as its room the call's join link (`https://calls.myteam.mail.ru/join/<hash>`) or the bare hash. Every platform reads such a line, imports it and connects through it. The Rust client is @alexqem's ([xray-rust#1](https://github.com/ghostlane-project/xray-rust/pull/1), [#328](https://github.com/ghostlane-project/ghostlane/pull/328)).

### iPhone: a subscription's routing and your own rules

The iPhone app saved a subscription's routing profile but never applied it. It now applies the selected subscription's profile together with your own rules; Settings → Routing switches it off per list. Global and the bypass modes for Russia, Iran and China are kept; a profile that asks for blocked-only routing keeps your mode and applies its individual rules. Rooms keep their direct list. Thanks to @grixan482 ([#322](https://github.com/ghostlane-project/ghostlane/pull/322)).

### Windows: geodata files load again

On Windows, 1.0.521 refused every geodata `.dat` file with "escapes configured directory": the directory was compared in two different spellings. It is now resolved before the check ([#324](https://github.com/ghostlane-project/ghostlane/issues/324)).

### Rooms: lost DNS lookups in the log

When a room's connection loses its first DNS lookups, the ordinary log now says so, so a report shows where names went missing ([#314](https://github.com/ghostlane-project/ghostlane/issues/314)).

### An external module

The app can run a line through an external module: a separately built, signed program that the release builds carry on every platform. For an olcRTC line whose provider the app does not carry, the app asks the module whether it takes the line; without a module, or when it declines, the line is refused as before with the sentence to update the app. Builds made from this repository carry no module and behave as before. `THIRD_PARTY_NOTICES.md` names it as a closed component ([#321](https://github.com/ghostlane-project/ghostlane/pull/321)).
