import CryptoKit
import Foundation
import XrayRust

/// The library's calls about a running session's groups, made when the app asks
/// and never else: no timer and nothing kept.
enum GroupsSteering {

    /// A check blocks until its group's servers have answered, so it has a queue
    /// of its own, and nothing else waits behind it, a stop least of all.
    private static let checks = DispatchQueue(label: "org.proofkit.groups-check", qos: .utility, attributes: .concurrent)
    private static let others = DispatchQueue(label: "org.proofkit.groups", qos: .userInitiated)

    private static let lock = NSLock()
    private static var started: String?

    /// The SHA-256 of the text the running core was started from, as the app
    /// computes it of the text it wrote: what the tags of this session are of.
    static var session: String? {
        lock.lock()
        defer { lock.unlock() }
        return started
    }

    static func begins(config: String) {
        let digest = SHA256.hash(data: Data(config.utf8)).map { String(format: "%02x", $0) }.joined()
        lock.lock()
        defer { lock.unlock() }
        started = digest
    }

    /// The largest document taken from the core.
    private static let mostBytes = 4 * 1024 * 1024

    /// Answers through `reply` once: the core's document or "ok", and nil where
    /// no core runs or it refused. A choice the core took is kept in `container`,
    /// here and not in the app, which may be gone before the next start.
    static func answer(_ ask: GroupsAsk, container: URL?, reply: @escaping (Data?) -> Void) {
        let answer = Reply(give: reply)
        let queue: DispatchQueue
        if case .check = ask { queue = checks } else { queue = others }
        queue.async {
            if case .rules(let session) = ask {
                let taken = container.map { folder in autoreleasepool { take(session, in: folder) } } ?? false
                answer.give(taken ? Data(GroupsAsk.done.utf8) : nil)
                return
            }
            let said: String? = autoreleasepool { CoreEngine.withCore { run(ask, on: $0) } ?? nil }
            if case .select(let group, let member) = ask, said != nil, let container {
                do {
                    try GroupsChoices.keep(group: group, member: member, in: container)
                } catch {
                    NetworkDiagnostics.record("a choice was not kept: \(error.localizedDescription)")
                }
            }
            answer.give(said.map { Data($0.utf8) })
        }
    }

    /// Gives the core the rules the app has put in `container`, closes what they
    /// send another way, and makes their config the one of every later start.
    /// False, and everything as it was, where the core refuses them.
    private static func take(_ session: String, in container: URL) -> Bool {
        guard let rules = GroupsNext.rules(in: container) else { return false }
        let taken = CoreEngine.withCore { (core: OpaquePointer) -> Bool in
            var error: OpaquePointer?
            defer { if let error { xray_error_free(error) } }
            guard rules.withCString({ xray_core_replace_routing_policy_json(core, $0, &error) }) == XRAY_STATUS_OK else {
                return false
            }
            var closed: UInt64 = 0
            _ = xray_core_close_rerouted_connections(core, &closed, &error)
            return true
        } ?? false
        guard taken else {
            GroupsNext.discard(in: container)
            return false
        }
        do {
            try GroupsNext.takeIntoUse(in: container)
        } catch {
            NetworkDiagnostics.record("new rules were not kept: \(error.localizedDescription)")
        }
        lock.lock()
        defer { lock.unlock() }
        started = session
        return true
    }

    /// Tells a core that has just started the choices kept for it. One it does
    /// not know, of a list since changed, is refused and changes nothing.
    static func restore(_ choices: [String: String]) {
        guard !choices.isEmpty else { return }
        _ = CoreEngine.withCore { (core: OpaquePointer) -> Void in
            for (group, member) in choices { _ = run(.select(group: group, member: member), on: core) }
        }
    }

    private struct Reply: @unchecked Sendable {
        let give: (Data?) -> Void
    }

    private static func run(_ ask: GroupsAsk, on core: OpaquePointer) -> String? {
        var error: OpaquePointer?
        defer { if let error { xray_error_free(error) } }
        func done(_ status: XrayStatus) -> String? { status == XRAY_STATUS_OK ? GroupsAsk.done : nil }
        switch ask {
        case .selection:
            return document { xray_core_outbound_selection_snapshot_json(core, $0, $1, $2, &error) }
                .map { GroupsAsk.stamped($0, session: session, hasNetwork: PhoneNetwork.isUsable != false) }
        case .connections:
            return document { xray_core_connection_snapshot_json(core, $0, $1, $2, &error) }
                .flatMap { GroupsAsk.bounded($0) }
                .map { GroupsAsk.stamped($0, session: session) }
        case .select(let group, let member):
            let status = group.withCString { tag -> XrayStatus in
                guard let member else { return xray_core_clear_outbound_selector_override(core, tag, &error) }
                return member.withCString { xray_core_set_outbound_selector_override(core, tag, $0, &error) }
            }
            guard status == XRAY_STATUS_OK else { return nil }
            // What makes the choice hold for the connections there are.
            var closed: UInt64 = 0
            return done(group.withCString { xray_core_close_balancer_connections(core, $0, &closed, &error) })
        case .check(let group):
            return done(group.withCString { xray_core_check_balancer(core, $0, &error) })
        case .close(let connection):
            return done(xray_core_close_connection(core, connection, &error))
        // Files are read and moved for it: `take`.
        case .rules:
            return nil
        }
    }

    /// A snapshot of the core's, asked for its length and then for itself: it may
    /// have grown in between.
    private static func document(
        _ call: (UnsafeMutablePointer<CChar>?, Int, UnsafeMutablePointer<Int>) -> XrayStatus
    ) -> String? {
        var buffer: [CChar] = []
        var written = 0
        for _ in 0..<3 {
            let status = buffer.withUnsafeMutableBufferPointer { call($0.baseAddress, $0.count, &written) }
            if status == XRAY_STATUS_OK, !buffer.isEmpty, written < buffer.count {
                return buffer.withUnsafeBytes { String(decoding: $0.prefix(written), as: UTF8.self) }
            }
            guard written > 0, written <= mostBytes else { return nil }
            buffer = [CChar](repeating: 0, count: written + 1 + written / 8)
        }
        return nil
    }
}
