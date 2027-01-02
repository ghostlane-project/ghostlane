import Darwin
import Network
import NetworkExtension
import os

/// The tunnel extension: one tun, and one engine of ghostlane-core for what
/// comes out of it (`TunArrangement`, decided once per start from the files
/// the app wrote):
///
///   * core.json: xray-rust's core (`CoreEngine`) serves the tun itself, runs
///     every kind of line the app's builder writes (Reality, WebTunnel,
///     Hysteria2, Trojan, Shadowsocks, VMess, VLESS over TLS and the rest),
///     answers the tun's DNS through its own `dns` outbound and applies the
///     Bypass Russia rules;
///   * olcrtc.json: the Rust olcRTC client (`OlcrtcEngine`) on a loopback
///     SOCKS port, or, for a line the app marked as the external module's (a
///     provider the app does not carry), that module when the build has one
///     (`ExtEngine`), with hev-socks5-tunnel in front of either.
///
/// A line whose server is named by a hostname has its name resolved here,
/// outside the tunnel and before its settings go on, and the address
/// written into core.json (`HostPin`).
///
/// A core whose server falls silent is started anew on another server of the
/// same country, behind the same tun (`LineKeeper`). So is the engine when the
/// app wrote another line while the tunnel is up (`replaceLine`).
///
/// No Go since step C of ghostlane-rust-core: no sing-box, no Xray, no Go
/// olcRTC, one Rust library with one runtime (one worker on iOS), one
/// allocator and one byte budget. The app refuses a line it writes neither
/// file for before it asks for the tunnel; a start with neither file is
/// refused here, with the reason in stage.txt.
class PacketTunnelProvider: NEPacketTunnelProvider {

    private let log = Logger(subsystem: "org.proofkit.app", category: "tunnel")

    /// Shared with the app, which writes here the one file a start is decided
    /// by (core.json or olcrtc.json, read below) and the files the extension
    /// keeps for the app (stage.txt, the memory record). Without it there is
    /// nothing to start from, so a missing App Group fails the start.
    private static let appGroup = "group.org.proofkit.app"

    /// Watches for the device changing network underneath the tunnel.
    ///
    /// Without this a Wi-Fi to cellular handover is noticed only when a
    /// connection finally fails, which to a user looks like the VPN randomly
    /// breaking. The core rebuilds its connections once told the ground
    /// moved (`CoreEngine.resetNetwork`); olcRTC re-dials on its own.
    ///
    /// It also says which interface the system routes through, and every
    /// outbound socket is pinned to that one when it can be (#58), so it runs
    /// from the first line of `startTunnel`, before any engine dials.
    private let pathMonitor = NWPathMonitor()
    private let paths = DispatchQueue(label: "org.proofkit.path")

    /// Where the app's requests to change the line are worked, one at a time.
    private let reloads = DispatchQueue(label: "org.proofkit.reload")

    /// What the tunnel was brought up with, for a change of line in place.
    private struct Up {
        var arrangement: TunArrangement
        let resolvers: [String]
        let container: URL
    }

    private let stateLock = NSLock()
    private var up: Up?
    private var stopping = false

    private var isStopping: Bool {
        stateLock.lock()
        defer { stateLock.unlock() }
        return stopping
    }

    private func setUp(_ value: Up?) {
        stateLock.lock()
        up = value
        stateLock.unlock()
    }

    /// Progress written where the app can read it.
    ///
    /// The extension's log lines never reach the person debugging this, so a
    /// breadcrumb that survives the process dying is worth more than a perfect
    /// log nobody sees: whatever stage is on screen when it dies is the stage
    /// that killed it.
    private func mark(_ stage: String) {
        log.info("stage: \(stage, privacy: .public)")
        // Stamped onto the memory trace too, so the footprint curve can be read
        // against the stage it was climbing during.
        MemoryWatch.mark(stage)
        guard let container = FileManager.default.containerURL(
            forSecurityApplicationGroupIdentifier: Self.appGroup
        ) else { return }
        try? Data(stage.utf8).write(to: container.appendingPathComponent("stage.txt"))
    }

    private static func failure(_ reason: String) -> NSError {
        NSError(domain: "org.proofkit.tunnel", code: 10,
                userInfo: [NSLocalizedDescriptionKey: reason])
    }

    override func startTunnel(
        options: [String: NSObject]?,
        completionHandler: @escaping (Error?) -> Void
    ) {
        log.info("startTunnel")
        NetworkDiagnostics.reset()
        NetworkDiagnostics.record("start os=\(ProcessInfo.processInfo.operatingSystemVersionString)")
        // What the system was told of this tunnel. In 1.0.561 it held the
        // routes, nothing got through, and no trace said which profile it was.
        let told = protocolConfiguration
        NetworkDiagnostics.record("profile all=\(told.includeAllNetworks) lan=\(told.excludeLocalNetworks) routes=\(told.enforceRoutes)")
        // A process can outlive a session: nothing from the last one's path
        // or pins is evidence about this one.
        TunPlatform.noteSystemPath([])
        TunPlatform.invalidatePinCache()
        PhoneNetwork.note(nil)
        // Before any engine starts, not once it is ready: the path's first
        // answer is what pins the engine's first dials (#58). It arrives on
        // the monitor's queue while the tunnel settings are being applied.
        // Until it has, the pin falls back to its own probe.
        startWatchingNetworkChanges()
        TunPlatform.tracePhysicalInterfaces("before-tun")
        // First thing, so the sentinel the app leaves in stage.txt is replaced
        // the moment this process runs a line of its own. Anything the app reads
        // back after this belongs to this attempt; the sentinel surviving means
        // the extension never got here at all, which is a different fault with a
        // different fix.
        mark("startTunnel")

        if let container = FileManager.default.containerURL(
            forSecurityApplicationGroupIdentifier: Self.appGroup
        ) {
            log.info("app group reachable at \(container.path, privacy: .public)")
        } else {
            // Not fatal here — the passthrough needs no config — but it would be
            // fatal later, so say so while the cause is still obvious.
            log.error("app group \(Self.appGroup, privacy: .public) is NOT reachable")
        }

        guard let container = FileManager.default.containerURL(
            forSecurityApplicationGroupIdentifier: Self.appGroup
        ) else {
            completionHandler(Self.failure("app group unavailable"))
            return
        }

        // Before any core is loaded, so the first sample is the extension with
        // nothing in it and the climb afterwards is attributable. The record
        // outlives the process; that is the whole point of it. See MemoryWatch.
        MemoryWatch.start(container: container)
        MemoryPressure.start()

        // Before the tunnel's settings go on: from then on the system resolver
        // is our own tun, and the servers of the network underneath can no
        // longer be read. For every transport now, not only olcRTC — under
        // Bypass Russia the config wants one of them too. Counted rather than
        // listed in the trace — they are the network's addresses, and the
        // trace keeps to interface names.
        let resolvers = ResolverSnapshot.servers()
        NetworkDiagnostics.record("resolvers from the network: \(resolvers.count)")

        let line = Self.readLine(in: container)
        let written = line.written, olcrtc = line.olcrtc, arrangement = line.arrangement
        NetworkDiagnostics.record("arrangement: \(arrangement.engineLabel)")
        if case .refused(let reason) = arrangement {
            mark("failed: \(reason)")
            completionHandler(Self.failure(reason))
            return
        }
        let coreConfig: String?
        switch Self.pinned(arrangement: arrangement, written: written, resolvers: resolvers) {
        case .success(let config):
            coreConfig = config
        case .failure(let refusal):
            mark("failed: \(refusal.localizedDescription)")
            completionHandler(refusal)
            return
        }
        // Applied before the engine starts, so there is a descriptor to take.
        let dns = TunPlatform.Tun.resolvers(hevAnswers: arrangement.hevAnswersNames)
        setTunnelNetworkSettings(TunPlatform.tunnelSettings(dns: dns)) { [weak self] error in
            if let error {
                NetworkDiagnostics.record("tunnel settings failed domain=\((error as NSError).domain) code=\((error as NSError).code)")
                self?.log.error("tunnel settings rejected: \(error.localizedDescription, privacy: .public)")
                completionHandler(error)
                return
            }
            TunPlatform.tracePhysicalInterfaces("after-tun")
            self?.startEngine(
                arrangement: arrangement,
                coreConfig: coreConfig,
                written: written,
                olcrtc: olcrtc,
                resolvers: resolvers,
                container: container,
                completionHandler: completionHandler
            )
        }
    }

    private func startEngine(
        arrangement: TunArrangement,
        coreConfig: String?,
        written: String?,
        olcrtc: OlcrtcEngine.Parameters?,
        resolvers: [String],
        container: URL,
        completionHandler: @escaping (Error?) -> Void
    ) {
        do {
            // hev logs to stderr; so does the core's runtime when it panics.
            // engine.log in the group is where the app reads both.
            let enginelog = container.appendingPathComponent("engine.log").path
            if freopen(enginelog, "w", stderr) == nil {
                NetworkDiagnostics.record("engine log unavailable errno=\(errno)")
            }
            switch arrangement {
            case .core(let socks):
                let tun = try CoreEngine.Tun(fd: tunDescriptor(), mtu: TunPlatform.Tun.mtu)
                let config = try startCore(coreConfig: coreConfig, written: written, resolvers: resolvers, container: container, tun: tun)
                tunUp(arrangement, fd: tun.fd)
                keepLine(config: config, written: written ?? config, socks: socks, resolvers: resolvers, container: container)
            case .engineBehindHev(.core, let socks):
                // The engine first, on its SOCKS port: hev forwards to that
                // port, and a connection to a port nobody listens on fails
                // rather than waits.
                let config = try startCore(coreConfig: coreConfig, written: written, resolvers: resolvers, container: container)
                try startHev(socks: socks, arrangement: arrangement)
                keepLine(config: config, written: written ?? config, socks: socks, resolvers: resolvers, container: container)
            case .engineBehindHev(.olcrtc, let socks):
                try startRoom(olcrtc, resolvers: resolvers)
                try startHev(socks: socks, arrangement: arrangement)
            case .engineBehindHev(.ext, let socks):
                guard let olcrtc else { throw Self.failure("no olcRTC parameters for a start of the external module") }
                mark("ext")
                try ExtEngine.start(olcrtc, socks: socks, container: container) { [weak self] sentence in
                    self?.lineEnded(sentence)
                }
                try startHev(socks: socks, arrangement: arrangement)
            case .refused(let reason):
                throw Self.failure(reason)
            }
            NetworkDiagnostics.record("core memory at ready: \(memoryStats())")
            setUp(Up(arrangement: arrangement, resolvers: resolvers, container: container))
            completionHandler(nil)
            watchStart(container: container)
        } catch {
            mark("failed: \(error.localizedDescription)")
            // The tun's owner first, as in stopTunnel: hev stops reading the
            // descriptor before the engine it forwards to goes away.
            HevTunnel.stop()
            CoreEngine.stop()
            CoreEngine.letGoOfTun()
            OlcrtcEngine.stop()
            ExtEngine.stop()
            completionHandler(error)
        }
    }

    /// The two files a start is decided by, and what they decide. Each file is
    /// present only for the line that needs it, and the app deletes the other,
    /// so a stale file cannot start a second engine behind a tunnel that does
    /// not use it.
    private static func readLine(
        in container: URL
    ) -> (written: String?, olcrtc: OlcrtcEngine.Parameters?, arrangement: TunArrangement) {
        let written = try? String(contentsOf: container.appendingPathComponent("core.json"), encoding: .utf8)

        let olcrtcURL = container.appendingPathComponent("olcrtc.json")
        let olcrtc = (try? Data(contentsOf: olcrtcURL))
            .flatMap { try? JSONDecoder().decode(OlcrtcEngine.Parameters.self, from: $0) }

        // A line for the external module listens with a login made up here,
        // for this start: the module demands it and hev sends it.
        let externalModule = olcrtc?.externalModule == true
        let extLogin = externalModule ? ExtModule.freshLogin() : nil

        // What stands behind the tun, decided once: hev's UDP mode and the
        // start path both come from this, so the two cannot disagree.
        let arrangement = TunArrangement.decide(
            coreConfig: written,
            olcrtcSocks: olcrtc.map {
                LoopbackSocks(
                    port: $0.socksPort,
                    username: extLogin?.user ?? $0.socksUser,
                    password: extLogin?.pass ?? $0.socksPass
                )
            },
            externalModule: externalModule
        )
        return (written, olcrtc, arrangement)
    }

    /// The core's config with its server's address written in.
    ///
    /// A line whose server is named by a hostname: core.json was written for a
    /// placeholder and names the server at its head (IosCore.handOver in the
    /// app). The core would ask the system's resolver, which from the tunnel's
    /// settings on is the tunnel itself, so the name is asked here, of the
    /// network's own resolver, or of one that knows it, from a socket pinned to
    /// the physical interface, and its address written in (HostPin). A name
    /// that does not resolve fails the start with the app's sentence, which
    /// names the line. A config without the head is started as written.
    private static func pinned(
        arrangement: TunArrangement, written: String?, resolvers: [String]
    ) -> Result<String?, NSError> {
        guard arrangement.isCore, let written else { return .success(written) }
        let servers = DirectResolver.all(resolvers)
        let pin: @Sendable (Int32) -> Bool = { TunPlatform.pinToPhysicalInterface($0) }
        switch HostPin.apply(
            to: written,
            lookup: { HostPin.lookup($0, servers: servers, pin: pin) },
            routes: { HostPin.routes($0, pin: pin) }
        ) {
        case .unchanged:
            return .success(written)
        case .pinned(let pinned, let ipv6):
            // The family, never the address: the trace keeps to names of
            // interfaces.
            NetworkDiagnostics.record("server name resolved outside the tunnel: an \(ipv6 ? "IPv6" : "IPv4") address")
            return .success(pinned)
        case .refused(let reason):
            NetworkDiagnostics.record("server name not resolved outside the tunnel")
            return .failure(Self.failure(reason))
        }
    }

    /// Starts the core and returns the config it runs. `tun` is the tun it is
    /// to serve; a core that follows another has that one's.
    private func startCore(
        coreConfig: String?, written: String?, resolvers: [String], container: URL, tun: CoreEngine.Tun? = nil
    ) throws -> String {
        guard let coreConfig, !coreConfig.isEmpty else { throw Self.failure("no core.json for a Rust core start") }
        mark("core")
        // Under Bypass Russia core.json carries the direct resolver
        // placeholder; only this process can fill it in. A no-op for a config
        // without it.
        let config = DirectResolver.substitute(in: coreConfig, resolvers: resolvers)
        try CoreEngine.start(
            configJSON: config,
            geodata: container.appendingPathComponent(CoreEngine.geodataFolder),
            tun: tun
        )
        // Of the file as the app wrote it, before a server's address or a
        // resolver was written in: that is the text the app knows.
        GroupsSteering.begins(config: written ?? coreConfig)
        GroupsSteering.restore(GroupsChoices.read(in: container))
        return config
    }

    private func startRoom(_ olcrtc: OlcrtcEngine.Parameters?, resolvers: [String]) throws {
        guard let olcrtc else { throw Self.failure("no olcRTC parameters for an olcRTC start") }
        mark("olcrtc")
        try OlcrtcEngine.start(olcrtc, resolvers: resolvers)
    }

    private func keepLine(config: String, written: String, socks: LoopbackSocks, resolvers: [String], container: URL) {
        LineKeeper.shared.begin(
            config: config, written: written, port: socks.port, resolvers: resolvers, container: container
        ) {
            if HevTunnel.isRunning {
                let stats = HevTunnel.stats()
                return SilenceWatch.Counters(txPackets: stats.txPackets, txBytes: stats.txBytes, rxBytes: stats.rxBytes)
            }
            let traffic = CoreEngine.traffic()
            return SilenceWatch.Counters(txPackets: traffic.txPackets, txBytes: traffic.txBytes, rxBytes: traffic.rxBytes)
        }
    }

    /// Puts the line the app has just written in the running one's place, with
    /// the tun left as it is, and hev where it is in front: the phone's traffic
    /// stays the tunnel's throughout, and waits until the new engine answers.
    ///
    /// "ok"; "restart" when this tunnel cannot take the line and the app has
    /// to stop it and start another; "failed: …" when the new engine would not
    /// start, which the app answers the same way.
    private func replaceLine() -> String {
        stateLock.lock()
        let was = stopping ? nil : up
        stateLock.unlock()
        guard var was else { return "restart" }
        if case .engineBehindHev = was.arrangement, !HevTunnel.isRunning { return "restart" }
        let line = Self.readLine(in: was.container)
        guard was.arrangement.canBeReplaced(by: line.arrangement), let socks = line.arrangement.socks else {
            NetworkDiagnostics.record("another line needs another tunnel: \(line.arrangement.engineLabel)")
            return "restart"
        }
        // Asked while the old line still runs: a name that does not resolve
        // leaves it running.
        let coreConfig: String?
        switch Self.pinned(arrangement: line.arrangement, written: line.written, resolvers: was.resolvers) {
        case .success(let config): coreConfig = config
        case .failure(let refusal): return "failed: \(refusal.localizedDescription)"
        }
        reasserting = true
        defer { reasserting = false }
        NetworkDiagnostics.record("changing the line behind the tunnel")
        // The old engine is gone before the new one starts: the extension has
        // about 50 MB, which is not room for two.
        LineKeeper.shared.end()
        LineKeeper.shared.drain()
        CoreEngine.stop()
        OlcrtcEngine.stop()
        do {
            var config: String?
            if line.arrangement.isCore {
                config = try startCore(coreConfig: coreConfig, written: line.written, resolvers: was.resolvers, container: was.container)
            } else {
                try startRoom(line.olcrtc, resolvers: was.resolvers)
            }
            // A stop that came while the engine was starting found nothing to
            // end.
            if isStopping {
                CoreEngine.stop()
                OlcrtcEngine.stop()
                return "restart"
            }
            if let config {
                keepLine(config: config, written: line.written ?? config, socks: socks, resolvers: was.resolvers, container: was.container)
            }
            was.arrangement = line.arrangement
            setUp(was)
            mark("ready")
            NetworkDiagnostics.record("core memory after the change: \(memoryStats())")
            return "ok"
        } catch {
            mark("failed: \(error.localizedDescription)")
            CoreEngine.stop()
            OlcrtcEngine.stop()
            return "failed: \(error.localizedDescription)"
        }
    }

    /// The external module's line ended after it was ready (`ExtEngine`):
    /// the tunnel ends with the module's sentence. The system calls
    /// `stopTunnel` next, which stops hev and frees the module's handle; never
    /// from the module's own thread, which this is not.
    private func lineEnded(_ sentence: String) {
        mark("failed: \(sentence)")
        cancelTunnelWithError(Self.failure(sentence))
    }

    /// hev takes the tun and forwards everything to `socks`, where the engine
    /// is already listening.
    private func startHev(socks: LoopbackSocks, arrangement: TunArrangement) throws {
        mark("hev")
        let fd = try tunDescriptor()
        let answers = arrangement.hevAnswersNames
        let resolvers = TunPlatform.Tun.resolvers(hevAnswers: answers)
        try HevTunnel.start(
            socks: socks,
            mtu: TunPlatform.Tun.mtu,
            udp: arrangement.hevUdp,
            namesAt: answers ? resolvers.first : nil,
            tunFd: fd
        )
        tunUp(arrangement, fd: fd)
    }

    private func tunDescriptor() throws -> Int32 {
        guard let fd = TunDescriptor.find(in: packetFlow) else {
            throw Self.failure("no descriptor behind packetFlow")
        }
        return fd
    }

    /// Everything runs. Last on every path.
    private func tunUp(_ arrangement: TunArrangement, fd: Int32) {
        let engine = arrangement.engineLabel
        let answers = arrangement.hevAnswersNames
        let dns = TunPlatform.Tun.resolvers(hevAnswers: answers).joined(separator: ",") + (answers ? " answered by hev" : "")
        let port = arrangement.socks?.port ?? 0
        NetworkDiagnostics.record("tun up: engine=\(engine) socks=127.0.0.1:\(port) mtu=\(TunPlatform.Tun.mtu) fd=\(fd) dns=\(dns)")
        mark("ready")
        log.info("tun up, engine=\(engine, privacy: .public)")
    }

    /// A tunnel that holds every network and is given none by iOS ends itself,
    /// for iOS to bring up the next (`StartWatch`). Only under the kill switch,
    /// whose profile is the one this was seen with, and only where the rule is
    /// up by which the next start comes by itself: without it the VPN would go
    /// off, and the phone's traffic out beside it.
    private func watchStart(container: URL) {
        guard protocolConfiguration.includeAllNetworks, ProfileFlags.comesBack(protocolConfiguration) else { return }
        lookAtStart(StartWatch(began: ProcessInfo.processInfo.systemUptime), container: container)
    }

    private func lookAtStart(_ watch: StartWatch, container: URL) {
        paths.asyncAfter(deadline: .now() + StartWatch.interval) { [weak self] in
            guard let self, !self.isStopping else { return }
            let now = ProcessInfo.processInfo.systemUptime
            switch watch.finding(hasNetwork: PhoneNetwork.isUsable == true, hasRoute: TunPlatform.hasWayOut(), at: now) {
            case .done:
                return
            case .wait:
                self.lookAtStart(watch, container: container)
            case .held:
                TunPlatform.tracePhysicalInterfaces("held")
                guard StartWatch.mayStartAnew(in: container, at: Date().timeIntervalSince1970) else {
                    NetworkDiagnostics.record("iOS gives the tunnel no network; it was started anew for that already")
                    return
                }
                NetworkDiagnostics.record("iOS gives the tunnel no network; ending it for a new start")
                self.cancelTunnelWithError(Self.failure("iOS gave the tunnel no network; it starts again"))
            }
        }
    }

    private func startWatchingNetworkChanges() {
        var lastInterface: String?
        pathMonitor.pathUpdateHandler = { [weak self] path in
            // Record before the existing early return: availableInterfaces.first
            // can stay unchanged even when the usable path or family changes.
            let interfaces = path.availableInterfaces.map { "\($0.name):\($0.type)" }.joined(separator: ",")
            let why = path.status == .satisfied ? "" : " reason=\(path.unsatisfiedReason)"
            NetworkDiagnostics.record("path status=\(path.status)\(why) wifi=\(path.usesInterfaceType(.wifi)) cellular=\(path.usesInterfaceType(.cellular)) ipv4=\(path.supportsIPv4) ipv6=\(path.supportsIPv6) interfaces=\(interfaces)")
            PhoneNetwork.note(path.status == .satisfied)
            // Before anything else: whatever moved, the next socket should look
            // at the interfaces afresh rather than trust a pin from before it,
            // and should prefer the one the system itself now routes through.
            TunPlatform.noteSystemPath(path.status == .satisfied ? path.availableInterfaces.map(\.name) : [])
            TunPlatform.invalidatePinCache()
            let current = path.availableInterfaces.first?.name
            // Every change: a gap in the network that ends on the interface
            // named during the gap is no change of `current`.
            // A room is moved sooner when its Wi-Fi is gone and mobile data alone
            // is there (RoomHandover); every other change is waited out.
            let wifi = path.usesInterfaceType(.wifi)
            let cellular = path.usesInterfaceType(.cellular)
            let kind: RoomHandover.PathKind
            if path.status == .unsatisfied && wifi {
                kind = .wifiLost
            } else if path.status == .satisfied && wifi && !cellular && path.availableInterfaces.first?.type == .wifi {
                kind = .wifi
            } else if path.status == .satisfied && cellular && !wifi && path.availableInterfaces.first?.type == .cellular {
                kind = .cellular
            } else {
                kind = .other
            }
            RoomKeeper.shared.path(path.status == .satisfied ? current : nil, kind: kind)
            LineKeeper.shared.path(usable: path.status == .satisfied)
            guard current != lastInterface else { return }
            lastInterface = current
            guard self != nil else { return }
            if CoreEngine.isRunning {
                // The core closes what it holds on the old path; the tun stays,
                // the apps' connections end at it and they dial again.
                let closed = CoreEngine.resetNetwork()
                NetworkDiagnostics.record("network changed; the tun stays, the core reset \(closed) connection(s)")
            } else if HevTunnel.isRunning {
                // A room behind hev is opened again on the network the phone
                // is on now, once that one has stayed (RoomHandover).
                NetworkDiagnostics.record("network changed; hev keeps its tun, the room follows")
            }
        }
        pathMonitor.start(queue: paths)
    }

    override func stopTunnel(
        with reason: NEProviderStopReason,
        completionHandler: @escaping () -> Void
    ) {
        log.info("stopTunnel reason=\(reason.rawValue, privacy: .public)")
        NetworkDiagnostics.record("stop reason=\(reason.rawValue)")
        pathMonitor.cancel()
        stateLock.lock()
        stopping = true
        up = nil
        stateLock.unlock()
        // Before anything it may be starting or asking is taken from under it.
        LineKeeper.shared.end()
        // The tun's owner first: hev stops reading the descriptor before the
        // engine it forwards to goes away.
        HevTunnel.stop()
        CoreEngine.stop()
        CoreEngine.letGoOfTun()
        OlcrtcEngine.stop()
        ExtEngine.stop()
        MemoryPressure.stop()
        // Last, so a stop that is itself slow or fatal is still on the trace.
        MemoryWatch.stop()
        completionHandler()
    }

    /// The app can talk to a running tunnel through this. "reload": the files of
    /// another line are written, take them up (`replaceLine`). And the room list of the olcRTC location, when a subscription refresh in the
    /// app changed it (see RoomKeeper), with the carrier it is for. "groups":
    /// the running session's groups are asked about or steered (`GroupsAsk`).
    /// Anything else - a list without a carrier included - is answered with
    /// nothing, which is how an app learns that this build cannot do it.
    override func handleAppMessage(
        _ messageData: Data,
        completionHandler: ((Data?) -> Void)?
    ) {
        guard let message = try? JSONSerialization.jsonObject(with: messageData) as? [String: Any] else {
            completionHandler?(nil)
            return
        }
        if message["type"] as? String == "reload" {
            let answer = completionHandler
            reloads.async { [self] in
                answer?(Data(replaceLine().utf8))
            }
            return
        }
        if let ask = GroupsAsk.read(message) {
            guard let completionHandler else { return }
            // Orders by another session's tags would steer the wrong groups.
            if let running = GroupsSteering.session, GroupsAsk.isForAnother(message, running: running) {
                completionHandler(Data(GroupsAsk.another(running: running).utf8))
                return
            }
            let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: Self.appGroup)
            GroupsSteering.answer(ask, container: container, reply: completionHandler)
            return
        }
        guard message["type"] as? String == "olcrtc-rooms",
              let carrier = message["carrierName"] as? String, !carrier.isEmpty,
              let primary = message["primaryRoom"] as? String, !primary.isEmpty
        else {
            completionHandler?(nil)
            return
        }
        let extras = message["failoverRooms"] as? [String] ?? []
        let serverKeys = message["serverKeys"] as? [String: String] ?? [:]
        RoomKeeper.shared.apply(primary: primary, extras: extras, serverKeys: serverKeys, carrier: carrier, source: "app")
        completionHandler?(Data("ok".utf8))
    }
}
