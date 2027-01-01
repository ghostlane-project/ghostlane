import Foundation

/// The servers a session may go on with when its own falls silent: `lines.json`,
/// which the app writes beside core.json for a start with smart connect on
/// (`IosSpareLines` in the shared Kotlin). The country is the one the user
/// chose, the list is the same, and the order is the app's.
///
/// core.json is one document for all of them but for the line's own outbound
/// and, for a server named by a hostname, the head that names it (`HostPin`). So
/// a spare is kept as those two texts, and its config is core.json with them in
/// the place of the active line's: no second copy of a region's lists, and no
/// parser of a document that may carry them.
///
/// Foundation only, with `SilenceWatch` and `LineMove` below, so a swift.org
/// toolchain compiles them with their test (scripts/p6-tests/ios-line-move.sh).
struct SpareLines: Codable, Equatable {
    struct Line: Codable, Equatable {
        /// The app's own id of the server in its list.
        let id: String
        /// What core.json begins with: "{", or the words that name the server.
        let head: String
        /// The line's outbound, letter for letter as core.json has it.
        let outbound: String
    }

    /// The login to ask the server with: core.json sends whoever uses it by
    /// the line, where the routing may send a question that comes through the
    /// tunnel straight out.
    struct Ask: Codable, Equatable {
        let user: String
        let pass: String
    }

    var ask: Ask
    var active: Line
    var others: [Line]

    /// `written`, core.json of the active line, for `line`; nil for a core.json
    /// that is not the active line's, which a start the app is preparing leaves.
    func config(_ written: String, for line: Line) -> String? {
        guard written.hasPrefix(active.head),
              let own = written.range(of: active.outbound),
              written.range(of: active.outbound, range: own.upperBound..<written.endIndex) == nil
        else { return nil }
        let head = written.index(written.startIndex, offsetBy: active.head.count)
        guard head <= own.lowerBound else { return nil }
        return line.head + written[head..<own.lowerBound] + line.outbound + written[own.upperBound...]
    }

    /// The same lines once the session is on `others[index]`: the one it left
    /// is the last to be tried again.
    func moved(to index: Int) -> SpareLines {
        var rest = others
        let next = rest.remove(at: index)
        return SpareLines(ask: ask, active: next, others: rest + [active])
    }
}

/// What the app is told of a move it was not there to see: `moved.json`.
struct SessionMove: Codable, Equatable {
    let from: String
    let to: String

    /// This move after one the app has not read yet: from where the app thinks
    /// the session is.
    func after(_ unread: SessionMove?) -> SessionMove {
        guard let unread, unread.to == from else { return self }
        return SessionMove(from: unread.from, to: to)
    }
}

/// When it is time to ask whether the server still answers, from what the
/// tunnel has carried.
///
/// A silent server cannot be read off the packets that come back: the core
/// takes every connection and answers names itself, so the phone sees replies
/// whatever the server does. What it does not see is content. A stretch
/// in which the phone sent and next to nothing came back is a reason to ask, and
/// only the answer to the question is a verdict (`LineMove`). An idle phone is
/// asked nothing, but for the question after one that went unanswered.
struct SilenceWatch {
    struct Counters: Equatable {
        var txPackets = 0
        var txBytes = 0
        var rxBytes = 0
    }

    /// How often the counters are read.
    static let interval: TimeInterval = 10
    /// Fewer packets than this are an idle phone's.
    static let packets = 8
    /// What comes back from the core with no server is smaller.
    static let content = 4096
    /// How long one stretch is added up.
    static let stretch: TimeInterval = 30
    /// A server that has just answered is not asked again for this long.
    static let restAfterAnswer: TimeInterval = 60
    /// After a look that found nothing better (`SessionFailover.REPEAT_MS`).
    static let restAfterLook: TimeInterval = 300

    private var last: Counters?
    private var since: TimeInterval?
    private var sum = Counters()
    private var restUntil: TimeInterval = 0
    private var doubted = false

    /// Takes a reading; true when the server is to be asked.
    mutating func read(_ now: Counters, at: TimeInterval) -> Bool {
        defer { last = now }
        guard let last else { return false }
        let packets = now.txPackets - last.txPackets
        let out = now.txBytes - last.txBytes, back = now.rxBytes - last.rxBytes
        if back >= Self.content && back > out {
            clear()
            return false
        }
        if doubted { return true }
        if let since, at - since <= Self.stretch {
            sum.txPackets += packets
            sum.txBytes += out
            sum.rxBytes += back
        } else {
            since = at
            sum = Counters(txPackets: packets, txBytes: out, rxBytes: back)
        }
        guard let since, sum.txPackets >= Self.packets, sum.rxBytes <= max(sum.txBytes, Self.content) else { return false }
        return at - since >= Self.interval && at >= restUntil
    }

    /// The server left a question unanswered. The next reading asks again unless
    /// content came back: the time the question took is no part of a stretch, and
    /// a page that waits sends nothing more.
    mutating func doubt() { doubted = true }

    /// Nothing is asked until `rest` has passed, and what was added up is forgotten.
    mutating func rest(_ rest: TimeInterval, at: TimeInterval) {
        clear()
        restUntil = at + rest
    }

    private mutating func clear() {
        since = nil
        sum = Counters()
        doubted = false
    }
}

/// The look for a server that answers, once the session's own has not.
enum LineMove {
    enum Found: Equatable {
        /// The session is on this one of the others now.
        case other(Int)
        /// The session's own server answers after all: it was the network.
        case own
        /// Nobody answered, and the session is on its own server as before.
        case nobody
        /// The tunnel was stopped meanwhile.
        case ended
    }

    /// Tries the others in order, at most `within` seconds.
    ///
    /// One that answers proves that the network carries, and only then can the
    /// session's own server be judged: it is asked once more, and keeps the
    /// session if it answers. A phone in a lift loses every server at once, and
    /// the first one tried after it is no better than the one the user chose.
    ///
    /// - `use` puts the session on one of the others, or on its own for nil;
    ///   false when that line does not start.
    /// - `answers` asks the line the session is on.
    static func look(
        others: Int,
        within: TimeInterval = 90,
        now: () -> TimeInterval,
        ended: () -> Bool,
        use: (Int?) -> Bool,
        answers: () -> Bool
    ) -> Found {
        let started = now()
        for index in 0..<others where now() - started < within {
            if ended() { return .ended }
            guard use(index), answers() else { continue }
            if use(nil), answers() { return ended() ? .ended : .own }
            if use(index), answers() { return ended() ? .ended : .other(index) }
        }
        if ended() { return .ended }
        _ = use(nil)
        return ended() ? .ended : .nobody
    }
}
