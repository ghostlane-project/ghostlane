# shellcheck shell=bash
# The one pin of ghostlane-core, the Rust library the iPhone's packet tunnel
# extension links (xray-rust's xray-ffi and the olcRTC client's olc-ffi, one
# runtime, one allocator, one byte budget). Sourced by
# build-ghostlane-core-ios.sh. Moving the core is a change of this one line
# (the UniFFI Swift is generated from the library at each build).
#
# Now: ghostlane-project/xray-rust ffdce4d4 (the head merged into the fork's ghostlane by #51): 20fd7169 +
# new routing rules while a session runs, for the connections that are open too (ABI 1.24:
# xray_core_close_rerouted_connections beside xray_core_replace_routing_policy_json; the engine's
# command `rules`), and the round trip beside the whole time of what a balancer's member answered
# (`roundTripMs`). The app calls the new function: with an earlier core the iPhone's app does not
# link, and on a computer every change of a service opens the connection anew. The rooms' engine is
# the same, olcrtc 24c96ad3 (v0.23.0). iOS closure: changed (xray-config, xray-core-rs, xray-ffi;
# the rooms' crates in their tests alone), the library is 179264 bytes larger (273949312; Core
# build 53278794360): over the 131072 of one move, raised for this one by name
# (IOS_SIZE_MAX_GROWTH=196608).
# Before it: ghostlane-project/xray-rust 20fd7169 (#49 and #50 merged into the fork's ghostlane): 201d5584 +
# groups of servers (a balancer with `members`: chosen, fastest, first that answers, by site, in turn),
# rules by program on Linux, macOS and Android, the rule sets of a Clash list made into one geodata
# file (ghostlane-sets), and what the app steers and shows a session with (ABI 1.23:
# xray_core_check_balancer, xray_core_close_balancer_connections, xray_core_set_program_callback,
# xray_sets_convert; the engine's commands on stdin). A room signs in over one or two connections;
# TUIC's windows grow with the distance; a running download over QUIC is acknowledged every tenth
# packet; a download with a socket of its own gives way after 64 KiB. The app calls the new functions:
# with an earlier core the iPhone's app does not link, and no list goes by its rules. The rooms'
# engine is the same, olcrtc 24c96ad3 (v0.23.0).
# iOS closure: changed (new: ghostlane-sets; nearly every crate of ours), the library is
# 4782496 bytes larger (273770048; Core build 53171054159): over the 131072 of one move, raised
# for this one by name (IOS_SIZE_MAX_GROWTH=5242880).
# Before it: ghostlane-project/xray-rust 201d5584 (#46 merged into the fork's ghostlane): ee940f58 +
# the clients of TUIC, AnyTLS, WireGuard, AmneziaWG (to 3.1) and MASQUE; Yandex Telemost's
# rooms (olc-telemost); VPN mode's tunnel served by the core itself (ghostlane-tunnel, ABI 1.22:
# xray_core_serve_tunnel, xray_core_tunnel_traffic), where hev stays for a phone's rooms and for
# the external module; and less work for every byte (an upload is encrypted where it lies, small
# answers leave at once, large lists are read sooner). The app calls the new functions: with an
# earlier core its VPN mode does not work. The rooms' engine is olcrtc 24c96ad3 (v0.23.0).
# iOS closure: changed (new: ghostlane-aead, ghostlane-tunnel, olc-telemost; nearly every crate
# of ours), the library is 3307544 bytes larger (268987552; Core build 53075504701): over the
# 131072 of one move, raised for this one by name (IOS_SIZE_MAX_GROWTH=3407872).
# Before it: ghostlane-project/xray-rust ee940f58 (#43 and #44 merged into the fork's ghostlane):
# 4974eff0 + inside a tunnel an address the tunnel made up is no answer about the meeting
# service's own names (#43); in a VK Teams call a guest who leaves gives its camera's place
# back, so a server hears whoever comes after; and the ordinary log of a room names the first
# connections of a session, not every one (#44). The app calls the core as before, and the
# engine is olcrtc 381cd516, whose servers give a leaving guest's place back too. iOS closure:
# changed (olc-client, olc-myteam, olc-net, olc-vkcalls), the library is 211544 bytes
# larger (265680008; Core build 52815515241), over the step's limit, raised for this one
# move (IOS_SIZE_MAX_GROWTH=262144): 207680 of them came with #44 (it was 265472328 at 8fc61730).
# Before it: ghostlane-project/xray-rust 4974eff0 (the head merged into the fork's ghostlane by #42):
# 134a802b + a room session runs under keys of its own from the server's answer on, and with
# the server's public key named no other server is taken; and a relay of the meeting service
# that falls silent right after the channel opened is left out of the next join. The app calls
# setServerKey and setRoomServerKey, so it does not build against an earlier core. The rooms'
# engine is olcrtc 6af6e95e, whose servers prove themselves. iOS closure: changed (olc-client,
# olc-ffi, olc-jitsi, olc-muxconn, olc-wire), the library is 269032 bytes larger (265468464;
# Core build 52659384843): over the 131072 of one move, raised for this one by name
# (IOS_SIZE_MAX_GROWTH=294912).
# Before it: ghostlane-project/xray-rust 134a802b (the head merged into the fork's ghostlane by #41):
# b1781527 + in a room a question for a name goes past the room only when a rule sends that
# very name direct; while the room was joining again, one no rule names could be asked of a
# resolver on the direct list. The rooms' engine is the same. iOS closure: changed (olc-client;
# a formatted line in xray-config), the library is 128 bytes smaller (265199432; Core build
# 52427808129).
# Before it: ghostlane-project/xray-rust b1781527 (merged into the fork's ghostlane by #40, whose one
# later commit formats a line): ef9a5807 + a Bitrix24 conference's guest is kept in a file and
# comes back as the same guest (#39), and a Hysteria 2 line can run through a TURN relay, with
# its own resolvers for the names on the way (#40). The rooms' engine is olcrtc a2131d94
# (v0.21.0 and the same kept guest in its client and its gate). iOS closure: changed
# (ghostlane-core, olc-bitrix24, olc-client, olc-dion, olc-ffi, olc-net, xray-config,
# xray-core-rs, xray-ffi, xray-transport), the library is 1958128 bytes larger (265199560; Core
# build 52344309401): over the 131072 of one move, raised for this one by name
# (IOS_SIZE_MAX_GROWTH=2097152). Linked and stripped it is 316048 bytes larger on arm64 Android.
# Before it: ghostlane-project/xray-rust ef9a5807 (the head merged into the fork's ghostlane by #37):
# 5807988b + the original project's main of 2026-12-26 to its end (#36): the VLESS encryption
# ticket runs out on the wall clock too, Vision follows the inner TLS records across writes, a
# burst of names waits for a place in place of failing; and three changes still open there (#37):
# Hysteria 2 sends the application's first bytes with the request, QUIC merges what waits
# behind a lost packet in blocks of 64 KiB, uploads share a memory budget on phones. The
# rooms' engine is the same. iOS closure: changed (quinn, quinn-proto, xray-core-rs, xray-ffi,
# xray-proxy, xray-transport, xray-utls, xray-vless-encryption), the library is 137928 bytes
# larger (263241432; Core build 52242118662): over the 131072 of one move, raised for this one
# by name (IOS_SIZE_MAX_GROWTH=163840).
# Before it: ghostlane-project/xray-rust 5807988b (the head merged into the fork's ghostlane by #34):
# d402ec12 + the original project's 0.12.0 and its main of 2026-12-26 (#29); the desktop
# engine follows the computer to another network (#30); a DION join lost as its media comes
# up is heard (#31); on Windows a connection another program takes over goes out through
# that program, and a UDP carrier outlives its server's restart (#32); rooms send and read
# every packet of a frame alone, keep the line's queue short and have the whole window under
# way, and a lost packet costs its frame alone (#33); a VMess transfer goes on past 65,536
# records, a site list of 1.8 million names loads, and 32-bit ARM builds again (#34). The
# rooms' engine is olcrtc f48fbe08 (v0.21.0 and its live checks). iOS closure: changed (every
# crate of the workspace and most libraries under it), the library is 6143024 bytes larger
# (263103504; Core build 52166947435): over the 131072 of one move, raised for this one by
# name (IOS_SIZE_MAX_GROWTH=6291456). Linked and stripped it is 1122448 bytes larger on arm64
# Android.
# Before it: ghostlane-project/xray-rust d402ec12 (the fork's ghostlane):
# 1764d66e + a name asked beside the tunnel gets an answer from a DNS server that works:
# the network's own is asked first and its word stands, the others at once when it refuses,
# fails or cannot be reached, and beside it while it is late (#27). iOS closure: changed
# (olc-net, xray-config, xray-core-rs), the library is 353648 bytes larger (256960480;
# Core build 51925744685): over the 131072 of one move, raised for this one by name
# (IOS_SIZE_MAX_GROWTH=393216).
# Before it: ghostlane-project/xray-rust 1764d66e (the fork's ghostlane): cb3d77b4 + names are
# asked of a DNS server that works: in a room every operator at once and then the one that
# answered, outside the tunnel the others when the network's own refuses or says nothing
# for 400 ms (#25). iOS closure: changed (olc-client, olc-net), the library is 1725472
# bytes larger (256606832; Core build 51859298851): over the 131072 of one move, raised for
# this one by name (IOS_SIZE_MAX_GROWTH=1769472). Linked and stripped it is 283936 bytes on
# arm64 Android and 313296 on macOS arm64: by symbol sizes, the task sets that ask several
# servers at once.
# Before it: ghostlane-project/xray-rust cb3d77b4 (the fork's ghostlane): d2fb71b8 + a Bitrix24
# guest page whose address is silent for a second is asked at another address beside it,
# three at once at most, so a room starts in seconds where one of the service's
# addresses does not answer (#24). iOS closure: changed (olc-bitrix24), the library is
# 24400 bytes larger (254881360; Core build 51743323978), within the step's limit.
# Before it: ghostlane-project/xray-rust d2fb71b8 (the fork's ghostlane): eaf5b844 + serde
# 1.0.230 and pin-project-lite 0.2.19 (#22, else tests only), and the Bitrix24 carrier for
# the Rust client (crates olc-bitrix24 and olc-lkdata, the second taken out of
# olc-salutejazz; wired into olc-client, olc-ffi and ghostlane-engine; #23). iOS closure:
# changed (both crates join it), the library is 5170200 bytes larger (254856960; Core build
# 51656673430), over the step's limit, raised for this one move
# (IOS_SIZE_MAX_GROWTH=5242880): a whole carrier crate.
# Before it: ghostlane-project/xray-rust eaf5b844 (the fork's ghostlane): cd74689d + a geosite
# list held at the length of its names, in a table of five bytes a slot, and read from
# its file record by record: about a third of the memory it took. A geosite entry may
# hold 400,000 names and a configuration 500,000 name matchers, twice what they were
# (#21). iOS closure: changed, the library is 52744 bytes larger (249686760; Core build
# 51336802853, made at c6f56150, the same tree), within the step's limit.
# Before it: ghostlane-project/xray-rust cd74689d (the fork's ghostlane): 2d366bb8 + a
# Hysteria2 connection opens up to 1024 TCP streams and 128 UDP sessions, not 64 and
# 32, so an app's new connection is no longer refused while others hold some sixty open
# (#20). iOS closure: changed, the library is 16 bytes larger (249634016; Core build
# 51288077221), within the step's limit.
# Before it: ghostlane-project/xray-rust 2d366bb8 (the fork's ghostlane): 27b8b516 + the
# XHTTP packet-up pipe's 64-bit counter taken from ghostlane-atomic64, so the engine
# builds for 32-bit MIPS routers again, and the check for it on every pull request
# (#19). iOS closure: changed (one import), the library is the same size (249634000;
# Core build 50984096928, made at 5c7f5521, the same tree).
# Before it: ghostlane-project/xray-rust 27b8b516 (the fork's ghostlane): 1ee82833 + first
# bytes that begin no known protocol are decided at once, so an app that sends a few
# bytes and waits for the answer no longer waits 250 ms (#17); an XHTTP download on a
# memory-constrained device opens at 512 KiB and grows its own window while its reader
# keeps up, all such growth within one loan of 3.75 MB, and a desktop returns stream
# credit every 4 KiB, so no client writes an XHTTP window (#18). iOS closure: changed,
# the library is 18656 bytes larger (249634000; Core build 50931663961, made at
# bc5c47f7, the same tree), within the step's limit.
# Before it: ghostlane-project/xray-rust 1ee82833 (the fork's ghostlane): 497c6c8e + an XHTTP
# packet-up POST interval counted from the previous POST's start (#14); a packet-up
# uplink's pipe sized from the process's byte budget on memory-constrained devices, so
# no client writes a cap on an upload POST (#12); a received QUIC datagram dated when
# its read returns, so after a download an upload on the same Hysteria2 connection over
# a very short path no longer stays slow for seconds (#16); the allocation test's shared
# counters (#13, tests only). iOS closure: changed (the same 424 members, other
# sources), the library is 5680 bytes larger (249615344; Core build 50866425297),
# within the step's limit.
# Before it: ghostlane-project/xray-rust 497c6c8e (the fork's ghostlane): ae393c23 + the log
# writer no longer wakes ten times a second when idle; a host with one CPU runs one
# runtime worker; on 64-bit musl Linux the allocator is mimalloc (large writes no
# longer map and unmap memory each time), its arenas committed on demand; AWS-LC's
# start no longer runs the jitter entropy collector (xray-rust#8); a relay read takes
# everything the stream has ready, so a download is written on in large pieces, and a
# download tells its end before it gives its buffer up (#9); GHOSTLANE_RUNTIME_PROFILE
# selects the phone's runtime shape on any host (#10); an XHTTP packet-up uplink keeps
# its bytes in chunks of one size (16 KiB) whatever the size of the writes (#11).
# New crates: mimalloc 0.1.52 and libmimalloc-sys 0.1.49 (MIT; musl Linux only).
# iOS closure: changed (the same 424 members, other sources), the library is 6736
# bytes smaller (249609664; Core build 50795271671), within the step's limit.
# Before it: ghostlane-project/xray-rust ae393c23 (the fork's ghostlane): a166ef9f + the
# routing rule `process` and the SOCKS inbound's `userCarriesSource` (Windows finds a
# flow's program from the system's tables; elsewhere a process rule never matches;
# xray-rust#7) and, before it, ordered direct, proxy and block rules for the room
# client under olc/ (xray-rust#3; the app does not use them yet). iOS closure:
# changed (the same 424 members, other sources), the library is 167136 bytes larger
# (249616400; Core build 50630008970), over the step's limit, raised for this one
# move (IOS_SIZE_MAX_GROWTH=180224): the process lookup and the room client's rules.
# Before it: ghostlane-project/xray-rust a166ef9f (the fork's ghostlane): e3414085 + a batch
# of library releases (rustls 0.23.46, quinn 0.11.12 with quinn-proto 0.11.19, the
# receive-window patch kept, zstd 0.14.5 with its bundled zstd 1.6.0, heapless 0.9.4,
# serde_json 1.0.157; the signature schemes a shaped hello offers are unchanged) and
# the room client's added checks of a peer, a stream reset and a record before it
# acts on them, with smaller length limits (nothing changes on the wire). iOS
# closure: changed (the same 424 members, other sources), the library is 229352
# bytes larger (249449264; Core build 50589288207), over the step's limit, raised
# for this one move (IOS_SIZE_MAX_GROWTH=262144): the libraries moved together.
# Before it: ghostlane-project/xray-rust e3414085 (p6/integ-1217): a8fddb43 + the
# mobile runtime (olc-ffi) takes `vkteams`, the name a platform line gives VK
# Teams; 1.0.531's phones refused such a line with "unsupported provider:
# \"vkteams\"" (olc-client and ghostlane-engine had the alias, olc-ffi's list did
# not). iOS closure: changed (olc-ffi only), the library is 352 bytes larger
# (249219912; Core build 50294658055).
# Before it: ghostlane-project/xray-rust a8fddb43 (p6/integ-1217, the fork's ghostlane):
# 3c1e17bc + the VK Teams carrier for the Rust client (crate olc-myteam, wired
# into olc-client, olc-ffi and ghostlane-engine; `myteam` and `vkteams` are one
# carrier, vp8channel; xray-rust#1 by alexqem), the geodata directory resolved
# before the beneath check (Windows roots, ghostlane#324), and the first lost DNS
# lookups of a stream in the ordinary log (ghostlane#314). iOS closure: changed
# (olc-myteam joins it, 424 members), the library is 6409304 bytes larger
# (249219560; Core build 50191317506), over the step's limit, raised for this
# one move (IOS_SIZE_MAX_GROWTH=6553600): a whole carrier crate.
# Before it: ghostlane-project/xray-rust 3c1e17bc (p6/integ): 2443c3ad + the resolver
# no longer spends an attempt on a silent server while the ring holds one not
# yet asked (issue 316: with the network's two servers silent a room could not
# start from cold on a cellular network). iOS closure: changed (olc-net only),
# the library is 72 bytes larger (242810256; Core build 48910497231).
# Before it: ghostlane-project/xray-rust 2443c3ad (p6/integ): b51b37cb + the Kontur Talk
# carrier for the Rust client (crate olc-ktalk, wired into olc-client and
# olc-ffi); the relay window moved into olc-relaywin and sized per leg for every
# Jitsi session; Talk frames numbered; OLC_PIN at the engine's tag v0.17.0
# (00189eff); the interop seam's provider_base, a loopback-only test seam; DION
# and MTS Link sessions closed before they say they ended. iOS closure: changed
# (olc-ktalk and olc-relaywin join it, 423 members), the library is 967480 bytes
# larger (242810184; Core build 47290139725), over the step's limit, raised for
# this one move (IOS_SIZE_MAX_GROWTH=983040): a whole carrier crate.
# Before it: ghostlane-project/xray-rust b51b37cb (p6/integ): 6d3dff14 +
# the DION fake's run that expects a failing cell (the call without a heartbeat)
# writes no report, so the gate's directory holds the report of S0-S5 alone (at
# 6d3dff14 the release gate's fakes leg counted "19 cells, 1 failed" with every
# test green), and comments and rustfmt only in the crates: the doc links of
# olc-dion and of the HTTPUpgrade fix that upstream's documentation build
# refused. iOS closure: changed (olc-dion and xray-transport, comments and test
# code), the library is the same size (241842704; Core build 46841243391).
# Before it: ghostlane-project/xray-rust 6d3dff14 (p6/integ, merge of the DION topic): cc44f50f +
# the DION carrier for the Rust client (crate olc-dion, wired into olc-client and
# olc-ffi). iOS closure: changed (olc-dion joins it, 421 members), the library is
# 6016728 bytes larger (241842704), over the step's limit, raised for this one move
# (IOS_SIZE_MAX_GROWTH=6291456): a whole carrier crate.
# Before it: ghostlane-project/xray-rust cc44f50f (p6/integ, pin move PM9): 6e80b035 +
# an HTTPUpgrade upgrade a server refuses is tried once more without the
# Sec-WebSocket-Key header (xray-transport httpupgrade_key_fallback.rs). The
# core sends the key as current Xray does, and a sing-box server answers such
# a request with 404, so every HTTPUpgrade line to a sing-box server failed. A
# refusal is the server's own no (a 4xx other than 429, or a close before any
# answer); the server is remembered for ten minutes (64 entries, forgotten on
# a network change). iOS closure: changed (xray-transport, xray-core-rs), the
# library is 133624 bytes larger (235825976; Core build 46298981242), 2552
# over the step's limit, raised for this one move (IOS_SIZE_MAX_GROWTH=135000):
# a second dial path and its memory, and no crate joined the closure (420
# members before and after).
# Before it: 6e80b035 (p6/integ, pin move PM8): 7ae7653c +
# the olcRTC client keeps at most 40 messages unechoed towards a Jitsi bridge
# (olc-jitsi relaywin.rs). The bridge queues 50 messages per endpoint and drops
# the oldest without a log; after one lost packet everything behind the gap
# reaches that queue at once, and the client had 70 to 90 on the way in a
# 512 KiB window, so a large upload stalled for good on a lossy link. Lab: 97
# pushes, none lost; live rooms 8 of 8 cells (fork run 46277377938). iOS
# closure: changed (olc-jitsi), the library is 8816 bytes larger (235692352;
# Core build 46281532170).
# Before it: 7ae7653c (p6/integ, pin move PM7): ce5bf7d3 +
# the olcRTC client nominates one ICE pair at a time (is-0.12.0 patch 3). With
# two pairs nominated, direct and through TURN, VK Calls' ice-lite SFU sent a
# room's media over each in turn: a third of it arrived and a room pulled
# 2.4 Mbit/s where the Go client pulled 19.9; with the patch, 16.2 (live A/B,
# fork runs 46243578188 and 46245972542). With it: RTCP on VK Calls as pion
# sends it (plain receiver reports, transport-wide feedback every 100 ms that
# names every number, no NACKs), a task of its own reading the UDP socket, and
# receive statistics that are off unless OLC_RX_STATS=1. iOS closure: changed
# (is, str0m, olc-rtc, olc-vkcalls), the library is 676752 bytes larger
# (235683536): over the 131072 of one move, raised for this one by name
# (IOS_SIZE_MAX_GROWTH=720896). By the symbol sizes of a Linux build the
# statistics are tens of KB of it; the rest is the str0m patches 7 to 11 and
# the VK Calls report code (an estimate, not measured on the iOS archive).
# Before it: ce5bf7d3 (p6/integ, pin move PM6): eda98ba3 +
# GotaTun's router patch carries its own 64-bit atomics alias (it named the
# workspace's crate by path, which the upstream replay's go-oracles step, a tree
# without the workspace, could not find). iOS closure: changed (vendor/gotatun),
# the library is 638944 bytes smaller (235006784), and all of that is the
# compiler's: the first one built by Xcode 27.2 (scripts/xcode-pin.sh), and
# eda98ba3 built by the same Xcode is 235006784 bytes too (Core build 46227750806).
# Before it: eda98ba3 (p6/integ, pin move PM5): 25f8b377 +
# 64-bit atomics from one alias crate (ghostlane-atomic64: std's everywhere but
# 32-bit MIPS) and the router build (mipsel and aarch64 musl, router-build.sh),
# and the gate's live Rust test for Jitsi, MTS Link and VK Calls. iOS closure:
# changed, the library is 2960 bytes larger (235645728).
# Before it: 25f8b377 (p6/integ, pin move PM4): 6d41fcc2 +
# VLESS over HTTP/2 (`type=http`, F11), run as XHTTP stream-one and proven against a
# sing-box server over TLS and REALITY. iOS closure: changed, the library is 48392
# bytes larger (235642768).
# Before it: 6d41fcc2 (p6/integ, pin move PM3): 8b8abe9e +
# the engine on Windows (F9a: the net layer and socket handles by platform; F9b: rooms
# build and run there, the escape binds by IP_UNICAST_IF; F9c: gotatun for Windows) and
# the engine bound to an interface in a namespace, rooms through TURN (F10). iOS closure:
# changed, the library is 107752 bytes larger (235594376).
# Before it: 8b8abe9e (p6/integ, pin move PM2b): add3245c +
# the AWS-LC entropy wait on kernels without getrandom (F13); Android 6 and 7
# (API 23 and 24) now write their REALITY and shaped TLS hellos. iOS closure:
# the same, the library is 8 bytes smaller.
# Before it: add3245c (p6/integ, pin move PM2): a46c8ed0 +
# the engine's front, a core before the room in one process (F4c), and bound
# sockets on macOS (F5); the iPhone's closure is the same.
# Before that: a46c8ed0 (p6/integ, pin move PM1): fac14597 +
# the runtime and the counting allocator shared by one process (F2), two core
# handles in one process (F3), ghostlane-engine with rooms, one-shots and the
# Linux interface binding (F4a, F4b, F4h), allowInsecure only when the link sets
# it (F8), the first payload never claimed written while held, which stalled
# gRPC and XHTTP over h2 until the stream ended (FG), `ext:` lists (F7), the
# musl fixes, url 2.5.9 (RUSTSEC-2026-0592) and the testing partners in the
# README.
# Before it: fac14597 (ghostlane): a8e95224 + a REALITY hello nobody answers in
# 4 s is retried once with the short hello (issue 166) + the olcRTC client joins
# Jitsi rooms over WebSocket and BOSH (issue 182) + the README.
# Before that: fa91beb6
# (step B + olc-ffi installing the signalling's TLS) + offers numbering their
# lines 0, 1, 2 (1.0.475: MTS Link refused "can't parse mid 7GO") + a peer's
# end logged at info + ghostlane-core's `boring` feature (1.0.476: VK Calls'
# SFU refused str0m's own DTLS hello with handshake_failure) + the VK, MTS and DTLS diagnostics at info (1.0.477: VK's hello unanswered; 1.0.478: no data channel opened, audio only; 1.0.479: none still) + sctp-proto vendored, reading the INIT ACK's Unrecognized Parameter VK's SFU sends (the channels open) + a VK signalling socket silent for 30 s is ended and the call rejoined; the debugging diagnostics back at debug (store build).
GHOSTLANE_CORE_REPO="${GHOSTLANE_CORE_REPO:-ghostlane-project/xray-rust}"
GHOSTLANE_CORE_COMMIT=ffdce4d4727051c3399d0304047bd7659bfe93a0
GHOSTLANE_CORE_TOOLCHAIN="${GHOSTLANE_CORE_TOOLCHAIN:-1.96.0}"
