import NetworkExtension

/// What the VPN profile says about which traffic is the tunnel's, with the
/// kill switch on or off. The one place these three are decided; the app
/// writes them into the profile.
struct ProfileFlags: Equatable {
    /// Everything is the tunnel's, and nothing goes while it is down.
    let includeAllNetworks: Bool
    /// The network the phone stands on stays reachable, for printers and
    /// AirPlay.
    let excludeLocalNetworks: Bool
    /// Without `includeAllNetworks` the tunnel's routes are held all the same,
    /// so an app cannot go around them by naming the interface it wants. The
    /// system takes no notice of it when everything is included.
    let enforceRoutes: Bool

    init(killSwitch: Bool) {
        includeAllNetworks = killSwitch
        excludeLocalNetworks = true
        enforceRoutes = !killSwitch
    }

    func write(to profile: NEVPNProtocol) {
        profile.includeAllNetworks = includeAllNetworks
        profile.excludeLocalNetworks = excludeLocalNetworks
        profile.enforceRoutes = enforceRoutes
    }

    /// Whether the profile already says this.
    func isWritten(in profile: NEVPNProtocol) -> Bool {
        profile.includeAllNetworks == includeAllNetworks
            && profile.excludeLocalNetworks == excludeLocalNetworks
            && profile.enforceRoutes == enforceRoutes
    }
}
