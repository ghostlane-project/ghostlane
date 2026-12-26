import Foundation

/// Compiled with the production DirectResolver by scripts/test-ios-direct-resolver.sh.
/// No Cores framework, signing identity or device is needed; a swift.org toolchain
/// on Linux runs it as well as Xcode does.
@main
enum DirectResolverTests {
    static func check(_ condition: Bool, _ message: String, line: Int = #line) {
        if !condition {
            print("FAIL line \(line): \(message)")
            exit(1)
        }
    }

    static func main() {
        // pick: first IPv4, then IPv6 without a zone, then the fallback.
        check(DirectResolver.pick(["[fe80::1%en0]:53", "10.11.12.13:53", "10.11.12.14:53"]) == "10.11.12.13", "first IPv4")
        check(DirectResolver.pick(["[2001:db8::53]:53"]) == "2001:db8::53", "IPv6 without a zone")
        check(DirectResolver.pick(["[2001:db8::53%pdp_ip0]:53"]) == "2001:db8::53", "a global address needs no zone")
        check(DirectResolver.pick(["[fe80::1%en0]:53"]) == DirectResolver.fallback,
              "a zoned link-local resolver is not offered: the Rust core refuses a zone in dns.servers, and with it core.json")
        check(DirectResolver.pick(["[fe80::1%en0]:53", "[2001:db8::53]:53"]) == "2001:db8::53", "global IPv6 before link-local")
        check(DirectResolver.pick(["[fe80::1]:53"]) == DirectResolver.fallback, "link-local without a zone names no interface")
        check(DirectResolver.pick(["127.0.0.1:53"]) == DirectResolver.fallback, "loopback is the tunnel itself")
        check(DirectResolver.pick([]) == DirectResolver.fallback, "nothing offered")

        // own and all: IPv4 ones, then global IPv6 ones, two of them, and the
        // public ones behind them, none twice.
        check(DirectResolver.own(["[2001:db8::53]:53", "10.0.0.1:53", "[fe80::1%en0]:53", "10.0.0.1:53", "10.0.0.2:53"])
              == ["10.0.0.1", "10.0.0.2", "2001:db8::53"], "the network's own, IPv4 first")
        check(DirectResolver.all(["10.0.0.1:53", "10.0.0.2:53", "10.0.0.3:53"])
              == ["10.0.0.1", "10.0.0.2"] + DirectResolver.publicResolvers, "two of the network's own")
        check(DirectResolver.all(["9.9.9.9:53"]).filter { $0 == "9.9.9.9" }.count == 1, "a public one the network hands out is asked once")
        check(DirectResolver.all([]) == DirectResolver.publicResolvers, "the public ones alone")
        check(DirectResolver.own(["198.18.0.2:53", "10.0.0.1:53"]) == ["10.0.0.1"], "an address the core keeps for itself is no resolver")
        check(DirectResolver.pick(["198.18.0.1:53"]) == DirectResolver.fallback, "nor the only one")
        check(DirectResolver.publicResolvers.first == DirectResolver.fallback, "the fallback is the first of them")

        // substitute: only the placeholders, only quoted, every occurrence.
        let config = #"{"dns":{"servers":[{"tag":"dns-direct","address":"198.51.100.53","port":53}]},"outbounds":[{"tag":"dns-out","# +
            #""settings":{"rewriteAddress":"198.51.100.53","rewriteFallbacks":["198.51.100.55","77.88.8.8"]}}]}"#
        let patched = DirectResolver.substitute(in: config, resolvers: ["10.0.0.1:53"])
        check(patched.contains(#""address":"10.0.0.1""#), "placeholder replaced")
        check(patched.contains(#""rewriteAddress":"10.0.0.1","rewriteFallbacks":["10.0.0.1","77.88.8.8"]"#), "one resolver stands in both places")
        check(!patched.contains("198.51.100."), "no placeholder is left")
        let two = DirectResolver.substitute(in: config, resolvers: ["10.0.0.1:53", "10.0.0.2:53"])
        check(two.contains(#""rewriteAddress":"10.0.0.1","rewriteFallbacks":["10.0.0.2","77.88.8.8"]"#), "the second resolver behind the first")
        check(DirectResolver.substitute(in: config, resolvers: []).contains(#""address":"77.88.8.8""#), "fallback when nothing offered")
        let global = #"{"log":{"level":"warn"}}"#
        check(DirectResolver.substitute(in: global, resolvers: ["10.0.0.1:53"]) == global, "a config without the placeholder is untouched")

        print("ok")
    }
}
