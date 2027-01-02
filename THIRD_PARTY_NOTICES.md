# Third-party notices

Ghostlane itself is MIT (`LICENSE`), the Linux CLI in `cli/` too (`cli/LICENSE`;
GPL-3.0-or-later up to 1.0.521). Both ship components written by
other people, each under its own licence. This file lists them, because a
licence that travels with the binary has to be findable, and because two of
these carry obligations the MIT licence does not.

## What ships inside the applications

| Component | Licence | How it is used |
| --- | --- | --- |
| [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel) | MIT | Turns the platform's TUN device into SOCKS5 (`libhev-socks5-tunnel.so` on Android, `hev-socks5-tunnel` in the Linux app, `hev.exe` on Windows, and on Apple platforms). |
| [Wintun](https://www.wintun.net/) | GPL-2.0 (redistribution permitted per its own terms) | The Windows TUN driver. Shipped as the vendor's signed binary, unmodified. |
| [xray-rust](https://github.com/ghostlane-project/xray-rust) (the Rust core) | MPL-2.0, with the crates it builds on under their own licences, listed below | The proxy core and the engine (`ghostlane-engine`), which every package ships (the olcRTC rooms are its Rust crates), at the commit pinned in `scripts/ghostlane-core-pin.sh`. Its own crates are MPL-2.0; its olcRTC crates are Apache-2.0 (`olc-dion` holds portions adapted from kulikov0/whitelist-bypass (MIT), relay/dion, whose licence follows below); vendored crates (h2, h3, quinn, smoltcp, gotatun and others) keep the licence they came with. Every crate of its `Cargo.lock` at that commit is in the generated list below. |
| [AppImage type2-runtime](https://github.com/AppImage/type2-runtime) | MIT; it links libfuse (LGPL-2.1), squashfuse (BSD-2-Clause), zlib, zstd and musl (MIT) | The small program in front of the Linux desktop's AppImage that mounts it. The project's own binary of release 20251108, unmodified, pinned in `.github/workflows/release.yml`. |
| [Re:filter](https://github.com/1andrevich/Re-filter-lists) | MIT, Copyright (c) 2024 Andrevich | The list of sites blocked in Russia behind "only blocked sites through the tunnel": its domains and IPv4 prefixes, bundled as one geodata file (`files/xray/refilter.dat`, made by `tools/xray-geodata/refilter.py` from the pinned release). |
| [dbus-java](https://github.com/hypfvieh/dbus-java) 5.2.2 | MIT, Copyright (c) 2005-2006 Matthew Johnson, Copyright (c) 2017-2021 David M. | The D-Bus connection of the Linux tray icon (`dbus-java-core`, `dbus-java-transport-native-unixsocket`). |
| [SLF4J API](https://www.slf4j.org/) | MIT, Copyright (c) 2004-2022 QOS.ch | The logging interface dbus-java is written against; no logger is shipped, so nothing is written. |
| [Twemoji](https://github.com/twitter/twemoji), in the font build of [twemoji-colr](https://github.com/mozilla/twemoji-colr) 0.7.0 | Graphics [CC-BY 4.0](https://creativecommons.org/licenses/by/4.0/), Copyright 2020 Twitter, Inc and other contributors; font Apache-2.0, Copyright 2016-2018 Mozilla Foundation | In the Windows and Linux desktop packages only: the pictures of flags and of a few signs, for a system whose own fonts have none (`desktopApp/carried/fonts`). Changed: cut down to those pictures, and their black made lighter, by `tools/picture-fonts.sh` from the pinned release. |
| [domain-list-community](https://github.com/v2fly/domain-list-community) of v2fly | MIT, Copyright (c) 2018-2019 V2Ray; the text is below | Which sites belong to which service (`ServiceSites.kt`). Changed: cut down to some eighty services, and with names taken out and added by hand, by `scripts/services`. The address ranges of Telegram beside them are those it publishes itself. And the sites of Russia, Iran and China behind the bypass modes (`geosite-*` in `files/rules` and `files/xray`), as SagerNet's [sing-geosite](https://github.com/SagerNet/sing-geosite) builds them, at the commits in `scripts/rule-sets.lock`. |
| [GeoLite](https://www.maxmind.com) of MaxMind, as SagerNet's [sing-geoip](https://github.com/SagerNet/sing-geoip) builds it | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) and MaxMind's own terms | This product includes GeoLite Data created by MaxMind, available from https://www.maxmind.com. The addresses of Russia, Iran and China behind the bypass modes (`geoip-*` in `files/rules` and `files/xray`), at the commits in `scripts/rule-sets.lock`. Changed: three countries, each written as a list of prefixes. |
| [Simple Icons](https://github.com/simple-icons/simple-icons) | The drawings CC0-1.0 | The marks that stand in front of the services' names (`MarkPaths.kt`). Each is the trademark of its owner. It is shown to say which service is meant, and not that its owner has anything to do with this project. |
| [Unicode CLDR](https://cldr.unicode.org/) | Unicode-3.0, Copyright © 2001–2026 Unicode, Inc.; the text is below | The names of countries in English, Russian, Persian and Chinese (`CountryNames.kt`). Changed: some are shorter, and others that people use are added, by `scripts/services`. |

Their sources are the upstream repositories above, at the versions pinned in
`scripts/ghostlane-core-pin.sh`, `scripts/hev-pins.sh`, `scripts/rule-sets.lock`
and `scripts/services/services.lock`. xray-rust is our own fork, so its source is the
repository linked above.

Earlier releases also shipped sing-box (GPL-3.0-or-later), libbox, Xray-core
(MPL-2.0, with a patch published in `scripts/patches/`), libXray and the Go
olcRTC engine. No package ships any of them now.

The Windows tunnel bundle is three files: hev-socks5-tunnel (MIT) as `hev.exe`, Wintun (above) and the engine. `hev.exe` is built with clang for MSVC (`scripts/build-hev-windows.sh`) and imports only Windows system DLLs; the build fails if it names `msys-2.0.dll`, and no MSYS2 file ships.

## A closed component in some builds

An iPhone build may also carry the external module, `GhostlaneExt.framework`:
a closed component that is not part of this repository, is not built from it,
and is not covered by its licence. This repository holds only the open side of
its interface (the module slot, `iosApp/Tests/ExtModule/glext.h`, and the code
that looks it up at run time, `iosApp/PacketTunnel/ExtModule.swift`) and a test
double of it. Which release carries it, and the SHA-256 of the file, is
`scripts/ext-module-pin.sh`; with that pin empty, no build carries it, and a
build without it is made from this repository alone.

An Android build may carry the same module as `libglext.so`, one per ABI, beside
the app's own libraries. It is a separate file, not built from this repository
and not covered by its licence; the open side of its interface is the same
`glext.h` and the code that looks it up at run time
(`androidApp/src/rustcore/kotlin/org/olcbox/app/rustcore/ExtModuleEngine.kt`).
The pin for it is the second pair in `scripts/ext-module-pin.sh`, empty when no
build carries it.

The desktop apps (Windows, macOS, Linux AppImage), the Linux CLI and the router
packages may carry the same module as a program, `ghostlane-ext`
(`ghostlane-ext.exe` on Windows), beside the app's own `ghostlane-engine`. It is
a separate file, not built from this repository and not covered by its licence.
The open side of its interface is the room program's own contract, which it
speaks: `ghostlane-ext run --session <file> --state-dir <dir>` over the session
file the app writes for a room, `ghostlane-ext check-config --session <file>`,
the same event lines on stdout, and a stop by closing its stdin. The code that
runs it is `sharedUI/src/jvmMain/kotlin/org/olcbox/app/vpn/desktop/engine/host/HostExternal.kt`
and `cli/src/engine.rs`. The pin is the desktop pair in
`scripts/ext-module-pin.sh` (a reference and one SHA-256 per target), empty when
no build carries it.

## What ships inside the Linux CLI

| Component | Licence | How it is used |
| --- | --- | --- |
| The CLI (`cli/`) | MIT | The `ghostlane` program, in Rust. Its crates are in the generated list below. |
| [xray-rust](https://github.com/ghostlane-project/xray-rust) | MPL-2.0, vendored crates under their own licences | `ghostlane-engine`, a separate program at the pin in `scripts/ghostlane-core-pin.sh`: the proxy core and the olcRTC rooms. |

Windows packages also ship [Wintun](https://www.wintun.net/) (see above).

## Adapted code

```
Adapted code:
  github.com/kulikov0/whitelist-bypass (MIT) - olc/olc-dion is the Rust port of the
  DION parts of the olcRTC engine: the signalling frames, the offer layout and
  the call sequence (internal/engine/dion/), and the endpoints and request
  headers (internal/auth/dion/), which are adapted from its relay/dion;
  olc/olc-bitrix24 is the port of the engine's Bitrix24 parts: the guest's calls
  (internal/auth/bitrix24/) and the JSON signalling frames
  (internal/engine/bitrix24/), which are adapted from its Bitrix24 relay.
  Its licence:

    MIT License

    Copyright (c) 2026

    Permission is hereby granted, free of charge, to any person obtaining a copy
    of this software and associated documentation files (the "Software"), to deal
    in the Software without restriction, including without limitation the rights
    to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
    copies of the Software, and to permit persons to whom the Software is
    furnished to do so, subject to the following conditions:

    The above copyright notice and this permission notice shall be included in all
    copies or substantial portions of the Software.

    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
    IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
    FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
    AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
    LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
    OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
    SOFTWARE.
```

## Licences of the data

domain-list-community:

```
MIT License

Copyright (c) 2018-2019 V2Ray

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

Unicode CLDR:

```
UNICODE LICENSE V3

COPYRIGHT AND PERMISSION NOTICE

Copyright © 2001–2026 Unicode, Inc.

NOTICE TO USER: Carefully read the following legal agreement. BY
DOWNLOADING, INSTALLING, COPYING OR OTHERWISE USING DATA FILES, AND/OR
SOFTWARE, YOU UNEQUIVOCALLY ACCEPT, AND AGREE TO BE BOUND BY, ALL OF THE
TERMS AND CONDITIONS OF THIS AGREEMENT. IF YOU DO NOT AGREE, DO NOT
DOWNLOAD, INSTALL, COPY, DISTRIBUTE OR USE THE DATA FILES OR SOFTWARE.

Permission is hereby granted, free of charge, to any person obtaining a
copy of data files and any associated documentation (the "Data Files") or
software and any associated documentation (the "Software") to deal in the
Data Files or Software without restriction, including without limitation
the rights to use, copy, modify, merge, publish, distribute, and/or sell
copies of the Data Files or Software, and to permit persons to whom the
Data Files or Software are furnished to do so, provided that either (a)
this copyright and permission notice appear with all copies of the Data
Files or Software, or (b) this copyright and permission notice appear in
associated Documentation.

THE DATA FILES AND SOFTWARE ARE PROVIDED "AS IS", WITHOUT WARRANTY OF ANY
KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT OF
THIRD PARTY RIGHTS.

IN NO EVENT SHALL THE COPYRIGHT HOLDER OR HOLDERS INCLUDED IN THIS NOTICE
BE LIABLE FOR ANY CLAIM, OR ANY SPECIAL INDIRECT OR CONSEQUENTIAL DAMAGES,
OR ANY DAMAGES WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS,
WHETHER IN AN ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION,
ARISING OUT OF OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THE DATA
FILES OR SOFTWARE.

Except as contained in this notice, the name of a copyright holder shall
not be used in advertising or otherwise to promote the sale, use or other
dealings in these Data Files or Software without prior written
authorization of the copyright holder.
```

<!-- notices:begin (generated by scripts/notices.py; do not edit) -->

## Rust crates, from the lock files

Generated by `scripts/notices.py` from the lock files named below; `scripts/notices-licences.json` holds the licence of each crate, and a CI check (`notices.yml`, K10) fails when this block differs from the locks. A crate whose licence is an `OR` choice is used under any one of its options.

### `cli/Cargo.lock`

71 packages: the application's own Rust build.

| Crate | Versions | Licence |
| --- | --- | --- |
| arraydeque | 0.5.1 | MIT OR Apache-2.0 |
| base64 | 0.22.1, 0.23.1 | MIT OR Apache-2.0 |
| block-buffer | 0.12.3 | MIT OR Apache-2.0 |
| bytes | 1.12.2 | MIT |
| cc | 1.12.0 | MIT OR Apache-2.0 |
| cfg-if | 1.0.5 | MIT OR Apache-2.0 |
| const-oid | 0.10.3 | Apache-2.0 OR MIT |
| cpufeatures | 0.3.2 | MIT OR Apache-2.0 |
| crypto-common | 0.2.2 | MIT OR Apache-2.0 |
| digest | 0.11.3 | MIT OR Apache-2.0 |
| errno | 0.3.15 | MIT OR Apache-2.0 |
| find-msvc-tools | 0.1.16 | MIT OR Apache-2.0 |
| foldhash | 0.2.0 | Zlib |
| getrandom | 0.2.17 | MIT OR Apache-2.0 |
| ghostlane-cli | 0.0.0 | MIT |
| ghostlane-coreconfig | 0.0.0 | MIT |
| ghostlane-gocompat | 0.0.0 | MIT |
| ghostlane-links | 0.0.0 | MIT |
| ghostlane-routes | 0.0.0 | MIT |
| hashbrown | 0.17.1 | MIT OR Apache-2.0 |
| hashlink | 0.12.2 | MIT OR Apache-2.0 |
| http | 1.5.0 | MIT OR Apache-2.0 |
| httparse | 1.10.1 | MIT OR Apache-2.0 |
| hybrid-array | 0.4.16 | MIT OR Apache-2.0 |
| itoa | 1.0.19 | MIT OR Apache-2.0 |
| libc | 0.2.191 | MIT OR Apache-2.0 |
| log | 0.4.35 | MIT OR Apache-2.0 |
| memchr | 2.8.3 | Unlicense OR MIT |
| once_cell | 1.21.4 | MIT OR Apache-2.0 |
| percent-encoding | 2.3.2 | MIT OR Apache-2.0 |
| portable-atomic | 1.15.0 | Apache-2.0 OR MIT |
| proc-macro2 | 1.0.107 | MIT OR Apache-2.0 |
| quote | 1.0.47 | MIT OR Apache-2.0 |
| ring | 0.17.14 | Apache-2.0 AND ISC |
| rustls | 0.23.46 | Apache-2.0 OR ISC OR MIT |
| rustls-pki-types | 1.16.0 | MIT OR Apache-2.0 |
| rustls-webpki | 0.103.17 | ISC |
| serde | 1.0.229 | MIT OR Apache-2.0 |
| serde_core | 1.0.229 | MIT OR Apache-2.0 |
| serde_derive | 1.0.229 | MIT OR Apache-2.0 |
| serde_json | 1.0.157 | MIT OR Apache-2.0 |
| sha2 | 0.11.3 | MIT OR Apache-2.0 |
| shlex | 2.0.1 | MIT OR Apache-2.0 |
| signal-hook | 0.3.18 | Apache-2.0 OR MIT |
| signal-hook-registry | 1.4.8 | MIT OR Apache-2.0 |
| subtle | 2.6.1 | BSD-3-Clause |
| syn | 3.0.10 | MIT OR Apache-2.0 |
| typenum | 1.20.1 | MIT OR Apache-2.0 |
| unicode-ident | 1.0.27 | (MIT OR Apache-2.0) AND Unicode-3.0 |
| untrusted | 0.9.0 | ISC |
| ureq | 3.5.2 | MIT OR Apache-2.0 |
| ureq-proto | 0.7.1 | MIT OR Apache-2.0 |
| utf8-zero | 0.8.1 | MIT OR Apache-2.0 |
| wasi | 0.11.1+wasi-snapshot-preview1 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| webpki-roots | 1.0.12 | CDLA-Permissive-2.0 |
| windows-link | 0.2.1 | MIT OR Apache-2.0 |
| windows-sys | 0.52.0, 0.61.2 | MIT OR Apache-2.0 |
| windows-targets | 0.52.6 | MIT OR Apache-2.0 |
| windows_aarch64_gnullvm | 0.52.6 | MIT OR Apache-2.0 |
| windows_aarch64_msvc | 0.52.6 | MIT OR Apache-2.0 |
| windows_i686_gnu | 0.52.6 | MIT OR Apache-2.0 |
| windows_i686_gnullvm | 0.52.6 | MIT OR Apache-2.0 |
| windows_i686_msvc | 0.52.6 | MIT OR Apache-2.0 |
| windows_x86_64_gnu | 0.52.6 | MIT OR Apache-2.0 |
| windows_x86_64_gnullvm | 0.52.6 | MIT OR Apache-2.0 |
| windows_x86_64_msvc | 0.52.6 | MIT OR Apache-2.0 |
| yaml-rust2 | 0.13.2 | MIT OR Apache-2.0 |
| zeroize | 1.9.2 | Apache-2.0 OR MIT |
| zmij | 1.0.23 | MIT |

### The Rust core, `Cargo.lock` of ghostlane-project/xray-rust at `ffdce4d47270`

478 packages, the pin in `scripts/ghostlane-core-pin.sh`: the engine and the extension's core (xray-rust's own crates are MPL-2.0; vendored crates keep their own licence).

| Crate | Versions | Licence |
| --- | --- | --- |
| addr2line | 0.27.1 | Apache-2.0 OR MIT |
| adler2 | 2.0.1 | 0BSD OR MIT OR Apache-2.0 |
| aead | 0.5.2, 0.6.1 | MIT OR Apache-2.0 |
| aes | 0.9.4 | MIT OR Apache-2.0 |
| aes-gcm | 0.11.1 | Apache-2.0 OR MIT |
| aho-corasick | 1.1.5 | Unlicense OR MIT |
| alloc-no-stdlib | 2.0.4 | BSD-3-Clause |
| alloc-stdlib | 0.2.4 | BSD-3-Clause |
| anstyle | 1.0.14 | MIT OR Apache-2.0 |
| anyhow | 1.0.103 | MIT OR Apache-2.0 |
| arbitrary | 1.4.2 | MIT OR Apache-2.0 |
| arrayvec | 0.7.8 | MIT OR Apache-2.0 |
| askama | 0.16.1 | MIT OR Apache-2.0 |
| askama_derive | 0.16.1 | MIT OR Apache-2.0 |
| askama_macros | 0.16.1 | MIT OR Apache-2.0 |
| askama_parser | 0.16.1 | MIT OR Apache-2.0 |
| asn1-rs | 0.7.2 | MIT OR Apache-2.0 |
| asn1-rs-derive | 0.6.0 | MIT OR Apache-2.0 |
| asn1-rs-impl | 0.2.0 | MIT OR Apache-2.0 |
| async-compression | 0.4.54 | MIT OR Apache-2.0 |
| async-trait | 0.1.92 | MIT OR Apache-2.0 |
| atomic-waker | 1.1.2 | Apache-2.0 OR MIT |
| autocfg | 1.5.0 | Apache-2.0 OR MIT |
| aws-lc-rs | 1.19.0 | ISC AND (Apache-2.0 OR ISC) |
| aws-lc-sys | 0.47.0 | ISC AND (Apache-2.0 OR ISC) AND Apache-2.0 AND MIT AND BSD-3-Clause AND (Apache-2.0 OR ISC OR MIT) AND (Apache-2.0 OR ISC OR MIT-0) |
| backtrace | 0.3.77 | MIT OR Apache-2.0 |
| base16ct | 1.0.0 | Apache-2.0 OR MIT |
| base64 | 0.22.1, 0.23.1 | MIT OR Apache-2.0 |
| base64ct | 1.8.3 | Apache-2.0 OR MIT |
| basic-toml | 0.1.10 | MIT OR Apache-2.0 |
| bindgen | 0.72.1 | BSD-3-Clause |
| bit-vec | 0.9.1 | Apache-2.0 OR MIT |
| bitfield-struct | 0.12.1 | MIT |
| bitflags | 1.3.2, 2.11.1 | MIT OR Apache-2.0 |
| blake2 | 0.10.6, 0.11.0 | MIT OR Apache-2.0 |
| blake3 | 1.8.9 | CC0-1.0 OR Apache-2.0 OR Apache-2.0 WITH LLVM-exception |
| block-buffer | 0.10.4, 0.12.1 | MIT OR Apache-2.0 |
| boring | 5.5.0 | Apache-2.0 |
| boring-sys | 5.5.0 | MIT |
| brotli | 8.0.4 | BSD-3-Clause AND MIT |
| brotli-decompressor | 5.0.3 | BSD-3-Clause OR MIT |
| bumpalo | 3.20.2 | MIT OR Apache-2.0 |
| byteorder | 1.5.0 | Unlicense OR MIT |
| bytes | 1.12.2 | MIT |
| camino | 1.2.6 | MIT OR Apache-2.0 |
| cargo-platform | 0.3.3 | MIT OR Apache-2.0 |
| cargo_metadata | 0.23.1 | MIT |
| cc | 1.2.62 | MIT OR Apache-2.0 |
| ccm | 0.6.1 | Apache-2.0 OR MIT |
| cexpr | 0.6.0 | Apache-2.0 OR MIT |
| cfg-if | 1.0.4 | MIT OR Apache-2.0 |
| cfg_aliases | 0.2.2 | MIT |
| chacha20 | 0.9.1, 0.10.2 | Apache-2.0 OR MIT |
| chacha20poly1305 | 0.10.1, 0.11.0 | Apache-2.0 OR MIT |
| cipher | 0.4.4, 0.5.2 | MIT OR Apache-2.0 |
| clang-sys | 1.9.1 | Apache-2.0 |
| clap | 4.6.7 | MIT OR Apache-2.0 |
| clap_builder | 4.6.7 | MIT OR Apache-2.0 |
| clap_derive | 4.6.7 | MIT OR Apache-2.0 |
| clap_lex | 1.1.1 | MIT OR Apache-2.0 |
| cmake | 0.1.58 | MIT OR Apache-2.0 |
| cmov | 0.5.4 | Apache-2.0 OR MIT |
| combine | 4.6.9 | MIT |
| compression-codecs | 0.4.49 | MIT OR Apache-2.0 |
| compression-core | 0.4.34 | MIT OR Apache-2.0 |
| const-oid | 0.10.2 | Apache-2.0 OR MIT |
| constant_time_eq | 0.4.2, 0.6.2 | CC0-1.0 OR MIT-0 OR Apache-2.0 |
| cpubits | 0.1.1 | MIT OR Apache-2.0 |
| cpufeatures | 0.2.17, 0.3.0 | MIT OR Apache-2.0 |
| crc | 3.4.0 | MIT OR Apache-2.0 |
| crc-catalog | 2.5.0 | MIT OR Apache-2.0 |
| crc32fast | 1.5.6 | MIT OR Apache-2.0 |
| crypto-common | 0.1.7, 0.2.2 | MIT OR Apache-2.0 |
| ctr | 0.10.1 | MIT OR Apache-2.0 |
| ctutils | 0.4.8 | Apache-2.0 OR MIT |
| curve25519-dalek | 4.1.3 | BSD-3-Clause |
| curve25519-dalek-derive | 0.1.1 | MIT OR Apache-2.0 |
| data-encoding | 2.11.0 | MIT |
| defmt | 1.1.0 | MIT OR Apache-2.0 |
| defmt-macros | 1.1.0 | MIT OR Apache-2.0 |
| defmt-parser | 1.0.0 | MIT OR Apache-2.0 |
| der | 0.8.1 | Apache-2.0 OR MIT |
| der-parser | 10.0.0 | MIT OR Apache-2.0 |
| der_derive | 0.8.0 | Apache-2.0 OR MIT |
| deranged | 0.5.8 | MIT OR Apache-2.0 |
| dhat | 0.3.3 | MIT OR Apache-2.0 |
| digest | 0.10.7, 0.11.3 | MIT OR Apache-2.0 |
| dimpl | 0.9.0 | MIT OR Apache-2.0 |
| displaydoc | 0.2.5 | MIT OR Apache-2.0 |
| dunce | 1.0.5 | CC0-1.0 OR MIT-0 OR Apache-2.0 |
| duplicate | 2.0.1 | MIT OR Apache-2.0 |
| either | 1.15.0 | MIT OR Apache-2.0 |
| equivalent | 1.0.2 | Apache-2.0 OR MIT |
| errno | 0.3.14 | MIT OR Apache-2.0 |
| eyre | 0.6.12 | MIT OR Apache-2.0 |
| fastrand | 2.5.0 | Apache-2.0 OR MIT |
| fiat-crypto | 0.2.9 | MIT OR Apache-2.0 OR BSD-1-Clause |
| find-msvc-tools | 0.1.9 | MIT OR Apache-2.0 |
| flagset | 0.4.7 | Apache-2.0 |
| flate2 | 1.1.9 | MIT OR Apache-2.0 |
| fnv | 1.0.7 | Apache-2.0 OR MIT |
| foldhash | 0.1.5 | Zlib |
| foreign-types | 0.5.0 | MIT OR Apache-2.0 |
| foreign-types-macros | 0.2.4 | MIT OR Apache-2.0 |
| foreign-types-shared | 0.3.1 | MIT OR Apache-2.0 |
| form_urlencoded | 1.2.3 | MIT OR Apache-2.0 |
| fs-err | 3.3.2 | MIT OR Apache-2.0 |
| fs_extra | 1.3.0 | MIT |
| fslock | 0.2.1 | MIT |
| futures | 0.3.32 | MIT OR Apache-2.0 |
| futures-channel | 0.3.34 | MIT OR Apache-2.0 |
| futures-core | 0.3.34 | MIT OR Apache-2.0 |
| futures-executor | 0.3.32 | MIT OR Apache-2.0 |
| futures-io | 0.3.34 | MIT OR Apache-2.0 |
| futures-macro | 0.3.34 | MIT OR Apache-2.0 |
| futures-sink | 0.3.34 | MIT OR Apache-2.0 |
| futures-task | 0.3.34 | MIT OR Apache-2.0 |
| futures-util | 0.3.34 | MIT OR Apache-2.0 |
| generator | 0.8.9 | MIT OR Apache-2.0 |
| generic-array | 0.14.7 | MIT |
| getrandom | 0.2.17, 0.3.4, 0.4.2 | MIT OR Apache-2.0 |
| ghash | 0.6.0 | Apache-2.0 OR MIT |
| ghostlane-aead | 0.12.0 | MPL-2.0 |
| ghostlane-atomic64 | 0.12.0 | MPL-2.0 |
| ghostlane-core | 0.12.0 | MPL-2.0 |
| ghostlane-engine | 0.12.0 | MPL-2.0 |
| ghostlane-runtime | 0.12.0 | MPL-2.0 |
| ghostlane-sets | 0.12.0 | MPL-2.0 |
| ghostlane-tunnel | 0.12.0 | MPL-2.0 |
| gimli | 0.34.0 | MIT OR Apache-2.0 |
| glob | 0.3.4 | MIT OR Apache-2.0 |
| goblin | 0.8.2 | MIT |
| hash32 | 0.3.1 | MIT OR Apache-2.0 |
| hashbrown | 0.15.5, 0.16.1, 0.17.1 | MIT OR Apache-2.0 |
| heapless | 0.9.4 | MIT OR Apache-2.0 |
| heck | 0.5.0 | MIT OR Apache-2.0 |
| hex | 0.4.3 | MIT OR Apache-2.0 |
| hkdf | 0.13.0 | MIT OR Apache-2.0 |
| hmac | 0.12.1, 0.13.0 | MIT OR Apache-2.0 |
| http | 1.6.0 | MIT OR Apache-2.0 |
| hybrid-array | 0.4.12 | MIT OR Apache-2.0 |
| icu_collections | 2.2.0 | Unicode-3.0 |
| icu_locale_core | 2.2.0 | Unicode-3.0 |
| icu_normalizer | 2.2.0 | Unicode-3.0 |
| icu_normalizer_data | 2.2.0 | Unicode-3.0 |
| icu_properties | 2.2.0 | Unicode-3.0 |
| icu_properties_data | 2.2.0 | Unicode-3.0 |
| icu_provider | 2.2.0 | Unicode-3.0 |
| id-arena | 2.3.0 | MIT OR Apache-2.0 |
| idna | 1.1.0 | MIT OR Apache-2.0 |
| idna_adapter | 1.2.2 | Apache-2.0 OR MIT |
| indenter | 0.3.4 | MIT OR Apache-2.0 |
| indexmap | 2.14.0 | Apache-2.0 OR MIT |
| inout | 0.1.4, 0.2.5 | MIT OR Apache-2.0 |
| ip_network | 0.4.1 | BSD-2-Clause |
| ip_network_table | 0.2.0 | BSD-2-Clause |
| ip_network_table-deps-treebitmap | 0.5.0 | MIT |
| ipnet | 2.12.2 | MIT OR Apache-2.0 |
| ipnetwork | 0.21.1 | MIT OR Apache-2.0 |
| is | 0.12.0 | MIT OR Apache-2.0 |
| itertools | 0.13.0, 0.14.0 | MIT OR Apache-2.0 |
| itoa | 1.0.18 | MIT OR Apache-2.0 |
| jobserver | 0.1.34 | MIT OR Apache-2.0 |
| js-sys | 0.3.98 | MIT OR Apache-2.0 |
| keccak | 0.2.0 | Apache-2.0 OR MIT |
| lazy_static | 1.5.0 | MIT OR Apache-2.0 |
| leb128fmt | 0.1.0 | MIT OR Apache-2.0 |
| libc | 0.2.191 | MIT OR Apache-2.0 |
| libfuzzer-sys | 0.4.13 | (MIT OR Apache-2.0) AND NCSA |
| libloading | 0.8.9 | ISC |
| libmimalloc-sys | 0.1.49 | MIT |
| linux-raw-sys | 0.12.1 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| litemap | 0.8.2 | Unicode-3.0 |
| lock_api | 0.4.14 | MIT OR Apache-2.0 |
| log | 0.4.29 | MIT OR Apache-2.0 |
| loom | 0.7.3 | MIT |
| lru-slab | 0.1.2 | MIT OR Apache-2.0 OR Zlib |
| managed | 0.8.0 | 0BSD |
| matchers | 0.2.0 | MIT |
| md-5 | 0.10.6, 0.11.0 | MIT OR Apache-2.0 |
| memchr | 2.8.0 | Unlicense OR MIT |
| memoffset | 0.7.1, 0.9.1 | MIT |
| mimalloc | 0.1.52 | MIT |
| minimal-lexical | 0.2.1 | MIT OR Apache-2.0 |
| miniz_oxide | 0.8.9, 0.9.1 | MIT OR Zlib OR Apache-2.0 |
| mintex | 0.1.4 | Apache-2.0 |
| mio | 1.2.0 | MIT |
| ml-dsa | 0.1.3 | Apache-2.0 OR MIT |
| module-lattice | 0.2.7 | Apache-2.0 OR MIT |
| nix | 0.26.4, 0.31.4 | MIT |
| nom | 7.1.3, 8.0.0 | MIT |
| nu-ansi-term | 0.50.3 | MIT |
| num-bigint | 0.4.8 | MIT OR Apache-2.0 |
| num-conv | 0.2.2 | MIT OR Apache-2.0 |
| num-integer | 0.1.46 | MIT OR Apache-2.0 |
| num-traits | 0.2.19 | MIT OR Apache-2.0 |
| object | 0.40.0 | Apache-2.0 OR MIT |
| oid-registry | 0.8.1 | MIT OR Apache-2.0 |
| olc-bitrix24 | 0.12.0 | Apache-2.0 |
| olc-client | 0.12.0 | Apache-2.0 |
| olc-dion | 0.12.0 | Apache-2.0 |
| olc-ffi | 0.12.0 | Apache-2.0 |
| olc-interop | 0.12.0 | MPL-2.0 |
| olc-jitsi | 0.12.0 | Apache-2.0 |
| olc-kcp | 0.1.0 | Apache-2.0 |
| olc-ktalk | 0.12.0 | Apache-2.0 |
| olc-lkdata | 0.12.0 | Apache-2.0 |
| olc-mtslink | 0.12.0 | Apache-2.0 |
| olc-muxconn | 0.12.0 | Apache-2.0 |
| olc-myteam | 0.12.0 | Apache-2.0 |
| olc-net | 0.12.0 | Apache-2.0 |
| olc-relaywin | 0.12.0 | Apache-2.0 |
| olc-rtc | 0.12.0 | Apache-2.0 |
| olc-salutejazz | 0.12.0 | Apache-2.0 |
| olc-smux | 0.1.0 | Apache-2.0 |
| olc-telemost | 0.12.0 | Apache-2.0 |
| olc-vkcalls | 0.12.0 | Apache-2.0 |
| olc-vp8channel | 0.1.0 | Apache-2.0 |
| olc-wire | 0.12.0 | Apache-2.0 |
| once_cell | 1.21.4 | MIT OR Apache-2.0 |
| opaque-debug | 0.3.1 | MIT OR Apache-2.0 |
| openssl-macros | 0.1.1 | MIT OR Apache-2.0 |
| parking_lot | 0.12.5 | MIT OR Apache-2.0 |
| parking_lot_core | 0.9.12 | MIT OR Apache-2.0 |
| pem-rfc7468 | 1.0.0 | Apache-2.0 OR MIT |
| percent-encoding | 2.3.2 | MIT OR Apache-2.0 |
| pin-project-lite | 0.2.19 | Apache-2.0 OR MIT |
| pin-utils | 0.1.1 | MIT OR Apache-2.0 |
| pkcs8 | 0.11.0 | Apache-2.0 OR MIT |
| pkg-config | 0.3.33 | MIT OR Apache-2.0 |
| plain | 0.2.3 | MIT OR Apache-2.0 |
| poly1305 | 0.8.0, 0.9.1 | Apache-2.0 OR MIT |
| polyval | 0.7.3 | Apache-2.0 OR MIT |
| portable-atomic | 1.15.0 | Apache-2.0 OR MIT |
| potential_utf | 0.1.5 | Unicode-3.0 |
| powerfmt | 0.2.0 | MIT OR Apache-2.0 |
| ppv-lite86 | 0.2.21 | MIT OR Apache-2.0 |
| precis-core | 0.1.11 | MIT OR Apache-2.0 |
| precis-profiles | 0.1.13 | MIT OR Apache-2.0 |
| precis-tools | 0.1.10 | MIT OR Apache-2.0 |
| prettyplease | 0.2.37 | MIT OR Apache-2.0 |
| proc-macro-error-attr2 | 2.0.0 | MIT OR Apache-2.0 |
| proc-macro-error2 | 2.0.1 | MIT OR Apache-2.0 |
| proc-macro2 | 1.0.106 | MIT OR Apache-2.0 |
| prost | 0.14.6 | Apache-2.0 |
| prost-derive | 0.14.6 | Apache-2.0 |
| quinn-udp | 0.5.16 | MIT OR Apache-2.0 |
| quote | 1.0.45 | MIT OR Apache-2.0 |
| r-efi | 5.3.0, 6.0.0 | MIT OR Apache-2.0 OR LGPL-2.1-or-later |
| rand | 0.8.8, 0.9.5, 0.10.2 | MIT OR Apache-2.0 |
| rand_chacha | 0.3.1, 0.9.0 | MIT OR Apache-2.0 |
| rand_core | 0.6.4, 0.9.5, 0.10.1 | MIT OR Apache-2.0 |
| rand_pcg | 0.10.2 | MIT OR Apache-2.0 |
| rcgen | 0.14.12 | MIT OR Apache-2.0 |
| redox_syscall | 0.5.18 | MIT |
| regex | 1.13.2 | MIT OR Apache-2.0 |
| regex-automata | 0.4.19 | MIT OR Apache-2.0 |
| regex-lite | 0.1.9 | MIT OR Apache-2.0 |
| regex-syntax | 0.8.12 | MIT OR Apache-2.0 |
| ring | 0.17.14 | Apache-2.0 AND ISC |
| rustc-demangle | 0.1.28 | MIT OR Apache-2.0 |
| rustc-hash | 1.1.0, 2.1.3 | Apache-2.0 OR MIT |
| rustc_version | 0.4.1 | MIT OR Apache-2.0 |
| rusticata-macros | 4.1.0 | MIT OR Apache-2.0 |
| rustix | 1.1.6 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| rustls-pki-types | 1.14.1 | MIT OR Apache-2.0 |
| rustls-webpki | 0.103.16 | ISC |
| rustversion | 1.0.22 | MIT OR Apache-2.0 |
| sans-io-time | 0.2.0 | MIT |
| scoped-tls | 1.0.1 | MIT OR Apache-2.0 |
| scopeguard | 1.2.0 | MIT OR Apache-2.0 |
| scroll | 0.12.0 | MIT |
| scroll_derive | 0.12.1 | MIT |
| sctp-proto | 0.10.8 | MIT OR Apache-2.0 |
| sec1 | 0.8.1 | Apache-2.0 OR MIT |
| semver | 1.0.28 | MIT OR Apache-2.0 |
| serde | 1.0.230 | MIT OR Apache-2.0 |
| serde_core | 1.0.230 | MIT OR Apache-2.0 |
| serde_derive | 1.0.230 | MIT OR Apache-2.0 |
| serde_json | 1.0.157 | MIT OR Apache-2.0 |
| serde_spanned | 1.1.3 | MIT OR Apache-2.0 |
| sha1 | 0.11.0 | MIT OR Apache-2.0 |
| sha2 | 0.11.3 | MIT OR Apache-2.0 |
| sha3 | 0.11.0 | MIT OR Apache-2.0 |
| shake | 0.1.0 | MIT OR Apache-2.0 |
| shaped-rustls | 0.23.4600 | Apache-2.0 OR ISC OR MIT |
| sharded-slab | 0.1.7 | MIT |
| shlex | 1.3.0 | MIT OR Apache-2.0 |
| signal-hook-registry | 1.4.8 | MIT OR Apache-2.0 |
| signature | 3.0.0 | Apache-2.0 OR MIT |
| simd-adler32 | 0.3.10 | MIT |
| siphasher | 1.0.4 | MIT OR Apache-2.0 |
| slab | 0.4.12 | MIT |
| smallvec | 1.15.2 | MIT OR Apache-2.0 |
| smawk | 0.3.3 | MIT |
| socket2 | 0.6.5 | MIT OR Apache-2.0 |
| spki | 0.8.0 | Apache-2.0 OR MIT |
| sponge-cursor | 0.1.0 | MIT OR Apache-2.0 |
| stable_deref_trait | 1.2.1 | MIT OR Apache-2.0 |
| static_assertions | 1.1.0 | MIT OR Apache-2.0 |
| str0m | 0.25.0 | MIT OR Apache-2.0 |
| str0m-aws-lc-rs | 0.7.0 | MIT OR Apache-2.0 |
| str0m-proto | 0.8.0 | MIT OR Apache-2.0 |
| strsim | 0.11.1 | MIT |
| stun | 0.17.3 | MIT OR Apache-2.0 |
| stun-proto | 2.0.5 | MIT OR Apache-2.0 |
| stun-types | 2.0.5 | MIT OR Apache-2.0 |
| subtle | 2.6.1 | BSD-3-Clause |
| syn | 2.0.117, 3.0.5 | MIT OR Apache-2.0 |
| synstructure | 0.13.2 | MIT |
| tempfile | 3.27.0 | MIT OR Apache-2.0 |
| textwrap | 0.16.4 | MIT |
| thiserror | 1.0.69, 2.0.21 | MIT OR Apache-2.0 |
| thiserror-impl | 1.0.69, 2.0.21 | MIT OR Apache-2.0 |
| thousands | 0.2.0 | MIT OR Apache-2.0 |
| thread_local | 1.1.10 | MIT OR Apache-2.0 |
| time | 0.3.47 | MIT OR Apache-2.0 |
| time-core | 0.1.8 | MIT OR Apache-2.0 |
| time-macros | 0.2.27 | MIT OR Apache-2.0 |
| tinystr | 0.8.3 | Unicode-3.0 |
| tinyvec | 1.12.0 | Zlib OR Apache-2.0 OR MIT |
| tinyvec_macros | 0.1.1 | MIT OR Apache-2.0 OR Zlib |
| tokio | 1.54.1 | MIT |
| tokio-macros | 2.7.0 | MIT |
| tokio-rustls | 0.26.4 | MIT OR Apache-2.0 |
| tokio-util | 0.7.19 | MIT |
| toml | 1.2.1+spec-1.1.0 | MIT OR Apache-2.0 |
| toml_datetime | 1.1.3+spec-1.1.0 | MIT OR Apache-2.0 |
| toml_parser | 1.1.5+spec-1.1.0 | MIT OR Apache-2.0 |
| toml_writer | 1.2.0+spec-1.1.0 | MIT OR Apache-2.0 |
| tracing | 0.1.44 | MIT |
| tracing-attributes | 0.1.31 | MIT |
| tracing-core | 0.1.36 | MIT |
| tracing-log | 0.2.0 | MIT |
| tracing-subscriber | 0.3.23 | MIT |
| turn | 0.17.3 | MIT OR Apache-2.0 |
| turn-client-proto | 0.8.0 | MIT OR Apache-2.0 |
| turn-types | 0.8.0 | MIT OR Apache-2.0 |
| typed-builder | 0.21.2 | MIT OR Apache-2.0 |
| typed-builder-macro | 0.21.2 | MIT OR Apache-2.0 |
| typenum | 1.20.0 | MIT OR Apache-2.0 |
| ucd-parse | 0.1.13 | MIT OR Apache-2.0 |
| unicode-ident | 1.0.24 | (MIT OR Apache-2.0) AND Unicode-3.0 |
| unicode-normalization | 0.1.26 | (MIT OR Apache-2.0) AND Unicode-3.0 |
| unicode-width | 0.2.3 | MIT OR Apache-2.0 |
| unicode-xid | 0.2.6 | MIT OR Apache-2.0 |
| uniffi | 0.32.2 | MPL-2.0 |
| uniffi_bindgen | 0.32.2 | MPL-2.0 |
| uniffi_core | 0.32.2 | MPL-2.0 |
| uniffi_internal_macros | 0.32.2 | MPL-2.0 |
| uniffi_macros | 0.32.2 | MPL-2.0 |
| uniffi_meta | 0.32.2 | MPL-2.0 |
| uniffi_pipeline | 0.32.2 | MPL-2.0 |
| uniffi_udl | 0.32.2 | MPL-2.0 |
| universal-hash | 0.5.1, 0.6.1 | MIT OR Apache-2.0 |
| untrusted | 0.7.1, 0.9.0 | ISC |
| url | 2.5.9 | MIT OR Apache-2.0 |
| utf8_iter | 1.0.4 | Apache-2.0 OR MIT |
| uuid | 1.29.3 | Apache-2.0 OR MIT |
| valuable | 0.1.1 | MIT |
| version_check | 0.9.5 | MIT OR Apache-2.0 |
| wasi | 0.11.1+wasi-snapshot-preview1 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| wasip2 | 1.0.3+wasi-0.2.9 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| wasip3 | 0.4.0+wasi-0.3.0-rc-2026-01-06 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| wasm-bindgen | 0.2.121 | MIT OR Apache-2.0 |
| wasm-bindgen-macro | 0.2.121 | MIT OR Apache-2.0 |
| wasm-bindgen-macro-support | 0.2.121 | MIT OR Apache-2.0 |
| wasm-bindgen-shared | 0.2.121 | MIT OR Apache-2.0 |
| wasm-encoder | 0.244.0 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| wasm-metadata | 0.244.0 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| wasmparser | 0.244.0 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| web-time | 1.1.0 | MIT OR Apache-2.0 |
| webpki-roots | 1.0.12 | CDLA-Permissive-2.0 |
| webrtc-util | 0.17.3 | MIT OR Apache-2.0 |
| weedle2 | 5.0.0 | MIT |
| winapi | 0.3.9 | MIT OR Apache-2.0 |
| winapi-i686-pc-windows-gnu | 0.4.0 | MIT OR Apache-2.0 |
| winapi-x86_64-pc-windows-gnu | 0.4.0 | MIT OR Apache-2.0 |
| windows-link | 0.2.1 | MIT OR Apache-2.0 |
| windows-result | 0.4.1 | MIT OR Apache-2.0 |
| windows-sys | 0.52.0, 0.61.2 | MIT OR Apache-2.0 |
| windows-targets | 0.52.6 | MIT OR Apache-2.0 |
| windows_aarch64_gnullvm | 0.52.6 | MIT OR Apache-2.0 |
| windows_aarch64_msvc | 0.52.6 | MIT OR Apache-2.0 |
| windows_i686_gnu | 0.52.6 | MIT OR Apache-2.0 |
| windows_i686_gnullvm | 0.52.6 | MIT OR Apache-2.0 |
| windows_i686_msvc | 0.52.6 | MIT OR Apache-2.0 |
| windows_x86_64_gnu | 0.52.6 | MIT OR Apache-2.0 |
| windows_x86_64_gnullvm | 0.52.6 | MIT OR Apache-2.0 |
| windows_x86_64_msvc | 0.52.6 | MIT OR Apache-2.0 |
| winnow | 1.0.5 | MIT |
| wit-bindgen | 0.51.0, 0.57.1 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| wit-bindgen-core | 0.51.0 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| wit-bindgen-rust | 0.51.0 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| wit-bindgen-rust-macro | 0.51.0 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| wit-component | 0.244.0 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| wit-parser | 0.244.0 | Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT |
| writeable | 0.6.3 | Unicode-3.0 |
| x25519-dalek | 2.0.1 | BSD-3-Clause |
| x509-cert | 0.3.0 | Apache-2.0 OR MIT |
| x509-parser | 0.18.1 | MIT OR Apache-2.0 |
| xray-bench | 0.12.0 | MPL-2.0 |
| xray-cli | 0.12.0 | MPL-2.0 |
| xray-config | 0.12.0 | MPL-2.0 |
| xray-core-rs | 0.12.0 | MPL-2.0 |
| xray-ffi | 0.12.0 | MPL-2.0 |
| xray-gotatun | 0.9.102 | MPL-2.0 AND BSD-3-Clause |
| xray-h2 | 0.4.2002 | MIT |
| xray-h3 | 0.0.800 | MIT |
| xray-h3-quinn | 0.0.1000 | MIT |
| xray-proxy | 0.12.0 | MPL-2.0 |
| xray-quinn | 0.11.1201 | MIT OR Apache-2.0 |
| xray-quinn-proto | 0.11.1901 | MIT OR Apache-2.0 |
| xray-routing | 0.12.0 | MPL-2.0 |
| xray-runtime | 0.12.0 | MPL-2.0 |
| xray-rust-fuzz | 0.0.0 | MPL-2.0 |
| xray-smoltcp | 0.14.3 | 0BSD |
| xray-transport | 0.12.0 | MPL-2.0 |
| xray-tun | 0.12.0 | MPL-2.0 |
| xray-utls | 0.12.0 | MPL-2.0 |
| xray-vless-encryption | 0.12.0 | MPL-2.0 |
| xray-wireguard | 0.12.0 | MPL-2.0 |
| yasna | 0.6.0 | MIT OR Apache-2.0 |
| yoke | 0.8.3 | Unicode-3.0 |
| yoke-derive | 0.8.2 | Unicode-3.0 |
| zerocopy | 0.8.48 | BSD-2-Clause OR Apache-2.0 OR MIT |
| zerocopy-derive | 0.8.48 | BSD-2-Clause OR Apache-2.0 OR MIT |
| zerofrom | 0.1.8 | Unicode-3.0 |
| zerofrom-derive | 0.1.7 | Unicode-3.0 |
| zeroize | 1.9.2 | Apache-2.0 OR MIT |
| zeroize_derive | 1.5.0 | Apache-2.0 OR MIT |
| zerotrie | 0.2.4 | Unicode-3.0 |
| zerovec | 0.11.6 | Unicode-3.0 |
| zerovec-derive | 0.11.3 | Unicode-3.0 |
| zlib-rs | 0.6.7 | Zlib |
| zmij | 1.0.21 | MIT |
| zstd | 0.14.5 | BSD-3-Clause |
| zstd-safe | 8.4.0 | BSD-3-Clause |
| zstd-sys | 2.2.0+zstd.1.6.0 | BSD-3-Clause |

<!-- notices:end -->

## What this means in practice

**The CLI is MIT**, as the apps are. Its releases up to 1.0.521 stay
GPL-3.0-or-later, and their source is public in `cli/` at their tags. The engine
runs as a separate program beside it, under its own licence.

**xray-rust is MPL-2.0**, which is file-level copyleft: modified MPL files must
be published. Its source is the repository linked above, at the pinned commit.

**Everything else is permissive** and needs only the attribution given above.

If you build a product on top of this repository, these obligations travel with
the components, not with Ghostlane's MIT licence. Read them before you ship.
