// What the daemon does with a request: the tunnel's process, the system's
// resolver while that process runs, and the kill switch's block.
//
// A tunnel is a utun of this daemon's own, which the engine asks for and serves
// (OwnTunnel.swift), or hev on one with a config written here from the fields of
// a `tun` request. Its routes are laid here (Routes.swift), and taken away by
// every stop and when hev dies. The sing-box tunnel (`start`, the first four
// protocols) is gone: a request for it is an unknown verb, and what it left in
// root's directory is swept when the daemon starts (Sweep.swift).
//
// Kept apart from the socket it is asked over (main.swift) so that it can be
// driven without one, on a Mac that has no signed app to do the asking.
import Foundation

/// The daemon's own binary as it was when launchd started it.
///
/// An app update replaces the bundle underneath a daemon launchd keeps alive,
/// and a request the old code serves with the new app's expectations fails the
/// way a broken tunnel does. When the file on disk is no longer the one that is
/// running, the daemon steps aside on the next start or stop and launchd brings
/// up the new one.
struct BinaryIdentity: Equatable {
    let size: UInt64
    let modified: Date
    let fileNumber: UInt64?

    static func onDisk() -> BinaryIdentity? {
        guard let path = Bundle.main.executableURL?.path,
              let attributes = try? FileManager.default.attributesOfItem(atPath: path) else { return nil }
        return BinaryIdentity(
            size: (attributes[.size] as? NSNumber)?.uint64Value ?? 0,
            modified: attributes[.modificationDate] as? Date ?? Date.distantPast,
            fileNumber: (attributes[.systemFileNumber] as? NSNumber)?.uint64Value
        )
    }
}

final class Daemon {
    // Bumped when a request gains a field the app depends on: 2 = rule files on
    // `start`; 3 = `names` and `hold` on `start`, `hold` on `stop`, `release`,
    // and `hold` in every reply; 4 = `line` and `line-stop`, and `line` in
    // every reply; 5 = `tun` (hev, from fields, and the routes it takes),
    // `routes` in every reply and `tunnel` while one runs; 6 = `keep` in a
    // `hold` (a hold that goes with its tunnel), `release` of a kill switch
    // under a tunnel that stays held, and `passing` in every reply; 7 = a `tun`
    // without `socks` and `mapdns` (the daemon's own utun) and `take`, which hands
    // it to the engine; 8 = `line-say`, one line to the running line's stdin. The numbers keep their meaning: `start` of 2 to 4 is the verb that was deleted, and the
    // app reads the number back to tell this daemon from an older one that
    // would silently drop a field.
    static let protocolVersion = 8

    private let child: TunnelChild
    private let line: LineChild
    /// The tunnel's routes.
    private let routes = Routes()
    /// The utun the engine serves, while such a tunnel is up.
    private var own: OwnTunnel?
    private let hold: TrafficHold
    private let launchedAs = BinaryIdentity.onDisk()
    /// The user at the console, asked at each request (CallerPolicy).
    private let consoleUser: () -> uid_t?
    /// Who put up the tunnel or the block that stands, and who started the line
    /// that runs. Forgotten once what they put up is gone.
    private var owner: uid_t?
    private var lineOwner: uid_t?

    /// One at a time: a request, the child's death, and the daemon being told to end.
    private let lock = NSLock()

    /// Set by a request that found a newer daemon on disk: the caller sends the reply and exits.
    private(set) var quitAfterReply = false

    /// How long a passing hold stands with no tunnel under it: long enough for
    /// an app that is there to see its tunnel die and take the session down
    /// (its watch asks twice, seconds apart), so that nothing leaves while the
    /// app still says connected.
    private let grace: TimeInterval
    /// Counts the tunnels, so that a release that waited for one does not take another's hold.
    private var tunnels = 0
    /// The app that asked last for what stands, and the watch on its end.
    private var app: pid_t?
    private var appWatch: DispatchSourceProcess?

    init(
        child: TunnelChild = TunnelChild(),
        line: LineChild = LineChild(),
        hold: TrafficHold = TrafficHold(),
        consoleUser: @escaping () -> uid_t? = CallerPolicy.consoleUser,
        grace: TimeInterval = 20
    ) {
        self.grace = grace
        self.consoleUser = consoleUser
        self.child = child
        self.line = line
        self.hold = hold
        // A daemon that was killed may have left its programs running: a tunnel
        // and a line nobody holds. Theirs are paths only this daemon fills.
        Self.endLeftovers()
        // What an earlier build left in root's directory, before anybody is answered.
        Sweep.run()
        // A daemon that was killed left its key where it was, pointing the
        // system's lookups at a tunnel that died with it.
        SystemNames.restore()
        child.onDeath = { [weak self] in self?.tunnelDied() }
        // A hold of a session without the switch, left with no tunnel: an app
        // that is there asks for one or takes it away; else it goes.
        if hold.stands && hold.passing { releaseLater() }
    }

    private static func endLeftovers() {
        for pattern in [
            "^" + TunnelChild.stateDir.appendingPathComponent("bin/hev-socks5-tunnel").path + " ",
            "^" + LineChild.directory.path + "/",
        ] {
            let task = Process()
            task.executableURL = URL(fileURLWithPath: "/usr/bin/pkill")
            task.arguments = ["-9", "-f", pattern]
            guard (try? task.run()) != nil else { continue }
            task.waitUntilExit()
        }
    }

    /// [user] is who asks, as the socket names its peer: the user a line's
    /// program is run as. Nil where nobody can be named, and then none is run.
    ///
    /// In a pool of its own. The thread that asks sits in a loop it never
    /// leaves, and what Foundation hands out on the way (the pipe of every
    /// program run here among it) stayed open for as long as the daemon lived:
    /// one file for each pfctl and each hev, of the 256 launchd lets it have.
    func handle(_ request: String, from user: uid_t? = nil, app pid: pid_t? = nil) -> Data {
        autoreleasepool { answer(request, from: user, app: pid) }
    }

    private func answer(_ request: String, from user: uid_t?, app pid: pid_t?) -> Data {
        lock.lock()
        defer { lock.unlock() }

        guard let payload = request.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: payload) as? [String: Any],
              let verb = object["verb"] as? String else {
            return failure("unparseable request")
        }

        // Who asks, by the kernel's word, before anything is read of what is asked.
        if !(tunnelUp || hold.stands) { owner = nil }
        if line.pid == nil { lineOwner = nil }
        let standing = verb == "line-stop" || verb == "line-say" ? lineOwner : owner
        if let why = CallerPolicy.refusal(verb: verb, caller: user, console: consoleUser(), owner: standing) {
            return failure("refused: \(why)")
        }

        if (verb == "tun" || verb == "stop" || verb == "line") && replacedOnDisk() {
            // Only on the verbs that change a child's state: a status query from
            // the new app must not cost a tunnel the old daemon is still carrying.
            // The block is the kernel's and outlives this process: a stop that
            // asks for it to go still takes it, and a tun leaves it for the
            // daemon that comes next to load its own over.
            stopTunnel()
            line.stop()
            if verb == "stop" && !keepsHold(object) { hold.release() }
            quitAfterReply = true
            return reply([
                "ok": false,
                "error": "the tunnel helper was updated and is restarting",
                "restarting": true,
                "logTail": ""
            ])
        }

        switch verb {
        case "tun":
            watch(pid)
            return startTunnel(object, as: user)
        case "stop":
            stopTunnel()
            if !keepsHold(object) {
                hold.release()
            } else if hold.stands && hold.passing {
                // Kept from one tunnel to the next: it goes when none comes.
                releaseLater()
            }
            return reply(["ok": true, "state": "idle", "logTail": child.logTail])
        case "line":
            watch(pid)
            return startLine(object, as: user)
        case "line-stop":
            line.stop()
            return status()
        case "line-say":
            return sayToLine(object, as: user)
        case "release":
            // The kill switch turned off. Under a tunnel that runs the hold
            // stays and goes with it from now on; with none it goes at once.
            // An app before this one says nothing of a tunnel, and runs lines
            // itself that the hold would refuse: the rules go.
            if object["hold"] as? String == "passing" && tunnelUp && hold.stands {
                hold.mark(passing: true)
            } else {
                hold.release()
            }
            return status()
        case "status":
            return status()
        default:
            return failure("unknown verb \(verb)")
        }
    }

    /// launchd's SIGTERM: the daemon is being stopped, removed or replaced.
    /// Nothing of it is left on the machine, the block least of all.
    func shutDown() -> Never {
        lock.lock()
        stopTunnel()
        line.stop()
        hold.release()
        exit(0)
    }

    /// A line's program, run for the user who asks (LineChild). It is told
    /// apart from the tunnel in every way: a stop of the tunnel leaves it, the
    /// tunnel's death leaves it, and the app ends it as it ends any process of
    /// its own.
    private func startLine(_ object: [String: Any], as user: uid_t?) -> Data {
        guard let user else { return failure("a line is run as the user who asks, and nobody is named") }
        guard let program = object["program"] as? String, let output = object["output"] as? String else {
            return failure("a line names its program and where it writes")
        }
        let arguments = object["arguments"] as? [String] ?? []
        do {
            let lies = try line.start(
                program: program, arguments: arguments, output: output, user: user, step: try child.step()
            )
            // What the step says when it cannot become the program, it says at once.
            Thread.sleep(forTimeInterval: 0.3)
            guard line.pid != nil else {
                return failure("the line's program did not start: \(line.lastWords)")
            }
            lineOwner = user
            return reply(["ok": true, "state": tunnelUp ? "running" : "idle", "program": lies, "logTail": ""])
        } catch {
            let text = (error as? DaemonError)?.text ?? error.localizedDescription
            return failure(text)
        }
    }

    /// One line for the running line's stdin, from the user who started it and
    /// from nobody else, root included: no program of root's has a use for it.
    private func sayToLine(_ object: [String: Any], as user: uid_t?) -> Data {
        guard let user, user == lineOwner else { return failure("the line is not this user's") }
        guard let pid = object["pid"] as? Int, let text = object["line"] as? String else {
            return failure("a line-say names the program and the line")
        }
        do {
            try line.say(text, to: Int32(truncatingIfNeeded: pid))
            return status()
        } catch {
            return failure((error as? DaemonError)?.text ?? error.localizedDescription)
        }
    }

    /// A `tun` request (protocols 5 and 7). It is read whole before anything
    /// is touched: one that is refused costs the tunnel that runs nothing.
    private func startTunnel(_ object: [String: Any], as caller: uid_t?) -> Data {
        let request: TunRequest
        let wanted: HoldRequest?
        do {
            request = try TunRequest.parse(object)
            wanted = try HoldRequest.parse(object["hold"])
        } catch {
            return failure((error as? DaemonError)?.text ?? error.localizedDescription)
        }
        var names: String?
        if let asked = object["names"] {
            guard let address = asked as? String, HoldRequest.isAddress(address) else {
                return failure("names are asked of an address")
            }
            names = address
        }
        if let wanted, wanted.interface != request.name {
            return failure("the block is written for the tunnel's own interface, \(request.name)")
        }
        do {
            tunnels += 1
            stopTunnel()
            // The hold first, so that the routes are laid behind it. A tun that
            // asks for none is an older app's session without the switch, and
            // takes away one that stood: its line is in no rule of it.
            if let wanted {
                try hold.arm(wanted)
            } else if hold.stands {
                hold.release()
            }
            if request.socks == nil {
                child.forgetTail()
                own = try OwnTunnel.make(request)
            } else {
                try child.startHev(request, group: wanted == nil ? nil : TrafficHold.group)
                guard child.waitUntilUp(request.name, holding: request.ipv4, seconds: 5) else {
                    let tail = child.logTail
                    stopTunnel()
                    return failure("hev did not bring \(request.name) up", logTail: tail)
                }
                // What hev refuses after its tun is up (its mapdns) ends it at once.
                Thread.sleep(forTimeInterval: 0.3)
                guard child.isRunning else {
                    return failure("hev exited at once", logTail: child.logTail)
                }
            }
            // Into the tun, all but what it keeps out; before the names, which
            // are asked of an address only the tun answers.
            try routes.lay(on: request.name, holes: request.exclude, ipv6: request.ipv6 != nil)
            if let names, !SystemNames.ask(names) {
                let tail = child.logTail
                stopTunnel()
                return failure("the system did not take the tunnel as its resolver", logTail: tail)
            }
            owner = caller
            return reply([
                "ok": true,
                "state": "running",
                "pid": Int(child.pid ?? 0),
                "interface": request.name,
                "logTail": child.logTail
            ])
        } catch {
            let tail = child.logTail
            stopTunnel()
            return failure((error as? DaemonError)?.text ?? error.localizedDescription, logTail: tail)
        }
    }

    /// The engine asks for the utun (`take`), and nothing else is heard from
    /// it. True when [connection] is now the daemon's: kept open while the
    /// engine has the interface, and closed when the tunnel goes.
    ///
    /// Answered with fixed words and no look at pf: an engine asks ten times a
    /// second for a tunnel that is not there yet.
    func handOver(_ request: String, from user: uid_t?, to connection: Int32) -> Bool {
        autoreleasepool {
            lock.lock()
            defer { lock.unlock() }
            guard let payload = request.data(using: .utf8),
                  let object = try? JSONSerialization.jsonObject(with: payload) as? [String: Any],
                  object["verb"] as? String == "take", let name = object["interface"] as? String else {
                sendReply(refusal("an engine may only take the tunnel"), to: connection)
                return false
            }
            guard let own, own.name == name else {
                sendReply(refusal("there is no such tunnel", state: "idle"), to: connection)
                return false
            }
            guard let user, user == owner else {
                sendReply(refusal("the tunnel was put up by another user"), to: connection)
                return false
            }
            guard !own.taken else {
                sendReply(refusal("another engine has it"), to: connection)
                return false
            }
            return own.hand(line(["ok": true, "mtu": own.mtu, "protocol": Self.protocolVersion]), to: connection)
        }
    }

    private func refusal(_ message: String, state: String? = nil) -> Data {
        var object: [String: Any] = ["ok": false, "error": message, "protocol": Self.protocolVersion]
        if let state { object["state"] = state }
        return line(object)
    }

    private func status() -> Data {
        reply([
            "ok": true,
            "state": tunnelUp ? "running" : "idle",
            "pid": Int(child.pid ?? 0),
            "logTail": child.logTail
        ])
    }

    private var tunnelUp: Bool { child.isRunning || own != nil }

    /// The tunnel and what stands only while it runs.
    private func stopTunnel() {
        // The routes first: through a tun that is going they lead nowhere.
        routes.takeAway()
        if let tunnel = own {
            // The names before the engine is told: it must not be asked for
            // one once it has let the interface go.
            SystemNames.restore()
            tunnel.takeDown()
            own = nil
        }
        child.stop()
        SystemNames.restore()
    }

    /// The tunnel ended by itself. The system goes back to the resolver it had,
    /// at once: the one it was given answers nowhere now. The block is left
    /// exactly as it is, which is what it is for.
    private func tunnelDied() {
        lock.lock()
        defer { lock.unlock() }
        // Not when another tunnel has been started since: the key and the
        // routes are that one's. Its own routes went with its utun.
        if !tunnelUp {
            routes.takeAway()
            SystemNames.restore()
            if hold.stands && hold.passing { releaseLater() }
        }
    }

    /// Takes a passing hold away after [grace], unless a tunnel has been asked for since.
    private func releaseLater() {
        let asked = tunnels
        DispatchQueue.global().asyncAfter(deadline: .now() + grace) { [weak self] in
            guard let self else { return }
            self.lock.lock()
            defer { self.lock.unlock() }
            if asked == self.tunnels && !self.tunnelUp && self.hold.stands && self.hold.passing {
                self.hold.release()
            }
        }
    }

    /// Watches the app that asks. A session without the kill switch lives no
    /// longer than its app: killed, crashed, logged out or deleted, it leaves a
    /// Mac with its own network. Under the switch everything stays as it is.
    private func watch(_ pid: pid_t?) {
        guard let pid, pid > 1, pid != app else { return }
        app = pid
        appWatch?.cancel()
        let source = DispatchSource.makeProcessSource(identifier: pid, eventMask: .exit, queue: DispatchQueue.global())
        source.setEventHandler { [weak self] in self?.appGone(pid) }
        appWatch = source
        source.resume()
    }

    private func appGone(_ pid: pid_t) {
        lock.lock()
        defer { lock.unlock() }
        guard app == pid else { return }
        app = nil
        appWatch?.cancel()
        appWatch = nil
        if hold.stands && !hold.passing { return }
        stopTunnel()
        line.stop()
        hold.release()
    }

    private func keepsHold(_ object: [String: Any]) -> Bool {
        object["hold"] as? String == "keep"
    }

    private func replacedOnDisk() -> Bool {
        guard let launchedAs, let now = BinaryIdentity.onDisk() else { return false }
        return now != launchedAs
    }

    private func failure(_ message: String, logTail: String = "") -> Data {
        reply(["ok": false, "error": message, "logTail": logTail])
    }

    private func reply(_ object: [String: Any]) -> Data {
        var object = object
        object["protocol"] = Self.protocolVersion
        // With a tunnel up the answer is what this process loaded or took away.
        // With none it is pf's own: that is when the answer is acted on (is this
        // machine's traffic held?), and the rules can have gone without this
        // process having been told, by a hand or by another program.
        object["hold"] = tunnelUp ? hold.stands : hold.look()
        object["passing"] = hold.stands && hold.passing
        object["line"] = Int(line.pid ?? 0)
        if let kind = child.kind { object["tunnel"] = kind.rawValue }
        if own != nil { object["tunnel"] = "core" }
        object["routes"] = routes.laid.count
        return line(object)
    }

    private func line(_ object: [String: Any]) -> Data {
        let data = (try? JSONSerialization.data(withJSONObject: object))
            ?? Data("{\"ok\":false,\"error\":\"the daemon could not encode its own reply\"}".utf8)
        return data + Data("\n".utf8)
    }
}
