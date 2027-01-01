import CryptoKit
import Foundation
import os

/// Keeps a running olcRTC location's room list current, and its engine alive,
/// for as long as the tunnel is up.
///
/// The server behind an olcRTC location may move its clients between rooms
/// that live about a day: it advertises the next room in the subscription
/// (`##rooms`), retires the old one once the client has been told, and the
/// engine hops to the next room it knows. Two things make that the extension's
/// job rather than the app's. The subscription is often reachable only through
/// the tunnel, and iOS suspends the app for most of the tunnel's life, so the
/// process that can still fetch the list after a handover is this one. And an
/// engine whose every room has died ends its generation with an error; the app
/// that would restart it is asleep, so the restart has to come from here too.
///
/// Everything below runs on one serial queue, except `running`, which the
/// provider's stop flips from its own thread. The engine's own calls are
/// thread-safe; the state around them is not, and does not need to be.
///
/// ai-generated: the whole file.
final class RoomKeeper: NSObject, SessionListener, @unchecked Sendable {
    static let shared = RoomKeeper()

    /// Two refreshes closer than this are one: a client cycling through dead
    /// rooms every two seconds would otherwise turn every hop into a fetch.
    static let minRefreshInterval: TimeInterval = 15
    /// The app's own schedule does not tick while the app is suspended; this
    /// one catches whatever a handover event did not.
    static let periodicRefresh: TimeInterval = 5 * 60
    /// A fetch that failed - the tunnel was mid-hop, the server hiccuped - is
    /// tried again sooner than the next periodic pass.
    static let retryAfterFailure: TimeInterval = 30
    static let watchdogTick: TimeInterval = 3
    /// Between restarts of an engine whose rooms all died. Never gives up:
    /// where the list is only reachable through the tunnel, a restart is the
    /// only way back to one, and the rooms in the list may come alive again.
    static let restartBackoff: [TimeInterval] = [2, 4, 8, 16, 20]

    private let log = Logger(subsystem: "org.proofkit.app", category: "olcrtc-rooms")
    private let queue = DispatchQueue(label: "org.proofkit.olcrtc-rooms")
    /// Between `begin` and `stop`. Read on the queue, written by the provider
    /// thread too, hence the lock rather than the queue.
    private let runningLock = NSLock()
    private var runningFlag = false
    private var running: Bool {
        runningLock.lock()
        defer { runningLock.unlock() }
        return runningFlag
    }
    private func setRunning(_ value: Bool) {
        runningLock.lock()
        runningFlag = value
        runningLock.unlock()
    }

    // All of the following is touched only on `queue`.
    private var parameters: OlcrtcEngine.Parameters?
    /// The list the engine has now: primary first.
    private var rooms: RoomList.Parsed?
    private var sessions = 0
    /// Whether the first session of the current generation should refresh the
    /// list. Not on the initial start, where the app is awake and refreshes on
    /// Connected; yes after a restart from here, when it may well not be.
    private var firstSessionRefreshes = false
    private var lastRefresh = Date.distantPast
    private var fetching = false
    private var periodic: DispatchSourceTimer?
    private var retry: DispatchSourceTimer?
    private var watchdog: DispatchSourceTimer?
    private var restartAttempt = 0
    private var restartNotBefore = Date.distantPast

    /// Which interface the room was opened on, and whether the phone has moved.
    private var handover = RoomHandover()
    /// The room runs, or is to run, on another network than the start's.
    private var movedNetworks = false

    /// The list a fresh start begins with: what the app wrote, joined with what
    /// this process last learned for the same carrier and key. The app's copy
    /// can be older than the extension's - the app was suspended through the
    /// handovers and its file names rooms that have since been retired - and a
    /// start on a dead room with no other room to try is what these rooms are
    /// for.
    static func initialRooms(for parameters: OlcrtcEngine.Parameters) -> RoomList.Parsed {
        var extras = parameters.failoverRooms ?? []
        let serverKey = parameters.serverKey ?? ""
        // The stored rooms are under the location's server key; a remembered
        // one under its own, else that.
        let stored = Set([parameters.roomId] + extras)
        var serverKeys: [String: String] = [:]
        if let remembered = RoomMemory.load(
            carrier: parameters.carrierName,
            keyHex: parameters.keyHex,
            startHasRoomsGroup: !extras.isEmpty
        ) {
            extras += remembered.all
            serverKeys = remembered.serverKeys
        }
        for room in [parameters.roomId] + extras where stored.contains(room) || serverKeys[room] == nil {
            serverKeys[room] = serverKey
        }
        return RoomList.of(primary: parameters.roomId, extras: extras, serverKeys: serverKeys)
    }

    /// Before the engine is launched, so the first session it reports is
    /// counted. Synchronous: the engine's first event must find this state.
    func begin(parameters: OlcrtcEngine.Parameters, rooms: RoomList.Parsed) {
        queue.sync { [self] in
            self.parameters = parameters
            self.rooms = rooms
            sessions = 0
            firstSessionRefreshes = false
            restartAttempt = 0
            restartNotBefore = .distantPast
            lastRefresh = .distantPast
            movedNetworks = false
            cancelTimers()
            setRunning(true)
            OlcrtcEngine.note("room list at start (\(rooms.all.count) rooms: \(RoomDigest.list(rooms.all)))")
            NetworkDiagnostics.record("olcrtc rooms at start: \(rooms.all.count)")
        }
    }

    /// Once the engine is ready: from here the keeper watches it.
    func armed() {
        queue.async { [self] in
            guard running else { return }
            // A change of network while the room was opening is behind it.
            handover.opened()
            startTimers()
        }
    }

    /// From the provider's stop. Sets the flag first, off the queue, so a
    /// restart in flight on the queue cannot outlive the tunnel it belonged to.
    func stop() {
        setRunning(false)
        queue.async { [self] in cancelTimers() }
    }

    /// From the provider's path monitor: the interface the system routes
    /// through now, nil while it routes nowhere. The monitor starts before the
    /// engine does, so what it says is kept whether a room runs or not.
    func path(_ interface: String?, kind: RoomHandover.PathKind) {
        let now = ProcessInfo.processInfo.systemUptime
        queue.async { [self] in
            // ai-generated: keep the ordinary debounce for every other carrier and path.
            let eligible = parameters.map {
                RoomList.sameCarrier($0.carrierName, "jitsi") && $0.transportName.lowercased() == "datachannel"
            } ?? false
            handover.path(interface, now: now, kind: kind, eligible: eligible)
            // Looked at when the wait is over, and not at the watchdog's next tick.
            queue.asyncAfter(deadline: .now() + handover.delay) { [self] in moveRoomIfDue() }
        }
    }

    /// The app's copy of the list, sent while it is awake and a refresh changed
    /// it; the extension's own fetch is the same list a few minutes later.
    ///
    /// Only for the carrier the engine runs. The app matches the location
    /// before it sends, but a list for a sibling carrier - same origin, same
    /// key - that got through would reach the engine as failover rooms it
    /// cannot join and be saved in RoomMemory under this carrier, where the
    /// next start would pick it up again. So this checks too, and a list for
    /// another carrier is neither applied nor remembered.
    func apply(primary: String, extras: [String], serverKeys: [String: String], carrier: String, source: String) {
        queue.async { [self] in
            guard running, let parameters else { return }
            guard RoomList.sameCarrier(carrier, parameters.carrierName) else {
                OlcrtcEngine.note("room list from the \(source) dropped: it is for \(carrier), the engine runs \(parameters.carrierName)")
                NetworkDiagnostics.record("olcrtc rooms from the \(source) dropped: another carrier")
                return
            }
            apply(RoomList.of(primary: primary, extras: extras, serverKeys: serverKeys), source: source)
        }
    }

    // MARK: SessionListener (olc-ffi)

    /// The engine established a session: the initial one, or the one after a
    /// hop or a reconnect. Right after a handover the list holds exactly one
    /// live room until it is read again, so every session after the first
    /// refreshes it.
    func onSessionOpened(_ room: String, _ sessionId: String) {
        queue.async { [self] in
            guard running else { return }
            sessions += 1
            // A session is what a restart was for; only now does the backoff
            // start over, so an engine that dies again a second later waits
            // longer each time rather than two seconds every time.
            restartAttempt = 0
            restartNotBefore = .distantPast
            NetworkDiagnostics.record("olcrtc session opened (\(sessions == 1 ? "first of the generation" : "handover or reconnect"))")
            if sessions > 1 || firstSessionRefreshes {
                refresh(reason: "session opened in room \(RoomDigest.of(room))")
            }
        }
    }

    // MARK: - Refresh

    private func startTimers() {
        cancelTimers()
        let periodic = DispatchSource.makeTimerSource(queue: queue)
        periodic.schedule(deadline: .now() + Self.periodicRefresh, repeating: Self.periodicRefresh)
        periodic.setEventHandler { [weak self] in self?.refresh(reason: "periodic") }
        periodic.resume()
        self.periodic = periodic

        let watchdog = DispatchSource.makeTimerSource(queue: queue)
        watchdog.schedule(deadline: .now() + Self.watchdogTick, repeating: Self.watchdogTick)
        watchdog.setEventHandler { [weak self] in self?.checkEngine() }
        watchdog.resume()
        self.watchdog = watchdog
    }

    private func cancelTimers() {
        periodic?.cancel()
        periodic = nil
        retry?.cancel()
        retry = nil
        watchdog?.cancel()
        watchdog = nil
    }

    /// Pulls the subscription through the line and hands the engine the rooms
    /// it names now. The request goes into the line's own SOCKS port
    /// (`LineFetch`): a socket the extension opens by itself does not enter the
    /// tunnel. With no line running there is no request.
    private func refresh(reason: String) {
        guard running, !fetching, let parameters, OlcrtcEngine.isRunning else { return }
        guard let urlText = parameters.subscriptionUrl, let url = URL(string: urlText) else {
            NetworkDiagnostics.record("olcrtc rooms: no subscription url, nothing to refresh")
            return
        }
        guard let port = UInt16(exactly: parameters.socksPort) else { return }
        guard Date().timeIntervalSince(lastRefresh) >= Self.minRefreshInterval else { return }
        lastRefresh = Date()
        fetching = true
        OlcrtcEngine.note("room list refresh (\(reason))")
        // As the app asks for the same list: its id, its user agent and the
        // device headers (DeviceHeaders). A host that holds the list to a
        // number of devices then counts this refresh as the device the app is.
        // Asked as a browser with no id, as it was, it is turned away by a host
        // that admits only an app that names its device.
        let request = DeviceHeaders.listRequest(url: url, headers: DeviceHeaders.forListFetch(id: parameters.clientId))
        let line = LineSocks(port: port, user: parameters.socksUser, password: parameters.socksPass)
        LineFetch.get(request, through: line) { [weak self] data, response, error in
            self?.queue.async { self?.fetched(data: data, response: response, error: error) }
        }
    }

    private func fetched(data: Data?, response: URLResponse?, error: Error?) {
        fetching = false
        guard running, let parameters else { return }
        // The host turned this device away: a flag, on a 200 or on a 404 with
        // no body, and when there is a body, one placeholder line that names the
        // reason as a server. No list, so
        // nothing of it is read and the rooms held stay as they are. Nor is it
        // a hiccup to retry in 30 seconds: it holds until the provider frees a
        // place. The host is asked again at the next periodic refresh, or when
        // a handover opens a session; a retry left from an earlier failure is
        // dropped.
        if let refusal = DeviceHeaders.refusal(answer: response, error: error) {
            retry?.cancel()
            retry = nil
            OlcrtcEngine.note("room list refresh refused (\(refusal.flag))\(refusal.reason.map { ": \($0)" } ?? "") - rooms kept")
            NetworkDiagnostics.record("olcrtc rooms refresh refused \(refusal.flag)")
            return
        }
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard error == nil, (200..<300).contains(status), let data, let body = String(data: data, encoding: .utf8) else {
            OlcrtcEngine.note("room list refresh failed (status \(status)\(error.map { ": \($0.localizedDescription)" } ?? ""))")
            NetworkDiagnostics.record("olcrtc rooms refresh failed status=\(status)")
            scheduleRetry()
            return
        }
        // A list that answers encrypted (`crypt=1`, the way the app hands its
        // lists out) is opened with the key the app handed over for it, as the
        // app's own fetch opens it. An answer that does not open is no list:
        // the rooms are kept, and not a word of the answer is logged.
        let crypt = parameters.listKey.flatMap(ListCrypt.init(master:))
        guard case .text(let text) = RoomList.read(body, open: crypt.map { $0.open }) else {
            OlcrtcEngine.note(crypt == nil
                ? "room list refresh: the answer is not a list (an encrypted one needs the list key, which this start has not) - rooms kept"
                : "room list refresh: the answer did not open as an encrypted list (another key, or damaged) - rooms kept")
            NetworkDiagnostics.record("olcrtc rooms refresh: \(crypt == nil ? "not a list" : "encrypted list did not open")")
            return
        }
        guard let parsed = RoomList.parse(text, keyHex: parameters.keyHex, carrier: parameters.carrierName) else {
            OlcrtcEngine.note("room list refresh: the subscription has no line with this location's carrier and key")
            NetworkDiagnostics.record("olcrtc rooms refresh: carrier+key not in subscription")
            return
        }
        apply(parsed, source: "subscription")
    }

    private func scheduleRetry() {
        retry?.cancel()
        let retry = DispatchSource.makeTimerSource(queue: queue)
        retry.schedule(deadline: .now() + Self.retryAfterFailure)
        retry.setEventHandler { [weak self] in
            self?.lastRefresh = .distantPast
            self?.refresh(reason: "retry")
        }
        retry.resume()
        self.retry = retry
    }

    /// Hands the engine a list. It takes effect at the engine's next hop; the
    /// live session is untouched, which is the whole point of a live update.
    private func apply(_ next: RoomList.Parsed, source: String) {
        guard let parameters else { return }
        if next == rooms {
            OlcrtcEngine.note("room list unchanged (\(next.all.count) rooms, \(source))")
            return
        }
        do {
            try OlcrtcEngine.applyRooms(next)
        } catch {
            OlcrtcEngine.note("room list rejected by the engine: \(error.localizedDescription)")
            return
        }
        rooms = next
        RoomMemory.save(next, carrier: parameters.carrierName, keyHex: parameters.keyHex)
        // Digests, not a bare count: a handover only works when the standby
        // the server advertised is in here, and a count cannot tell "the
        // standby is missing" from "there is one". Not the ids either - see
        // RoomDigest.
        OlcrtcEngine.note("room list refreshed (\(next.all.count) rooms: \(RoomDigest.list(next.all))) - live, no restart")
        NetworkDiagnostics.record("olcrtc rooms refreshed: \(next.all.count) (\(source))")
    }

    // MARK: - Another network

    /// Opens the room again on the network the phone has moved to. The old path
    /// is dead or about to be, and the engine would find that out by silence.
    /// On the queue, so never beside the watchdog's restart, and not before the
    /// watchdog runs: until then the provider's own start waits for the engine.
    /// A relaunch that fails leaves an engine that is down, which is the
    /// watchdog's to restart.
    private func moveRoomIfDue() {
        guard running, watchdog != nil, let rooms, handover.isDue(now: ProcessInfo.processInfo.systemUptime) else { return }
        // Read before the launch: a change while it runs is a change from this one.
        let budget = handover.stopBudgetMillis
        handover.opened()
        movedNetworks = true
        sessions = 0
        firstSessionRefreshes = true
        OlcrtcEngine.note("the phone is on another network - the room is opened again")
        do {
            NetworkDiagnostics.record("olcrtc handover begin fast=\(budget != nil)")
            try OlcrtcEngine.relaunch(rooms: rooms, onAnotherNetwork: true, stopBudget: budget)
            NetworkDiagnostics.record("olcrtc room moved to the new network")
        } catch {
            OlcrtcEngine.note("the room did not open on the new network: \(error.localizedDescription)")
            NetworkDiagnostics.record("olcrtc room did not open on the new network")
        }
        // A stop that landed just before the new engine started found only the
        // old one to end.
        if !running { OlcrtcEngine.stop() }
    }

    // MARK: - Watchdog

    /// An engine whose generation ended - every room it knew was tried once and
    /// none held - is started again over the rooms known now, with a backoff.
    /// hev keeps the tun throughout; apps see their connections fail until the
    /// SOCKS port is back, which is what they would see on Android too.
    private func checkEngine() {
        guard running, !OlcrtcEngine.isRunning, let rooms else { return }
        guard Date() >= restartNotBefore else { return }
        restartAttempt += 1
        let delay = Self.restartBackoff[min(restartAttempt, Self.restartBackoff.count) - 1]
        restartNotBefore = Date().addingTimeInterval(delay)
        OlcrtcEngine.note("engine is down - restart \(restartAttempt) over \(rooms.all.count) rooms")
        NetworkDiagnostics.record("olcrtc engine down; restart \(restartAttempt)")
        sessions = 0
        firstSessionRefreshes = true
        // Read again right before the launch: a stop that landed while the
        // lines above ran must not be followed by an engine that outlives it.
        guard running else { return }
        do {
            try OlcrtcEngine.relaunch(rooms: rooms, onAnotherNetwork: movedNetworks)
            // The backoff is not reset here but in onSessionOpened: a restart
            // has only worked once a session came of it.
            NetworkDiagnostics.record("olcrtc engine restarted")
        } catch {
            OlcrtcEngine.note("restart \(restartAttempt) failed: \(error.localizedDescription); next in \(Int(delay))s")
        }
    }
}

/// A room id in a log line, as the first eight hex digits of its SHA-256.
///
/// A room id is the address of a meeting: with it a stranger joins the same
/// conference. olcrtc.log and the app's log both go into the diagnostics the
/// user exports and sends, so the id itself never goes there - the engine
/// writes it nowhere either. The digest keeps what the line is for: it is
/// stable, so a standby appearing, a list that did not change, and the app's
/// list matching the extension's are all still visible.
///
/// ai-generated: the whole type.
enum RoomDigest {
    static func of(_ room: String) -> String {
        SHA256.hash(data: Data(room.utf8)).prefix(4).map { String(format: "%02x", $0) }.joined()
    }

    static func list(_ rooms: [String]) -> String {
        rooms.map(of).joined(separator: ", ")
    }
}

/// The last room list this process learned, kept in the App Group so the next
/// start - possibly from an app whose copy is older - can begin with it.
///
/// Keyed by carrier and key, as RoomList groups: one origin's Telemost, WB
/// Stream and SaluteJazz locations share a key, and a list learned under one
/// of them is no use to the others. Which start a record belongs to is decided
/// in RoomMemoryRecord, a file of its own so its test needs neither CryptoKit
/// nor the App Group.
///
/// ai-generated: the whole type.
enum RoomMemory {
    private static let file = FileManager.default
        .containerURL(forSecurityApplicationGroupIdentifier: "group.org.proofkit.app")?
        .appendingPathComponent("olcrtc-rooms.json")

    /// The key is stored as a digest: the file names rooms, which are not
    /// secret on their own, and it must not be a second copy of the key.
    private static func digest(_ keyHex: String) -> String {
        SHA256.hash(data: Data(keyHex.lowercased().utf8)).map { String(format: "%02x", $0) }.joined()
    }

    /// `startHasRoomsGroup`: the app's list for this start carries a `##rooms`
    /// group - see RoomMemoryRecord.rooms for why a record from the key-only
    /// build is kept for those starts alone.
    static func load(carrier: String, keyHex: String, startHasRoomsGroup: Bool) -> RoomList.Parsed? {
        guard let file, let data = try? Data(contentsOf: file),
              let record = try? JSONDecoder().decode(RoomMemoryRecord.self, from: data)
        else { return nil }
        return record.rooms(
            carrier: carrier,
            keyDigest: digest(keyHex),
            startHasRoomsGroup: startHasRoomsGroup,
            now: Date().timeIntervalSince1970
        )
    }

    static func save(_ rooms: RoomList.Parsed, carrier: String, keyHex: String) {
        guard let file else { return }
        let record = RoomMemoryRecord(
            key: digest(keyHex),
            carrier: RoomList.normalizedCarrier(carrier),
            primary: rooms.primary,
            extras: rooms.extras,
            at: Date().timeIntervalSince1970,
            serverKeys: rooms.serverKeys
        )
        if let data = try? JSONEncoder().encode(record) {
            try? SecretFile.write(data, to: file)
        }
    }
}
