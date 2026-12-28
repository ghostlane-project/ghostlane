import Foundation

/// Fills in the resolvers "direct" traffic uses under Bypass Russia, and those
/// a relay line asks for the names on the way to its relay (`IosCore.start`).
///
/// The Kotlin builder cannot know them: the network's resolvers can only be read
/// before `setTunnelNetworkSettings`, from inside the extension, after the
/// config was written by another process. So the config carries placeholders
/// — TEST-NET-2, addresses nothing routes to — and this replaces them with the
/// first two resolvers `ResolverSnapshot` found, or Yandex DNS when it found
/// none; with one, both name it, and the core drops the repeat. The public
/// resolvers the core asks when these do not answer stand in the config as
/// written. A string substitution, not a JSON edit: a placeholder is quoted and
/// unique, `XrayConfigIosCoreTest` pins where it appears, and a parser
/// here would be a second implementation of the config's shape.
///
/// The values must match `RoutingDefaults` in the shared Kotlin
/// (`ServerNamesTest` holds them to it).
enum DirectResolver {
    static let placeholder = "198.51.100.53"
    static let secondPlaceholder = "198.51.100.55"
    static let fallback = "77.88.8.8"

    /// Who is asked for a name when the network's resolvers refuse, fail or
    /// keep silent, `fallback` first.
    static let publicResolvers = [
        fallback, "9.9.9.9", "1.1.1.1",
        "2a02:6b8::feed:0ff", "2620:fe::fe", "2606:4700:4700::1111",
    ]

    /// The core's own two ends of a tun (`CoreDns.CORES_OWN` in the shared
    /// Kotlin): it refuses either as a resolver, and core.json with it. A
    /// network names one when it is another VPN client of the same habit.
    static let coresOwn = ["198.18.0.1", "198.18.0.2"]

    /// The network's resolvers that can be asked: the IPv4 ones, then the
    /// global IPv6 ones. A link-local IPv6 is never offered, zoned or not: the
    /// Rust core refuses a zone in an address, and core.json with it, and
    /// without its zone a link-local address cannot be dialled.
    /// `ResolverSnapshot` renders servers as `host:port` and `[v6%zone]:port`.
    static func own(_ servers: [String]) -> [String] {
        var bare: [String] = []
        for server in servers {
            let host = host(of: server)
            let unzoned = host.split(separator: "%", maxSplits: 1).first.map(String.init) ?? host
            if !unzoned.isEmpty, !bare.contains(unzoned), !coresOwn.contains(unzoned) { bare.append(unzoned) }
        }
        return bare.filter { $0.contains(".") && !$0.contains(":") && !$0.hasPrefix("127.") }
            + bare.filter { $0.contains(":") && !isLinkLocal($0) && $0 != "::1" }
    }

    /// The one asked first: the network's own, else the fallback.
    static func pick(_ servers: [String]) -> String {
        own(servers).first ?? fallback
    }

    /// Everyone a name is asked of, in order: two of the network's own, then
    /// the public ones.
    static func all(_ servers: [String]) -> [String] {
        let own = Array(own(servers).prefix(2))
        return own + publicResolvers.filter { !own.contains($0) }
    }

    private static func isLinkLocal(_ host: String) -> Bool {
        host.lowercased().hasPrefix("fe80:")
    }

    static func substitute(in config: String, resolvers: [String]) -> String {
        guard config.contains("\"\(placeholder)\"") else { return config }
        let first = pick(resolvers)
        let second = own(resolvers).dropFirst().first ?? first
        return config
            .replacingOccurrences(of: "\"\(placeholder)\"", with: "\"\(first)\"")
            .replacingOccurrences(of: "\"\(secondPlaceholder)\"", with: "\"\(second)\"")
    }

    private static func host(of server: String) -> String {
        var value = server.trimmingCharacters(in: .whitespaces)
        if value.hasPrefix("[") {
            // [v6%zone]:port
            guard let close = value.firstIndex(of: "]") else { return "" }
            value = String(value[value.index(after: value.startIndex)..<close])
        } else if let colon = value.lastIndex(of: ":"), value.filter({ $0 == ":" }).count == 1 {
            // v4:port — a bare IPv6 has more than one colon and no port here.
            value = String(value[..<colon])
        }
        return value
    }
}
