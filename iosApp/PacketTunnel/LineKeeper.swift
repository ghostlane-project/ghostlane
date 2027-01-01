import Foundation

/// Keeps a session carrying when its server falls silent: asks the server when
/// the phone sends and nothing comes back (`SilenceWatch`), and when it does not
/// answer twice, goes over to another server of the same country (`LineMove`).
/// The tun stays as it is, so nothing leaves the phone outside the tunnel
/// meanwhile; only the core that serves it is started anew.
///
/// Here and not in the app: iOS suspends the app, and a session lives for hours
/// without it. The app is told by a file (`SessionMove`) and makes the server
/// the active one when it is next awake. core.json is rewritten too, so a tunnel
/// iOS brings back by itself comes back on the server that answered.
///
/// Only for a line of the core that has others beside it (`SpareLines`, written
/// with smart connect on). A room has a handover of its own (`RoomKeeper`).
final class LineKeeper: @unchecked Sendable {
    static let shared = LineKeeper()

    static let linesFile = "lines.json"
    static let movedFile = "moved.json"

    /// One request each to two parties that have nothing in common, so one
    /// that is down or blocked at the exit is not taken for the server.
    private static let alive = ["www.gstatic.com", "cp.cloudflare.com"].map {
        LineProbeClient.Question(host: $0, path: "/generate_204", status: 204, atLeast: 0)
    }
    private static let askTimeout: TimeInterval = 6
    private static let tryTimeout: TimeInterval = 8

    private struct Session {
        let container: URL
        let port: Int
        let resolvers: [String]
        /// The config the core runs, addresses and all, kept on the disk: with a
        /// region's lists it is too large to hold for hours.
        let running: URL
        /// core.json as this session has it. The app writes the file anew, with
        /// logins of its own, for a start that then finds this tunnel up.
        let written: URL
        /// What the tun has carried so far.
        let traffic: () -> SilenceWatch.Counters
        var lines: SpareLines
    }

    private let queue = DispatchQueue(label: "org.proofkit.line-keeper", qos: .utility)
    /// Held over every change of the core, so that none begins once `end` is through.
    private let lock = NSLock()
    private var ended = true
    private var hasPath = true
    private var asking: LineProbeClient?

    // The queue's own.
    private var session: Session?
    private var timer: DispatchSourceTimer?
    private var watch = SilenceWatch()
    private var unanswered = 0
    /// The config of the other server the core is on while a look lasts.
    private var trial: String?

    /// The tunnel is up on `config`, which is `written`, core.json, with its addresses in.
    func begin(
        config: String, written: String, port: Int, resolvers: [String], container: URL,
        traffic: @escaping @Sendable () -> SilenceWatch.Counters
    ) {
        guard let data = try? Data(contentsOf: container.appendingPathComponent(Self.linesFile)),
              let lines = try? JSONDecoder().decode(SpareLines.self, from: data), !lines.others.isEmpty
        else {
            // A line with no neighbour, and every session with groups, which
            // chooses among its servers itself.
            NetworkDiagnostics.record("no other servers beside this session: its line is not watched")
            return
        }
        let running = FileManager.default.temporaryDirectory.appendingPathComponent("running.json")
        let own = FileManager.default.temporaryDirectory.appendingPathComponent("written.json")
        guard (try? Data(config.utf8).write(to: running, options: .atomic)) != nil,
              (try? Data(written.utf8).write(to: own, options: .atomic)) != nil
        else { return }
        lock.lock()
        ended = false
        lock.unlock()
        queue.async { [self] in
            session = Session(
                container: container, port: port, resolvers: resolvers, running: running, written: own, traffic: traffic, lines: lines
            )
            watch = SilenceWatch()
            unanswered = 0
            let timer = DispatchSource.makeTimerSource(queue: queue)
            timer.schedule(deadline: .now() + SilenceWatch.interval, repeating: SilenceWatch.interval, leeway: .seconds(2))
            timer.setEventHandler { [weak self] in self?.tick() }
            timer.resume()
            self.timer = timer
        }
        NetworkDiagnostics.record("other servers of the country beside this one: \(lines.others.count)")
    }

    /// The tunnel is being stopped. Once this returns the core is touched by
    /// nobody but the caller.
    func end() {
        lock.lock()
        ended = true
        asking?.cancel()
        lock.unlock()
        queue.async { [self] in
            timer?.cancel()
            timer = nil
            for file in [session?.running, session?.written].compactMap({ $0 }) { try? FileManager.default.removeItem(at: file) }
            session = nil
        }
    }

    /// Waits until what `end` queued is done: a `begin` right after it would
    /// otherwise have its files removed by the clean-up of the session before.
    func drain() {
        queue.sync {}
    }

    /// The network under the tunnel moved, or went.
    func path(usable: Bool) {
        lock.lock()
        hasPath = usable
        lock.unlock()
        // What was silent was on the network before.
        queue.async { [self] in
            unanswered = 0
            watch.rest(SilenceWatch.interval, at: Self.now())
        }
    }

    // MARK: On the queue

    private func tick() {
        guard let session, !isEnded else { return }
        guard watch.read(session.traffic(), at: Self.now()), isOnNetwork else {
            // Content came back, or the phone went quiet: not two in a row.
            unanswered = 0
            return
        }
        if Self.alive.contains(where: { ask([$0], Self.askTimeout) }) {
            unanswered = 0
            watch.rest(SilenceWatch.restAfterAnswer, at: Self.now())
            return
        }
        unanswered += 1
        watch.doubt()
        NetworkDiagnostics.record("the server did not answer (\(unanswered))")
        guard unanswered >= 2, isOnNetwork, !isEnded else { return }
        unanswered = 0
        look()
    }

    private func look() {
        guard let session else { return }
        defer { trial = nil }
        let found = LineMove.look(
            others: session.lines.others.count,
            now: Self.now,
            ended: { self.isEnded || !self.isOnNetwork },
            use: { self.use($0) },
            answers: { self.ask(LineProbeClient.smartConnect, Self.tryTimeout) }
        )
        switch found {
        case .other(let index):
            keep(index)
            watch.rest(SilenceWatch.restAfterAnswer, at: Self.now())
        case .own:
            NetworkDiagnostics.record("the server answers again")
            watch.rest(SilenceWatch.restAfterAnswer, at: Self.now())
        case .nobody:
            NetworkDiagnostics.record("no other server of the country answered; the session stays")
            watch.rest(SilenceWatch.restAfterLook, at: Self.now())
        case .ended:
            // The tunnel is being stopped, and there is nothing to put back;
            // or the network went half way through, and the server is.
            _ = use(nil)
        }
    }

    /// Puts the core on one of the others, or back on the session's own server.
    private func use(_ index: Int?) -> Bool {
        guard let session else { return false }
        let config: String
        if let index {
            guard let made = finished(session, session.lines.others[index]) else { return false }
            config = made
        } else {
            guard let kept = try? String(contentsOf: session.running, encoding: .utf8) else { return false }
            config = kept
        }
        lock.lock()
        defer { lock.unlock() }
        guard !ended else { return false }
        do {
            try CoreEngine.start(
                configJSON: config, geodata: session.container.appendingPathComponent(CoreEngine.geodataFolder)
            )
            trial = index == nil ? nil : config
            return true
        } catch {
            return false
        }
    }

    /// The config of `line` as the core takes it: its server's name resolved
    /// outside the tunnel, as at a start, and the direct resolver written in.
    private func finished(_ session: Session, _ line: SpareLines.Line) -> String? {
        guard let written = try? String(contentsOf: session.written, encoding: .utf8),
              let own = session.lines.config(written, for: line)
        else { return nil }
        let pin: @Sendable (Int32) -> Bool = { TunPlatform.pinToPhysicalInterface($0) }
        // The resolvers of the network the tunnel came up on, which may not be
        // the one the phone is on now, and the public ones behind them.
        let servers = DirectResolver.all(session.resolvers)
        switch HostPin.apply(
            to: own,
            lookup: { HostPin.lookup($0, servers: servers, pin: pin) },
            routes: { HostPin.routes($0, pin: pin) }
        ) {
        case .unchanged: return DirectResolver.substitute(in: own, resolvers: session.resolvers)
        case .pinned(let pinned, _): return DirectResolver.substitute(in: pinned, resolvers: session.resolvers)
        case .refused: return nil
        }
    }

    /// The session is on `others[index]` for good: what the next start by the
    /// system reads, and what the app is told. The core is on it already, so
    /// nothing is asked for here that could fail.
    private func keep(_ index: Int) {
        guard var session, let config = trial else { return }
        NetworkDiagnostics.record("the session went over to another server of the country (\(index + 1) of \(session.lines.others.count))")
        let core = session.container.appendingPathComponent("core.json")
        let linesURL = session.container.appendingPathComponent(Self.linesFile)
        let movedURL = session.container.appendingPathComponent(Self.movedFile)
        let next = session.lines.moved(to: index)
        // Files the app has written since for a start on another server are not
        // touched. For the same servers they are, and keep the logins they have.
        if let there = try? JSONDecoder().decode(SpareLines.self, from: Data(contentsOf: linesURL)),
           there.active == session.lines.active, there.others == session.lines.others,
           let written = try? String(contentsOf: core, encoding: .utf8),
           let rewritten = there.config(written, for: next.active),
           let lines = try? JSONEncoder().encode(there.moved(to: index)) {
            let unread = (try? Data(contentsOf: movedURL)).flatMap { try? JSONDecoder().decode(SessionMove.self, from: $0) }
            let move = SessionMove(from: session.lines.active.id, to: next.active.id).after(unread)
            try? SecretFile.write(Data(rewritten.utf8), to: core)
            try? SecretFile.write(lines, to: linesURL)
            if let told = try? JSONEncoder().encode(move) { try? SecretFile.write(told, to: movedURL) }
        }
        if let written = try? String(contentsOf: session.written, encoding: .utf8),
           let own = session.lines.config(written, for: next.active) {
            try? Data(own.utf8).write(to: session.written, options: .atomic)
        }
        try? Data(config.utf8).write(to: session.running, options: .atomic)
        session.lines = next
        self.session = session
    }

    private func ask(_ questions: [LineProbeClient.Question], _ timeout: TimeInterval) -> Bool {
        guard let session else { return false }
        let client = LineProbeClient(
            port: UInt16(clamping: session.port),
            user: session.lines.ask.user,
            password: session.lines.ask.pass,
            timeout: timeout
        )
        lock.lock()
        let over = ended
        asking = client
        lock.unlock()
        defer {
            lock.lock()
            asking = nil
            lock.unlock()
        }
        return !over && client.passes(questions)
    }

    private var isEnded: Bool {
        lock.lock()
        defer { lock.unlock() }
        return ended
    }

    private var isOnNetwork: Bool {
        lock.lock()
        defer { lock.unlock() }
        return hasPath
    }

    /// Seconds on a clock nobody sets; it stands while the phone sleeps.
    private static func now() -> TimeInterval { ProcessInfo.processInfo.systemUptime }
}
