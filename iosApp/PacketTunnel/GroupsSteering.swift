import Foundation
import XrayRust

/// The library's calls about a running session's groups, made when the app asks
/// and never else: no timer and nothing kept.
enum GroupsSteering {

    /// A check blocks until its group's servers have answered, so it has a queue
    /// of its own, and nothing else waits behind it, a stop least of all.
    private static let checks = DispatchQueue(label: "org.proofkit.groups-check", qos: .utility, attributes: .concurrent)
    private static let others = DispatchQueue(label: "org.proofkit.groups", qos: .userInitiated)

    /// The largest document taken from the core.
    private static let mostBytes = 4 * 1024 * 1024

    /// Answers through `reply` once: the core's document or "ok", and nil where
    /// no core runs or it refused.
    static func answer(_ ask: GroupsAsk, reply: @escaping (Data?) -> Void) {
        let answer = Reply(give: reply)
        let queue: DispatchQueue
        if case .check = ask { queue = checks } else { queue = others }
        queue.async {
            let said: String? = autoreleasepool { CoreEngine.withCore { run(ask, on: $0) } ?? nil }
            answer.give(said.map { Data($0.utf8) })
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
        case .connections:
            return document { xray_core_connection_snapshot_json(core, $0, $1, $2, &error) }
                .flatMap { GroupsAsk.bounded($0) }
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
