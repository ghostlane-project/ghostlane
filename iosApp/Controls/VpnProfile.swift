import AppIntents
import NetworkExtension

enum VpnState: Sendable {
    case off, connecting, on

    init(_ status: NEVPNStatus?) {
        switch status {
        case .connected, .reasserting: self = .on
        case .connecting: self = .connecting
        default: self = .off
        }
    }
}

/// Said when there is nothing to switch: the app makes the VPN profile at its
/// first connect.
struct NoProfile: Error, CustomLocalizedStringResourceConvertible {
    var localizedStringResource: LocalizedStringResource { "Open Ghostlane and connect once first." }
}

/// The app's VPN profile, worked from here as the app works it
/// (`PacketTunnelController`). The extension starts from the files the last
/// start left, so nothing is passed to it.
enum VpnProfile {
    private static let providerBundleId = "org.proofkit.app.PacketTunnel"
    /// In the profile's `providerConfiguration`: when this switch last turned
    /// the VPN off. A running app reads it, so as not to take that stop for a
    /// tunnel that died and bring it back.
    private static let stoppedKey = "stoppedByControl"
    /// There too, beside on-demand: what the extension reads of it
    /// (`ProfileFlags`, which the app writes it by).
    private static let comesBackKey = "comesBack"

    static func load() async throws -> NETunnelProviderManager? {
        try await NETunnelProviderManager.loadAllFromPreferences().first {
            ($0.protocolConfiguration as? NETunnelProviderProtocol)?.providerBundleIdentifier == providerBundleId
        }
    }

    static func set(on: Bool) async throws {
        guard let manager = try await load() else {
            if on { throw NoProfile() }
            return
        }
        if on {
            try await start(manager)
        } else {
            await stop(manager)
        }
        // The system reads the value again when this returns: wait for the
        // status to move, a few seconds at most, so the switch does not jump back.
        for _ in 0..<20 where (VpnState(manager.connection.status) != .off) != on {
            try? await Task.sleep(nanoseconds: 250_000_000)
        }
    }

    private static func start(_ manager: NETunnelProviderManager) async throws {
        mark(manager, stopped: nil)
        // Another VPN may have taken this one's place.
        manager.isEnabled = true
        // 1.0.561 had the system hold the tunnel's routes, and nothing reached
        // the engine with that (`ProfileFlags`, which the app writes).
        if let proto = manager.protocolConfiguration as? NETunnelProviderProtocol, proto.enforceRoutes {
            proto.enforceRoutes = false
            manager.protocolConfiguration = proto
        }
        // The kill switch of the last start is still in the profile: a stop
        // lowers on-demand alone (the app's `apply(killSwitch:)` writes both).
        if (manager.protocolConfiguration as? NETunnelProviderProtocol)?.includeAllNetworks == true {
            manager.onDemandRules = [NEOnDemandRuleConnect()]
            manager.isOnDemandEnabled = true
            write(true, for: comesBackKey, to: manager)
        }
        try await manager.saveToPreferences()
        // A start from the object that was just saved fails as stale.
        try await manager.loadFromPreferences()
        try manager.connection.startVPNTunnel()
    }

    /// The app's own stop: on-demand off and saved first, or iOS brings the
    /// tunnel straight back. Twice at most, as there: a save from a stale
    /// object fails, and the load after it makes the next one good.
    private static func stop(_ manager: NETunnelProviderManager) async {
        for _ in 0..<2 {
            mark(manager, stopped: Date())
            write(false, for: comesBackKey, to: manager)
            manager.isOnDemandEnabled = false
            do {
                try await manager.saveToPreferences()
                try await manager.loadFromPreferences()
                break
            } catch {
                try? await manager.loadFromPreferences()
            }
        }
        manager.connection.stopVPNTunnel()
    }

    private static func mark(_ manager: NETunnelProviderManager, stopped: Date?) {
        write(stopped?.timeIntervalSince1970, for: stoppedKey, to: manager)
    }

    private static func write(_ value: Any?, for key: String, to manager: NETunnelProviderManager) {
        guard let proto = manager.protocolConfiguration as? NETunnelProviderProtocol else { return }
        var configuration = proto.providerConfiguration ?? [:]
        configuration[key] = value
        proto.providerConfiguration = configuration
        manager.protocolConfiguration = proto
    }
}
