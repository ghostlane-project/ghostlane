import Foundation

/// What hev-socks5-tunnel is told for one run, in its own YAML.
///
/// Foundation only, so scripts/test-ios-tun-arrangement.sh compiles it with its
/// test on any swift.org toolchain. The numbers are hev's own low-memory
/// profile for iOS (task stack 20480 + tcp buffer 4096) and the session count
/// Tun2SocksKit ships with, the library most iOS clients use to embed hev,
/// rather than the README's 1200: each live session holds a task stack, and
/// 768 of them is already more than a phone opens.
enum HevConfiguration {

    /// The addresses hev makes names up in: of the block the core makes its own
    /// up in (198.18.0.0/15, CoreDns.kt), which every other line has shown to
    /// enter the tunnel on a phone. Not Android's 100.64.0.0/10: a network's own
    /// addresses win over the tunnel's default route here, and where a hotspot
    /// gives out a carrier's, no site would open. The upper half, so that most
    /// of what an app kept from a line of the core names nothing in a room
    /// rather than another site.
    static let namesNetwork = "198.19.0.0"
    static let namesNetmask = "255.255.0.0"
    /// Names held at once; past it the one unused the longest is forgotten.
    static let namesHeld = 10000

    /// `mtu` must match the tun's: hev sizes its read buffer by it.
    /// No name or addresses: with a descriptor handed in, hev configures no
    /// interface, and the system already brought this one up. Its lwIP takes
    /// TCP and UDP for any destination, IPv4 or IPv6, and hands IPv6 to the
    /// engine as an IPv6 SOCKS address. No `tunnel.icmp`: with it hev would
    /// answer every ping itself, saying an address is up when nothing asked
    /// it; without it ICMP goes nowhere, so ping gets no answer. Logs
    /// go to stderr, which the provider points at engine.log before any
    /// engine starts.
    ///
    /// `namesAt` is the tun's resolver whose questions hev answers itself
    /// (`TunArrangement.hevAnswersNames`), nil when they are the engine's: an
    /// address of `namesNetwork` for A, which it hands to the engine as the
    /// name once something connects there, and no record of any other kind.
    static func yaml(socks: LoopbackSocks, mtu: Int, udp: String, namesAt resolver: String?) -> String {
        var lines = [
            "tunnel:",
            "  mtu: \(mtu)",
            "socks5:",
            "  port: \(socks.port)",
            "  address: 127.0.0.1",
            // 'udp' is SOCKS5 UDP ASSOCIATE (olcRTC); 'tcp' carries UDP in
            // hev's TCP lane, which the Rust core's password inbound takes
            // where it refuses an ASSOCIATE for 0.0.0.0:0
            // (TunArrangement.hevUdp).
            "  udp: '\(udp == "tcp" ? "tcp" : "udp")'",
        ]
        if let username = socks.username, !username.isEmpty {
            lines.append("  username: '\(quoted(username))'")
        }
        if let password = socks.password, !password.isEmpty {
            lines.append("  password: '\(quoted(password))'")
        }
        if let resolver {
            lines += [
                "mapdns:",
                "  address: \(resolver)",
                "  port: 53",
                "  network: \(namesNetwork)",
                "  netmask: \(namesNetmask)",
                "  cache-size: \(namesHeld)",
            ]
        }
        lines += [
            "misc:",
            "  task-stack-size: 24576",
            "  tcp-buffer-size: 4096",
            "  max-session-count: 768",
            "  connect-timeout: 5000",
            // TCP too: a connection with no bytes either way for a minute is
            // closed. hev's default is five minutes; a minute is what the
            // xhttp and olcRTC paths were measured with, and each session
            // kept holds a task stack here and buffers in the engine behind.
            // sing-box on its own tun had no such cut, so since 2026-11-13
            // Reality, Hysteria2 and WebTunnel have it too.
            // An app that keeps an idle connection open without keepalives (an SSH
            // session, a long poll) sees it closed after a minute and redials.
            "  read-write-timeout: 60000",
            // UDP sessions idle for half a minute are gone: the system's
            // resolver opens a new one per query, and at hev's default of a
            // minute a speed test's lookups alone kept 117 associations
            // alive in the engine behind (olcbox 1.0.428). Apps that keep
            // a UDP binding alive do so with keepalives well inside 30 s.
            // Paired with sing-box's `udp_timeout` of 30 s on its iOS SOCKS
            // inbound (SingBoxConfig.IOS_SOCKS_UDP_TIMEOUT): sing-box does not
            // notice hev closing an association and keeps it until its own
            // timeout, so the two clocks are the same.
            "  udp-read-write-timeout: 30000",
            "  log-file: stderr",
            "  log-level: warn",
        ]
        return lines.joined(separator: "\n") + "\n"
    }

    /// Single-quoted YAML escapes a quote by doubling it, and nothing else.
    private static func quoted(_ value: String) -> String {
        value.replacingOccurrences(of: "'", with: "''")
    }
}
