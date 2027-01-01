import Foundation

/// When a running room is moved to the network the phone is on now.
///
/// A room's media path belongs to the interface it was opened on. The engine
/// notices that the path is gone by the session's own liveness, 15 to 25
/// seconds in which the tunnel is up and carries nothing; the system says at
/// once that the phone routes through another interface.
///
/// A phone whose Wi-Fi is gone, with mobile data alone in its place, has
/// nothing to choose between any more: its room is moved after a shorter wait,
/// and the old engine has less time to say goodbye over a network that is not
/// there.
///
/// Foundation only, so scripts/test-ios-room-list.sh compiles it with its test
/// on any swift.org toolchain. The clock is the caller's.
struct RoomHandover {
    /// A phone that leaves a Wi-Fi names several interfaces in a second; the
    /// room is moved once, to the one that stayed.
    static let settleTime: TimeInterval = 1.5

    /// `settleTime` when mobile data took the place of a Wi-Fi that is gone.
    static let settleTimeAfterLostWifi: TimeInterval = 0.4

    /// What the system says of the path: Wi-Fi alone, a Wi-Fi that is gone,
    /// mobile data alone, or anything that is not as clear as these.
    enum PathKind: Sendable { case wifi, wifiLost, cellular, other }
    private var kind: PathKind = .other
    /// The Wi-Fi the room was opened on is gone, and nothing took its place yet.
    private var wifiLost = false
    /// Mobile data took the place of that Wi-Fi.
    private var afterLostWifi = false

    /// How long the interface of now has to stay before the room is moved.
    var delay: TimeInterval { afterLostWifi ? Self.settleTimeAfterLostWifi : Self.settleTime }
    /// How long the old engine may take to stop; nil for as long as it ever may.
    var stopBudgetMillis: Int64? { afterLostWifi ? 500 : nil }

    /// The interface the running room was opened on; nil until the system has named one.
    private(set) var roomInterface: String?
    /// The one the system routes through now; nil while it routes nowhere.
    private var current: String?
    private var since: TimeInterval = 0

    /// The system routes through `interface` from `now` on. The first one named
    /// is the one the room was opened on.
    mutating func path(_ interface: String?, now: TimeInterval, kind next: PathKind = .other) {
        if roomInterface == nil { roomInterface = interface }
        if interface == current {
            // Said again, it does not begin the wait anew; said otherwise, it
            // is not clear any more.
            if next != kind {
                kind = next
                wifiLost = false
                afterLostWifi = false
            }
            return
        }
        afterLostWifi = wifiLost && next == .cellular && interface != nil && interface != roomInterface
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
        afterLostWifi = false
        wifiLost = false
        roomInterface = current
    }
}
