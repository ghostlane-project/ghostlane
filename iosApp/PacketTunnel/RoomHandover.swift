import Foundation

/// When a running room is moved to the network the phone is on now.
///
/// A room's media path belongs to the interface it was opened on. The engine
/// notices that the path is gone by the session's own liveness, 15 to 25
/// seconds in which the tunnel is up and carries nothing; the system says at
/// once that the phone routes through another interface.
///
/// Foundation only, so scripts/test-ios-room-list.sh compiles it with its test
/// on any swift.org toolchain. The clock is the caller's.
struct RoomHandover {
    /// A phone that leaves a Wi-Fi names several interfaces in a second; the
    /// room is moved once, to the one that stayed.
    static let settleTime: TimeInterval = 1.5

    // ai-generated: bounded Wi-Fi loss to cellular transition for Jitsi DataChannel.
    enum PathKind: Sendable { case wifi, wifiLost, cellular, other }
    private var kind: PathKind = .other
    private var wifiLost = false
    private var fast = false
    var delay: TimeInterval { fast ? 0.4 : Self.settleTime }
    var stopBudgetMillis: Int64? { fast ? 500 : nil }

    /// The interface the running room was opened on; nil until the system has named one.
    private(set) var roomInterface: String?
    /// The one the system routes through now; nil while it routes nowhere.
    private var current: String?
    private var since: TimeInterval = 0

    /// The system routes through `interface` from `now` on. The first one named
    /// is the one the room was opened on.
    mutating func path(_ interface: String?, now: TimeInterval, kind next: PathKind = .other, eligible: Bool = false) {
        if roomInterface == nil { roomInterface = interface }
        if interface == current {
            // Repeated path notifications never move the deadline forward.
            if next != kind {
                kind = next
                wifiLost = false
                fast = false
            }
            return
        }
        fast = eligible && wifiLost && next == .cellular && interface != nil && interface != roomInterface
        wifiLost = interface == nil && next == .wifiLost && kind == .wifi &&
            current != nil && current == roomInterface
        kind = next
        current = interface
        since = now
    }

    /// Whether the room is to be opened again at `now`. Never while the phone
    /// has no network, nor for an interface that has not stayed yet.
    func isDue(now: TimeInterval) -> Bool {
        guard let current, let roomInterface else { return false }
        return current != roomInterface && now >= since + delay
    }

    /// The room was opened, or opened again, on the network of now.
    mutating func opened() {
        fast = false
        wifiLost = false
        roomInterface = current
    }
}
