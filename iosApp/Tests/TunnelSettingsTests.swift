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
        let settings = TunPlatform.tunnelSettings(dns: TunPlatform.Tun.resolvers(hevAnswers: false))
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
        // Where hev answers names itself: the one resolver it answers at, and
        // no second that would go past it.
        let room = TunPlatform.tunnelSettings(dns: TunPlatform.Tun.resolvers(hevAnswers: true))
        check(room.dnsSettings?.servers == [TunPlatform.Tun.dnsThroughSocks[0]], "a room: the resolver hev answers at, alone")
        check(room.dnsSettings?.matchDomains == [""], "a room: every name is asked through the tunnel")
        check(settings.mtu?.intValue == TunPlatform.Tun.mtu, "the tun's MTU")

        for killSwitch in [false, true] {
            let flags = ProfileFlags(killSwitch: killSwitch)
            check(flags.includeAllNetworks == killSwitch, "everything is included with the switch on")
            check(flags.excludeLocalNetworks == killSwitch, "the local network stays reachable with everything included")
            check(!flags.enforceRoutes, "the routes are not held: with that nothing reached the engine on a live phone")

            // A profile of 1.0.561, which had them held.
            let profile = NETunnelProviderProtocol()
            flags.write(to: profile)
            profile.enforceRoutes = true
            check(!flags.isWritten(in: profile), "a profile with the routes held is written anew")
            flags.write(to: profile)
            check(profile.includeAllNetworks == flags.includeAllNetworks, "written: includeAllNetworks")
            check(profile.excludeLocalNetworks == flags.excludeLocalNetworks, "written: excludeLocalNetworks")
            check(!profile.enforceRoutes, "written: enforceRoutes")
            check(flags.isWritten(in: profile), "read back")
            check(!ProfileFlags(killSwitch: !killSwitch).isWritten(in: profile), "the other setting is another profile")
        }
        // Whether iOS brings the tunnel back, which the extension cannot ask
        // the system: written beside what else the profile holds.
        let profile = NETunnelProviderProtocol()
        check(!ProfileFlags.comesBack(profile), "a profile that says nothing of it")
        profile.providerConfiguration = ["stoppedByControl": 7.0]
        ProfileFlags.write(comesBack: true, to: profile)
        check(ProfileFlags.comesBack(profile), "with the rule")
        check(profile.providerConfiguration?["stoppedByControl"] as? Double == 7, "the rest of it stays")
        ProfileFlags.write(comesBack: false, to: profile)
        check(!ProfileFlags.comesBack(profile), "after a Disconnect, which lowers the rule")

        // A file with keys: out of the backups, and still so after it is
        // written again, which leaves a new file under the old name.
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try! FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let file = folder.appendingPathComponent("core.json")
        for text in ["one", "two"] {
            try! SecretFile.write(Data(text.utf8), to: file)
            let read = URL(fileURLWithPath: file.path)
            check((try? read.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup) == true,
                  "out of the backups after writing \(text)")
            check((try? String(contentsOf: read, encoding: .utf8)) == text, "written")
        }
        print("tunnel settings: ok")
    }
}
