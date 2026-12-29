import Foundation
import NetworkExtension

/// What the extension and the app hand to iOS about traffic: the tun's routes
/// and names, and the profile's three flags. Compiled with the production
/// files by scripts/test-ios-tunnel-settings.sh, on a Mac.
@main
enum TunnelSettingsTests {
    static func check(_ condition: Bool, _ message: String, line: Int = #line) {
        if !condition {
            print("FAIL line \(line): \(message)")
            exit(1)
        }
    }

    static func main() {
        let settings = TunPlatform.tunnelSettings()
        let v4 = settings.ipv4Settings?.includedRoutes ?? []
        check(v4.count == 1 && v4[0].destinationAddress == "0.0.0.0" && v4[0].destinationSubnetMask == "0.0.0.0",
              "every IPv4 address is the tunnel's")
        check((settings.ipv4Settings?.excludedRoutes ?? []).isEmpty, "no IPv4 route is left out")
        let v6 = settings.ipv6Settings?.includedRoutes ?? []
        check(v6.count == 1 && v6[0].destinationAddress == "::" && v6[0].destinationNetworkPrefixLength == 0,
              "every IPv6 address is the tunnel's")
        check((settings.ipv6Settings?.excludedRoutes ?? []).isEmpty, "no IPv6 route is left out")
        check(settings.dnsSettings?.servers == TunPlatform.Tun.dnsThroughSocks, "the tunnel's own resolvers")
        check(settings.dnsSettings?.matchDomains == [""], "every name is asked through the tunnel")
        check(settings.mtu?.intValue == TunPlatform.Tun.mtu, "the tun's MTU")

        for killSwitch in [false, true] {
            let flags = ProfileFlags(killSwitch: killSwitch)
            check(flags.includeAllNetworks == killSwitch, "everything is included with the switch on")
            check(flags.excludeLocalNetworks, "the local network stays reachable")
            check(flags.enforceRoutes == !killSwitch, "the routes are held when not everything is included")

            let profile = NETunnelProviderProtocol()
            check(!ProfileFlags(killSwitch: killSwitch).isWritten(in: profile), "a new profile says none of it")
            flags.write(to: profile)
            check(profile.includeAllNetworks == flags.includeAllNetworks, "written: includeAllNetworks")
            check(profile.excludeLocalNetworks, "written: excludeLocalNetworks")
            check(profile.enforceRoutes == flags.enforceRoutes, "written: enforceRoutes")
            check(flags.isWritten(in: profile), "read back")
            check(!ProfileFlags(killSwitch: !killSwitch).isWritten(in: profile), "the other setting is another profile")
        }
        print("tunnel settings: ok")
    }
}
