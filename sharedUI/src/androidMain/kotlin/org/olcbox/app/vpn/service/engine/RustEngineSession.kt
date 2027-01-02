package org.olcbox.app.vpn.service.engine

import android.net.Network
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.olcbox.app.crypt.CryptCodec
import org.olcbox.app.data.datasource.createProxyHttpClient
import org.olcbox.app.data.datasource.withProxyAuthentication
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.log.LogScrubber
import org.olcbox.app.data.sets.AndroidProviderSets
import org.olcbox.app.net.HandedRouting
import org.olcbox.app.net.IosCore
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.OlcrtcDirectRules
import org.olcbox.app.net.OlcrtcDtls
import org.olcbox.app.net.ReadyRouting
import org.olcbox.app.net.Routing
import org.olcbox.app.net.ready
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.TransportProbe
import org.olcbox.app.net.XrayConfig
import org.olcbox.app.net.XrayGeodata
import org.olcbox.app.net.withSetsHanded
import org.olcbox.app.net.core.CoreBlockedOnly
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.core.CoreConfig
import org.olcbox.app.net.core.CoreInbound
import org.olcbox.app.net.core.tell
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.GroupsSession
import org.olcbox.app.net.core.ProgramSupport
import org.olcbox.app.net.core.CoreLines
import org.olcbox.app.net.core.CoreSupport
import org.olcbox.app.net.core.lines.Reality
import org.olcbox.app.vpn.FlowQuestion
import org.olcbox.app.vpn.service.NotificationText
import org.olcbox.app.vpn.AndroidConnectionMode
import org.olcbox.app.vpn.AndroidSocksProxySettings
import org.olcbox.app.vpn.CoreTunnel
import org.olcbox.app.vpn.OlcRtcUdpRelay
import org.olcbox.app.vpn.VpnStatus
import org.olcbox.app.vpn.olc.ExternalLine
import org.olcbox.app.vpn.olc.ExternalModule
import org.olcbox.app.vpn.olc.OlcSession
import org.olcbox.app.vpn.service.ExternalModuleHost
import org.olcbox.app.vpn.rooms.OlcrtcRoomKeeper
import org.olcbox.app.vpn.rooms.OlcrtcRoomList
import org.olcbox.app.vpn.rooms.RoomFetchOutcome
import org.olcbox.app.vpn.rooms.RoomMemoryFile
import org.olcbox.app.vpn.rooms.RoomMemoryRecord
import org.olcbox.app.vpn.rooms.fetchRoomList
import org.olcbox.app.vpn.service.RustCore
import org.olcbox.app.vpn.service.RustCoreBackend
import org.olcbox.app.vpn.service.RustGroupsBackend
import org.olcbox.app.vpn.service.RustOlcParams
import org.olcbox.app.vpn.service.RustTunnel
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * ghostlane-core behind the seam (RustCore.backend: xray-rust's core through
 * its C ABI, the olcRTC client through UniFFI). The code is the service's own,
 * moved; [host] is the service. What is not built on this engine yet is asked
 * of a hook, one file per concern: [RustProxyMode], [RustProbe], [RustLiveness].
 */
internal class RustEngineSession(
    private val host: EngineHost
) : EngineSession, EngineHost by host {

    private var rustRoomsJob: Job? = null
    /**
     * The running olcRTC start's room keeper and its HTTP client (startRustRoomKeeper), swapped
     * under [rustKeeperLock]: a superseded start and the main thread's stop can meet here.
     */
    @Volatile private var rustRoomKeeper: OlcrtcRoomKeeper? = null
    private var rustRoomsHttp: io.ktor.client.HttpClient? = null
    private val rustKeeperLock = Any()
    /** A pending core reset after a network change (resetRustCoreForNetwork). */
    private var rustResetJob: Job? = null
    /** The running core line's config names the network's resolver (a Bypass line). */
    @Volatile private var rustCoreBypass = false
    /** The running core was started to serve the tun ([startRustLine]). */
    @Volatile private var coreServesTunnel = false
    /** The running line is the external module's: a network change restarts it with the new network's name servers. */
    @Volatile private var externalLineRunning = false

    /** The Rust core installs its own callbacks when it starts; nothing to do here. */
    override fun installCallbacks() = Unit

    override fun stop() = stopRustEngines()

    override fun isTransportRunning(): Boolean = RustLiveness.isRunning(RustCore.backend)

    override fun diagnostics(): String = RustLiveness.diagnostics()

    override fun networkChanged(settleMs: Long): Boolean = resetRustCoreForNetwork(settleMs)

    override fun underlyingNetworkChanged(network: Network) = Unit

    override fun trimMemory(level: Int) = relieveRustCore(level)

    /**
     * A verified olcRTC line asks its subscription for the current rooms, as the
     * iPhone app does on Connected (throttled by the keeper: a re-verify does not re-ask).
     */
    override fun connected() {
        rustRoomKeeper?.refreshNow("connected")
    }

    override val servesTunnel: Boolean get() = coreServesTunnel

    override fun serveTunnel(fd: Int, mtu: Int) {
        val backend = checkNotNull(RustCore.backend) { "the Rust core is not packaged in this build" }
        backend.serveTunnel(fd, mtu)
    }

    override fun tunnelStats(): LongArray? {
        if (!coreServesTunnel) return null
        val traffic = RustCore.backend?.tunnelTraffic() ?: return null
        return CoreTunnel.stats(traffic.packets, traffic.sentBytes, traffic.receivedBytes)
    }

    /**
     * A port behind hev that the engine reports as a core's takes UDP on hev's FWD
     * UDP lane; a room's takes UDP ASSOCIATE.
     */
    override fun hevUdpLane(): String = if (activeCorePort != null) "tcp" else "udp"

    override val probeStarter: TransportProbe.Starter get() = RustProbe.starter(this)

    /**
     * An olcRTC room on the core's olc runtime or a core line on the xray core.
     * The arrangement is iOS's (CoreEngine.swift, OlcrtcEngine.swift): the engine
     * listens on a loopback SOCKS port that demands a login; in VPN mode a core
     * line serves the tun itself and hev owns it in front of a room; every socket
     * the engine opens goes through VpnService.protect first.
     */
    override suspend fun start(
        location: LocationConfig,
        upstream: Network,
        requestedGeneration: Long,
        setErrorOnFailure: Boolean
    ): Boolean {
        // Asked here as the service always did before it chose an engine: the rule files are written.
        routingFor(upstream)
        val backend = RustCore.backend
        // By its list's rules the session is a core line over the list's servers, whatever the
        // active entry is.
        val groups = groupsLaunch()
        val isOlc = groups == null && location.kind == LocationKind.Olcrtc
        // A room on a provider the app does not carry, which the build's external module takes
        // (OlcSession.external): run by the module, behind a port and a login of this start's own.
        val isExternal = groups == null && OlcSession.external(location.normalized())
        val tun = connectionMode == AndroidConnectionMode.Tun
        val port = if (isOlc && !isExternal) socksListenPort else if (tun) sessionCorePort.acquire() else socksListenPort
        return try {
            // A room on a carrier or a lane the Rust client no longer carries is refused before any
            // engine is asked or stopped, in the sentence the iPhone's start gives (IosCore.start).
            if (isOlc) OlcSession.refusal(location.normalized())?.let { error(IosCore.refused(location, it)) }
            checkNotNull(backend) { "the Rust core is not packaged in this build" }
            backend.load()
            if (isExternal) check(tun) { EXTERNAL_PROXY_REFUSAL }
            RustProxyMode.refusal(tun = tun, isOlc = isOlc && !isExternal, listenHost = socksListenHost)?.let { error(it) }
            stopRustEngines()
            if (isExternal) startExternal(location, upstream, port) else if (isOlc) startRustOlc(backend, location, upstream, requestedGeneration, port) else if (groups != null) startRustGroups(backend, groups, upstream, port, tun) else startRustLine(backend, location, upstream, port, tun)
            coroutineContext.ensureActive()
            true
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                addLog("Rust core start canceled")
                stopRustEngines()
                unbindProcessFromNetwork()
            }
            throw e
        } catch (e: Exception) {
            val msg = e.message ?: "Rust core transport failed"
            addLog("Rust core start failed: $msg")
            stopRustEngines()
            unbindProcessFromNetwork()
            if ((!isOlc || isExternal) && tun) sessionCorePort.release()
            if (setErrorOnFailure && requestedGeneration == generation) {
                setStatus(VpnStatus.Error(msg))
                updateNotification(NotificationText.ConnectionFailed)
            }
            false
        }
    }

    /**
     * A line of any kind the core takes (VLESS, Reality, Hysteria 2, Trojan, Shadowsocks, VMess) on
     * the xray core, from the config iOS runs (CoreConfig.build). In the tun's session the
     * blocked-only mode is written too, with Re:filter's list in the core's geodata directory
     * ([refilterDir]); proxy mode refuses it.
     */
    private suspend fun startRustLine(backend: RustCoreBackend, location: LocationConfig, upstream: Network, port: Int, tun: Boolean) {
        // A core binds no network of its own; see startTransport.
        unbindProcessFromNetwork()
        // The port asks for the login in both modes: in proxy mode it is the one on the
        // proxy's settings page, so that another app on the phone cannot ride the line.
        val login = SocksLogin.of(socksUsername, socksPassword)
        // Whether core.json names this network's resolver (the Bypass's direct side): such a
        // line is restarted on a network change rather than reset (resetRustCoreForNetwork).
        var namesNetworkResolver = false
        // The one directory the core reads geodata files from, for a config that names one (the
        // blocked-only mode's list, the sets of a server list); null for every other config.
        var geodataDir: String? = null
        val json = RustCore.testConfig?.invoke(port, login) ?: run {
            val raw = location.rawLink ?: error("core location has no link")
            var spec = LinkParser.parse(raw) ?: error("unparseable core link")
            // A server named by a hostname is resolved here, on the upstream network: this process is
            // outside the tun, so the question does not loop, and the core is given the address.
            if (!XrayConfig.isIpLiteral(spec.host)) {
                val address = addressOn(context, upstream, spec.host) ?: error("the server's name did not resolve")
                addLog("Rust core: the server's name resolved to an address")
                spec = IosCore.pinHost(spec, address)
            }
            // So is the second server an XHTTP line may take its answers from.
            CoreLines.downloadName(spec)?.let { name ->
                val address = addressOn(context, upstream, name) ?: error("the name of the server for downloads did not resolve")
                spec = CoreLines.pinDownload(spec, address)
            }
            IosCore.refusal(spec)?.let { error("the Rust core refuses this line: $it") }
            // The hello the core sends in place of the one the link asks for, said where the start
            // is decided, as the iPhone's start says it (IosStart.Core's notes).
            Reality.helloNote(spec)?.let { addLog("Rust core: $it") }
            // A link that waives certificate checks is carried, with the same words in the log as
            // the iPhone's start gives (IosStart.Core's notes).
            CoreSupport.waiverNote(spec)?.let { addLog("Rust core: $it") }
            // What the core builds: Global, a region's Bypass with its lists inline (as iOS), or only
            // blocked sites with Re:filter's list read from a file (CoreBlockedOnly); each with the
            // user's own direct and tunnel rules ahead of the lists (IosCore.effective: tunnel rules
            // alone under Global are Global).
            // The sets the list names are handed to the core as a file beside Re:filter's.
            val handed = routingFor(upstream).withSetsHanded { key -> setsDir(backend, key) }
            if (handed.setsLeftOut) addLog(HandedRouting.LEFT_OUT)
            geodataDir = handed.geodataDir
            val routing = IosCore.effective(handed.routing)
            val rules = routing as? Routing.RuleBased
            namesNetworkResolver = rules != null
            val blockedOnly = rules?.policy == Routing.Policy.BlockedOnly
            val geodata = (rules?.policy as? Routing.Policy.Bypass)?.let { XrayGeodata.lists(it.region) }
            if (tun) {
                if (blockedOnly) geodataDir = refilterDir(backend)
                CoreConfig.build(
                    spec,
                    login ?: error("the Rust core needs the tun's SOCKS login"),
                    routing = routing,
                    geodata = geodata,
                    verboseLogs = verboseDebugLogs,
                    socksPort = port,
                    refilterDat = blockedOnly,
                    servesTunnel = true
                )
            } else {
                // Proxy mode: the phone's other apps use the port, with the login. Its config
                // (RustProxyMode) is not handed the list's file yet.
                check(!blockedOnly) { PROXY_BLOCKED_ONLY_REFUSAL }
                RustProxyMode.config(spec, port, socksListenHost, login, routing, geodata, verboseDebugLogs)
            }
        }
        runRustLine(backend, json, geodataDir, port, login, tun, namesNetworkResolver)
    }

    /**
     * A session that goes by its list's rules ([CoreGroups]), or by the person's services with the mode of
     * the settings behind them: its servers, groups and rules in one core. No server is looked up or
     * pinned here: the core does that as it dials, asking this network's resolvers, and its sockets are
     * protected like any other.
     */
    private suspend fun startRustGroups(backend: RustCoreBackend, launch: GroupsLaunch, upstream: Network, port: Int, tun: Boolean) {
        unbindProcessFromNetwork()
        val login = SocksLogin.of(socksUsername, socksPassword)
        val own = if (tun) {
            CoreInbound.System(port, login ?: error("the Rust core needs the tun's SOCKS login"))
        } else {
            val listen = requireNotNull(RustProxyMode.listenAddress(socksListenHost)) { RustProxyMode.NOT_LOOPBACK_REFUSAL }
            CoreInbound.Proxy(port, login = login, listen = listen)
        }
        val resolvers = DirectDns.Servers(upstreamDnsAddresses(upstream))
        val verbose = verboseDebugLogs
        suspend fun written(launch: GroupsLaunch, routing: Routing): Pair<GroupsSession, ReadyRouting?> {
            val mode = if (launch.services == null) null
            else routing.ready({ key -> setsDir(backend, key) }, { refilterDir(backend) })
            val input = launch.input(
                routing = mode?.routing ?: routing,
                resolvers = resolvers,
                // Only from Android 10 can an app ask which app a connection is of.
                programs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ProgramSupport.BY_NAME else ProgramSupport.NONE,
                lists = mode?.lists,
            )
            return CoreInbound.groups(input, CoreInbound.Plan(own), verbose) to mode
        }
        check(backend is RustGroupsBackend) { "the Rust core of this build cannot carry a list's rules" }
        val (session, mode) = written(launch, routingFor(upstream))
        if (mode?.setsLeftOut == true) addLog(HandedRouting.LEFT_OUT)
        session.notes.forEach(::addLog)
        if (session.leftOut.isNotEmpty()) {
            addLog("Rules: left out here: " + session.leftOut.entries.joinToString { "${it.key} ${it.value}" })
        }
        // The config names this network's resolver, so a change of network starts it again.
        val programs: ((FlowQuestion) -> List<String>)? = if (session.namesPrograms) ({ appsOf(it) }) else null
        val geodataDir = if (mode == null) launch.sets.geodataDir else mode.geodataDir
        runRustLine(backend, session.config, geodataDir, port, login, tun, namesNetworkResolver = true) { json, dir, protect, log, tunnel ->
            backend.startGroupsCore(json, dir, protect, log, tunnel, programs)
        }
        session.tell(backend)
        publishGroups(launch, session, backend) { next -> written(next, routingNow(upstream)).first }
    }

    private suspend fun runRustLine(
        backend: RustCoreBackend,
        json: String,
        geodataDir: String?,
        port: Int,
        login: SocksLogin?,
        tun: Boolean,
        namesNetworkResolver: Boolean,
        startCore: ((String, String?, (Int) -> Boolean, (Int, String) -> Unit, RustTunnel?) -> Unit)? = null
    ) {
        waitForSocksPortReleased(port, socksReleaseQuickTimeoutMs)
        // No tun in proxy mode: nothing of the core's is looped back into it, so no socket needs protecting.
        val protectFd: (Int) -> Boolean = { fd -> !tun || host.protect(fd) }
        val coreLog: (Int, String) -> Unit = { level, line ->
            addLog("core: $line")
            if (level <= 2) Log.w("ghostlane-core", LogScrubber.default.scrub(line))
        }
        val dir = geodataDir
        val tunnel = if (tun) RustTunnel(flowAdmission()) else null
        if (startCore != null) {
            startCore(json, dir, protectFd, coreLog, tunnel)
        } else if (dir != null) {
            // refilterDir and setsDir have asked that the engine is one.
            (backend as RustGeodataBackend).startCoreWithGeodata(json, dir, protectFd, coreLog, tunnel)
        } else {
            backend.startCore(json, protectFd, coreLog, tunnel)
        }
        coreServesTunnel = tunnel != null
        activeCorePort = port
        activeCoreLogin = login
        rustCoreBypass = namesNetworkResolver
        if (!waitForSocksPortOpen(port, coreReadyTimeoutMs) || !backend.isCoreRunning()) {
            error("Rust core SOCKS not ready on $port")
        }
        addLog("Rust core ready on $socksListenHost:$port")
    }

    /**
     * The core's geodata directory for the blocked-only mode: one of the app's own, holding
     * Re:filter's list exactly as the app bundles it ([CoreBlockedOnly.FILE], held to its hash),
     * written there from the bundle when it is missing or not that file. The core is told to read
     * geodata from it alone ([RustGeodataBackend]): a list it cannot find there fails the start.
     */
    private suspend fun refilterDir(backend: RustCoreBackend): String {
        check(backend is RustGeodataBackend) { IosCore.BLOCKED_ONLY_REFUSAL }
        return withContext(Dispatchers.IO) {
            val file = CoreBlockedOnly.FILE
            val dir = File(context.filesDir, RUST_GEODATA_DIR)
            val target = File(dir, file.name)
            if (!target.isFile || sha256Hex(target.readBytes()) != file.sha256) {
                val bytes = XrayGeodata.bytes(file)
                check(sha256Hex(bytes) == file.sha256) { "the app's copy of ${file.name} is not the one it was built with" }
                check(dir.isDirectory || dir.mkdirs()) { "the core's geodata directory could not be made" }
                val partial = File(dir, "${file.name}.partial")
                partial.writeBytes(bytes)
                check(partial.renameTo(target)) { "${file.name} could not be put in the core's geodata directory" }
                addLog("Rust core: Re:filter's list written to the core's geodata directory")
            }
            dir.absolutePath
        }
    }

    /** The core's geodata directory with the sets kept under [key] in it, or null when they could not be put there. */
    private suspend fun setsDir(backend: RustCoreBackend, key: String): String? =
        if (backend !is RustGeodataBackend) null
        else withContext(Dispatchers.IO) { AndroidProviderSets.keeper(context).handToCore(key) }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** An olcRTC room (VK Calls, MTS Link, SaluteJazz, ...) on the core's olc runtime, as OlcrtcEngine.swift. */
    private suspend fun startRustOlc(
        backend: RustCoreBackend,
        location: LocationConfig,
        upstream: Network,
        requestedGeneration: Long,
        port: Int
    ) {
        activeCorePort = null
        activeCoreLogin = null
        val config = location.normalized()
        resetRtcHealthState()
        waitForSocksPortReleased(port, socksReleaseQuickTimeoutMs)
        if (isLocalSocksPortOpen(port)) error("SOCKS port $port is still in use")
        bindProcessToNetwork(upstream, "Bound to ${getNetName(upstream)}")
        val directRules = OlcrtcDirectRules.forRouting(routingFor(upstream))
        addLog("Starting olcRTC (Rust core) provider=${config.bypassProvider}, transport=${config.transport}")
        val keeper = startRustRoomKeeper(backend, config, port)
        backend.startOlc(
            RustOlcParams(
                provider = config.bypassProvider,
                transport = config.transport,
                room = keeper.rooms.primary,
                failoverRooms = keeper.rooms.extras,
                keyHex = config.key,
                deviceId = deviceHwid().orEmpty(),
                socksHost = socksListenHost,
                socksPort = port,
                socksUser = socksUsername,
                socksPass = socksPassword,
                dns = upstreamDnsList(upstream),
                directRules = directRules,
                vp8Fps = config.vp8Fps.toLong(),
                vp8Batch = config.vp8Batch.toLong(),
                udp = OlcRtcUdpRelay.enabled(config.bypassProvider, config.transport, directRules = OlcrtcDirectRules.leaveTheRoom(directRules)),
                dtlsProfile = OlcrtcDtls.profile(routingSettings.olcrtcChromeDtls),
                serverKeys = keeper.rooms.serverKeys
            ),
            protect = { fd -> connectionMode == AndroidConnectionMode.Proxy || host.protect(fd.toInt()) },
            log = { msg ->
                val line = msg.trimEnd()
                addLog("rtc: $line")
                Log.v("olcrtc", LogScrubber.default.scrub(line))
                handleRtcLine(line)
            },
            onSessionOpened = keeper::onSessionOpened
        )
        if (requestedGeneration != generation) error("olcRTC start superseded")
        addLog("olcRTC (Rust core) ready on $socksListenHost:$port")
        markRtcConnected()
        keeper.armed()
        followStoredRooms(keeper, config)
    }

    /**
     * A line of the build's external module (ExternalModule), as iOS's ExtEngine runs it: the module
     * listens on a loopback port behind a login made up for this start, hev is pointed at it as at a
     * room, and every socket the module opens goes through VpnService.protect first. The link's
     * fields are passed on unread; the network's resolvers go with them. An end after ready ends the
     * session as a room's end does (a recovery is asked for).
     */
    private suspend fun startExternal(location: LocationConfig, upstream: Network, port: Int) {
        val module = checkNotNull(ExternalModuleHost.backend) { OlcSession.refusal(location.normalized()) ?: "the external module is not in this build" }
        // The module binds no network of its own and its sockets are protected one by one.
        unbindProcessFromNetwork()
        resetRtcHealthState()
        val config = location.normalized()
        val random = java.security.SecureRandom()
        val (user, pass) = ExternalLine.freshLogin { random.nextInt(256) }
        val stateDir = File(context.filesDir, ExternalLine.STATE_DIRECTORY)
        check(stateDir.isDirectory || stateDir.mkdirs()) { ExternalLine.COULD_NOT_START }
        waitForSocksPortReleased(port, socksReleaseQuickTimeoutMs)
        val json = ExternalLine.configJson(
            provider = config.bypassProvider,
            transport = config.transport,
            room = config.id,
            key = config.key,
            socksPort = port,
            socksUser = user,
            socksPass = pass,
            stateDir = stateDir.absolutePath,
            dns = upstreamDnsAddresses(upstream)
        )
        val generationAtStart = generation
        addLog("Starting the external module's line")
        withContext(Dispatchers.IO) {
            module.start(
                configJson = json,
                protect = { fd -> host.protect(fd) },
                log = { level, line ->
                    addLog("ext ${ExternalLine.levelName(level)}: $line")
                    Log.v("ext", LogScrubber.default.scrub(line))
                },
                onEnded = { sentence ->
                    addLog("ext: the line ended: $sentence")
                    if (generationAtStart == generation) {
                        requestTransportRecovery(reason = "The line ended", fullRestart = false)
                    }
                }
            )
        }
        activeCorePort = port
        activeCoreLogin = SocksLogin.of(user, pass)
        externalLineRunning = true
        if (!waitForSocksPortOpen(port, coreReadyTimeoutMs)) error("the external line's SOCKS port is not ready on $port")
        addLog("External module ready on $socksListenHost:$port")
    }

    /**
     * A Rust core line meets a new network as iOS's tunnel does (PacketTunnelProvider: NWPathMonitor
     * → CoreEngine.resetNetwork): the core closes what it holds on the old path; the tun, core.json
     * and the SOCKS port stay. It waits [settleMs], as a restart does, so a flapping network settles
     * first, and a newer change replaces a pending reset. Not for a line whose core.json names the
     * network's resolver (a bypass: [rustCoreBypass]), nor olcRTC (no core port): false, and the
     * caller restarts them; nor a core that is gone or a reset that fails: those restart from here.
     *
     * On the ConnectivityManager callback's thread: nothing here takes the engine's lock (a stop
     * can hold it), the job does.
     */
    private fun resetRustCoreForNetwork(settleMs: Long): Boolean {
        val backend = RustCore.backend ?: return false
        val port = activeCorePort ?: return false
        if (rustCoreBypass || externalLineRunning) return false
        val resetGeneration = generation
        rustResetJob?.cancel()
        rustResetJob = scope.launch {
            delay(settleMs)
            if (resetGeneration != generation || activeCorePort != port) return@launch
            runCatching { check(backend.isCoreRunning()) { "the core is not running" }; backend.resetNetwork() }
                .onSuccess { addLog("Network changed: Rust core reset $it connection(s), the tun stays") }
                .onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    addLog("Rust core reset after a network change failed (${it::class.simpleName}): restarting the line")
                    if (resetGeneration == generation) {
                        requestTransportRecovery(reason = "Upstream network changed", fullRestart = false)
                    }
                }
        }
        return true
    }

    /**
     * The room keeper of an olcRTC start (OlcrtcRoomKeeper, RoomKeeper.swift's port), begun before
     * the engine so that its first session is counted. The start's rooms are the stored location's
     * and, after them, the ones the last running client was handed for the same carrier and key
     * (RoomMemoryRecord, a day at most): a restart reads the store again, and the store holds only
     * what the app's own refresh wrote, which can predate a rotation the client followed.
     *
     * The subscription is asked through the engine's own SOCKS port, as the app's refresh asks
     * while connected (OlcboxVpnState.channelProxy) and as iOS asks through its tun: where the
     * list matters, the tunnel is the way to it. The first session refreshes too: on iOS the app
     * does that on Connected, here the app's screen may not be running at all (always-on).
     */
    private suspend fun startRustRoomKeeper(backend: RustCoreBackend, config: LocationConfig, port: Int): OlcrtcRoomKeeper {
        stopRustRoomKeeper()
        val memory = RoomMemoryFile(File(context.filesDir, RUST_ROOM_MEMORY_FILE))
        val remembered = memory.load()?.rooms(config.bypassProvider, RoomMemoryRecord.keyDigest(config.key), nowSeconds())
        val initial = RoomMemoryRecord.initialRooms(config.id, config.failoverRoomIds, remembered, config.serverKey)
        val url = subscriptionUrlFor(config)
        val proxy = org.olcbox.app.data.repository.SubscriptionFetchProxy(
            AndroidSocksProxySettings.connectHost(socksListenHost), port, socksUsername, socksPassword
        )
        return synchronized(rustKeeperLock) {
            stopRustRoomKeeperLocked()
            val http = createProxyHttpClient(
                proxy,
                connectTimeoutMs = RUST_ROOMS_CONNECT_TIMEOUT_MS,
                requestTimeoutMs = RUST_ROOMS_REQUEST_TIMEOUT_MS,
                socketTimeoutMs = RUST_ROOMS_CONNECT_TIMEOUT_MS
            )
            lateinit var keeper: OlcrtcRoomKeeper
            keeper = OlcrtcRoomKeeper(
                parent = scope,
                carrier = config.bypassProvider,
                keyHex = config.key,
                subscriptionUrl = url,
                // The list's answer is encrypted when its address asks for that, and is
                // opened here as the app's own list fetch opens it.
                crypt = CryptCodec.forList(url),
                initial = initial,
                // Not the first session: it opens inside the engine's start, and a fetch then would
                // hold the process's proxy-login lock (withProxyAuthentication) across the tunnel's
                // verification. The keeper is asked once the line is verified instead (setStatus).
                refreshOnFirstSession = false,
                nowMs = SystemClock::elapsedRealtime,
                io = object : OlcrtcRoomKeeper.Io {
                    override suspend fun fetch(url: String): RoomFetchOutcome = withContext(Dispatchers.IO) {
                        val hwid = deviceHwid()
                        withProxyAuthentication(proxy) { fetchRoomList(http, url, hwid) }
                    }

                    override fun apply(rooms: OlcrtcRoomList.Parsed) {
                        // A stopped keeper's last apply must not land on the next start's engine.
                        check(rustRoomKeeper === keeper) { "superseded" }
                        backend.setRooms(rooms.primary, rooms.extras, rooms.serverKeys)
                    }

                    override fun remember(rooms: OlcrtcRoomList.Parsed) =
                        memory.save(RoomMemoryRecord.of(rooms, config.bypassProvider, config.key, nowSeconds()))

                    override fun log(line: String) = addLog(line)
                }
            )
            rustRoomsHttp = http
            rustRoomKeeper = keeper
            keeper.begin()
            keeper
        }
    }

    /**
     * The subscription address of the stored location that runs: the active entry when it is this
     * carrier's and key's, else the first such entry (a smart connect may run another). Never logged.
     */
    private suspend fun subscriptionUrlFor(config: LocationConfig): String? {
        val bundle = runCatching { storedBundle() }.getOrNull() ?: return null
        val ours = bundle.locations.filter { entry ->
            val loc = entry.location.normalized()
            loc.key.equals(config.key, ignoreCase = true) && OlcrtcRoomList.sameCarrier(loc.bypassProvider, config.bypassProvider)
        }
        val entry = ours.firstOrNull { it.storageId == bundle.activeLocationId } ?: ours.firstOrNull()
        return entry?.subscriptionUrl?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * The app's own refresh, while it runs, writes the location's rooms to the store: the keeper is
     * handed each new list of this carrier and key, as the iPhone app's message hands it to its
     * tunnel (IosVpnManager.pushRoomsToRunningTunnel). Only a list that changed is handed over.
     */
    private fun followStoredRooms(keeper: OlcrtcRoomKeeper, started: LocationConfig) {
        synchronized(rustKeeperLock) { followStoredRoomsLocked(keeper, started) }
    }

    private fun followStoredRoomsLocked(keeper: OlcrtcRoomKeeper, started: LocationConfig) {
        if (rustRoomKeeper !== keeper) return
        rustRoomsJob?.cancel()
        rustRoomsJob = scope.launch {
            var seen = started.failoverRooms() to started.serverKey
            storedLocationsChanges.drop(1).collect {
                val bundle = runCatching { storedBundle() }.getOrNull() ?: return@collect
                val now = bundle.locations
                    .map { it.storageId to it.location.normalized() }
                    .filter { (_, loc) ->
                        loc.key.equals(started.key, ignoreCase = true) &&
                            OlcrtcRoomList.sameCarrier(loc.bypassProvider, started.bypassProvider)
                    }
                    .let { ours -> (ours.firstOrNull { it.first == bundle.activeLocationId } ?: ours.firstOrNull())?.second }
                    ?: return@collect
                val list = now.failoverRooms() to now.serverKey
                if (list == seen) return@collect
                seen = list
                keeper.fromStore(
                    OlcrtcRoomList.Parsed.pinned(now.id, now.failoverRoomIds, now.serverKey),
                    now.bypassProvider,
                    now.key
                )
            }
        }
    }

    /** Ends the room keeper and its fetches; a no-op when there is none. */
    fun stopRustRoomKeeper() {
        synchronized(rustKeeperLock) { stopRustRoomKeeperLocked() }
    }

    private fun stopRustRoomKeeperLocked() {
        rustRoomsJob?.cancel()
        rustRoomsJob = null
        rustRoomKeeper?.stop()
        rustRoomKeeper = null
        rustRoomsHttp?.close()
        rustRoomsHttp = null
    }

    private fun nowSeconds(): Long = System.currentTimeMillis() / 1000

    /** iOS's stop order: the olc client, then the xray core; each a no-op when it is not running. */
    private fun stopRustEngines() {
        publishGroups(null, null, null)
        stopRustRoomKeeper()
        rustResetJob?.cancel()
        rustResetJob = null
        rustCoreBypass = false
        externalLineRunning = false
        coreServesTunnel = false
        runCatching { ExternalModuleHost.backend?.stop() }
            .onFailure { addLog("External module stop failed: ${it.message ?: it}") }
        val backend = RustCore.backend ?: return
        runCatching { backend.stopOlc(RustOlcParams.STOP_TIMEOUT_MS) }
            .onFailure { addLog("Rust olcRTC stop failed: ${it.message ?: it}") }
        runCatching { backend.stopCore() }
            .onFailure { addLog("Rust core stop failed: ${it.message ?: it}") }
        activeCorePort = null
        activeCoreLogin = null
    }

    /**
     * MemoryRelief.swift's policy on Android's own signal: trim at once, and under real
     * pressure lower the byte budget (1 MB warning, 256 KiB critical), as iOS does.
     */
    private fun relieveRustCore(level: Int) {
        val backend = RustCore.backend ?: return
        if (level < android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) return
        runCatching {
            backend.setByteBudget(if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) 262_144L else 1_000_000L)
            addLog("Memory pressure $level: Rust core trimmed ${backend.trim()} bytes")
        }
    }

    private companion object {
        /** The last room list a Rust olcRTC client was handed (RoomMemoryRecord), in filesDir. */
        private const val RUST_ROOM_MEMORY_FILE = "olcrtc-rooms.json"
        /** RoomKeeper.swift's URLSession: 20 s without a byte, 30 s for the whole request. */
        private const val RUST_ROOMS_CONNECT_TIMEOUT_MS = 20_000L
        private const val RUST_ROOMS_REQUEST_TIMEOUT_MS = 30_000L

        /** The core's geodata directory (refilterDir), in filesDir. */
        private const val RUST_GEODATA_DIR = AndroidProviderSets.CORE_DIR

        /** Why a line of the external module does not run in proxy mode. */
        const val EXTERNAL_PROXY_REFUSAL = ExternalModule.PROXY_REFUSAL

        /** Why proxy mode does not run the blocked-only mode on the Rust core yet. */
        const val PROXY_BLOCKED_ONLY_REFUSAL =
            "the Rust core runs the blocked-only mode only in VPN mode for now (proxy mode is not handed Re:filter's list): " +
                "use VPN mode or another mode"
    }
}

/**
 * A Rust core that can be told, before it reads its config, the one directory it reads geodata
 * files from (xray-ffi's `xray_core_set_geodata_search_dir_exclusive`): where the session puts
 * Re:filter's list for the blocked-only mode, and the sets a server list names. Asked of [RustCore.backend] by a cast, as the
 * other hooks are ([RustProbeBackend]); with an engine that is not one, the mode is refused.
 */
interface RustGeodataBackend {
    /** [RustCoreBackend.startCore], with the core reading geodata files from [geodataDir] alone. */
    fun startCoreWithGeodata(
        configJson: String,
        geodataDir: String,
        protect: (Int) -> Boolean,
        log: (level: Int, line: String) -> Unit,
        tunnel: RustTunnel? = null
    )
}
