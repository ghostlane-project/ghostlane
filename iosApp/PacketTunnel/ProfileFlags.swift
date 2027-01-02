import NetworkExtension

/// What the VPN profile says about which traffic is the tunnel's, with the
/// kill switch on or off. The one place these three are decided; the app
/// writes them into the profile.
struct ProfileFlags: Equatable {
    /// Everything is the tunnel's, and nothing goes while it is down.
    let includeAllNetworks: Bool
    /// With everything included, the network the phone stands on stays
    /// reachable, for printers and AirPlay.
    let excludeLocalNetworks: Bool
    /// Never. 1.0.561 had the system hold the tunnel's routes, and a live phone
    /// (iOS 27.2.1) was connected with no request reaching the engine. It is
    /// written all the same, so that a profile of that version is put right.
    let enforceRoutes: Bool

    init(killSwitch: Bool) {
        includeAllNetworks = killSwitch
        excludeLocalNetworks = killSwitch
        enforceRoutes = false
    }

    func write(to profile: NEVPNProtocol) {
        profile.includeAllNetworks = includeAllNetworks
        profile.excludeLocalNetworks = excludeLocalNetworks
        profile.enforceRoutes = enforceRoutes
    }

    /// In the profile's `providerConfiguration`: whether iOS brings the tunnel
    /// back by itself. That is the on-demand rule, which the extension cannot
    /// read: a Disconnect lowers the rule and leaves the flags above, and the
    /// VPN switched on in Settings then runs with them and without it. Written
    /// with the rule, here and by the Control Centre switch (`VpnProfile`).
    private static let comesBackKey = "comesBack"

    static func write(comesBack: Bool, to profile: NETunnelProviderProtocol) {
        var configuration = profile.providerConfiguration ?? [:]
        configuration[comesBackKey] = comesBack
        profile.providerConfiguration = configuration
    }

    static func comesBack(_ profile: NEVPNProtocol) -> Bool {
        (profile as? NETunnelProviderProtocol)?.providerConfiguration?[comesBackKey] as? Bool == true
    }

    /// Whether the profile already says this.
    func isWritten(in profile: NEVPNProtocol) -> Bool {
        profile.includeAllNetworks == includeAllNetworks
            && profile.excludeLocalNetworks == excludeLocalNetworks
            && profile.enforceRoutes == enforceRoutes
    }
}
