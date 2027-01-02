import Foundation

/// What the app asks of a running session with groups, and what goes back
/// (`ExtensionGroupsCore` in the shared Kotlin writes the messages).
///
/// Foundation only, so a swift.org toolchain can compile it with its test
/// (scripts/test-ios-groups-messages.sh).
enum GroupsAsk: Equatable {
    case selection
    case connections
    /// With no member the group goes back to what the list's author wrote.
    case select(group: String, member: String?)
    case check(group: String)
    case close(connection: UInt64)
    /// The rules the app has put beside the files of this session
    /// (`GroupsNext`), which is called `session` from then on.
    case rules(session: String)

    /// The value of a message's "type".
    static let type = "groups"

    /// The reply to an order that was carried out.
    static let done = "ok"

    /// Nil for a message of another type, and for one that says too little.
    static func read(_ message: [String: Any]) -> GroupsAsk? {
        guard message["type"] as? String == type else { return nil }
        let group = (message["group"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        switch message["ask"] as? String {
        case "selection": return .selection
        case "connections": return .connections
        case "select":
            guard let group else { return nil }
            let member = (message["member"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            return .select(group: group, member: member)
        case "check":
            guard let group else { return nil }
            return .check(group: group)
        case "close":
            guard let number = message["connection"] as? NSNumber, number.doubleValue >= 0 else { return nil }
            return .close(connection: number.uint64Value)
        case "rules":
            guard let next = message["as"] as? String, !next.isEmpty else { return nil }
            return .rules(session: next)
        default: return nil
        }
    }

    /// Whether `message` is for another session than the one `running`: its tags
    /// are that one's, and nothing is done by them here.
    static func isForAnother(_ message: [String: Any], running: String?) -> Bool {
        guard let asked = message["session"] as? String, let running else { return false }
        return asked != running
    }

    /// What a message for another session is answered with.
    static func another(running: String) -> String { "{\"session\":\"\(running)\"}" }

    /// A document of the core's with the session it is of: the app takes it only
    /// for that one. Where the phone has no network it says that too, which the
    /// core takes for servers that do not answer.
    static func stamped(_ document: String, session: String?, hasNetwork: Bool = true) -> String {
        guard document.first == "{", document != "{}" else { return document }
        let said = [session.map { "\"session\":\"\($0)\"" }, hasNetwork ? nil : "\"network\":false"].compactMap { $0 }
        return said.isEmpty ? document : "{" + said.joined(separator: ",") + "," + document.dropFirst()
    }

    /// The most connections one reply holds. A busy phone has hundreds, the
    /// extension about 50 MB, and the reply is copied to the app whole.
    static let mostConnections = 300

    /// The core's connections document with at most `most` rows, the newest:
    /// the open ones first, by when they started, and then the ended, by when
    /// they ended. The document as it was where it holds no more, and nil for
    /// one that cannot be read.
    static func bounded(_ document: String, most: Int = mostConnections) -> String? {
        guard var root = (try? JSONSerialization.jsonObject(with: Data(document.utf8))) as? [String: Any] else {
            return nil
        }
        let open = root["connections"] as? [[String: Any]] ?? []
        let ended = root["ended"] as? [[String: Any]] ?? []
        if open.count + ended.count <= most { return document }
        func newest(_ rows: [[String: Any]], by key: String, _ count: Int) -> [[String: Any]] {
            func time(_ row: [String: Any]) -> Double { (row[key] as? NSNumber)?.doubleValue ?? 0 }
            return Array(rows.sorted { time($0) > time($1) }.prefix(max(count, 0)))
        }
        let kept = newest(open, by: "startedUnixMs", most)
        root["connections"] = kept
        root["ended"] = newest(ended, by: "endedUnixMs", most - kept.count)
        guard let written = try? JSONSerialization.data(withJSONObject: root) else { return nil }
        return String(data: written, encoding: .utf8)
    }
}

/// What the app puts in the container for a running session to go on by: the
/// rules alone for the core, and the whole core.json they are of for every
/// start after this one.
enum GroupsNext {
    static let rulesFile = "rules-next.json"
    static let configFile = "core-next.json"
    private static let inUse = "core.json"

    static func rules(in container: URL) -> String? {
        try? String(contentsOf: container.appendingPathComponent(rulesFile), encoding: .utf8)
    }

    /// The config becomes the session's own in one step, so a start that reads
    /// it meanwhile finds one or the other.
    static func takeIntoUse(in container: URL) throws {
        let next = container.appendingPathComponent(configFile)
        let current = container.appendingPathComponent(inUse)
        guard rename(next.path, current.path) == 0 else { throw CocoaError(.fileWriteUnknown) }
        SecretFile.keepOutOfBackups(current)
        try? FileManager.default.removeItem(at: container.appendingPathComponent(rulesFile))
    }

    /// Nothing of a change that was refused stays to be taken later.
    static func discard(in container: URL) {
        for name in [rulesFile, configFile] {
            try? FileManager.default.removeItem(at: container.appendingPathComponent(name))
        }
    }
}

/// The choices in the groups that core.json cannot say, group tag to member
/// tag: the app writes them at a start, this process at a choice, and every
/// start of the core is told them, also one the app has no part in.
enum GroupsChoices {
    static let file = "choices.json"

    static func read(in container: URL) -> [String: String] {
        guard let data = try? Data(contentsOf: container.appendingPathComponent(file)),
              let kept = (try? JSONSerialization.jsonObject(with: data)) as? [String: String]
        else { return [:] }
        return kept
    }

    /// With no member the group has no choice any more.
    static func keep(group: String, member: String?, in container: URL) throws {
        var kept = read(in: container)
        kept[group] = member
        try SecretFile.write(JSONSerialization.data(withJSONObject: kept), to: container.appendingPathComponent(file))
    }
}
