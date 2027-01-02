import Foundation

/// Whether the phone has a network, as the path monitor of this process says,
/// for the app's card: a service that waits for a server and one that waits
/// for the network look the same from the core.
enum PhoneNetwork {
    private static let lock = NSLock()
    nonisolated(unsafe) private static var usable: Bool?

    /// Nil before the system has said anything.
    static var isUsable: Bool? {
        lock.lock()
        defer { lock.unlock() }
        return usable
    }

    static func note(_ value: Bool?) {
        lock.lock()
        usable = value
        lock.unlock()
    }
}

/// A tunnel that iOS gives no network from its first moment on.
///
/// With every network in the tunnel (`ProfileFlags.includeAllNetworks`) iOS
/// was seen to answer a start with a path that leads nowhere, over a phone
/// whose interfaces had their routes, and to say so until the tunnel was
/// stopped; the next start had the network at once. Nothing inside the tunnel
/// can mend that, so such a tunnel ends itself, and the profile's rule has iOS
/// bring up the next from the same files.
///
/// Foundation only, so a swift.org toolchain can compile it with its test
/// (scripts/test-ios-start-watch.sh). The clocks are the caller's.
struct StartWatch {
    /// A healthy start is given its path within a second.
    static let patience: TimeInterval = 6
    /// Between two looks.
    static let interval: TimeInterval = 2
    /// From here on it is no matter of the start any more.
    static let end: TimeInterval = 60

    /// A phone with no signal can look the same, and no new start helps that one.
    static let mostStarts = 2
    static let startsWithin: TimeInterval = 600

    enum Finding: Equatable {
        /// Nothing can be said yet.
        case wait
        /// The tunnel has its network, or this is not for a new start to mend.
        case done
        /// The phone has a way out and the tunnel is not let through to it.
        case held
    }

    let began: TimeInterval

    func finding(hasNetwork: Bool, hasRoute: @autoclosure () -> Bool, at now: TimeInterval) -> Finding {
        if hasNetwork || now - began >= Self.end { return .done }
        if now - began < Self.patience { return .wait }
        return hasRoute() ? .held : .wait
    }

    /// When tunnels ended themselves for this, in the container: the next one
    /// may be another process.
    static let file = "starts-anew.json"

    /// Whether one more new start may be made at `now`, which is written down if so.
    static func mayStartAnew(in container: URL, at now: TimeInterval) -> Bool {
        let url = container.appendingPathComponent(file)
        let kept = (try? Data(contentsOf: url)).flatMap { try? JSONDecoder().decode([TimeInterval].self, from: $0) } ?? []
        let recent = kept.filter { $0 <= now && now - $0 < startsWithin }
        guard recent.count < mostStarts, let written = try? JSONEncoder().encode(recent + [now]) else { return false }
        // One that could not be written down might be made for ever.
        return (try? written.write(to: url, options: .atomic)) != nil
    }
}
