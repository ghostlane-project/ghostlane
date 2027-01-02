package org.olcbox.app.vpn


import org.olcbox.app.ui.features.home.noticeText
import org.olcbox.app.net.toRules
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.connect_failed_because
import multiplatform_app.sharedui.generated.resources.rules_need_newer_linux
import multiplatform_app.sharedui.generated.resources.session_moved_to
import org.jetbrains.compose.resources.getString
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.providerRoutingLogLine
import org.olcbox.app.data.model.shownName
import org.olcbox.app.data.model.tunnelRouting
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.DesktopChannelProbe
import org.olcbox.app.net.TransportProbe
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.core.GroupsControl
import org.olcbox.app.net.core.GroupsCore
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.GroupsSession
import org.olcbox.app.net.core.SessionGroupsControl
import org.olcbox.app.net.core.groupsLaunch
import org.olcbox.app.net.core.lineOf
import org.olcbox.app.net.core.keep
import org.olcbox.app.net.core.tell
import org.olcbox.app.net.OlcrtcDtls
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SessionFailover
import org.olcbox.app.net.SilentLine
import org.olcbox.app.net.abandonable
import org.olcbox.app.net.SmartConnect
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.XrayConfig
import org.olcbox.app.net.core.CoreLines
import org.olcbox.app.data.repository.LocationsRepository
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.data.sets.DesktopProviderSets
import org.olcbox.app.data.sets.ListSetsKeeper
import org.olcbox.app.data.sets.ProviderSetsKeeper
import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.util.nowMillis
import org.olcbox.app.vpn.desktop.DeadProcess
import org.olcbox.app.vpn.desktop.DesktopNativeAssets
import org.olcbox.app.vpn.desktop.DesktopDnsResolver
import org.olcbox.app.vpn.desktop.DesktopProxyController
import org.olcbox.app.vpn.desktop.FailedEngine
import org.olcbox.app.vpn.desktop.LineChange
import org.olcbox.app.vpn.desktop.LineConfigs
import org.olcbox.app.vpn.desktop.LineSupervision
import org.olcbox.app.vpn.desktop.LoopbackPorts
import org.olcbox.app.vpn.desktop.LinuxKillSwitch
import org.olcbox.app.vpn.desktop.MacKillSwitch
import org.olcbox.app.vpn.desktop.TunnelSettle
import org.olcbox.app.vpn.desktop.LinuxPrivilege
import org.olcbox.app.vpn.desktop.LinuxRoot
import org.olcbox.app.vpn.desktop.LinuxTunController
import org.olcbox.app.vpn.desktop.LinuxTunTraffic
import org.olcbox.app.vpn.desktop.refusalOf
import org.olcbox.app.vpn.desktop.MacOsTunController
import org.olcbox.app.vpn.desktop.MacOsTunnelDaemon
import org.olcbox.app.vpn.desktop.PacServer
import org.olcbox.app.vpn.desktop.SessionBuild
import org.olcbox.app.vpn.desktop.SessionEndpoint
import org.olcbox.app.vpn.desktop.MacTunTraffic
import org.olcbox.app.vpn.desktop.TunnelTraffic
import org.olcbox.app.vpn.desktop.StaleBinarySweep
import org.olcbox.app.vpn.desktop.WindowsAdapterTraffic
import org.olcbox.app.vpn.desktop.WindowsTunController
import org.olcbox.app.vpn.desktop.WindowsTunJournal
import org.olcbox.app.vpn.desktop.WindowsTunPlan
import org.olcbox.app.vpn.desktop.engine.DesktopEngine
import org.olcbox.app.vpn.desktop.engine.DesktopEngineHost
import org.olcbox.app.vpn.desktop.engine.DesktopEngines
import org.olcbox.app.vpn.desktop.engine.DesktopRulesHome
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import org.olcbox.app.vpn.desktop.engine.FrontRequest
import org.olcbox.app.vpn.desktop.engine.LineRequest
import org.olcbox.app.vpn.desktop.engine.RoomFront
import org.olcbox.app.vpn.desktop.engine.RoomLaunch
import org.olcbox.app.vpn.desktop.engine.RoomRequest
import org.olcbox.app.vpn.desktop.engine.SessionHooks
import org.olcbox.app.vpn.desktop.engine.desktopRulesHome
import org.olcbox.app.vpn.desktop.HeldServer
import org.olcbox.app.vpn.desktop.WindowsKillSwitch
import org.olcbox.app.vpn.desktop.WindowsTrafficHold
import org.olcbox.app.vpn.desktop.heldServers
import org.olcbox.app.vpn.desktop.engine.host.HostAssets
import org.olcbox.app.vpn.desktop.engine.host.HostExternal
import org.olcbox.app.vpn.olc.ExternalModule
import org.olcbox.app.vpn.olc.OlcSession
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.olcbox.app.log.LogScrubber

class DesktopVpnManager private constructor(
    private val locationsRepository: LocationsRepository,
    private val proxyController: DesktopProxyController = DesktopProxyController.current(),
    private val pacServer: PacServer = PacServer(),
    private val providerSets: ProviderSetsKeeper = DesktopProviderSets.keeper(),
    private val listSets: ListSetsKeeper = DesktopProviderSets.listSets(),
    /**
     * False when another copy of the app is running beside this one: a proxy, a
     * tunnel or a firewall rule found at start is then that copy's, at work,
     * and not what a crash left behind.
     */
    private val ownsMachine: Boolean = true
) : VpnManager {

    constructor(locationsRepository: LocationsRepository, ownsMachine: Boolean = true) : this(
        locationsRepository = locationsRepository,
        proxyController = DesktopProxyController.current(),
        pacServer = PacServer(),
        ownsMachine = ownsMachine
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    override val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _status = MutableStateFlow<VpnStatus>(VpnStatus.Disconnected)
    override val status: StateFlow<VpnStatus> = _status.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _connectedSince = MutableStateFlow<Long?>(null)
    override val connectedSince: StateFlow<Long?> = _connectedSince.asStateFlow()

    /**
     * A tunnel session is counted by whoever owns its tunnel, a proxy session
     * by nobody ([DesktopMode.countsTraffic]). Asked of the session that is up,
     * and with none up of the mode a connect would choose now.
     */
    override val countsTraffic: Boolean
        get() = (sessionLine?.desktopMode ?: DesktopMode.current()).countsTraffic

    override suspend fun readTraffic(): TrafficCounters? = tunnelTraffic?.read()

    /**
     * What a session did on its own that the user is told once: it went to
     * another line of the country because its own stopped answering. The
     * screen that collects this reads the active location again, which this
     * manager has changed in the store.
     */
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 4)
    override val notices: SharedFlow<String> = _notices.asSharedFlow()

    private val _socksProxySettings = MutableStateFlow(DesktopSocksProxySettings())
    val socksProxySettings: StateFlow<DesktopSocksProxySettings> = _socksProxySettings.asStateFlow()
    // The line's core writes its LAN inbound from these settings; the proxy
    // keeps the same settings for its own listener.
    private val lanProxy = DesktopLanProxy(::addLog, settings = { _socksProxySettings.value })
    private var lanWatchJob: Job? = null
    private var lanControlJob: Job? = null

    /**
     * Whether the line that was started last is one whose own core holds the
     * LAN inbound, as only ghostlane-engine does. Asked before a line is
     * started (see [markLineStart]) and read after it: the engine that writes
     * its LAN inbound into the core is the one that has to start it again
     * when the LAN settings change.
     */
    @Volatile private var lanInEngine = false

    /**
     * The local SOCKS port the system proxy's PAC sends programs to while the
     * proxy mode is on; null with no proxy set. A room listens on the port in
     * the settings, any other line on the core's own, so the settings screen
     * names this one and not the saved one (ghostlane-project/ghostlane#311).
     */
    private val _proxySocksPort = MutableStateFlow<Int?>(null)
    val proxySocksPort: StateFlow<Int?> = _proxySocksPort.asStateFlow()

    /** Where the system was told to ask for the PAC; null while no system proxy of ours is set. */
    private val _proxyPacUrl = MutableStateFlow<String?>(null)
    val proxyPacUrl: StateFlow<String?> = _proxyPacUrl.asStateFlow()

    private val _lanProxyEndpoint = MutableStateFlow<String?>(null)
    val lanProxyEndpoint: StateFlow<String?> = _lanProxyEndpoint.asStateFlow()
    private val _lanProxyHealth = MutableStateFlow<LanHealth?>(null)
    val lanProxyHealth: StateFlow<LanHealth?> = _lanProxyHealth.asStateFlow()
    private val _lanAddresses = MutableStateFlow(
        runCatching { DesktopLanProxy.privateAddresses() }.getOrDefault(emptyList())
    )
    val lanAddresses: StateFlow<List<String>> = _lanAddresses.asStateFlow()
    val lanSecurityNotice: String? = when (DesktopPaths.os) {
        DesktopOs.Windows ->
            "The Windows firewall rule accepts Private-network LocalSubnet clients and is removed when sharing stops."
        DesktopOs.MacOS, DesktopOs.Linux ->
            "The proxy binds only to the selected private interface; your system firewall still controls which local devices can reach it."
        DesktopOs.Other -> null
    }
    private val lanShutdownHook = Thread({ lanProxy.stop() }, "ghostlane-lan-cleanup")

    /** Where traffic actually comes out, as measured after connecting. */
    private val _exitInfo = MutableStateFlow<org.olcbox.app.net.TunnelExit?>(null)
    val exitInfo: StateFlow<org.olcbox.app.net.TunnelExit?> = _exitInfo.asStateFlow()

    private var operationJob: Job? = null
    private var logJob: Job? = null
    private var tunLogJob: Job? = null
    private var processWatchJob: Job? = null
    private var tunProcessWatchJob: Job? = null
    private var macTunWatchJob: Job? = null
    private var coreWatchJob: Job? = null
    private var silenceWatchJob: Job? = null

    /**
     * The restart of a dead core or engine, from the moment the death is noticed
     * until the session is verified again; and the same for a line that was
     * changed to, from the change until that line is verified. A look at the
     * other lines of the country is a step of the same job, between two
     * attempts, so whatever cancels the restart cancels the look.
     *
     * Non-null is the whole meaning of "a restart is running", and it is set and
     * cleared under [mutex] rather than read off the job's own state: a job that
     * has just verified the session stays active for a moment after it lets the
     * mutex go, and a death reported in that moment would be taken for one it is
     * still handling, and left to nobody.
     */
    private var lineRestartJob: Job? = null
    private var process: Process? = null

    /**
     * The engine process [processWatchJob] waits on. A restart that left the
     * engine as it was (only the front had died) must not put a second waiter
     * on it, and one that replaced it, in whichever of its attempts, must not
     * leave the new one unwatched.
     */
    private var watchedEngine: Process? = null
    private var tunProcess: Process? = null
    private var olcRtcConfigPath: Path? = null
    private var generation = 0L

    /**
     * The generation of the request whose line is running or being started:
     * the connect's, and after it that of every change of location made behind
     * the tun.
     *
     * The waiter on the tun's own process compares this and not the generation
     * it was armed with. A change of location moves [generation] and leaves
     * the tun where it is, and the waiter with it: armed with the connect's
     * generation it would take the tun's death, after any change of location,
     * for one that a newer request is already dealing with, and report it to
     * nobody. It cannot be armed again instead, as the daemon's watcher is: it
     * blocks a thread on the process until the process exits, and one more
     * would be left blocked there by every change. Written and read under
     * [mutex].
     */
    private var lineGeneration = 0L
    /** Separates adapter names from adapters retained by an earlier app process. */
    private val windowsTunSessionId = UUID.randomUUID().toString().take(8)
    private val _askingForAdminPassword = MutableStateFlow(false)
    override val askingForAdminPassword: StateFlow<Boolean> = _askingForAdminPassword.asStateFlow()

    private val linuxTunController = LinuxTunController(
        ::addLog,
        // Only an engine that runs as root is for root's cleanup to end: the
        // app stops one of its own, and asking for a password to do it would
        // be asking for nothing.
        enginesNaming = { olcRtcConfigNaming().takeIf { engine.room.rootBesideLinuxTun } },
        askingForPassword = { _askingForAdminPassword.value = it }
    )
    /** What keeps the traffic in the Windows tunnel; see [WindowsKillSwitch] for when it outlives one. */
    private val windowsHold = WindowsTrafficHold(::addLog)
    private val windowsTunController = WindowsTunController(
        ::addLog,
        WindowsTunJournal(DesktopPaths.appDataDir().resolve("windows-tun.json")),
        windowsHold
    )

    /** The hold stands with no tunnel, because the kill switch kept it. */
    @Volatile private var windowsHeldDown = false

    /** A Windows tunnel carried traffic since the hold was laid. */
    @Volatile private var windowsVerified = false

    /** How often this session's tunnel program was started again behind the hold. */
    private var windowsTunRestarts = 0
    private val macOsTunController = MacOsTunController(::addLog)

    /**
     * What keeps count of the tunnel this session runs in, for the status
     * strip's chart; null in proxy mode and while no tunnel is up. Set where a
     * tunnel is started and dropped where it is stopped. A line that is
     * restarted or changed behind the tunnel leaves the tunnel, and this, as
     * they are.
     */
    @Volatile private var tunnelTraffic: TunnelTraffic? = null
    /**
     * The interface the machine leaves by, read before the Windows tun came up
     * and kept for the session: the line's sockets are bound to it, and the
     * tun's own adapter is not it.
     */
    @Volatile private var windowsWayOut: String? = null

    /** What the engine's log said last, since this start, of a program that takes its connections over; null for nothing. */
    @Volatile private var takenOver: OlcrtcFailure.TakenOver? = null

    /**
     * Whether an engine has said so since the app was opened. The program that
     * does it is the computer's and outlives a session, while a line says it
     * only once it has dialled: the next tunnel is made with the way to its
     * server from the start.
     */
    @Volatile private var takeoverKnown = false

    /** Whether this session has said that nothing gets out past that program ([tellOfTakenOver]). */
    private val saidTakenOver = AtomicBoolean()

    /** The address the last line was given for a server named by a hostname ([LineStarted.server]). */
    @Volatile private var lineServer: String? = null

    /** The address the last line's answers come from where that is a second server's ([LineStarted.download]). */
    @Volatile private var lineDownload: String? = null

    /**
     * The adapter of the Windows tun that passed its check. A check made later
     * in the session asks about the same adapter's routes, and the name is drawn
     * per attempt, so it cannot be worked out again.
     */
    private var windowsTunInterface: String? = null

    /**
     * What carries this manager's lines ([org.olcbox.app.vpn.desktop.engine.DesktopEngine]):
     * the session's line, the Windows tun's core and the probes.
     */
    private val engine: DesktopEngine = DesktopEngines.create(
        DesktopEngineHost(
            log = ::addEngineLog,
            windowsTunOutput = ::onWindowsTunOutput,
            session = object : SessionHooks {
                override fun lineDied(what: String) = restartBehindTunForEngine(what)
                override fun wayOutChanged(interfaceName: String?) = restartBehindTunOnNewWayOut(interfaceName)
            },
            detailedLog = { locationsRepository.getRoutingSettings().verboseDebugLogs },
        )
    )

    /** The tun core said the system's filtering engine refused `strict_route`; see [startWindowsTun]. */
    @Volatile
    private var windowsFilterEngineRefused = false

    /**
     * Whether this session started a macOS tunnel at all.
     *
     * Without it, every disconnect on a Mac where the daemon was never installed
     * would log that stopping the tunnel failed — a line that is true, useless,
     * and alarming.
     */
    private var macTunActive = false

    // Unified client: the engine's cores for vless/hy2/xhttp locations. The
    // tun/PAC targets `activeCorePort` when a core is active (null = olcrtc's
    // own SOCKS port).
    private var activeCorePort: Int? = null

    /** The question [physicalNetworkPresent] has open, while it has one. */
    @Volatile private var networkQuestion: Deferred<Boolean>? = null

    /**
     * What a session holds from its first verified connection until it is
     * stopped, as far as a line that comes later has to know it. The tun, or
     * in proxy mode the system's proxy setting, is built once, for the first
     * line, and no change of location touches it. So every line after the
     * first is made to fit what is written here.
     */
    private data class HeldSession(
        /** What it was built with; another location is judged against it ([LineSupervision.changeOfLine]). */
        val built: SessionBuild,
        /** What the tun, or the system's proxy setting, points at. Every line listens there. */
        val endpoint: SessionEndpoint,
        /**
         * The machine's own resolvers as they were read before the tun came
         * up: whom every line of the session asks for names. Null in proxy
         * mode, where the system's resolver is behind nothing.
         */
        val resolvers: List<String>?,
        /** Whether the first line was a room: the tun was told so, and goes on believing it. */
        val startedInRoom: Boolean
    )

    /**
     * What the line of a connected session was started with, so that a core or
     * an engine that dies can be started again exactly as it was.
     *
     * Remembered, not read again, because every value here was built into
     * something that outlives the process it describes. The tun's upstream is
     * [corePort], with the login in [socksSettings] for olcRTC, for as long as
     * the tun lives; the system proxy points at [frontPort]. The settings behind them can change while a session
     * runs (the SOCKS port, the routing, the handshake), and a process brought
     * back with today's values would listen where the tun no longer looks.
     *
     * After a change of location it describes the line that was changed to,
     * which was not started with its own port and login but with the
     * session's ([session], [lineBehindTun]). So it does for a line the
     * session went to by itself ([tryBehindTun]).
     */
    private data class SessionLine(
        /** What the session holds; the same for every line of it. */
        val session: HeldSession,
        /**
         * The location as the store had it when this line was started: its
         * id, its name and the server list it came from. A session that goes
         * to another line by itself goes from this one, the line it is on,
         * and not from whatever the store keeps under that id by the time it
         * looks. A refresh of the list can hand the id to another line, of
         * another country even, where two lines share an entry address.
         */
        val entry: LocationEntry,
        val location: LocationConfig,
        val isOlcrtc: Boolean,
        val socksSettings: DesktopSocksProxySettings,
        /** Where the line listens: the core's port, or for olcRTC the engine's own. */
        val corePort: Int,
        val coreRouting: Routing,
        val verboseLogs: Boolean,
        val dtlsProfile: String,
        val desktopMode: DesktopMode,
        /** The port of the front before the engine, in proxy mode under rules; null otherwise. */
        val frontPort: Int?,
        /**
         * Whether this line's own core, rather than a listener of its own,
         * holds the LAN inbound when sharing is on. Only ghostlane-engine
         * does, and only its plan has to be built again for a LAN change.
         */
        val lanInEngine: Boolean = false,
        /**
         * The listener the session was verified through, and its login: the
         * tun's own inbound where the tun has one, else the front, else the
         * line. A restart is verified through the same one, so that Connected
         * keeps meaning what it meant at connect.
         */
        val verifiedThrough: SubscriptionFetchProxy,
        /** On Windows the check also asks whose the default routes are; null elsewhere. */
        val windowsTunInterface: String?,
        /**
         * Whether the core processes of this line are all running,
         * as whoever started them tells it; null for a room reached directly,
         * which has none.
         */
        val coresAlive: (() -> Boolean)?,
        /**
         * The login the line's core, or the front before its engine, demands
         * of whoever connects to it: the endpoint's, for a line that came
         * later. Null for the first line, whose listener is the endpoint as it
         * stands. An engine reached directly takes its login from
         * [socksSettings].
         */
        val login: SocksLogin? = null,
        /** Set when the line goes by its list's rules. */
        val groups: GroupsLaunch? = null
    )

    /**
     * Null until a session is verified, and again once it is stopped: a connect
     * that never carried traffic fails as it always did, and only a session that
     * did has a line worth bringing back.
     */
    @Volatile private var sessionLine: SessionLine? = null

    override fun needsPermission(): Boolean = false

    override fun startVpn() {
        val requestGeneration = ++generation
        operationJob = scope.launch {
            mutex.withLock {
                if (requestGeneration != generation) return@withLock

                val shouldRestart = _status.value is VpnStatus.Connected ||
                        _status.value is VpnStatus.Connecting ||
                        _status.value is VpnStatus.Reconnecting ||
                        process != null ||
                        tunProcess != null

                if (shouldRestart) {
                    // Inside a session another location is another line behind
                    // what the session holds, which is not taken down for it.
                    if (changeLineBehindTun(requestGeneration)) return@withLock
                    // Superseded while that was being decided. The newer
                    // request decides for itself, and has to find the session
                    // as it is, not torn down for a request nobody wants any
                    // more.
                    if (requestGeneration != generation) return@withLock

                    setStatus(VpnStatus.Reconnecting)
                    addLog("Restarting desktop VPN for selected location")
                    stopDesktopMode(finalStatus = false, restarting = true)

                    if (requestGeneration != generation) return@withLock
                }

                startDesktopMode(requestGeneration, isRestart = shouldRestart)
            }
        }
    }

    override fun stopVpn() {
        generation++
        operationJob = scope.launch {
            mutex.withLock {
                stopDesktopMode(finalStatus = true)
            }
        }
    }

    /**
     * olcRTC is addressed by a room on somebody else's SFU and has no host to
     * reach, so its own prober is the only measurement. Everything else names a
     * server in its link, and [DesktopChannelProbe] can measure real HTTP
     * through an isolated instance of that outbound.
     *
     * Until this existed the base implementation answered for olcRTC alone, and
     * a subscription of Reality and Hysteria2 met "Nothing here can be measured"
     * — true of the old code and of nothing else.
     */
    @Volatile private var channelProbe: org.olcbox.app.net.ChannelLatency.Session? = null
    private var connectedLocation: LocationConfig? = null
    @Volatile private var channelProxy: SubscriptionFetchProxy? = null

    override fun canPing(locationConfig: LocationConfig): Boolean {
        val config = locationConfig.normalized()
        if (!config.isComplete()) return false
        if (status.value is VpnStatus.Connected && config == connectedLocation) return true
        // Disconnected olcRTC rooms are deliberately not probed.
        //
        // There is no host to probe: a room is a meeting, not an address, so the only
        // way to time one is the room check, which JOINS the room as a real client,
        // waits for the session to become ready and tears it down. That is a genuine
        // peer occupying a node whose whole capacity is single digits, for a number
        // that is time-to-join rather than latency and is not comparable with the ICMP
        // figures on the rows beside it. A button that says "measure" and quietly
        // connects is worth less than no button.
        if (config.kind == LocationKind.Olcrtc) return false
        return serverEndpoint(config) != null
    }

    private fun serverEndpoint(config: LocationConfig): Pair<String, Int>? =
        config.rawLink
            ?.let { LinkParser.parse(it) }
            ?.takeIf { it.host.isNotBlank() }
            ?.let { it.host to it.port }

    /** The names somebody has to look up before [config]'s line is dialled; none for a room. */
    private fun serverNames(config: LocationConfig): List<String> =
        config.rawLink?.let { LinkParser.parse(it) }?.let(CoreLines::hostnames).orEmpty()

    override suspend fun ping(locationConfig: LocationConfig): Long? {
        // Other entries retain their address probes. Only the active entry
        // measures HTTP through the existing tunnel; never join a spare room.
        if (status.value is VpnStatus.Connected && locationConfig.normalized() == connectedLocation) {
            return measureCurrentChannel()
        }
        val config = locationConfig.normalized()
        if (config.kind != LocationKind.Olcrtc) {
            if (config.rawLink?.let(LinkParser::parse) == null) return null
            return DesktopChannelProbe.measure(config, engine.probes.fresh)
        }
        return OlcRtcConnectionChecker.ping(
            locationConfig = locationConfig,
            deviceId = locationsRepository.getDeviceIdentity(),
            dtlsProfile = OlcrtcDtls.profile(locationsRepository.getRoutingSettings().olcrtcChromeDtls)
        )
    }

    // Not while a kill switch holds traffic, Linux's or the Mac's: a probe's
    // core goes out as any program of the user's does, the block refuses it,
    // and smart connect would take every transport for blocked and move the
    // line to its last resort.
    override val takesGroups: Boolean get() = true

    private val _groupsControl = MutableStateFlow<GroupsControl?>(null)
    override val groupsControl: StateFlow<GroupsControl?> = _groupsControl.asStateFlow()

    /** [groupsLaunch] with what of the list's sets is on the device. */
    private suspend fun groupsWithSets(bundle: LocationBundleV4): GroupsLaunch? =
        locationsRepository.groupsLaunch(bundle)?.let { if (it.services != null) it else it.with(listSets.ready(it.url, it.groups)) }

    private suspend fun refuseNamedServers(groups: GroupsLaunch?) {
        if (groups != null && groups.namesServers()) error(getString(Res.string.rules_need_newer_linux))
    }

    private fun groupsControl(
        launch: GroupsLaunch,
        session: GroupsSession,
        core: GroupsCore,
        write: suspend (GroupsLaunch) -> GroupsSession
    ): GroupsControl = SessionGroupsControl(session, core, keep = { group, member -> launch.keep(locationsRepository, group, member) }, write = write)

    private fun whoseGroups(launch: GroupsLaunch): String =
        if (launch.services != null) "Going by the person's services" else "Going by the rules of the list: ${launch.label}"

    /** The routing of the settings as they are kept now, with what the session was started with outside the line. */
    private suspend fun routingNow(started: Routing): Routing {
        val bundle = locationsRepository.getBundle()
        val active = bundle.locations.firstOrNull { it.storageId == bundle.activeLocationId }
        val settings = bundle.tunnelRouting(active, ready = providerSets::ready)
        val rules = started as? Routing.RuleBased
        if (!settings.needsRules && rules?.outsideApps.isNullOrEmpty()) return Routing.Global
        return settings.toRules(DesktopPaths.appDataDir().resolve("rulesets").toString(), rules?.directDns ?: DirectDns.Servers(emptyList()))
            .copy(outsideApps = rules?.outsideApps.orEmpty())
    }

    override val canProbeTransports: Boolean get() = !holdsTraffic

    /** A kill switch's block stands with no tunnel in front of it: this machine's traffic goes nowhere. */
    private val holdsTraffic: Boolean
        get() = linuxTunController.holdsTraffic || macOsTunController.holdsTraffic || windowsHeldDown

    // Smart connect: the location's core, alone, on its own port and config.
    override suspend fun probeTransport(locationConfig: LocationConfig): Boolean? =
        TransportProbe.passes(locationConfig, starter = engine.probes.fresh)

    override suspend fun measureCurrentChannel(): Long? {
        if (status.value !is VpnStatus.Connected) return null
        val session = channelProbe ?: return null
        val measured = session.measure()
        return measured.takeIf { status.value is VpnStatus.Connected && channelProbe === session }
    }

    override suspend fun checkConnection(locationConfig: LocationConfig): Long? {
        return OlcRtcConnectionChecker.check(
            locationConfig = locationConfig,
            deviceId = locationsRepository.getDeviceIdentity(),
            dtlsProfile = OlcrtcDtls.profile(locationsRepository.getRoutingSettings().olcrtcChromeDtls)
        )
    }

    override fun subscriptionFetchProxy(): SubscriptionFetchProxy? =
        channelProxy.takeIf { status.value is VpnStatus.Connected }

    override suspend fun diagnosticsLog(): String = if (DesktopPaths.os == DesktopOs.MacOS) {
        kotlinx.coroutines.withTimeoutOrNull(DIAGNOSTICS_TIMEOUT_MS) {
            macOsTunController.diagnostics()
        } ?: "tunnel daemon diagnostics timed out"
    } else {
        ""
    }


    /**
     * Stores the SOCKS settings, and nothing else.
     *
     * It used to point the PAC at the port in the settings as well, at once.
     * Inside a session that is the wrong target more often than not: the PAC
     * was given the session's endpoint when the session started
     * ([startSystemProxy]), and that is a core's port, or the front's,
     * whenever the line is not a room reached directly. It went unnoticed
     * because every save was followed by a full restart, which set the PAC
     * again. A full restart no longer always follows: when the settings are,
     * by the time the request is looked at, what the session started with
     * again, only the line is restarted, and the PAC would have stayed where
     * the save put it. So the PAC is the session's, set when the session
     * starts and not touched until it stops. A change of the port or the
     * login is still a full restart ([LineSupervision.changeOfLine]), and
     * that is what applies it.
     */
    fun updateSocksProxySettings(username: String, password: String, port: Int) {
        _socksProxySettings.value = DesktopSocksProxySettings(
            port = port,
            username = username,
            password = password
        ).normalized()
    }

    /** As above: stored, and the PAC left to the session. */
    fun updateSocksProxySettings(settings: DesktopSocksProxySettings) {
        _socksProxySettings.value = settings.normalized()
    }

    fun refreshLanAddresses() {
        _lanAddresses.value = runCatching { DesktopLanProxy.privateAddresses() }.getOrDefault(emptyList())
    }

    fun withTrustedLanAddress(settings: DesktopSocksProxySettings, address: String): DesktopSocksProxySettings =
        settings.copy(
            lanAddress = address,
            lanNetworkId = DesktopLanProxy.networkIdentity(address).orEmpty()
        ).normalized()

    fun isTrustedLanNetwork(settings: DesktopSocksProxySettings): Boolean =
        settings.lanAddress in _lanAddresses.value &&
            settings.lanNetworkId.isNotBlank() &&
            settings.lanNetworkId == DesktopLanProxy.networkIdentity(settings.lanAddress)

    /**
     * Apply LAN-only changes without tearing down and rebuilding the VPN tunnel.
     *
     * The settings are stored and nothing else: the system proxy keeps the
     * target the session gave it. This used to go through
     * [updateSocksProxySettings], which pointed the PAC at the port in the
     * settings. That is the olcRTC engine's port, and the session's target is
     * another one whenever a core carries the line or a front stands before the
     * engine (see where [startSystemProxy] is called). So switching LAN sharing
     * on or off in proxy mode left the browser asking a port nobody listened
     * on, or the engine past the front and its routing rules, until the next
     * connect.
     */
    fun applyLanSharingSettings(settings: DesktopSocksProxySettings) {
        val previous = _socksProxySettings.value.normalized()
        val normalized = settings.normalized()
        _socksProxySettings.value = normalized
        lanControlJob?.cancel()
        lanWatchJob?.cancel()
        lanWatchJob = null
        lanControlJob = null
        val line = sessionLine
        if (
            line != null && _status.value is VpnStatus.Connected &&
            LineSupervision.lanChangeRestartsEngine(normalized, previous, line.lanInEngine)
        ) {
            // The old core holds the old login on its LAN inbound. Stopping
            // the proxy's listener alone would leave that login served until
            // the next connect, which is too late to revoke access.
            restartOnLanChange()
            return
        }
        lanControlJob = scope.launch {
            lanProxy.stop()
            _lanProxyEndpoint.value = null
            _lanProxyHealth.value = null
            if (!normalized.shareOnLan) return@launch
            val upstream = channelProxy
            val requestGeneration = generation
            if (_status.value !is VpnStatus.Connected || upstream == null) return@launch
            startLanSharing(normalized, upstream, requestGeneration)
        }
    }

    /**
     * A change of the LAN half on a line whose core holds the LAN inbound.
     *
     * The tunnel or the system's proxy setting is not touched: what changes
     * is the plan of the line behind it. What holds the old LAN inbound is
     * stopped, the line is remembered with the new LAN settings, and the
     * ordinary restart behind the tunnel builds a new plan from them. The
     * health check of that restart starts the LAN proxy again, once the core
     * with its new inbound answers.
     *
     * A line whose listener is a process of its own, which the LAN proxy stops
     * and starts, needs none of this: [applyLanSharingSettings] keeps the way
     * it has always worked.
     */
    private fun restartOnLanChange() {
        val requestGeneration = generation
        scope.launch {
            mutex.withLock {
                // Read under the mutex, not when the change was pressed: two
                // changes in quick succession must both end with a line built
                // from the settings that stand when the job runs.
                val line = sessionLine ?: return@withLock
                if (requestGeneration != generation || !line.lanInEngine ||
                    _status.value !is VpnStatus.Connected
                ) return@withLock
                // Both doors out of the old settings go before the new core
                // is written: the LAN listener and the line's own inbound.
                stopLanSharing()
                addLog("LAN sharing changed; the line is started again behind the ${line.heldName()} with the new LAN settings")
                lineRestartJob?.cancel()
                lineRestartJob = null
                val settings = _socksProxySettings.value
                val updated = line.copy(
                    socksSettings = line.socksSettings.withLanFrom(settings),
                    session = line.session.copy(
                        built = line.session.built.copy(socks = line.session.built.socks.withLanFrom(settings))
                    )
                )
                sessionLine = updated
                // A room's own process is left running: its login is the
                // SOCKS login, which did not change, and joining the meeting
                // again would cost another password on Linux. What is
                // rebuilt is the part of the line that holds the LAN plan.
                stopDesktopCores()
                restartLineBehindTun(updated, requestGeneration)
            }
        }
    }

    /**
     * The tunnel's kill switch: Linux's ([LinuxKillSwitch]) and the Mac's
     * ([MacKillSwitch]). It is read when the tunnel starts, so switching it on
     * applies at the next connect.
     *
     * Switching it off also ends a hold, and is the one thing besides a new
     * verified session that does. While the block stands with no tunnel, the
     * stop that follows removes it, cleanup and its password included: the
     * screen has no Disconnect while it shows an error, so this is the way
     * out that does not start a connection. Under a running tunnel nothing
     * can be taken away without root, so the block is only no longer kept,
     * and the session ends as it does without the switch.
     */
    fun setKillSwitch(enabled: Boolean) {
        _socksProxySettings.update { it.copy(killSwitch = enabled) }
        if (enabled) return
        val holding = holdsTraffic
        if (windowsHeldDown) endWindowsHold()
        linuxTunController.endHold()
        if (DesktopPaths.os == DesktopOs.MacOS) {
            // The Mac's block is the helper's and needs no password to take
            // away ([MacKillSwitch]), so off is off at once: under a running
            // tunnel, which goes on running, and with none, where the stop
            // that follows only has the status to put right.
            macOsTunController.endHold()
            scope.launch { mutex.withLock { macOsTunController.release() } }
        }
        if (holding) stopVpn()
    }

    init {
        Runtime.getRuntime().addShutdownHook(lanShutdownHook)
        if (ownsMachine) runCatching { lanProxy.cleanupStaleFirewallRules() }
            .onFailure { addLog("LAN sharing: stale firewall cleanup failed: ${it.message}") }
        // The cores an earlier version staged in the app's bin directory are
        // taken away here, on every system: the Linux launcher script does the
        // same on a new install, and Windows and macOS have none.
        runCatching { StaleBinarySweep.sweepAppData() }
            .onSuccess { removed ->
                if (removed.isNotEmpty()) addLog("Removed the cores of an earlier version: ${removed.joinToString()}")
            }
            .onFailure { addLog("Sweep of the cores of an earlier version failed: ${it.message}") }
        // A build that carries the external module's program puts its probe in the slot, as the
        // other platforms do at their start; a build without it leaves the slot empty.
        HostExternal.install()
        if (ownsMachine) clearWhatAKilledRunLeft()
    }

    private fun clearWhatAKilledRunLeft() {
        if (DesktopPaths.os == DesktopOs.Windows) {
            scope.launch {
                // A run that was killed left the system's proxy pointing at a PAC
                // nobody serves, and perhaps a tunnel with no line behind it.
                // The first is put right at once; the second needs administrator
                // rights, so it is swept here only while no session is held, and
                // otherwise at the next connect.
                runCatching { proxyController.recover() }
                    .onFailure { addLog("Windows proxy recovery failed: ${it.message}") }
                if (windowsTunController.journal.read() != null) {
                    mutex.withLock {
                        if (_status.value is VpnStatus.Disconnected) {
                            runCatching { windowsTunController.sweep() }
                                .onFailure { addLog("Windows TUN: what a killed run left could not be swept: ${it.message}") }
                        }
                    }
                }
            }
        }
        // A tunnel outlives the process that asked for it: the daemon keeps the
        // tun after the app is killed, so the app has to ask what is true rather
        // than assume it starts from idle. Assuming idle is the iOS bug that
        // showed "relay idle" over a live tunnel and then tore it down.
        //
        // Stopped rather than adopted into Connected, deliberately: this manager
        // cannot say which location an orphaned tun belongs to, and a connection
        // it cannot describe is worse than a clean restart. Giving the daemon a
        // location tag to hand back is the fix if that proves annoying.
        //
        // Its kill switch's block is another matter, and is kept: it was
        // holding this Mac's traffic when the app went away, and what held it
        // then holds it still ([MacOsTunController.findLeftover]). Stopping the
        // tunnel in front of it leaves a Mac with no network, and setStatus
        // says what holds the traffic and how to let it out.
        if (DesktopPaths.os == DesktopOs.MacOS) {
            scope.launch {
                mutex.withLock {
                    // Proxies a run that was killed left pointing at a line that is gone.
                    runCatching { proxyController.recover() }
                        .onFailure { addLog("macOS proxy recovery failed: ${it.message}") }
                    val left = macOsTunController.findLeftover()
                    if (left.tunnelRuns) {
                        addLog("a tunnel from a previous run was still up; stopping it")
                        macOsTunController.stop()
                    }
                    if (left.blockStands) {
                        addLog(
                            "macOS TUN: a kill switch block from a previous run is in place and holds this Mac's " +
                                "traffic; connect, or turn the kill switch off in the connection settings, to remove it"
                        )
                        if (_status.value is VpnStatus.Disconnected) setStatus(VpnStatus.Disconnected)
                    }
                }
            }
        }
        // The Linux kill switch's block outlives the app as it outlives the
        // tunnel. Found at start, it is a machine with no network and an app
        // that says "not connected": setStatus says what holds the traffic and
        // how to let it out. Not removed here, which would be the cleanup
        // nobody asked for, with its password dialog.
        if (DesktopPaths.os == DesktopOs.Linux) {
            scope.launch {
                mutex.withLock {
                    if (_status.value is VpnStatus.Disconnected && linuxTunController.findLeftoverBlock()) {
                        setStatus(VpnStatus.Disconnected)
                    }
                }
            }
        }
    }

    fun close() {
        runBlocking {
            generation++

            mutex.withLock {
                stopDesktopMode(finalStatus = true)
            }

            scope.cancel()
        }
        runCatching { Runtime.getRuntime().removeShutdownHook(lanShutdownHook) }
    }

    private suspend fun startDesktopMode(requestGeneration: Long, isRestart: Boolean) {
        lineGeneration = requestGeneration
        takenOver = null
        saidTakenOver.set(false)
        setStatus(if (isRestart) VpnStatus.Reconnecting else VpnStatus.Connecting)
        windowsTunRestarts = 0
        // The block is the system-wide tunnel's: a session of another kind does not stand behind it.
        if (DesktopMode.current() != DesktopMode.WindowsTun) endWindowsHold()
        if (DesktopMode.current() != DesktopMode.MacTun) macOsTunController.endRestart()

        val active = locationsRepository.getActiveLocation()
        val picked = active?.location?.normalized()

        if (active == null || picked == null || !picked.isComplete()) {
            giveUpWindowsHold()
            macOsTunController.endRestart()
            setStatus(VpnStatus.Error("No active location"))
            addLog("Add a valid location before starting desktop proxy")
            return
        }

        try {
            val ready = CompletableDeferred<Unit>()
            val startupFailure = CompletableDeferred<String>()
            val desktopMode = DesktopMode.current()
            val saved = locationsRepository.getBundle()
            // By its list's rules, or by the person's services, the session is the lists' servers, groups
            // and rules, and not the location that is picked.
            val groups = groupsWithSets(saved)
            val location = saved.lineOf(picked, groups)
            // The system proxy and the PAC cannot carry a SOCKS login, and the port of a line of the
            // external module always asks for one: refused before anything starts.
            HostExternal.proxyRefusal(OlcSession.external(location), desktopMode == DesktopMode.SystemProxy)?.let { error(it) }
            // The login a line of the module's port asks for is made here, for this start, and carried to
            // the tunnel's consumers by these settings; it is never stored, and no proxy mode is left to read it.
            val writtenSettings = _socksProxySettings.value.normalized().let {
                if (OlcSession.external(location)) it.withModuleLogin() else it
            }

            // The user's own routing with the plan of the server's list laid
            // under it. What is built is this; what the screens show and save
            // stays the user's own.
            val routingSettings = saved.tunnelRouting(active, ready = providerSets::ready)
            groups?.let { addLog(whoseGroups(it)) }
            // Refused before anything is started: a server's name asked for in the tunnel would
            // wait for the tunnel it is to raise.
            if (desktopMode == DesktopMode.LinuxTun && !LinuxTunController.machineCanMarkOwnPackets()) {
                refuseNamedServers(groups)
            }
            val verboseLogs = routingSettings.verboseDebugLogs
            val isOlcrtc = location.kind == org.olcbox.app.net.LocationKind.Olcrtc
            // A room listens on the port of the settings. Held by another program, that port would
            // answer in the room's place, so this session takes a free one.
            val socksSettings = if (isOlcrtc) {
                writtenSettings.copy(
                    port = LoopbackPorts.orFree(writtenSettings.port) { free ->
                        addLog("port ${writtenSettings.port} is held by another program, so this session uses $free")
                    }
                )
            } else {
                writtenSettings
            }
            // Where the rules apply, if anywhere (desktopRulesHome). Global with
            // no rules of the user's keeps every core and tunnel as it was.
            val rulesHome = desktopRulesHome(routingSettings.needsRules)
            if (rulesHome != DesktopRulesHome.Nowhere) {
                addLog("Routing: ${routingSettings.logSummary()}")
                saved.providerRoutingLogLine(active, routingSettings)?.let { addLog(it) }
            }
            // The rules live in the engine's core: for a room, in the front of
            // the session in the same process.
            // The module's program carries no core, so a line of it has no front: its rules are set aside.
            val rulesApply = HostExternal.rulesApply(OlcSession.external(location))
            if (!rulesApply && rulesHome == DesktopRulesHome.Core) addLog(ExternalModule.RULES_NOT_APPLIED)
            // The programs the person keeps outside the line: the Windows tunnel's, and only for a
            // line that has a core of its own to carry the rule.
            val outsideApps = outsideAppsFor(location, desktopMode)
            if (outsideApps.isNotEmpty()) addLog("Apps outside the VPN: ${outsideApps.size} in the list")
            if (outsideApps.isEmpty() && OlcSession.external(location) &&
                OutsideAppsPreference.pathsForSession(desktopMode == DesktopMode.WindowsTun).isNotEmpty()
            ) {
                addLog(OUTSIDE_APPS_NOT_APPLIED)
            }
            // Read once, before the tun comes up: with it the system's list is the tun's as well.
            val machinesResolvers by lazy { DesktopDnsResolver.ownServers() }
            val frontInRoom = isOlcrtc && hasCore(location)
            val coreRouting: Routing = if (
                (rulesHome == DesktopRulesHome.Core && rulesApply) || outsideApps.isNotEmpty() || frontInRoom
            ) {
                val routing = routingSettings.toRules(
                    DesktopPaths.appDataDir().resolve("rulesets").toString(),
                    coreDirectDns(machinesResolvers)
                )
                routing.copy(outsideApps = outsideApps)
            } else {
                Routing.Global
            }
            val dtlsProfile = OlcrtcDtls.profile(routingSettings.olcrtcChromeDtls)
            var frontPort: Int? = null
            // In tunnel mode the line's core serves the system's tunnel itself. Only a line of the
            // external module has no core in it or in front of it: there hev stands before its port.
            val engineTunnel = if (hasCore(location)) tunnelFor(desktopMode) else null
            // The core's listener demands a login where programs are kept outside the line (the
            // rules tell them by it) and beside a tunnel the core serves, where the port is the
            // app's alone: made here for the session, never stored.
            val sessionLogin = if (outsideApps.isEmpty() && engineTunnel == null) null else newSessionLogin()
            // The room runs its front itself and is told the port with it, so the port is taken first.
            if (frontInRoom) {
                stopDesktopCores()
                frontPort = allocateCorePort().let { if (it == socksSettings.port) allocateVerifyPort(it) else it }
            }
            // Which core processes the line cannot do without, as whoever
            // starts them says it; none for a room reached directly.
            var coresAlive: (() -> Boolean)? = null

            if (desktopMode == DesktopMode.WindowsTun) {
                windowsTunController.ensureAdministratorOrRequestRestart()
                // What a killed run left (its hev, its routes, the guard on
                // names) is taken away before the machine's own way out is
                // read, and before the line asks for a name.
                windowsTunController.sweep()
                windowsWayOut = windowsTunController.physicalRoute(say = true).alias
            }

            // Branch on location kind: olcrtc uses the existing engine path
            // (unchanged); the other kinds start a core on the core SOCKS port. The tun/PAC then targets whichever port is active.
            connectedLocation = location.normalized()
            val effectiveSocksPort =
                if (isOlcrtc) {
                    socksSettings.port
                } else {
                    // Stop first: on a reconnect the previous core still holds the
                    // port, and allocating before that made every restart fall back
                    // to a random port for no reason.
                    stopDesktopCores()
                    allocateCorePort()
                }
            activeCorePort = if (isOlcrtc) null else effectiveSocksPort

            // The Mac's hold ([MacKillSwitch]). Behind it nothing of a line's
            // gets out except in the tunnel's group, so in tunnel mode every
            // line's program, a room's engine and a core alike, is the helper's
            // to run. A helper that cannot run one is not connected with: the
            // line would be refused, or the tunnel would have to run unheld.
            val helper = if (desktopMode == DesktopMode.MacTun) macOsTunController.helperNow() else null
            if (helper != null && !helper.current) {
                error(
                    "the tunnel helper does not answer or is from an older build; restart the Mac, " +
                        "then connect again"
                )
            }
            val lineByHelper = desktopMode == DesktopMode.MacTun
            // Whom a line of this session asks for names, its first as those
            // of another location later: the resolvers the machine really has.
            // Never the tunnel's, which answers with addresses that exist only
            // inside it, and a line leaves beside it. In proxy mode nobody by
            // name: the system's resolver is the machine's.
            val ownResolvers = if (desktopMode == DesktopMode.SystemProxy) null else machinesResolvers

            /** The session's first line, started before its tunnel. */
            suspend fun startFirstLine() {
                if (isOlcrtc) {
                    process = startOlcRtcProcessWithFallback(
                        location = location,
                        socksSettings = socksSettings,
                        ready = ready,
                        startupFailure = startupFailure,
                        logOutput = true,
                        privileged = desktopMode == DesktopMode.LinuxTun && engine.room.rootBesideLinuxTun,
                        byHelper = lineByHelper,
                        dtlsProfile = dtlsProfile,
                        dnsServer = ownResolvers?.let(DesktopDnsResolver::engineServers) ?: DesktopDnsResolver.current(),
                        front = frontPort?.takeIf { frontInRoom }?.let {
                            RoomFront.of(it, sessionLogin, coreRouting as Routing.Rules, verboseLogs)
                        },
                        bindToWayOut = desktopMode == DesktopMode.LinuxTun || desktopMode == DesktopMode.MacTun,
                        tunnel = engineTunnel
                    )
                    val olcRtcProcess = process ?: error("olcRTC process is missing")
                    waitForOlcRtcReady(
                        process = olcRtcProcess,
                        ready = ready,
                        startupFailure = startupFailure,
                        socksPort = socksSettings.port,
                        requestGeneration = requestGeneration,
                        privileged = desktopMode == DesktopMode.LinuxTun && engine.room.rootBesideLinuxTun
                    )
                    if (frontInRoom) {
                        // The room's own process runs the front: it said it was
                        // ready once every listener was bound, and its life is
                        // the room's ([process]), so no core is watched beside it.
                        val port = frontPort ?: error("the front's port is missing")
                        if (!waitForCoreSocks(port)) error("the front before the room is not serving on 127.0.0.1:$port")
                        activeCorePort = port
                        addLog("front before olcRTC ready on 127.0.0.1:$port")
                    } else if (coreRouting is Routing.Rules) {
                        frontPort = startOlcRtcFront(socksSettings, coreRouting, verboseLogs, login = sessionLogin)
                        coresAlive = engine.line.frontAlive
                    }
                } else {
                    coresAlive = startDesktopCore(
                        location, effectiveSocksPort, coreRouting, verboseLogs,
                        besideTun = desktopMode == DesktopMode.LinuxTun,
                        bindsToWayOut = desktopMode == DesktopMode.LinuxTun || desktopMode == DesktopMode.MacTun,
                        login = sessionLogin,
                        resolvers = ownResolvers,
                        byHelper = lineByHelper,
                        groups = groups,
                        tunnel = engineTunnel
                    )
                }
            }

            // A room's engine asks for its service's name, a line for its server's.
            val asksForName = isOlcrtc || (groups?.namesServers() ?: serverNames(location).isNotEmpty())
            if (desktopMode == DesktopMode.LinuxTun && asksForName) linuxTunController.letThisRunAsk()

            startFirstLine()

            if (requestGeneration != generation) {
                throw CancellationException("Desktop start superseded")
            }

            var letsEveryLineOut = true

            when (desktopMode) {
                DesktopMode.LinuxTun -> startLinuxTun(
                    // The front's port when a front stands before the room (on
                    // the Rust engine it does in the tunnel too).
                    frontPort ?: effectiveSocksPort,
                    requestGeneration,
                    engineTunnel = engineTunnel,
                    // What hev has to send where the core does not serve the
                    // tunnel: the session's endpoint, as on the other systems.
                    login = LineSupervision.endpointOf(
                        isOlcrtc = isOlcrtc,
                        linePort = effectiveSocksPort,
                        frontPort = frontPort,
                        username = socksSettings.username,
                        password = socksSettings.password
                    ).login
                )
                DesktopMode.WindowsTun -> startWindowsTun(
                    // The front's port when a front stands before the room, as on Linux: hev
                    // signs in where the rules are. None stands unless rules are asked for.
                    frontPort ?: effectiveSocksPort,
                    requestGeneration,
                    location,
                    // What hev has to send, as on Linux: the session's endpoint. Unused where the
                    // core serves the tunnel.
                    login = sessionLogin ?: LineSupervision.endpointOf(
                        isOlcrtc = isOlcrtc,
                        linePort = effectiveSocksPort,
                        frontPort = frontPort,
                        username = socksSettings.username,
                        password = socksSettings.password
                    ).login,
                    sourceInUsername = outsideApps.isNotEmpty(),
                    engineTunnel = engineTunnel
                )
                DesktopMode.MacTun -> letsEveryLineOut = startMacTun(
                    corePort = frontPort ?: effectiveSocksPort,
                    frontStands = frontPort != null,
                    isOlcrtc = isOlcrtc,
                    socksSettings = socksSettings,
                    location = location,
                    manyServers = groups != null,
                    tunnel = engineTunnel
                )
                DesktopMode.SystemProxy ->
                    startSystemProxy(
                        // The cores and the front listen without authentication;
                        // only the olcRTC engine, reached directly, uses the
                        // stored credentials.
                        if (isOlcrtc && frontPort == null) {
                            socksSettings.copy(port = effectiveSocksPort)
                        } else {
                            socksSettings.copy(
                                port = frontPort ?: effectiveSocksPort, username = "", password = ""
                            )
                        },
                        requestGeneration
                    )
            }

            // The tunnel's own word, where it differs from what was asked of the machine.
            if (desktopMode == DesktopMode.LinuxTun && linuxTunController.namesStayInTunnel) refuseNamedServers(groups)

            if (isOlcrtc) {
                val olcRtcProcess = process ?: error("olcRTC process is missing")
                if (!olcRtcProcess.isAlive) {
                    error("olcRTC exited before desktop proxy was enabled")
                }
                startProcessExitWatchers(
                    desktopMode = desktopMode,
                    olcRtcProcess = olcRtcProcess,
                    currentTunProcess = tunProcess,
                    requestGeneration = requestGeneration
                )
            } else {
                if (!engine.line.anyRunning()) {
                    error("core exited before desktop proxy was enabled")
                }
                // hev is watched behind a core line as it is behind a room.
                // Nothing did: its death would have left the status Connected
                // with no tunnel under it.
                if (desktopMode == DesktopMode.LinuxTun) {
                    startTunExitWatcher(tunProcess ?: error("TUN process is missing"))
                }
            }
            if (frontPort != null && !frontInRoom && !engine.line.frontAlive()) {
                error("the front exited before desktop proxy was enabled")
            }

            if (desktopMode == DesktopMode.MacTun) {
                startMacTunWatcher(requestGeneration)
            }

            // Prove it before claiming it. Every failure in the field so far reported
            // "connected" — a port collision, a rejected certificate, a browser that
            // never used the proxy — because the status meant "we ran the steps", not
            // "traffic reaches the internet".
            // Through the front when there is one: it has no auth, and a green
            // light has to be about the chain the traffic actually takes. Only
            // the olcRTC core's own listener has a login.
            val directToOlcrtc = isOlcrtc && frontPort == null
            // With programs kept outside the line, the listener the tunnel signs in to demands the
            // session's own login, and so does the check.
            val checkUser = sessionLogin?.username ?: if (directToOlcrtc) socksSettings.username else ""
            val checkPassword = sessionLogin?.password ?: if (directToOlcrtc) socksSettings.password else ""
            channelProxy = SubscriptionFetchProxy(
                socksSettings.host,
                frontPort ?: effectiveSocksPort,
                checkUser,
                checkPassword
            )
            val spareAtStart = takeoverKnown
            suspend fun verify() = org.olcbox.app.net.TunnelVerifier.verify(
                socksHost = socksSettings.host,
                socksPort = frontPort ?: effectiveSocksPort,
                username = checkUser,
                password = checkPassword
            )
            var exit = verify()
            // A core line dials for the first time here, so the first word of a
            // program that takes its connections over comes with this check: the
            // server gets its way past the tunnel now, and the check is made again.
            if (exit == null && desktopMode == DesktopMode.WindowsTun && takeoverKnown && !spareAtStart) {
                if (groups != null) error(MANY_SERVERS_TAKEN_OVER)
                if (requestGeneration != generation) throw CancellationException("Desktop start superseded")
                spareServersPastTun(windowsSpared(location))
                exit = verify()
            }
            if (requestGeneration != generation) {
                throw CancellationException("Desktop start superseded")
            }

            val transport = when (desktopMode) {
                DesktopMode.LinuxTun -> "Desktop Linux TUN"
                DesktopMode.WindowsTun -> "Desktop Windows TUN"
                DesktopMode.MacTun -> "Desktop macOS TUN"
                DesktopMode.SystemProxy -> "Desktop proxy"
            }
            if (exit == null) {
                // The tunnel is up as far as we could set it up, but nothing came
                // back. Say so plainly rather than showing a green light.
                if (desktopMode == DesktopMode.MacTun) {
                    // And say which half: the tunnel's own words, and the line asked
                    // without the tunnel. On a Mac in the field this error stood alone
                    // in the log, and nothing in it told a tunnel that was not serving
                    // from a room that carried nothing.
                    explainNothingCameBack(
                        host = socksSettings.host,
                        linePort = frontPort ?: effectiveSocksPort,
                        username = sessionLogin?.username
                            ?: if (isOlcrtc && frontPort == null) socksSettings.username else "",
                        password = sessionLogin?.password
                            ?: if (isOlcrtc && frontPort == null) socksSettings.password else ""
                    )
                }
                error("$transport is up but no traffic reached the internet through it")
            }
            _exitInfo.value = exit
            // LAN settings may change while the primary tunnel is still being
            // verified. Read the current value here so a regenerated password or
            // an off toggle cannot start a listener with the stale snapshot.
            val currentLanSettings = _socksProxySettings.value
            if (currentLanSettings.shareOnLan) {
                startLanSharing(currentLanSettings, channelProxy!!, requestGeneration)
            }
            // The session holds its tunnel from here, the first verified
            // connection: a core or an engine that dies after this is started
            // again behind it with what is written down now, and another
            // location is started behind it as a line that fits it.
            val line = SessionLine(
                groups = groups,
                session = HeldSession(
                    built = SessionBuild(
                        mode = desktopMode,
                        routing = routingSettings,
                        // As they are written: what a later look compares with the settings.
                        socks = writtenSettings,
                        letsEveryLineOut = letsEveryLineOut,
                        outsideApps = outsideApps,
                        tunnel = engineTunnel
                    ),
                    endpoint = LineSupervision.endpointOf(
                        isOlcrtc = isOlcrtc,
                        linePort = effectiveSocksPort,
                        frontPort = frontPort,
                        username = socksSettings.username,
                        password = socksSettings.password
                    ).let { if (sessionLogin != null) it.copy(login = sessionLogin) else it },
                    resolvers = ownResolvers,
                    startedInRoom = isOlcrtc
                ),
                entry = active,
                location = location,
                isOlcrtc = isOlcrtc,
                socksSettings = socksSettings,
                corePort = effectiveSocksPort,
                coreRouting = coreRouting,
                verboseLogs = verboseLogs,
                dtlsProfile = dtlsProfile,
                desktopMode = desktopMode,
                frontPort = frontPort,
                lanInEngine = lanInEngine,
                verifiedThrough = channelProxy ?: error("the session has no listener to verify it through"),
                windowsTunInterface = if (desktopMode == DesktopMode.WindowsTun) windowsTunInterface else null,
                coresAlive = coresAlive,
                // The login a core or a front is started again with, where the session made one.
                login = sessionLogin
            )
            sessionLine = line
            setStatus(VpnStatus.Connected)
            tellOfTakenOver()
            engine.sessionUp(desktopMode)
            addLog("$transport connected — exit ${exit.label()}")
            startCoreWatcher(line, requestGeneration)
            startSilenceWatcher(line, requestGeneration)
        } catch (e: Exception) {
            if (e is CancellationException) {
                addLog("Desktop start cancelled")
            } else if (e is AdminRightsRefused) {
                // The system's own words are for the log; the screen says what to do.
                addLog("Administrator rights were refused: ${e.said}")
            } else {
                addLog("Desktop start failed: ${e.message}")
            }

            // A start given up for a newer request leaves the hold to that one, which starts or ends it.
            stopDesktopMode(finalStatus = false, restarting = e is CancellationException)

            if (e !is CancellationException && requestGeneration == generation) {
                giveUpWindowsHold()
                val why = e.message ?: "Desktop start failed"
                val failed = VpnStatus.Error(takenOver?.let { OlcrtcFailure.becauseTakenOver(why, it) } ?: why)
                setStatus(failed)
                // Behind a kill switch's block the screen shows the block's own
                // sentence, the one that stood there before this attempt.
                failureHiddenByHold(requested = failed, shown = _status.value)?.let { reason ->
                    val said = noticeText(OlcrtcFailure.describe(reason))
                    _notices.tryEmit(getString(Res.string.connect_failed_because, said))
                }
            }
        }
    }

    private suspend fun startLinuxTun(
        socksPort: Int,
        requestGeneration: Long,
        engineTunnel: EngineTunnel?,
        login: SocksLogin?
    ) {
        tunProcess = if (engineTunnel != null) {
            linuxTunController.startForEngine(
                engineTunnel,
                socksPort,
                killSwitch = _socksProxySettings.value.killSwitch,
                abandoned = { requestGeneration != generation }
            )
        } else {
            startLinuxHev(socksPort, requestGeneration, login)
        }

        if (requestGeneration != generation) {
            throw CancellationException("Desktop start superseded")
        }

        startTunLogReader(tunProcess ?: error("the tunnel's process is missing"))
        tunnelTraffic = LinuxTunTraffic()
    }

    /** hev in front of [socksPort], for a line with no core to serve the tunnel. */
    private suspend fun startLinuxHev(socksPort: Int, requestGeneration: Long, login: SocksLogin?): Process {
        val hevBinary = DesktopNativeAssets.resolveHevSocks5TunnelBinary()
        // Root runs only a copy that has the hash of the program this build carries.
        val hevSha256 = LinuxRoot.bundledSha256("native/${DesktopNativeAssets.hevSocks5TunnelFileName()}")
            ?: error("this build carries no hev-socks5-tunnel, and root runs nothing else")
        return linuxTunController.start(
            hevBinary,
            hevSha256,
            socksPort,
            killSwitch = _socksProxySettings.value.killSwitch,
            username = login?.username.orEmpty(),
            password = login?.password.orEmpty(),
            abandoned = { requestGeneration != generation }
        )
    }

    /**
     * The Windows tunnel. Where the session's core serves it
     * ([engineTunnel]), another run of ghostlane-engine keeps the Wintun
     * adapter and the line's engine takes it. Where it does not, hev (with the
     * adapter) sends the machine's traffic to the line, which is listening on
     * [socksPort] and demanding [login]. Either way [WindowsTunController] makes
     * the split routes, keeps what it made in a journal, and puts the guard on
     * names in; what a killed run left is swept first. The line's own sockets
     * leave by the interface read before the tun ([windowsWayOut]), so nothing
     * here needs a rule on the line's program.
     *
     * Only the line's server address is spared a pass through the adapter
     * ([windowsSpared]): it keeps the line's first packets off the tun while
     * the route table changes, and lets another program that takes the line's
     * connections over reach the server. A line that comes later has its own
     * for that program alone ([spareServersPastTun]). A room has none.
     */
    private suspend fun startWindowsTun(
        socksPort: Int,
        requestGeneration: Long,
        location: LocationConfig,
        login: SocksLogin?,
        sourceInUsername: Boolean,
        engineTunnel: EngineTunnel?
    ) {
        val program = if (engineTunnel != null) {
            DesktopNativeAssets.ensureWintunRuntime()
            HostAssets.resolve()
        } else {
            DesktopNativeAssets.resolveHevWindowsBinary()
        }
        val spared = windowsSpared(location)
        // Windows asks every interface's resolver for a name, so with the
        // tunnel up each one would still go to the local network's resolver in
        // the clear. The tun answers every name, and the guard ([WindowsDnsGuard])
        // refuses the system's DNS client every other resolver, whatever the
        // first line is. It holds that client alone: a room's engine goes on
        // asking the network's own resolver from its own sockets, which is what
        // finds its carrier on a network that answers nobody else's.
        val plan = WindowsTunPlan(
            socksPort = socksPort,
            spared = spared.map { it.address },
            username = login?.username.orEmpty(),
            password = login?.password.orEmpty(),
            sourceInUsername = sourceInUsername,
            holdPrograms = lineBinaryPaths() +
                listOfNotNull(ProcessHandle.current().info().command().orElse(null)),
            servers = spared,
            engine = engineTunnel
        )
        val started = windowsTunController.startTunnel(program, plan)
        tunProcess = started
        windowsTunInterface = plan.adapter
        tunnelTraffic = WindowsAdapterTraffic(plan.adapter)
        if (requestGeneration != generation) throw CancellationException("Desktop start superseded")
        startTunExitWatcher(started)
        if (windowsTunController.holdRefused) _notices.tryEmit(noticeText(WINDOWS_HOLD_REFUSED))
        addLog("Windows TUN ready; the line leaves by ${windowsWayOut ?: "the physical interface"}")
        addLog("Windows TUN answers every name; the system's DNS client is refused every other resolver")
    }

    private fun onWindowsTunOutput(line: String) {
        if (org.olcbox.app.vpn.desktop.WindowsTunController.filterEngineRefused(line)) {
            windowsFilterEngineRefused = true
        }
        addLog(line)
    }

    /**
     * Every binary a line can run, as a tun's process rule names them: the two
     * cores and the olcRTC engine, whichever of them the line at hand runs.
     *
     * The rule is the session's and the line is not. Naming only the binaries
     * of the line a session started with let that line out and no other, which
     * is one of the reasons another location had to be another tun. A binary
     * this build does not carry is left out and is not an error: a connect
     * that needs none of it worked before it was asked about here.
     */
    private fun lineBinaryPaths(): List<String> {
        // ProcessHandle.Info.command() may be empty on Windows. Exact process
        // paths are useful when present; known resolved binaries are the safe
        // fallback for the process bypass rule.
        val running = (listOfNotNull(process) + engine.line.runningProcesses())
            .mapNotNull { it.info().command().orElse(null) }
        val bundled = buildList<Path> {
            addAll(engine.line.binaries())
            // The external module's program, when the build carries one, is let out as the engine is.
            val engines = runCatching { engine.room.binaries() }.getOrDefault(emptyList()) +
                runCatching { engine.room.moduleBinaries() }.getOrDefault(emptyList())
            addAll(engines)
            // And where the Mac's helper keeps the copy it runs under the kill switch.
            if (DesktopPaths.os == DesktopOs.MacOS) {
                engines.forEach { add(Path.of(macOsTunController.lineProgram(it))) }
            }
        }
        return LineConfigs.processPaths(running, bundled)
    }

    /**
     * What a start of [location] in [mode] hands the engine of "Apps outside the VPN": the
     * enabled entries in the Windows tunnel, for a line that has a core to carry the rule;
     * nothing for the other modes and for a line of the external module, whose program has none.
     */
    private fun outsideAppsFor(location: LocationConfig, mode: DesktopMode): List<String> {
        val moduleLine = OlcSession.external(location)
        return if (HostExternal.rulesApply(moduleLine)) {
            OutsideAppsPreference.pathsForSession(mode == DesktopMode.WindowsTun)
        } else {
            emptyList()
        }
    }

    /** A login made for one session, never stored. */
    private fun newSessionLogin(): SocksLogin = SocksLogin(
        "ghostlane-${DesktopSocksProxySettings.randomToken(8)}",
        DesktopSocksProxySettings.randomToken(24)
    )

    private suspend fun awaitWindowsTunTraffic(
        requestGeneration: Long,
        verifyPort: Int,
        verifyUsername: String,
        verifyPassword: String,
        interfaceName: String,
        overallDeadline: Long
    ): org.olcbox.app.net.TunnelExit? {
        val deadline = minOf(overallDeadline, System.currentTimeMillis() + WINDOWS_TUN_READY_TIMEOUT_MS)
        while (System.currentTimeMillis() < deadline && tunProcess?.isAlive == true) {
            if (requestGeneration != generation) throw CancellationException("Desktop start superseded")
            val exit = org.olcbox.app.net.TunnelVerifier.verify(
                socksHost = "127.0.0.1",
                socksPort = verifyPort,
                username = verifyUsername,
                password = verifyPassword,
                timeoutMs = WINDOWS_TUN_PROBE_TIMEOUT_MS
            )
            if (exit != null && windowsTunController.ownsDefaultRoutes(interfaceName)) return exit
            delay(WINDOWS_TUN_RETRY_DELAY_MS)
        }
        return null
    }

    /**
     * The server's IPv4 address, the one the line at hand dials: its link's, or
     * the one its name was given; and its second server's where it has one. Only
     * where an engine's log has said another program takes its connections over
     * ([takeoverKnown]): the route past the tunnel and the way past the hold are
     * that program's, and a name alone must not earn them.
     */
    private fun windowsSpared(location: LocationConfig): List<HeldServer> {
        if (!takeoverKnown) return emptyList()
        val server = serverEndpoint(location)?.first ?: return emptyList()
        val address = (if (XrayConfig.isIpLiteral(server)) server else lineServer) ?: return emptyList()
        return heldServers(location.rawLink, address, lineDownload)
    }

    /**
     * [servers], those of a line that comes later in a Windows tunnel's
     * session, get the route past the tunnel that the first line's were given
     * when the tunnel came up, in the place of the line's before. The engine
     * needs none, its sockets are held to the card. A program that takes its
     * connections over dials the server itself, and without the route what it
     * dials enters the tunnel, so it is laid where the engine's log has said
     * there is such a program, and nobody else waits for it. Not to be had, it
     * costs the line and not the session: the engine says then what stands in
     * its way.
     */
    private suspend fun spareServersPastTun(servers: List<HeldServer>) {
        if (!takeoverKnown || servers.isEmpty()) return
        try {
            windowsTunController.spare(servers.map { it.address })
            windowsTunController.permitServers(servers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            addLog("Windows TUN: the server got no route past the tunnel: ${e.message}")
        }
    }

    private suspend fun startSystemProxy(
        socksSettings: DesktopSocksProxySettings,
        requestGeneration: Long
    ) {
        pacServer.start(socksHost = socksSettings.host, socksPort = socksSettings.port)
        _proxySocksPort.value = socksSettings.port
        _proxyPacUrl.value = pacServer.url
        proxyController.enable(
            org.olcbox.app.vpn.desktop.DesktopProxyTarget(
                pacUrl = pacServer.url,
                socksHost = socksSettings.host,
                socksPort = socksSettings.port,
                username = socksSettings.username,
                password = socksSettings.password
            )
        )

        if (requestGeneration != generation) {
            throw CancellationException("Desktop start superseded")
        }
    }

    /**
     * Start the macOS tunnel in front of the engine this manager has already
     * started: the daemon makes a utun that engine serves, or runs hev, whose
     * tun feeds the engine's port on localhost.
     *
     * olcRTC has no server host in a link — it is addressed by a room on somebody
     * else's SFU — so there is nothing to exclude from the tunnel for it, and
     * [serverEndpoint] returning null is the honest answer rather than a gap.
     *
     * The exclusion is the first line's and stays in the tun for as long as it
     * lives. What lets a line for another location out, and an engine that has
     * to sign in again, is the rule on the binaries a line can run
     * ([lineBinaryPaths]), which the Windows tun has always had. True when the
     * tun was started with that rule ([MacOsTunController.start]).
     */
    private suspend fun startMacTun(
        corePort: Int,
        /** The port is the front's, which demands no login; the engine's own, behind it, does. */
        frontStands: Boolean,
        isOlcrtc: Boolean,
        socksSettings: DesktopSocksProxySettings,
        location: LocationConfig,
        /** The tunnel the line's engine was told of; null where hev stands in front of its port. */
        tunnel: EngineTunnel?,
        manyServers: Boolean = false
    ): Boolean {
        // The Mac's tunnel is served by ghostlane-engine, or by hev in front of
        // it, asked of the helper in fields. The helper takes no config and no rule-set file, and has
        // no verify inbound or local API: the line is checked through its own
        // port, and the tunnel's bytes are read from its interface.
        // A PAC URL of ours that an older build left enabled in the system
        // (#139): switched off before the tunnel, bounded, never a reason to fail.
        clearOwnProxyLeftovers()
        val server = serverEndpoint(location)?.first?.takeUnless { manyServers }
        val letsEveryLineOut = macOsTunController.start(
            corePort = corePort,
            // The tun's hev signs in to the engine's port with the login the
            // olcRTC engine demands; the cores' own inbounds have no auth.
            username = if (isOlcrtc && !frontStands) socksSettings.username else "",
            password = if (isOlcrtc && !frontStands) socksSettings.password else "",
            serverHost = server,
            serverAddress = lineServer,
            downloadAddress = lineDownload,
            killSwitch = _socksProxySettings.value.killSwitch,
            tunnel = tunnel,
            manyServers = manyServers,
        )
        macTunActive = true
        // Up when the helper says so and the engine has the interface: until then what
        // enters it goes nowhere.
        if (tunnel != null && !tunnel.awaitTaken(TUNNEL_TAKE_MS)) {
            error("the engine did not take the tunnel ${tunnel.interfaceName}")
        }
        tunnelTraffic = macOsTunController.engineTunName?.let { MacTunTraffic(it) }
        return letsEveryLineOut
    }

    private suspend fun clearOwnProxyLeftovers() {
        // Its own scope: the blocking commands cannot be cancelled, so the wait
        // is what is bounded, and a slow `networksetup` finishes on its own.
        val job = CoroutineScope(Dispatchers.IO).async { proxyController.clearOwnLeftovers() }
        try {
            if (withTimeoutOrNull(OWN_PAC_CLEANUP_WAIT_MS) { job.await() } == null) {
                addLog("macOS TUN: clearing a leftover PAC took longer than ${OWN_PAC_CLEANUP_WAIT_MS / 1000} s, going on")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            addLog("macOS TUN: clearing a leftover PAC failed: ${e.message}")
        }
    }

    /**
     * What stands behind "no traffic reached the internet" on a Mac's tunnel:
     * what the tunnel helper said of a trouble, and what the line
     * answers when it is asked on its own port, with no tunnel in front of it.
     * One of the two is the half that does not carry.
     */
    private suspend fun explainNothingCameBack(host: String, linePort: Int, username: String, password: String) {
        logWhatTheTunnelSaid()
        var said = "no reason given"
        val exit = org.olcbox.app.net.TunnelVerifier.verify(
            socksHost = host,
            socksPort = linePort,
            username = username,
            password = password,
            timeoutMs = LINE_ASKED_ALONE_MS,
            probeUrls = listOf(org.olcbox.app.net.TunnelVerifier.PROBE_URL),
            onFailure = { said = "${it.reason} (after ${it.tookMs} ms)" }
        )
        addLog(
            if (exit != null) {
                "The line itself, asked on its own port, reaches the internet (exit ${exit.label()}): " +
                    "what does not carry is the tunnel in front of it"
            } else {
                "The line itself, asked on its own port, brought nothing back either: $said"
            }
        )
    }

    private suspend fun logWhatTheTunnelSaid() {
        val troubles = TunnelSettle.troubles(runCatching { macOsTunController.diagnostics() }.getOrDefault(""))
        if (troubles.isEmpty()) {
            addLog("macOS TUN: the tunnel helper said nothing of a trouble")
        } else {
            troubles.forEach { addLog("macOS TUN, the tunnel helper: $it") }
        }
    }

    /**
     * A port for the TUN process's own verification inbound, never the carrier core's.
     *
     * Verifying through the core's port would prove the core works and say
     * nothing about the tun in front of it — which is the half that is new, so it
     * is the half a green light has to be about.
     *
     * The port of choice is [preferredVerifyPort]'s: next to the core's, but never
     * the PAC server's old port, which other things on the machine still ask for.
     */
    private fun allocateVerifyPort(corePort: Int): Int {
        val preferred = preferredVerifyPort(corePort)
        if (isLocalPortFree(preferred)) return preferred
        return runCatching {
            java.net.ServerSocket().use { socket ->
                socket.bind(java.net.InetSocketAddress("127.0.0.1", 0))
                socket.localPort
            }
        }.getOrNull() ?: preferred
    }

    /**
     * Start a core on the core SOCKS port.
     *
     * Returns the question of whether what it started is still running. It is
     * handed back rather than worked out again by the session's watcher because
     * the answer depends on the shape chosen here: XHTTP under rules is two
     * processes, and asking whether either core runs would call that line alive
     * with half of it gone.
     *
     * [besideTun] is the Linux tunnel. Its rule sends every user's traffic into
     * the tun and lets only root keep the main table, and a core runs as the
     * user: its own connection to the server went into the tun with the rest,
     * came back to its own port, and no line a core carries could connect
     * there. So the core is bound to the physical interface, which a socket
     * needs no privilege for since Linux 5.7 and which the tun's route does
     * not match. The core is told the interface's name once.
     *
     * [login] is the endpoint's, demanded by whatever listens on [port]: for a
     * line that comes later in a session, when another location is chosen
     * ([lineBehindTun]). [resolvers] are who is asked for a server's name
     * besides the system: the machine's own, read before the tun came up, null
     * in proxy mode. They are for Windows and macOS, where the system's list
     * is the tun's once it is up; under [besideTun] they are read again every
     * time. [byHelper] is a Mac's tunnel: the helper runs the line ([MacKillSwitch]).
     */
    private suspend fun startDesktopCore(
        location: LocationConfig,
        port: Int,
        routing: Routing,
        verboseLogs: Boolean,
        besideTun: Boolean = false,
        /**
         * The line binds its sockets to the interface the machine leaves by:
         * beside the Linux tunnel, and behind the macOS tunnel, which takes
         * every route the engine's own sockets would otherwise follow.
         */
        bindsToWayOut: Boolean = besideTun,
        login: SocksLogin? = null,
        resolvers: List<String>? = null,
        byHelper: Boolean = false,
        tunnel: EngineTunnel? = null,
        groups: GroupsLaunch? = null
    ): () -> Boolean {
        val raw = location.rawLink ?: error("core location has no link")
        val spec = org.olcbox.app.net.LinkParser.parse(raw) ?: error("unparseable core link")
        stopDesktopCores()
        // A line started again carries the launch and the routing of the session's start, and a session by
        // groups has taken what the person changed of either since without a new start.
        val chosen = groups?.withChoicesOf(locationsRepository.getBundle().settings)
        val routed = if (groups == null) routing else routingNow(routing)
        val serverResolver = when {
            // In the Linux tunnel the machine's resolvers are read now, for a
            // later line as for the first. The tun does not change what the
            // default interface says of them, so the answer is as good as it
            // was when the session started, and better once the machine has
            // moved to another network inside the session: the ones kept from
            // the start are then resolvers that are no longer there.
            besideTun -> DirectDns.Servers(DesktopDnsResolver.linuxDirectDnsServers())
            resolvers != null -> DirectDns.Servers(resolvers)
            else -> null
        } ?: groups?.let { DirectDns.Servers(DesktopDnsResolver.ownServers()) }
        // A program that takes this app's connections over is let past the tunnel by the server's
        // address, and a session with many has no one address.
        if (groups != null && takeoverKnown && DesktopMode.current() == DesktopMode.WindowsTun) {
            throw RulesTakenOver()
        }
        markLineStart()
        val started = engine.line.start(
            LineRequest(
                spec = spec,
                kind = "${location.kind}",
                port = port,
                routing = routed,
                verboseLogs = verboseLogs,
                login = login,
                serverResolver = serverResolver,
                autoDetectInterface = bindsToWayOut,
                // In the Windows tun every line is bound: the tunnel's adapter takes the
                // machine's default route, and nothing else leaves it.
                bindInterface = windowsWayOut,
                anotherPort = ::allocateVerifyPort,
                runner = macOsTunController.takeIf { byHelper },
                beforeLaunch = { server, second -> spareServersPastTun(heldServers(location.rawLink, server, second)) },
                tunnel = tunnel,
                groups = chosen
            )
        )
        lineStartDone()
        _groupsControl.value = groups?.let { launch ->
            val session = started.groups ?: return@let null
            started.core?.let { core -> groupsControl(launch, session, core) { started.rewrite(it, routingNow(routing)) } }
        }
        lineServer = started.server
        lineDownload = started.download
        val alive = started.alive
        addLog(started.said)
        if (!waitForCoreSocks(port) || !alive()) {
            val exit = started.exitCode()
            error(
                "core SOCKS not ready on 127.0.0.1:$port" +
                    (exit?.let { " (core exited with code $it — see the lines above)" } ?: "")
            )
        }
        started.core?.let { core -> started.groups?.tell(core) }
        addLog("core ready on 127.0.0.1:$port")
        return alive
    }

    /**
     * A core between the proxy and olcRTC, so the routing rules see every
     * connection before the relay does. The engine keeps its own port and its
     * credentials; the front listens without any, like the cores do.
     *
     * [heldPort] is the port of a front that died in a running session. The
     * system proxy was pointed at it when the session started and still is, so
     * the front comes back there or not at all: on any other port it would be
     * running and unreachable. It is also the session's endpoint, for the
     * front before a room that was changed to, and [login] is what the
     * endpoint demands there.
     */
    private suspend fun startOlcRtcFront(
        socksSettings: DesktopSocksProxySettings,
        routing: Routing.Rules,
        verboseLogs: Boolean,
        heldPort: Int? = null,
        login: SocksLogin? = null
    ): Int {
        stopDesktopCores()
        val port = heldPort ?: allocateCorePort()
        markLineStart()
        engine.line.startFront(
            FrontRequest(
                enginePort = socksSettings.port,
                engineUsername = socksSettings.username,
                enginePassword = socksSettings.password,
                port = port,
                routing = routing,
                verboseLogs = verboseLogs,
                login = login
            )
        )
        lineStartDone()
        addLog("front for olcRTC starting on 127.0.0.1:$port")
        if (!waitForCoreSocks(port) || !engine.line.frontAlive()) {
            error(
                "front not running on 127.0.0.1:$port" +
                    (engine.line.frontExitCode()?.let { " (exited with code $it — see the lines above)" } ?: "")
            )
        }
        activeCorePort = port
        addLog("front ready on 127.0.0.1:$port")
        return port
    }

    /**
     * Port for the core's SOCKS listener.
     *
     * Prefers the well-known core port so logs stay predictable, but never insists
     * on it: the PAC server, an olcRTC session or an unrelated app on the user's
     * machine may already hold it, and binding a taken port used to fail the whole
     * connect with a bare "Address already in use".
     */
    private suspend fun allocateCorePort(): Int {
        val preferred = org.olcbox.app.net.XrayConfig.XRAY_SOCKS_PORT
        // A core that was just told to stop can hold its listener for a moment;
        // wait that out before giving up on the predictable port.
        val deadline = System.currentTimeMillis() + CORE_PORT_RELEASE_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (isLocalPortFree(preferred)) return preferred
            delay(CORE_PORT_RELEASE_POLL_MS)
        }
        val fallback = runCatching {
            java.net.ServerSocket().use { socket ->
                socket.bind(java.net.InetSocketAddress("127.0.0.1", 0))
                socket.localPort
            }
        }.getOrNull() ?: preferred
        addLog("core port $preferred is busy, using $fallback")
        return fallback
    }

    private fun isLocalPortFree(port: Int): Boolean = runCatching {
        java.net.ServerSocket().use { socket ->
            socket.reuseAddress = false
            socket.bind(java.net.InetSocketAddress("127.0.0.1", port))
        }
        true
    }.getOrDefault(false)

    /**
     * Where the rules' direct names are asked. The core cannot name the system's resolver, so it is
     * given the machine's own servers, read outside the tunnel
     * ([DesktopDnsResolver.ownServers]; none left gives the public fallback).
     */
    private fun coreDirectDns(own: List<String>): DirectDns = DirectDns.Servers(own)

    private fun stopDesktopCores() {
        _groupsControl.value = null
        engine.line.stopNow()
        activeCorePort = null
    }

    /**
     * Marks a line start before the engine runs. ghostlane-engine writes what
     * its core holds when it starts ([LanCores.lineStarted]), which is how a
     * session knows whether a LAN change has to reach the line itself or only
     * the LAN proxy's listener.
     */
    private fun markLineStart() {
        LanCores.lineStarted(null, LAN_ENGINE_START_MARK)
        lanInEngine = false
    }

    private fun lineStartDone() {
        lanInEngine = LanCores.currentLine().reason != LAN_ENGINE_START_MARK
    }

    /** The current LAN half on a snapshot taken when the line was started. */
    private fun DesktopSocksProxySettings.withLanFrom(settings: DesktopSocksProxySettings): DesktopSocksProxySettings =
        copy(
            shareOnLan = settings.shareOnLan,
            lanAddress = settings.lanAddress,
            lanNetworkId = settings.lanNetworkId,
            lanPort = settings.lanPort,
            lanUsername = settings.lanUsername,
            lanPassword = settings.lanPassword
        ).normalized()

    /**
     * Gives a line that was just stopped a moment to stop listening on [port].
     * A process that was told to stop can hold its listener a little longer
     * ([allocateCorePort] waits the same out), and the line that follows has
     * no other port to take: started into a port still listened on, it would
     * be a failed attempt and a wait of two seconds where a tenth was enough.
     *
     * Asked by connecting, not by binding as [isLocalPortFree] asks. What the
     * old line had accepted lingers on its port after the line is gone, for
     * as long as a minute: the line closed those connections first, which a
     * full restart never did, since there the tun at their other end went
     * first. A bind that does not reuse the address can be refused for all of
     * that time. A listener that does reuse it, as the cores and the engine
     * do, is not, so the question is only whether anybody still listens.
     */
    private suspend fun awaitPortReleased(port: Int, requestGeneration: Long) {
        val deadline = System.currentTimeMillis() + CORE_PORT_RELEASE_TIMEOUT_MS
        while (
            requestGeneration == generation &&
            canConnectToSocks(port) &&
            System.currentTimeMillis() < deadline
        ) {
            delay(CORE_PORT_RELEASE_POLL_MS)
        }
    }

    /**
     * A line is not started on a port where something still listens.
     *
     * The waits that follow a start take a port that answers for the new
     * process's own. With the line before it still there, they would call a
     * line up that is not, and the session's check would then pass through
     * the old one. A process that was told to stop is not always gone when
     * the call returns: [stopProcess] gives it four seconds and goes on, and
     * on Linux the engine runs as root, which this process does not. Until
     * the old listener is gone the attempt fails here, with a message, and is
     * made again after its wait.
     */
    private fun requireNoListener(port: Int) {
        if (canConnectToSocks(port)) error("port $port still answers to another process")
    }

    /** Closes the LAN listener and forgets what was said about it. Whoever wants it back starts it. */
    private fun stopLanSharing() {
        lanWatchJob?.cancel()
        lanWatchJob = null
        lanControlJob?.cancel()
        lanControlJob = null
        lanProxy.stop()
        _lanProxyEndpoint.value = null
        _lanProxyHealth.value = null
    }

    private suspend fun startLanSharing(
        settings: DesktopSocksProxySettings,
        upstream: SubscriptionFetchProxy,
        requestGeneration: Long
    ) {
        try {
            _lanProxyHealth.value = LanHealth.Checking
            val endpoint = lanProxy.start(settings, upstream)
            val exit = org.olcbox.app.net.TunnelVerifier.verify(
                socksHost = settings.lanAddress,
                socksPort = settings.lanPort,
                username = settings.lanUsername,
                password = settings.lanPassword
            ) ?: error("the LAN listener did not carry traffic through the VPN")
            if (requestGeneration != generation) throw CancellationException("Desktop start superseded")
            _lanProxyEndpoint.value = endpoint
            _lanProxyHealth.value = LanHealth.Healthy(exit.label())
            addLog("LAN sharing ready on the selected private interface; authenticated tunnel check passed")
            lanWatchJob?.cancel()
            lanWatchJob = scope.launch {
                while (isActive && requestGeneration == generation) {
                    delay(LAN_HEALTH_INTERVAL_MS)
                    val healthy = lanProxy.isRunning() && org.olcbox.app.net.TunnelVerifier.verify(
                        socksHost = settings.lanAddress,
                        socksPort = settings.lanPort,
                        username = settings.lanUsername,
                        password = settings.lanPassword,
                        timeoutMs = LAN_HEALTH_TIMEOUT_MS
                    ) != null
                    if (!healthy) {
                        lanProxy.stop()
                        _lanProxyEndpoint.value = null
                        _lanProxyHealth.value = LanHealth.Stopped
                        addLog("LAN sharing stopped because its tunnel health check failed")
                        break
                    }
                }
            }
        } catch (e: CancellationException) {
            lanProxy.stop()
            throw e
        } catch (e: Exception) {
            lanProxy.stop()
            _lanProxyEndpoint.value = null
            _lanProxyHealth.value = LanHealth.Unavailable
            addLog("LAN sharing could not start: ${e.message}")
        }
    }

    private suspend fun waitForCoreSocks(
        port: Int,
        timeoutMs: Long = CORE_SOCKS_READY_TIMEOUT_MS,
        isAlive: () -> Boolean = { true }
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (canConnectToSocks(port)) return true
            if (!isAlive()) return false
            delay(CORE_SOCKS_POLL_MS)
        }
        return canConnectToSocks(port)
    }

    private suspend fun startOlcRtcProcessWithFallback(
        location: LocationConfig,
        socksSettings: DesktopSocksProxySettings,
        ready: CompletableDeferred<Unit>,
        startupFailure: CompletableDeferred<String>,
        logOutput: Boolean,
        privileged: Boolean,
        /** Run by the Mac's tunnel helper, in the group the kill switch's block lets out. */
        byHelper: Boolean = false,
        dtlsProfile: String,
        dnsServer: String = DesktopDnsResolver.current(),
        front: RoomFront? = null,
        bindToWayOut: Boolean = false,
        tunnel: EngineTunnel? = null
    ): Process {
        val binaries = engine.room.binariesFor(location)
        var lastException: Exception? = null

        addLog("olcRTC resolvers: $dnsServer")

        for (binary in binaries) {
            try {
                return startOlcRtcProcess(
                    binary = binary,
                    location = location,
                    socksSettings = socksSettings,
                    ready = ready,
                    startupFailure = startupFailure,
                    logOutput = logOutput,
                    privileged = privileged,
                    byHelper = byHelper,
                    dnsServer = dnsServer,
                    dtlsProfile = dtlsProfile,
                    front = front,
                    bindToWayOut = bindToWayOut,
                    tunnel = tunnel
                )
            } catch (e: Exception) {
                lastException = e

                if (binary == binaries.last()) break

                addLog("olcRTC start failed for ${binary.fileName}: ${e.message}. Retrying with fallback binary.")
            }
        }

        throw lastException ?: error("olcRTC binary failed to start")
    }

    /** [restarting]: another start follows, whose tunnel takes over what holds the traffic now. */
    private suspend fun stopDesktopMode(finalStatus: Boolean, restarting: Boolean = false) {
        // Whether what is taken down is a session that was verified, asked
        // before the line is forgotten: the Linux kill switch holds for those.
        val hadSession = sessionLine != null
        // First, and on every path out of here: a session that is being stopped
        // has no line to bring back, and a watcher that sees one of its processes
        // go from now on must find nothing to restart.
        sessionLine = null
        // A Disconnect, and a close, take the Windows block with them.
        if (finalStatus) windowsHeldDown = false
        // And nothing left to count: the tunnel that kept count goes with it.
        tunnelTraffic = null
        // The LAN listener is externally reachable. Close it before changing the
        // tunnel it chains to, including partially started and already-disconnected paths.
        stopLanSharing()
        // macTunActive belongs in this guard: on macOS the cores are owned by
        // their own controllers and the tun by the daemon, so both `process` and
        // `tunProcess` are null while a tunnel is very much up. Without it a stop
        // arriving in any non-Connected state would return here and leave the
        // machine routed through a tunnel nothing is feeding.
        if (_status.value is VpnStatus.Disconnected &&
            process == null &&
            tunProcess == null &&
            !macTunActive
        ) {
            if (finalStatus) endWindowsHold()
            cancelProcessJobs()
            return
        }

        val wasMacTun = macTunActive
        setStatus(VpnStatus.Stopping)
        cancelProcessJobs()

        when (DesktopPaths.os) {
            DesktopOs.Linux -> {
                // The kill switch: a tunnel that died by itself is not
                // followed by the cleanup, whoever comes to take the session
                // down. Decided here and not by the tun's watcher alone: a
                // request that moved the generation first (another location,
                // a restart for new settings) makes the watcher stand aside,
                // finds the tun's process dead, and would otherwise remove the
                // block on its way to a new tunnel, by this app's own hand
                // and behind a password dialog that looks like any other.
                // Kept, the restart's tunnel goes back in front of the block
                // without opening it. Not at a Disconnect, which is the user
                // ending the session, block included.
                if (!finalStatus && hadSession && tunProcess?.isAlive == false) {
                    linuxTunController.holdAfterTunDeath(wanted = _socksProxySettings.value.killSwitch)
                }
                runCatching {
                    // The room's engine runs as root here, as hev does, and the
                    // stop further down does not reach it. What the tun's
                    // cleanup runs as root ends it ([olcRtcConfigNaming]).
                    linuxTunController.stop(tunProcess)
                }.onFailure {
                    addLog("Linux TUN stop failed: ${it.message}")
                }
                tunProcess = null
            }
            DesktopOs.Windows -> {
                // A tun that was up, or one a cancelled start left running: its program,
                // the routes, the guard and the names the tun answered are taken
                // away, and what was written down about them with them.
                val tunWasUp = tunProcess != null || windowsTunInterface != null
                runCatching {
                    if (tunWasUp) windowsTunController.stopTunnel()
                }.onFailure {
                    addLog("Windows TUN stop failed: ${it.message}")
                }
                // Kept through a restart and a failure: those decide for themselves.
                if (finalStatus) endWindowsHold()
                windowsTunInterface = null
                windowsWayOut = null
                runCatching { proxyController.restore() }
                    .onFailure { addLog("Windows proxy restore failed: ${it.message}") }
                tunProcess = null
            }
            DesktopOs.MacOS,
            DesktopOs.Other -> {
                // Both, and in this order. A session may have used either mode —
                // the daemon can be approved between one connect and the next —
                // and restoring a proxy that was never set is a no-op, while
                // leaving a tun up is a Mac with no network.
                if (macTunActive) {
                    // The kill switch ([MacKillSwitch]): a verified session
                    // that is taken down by anything but a Disconnect keeps
                    // its block. Its tunnel died, or the app is on its way to
                    // another tunnel, for another location or other settings,
                    // and with the block gone the Mac's traffic would go out
                    // directly until that tunnel is up. Not on its way to a
                    // proxy: nothing there would ever stand in front of it.
                    if (!finalStatus && hadSession) {
                        macOsTunController.holdAfterSessionEnd(
                            wanted = MacKillSwitch.keptForWhatComesNext(
                                switchOn = _socksProxySettings.value.killSwitch,
                                nextMode = DesktopMode.current()
                            )
                        )
                    }
                    runCatching {
                        macOsTunController.stop(restarting && DesktopMode.current() == DesktopMode.MacTun)
                    }.onFailure {
                        addLog("macOS TUN stop failed: ${it.message}")
                    }
                    macTunActive = false
                } else if (!restarting) {
                    macOsTunController.endRestart()
                }
                runCatching {
                    proxyController.restore()
                }.onFailure {
                    addLog("Proxy restore failed: ${it.message}")
                }
            }
        }

        pacServer.stop()
        _proxySocksPort.value = null
        _proxyPacUrl.value = null

        stopDesktopCores()
        stopProcess(process)
        process = null
        deleteOlcRtcConfig()

        if (finalStatus) {
            _exitInfo.value = null
        setStatus(VpnStatus.Disconnected)
            addLog(
                when (DesktopPaths.os) {
                    DesktopOs.Linux -> "Desktop Linux TUN stopped"
                    DesktopOs.Windows -> "Desktop Windows TUN stopped"
                    DesktopOs.MacOS -> if (wasMacTun) "Desktop macOS TUN stopped" else "Desktop proxy stopped"
                    DesktopOs.Other -> "Desktop proxy stopped"
                }
            )
        }
    }

    private fun cancelProcessJobs() {
        macTunWatchJob?.cancel()
        macTunWatchJob = null
        processWatchJob?.cancel()
        processWatchJob = null
        watchedEngine = null

        tunProcessWatchJob?.cancel()
        tunProcessWatchJob = null

        stopLineWatchers()

        lineRestartJob?.cancel()
        lineRestartJob = null
        // After the job that runs them: a probe's core that a look had
        // running goes now, with the session, and not when the cancelled job
        // gets to its own cleanup.
        engine.probes.stopKept()
        engine.sessionDown()

        logJob?.cancel()
        logJob = null

        tunLogJob?.cancel()
        tunLogJob = null
    }

    private suspend fun startOlcRtcProcess(
        binary: Path,
        location: LocationConfig,
        socksSettings: DesktopSocksProxySettings,
        ready: CompletableDeferred<Unit>,
        startupFailure: CompletableDeferred<String>,
        logOutput: Boolean,
        privileged: Boolean,
        byHelper: Boolean,
        dnsServer: String,
        dtlsProfile: String,
        front: RoomFront? = null,
        bindToWayOut: Boolean = false,
        tunnel: EngineTunnel? = null
    ): Process {
        val config = location.normalized()
        val roomLogin = socksSettings.roomLogin(fronted = front != null)
        val roomLaunch = engine.room.launch(
            binary,
            RoomRequest(
                location = config,
                socksHost = socksSettings.host,
                socksPort = socksSettings.port,
                socksUser = roomLogin.username,
                socksPass = roomLogin.password,
                dnsServer = dnsServer,
                dtlsProfile = dtlsProfile,
                deviceId = locationsRepository.getDeviceIdentity(),
                front = front,
                bindToWayOut = bindToWayOut,
                // The Windows tun's way out, read before it came up: the room's sockets leave by it
                // (IP_UNICAST_IF), so none follows the adapter's default route back into the tunnel. Null
                // everywhere else, where the watch or bindToWayOut says it.
                bindInterface = windowsWayOut,
                tunnel = tunnel?.takeIf { front != null }
            )
        )
        val provider = roomLaunch.provider
        if (dtlsProfile != OlcrtcDtls.OFF) {
            addLog("olcRTC handshake: $dtlsProfile")
        }
        val configPath = writeOlcRtcClientConfig(roomLaunch)
        val command = roomLaunch.args(configPath)

        // The room id is a capability, not a name. Left out of the message rather
        // than left to the scrubber's UUID rule — that is one rule away from a leak.
        addLog("Starting olcRTC provider=$provider, transport=${config.transport}, port=${socksSettings.port}")

        if (privileged) {
            addLog("Linux TUN mode starts olcRTC with elevated privileges to bypass the TUN route")
        }

        val processBuilder = ProcessBuilder(
            if (privileged) {
                // Root runs a copy of the engine from its own directory, and only one with the hash of the
                // program this build bundles; the config it reads stays the app's data.
                val sha256 = LinuxRoot.bundledSha256(HostAssets.resourceName())
                    ?: error("this build carries no ghostlane-engine, and root runs nothing else")
                LinuxPrivilege.command(LinuxRoot.engine(command.first(), sha256, command.drop(1)))
            } else {
                command
            }
        ).redirectErrorStream(true)

        processBuilder.environment()["NO_PROXY"] = "127.0.0.1,localhost"
        processBuilder.environment()["no_proxy"] = "127.0.0.1,localhost"

        val startedProcess = try {
            if (byHelper) {
                addLog("macOS TUN: the room's engine is run by the tunnel helper, in the group the kill switch lets out")
                // What it prints, where this app reads it: a file beside its config, the app's own.
                val said = configPath.resolveSibling("${configPath.fileName}$LINE_OUTPUT_SUFFIX")
                Files.deleteIfExists(said)
                Files.createFile(said)
                macOsTunController.startLine(binary, command.drop(1), said)
            } else {
                processBuilder.start()
            }
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(configPath) }
            if (olcRtcConfigPath == configPath) {
                olcRtcConfigPath = null
            }
            throw e
        }

        val readerJob = scope.launch {
            try {
                startedProcess.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (!isActive) break
                        roomLaunch.heard(line)

                        if (logOutput) {
                            val message = "rtc: ${roomLaunch.said(line)}"
                            addEngineLog(message)
                            // stdout is a second sink and bypasses addLog. Scrubbing an
                            // already-scrubbed line is a no-op, so this stays simple.
                            println(LogScrubber.default.scrub(message))
                        }

                        if (roomLaunch.saysReady(line)) {
                            ready.complete(Unit)
                        }

                        if (roomLaunch.saysFailed(line)) {
                            startupFailure.complete(roomLaunch.said(line))
                        }
                    }
                }
            } catch (_: IOException) {
                // Process stdout may close while stopping or after a remote disconnect.
            }
        }

        if (logOutput) {
            logJob?.cancel()
            logJob = readerJob
        }

        return startedProcess
    }

    /** Where an engine's config is written: the directory and how its file's name begins. */
    private fun olcRtcConfigDir(): Path = DesktopPaths.appDataDir().resolve("runtime")

    /**
     * What every engine this app starts carries on its command line and
     * nothing else does: its config's directory and the beginning of the
     * file's name ([writeOlcRtcClientConfig]).
     */
    private fun olcRtcConfigNaming(): String = olcRtcConfigDir().resolve(OLCRTC_CONFIG_PREFIX).toString()

    private fun writeOlcRtcClientConfig(launch: RoomLaunch): Path {
        val runtimeDir = olcRtcConfigDir()
        Files.createDirectories(runtimeDir)
        val path = Files.createTempFile(runtimeDir, OLCRTC_CONFIG_PREFIX, ".yaml")
        Files.writeString(path, launch.config(), StandardCharsets.UTF_8)
        deleteOlcRtcConfig()
        olcRtcConfigPath = path
        return path
    }

    private fun deleteOlcRtcConfig() {
        olcRtcConfigPath?.let { path ->
            runCatching { Files.deleteIfExists(path) }
            runCatching { Files.deleteIfExists(path.resolveSibling("${path.fileName}$LINE_OUTPUT_SUFFIX")) }
        }
        olcRtcConfigPath = null
    }

    private fun startTunLogReader(target: Process) {
        tunLogJob?.cancel()

        tunLogJob = scope.launch {
            try {
                target.inputStream.bufferedReader().useLines { lines ->
                    for (line in lines) {
                        if (!isActive) break

                        val message = "tun: $line"
                        addLog(message)
                        // Same reason as the rtc reader above: stdout bypasses addLog.
                        println(LogScrubber.default.scrub(message))
                    }
                }
            } catch (_: IOException) {
                // TUN stdout may close while the process is being stopped.
            }
        }
    }

    private fun startProcessExitWatchers(
        desktopMode: DesktopMode,
        olcRtcProcess: Process,
        currentTunProcess: Process?,
        requestGeneration: Long
    ) {
        startOlcRtcExitWatcher(olcRtcProcess, requestGeneration)

        when (desktopMode) {
            DesktopMode.LinuxTun,
            DesktopMode.WindowsTun -> startTunExitWatcher(
                currentTunProcess ?: error("TUN process is missing")
            )
            // Neither has a tun process in *this* JVM to watch: the proxy has no
            // tun at all, and on macOS the tun belongs to the root daemon's child,
            // which startMacTunWatcher asks the daemon about.
            DesktopMode.MacTun,
            DesktopMode.SystemProxy -> {
                tunProcessWatchJob?.cancel()
                tunProcessWatchJob = null
            }
        }
    }

    private fun startOlcRtcExitWatcher(target: Process, requestGeneration: Long) {
        processWatchJob?.cancel()
        watchedEngine = target
        processWatchJob = scope.launch {
            val exitCode = waitForProcessExit(target) ?: return@launch
            if (!isActive) return@launch

            scope.launch {
                mutex.withLock {
                    if (requestGeneration != generation || process !== target) return@withLock

                    handleUnexpectedProcessExit(
                        which = DeadProcess.Engine,
                        logMessage = "olcRTC process exited unexpectedly with code $exitCode",
                        errorMessage = "olcRTC exited unexpectedly (code $exitCode)",
                        requestGeneration = requestGeneration
                    )
                }
            }
        }
    }

    /**
     * Notices when the daemon's tunnel process dies.
     *
     * Linux and Windows own their tun process and learn of its death from the
     * OS. Here the tun belongs to a root daemon, this process holds no handle on
     * it, and without this the app would keep showing a green light over a
     * tunnel that stopped carrying anything — the machine still routed into a
     * tun with nothing behind it, which is silent rather than obviously broken.
     *
     * Asked rather than pushed, deliberately. A notification would mean a
     * long-lived connection and the state to manage it inside the one component
     * that runs as root, and that component is worth keeping as small as it is.
     * A question every few seconds over a unix socket costs a few bytes and
     * bounds the delay at one interval.
     */
    private fun startMacTunWatcher(requestGeneration: Long) {
        macTunWatchJob?.cancel()
        macTunWatchJob = scope.launch {
            while (isActive) {
                delay(MAC_TUN_WATCH_INTERVAL_MS)
                if (requestGeneration != generation || !macTunActive) return@launch
                if (macOsTunController.isRunning()) continue

                // Asked twice, because "not running" also comes back when the
                // daemon is busy or the socket blinked, and tearing a working
                // tunnel down over one unanswered question is worse than
                // noticing a real death a few seconds later.
                delay(MAC_TUN_WATCH_INTERVAL_MS)
                if (requestGeneration != generation || !macTunActive) return@launch
                if (macOsTunController.isRunning()) continue

                // In a coroutine of its own, exactly as the process watchers do
                // it: the handler calls stopDesktopMode, stopDesktopMode cancels
                // this job, and cleanup running inside the job being cancelled
                // would stop at its first suspension point — with the tunnel
                // still up and the status still wrong.
                scope.launch {
                    mutex.withLock {
                        if (requestGeneration != generation) return@withLock
                        handleUnexpectedProcessExit(
                            which = DeadProcess.Tun,
                            logMessage = "the tunnel daemon is no longer running the tunnel",
                            errorMessage = "the system-wide tunnel stopped unexpectedly",
                            requestGeneration = requestGeneration
                        )
                    }
                }
                return@launch
            }
        }
    }

    /**
     * Waits on the tun's own process for as long as it lives, which is as long
     * as the session does: a change of location leaves the tun, and this
     * waiter, where they are. So what it compares when the process is gone is
     * [lineGeneration], the generation of the request whose line the tun now
     * carries, and not the one that was current when it was armed.
     */
    private fun startTunExitWatcher(target: Process) {
        tunProcessWatchJob?.cancel()
        tunProcessWatchJob = scope.launch {
            val exitCode = waitForProcessExit(target) ?: return@launch
            if (!isActive) return@launch

            scope.launch {
                mutex.withLock {
                    val requestGeneration = lineGeneration
                    if (requestGeneration != generation || tunProcess !== target) return@withLock

                    handleUnexpectedProcessExit(
                        which = DeadProcess.Tun,
                        logMessage = "TUN process exited unexpectedly with code $exitCode",
                        errorMessage = "TUN process exited unexpectedly (code $exitCode)",
                        requestGeneration = requestGeneration
                    )
                }
            }
        }
    }

    /**
     * Notices when a core of the session's line dies.
     *
     * Until this existed nothing did. A core was asked whether it runs once, at
     * connect, and its death after that left the tun up, the status Connected
     * and every connection refused at a port nobody listened on: closed, which
     * is right, and silent, which is not.
     *
     * Asked, not waited on as the engine and the tun are: the controllers own
     * their processes and replace them at every start, a line may run two, and
     * one question covers whichever it runs. And asked once, unlike the
     * daemon's watcher: this is the operating system's answer about a process
     * of our user's, not a reply over a socket that may have blinked.
     */
    private fun startCoreWatcher(line: SessionLine, requestGeneration: Long) {
        coreWatchJob?.cancel()
        coreWatchJob = null
        val coresAlive = line.coresAlive ?: return
        coreWatchJob = scope.launch {
            while (isActive) {
                delay(CORE_WATCH_INTERVAL_MS)
                if (requestGeneration != generation || sessionLine !== line) return@launch
                if (coresAlive()) continue

                // In a coroutine of its own, as the other watchers do it: the
                // restart this begins cancels this job.
                scope.launch {
                    mutex.withLock {
                        if (requestGeneration != generation || sessionLine !== line) return@withLock
                        val exitCode = engine.line.exitCodeOrNull()
                        handleUnexpectedProcessExit(
                            which = DeadProcess.Core,
                            logMessage = "core process exited unexpectedly" +
                                (exitCode?.let { " with code $it" } ?: ""),
                            errorMessage = "the core exited unexpectedly",
                            requestGeneration = requestGeneration
                        )
                    }
                }
                return@launch
            }
        }
    }

    /**
     * Notices a server that falls silent under a core that runs ([SilentLine]).
     * The line is then tried again behind the tun as a dead one is, and the
     * outage it is given began with the first question left unanswered.
     *
     * Not in proxy mode, where nothing counts what the session carries, and not
     * for a room: its engine hears of its own losses, and a room under a large
     * upload answers late.
     */
    private fun startSilenceWatcher(line: SessionLine, requestGeneration: Long) {
        silenceWatchJob?.cancel()
        silenceWatchJob = null
        if (line.isOlcrtc || line.desktopMode == DesktopMode.SystemProxy) return
        silenceWatchJob = scope.launch {
            val silent = SilentLine { SilentLine.answersThrough(line.verifiedThrough) }
            while (isActive) {
                delay(SilentLine.INTERVAL_MS)
                if (requestGeneration != generation || sessionLine !== line) return@launch
                val outage = silent.read(readTraffic(), System::currentTimeMillis) ?: continue
                if (!physicalNetworkPresent()) continue

                // In a coroutine of its own: the restart cancels this job.
                scope.launch {
                    mutex.withLock {
                        if (requestGeneration != generation || sessionLine !== line) return@withLock
                        if (lineRestartJob != null) return@withLock
                        addLog("The server left two questions unanswered while the core runs")
                        restartLineBehindTun(line, requestGeneration, outage)
                    }
                }
                return@launch
            }
        }
    }

    /** Both watches over the session's line, which is about to be another one, to be restarted, or to end. */
    private fun stopLineWatchers() {
        coreWatchJob?.cancel()
        coreWatchJob = null
        silenceWatchJob?.cancel()
        silenceWatchJob = null
    }

    /**
     * One of a session's processes is gone, and which one decides what becomes
     * of the tunnel ([LineSupervision.restartsBehindTun]).
     *
     * A core or the engine of a connected session is started again behind the
     * tunnel, which is not touched. Taking it down here is what used to send
     * the machine's traffic out directly, by the app's own hand. The tun's own
     * death ends the session as it always has: its routes went with it. What
     * is left to hold then is the Linux kill switch's block, where it is on.
     */
    private suspend fun handleUnexpectedProcessExit(
        which: DeadProcess,
        logMessage: String,
        errorMessage: String,
        requestGeneration: Long
    ) {
        addLog(logMessage)
        val line = sessionLine
        if (line != null && LineSupervision.restartsBehindTun(which)) {
            restartLineBehindTun(line, requestGeneration)
            return
        }
        // The Linux kill switch: the block under a verified session's tunnel
        // outlives it. The teardown finds the tun's process dead and keeps
        // the block ([stopDesktopMode]): it stops the line's processes and
        // leaves the block where it is (no cleanup, so no password dialog
        // opening by itself), and setStatus says that traffic is held and how
        // to let it out.
        // Windows: the tunnel's program is started again behind the hold, which lets nothing by meanwhile.
        if (which == DeadProcess.Tun && line != null && line.desktopMode == DesktopMode.WindowsTun &&
            windowsHold.holds && windowsTunRestarts < WINDOWS_TUN_RESTARTS
        ) {
            windowsTunRestarts++
            if (restartWindowsTun(line, requestGeneration)) return
        }
        stopDesktopMode(finalStatus = false)

        if (requestGeneration == generation) {
            giveUpWindowsHold()
            setStatus(VpnStatus.Error(errorMessage))
        }
    }

    /** True when the session needs nothing more: the tunnel is back, or a newer request has it. */
    private suspend fun restartWindowsTun(line: SessionLine, requestGeneration: Long): Boolean {
        setStatus(VpnStatus.Reconnecting)
        addLog("Windows TUN: starting the tunnel again behind the hold")
        return try {
            windowsTunController.stopTunnel()
            startWindowsTun(
                line.session.endpoint.port,
                requestGeneration,
                line.location,
                login = line.session.endpoint.login,
                sourceInUsername = line.session.built.outsideApps.isNotEmpty(),
                engineTunnel = line.session.built.tunnel
            )
            val back = awaitWindowsTunTraffic(
                requestGeneration,
                line.verifiedThrough.port,
                line.verifiedThrough.username,
                line.verifiedThrough.password,
                line.windowsTunInterface ?: error("the session names no adapter"),
                System.currentTimeMillis() + WINDOWS_TUN_READY_TIMEOUT_MS
            )
            if (back != null) setStatus(VpnStatus.Connected)
            back != null
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            true
        } catch (e: Exception) {
            addLog("Windows TUN: it did not come back: ${e.message}")
            false
        }
    }

    /** Takes the Windows block away, whatever kept it. */
    private fun endWindowsHold() {
        windowsHeldDown = false
        windowsVerified = false
        windowsHold.release()
    }

    /** A tunnel is given up: the block stays where the kill switch says so, and goes otherwise. */
    private fun giveUpWindowsHold() {
        if (windowsHold.holds &&
            WindowsKillSwitch.keeps(_socksProxySettings.value.killSwitch, windowsVerified)
        ) {
            windowsHeldDown = true
            addLog("Windows TUN hold: the kill switch keeps it; nothing gets out until a connect or the switch off")
        } else {
            endWindowsHold()
        }
    }

    /**
     * Begins the restart of a dead core or engine behind what the session
     * holds: the tun, or in proxy mode the system's proxy setting. Neither is
     * touched, here or by any attempt, so until the line is back whatever
     * enters the tun has nowhere to go and nothing leaves around it.
     *
     * The attempts run in a job of their own, which waits between them without
     * the mutex. A Disconnect, or another location, moves the generation and
     * then takes the mutex; a backoff slept through under it would make the
     * user's Disconnect wait out up to thirty seconds of a restart nobody wants
     * any more.
     *
     * It goes on for as long as the session does. There is no attempt after
     * which giving up is better: the alternative to waiting behind a closed
     * tunnel is an error over an open one.
     *
     * [began] is an outage that was noticed before anything died.
     */
    private fun restartLineBehindTun(
        line: SessionLine,
        requestGeneration: Long,
        began: SessionFailover.Outage? = null
    ) {
        // One restart per outage. A second death reported while it runs (the
        // front after the engine, the other core of an XHTTP line) needs none
        // of its own: every attempt starts whatever of the line is not running.
        if (lineRestartJob != null) return

        stopLineWatchers()
        setStatus(VpnStatus.Reconnecting)
        addLog(
            "The ${line.heldName()} stays as it is while the line is restarted behind it; " +
                "nothing passes until it is back"
        )
        if (line.isOlcrtc && line.desktopMode == DesktopMode.LinuxTun && engine.room.rootBesideLinuxTun) {
            // pkexec asks at every launch, and no privileged process of ours
            // lives as long as the session. Said once per outage, where the
            // user looks when a password dialog opens by itself.
            addLog(
                "Linux TUN: olcRTC runs as root to bypass the TUN route, so restarting it needs the " +
                    "administrator again; until the password is given the tunnel stays and nothing passes"
            )
        }
        lineRestartJob = launchLineAttempts(line, requestGeneration, began = began)
    }

    /**
     * [SessionHooks.lineDied]: an engine that hears of its line's death by
     * itself reports it as the core watcher does, and the line is restarted
     * behind what the session holds ([restartLineBehindTun]).
     */
    private fun restartBehindTunForEngine(what: String) {
        val requestGeneration = generation
        val line = sessionLine ?: return
        scope.launch {
            mutex.withLock {
                if (requestGeneration != generation || sessionLine !== line) return@withLock
                handleUnexpectedProcessExit(
                    which = DeadProcess.Core,
                    logMessage = what,
                    errorMessage = what,
                    requestGeneration = requestGeneration
                )
            }
        }
    }

    /**
     * [SessionHooks.wayOutChanged]: the interface the machine leaves by is
     * another one, and a line bound to the old one carries nothing. Whatever
     * of the line runs is stopped and the line is started again behind the
     * standing tun, as a line that died is: every attempt reads the interface
     * anew. With a restart already running there is nothing to add.
     */
    private fun restartBehindTunOnNewWayOut(interfaceName: String?) {
        val requestGeneration = generation
        val line = sessionLine ?: return
        scope.launch {
            mutex.withLock {
                if (requestGeneration != generation || sessionLine !== line) return@withLock
                if (lineRestartJob != null) return@withLock
                addLog("The machine now leaves by ${interfaceName ?: "no interface"}")
                // Windows hands the line and the room the alias it read before the tun: the next
                // start binds to the new one (Linux and macOS read it at each start).
                if (interfaceName != null && sessionLine?.desktopMode == DesktopMode.WindowsTun) windowsWayOut = interfaceName
                // The route spared at the tun's start (the line's server) was laid on the old gateway
                // and interface: lay it again on the new way out.
                if (interfaceName != null && sessionLine?.desktopMode == DesktopMode.WindowsTun) {
                    runCatching {
                        windowsTunController.followWayOut(windowsSpared(line.location).map { it.address }.ifEmpty { null })
                    }.onFailure { addLog("Windows TUN: the spared routes did not follow the way out: ${it.message}") }
                }
                val running = process
                process = null
                stopDesktopCores()
                stopProcess(running)
                restartLineBehindTun(line, requestGeneration)
            }
        }
    }

    /**
     * Another location chosen inside a session: the line is replaced behind
     * what the session holds, the tun or in proxy mode the system's proxy
     * setting, which is not stopped, not reconfigured and not started again.
     * True when that is what was done, or begun; false when the change is the
     * full restart it has always been ([LineSupervision.changeOfLine] says
     * when), which the caller then makes.
     *
     * It used to be a teardown and a start whatever was chosen. Between the
     * two the tun was down and the machine's traffic left directly, with its
     * own address, for as long as the new connect took; on Linux the password
     * for the tun was asked again as well.
     *
     * What makes this possible is that nothing the session holds depends on
     * the line. It points at the session's endpoint, one local port and at
     * most one login, and the new line is started to be exactly that
     * ([lineBehindTun]). So nothing that is held has to learn of the change.
     *
     * The old line is stopped and the new one started in one stretch under the
     * mutex, stop and then start at once. In between, the endpoint's port is
     * free, and another local process could take it: what enters the tun
     * would then be handed to that process, while the new line found the port
     * taken and went on trying. Nothing is built against that. The stretch is
     * as long as a process takes to exit.
     *
     * A line that does not come up is not an error, and does not open the
     * tunnel. The user chose this location, so from here on it is the
     * session's line, and it is tried again behind the tun exactly as a line
     * that died is: the first attempt now, the rest after their waits.
     */
    private suspend fun changeLineBehindTun(requestGeneration: Long): Boolean {
        val current = sessionLine ?: return false
        val session = current.session
        // Anything thrown before the new line is the session's is a full
        // restart, as every change was. The generation has moved already, so
        // a request that simply died here would leave the session with
        // watchers that all take it for superseded, and nobody after it.
        val line = try {
            val active = locationsRepository.getActiveLocation()
            val picked = active?.location?.normalized()
            // No location to change to. The full restart ends in the error it
            // always has.
            if (active == null || picked == null || !picked.isComplete()) return false
            // As a full start reads it: the list's plan is part of what the
            // session was built with, so a changed plan is a change of routing.
            val saved = locationsRepository.getBundle()
            val routingSettings = saved.tunnelRouting(active, ready = providerSets::ready)
            val groups = groupsWithSets(saved)
            val location = saved.lineOf(picked, groups)
            // Such a session is not started behind a tunnel: the full start says why.
            if (groups != null && current.desktopMode == DesktopMode.LinuxTun &&
                linuxTunController.namesStayInTunnel && groups.namesServers()
            ) return false
            val change = LineSupervision.changeOfLine(
                session = session.built,
                mode = DesktopMode.current(),
                routing = routingSettings,
                socks = _socksProxySettings.value.normalized(),
                tunRunning = tunRunning(current.desktopMode),
                outsideApps = outsideAppsFor(location, current.desktopMode),
                roomTakenOver = takenOver != null && location.kind == LocationKind.Olcrtc,
                lineHasCore = hasCore(location),
                rulesTakenOver = groups != null && takeoverKnown
            )
            // Whoever moved the generation while that was read is waiting for
            // this mutex, and decides for itself.
            if (requestGeneration != generation) return false
            if (change != LineChange.BehindTun) {
                change.whyFullRestart()?.let(::addLog)
                return false
            }
            val next = lineBehindTun(current, active, location, routingSettings, groups)
            if (requestGeneration != generation) return false

            lineGeneration = requestGeneration
            setStatus(VpnStatus.Reconnecting)
            addLog(
                "Changing to the selected location behind the ${next.heldName()}, which stays as it is; " +
                    "nothing passes until the new line is up"
            )
            groups?.let { addLog(whoseGroups(it)) }
            if (next.isOlcrtc && next.desktopMode == DesktopMode.LinuxTun && engine.room.rootBesideLinuxTun) {
                // As for a restart: pkexec asks at every launch.
                addLog(
                    "Linux TUN: olcRTC runs as root to bypass the TUN route, so starting it for this room needs " +
                        "the administrator again; until the password is given the tunnel stays and nothing passes"
                )
            }
            val tunAnswersNames =
                next.desktopMode == DesktopMode.WindowsTun || next.desktopMode == DesktopMode.MacTun
            if (next.isOlcrtc && !session.startedInRoom && tunAnswersNames && session.built.tunnel == null) {
                // What lineBehindTun says about how the tun answers names, where
                // the user will look when pages are slow to start loading.
                addLog(
                    "This tunnel was started for a server that carries UDP, so names are looked up through the " +
                        "room as datagrams, which a room can lose: a lookup may take a retry until you " +
                        "disconnect and connect"
                )
            }

            if (next.desktopMode == DesktopMode.LinuxTun && linuxTunController.namesStayInTunnel) {
                // Once the old line is stopped nobody answers a question.
                serverNames(location).forEach { engine.line.learnThroughTunnel(it) }
                if (requestGeneration != generation) return false
            }

            // Nothing of the old line is left to bring back: not by a restart
            // that was running, and not by a look at other lines, which is one
            // of that restart's steps.
            lineRestartJob?.cancel()
            lineRestartJob = null
            // The daemon's watcher compares the generation it was armed with,
            // and this request has moved it. Unlike the waiter on a process it
            // can be armed again, so it is.
            if (next.desktopMode == DesktopMode.MacTun) startMacTunWatcher(requestGeneration)

            takeAsSessionLine(next)
            next
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            addLog(
                "The selected location could not be changed to behind the ${current.heldName()} " +
                    "(${e.message}), so the session is restarted in full"
            )
            return false
        }

        // From here the line is the session's, and whatever goes wrong with it
        // is a line that is not up: nothing thrown below may leave the session
        // Reconnecting with nobody trying.
        val started = try {
            replaceRunningLine(line, requestGeneration)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            addLog("The line did not come up: ${e.message}")
            false
        }
        // Superseded while the port was waited for, or while the line was
        // started. Whoever did it finds the session with this line, and stops
        // it or changes it again.
        if (requestGeneration != generation) return true
        lineRestartJob = launchLineAttempts(line, requestGeneration, startedNow = started)
        return true
    }

    /**
     * From here [next] is the session's line: nothing of the line before it is
     * left to watch, and what is said of the session is said of [next]. Under
     * the mutex.
     *
     * The same for a location the user chose ([changeLineBehindTun]) and for a
     * line the session tries by itself ([tryBehindTun]). What differs between
     * the two is theirs: a change the user asked for moves the generation and
     * can end in a full restart, and a move nobody asked for does neither.
     */
    private fun takeAsSessionLine(next: SessionLine) {
        stopLineWatchers()
        processWatchJob?.cancel()
        processWatchJob = null
        watchedEngine = null
        // The LAN listener hands what it takes to the session's listener, and
        // is closed for as long as nothing answers there. It comes back with
        // the line, and with the new exit.
        stopLanSharing()
        sessionLine = next
        connectedLocation = next.location
        channelProxy = next.verifiedThrough
    }

    /**
     * Stops whatever line runs and starts [line] where it listened, on the
     * session's endpoint: stop and then start at once, in one stretch under the
     * mutex ([changeLineBehindTun] says what that stretch leaves open). True
     * when all of [line] was started.
     */
    private suspend fun replaceRunningLine(line: SessionLine, requestGeneration: Long): Boolean {
        // Forgotten before it is stopped: an engine still named here is taken
        // for the new line's by every attempt that follows.
        val oldEngine = process
        process = null
        stopDesktopCores()
        stopProcess(oldEngine)
        // A room's yaml names its key, and does not outlive its engine.
        if (!line.isOlcrtc) deleteOlcRtcConfig()
        for (port in listOfNotNull(line.corePort, line.frontPort).distinct()) {
            awaitPortReleased(port, requestGeneration)
        }
        // Superseded while the port was waited for: nothing of the line is
        // started for a request nobody wants any more.
        if (requestGeneration != generation) return false
        return startDeadProcesses(line, requestGeneration)
    }

    /**
     * Whether what holds the session's tun is running. On macOS the daemon is
     * asked, and asked again a moment later before a no is believed, as its
     * watcher asks twice: a socket that blinked, or a daemon that was busy,
     * must not turn a change of location into the teardown it exists to avoid.
     */
    private suspend fun tunRunning(mode: DesktopMode): Boolean = when (mode) {
        DesktopMode.LinuxTun,
        DesktopMode.WindowsTun -> tunProcess?.isAlive == true
        DesktopMode.MacTun -> macTunActive && macTunAnswers()
        // Nothing of the proxy's stops by itself: the PAC is served from this
        // process, and the setting is the system's.
        DesktopMode.SystemProxy -> true
    }

    private suspend fun macTunAnswers(): Boolean {
        if (macOsTunController.isRunning()) return true
        delay(MAC_TUN_RECHECK_MS)
        return macOsTunController.isRunning()
    }

    /** Why another location is a full restart, as the log says it; null where nothing needs saying. */
    private fun LineChange.whyFullRestart(): String? = when (this) {
        LineChange.BehindTun,
        LineChange.NoSession -> null
        LineChange.ModeChanged ->
            "The connection mode is not the one this session started in, so it is restarted in full"
        LineChange.RoutingChanged ->
            "The routing settings are not the ones this session started with, so it is restarted in full"
        LineChange.SocksChanged ->
            "The SOCKS settings are not the ones this session started with, so it is restarted in full"
        LineChange.TunNotRunning ->
            "The tunnel's own process is not running, so there is nothing to change the location behind"
        LineChange.TunBuiltForOneLine ->
            "This tunnel lets only the server it started with out of itself, so another location is a full restart"
        LineChange.NoCoreForTheTun ->
            "This tunnel is served by the engine's core, which this line does not have, so the session is " +
                "restarted in full"
        LineChange.RulesTakenOver ->
            "Another program takes over this app's connections, and past it the tunnel cannot take a list's " +
                "rules, so the session is restarted in full"
        LineChange.RoomBeforeTheTun ->
            "Another program takes over this app's connections, and past it a room can only be joined with the " +
                "tunnel down, so the session is restarted in full"
    }

    /**
     * The line for [location] as it has to be started inside the session of
     * [current]: as the session's endpoint, whatever its own port and login
     * would have been.
     *
     * A core listens on the endpoint's port and demands its login. An engine
     * reached directly takes both from the settings it is started with, so it
     * is handed a copy that names the endpoint's. Where a front stands before
     * the engine, in proxy mode under rules, the front is the endpoint, and
     * the engine keeps its own port and login behind it.
     *
     * The rules live where a connect to this location would put them
     * ([desktopRulesHome]), from the routing settings the session started
     * with: had they changed, this would be a full restart. The rule-set files
     * of the proxy's core were written when the session started and are not
     * written again under a core that has them open.
     *
     * How the tun answers names is the first line's for the whole session,
     * since the tun is built once, for it. A session that
     * started in a room and moves to a core keeps the room's way, names
     * answered by the tun and asked over TCP, at the price of a slower first
     * lookup. One that started on a core and moves into a room keeps the
     * core's: lookups cross the room as the datagrams they are, on a carrier
     * that loses datagrams, so a name can take a retry or several until the
     * next connect builds the tun for a room. Linux has no such setting; hev
     * answers names itself for every line.
     *
     * The engine's rules file is [current]'s when it has one, and written
     * only when it has none. The text is the same either way, since it comes
     * from the routing settings and they are the session's. What differs is
     * that writing it deletes the file before it, and a line the session only
     * tries ([tryBehindTun]) must leave [current] able to start again.
     */
    private suspend fun lineBehindTun(
        current: SessionLine,
        entry: LocationEntry,
        location: LocationConfig,
        routingSettings: RoutingSettings,
        groups: GroupsLaunch? = null
    ): SessionLine {
        val session = current.session
        val endpoint = session.endpoint
        val mode = current.desktopMode
        val socks = session.built.socks
        val isOlcrtc = location.kind == LocationKind.Olcrtc
        val rulesHome = desktopRulesHome(routingSettings.needsRules)
        val rulesApply = HostExternal.rulesApply(OlcSession.external(location))
        if (!rulesApply && rulesHome == DesktopRulesHome.Core) addLog(ExternalModule.RULES_NOT_APPLIED)
        // What the session was built with: its tunnel signs in as it was told to when it started.
        val outsideApps = if (rulesApply) session.built.outsideApps else emptyList()
        val coreRouting: Routing = if (
            (rulesHome == DesktopRulesHome.Core && rulesApply) || outsideApps.isNotEmpty() || (isOlcrtc && hasCore(location))
        ) {
            // Read again, for the network may be another by now; a Mac's tunnel hides the machine's
            // servers, and there they are the ones the session read before it.
            val machinesResolvers = DesktopDnsResolver.ownServers().ifEmpty { session.resolvers.orEmpty() }
            routingSettings.toRules(
                DesktopPaths.appDataDir().resolve("rulesets").toString(),
                coreDirectDns(machinesResolvers)
            ).copy(outsideApps = outsideApps)
        } else {
            Routing.Global
        }
        val fronted = isOlcrtc && coreRouting is Routing.Rules
        val engineSettings = when {
            !fronted -> LineConfigs.engineSettings(socks, endpoint)
            // Behind a front the engine keeps the port in the settings, unless
            // that is the very port the front has to take.
            socks.port == endpoint.port -> socks.copy(port = allocateVerifyPort(endpoint.port))
            else -> socks
        }
        val coresAlive: (() -> Boolean)? = when {
            fronted && engine.room.frontInRoomFor(location) -> null
            fronted -> engine.line.frontAlive
            isOlcrtc -> null
            else -> {
                val spec = location.rawLink?.let(LinkParser::parse) ?: error("unparseable core link")
                engine.line.alive(spec, coreRouting)
            }
        }
        return SessionLine(
            groups = groups,
            session = session,
            entry = entry,
            location = location,
            isOlcrtc = isOlcrtc,
            socksSettings = engineSettings,
            corePort = if (fronted) engineSettings.port else endpoint.port,
            coreRouting = coreRouting,
            verboseLogs = routingSettings.verboseDebugLogs,
            dtlsProfile = OlcrtcDtls.profile(routingSettings.olcrtcChromeDtls),
            desktopMode = mode,
            frontPort = if (fronted) endpoint.port else null,
            lanInEngine = lanInEngine,
            // The listener the session was verified through: the tun's own
            // where it has one, and otherwise the endpoint, with the login it
            // demands now.
            verifiedThrough = SubscriptionFetchProxy(
                socks.host,
                endpoint.port,
                endpoint.login?.username.orEmpty(),
                endpoint.login?.password.orEmpty()
            ),
            windowsTunInterface = current.windowsTunInterface,
            coresAlive = coresAlive,
            login = endpoint.login
        )
    }

    /**
     * The attempts at a line that is not up, each after its wait
     * ([LineSupervision.backoffMs]), until one of them leaves the session
     * Connected or the session ends.
     *
     * [startedNow] is a change of location. Its line was started already, at
     * once and under the mutex the change was decided under, and what is left
     * of that first attempt is the check.
     *
     * A line that died and a line that never answered both end up here, so
     * this is where an outage is counted, and where the session, once the line
     * has been out for long enough, looks at the other lines of the same
     * country ([movedAfterFailedAttempt]). One run of this loop is one outage
     * of one line: the count begins with the first attempt that fails and is
     * gone with the loop.
     */
    private fun launchLineAttempts(
        line: SessionLine,
        requestGeneration: Long,
        startedNow: Boolean = false,
        began: SessionFailover.Outage? = null
    ): Job = scope.launch {
        val outage = LineOutage().apply { counted = began }
        if (startedNow) {
            if (lineAttempt { confirmLine(line, requestGeneration) }) return@launch
            if (movedAfterFailedAttempt(line, requestGeneration, outage)) return@launch
        }
        var attempt = 0
        while (isActive) {
            val waitMs = LineSupervision.backoffMs(attempt)
            addLog("Restarting the line in ${waitMs / 1_000}s")
            delay(waitMs)
            if (lineAttempt { restoreLine(line, requestGeneration) }) return@launch
            if (movedAfterFailedAttempt(line, requestGeneration, outage)) return@launch
            attempt++
        }
    }

    /**
     * Nothing an attempt throws ends the restart; only the end of the session
     * does. A loop that died here would leave the status Reconnecting with
     * nobody trying, and every later death dropped as one already in hand.
     */
    private suspend fun lineAttempt(attempt: suspend () -> Boolean): Boolean = try {
        attempt()
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        false
    } catch (e: Exception) {
        addLog("The line did not come up: ${e.message}")
        false
    }

    /**
     * One attempt: start whatever of the line is not running, on the port it
     * had, verify the session as the connect did, and only then say Connected.
     * True when the restart has nothing more to do: the session is Connected
     * again, or it ended while this ran.
     *
     * The mutex is taken to start processes and again to say Connected, and let
     * go in between. The check waits on the far end, sixteen seconds when
     * nothing answers, and through an outage it is made again after every
     * backoff: held through that, a Disconnect pressed while a server is down
     * would wait behind it about one time in three. Let go, the stop goes
     * through at once and cancels this job where it waits.
     *
     * Whatever the mutex guarded is asked again once it is taken back: that the
     * session is still this one, and that nothing of the line died while the
     * check was out. A death in that window is reported to nobody, since a
     * restart is running, so this is the one place it can be found.
     */
    private suspend fun restoreLine(line: SessionLine, requestGeneration: Long): Boolean {
        val started = mutex.withLock {
            // The session ended while this waited: a Disconnect or another
            // location moved the generation, and the tun's own death cleared
            // the line without moving it.
            if (requestGeneration != generation || sessionLine !== line) return true
            startDeadProcesses(line, requestGeneration)
        }
        if (requestGeneration != generation) return true
        if (!started) return false
        return confirmLine(line, requestGeneration)
    }

    /**
     * The second half of an attempt, for a line all of whose processes were
     * started: the check, with the mutex let go, and then Connected, with the
     * mutex taken back. True when there is nothing more to do.
     */
    private suspend fun confirmLine(line: SessionLine, requestGeneration: Long): Boolean {
        val exit = try {
            verifyLine(line, requestGeneration)
        } catch (_: CancellationException) {
            // The Windows check says "superseded" by throwing this. This
            // coroutine's own cancellation has to go on up.
            currentCoroutineContext().ensureActive()
            return requestGeneration != generation
        }
        if (requestGeneration != generation) return true
        if (exit == null) {
            addLog("The line is running but no traffic reached the internet through it")
            return false
        }

        return mutex.withLock {
            if (requestGeneration != generation || sessionLine !== line) return true
            if (!line.allRunning()) {
                addLog("The line stopped again while it was being checked")
                return@withLock false
            }
            lineIsUp(line, exit, requestGeneration)
            true
        }
    }

    /**
     * [line] passed its check with all of it running, and the session is
     * Connected on it: its watchers are armed, LAN sharing comes back, and no
     * restart is running any more. Under the mutex, for the session's own line
     * brought back ([confirmLine]) and for one the session went to by itself
     * ([tryBehindTun]).
     */
    private fun lineIsUp(line: SessionLine, exit: org.olcbox.app.net.TunnelExit, requestGeneration: Long) {
        _exitInfo.value = exit
        val engine = process
        if (line.isOlcrtc && engine != null && watchedEngine !== engine) {
            startOlcRtcExitWatcher(engine, requestGeneration)
        }
        setStatus(VpnStatus.Connected)
        addLog("The line is up behind the ${line.heldName()} — exit ${exit.label()}")
        startCoreWatcher(line, requestGeneration)
        startSilenceWatcher(line, requestGeneration)
        restoreLanSharing(line.verifiedThrough, requestGeneration)
        // Last, with nothing after it that can fail: from here a death is a
        // new outage, and has to find no restart running.
        lineRestartJob = null
    }

    /**
     * Starts whatever of the line is not running, under the mutex. True when
     * all of it runs.
     *
     * What is running is left alone. An engine that came back and then failed
     * the check is not killed for it: what is missing may be the far end, a new
     * join would not bring it back, and on Linux it would be another password.
     * So a line with nothing dead is only checked again.
     *
     * For a line that was changed to, nothing runs the first time, and all of
     * it is started as the session's endpoint: the engine with the settings the
     * line names, the core or the front with the line's login.
     *
     * Whoever moves the generation meanwhile is waiting for this mutex to stop
     * the session, and finds everything started here where a stop looks: the
     * engine in [process] from its first moment, the cores in their controllers.
     */
    private suspend fun startDeadProcesses(line: SessionLine, requestGeneration: Long): Boolean {
        try {
            if (line.isOlcrtc && process?.isAlive != true) {
                // The front stands in the room's process on the endpoint's port,
                // where a core of the line before this one may still be.
                if (line.frontPort != null && engine.room.frontInRoomFor(line.location)) stopDesktopCores()
                requireNoListener(line.socksSettings.port)
                startLineEngine(line, requestGeneration)
                if (requestGeneration != generation) return false
            }
            if (line.coresAlive?.invoke() == false) {
                try {
                    // Whatever of the cores still runs goes first, as each
                    // start below would stop it anyway: it holds the port the
                    // question is about.
                    stopDesktopCores()
                    requireNoListener(line.frontPort ?: line.corePort)
                    val frontRouting = line.coreRouting
                    if (!line.isOlcrtc) {
                        startDesktopCore(
                            line.location, line.corePort, line.coreRouting, line.verboseLogs,
                            besideTun = line.desktopMode == DesktopMode.LinuxTun,
                            bindsToWayOut = line.desktopMode == DesktopMode.LinuxTun ||
                                line.desktopMode == DesktopMode.MacTun,
                            login = line.login,
                            resolvers = line.session.resolvers,
                            byHelper = line.runByHelper(),
                            tunnel = line.session.built.tunnel,
                            groups = line.groups
                        )
                    } else if (line.frontPort != null && frontRouting is Routing.Rules) {
                        startOlcRtcFront(
                            line.socksSettings, frontRouting, line.verboseLogs, line.frontPort, line.login
                        )
                    }
                } catch (e: Exception) {
                    // Half a start is not left for the next attempt: a core
                    // that runs and never opened its port would be taken for a
                    // line with nothing dead, and checked without end.
                    stopDesktopCores()
                    throw e
                }
            }
            // For a line that runs and carries nothing: the program that takes
            // its connections over may have been heard of only since it started.
            spareServersPastTun(windowsSpared(line.location))
            return true
        } catch (_: CancellationException) {
            // The steps shared with the connect say "superseded" by throwing
            // this. This coroutine's own cancellation has to go on up.
            currentCoroutineContext().ensureActive()
            return false
        } catch (e: RulesTakenOver) {
            // Every later try would meet it again. On a coroutine of its own: the stop
            // cancels the restart this attempt is a step of.
            scope.launch { endRefusedLine(line, requestGeneration, e.message.orEmpty()) }
            return false
        } catch (e: Exception) {
            addLog("The line did not come up: ${e.message}")
            return false
        }
    }

    private suspend fun endRefusedLine(line: SessionLine, requestGeneration: Long, why: String) = mutex.withLock {
        if (requestGeneration != generation || sessionLine !== line) return@withLock
        addLog("The session ends: $why")
        stopDesktopMode(finalStatus = false)
        if (requestGeneration == generation) {
            giveUpWindowsHold()
            setStatus(VpnStatus.Error(why))
        }
    }

    /** Whether everything of the line runs: the engine of a room, and the cores it was started with. */
    private fun SessionLine.allRunning(): Boolean =
        (!isOlcrtc || process?.isAlive == true) && coresAlive?.invoke() != false

    /** The outage of the line one run of [launchLineAttempts] is trying; see [SessionFailover]. */
    private class LineOutage {
        var counted: SessionFailover.Outage? = null

        /** Whether the log has said, in this outage, that a room's running engine keeps the session on it. */
        var saidEngineRuns = false
    }

    /** How a look at the other lines ended. */
    private enum class Look {
        /** The session is on another line, Connected, and the store names it. */
        Moved,

        /**
         * Every line that could be tried was tried, or there was none, or the
         * store would not be written, and the session is where it was. This
         * one goes on record ([LineSupervision.afterLook]).
         */
        RanToItsEnd,

        /** It stopped before that, and tried nothing that counts. */
        CutShort
    }

    /** What became of one line the session tried in the place of its own. */
    private enum class Trial {
        /** It carries the session's traffic and is the active location. */
        Moved,

        /** It did not come up or carried nothing, and the session's own line is its line again. */
        Failed,

        /** The look ends here: the session is no longer this one, or can go to no other line now. */
        Over,

        /**
         * It carried, and the store could not be written, so it is not the
         * active location and the session's own line is its line again. No
         * other line would be stored either.
         */
        NotStored
    }

    /**
     * An attempt at the line failed. It is counted, and once the line has been
     * out for long enough, with a network under the machine and with smart
     * connect on, the session looks at the other lines of the same country
     * ([SessionFailover] has the rule, [lookAtOtherLines] the look).
     *
     * True when the attempts at this line are over: the session is on another
     * line, or it is no longer this line's. False leaves the caller to go on
     * retrying the line it has, which with smart connect off is all that ever
     * happens.
     *
     * Nothing a look throws ends the attempts, as nothing an attempt throws
     * does ([lineAttempt]).
     */
    private suspend fun movedAfterFailedAttempt(
        line: SessionLine,
        requestGeneration: Long,
        outage: LineOutage
    ): Boolean = try {
        countAndLook(line, requestGeneration, outage)
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        requestGeneration != generation || sessionLine !== line
    } catch (e: Exception) {
        addLog("The look at the other lines ended early: ${e.message}")
        requestGeneration != generation || sessionLine !== line
    }

    private suspend fun countAndLook(line: SessionLine, requestGeneration: Long, outage: LineOutage): Boolean {
        // An attempt that was superseded did not fail, it was stopped, and is
        // not counted. A Disconnect or another location moves the generation
        // first and cancels this job afterwards, and the tun's own death takes
        // the line from the session without moving the generation, so all
        // three are asked.
        currentCoroutineContext().ensureActive()
        if (requestGeneration != generation || sessionLine !== line) return true

        // Nor is an attempt the network left half way through. That is the
        // machine with its cable out, not a dead server, and it is asked after
        // the attempt because that is when it is known.
        val present = physicalNetworkPresent()
        val now = System.currentTimeMillis()
        val counted = LineSupervision.afterFailedAttempt(outage.counted, now, present)
        outage.counted = counted

        // The switch is in the store, and the store is asked last, only once
        // everything else says it is time, which after most attempts it does
        // not: reading it can mean waiting for it ([storedBundle]).
        // By its list's rules there is no other line to go to: the groups choose among the servers.
        if (line.groups != null) return false
        if (!SessionFailover.due(counted, now, networkPresent = present, enabled = true)) return false
        val stored = storedBundle() ?: return false
        if (!stored.settings.normalized().smartConnect) return false

        val look = lookAtOtherLines(line, requestGeneration, stored, outage)
        if (look == Look.Moved) return true
        if (requestGeneration != generation || sessionLine !== line) return true
        val ranToItsEnd = look == Look.RanToItsEnd
        outage.counted = LineSupervision.afterLook(
            outage.counted,
            System.currentTimeMillis(),
            ranToItsEnd = ranToItsEnd,
            // Asked only for a look that has something to put on record.
            networkPresent = ranToItsEnd && physicalNetworkPresent()
        )
        return false
    }

    /**
     * For smart connect's look beyond the tapped server, which only asks whether
     * anything could answer. On a Mac behind another VPN the default route is its
     * utun, which [physicalNetworkPresent] rightly does not count for a move.
     */
    override suspend fun networkPresent(): Boolean =
        if (DesktopPaths.os == DesktopOs.MacOS) {
            withTimeoutOrNull(NETWORK_ASK_MS) { abandonable { MacOsTunController.hasDefaultRoute() } } ?: false
        } else {
            physicalNetworkPresent()
        }

    /**
     * Whether the machine has a network of its own under the session.
     *
     * A phone asks its system, and a request would answer the same question,
     * but inside a tun session this app's own requests enter the tun (only the
     * cores' and the engine's binaries are let out of it), so with the line
     * down the app has no network to ask over. What it can know without one
     * is whether the machine still has a default route that is not the
     * tun's: a cable out or a Wi-Fi gone takes that route with it. A route
     * that leads nowhere, behind a router with no uplink, still counts as a
     * network, and the look then finds every line dead, once every
     * [SessionFailover.REPEAT_MS].
     *
     * In proxy mode there is no tun and a request would get out. The same
     * question is asked there all the same: it has the same answer without a
     * tun, and it sends nothing anywhere.
     *
     * It is asked in a job of its own and waited for no longer than
     * [NETWORK_ASK_MS]. The commands behind it have no limit of their own on
     * macOS and Windows, and this runs in the loop that retries the line: a
     * question that hangs may cost a look, and must not cost the retry. No
     * answer is taken for no network.
     *
     * One question at a time. A command that hangs holds a thread and a
     * process until it ends, which no cancelling shortens, so a question
     * still open is waited for again and not asked again: asked anew after
     * every attempt, an hour of outage would leave no thread for anything
     * else this manager does.
     */
    private suspend fun physicalNetworkPresent(): Boolean {
        val asked = networkQuestion?.takeIf { it.isActive } ?: scope.async {
            when (DesktopPaths.os) {
                DesktopOs.Linux -> DesktopDnsResolver.linuxDefaultInterface() != null
                DesktopOs.MacOS -> MacOsTunController.defaultInterfaceName() != null
                DesktopOs.Windows -> {
                    // It names the interface or throws: with no route left
                    // but the tun's own, or one of an adapter that is not
                    // connected, there is none to name.
                    windowsTunController.physicalRoute()
                    true
                }
                // No session starts there: nothing sets a system proxy.
                DesktopOs.Other -> true
            }
        }.also { networkQuestion = it }
        return try {
            withTimeoutOrNull(NETWORK_ASK_MS) { asked.await() } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /**
     * What is stored, for a session that may go to another line: the switch,
     * the list and the line last known good, read at once so that they are one
     * state. Null when it cannot be read within [STORE_WAIT_MS].
     *
     * The read goes through the repository's lock, and the line's own retry
     * does not wait there: no answer is no look this time, and the next failed
     * attempt asks again. A list refresh used to keep that lock for as long as
     * it downloaded, and with the line down that download may be waiting on
     * the very tunnel the line is there to carry; it downloads outside the
     * lock now, and the limit stays for whatever else holds it.
     */
    private suspend fun storedBundle(): LocationBundleV4? = try {
        withTimeoutOrNull(STORE_WAIT_MS) { locationsRepository.getBundle() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        addLog("The server lists could not be read: ${e.message}")
        null
    }

    /**
     * Tries the lines [SessionFailover.candidates] names in the place of
     * [line], in order, behind what the session holds, which stays exactly as
     * it is, and makes the first that carries the session's traffic the active
     * location. When none does, the location the user had stays active and its
     * retry goes on.
     *
     * A core line is probed by a core of its own first ([probePasses]), so a
     * dead one costs a probe and leaves the session's line as it was. An
     * olcRTC room is connected, which is its only test, and so is a core line
     * in a Mac's tunnel: a probe's core is the app's own, and the tunnel's
     * hold refuses it beside the tunnel. In a Windows tunnel where another program takes the
     * connections over a core line is connected too: a probe has no route past
     * the tunnel for that program, and every server would fail it.
     */
    private suspend fun lookAtOtherLines(
        line: SessionLine,
        requestGeneration: Long,
        stored: LocationBundleV4,
        outage: LineOutage
    ): Look {
        // The line that failed is the one this session is on: the entry it was
        // started from, with the name and the list it had then, and not what
        // the store keeps under its id by now. A refresh of the list hands
        // ids out again, and where two lines share an entry address it can
        // give this one's to a line of another country. The lines to try are
        // the ones of the country the session is in.
        val failed = line.entry
        // It is this session's to move away from only while the store names
        // its id as the active one. Where it names another, the user has
        // chosen another location and the request that comes with the choice
        // is on its way, or a refresh has made another entry the active one,
        // which nobody has tried and this session is not on.
        if (stored.activeLocationId != failed.storageId) return Look.CutShort

        // What the Linux tunnel has to know of the line that failed
        // ([LineSupervision.linesToTry]). Asked under the mutex, where the
        // engine's process is named.
        val engine = mutex.withLock {
            if (requestGeneration != generation || sessionLine !== line) return Look.CutShort
            when {
                !line.isOlcrtc -> FailedEngine.None
                process?.isAlive == true -> FailedEngine.Running
                else -> FailedEngine.Down
            }
        }
        val toTry = LineSupervision.linesToTry(
            candidates = SessionFailover.candidates(
                active = failed,
                all = stored.locations,
                lastKnownGood = stored.settings.normalized().lastKnownGoodTransport[SmartConnect.groupKey(failed)],
                // Whether only domestic addresses answer cannot be asked from
                // here: the question is a request, and in a tun session this
                // app's requests enter the tun. So the rooms never go first on
                // the desktop, which costs a probe of every core line before
                // them on a network that would have wanted them first. Proxy
                // mode could ask and does not, so that a desktop has one order.
                whitelist = false
            ),
            session = line.session.built,
            engine = engine,
            hasCore = { hasCore(it.normalized()) }
        )
        if (toTry.rootEngineRuns) {
            if (!outage.saidEngineRuns) {
                outage.saidEngineRuns = true
                addLog(
                    "Linux TUN: this room's engine still runs, as root. Trying another line in its place " +
                        "would stop it, and starting it again asks for the administrator's password, which " +
                        "is not asked for a move nobody asked for: the session stays on this room"
                )
            }
            // Not a look that ran to its end, so not on record: the engine
            // may be down by the next attempt, and then there are lines to try.
            return Look.CutShort
        }
        if (outage.counted?.lastPassAtMs == null) {
            // Said at the first look of an outage, where the user looks when
            // a session that could have moved has not.
            when {
                toTry.tunLetsNoOtherLineOut -> addLog(LineChange.TunBuiltForOneLine.whyNoMove())
                toTry.roomsLeftOut > 0 -> addLog(
                    "Linux TUN: an olcRTC room starts its engine as root, which asks for the administrator's " +
                        "password, and no dialog is opened for a move nobody asked for: " +
                        "${toTry.roomsLeftOut} room(s) of this country are left out"
                )
                toTry.steps.isEmpty() -> addLog(
                    "The line is not answering, and this server list has no other line of the same country"
                )
            }
        }
        if (toTry.steps.isEmpty()) return Look.RanToItsEnd

        addLog(
            "The line is not answering; trying ${toTry.steps.size} other line(s) of the same country " +
                "behind the ${line.heldName()}, which stays as it is"
        )
        // What a line is bound to beside this session's tunnel, read as the start of its own core reads it.
        val boundInterface = when (line.desktopMode) {
            DesktopMode.LinuxTun -> DesktopDnsResolver.linuxDefaultInterface()
            DesktopMode.MacTun -> MacOsTunController.defaultInterfaceName()
            DesktopMode.WindowsTun -> windowsWayOut
            DesktopMode.SystemProxy -> null
        }
        for (step in toTry.steps) {
            currentCoroutineContext().ensureActive()
            if (requestGeneration != generation || sessionLine !== line) return Look.CutShort
            val entry = step.entry
            val location = entry.location.normalized()
            if (!location.isComplete()) continue
            val probed = step is SmartConnect.Step.Probe &&
                !(line.desktopMode == DesktopMode.MacTun && macOsTunController.blockStands) &&
                !(line.desktopMode == DesktopMode.WindowsTun && takenOver != null)
            if (probed && !probePasses(line, location, boundInterface)) {
                addLog("${entry.nameForLog()} did not pass its check")
                continue
            }
            when (tryBehindTun(line, entry, location, requestGeneration)) {
                Trial.Moved -> return Look.Moved
                Trial.Failed -> continue
                Trial.Over -> return Look.CutShort
                // On record, as a look that ran to its end: a store that
                // cannot be written now will not be written at the next
                // attempt either, and off the record every attempt would
                // start a line that carries and drop it again.
                Trial.NotStored -> return Look.RanToItsEnd
            }
        }
        return Look.RanToItsEnd
    }

    /**
     * Whether [candidate] carries traffic, asked through a core of its own on
     * a port of its own ([TransportProbe]), with the session's line left as it
     * is.
     *
     * The probe's core has to get out of the tun as the session's own does,
     * so it is bound to the interface the machine leaves by ([boundInterface]),
     * and a server that is a name is asked for the same way, of the
     * machine's own resolvers: on Windows and macOS the ones the
     * session read before its tun came up, and on Linux the ones the default
     * interface names now. In proxy mode there is no tun, and the probe is
     * the one a connect makes.
     */
    private suspend fun probePasses(line: SessionLine, candidate: LocationConfig, boundInterface: String?): Boolean =
        TransportProbe.passes(
            candidate,
            // In the Linux tunnel they are read now, as startDesktopCore reads
            // them for the session's own core: the tun does not change what
            // the default interface says, and the ones kept from the start go
            // stale when the machine moves to another network.
            serverResolver = if (line.desktopMode == DesktopMode.LinuxTun) {
                DirectDns.Servers(DesktopDnsResolver.linuxDirectDnsServers())
            } else {
                line.session.resolvers?.let { DirectDns.Servers(it) }
            },
            autoDetectInterface = line.desktopMode == DesktopMode.LinuxTun,
            bindInterface = boundInterface,
            starter = engine.probes.kept
        )

    /**
     * Puts [entry] behind what the session holds, in the place of [own], the
     * line that stopped answering, and makes it the active location when it
     * carries the session's traffic there.
     *
     * It is the change [changeLineBehindTun] makes for a location the user
     * chose, by the same steps ([lineBehindTun], [takeAsSessionLine],
     * [replaceRunningLine], [lineIsUp]), and differs from it in what a failure
     * means. The user's line stays the session's whether it comes up or not,
     * and what cannot be changed behind the tun is restarted in full. A line
     * nobody asked for is the session's only once it carries traffic and the
     * store has taken the move: until then every way out of here puts [own]
     * back, unless a newer request has taken the session over and deals with
     * whatever line it finds. And nothing here ever becomes a full restart,
     * which would take the tun down for a move the user did not ask for.
     *
     * The mutex is held to start the line and again to finish, and let go for
     * the check between the two, as an attempt at the session's own line does
     * it ([restoreLine]).
     */
    private suspend fun tryBehindTun(
        own: SessionLine,
        entry: LocationEntry,
        location: LocationConfig,
        requestGeneration: Long
    ): Trial {
        // The text, before anything is touched. It suspends, and nothing may
        // come between the store naming the new line and the user being told.
        val notice = getString(Res.string.session_moved_to, entry.shownName())
        val name = entry.nameForLog()

        val next = mutex.withLock {
            if (requestGeneration != generation || sessionLine !== own) return Trial.Over
            val move = LineSupervision.moveBehindTun(own.session.built, tunRunning(own.desktopMode))
            if (move != LineChange.BehindTun) {
                // Never the full restart a change of location makes of this
                // answer. A tun whose process is gone has a watcher that ends
                // the session, and nothing is moved behind one that is not
                // there.
                addLog(move.whyNoMove())
                return Trial.Over
            }
            val candidate = try {
                lineBehindTun(own, entry, location, own.session.built.routing)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                addLog("$name cannot be started behind the ${own.heldName()} (${e.message}) and is passed over")
                return Trial.Failed
            }
            if (requestGeneration != generation) return Trial.Over

            addLog("Starting $name behind the ${own.heldName()}, in the place of the line that is not answering")
            if (candidate.isOlcrtc && candidate.desktopMode == DesktopMode.LinuxTun && engine.room.rootBesideLinuxTun) {
                // Only where the line that failed is a room whose own restart
                // has been asking ([LineSupervision.linesToTry]).
                addLog(
                    "Linux TUN: this room's engine runs as root as well, so it asks for the administrator " +
                        "again; until the password is given the tunnel stays and nothing passes"
                )
            }
            takeAsSessionLine(candidate)
            val started = try {
                replaceRunningLine(candidate, requestGeneration)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                addLog("The line did not come up: ${e.message}")
                false
            }
            // Superseded: whoever did it is waiting for this mutex, and finds
            // the session with this line, which it stops or changes.
            if (requestGeneration != generation) return Trial.Over
            if (!started) {
                backToOwnLine(own)
                return Trial.Failed
            }
            candidate
        }

        // From here the line is the session's, and the attempts that go on are
        // for the line it had. So nothing below may throw its way out with the
        // session still on this one: it would be left there with nobody
        // trying. A check that throws is a check that failed.
        val exit = try {
            verifyLine(next, requestGeneration)
        } catch (_: CancellationException) {
            // The Windows check says "superseded" by throwing this. This
            // coroutine's own cancellation has to go on up.
            currentCoroutineContext().ensureActive()
            null
        } catch (e: Exception) {
            addLog("$name could not be checked: ${e.message}")
            null
        }
        return mutex.withLock { finishTrial(own, next, entry, name, notice, exit, requestGeneration) }
    }

    /**
     * The second half of [tryBehindTun], under the mutex taken back after the
     * check: [next] is the session's for good when it carried traffic and the
     * store took the move, and [own] is put back when either did not.
     */
    private suspend fun finishTrial(
        own: SessionLine,
        next: SessionLine,
        entry: LocationEntry,
        name: String,
        notice: String,
        exit: org.olcbox.app.net.TunnelExit?,
        requestGeneration: Long
    ): Trial {
        // The session ended, or was given another line, while the check was
        // out. Whoever did that has dealt with this line.
        if (requestGeneration != generation || sessionLine !== next) return Trial.Over
        if (exit == null || !next.allRunning()) {
            addLog("$name carried no traffic behind the ${own.heldName()}")
            backToOwnLine(own)
            return Trial.Failed
        }

        // The store is written under this manager's mutex, so that no request
        // reads it between the session being on this line and the store
        // saying so: one that did would start the line that failed again,
        // behind a store that names this one. That makes a wait for the
        // repository's lock a wait for everybody: a Disconnect behind it, and
        // a Quit that never returns when what holds that lock needs the very
        // thread Quit is blocking. The write itself can be given no limit. So
        // the store is asked first, for as long as a look waits for it
        // anywhere ([storedBundle]), and one that does not answer now is not
        // written now: the move is not made, and the next attempt asks again.
        if (storedBundle() == null) {
            addLog("The server lists are busy, so the session does not move to $name now")
            backToOwnLine(own)
            return Trial.Over
        }
        // Superseded while the store was asked. Nothing is stored for a
        // request nobody wants any more, and whoever superseded it deals with
        // this line.
        if (requestGeneration != generation) return Trial.Over
        // One change, made under the lock the app's own changes wait for, and
        // only while the location that failed is still the active one: a
        // location the user chose meanwhile is theirs, and the request that
        // comes with it is on its way. Not to be cancelled half way. A write
        // cut short after the store changed would leave the store on the new
        // line and nobody told.
        val recorded = try {
            withContext(NonCancellable) {
                locationsRepository.moveActiveLocation(
                    fromStorageId = own.entry.storageId,
                    toStorageId = entry.storageId,
                    group = SmartConnect.groupKey(entry)
                )
            }
        } catch (e: Exception) {
            // A write that threw is taken for one that was not made, which is
            // what a bundle written beside itself and moved over the old one
            // makes of it.
            addLog("The move could not be stored: ${e.message ?: e}")
            backToOwnLine(own)
            return Trial.NotStored
        }
        if (!recorded) {
            addLog(
                "The store no longer names the line that failed as the active one, or no longer has $name, " +
                    "so the session does not move"
            )
            backToOwnLine(own)
            return Trial.Over
        }
        // The store names the new line from here, so the user is told whatever
        // comes next, a request that superseded this one included: the next
        // start connects what the store names.
        _notices.tryEmit(notice)
        addLog(
            "Moved to another line of the same country, $name, behind the ${own.heldName()}, " +
                "which stayed as it was"
        )
        if (requestGeneration != generation) return Trial.Over
        try {
            lineIsUp(next, exit, requestGeneration)
        } catch (e: Exception) {
            // The move is made and cannot be taken back, so whatever went
            // wrong in saying so is this line not being up yet, and the
            // status says that. It gets attempts of its own: the ones that
            // brought the session here end with this look.
            addLog("The line did not come up: ${e.message}")
            setStatus(VpnStatus.Reconnecting)
            lineRestartJob = launchLineAttempts(next, requestGeneration)
        }
        return Trial.Moved
    }

    /**
     * A line the session tried by itself did not become its line. Whatever of
     * it runs is stopped, and the line the session was on is its line again,
     * with nothing of it running, for the retry that goes on. Under the mutex.
     *
     * Stopped here, and not left for the next attempt to find: the cores
     * belong to their controllers whichever line started them, so a
     * candidate's core left running would be taken for this line's own, found
     * alive, and checked in its place.
     */
    private fun backToOwnLine(own: SessionLine) {
        try {
            val engine = process
            process = null
            stopDesktopCores()
            stopProcess(engine)
            // No engine runs now, and a room's yaml does not outlive its engine.
            deleteOlcRtcConfig()
        } finally {
            // Whatever a stop throws, the attempts that go on are this line's.
            sessionLine = own
            connectedLocation = own.location
            channelProxy = own.verifiedThrough
        }
    }

    /** Why a session cannot go to another line by itself, as the log says it. */
    private fun LineChange.whyNoMove(): String = when (this) {
        LineChange.TunBuiltForOneLine ->
            "This tunnel lets only the server it started with out of itself, so the session cannot go to " +
                "another line behind it; it keeps retrying this one"
        LineChange.TunNotRunning ->
            "The tunnel's own process is not running, so there is nothing to go to another line behind"
        else -> "The session cannot go to another line behind what it holds"
    }

    /** The tunnel that the core of a session in [mode] is to serve; null in proxy mode. */
    private fun tunnelFor(mode: DesktopMode): EngineTunnel? = when (mode) {
        DesktopMode.LinuxTun -> EngineTunnel(LinuxTunController.TUN_NAME, onLost = ::tunnelInterfaceGone)
        DesktopMode.WindowsTun -> EngineTunnel(WindowsTunController.ADAPTER, onLost = ::tunnelInterfaceGone)
        DesktopMode.MacTun -> macOsTunController.engineTunnel()
        DesktopMode.SystemProxy -> null
    }

    /**
     * The engine says the interface it served is gone, and nobody of ours took
     * it down. The program that keeps the interface is ended, and the session
     * goes on as when it dies by itself ([startTunExitWatcher]). A Mac's utun
     * goes only with the helper, which has a watcher of its own.
     */
    private fun tunnelInterfaceGone() {
        scope.launch {
            mutex.withLock {
                val line = sessionLine ?: return@withLock
                val program = tunProcess ?: return@withLock
                if (line.session.built.tunnel?.taken != false) return@withLock
                if (line.desktopMode == DesktopMode.LinuxTun) {
                    // Root's program is let go, and takes down what it laid.
                    if (!linuxTunController.engineLost(program)) return@withLock
                } else {
                    program.destroyForcibly()
                }
                addLog("The tunnel's interface is gone from under the engine")
            }
        }
    }

    /** Whether [location]'s line has the engine's core in it, or in front of it, to serve a tunnel with. */
    private fun hasCore(location: LocationConfig): Boolean =
        location.kind != LocationKind.Olcrtc || engine.room.frontInRoomFor(location)

    /** A line as the log names it. A room with no name is named by nothing: its id is a capability. */
    private fun LocationEntry.nameForLog(): String = if (name.isBlank()) "a line with no name" else shownName()

    /**
     * Starts LAN sharing again after a restart, when it is still wanted and its
     * listener is gone. The listener's own health check stops it within seconds
     * of an outage and nothing else would start it, so a session that came back
     * would come back without it.
     *
     * In a job of its own, as a change of the LAN settings starts it. The
     * session is back whether or not the listener is, and a listener slow to
     * open must hold up neither the mutex nor the status.
     */
    private fun restoreLanSharing(upstream: SubscriptionFetchProxy, requestGeneration: Long) {
        if (!_socksProxySettings.value.shareOnLan || lanProxy.isRunning()) return
        lanControlJob?.cancel()
        lanControlJob = scope.launch {
            // Read here, not before the launch. A switch-off that lands in
            // between starts a job of its own, which the cancel above may have
            // stopped: the listener must not then be opened from what the
            // setting was a moment earlier.
            val settings = _socksProxySettings.value
            if (settings.shareOnLan && !lanProxy.isRunning()) {
                startLanSharing(settings, upstream, requestGeneration)
            }
        }
    }

    /**
     * Starts the engine again as it was: the same room, SOCKS port and login,
     * the same rules file and handshake. The port is the one thing that cannot
     * be otherwise, since the tun's upstream was written with it.
     *
     * On Linux that is root again, as at connect, and so the password dialog;
     * the wait for the room below includes the time the dialog stays open.
     *
     * The engine of a room that was changed to is started here too, for the
     * first time: with the settings its line names, which are the endpoint's,
     * and with the resolvers the machine had before the tun came up, since the
     * system's list, read now, may begin with the tun's own.
     */
    private suspend fun startLineEngine(line: SessionLine, requestGeneration: Long) {
        val ready = CompletableDeferred<Unit>()
        val startupFailure = CompletableDeferred<String>()
        val started = startOlcRtcProcessWithFallback(
            location = line.location,
            socksSettings = line.socksSettings,
            ready = ready,
            startupFailure = startupFailure,
            logOutput = true,
            privileged = line.desktopMode == DesktopMode.LinuxTun && engine.room.rootBesideLinuxTun,
            byHelper = line.runByHelper(),
            dtlsProfile = line.dtlsProfile,
            dnsServer = line.session.resolvers?.let(DesktopDnsResolver::engineServers) ?: DesktopDnsResolver.current(),
            front = (line.coreRouting as? Routing.Rules)?.let { rules ->
                line.frontPort?.takeIf { engine.room.frontInRoomFor(line.location) }?.let { RoomFront.of(it, line.login, rules, line.verboseLogs) }
            },
            bindToWayOut = line.desktopMode == DesktopMode.LinuxTun || line.desktopMode == DesktopMode.MacTun,
            tunnel = line.session.built.tunnel
        )
        process = started
        try {
            waitForOlcRtcReady(
                process = started,
                ready = ready,
                startupFailure = startupFailure,
                socksPort = line.socksSettings.port,
                requestGeneration = requestGeneration,
                privileged = line.desktopMode == DesktopMode.LinuxTun && engine.room.rootBesideLinuxTun
            )
        } catch (e: CancellationException) {
            // Superseded: whoever did it stops the session, this process included.
            throw e
        } catch (e: Exception) {
            // An engine that did not come up is not left holding the port, or
            // half joined to the room, against the attempt that follows.
            stopProcess(started)
            throw e
        }
    }

    /**
     * The check the connect made, through the listener it made it through.
     *
     * On Windows that is the tun's own check, not the plain request. The exit
     * the connect remembered would pass a dead line, and a request that comes
     * back says nothing unless the default routes are still the adapter's.
     */
    private suspend fun verifyLine(line: SessionLine, requestGeneration: Long): org.olcbox.app.net.TunnelExit? {
        val through = line.verifiedThrough
        val handed = line.session.built.tunnel
        // The port answering says nothing of the tunnel beside it: the new engine has to have it.
        if (handed != null && !handed.awaitTaken(TUNNEL_TAKE_MS)) {
            addLog("The engine did not take the tunnel ${handed.interfaceName}")
            return null
        }
        val tunInterface = line.windowsTunInterface
        return if (tunInterface != null) {
            awaitWindowsTunTraffic(
                requestGeneration, through.port, through.username, through.password,
                tunInterface, System.currentTimeMillis() + LINE_VERIFY_WINDOW_MS
            )
        } else {
            org.olcbox.app.net.TunnelVerifier.verify(
                socksHost = through.host,
                socksPort = through.port,
                username = through.username,
                password = through.password
            )
        }
    }

    /** Whether this line's program is the Mac helper's to run: in a tunnel, so that the hold lets it out. */
    private fun SessionLine.runByHelper(): Boolean = desktopMode == DesktopMode.MacTun

    /** What a restart leaves in place, as the log names it. */
    private fun SessionLine.heldName(): String =
        if (desktopMode == DesktopMode.SystemProxy) "system proxy" else "tunnel"

    private fun waitForProcessExit(target: Process): Int? {
        return try {
            target.waitFor()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
    }

    private suspend fun waitForOlcRtcReady(
        process: Process,
        ready: CompletableDeferred<Unit>,
        startupFailure: CompletableDeferred<String>,
        socksPort: Int,
        requestGeneration: Long? = null,
        privileged: Boolean = false
    ) {
        val deadline = System.currentTimeMillis() + OLC_READY_TIMEOUT_MS

        while (System.currentTimeMillis() < deadline) {
            if (requestGeneration != null && requestGeneration != generation) {
                throw CancellationException("Desktop start superseded")
            }

            if (startupFailure.isCompleted) {
                error("olcRTC failed before desktop proxy was enabled: ${startupFailure.await()}")
            }

            if (ready.isCompleted || canConnectToSocks(socksPort)) {
                waitForOlcRtcStartupStability(process, startupFailure, requestGeneration)
                return
            }

            if (!process.isAlive) {
                // Run through pkexec, 126 and 127 are its answer to a No. The log has its words.
                if (privileged) refusalOf(process.exitValue(), "")?.let { throw it }
                error("olcRTC exited before SOCKS5 was ready")
            }

            delay(READY_POLL_INTERVAL_MS)
        }

        error("olcRTC start timed out")
    }

    private suspend fun waitForOlcRtcStartupStability(
        process: Process,
        startupFailure: CompletableDeferred<String>,
        requestGeneration: Long?
    ) {
        val deadline = System.currentTimeMillis() + OLC_STARTUP_STABILITY_MS
        while (System.currentTimeMillis() < deadline) {
            if (requestGeneration != null && requestGeneration != generation) {
                throw CancellationException("Desktop start superseded")
            }

            if (startupFailure.isCompleted) {
                error("olcRTC failed before desktop proxy was enabled: ${startupFailure.await()}")
            }

            if (!process.isAlive) {
                error("olcRTC exited before desktop proxy was enabled")
            }

            delay(READY_POLL_INTERVAL_MS)
        }
    }

    private fun canConnectToSocks(port: Int): Boolean {
        return runCatching {
            Socket().use { socket ->
                socket.connect(
                    InetSocketAddress(PacServer.LOCAL_SOCKS_HOST, port),
                    TCP_CONNECT_TIMEOUT_MS.toInt()
                )
            }
        }.isSuccess
    }

    private fun stopProcess(target: Process?) {
        if (target == null) return
        if (!target.isAlive) return

        target.toHandle().descendants().forEach {
            it.destroy()
        }

        target.destroy()

        if (!target.waitFor(PROCESS_STOP_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            target.toHandle().descendants().forEach {
                it.destroyForcibly()
            }

            target.destroyForcibly()
            target.waitFor(PROCESS_KILL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun setStatus(requested: VpnStatus) {
        // The kill switch, Linux's or the Mac's. A verified session ends a
        // hold: its block is back under a tunnel. And while the block holds
        // traffic with no tunnel up, "disconnected" and every error are shown
        // as that (shownUnderKillSwitch).
        if (requested is VpnStatus.Connected) {
            windowsHeldDown = false
            if (sessionLine?.desktopMode == DesktopMode.WindowsTun) windowsVerified = true
            linuxTunController.endHold()
            macOsTunController.endHold()
        }
        val status = WindowsKillSwitch.shown(
            MacKillSwitch.shown(
                LinuxKillSwitch.shown(requested, linuxTunController.holdsTraffic),
                macOsTunController.holdsTraffic
            ),
            windowsHeldDown
        )
        if (status is VpnStatus.Connected && channelProbe == null) {
            channelProbe = channelProxy?.let { org.olcbox.app.net.ChannelLatency.Session(it) }
        } else if (status !is VpnStatus.Connected) {
            channelProbe?.close()
            channelProbe = null
        }
        _status.value = status
        _isConnected.value = status is VpnStatus.Connected
        _connectedSince.value = when (status) {
            // Only the first Connected of a session stamps the clock; a
            // reconnect passes through Reconnecting and back, and must not
            // restart it.
            VpnStatus.Connected -> _connectedSince.value ?: nowMillis()
            VpnStatus.Reconnecting -> _connectedSince.value
            else -> null
        }
    }

    /** A line of the log from the window itself: what a system call it made had to say. */
    fun noteInLog(message: String) = addLog(message)

    /** [addLog] of what an engine printed, a line's or a room's: some of it explains a failure that comes later. */
    private fun addEngineLog(message: String) {
        addLog(message)
        val heard = takeoverKnown
        takenOver = OlcrtcFailure.takenOver(message) ?: return
        takeoverKnown = true
        tellOfTakenOver()
        // Heard of inside a Windows tunnel's session: the line's server gets its way past from now.
        val line = sessionLine
        if (!heard && line?.desktopMode == DesktopMode.WindowsTun) {
            scope.launch { spareServersPastTun(windowsSpared(line.location)) }
        }
    }

    /**
     * Says once a session, while there is one, that nothing gets out past the
     * program that takes the engine's connections over. The line may carry all
     * the same: what does not work then is a site that is kept outside the VPN,
     * or a room that has to join again. A start that fails of it has it in its
     * own error.
     */
    private fun tellOfTakenOver() {
        if (takenOver != OlcrtcFailure.TakenOver.Stuck || sessionLine == null) return
        if (!saidTakenOver.compareAndSet(false, true)) return
        scope.launch { _notices.emit(noticeText(OlcrtcFailure.TAKEN_OVER)) }
    }

    fun addLog(message: String) {
        // Here and not one line earlier: the raw core output is matched for transport
        // state (see waitForCoreSocks's neighbour at the SOCKS5-listening check), and
        // a scrubbed line reaching that matcher would break reconnect silently.
        val safe = LogScrubber.default.scrub(message)
        _logs.update {
            (it + safe).takeLast(MAX_LOG_ENTRIES)
        }
    }

    private companion object {
        /**
         * Written to [LanCores] before a line is started; ghostlane-engine
         * writes what its core holds instead.
         */
        const val LAN_ENGINE_START_MARK = "a line is being started"
        const val DIAGNOSTICS_TIMEOUT_MS = 2_000L
        const val OWN_PAC_CLEANUP_WAIT_MS = 5_000L
        const val MAX_LOG_ENTRIES = 5_000
        const val CORE_SOCKS_READY_TIMEOUT_MS = 10_000L
        const val WINDOWS_TUN_READY_TIMEOUT_MS = 45_000L
        const val WINDOWS_TUN_RESTARTS = 3
        const val WINDOWS_TUN_TOTAL_TIMEOUT_MS = 60_000L
        const val WINDOWS_TUN_START_ATTEMPTS = 3
        const val WINDOWS_TUN_RETRY_DELAY_MS = 1_200L
        const val WINDOWS_TUN_PROBE_TIMEOUT_MS = 5_000L
        /** How long a stopped core may keep holding its port before we move on. */
        const val CORE_PORT_RELEASE_TIMEOUT_MS = 1_500L
        const val CORE_PORT_RELEASE_POLL_MS = 100L
        const val CORE_SOCKS_POLL_MS = 200L
        /** As on the phones: a WB Stream join alone may take the engine's 25 s. */
        const val OLC_READY_TIMEOUT_MS = 35_000L

        /** What a helper-run engine prints is in a file named as its config is, with this after it. */
        const val LINE_OUTPUT_SUFFIX = ".out"
        const val OLC_STARTUP_STABILITY_MS = 1_500L
        /** A tunnel that takes longer than this to begin serving has it said in the log. */
        const val SLOW_TO_SERVE_MS = 1_000L
        /** How long a line is asked on its own port, once, after a check through its tunnel found nothing. */
        const val LINE_ASKED_ALONE_MS = 5_000L
        const val READY_POLL_INTERVAL_MS = 200L
        const val TCP_CONNECT_TIMEOUT_MS = 250L
        const val PROCESS_STOP_TIMEOUT_MS = 3_000L
        /** How long the engine has to take a tunnel the helper made: it asks every 100 ms. */
        const val TUNNEL_TAKE_MS = 10_000L
        /** Two of these is the worst-case delay before a dead tunnel is reported. */
        const val MAC_TUN_WATCH_INTERVAL_MS = 4_000L
        /**
         * Between the two asks a change of location makes of the daemon. It is
         * waited under the mutex, and only after a first no, so it is short.
         */
        const val MAC_TUN_RECHECK_MS = 1_000L
        /** The longest a dead core goes unnoticed. */
        const val CORE_WATCH_INTERVAL_MS = 2_000L
        /**
         * What the Windows tun is given to carry the check of a restarted line:
         * as long as the one request the other systems make may take, its two
         * addresses at TunnelVerifier's own timeout.
         */
        const val LINE_VERIFY_WINDOW_MS = 16_000L
        /**
         * How long a session whose line is down waits for the store before it
         * goes back to retrying the line. Reading it takes milliseconds; what
         * it waits for is the repository's lock, which a list refresh used to
         * hold through its download and holds now only to read and to write.
         */
        const val STORE_WAIT_MS = 3_000L
        /**
         * How long a session whose line is down waits to hear whether the
         * machine has a network. The answer takes a moment where there is one,
         * PowerShell's start included; the limit is for a command that hangs.
         */
        const val NETWORK_ASK_MS = 10_000L
        const val LAN_HEALTH_INTERVAL_MS = 15_000L
        const val LAN_HEALTH_TIMEOUT_MS = 5_000L
        const val PROCESS_KILL_TIMEOUT_MS = 1_000L
        /** How the file of an engine's config begins its name; see [olcRtcConfigNaming]. */
        const val OLCRTC_CONFIG_PREFIX = "olcrtc-client-"
        const val DEFAULT_LOCATION_PING_PARALLELISM = 4
    }
}

internal fun windowsTunInterfaceName(
    sessionId: String,
    requestGeneration: Long,
    attempt: Int
): String = "Ghostlane-$sessionId-${requestGeneration.toString(16)}-${attempt + 1}"

/**
 * How this desktop puts traffic through the tunnel.
 *
 * Top-level rather than nested in the manager so that the one decision worth
 * testing — which mode a Mac gets — can be tested without standing up a manager,
 * its coroutine scope and its two cores.
 */
internal enum class DesktopMode {
    LinuxTun,
    WindowsTun,
    MacTun,
    SystemProxy;

    /**
     * Whether a session in this mode has its traffic counted. A tunnel does:
     * what crosses it is counted by its owner, the kernel
     * ([org.olcbox.app.vpn.desktop.TunnelTraffic]). A proxy session
     * has nothing in its path that keeps count — the system's proxy setting
     * points at the line itself.
     */
    val countsTraffic: Boolean get() = this != SystemProxy

    companion object {
        /**
         * The platform decides what is possible, the person decides among what is
         * left. Linux has no system-proxy implementation, so its answer does not
         * depend on the preference at all.
         */
        fun current(): DesktopMode {
            val wantsProxy = DesktopConnectionModePreference.selected() == DesktopConnectionMode.Proxy
            return when (DesktopPaths.os) {
                DesktopOs.Linux -> LinuxTun
                DesktopOs.Windows -> if (wantsProxy) SystemProxy else WindowsTun
                DesktopOs.MacOS ->
                    if (wantsProxy) SystemProxy else macOsModeFor(MacOsTunnelDaemon.status())
                DesktopOs.Other -> SystemProxy
            }
        }
    }
}

/**
 * The verify listener's port of choice: the one after the core's, unless that is
 * [PacServer.PAC_PORT], 10809, in which case the one after it. In an olcRTC session the
 * core is on 10808, so the port after it was the PAC server's old port, and whatever
 * still asks that port for a PAC — a PAC URL of this app's that an older build left
 * enabled in the system (ghostlane-project/ghostlane#139), other local software by
 * convention — knocked at the tunnel's own SOCKS listener with HTTP, and every knock was
 * an "invalid argument" line in its log, four to six every ten seconds. On a closed port
 * the same knocks are refused in silence. The caller still takes an ephemeral port when
 * the choice is busy.
 */
internal fun preferredVerifyPort(corePort: Int): Int {
    val next = corePort + 1
    return if (next == PacServer.PAC_PORT) next + 1 else next
}

/**
 * Only an approved daemon earns TUN mode.
 *
 * Every other state — not installed, waiting for approval, missing from the
 * build, a macOS too old to have SMAppService — keeps the SOCKS proxy that has
 * always worked. A connect is the worst possible moment to discover that a root
 * component needs a trip to System Settings, and a user who never installs the
 * daemon should see no change at all.
 */
internal fun macOsModeFor(daemon: MacOsTunnelDaemon.Registration): DesktopMode =
    if (daemon == MacOsTunnelDaemon.Registration.Enabled) DesktopMode.MacTun else DesktopMode.SystemProxy

/** Why a Windows tunnel does not take a list's rules beside a program that takes connections over. */
/** A line by a list's rules that no try will start: another program takes over the connections. */
private class RulesTakenOver : IllegalStateException(MANY_SERVERS_TAKEN_OVER)

internal const val MANY_SERVERS_TAKEN_OVER =
    "another program takes over this app's connections, and past it the tunnel cannot take a list's rules: choose a server instead"
