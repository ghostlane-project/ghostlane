package org.olcbox.app.vpn

import kotlin.coroutines.cancellation.CancellationException

import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.udp_blocked_switched
import multiplatform_app.sharedui.generated.resources.session_moved_to
import org.jetbrains.compose.resources.getString
import org.olcbox.app.crypt.CryptCodec
import org.olcbox.app.crypt.PlatformCrypto
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.ListGroupsLimits
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.providerRoutingLogLine
import org.olcbox.app.data.model.shownName
import org.olcbox.app.data.repository.LocationsRepository
import org.olcbox.app.data.sets.IosProviderSets
import org.olcbox.app.data.sets.ListSetsKeeper
import org.olcbox.app.data.sets.ListSetsReady
import org.olcbox.app.net.IosGroups
import org.olcbox.app.net.core.ExtensionGroupsCore
import org.olcbox.app.net.core.ExtensionGroupsMessages
import org.olcbox.app.net.core.GroupsControl
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.CoreConfig
import org.olcbox.app.net.core.GroupsRecord
import org.olcbox.app.net.core.GroupsRecords
import org.olcbox.app.net.core.GroupsSession
import org.olcbox.app.net.core.SessionGroupsControl
import org.olcbox.app.net.core.choicesDocument
import org.olcbox.app.net.core.groupsLaunch
import org.olcbox.app.data.sets.ProviderSetsKeeper
import org.olcbox.app.ios.IosBridgeCallback
import org.olcbox.app.ios.IosBridgeResult
import org.olcbox.app.ios.IosOlcRtcRoomsUpdate
import org.olcbox.app.ios.IosLineProbeBridge
import org.olcbox.app.ios.IosLineProbeRequest
import org.olcbox.app.ios.IosLogWriter
import org.olcbox.app.ios.IosPacketTunnelBridge
import org.olcbox.app.ios.IosPacketTunnelStartRequest
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.EchoAsk
import org.olcbox.app.net.pingEndpoint
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.TransportCheck
import org.olcbox.app.net.TunnelVerifier
import org.olcbox.app.net.UdpBlockedFailover
import org.olcbox.app.net.transportKind
import org.olcbox.app.net.IosCore
import org.olcbox.app.net.HandedRouting
import org.olcbox.app.net.IosRouting
import org.olcbox.app.net.IosSpareLines
import org.olcbox.app.net.SmartConnect
import org.olcbox.app.net.withSetsHanded
import org.olcbox.app.net.ready
import org.olcbox.app.net.IosStart
import org.olcbox.app.net.OlcrtcDirectRules
import org.olcbox.app.net.OlcrtcDtls
import org.olcbox.app.net.XrayConfig
import org.olcbox.app.ios.IosOlcRtcBridge
import org.olcbox.app.ios.IosOlcRtcCheckRequest
import org.olcbox.app.ios.IosOlcRtcStartRequest
import org.olcbox.app.ui.components.ApplicationSocksProxySettings
import org.olcbox.app.util.nowMillis
import org.olcbox.app.vpn.rooms.OlcrtcRoomList
import org.olcbox.app.vpn.olc.OlcSession
import platform.Foundation.NSUserDefaults
import org.olcbox.app.log.CorePin
import org.olcbox.app.log.LogScrubber

class IosVpnManager(
    private val locationsRepository: LocationsRepository,
    private val olcRtcBridge: IosOlcRtcBridge,
    private val packetTunnelBridge: IosPacketTunnelBridge,
    private val lineProbeBridge: IosLineProbeBridge,
    private val providerSets: ProviderSetsKeeper = IosProviderSets.keeper(),
    private val listSets: ListSetsKeeper? = null,
) : VpnManager {

    override val takesGroups: Boolean get() = true
    override val memberLimit: Int get() = ListGroupsLimits.IPHONE_MEMBERS

    private val _groupsControl = MutableStateFlow<GroupsControl?>(null)
    override val groupsControl: StateFlow<GroupsControl?> = _groupsControl.asStateFlow()

    /** The extension asked by message: a question nobody answers is given up, a check of a long group among them. */
    private val extensionMessages = object : ExtensionGroupsMessages {
        override suspend fun ask(message: String): String? = withTimeoutOrNull(EXTENSION_ANSWER_MS) {
            suspendCancellableCoroutine { continuation ->
                packetTunnelBridge.askExtension(
                    message,
                    object : IosBridgeCallback {
                        override fun onResult(result: IosBridgeResult) {
                            if (continuation.isActive) continuation.resume(result.message.takeIf { result.success })
                        }
                    }
                )
            }
        }

        override suspend fun hand(config: String, rules: String): Boolean = withContext(Dispatchers.Default) {
            packetTunnelBridge.handRules(config, rules)
        }
    }

    /** The packet tunnel takes the whole device, the app's own requests with it. */
    override val tunnelCarriesOwnRequests: Boolean get() = true

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    override val logs: StateFlow<List<String>> = _logs.asStateFlow()

    private val _status = MutableStateFlow<VpnStatus>(VpnStatus.Disconnected)
    override val status: StateFlow<VpnStatus> = _status.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _connectedSince = MutableStateFlow<Long?>(null)
    override val connectedSince: StateFlow<Long?> = _connectedSince.asStateFlow()

    /** Every session here is a tunnel interface, and the system counts what crosses it. */
    override val countsTraffic: Boolean get() = true

    private val _socksProxySettings = MutableStateFlow(loadSocksProxySettings())
    val socksProxySettings: StateFlow<ApplicationSocksProxySettings> = _socksProxySettings.asStateFlow()

    private var operationJob: Job? = null
    private var generation = 0L

    // Auto-reconnect state. The iOS transport (Go/WebRTC) does not restart ICE on
    // its own, so when the underlying connection drops (network migration, the app
    // being briefly suspended, TURN failures) we detect it and rebuild the SOCKS
    // session ourselves — mirroring what OlcboxVpnService does on Android.
    private var desiredConnected = false
    private var watchdogJob: Job? = null
    private var reconnectJob: Job? = null
    private var reconnectAttempt = 0
    /**
     * Whether a tunnel over UDP that turns out to carry nothing may still be
     * replaced by the same exit over TCP this time round.
     *
     * Armed by a deliberate start and spent by the switch it causes, so the
     * app moves the user at most once per connect and never argues with a
     * choice they have just made (#27).
     */
    private var udpFailoverArmed = false
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 4)
    override val notices: SharedFlow<String> = _notices.asSharedFlow()
    private val timeSource = TimeSource.Monotonic
    private var lastReadyMark: TimeSource.Monotonic.ValueTimeMark? = null
    private var lastStopMark: TimeSource.Monotonic.ValueTimeMark? = null
    private var systemSyncJob: Job? = null

    /**
     * The location the running tunnel was built from, which is not always the
     * one the list has selected — a tunnel outlives the app, and the one adopted
     * on launch was started by a process that is gone.
     */
    private var activeConfig: LocationConfig? = null

    init {
        NSUserDefaults.standardUserDefaults.removeObjectForKey(KEY_GROUPS_SESSION)
        startSystemStateSync()
        // The room list of an olcRTC location can change while its tunnel is
        // up - a subscription refresh brought the next room - and the process
        // that outlives this one is the extension. Hand the list over as it
        // changes, so the engine knows the standby before the room it is in is
        // retired. The extension re-reads the list itself after a handover;
        // this is the copy that arrives while the app is still awake.
        scope.launch {
            locationsRepository.changes
                .drop(1)
                .collect { pushRoomsToRunningTunnel() }
        }
        olcRtcBridge.setLogWriter(object : IosLogWriter {
            override fun writeLog(message: String) {
                message
                    .trim()
                    .takeIf { it.isNotBlank() }
                    ?.let {
                        addLog("rtc: $it")
                        handleRtcLine(it)
                    }
            }
        })
    }

    override fun needsPermission(): Boolean = false

    /** The extension starts every kind on the Rust core. */
    override suspend fun corePin(): String? = CorePin.COMMIT

    override suspend fun diagnosticsLog(): String = packetTunnelBridge.engineLog(
        includeDetailedLogs = locationsRepository.getRoutingSettings().verboseDebugLogs
    )

    override fun startVpn() {
        desiredConnected = true
        reconnectAttempt = 0
        udpFailoverArmed = true
        reconnectJob?.cancel()
        val requestedGeneration = ++generation
        operationJob = scope.launch {
            mutex.withLock {
                if (requestedGeneration != generation) return@withLock

                val shouldRestart = _status.value is VpnStatus.Connected ||
                    _status.value is VpnStatus.Connecting ||
                    _status.value is VpnStatus.Reconnecting ||
                    packetTunnelBridge.isRunning()

                if (shouldRestart) {
                    setStatus(VpnStatus.Reconnecting)
                    addLog("Restarting the packet tunnel")
                    // No stop of the app's own first. The start replaces what
                    // is running, and under the kill switch does it without
                    // lowering the switch, which a stop would.
                    if (requestedGeneration != generation) return@withLock
                }

                startActiveLocation(requestedGeneration, isRestart = shouldRestart)
            }
        }
    }

    override fun stopVpn() {
        desiredConnected = false
        udpFailoverArmed = false
        activeConfig = null
        lastStopMark = timeSource.markNow()
        watchdogJob?.cancel()
        reconnectJob?.cancel()
        generation++
        // A start waits up to 45 s for the system's verdict and holds the mutex
        // meanwhile. Nobody wants that verdict any more, and a stop that waited
        // for it left the tunnel coming up after a Disconnect: for good, when
        // the app was suspended before its turn came.
        operationJob?.cancel()
        operationJob = scope.launch {
            mutex.withLock {
                setStatus(VpnStatus.Stopping)
                // The in-app SOCKS provider is no longer part of connecting —
                // olcRTC runs in the extension like everything else — but a build
                // installed over one that did start it would otherwise leave it
                // running, and stopping something already stopped costs nothing.
                stopOlcRtc()
                packetTunnelBridge.stop()
                setStatus(VpnStatus.Disconnected)
                addLog("Stopped")
            }
        }
    }

    /** The extension says it started; nothing here has asked anything through it. */
    override val connectedMeansTraffic: Boolean get() = false

    /**
     * Smart connect asks a line with a core of its own in this process, whose
     * sockets take whatever way the phone's traffic takes: with a tunnel up,
     * that tunnel, and while iOS holds the network for one it brings back by
     * itself, no way at all.
     */
    override val canProbeTransports: Boolean
        get() = !packetTunnelBridge.isRunning() && !packetTunnelBridge.restartsByItself()

    /**
     * The line started from the core.json the tunnel would be started from
     * ([IosCore.probeConfig]) and asked for a 204 and 64 KB whole, as
     * [TransportCheck] asks elsewhere. A line the core refuses does not pass:
     * a start would refuse it with its reason.
     */
    override suspend fun probeTransport(locationConfig: LocationConfig): Boolean? {
        val location = locationConfig.normalized()
        val login = SocksLogin(generateCredential(USERNAME_LENGTH), generateCredential(PASSWORD_LENGTH))
        val port = lineProbeBridge.freePort().takeIf { it > 0 } ?: return null
        val config = IosCore.probeConfig(location, login, port) ?: return false
        val request = IosLineProbeRequest(config, port, login.username, login.password, TransportCheck.TIMEOUT_MS)
        // The probe keeps to its own time, except in the system's resolver,
        // which nothing can hurry and nobody has to wait for.
        val result = withTimeoutOrNull(TransportCheck.TIMEOUT_MS + PROBE_GRACE_MS) { ask(request) }
        val label = location.transportKind().label()
        addLog(
            when {
                result == null -> "smart connect: $label did not answer in time"
                result.success -> "smart connect: $label gets through"
                else -> "smart connect: $label does not get through" + result.message?.let { ": $it" }.orEmpty()
            }
        )
        return result?.success ?: false
    }

    private suspend fun ask(request: IosLineProbeRequest): IosBridgeResult =
        suspendCancellableCoroutine { continuation ->
            val probe = lineProbeBridge.startProbe(
                request,
                object : IosBridgeCallback {
                    override fun onResult(result: IosBridgeResult) {
                        if (continuation.isActive) continuation.resume(result)
                    }
                }
            )
            continuation.invokeOnCancellation { probe.cancel() }
        }

    /**
     * Whether a latency figure can honestly be produced for this location.
     *
     * Two cases, and nothing else:
     *
     *  * **The live one.** While the tunnel is up, every request this app makes
     *    already goes through it, so timing one measures the real path — for
     *    Reality, Hysteria2, XHTTP and olcRTC alike. That is the number a user
     *    actually wants, and the only one that is about the connection they
     *    have rather than one they might have.
     *  * **An olcRTC room while nothing is connected.** The prober can join it
     *    and time a request. Expensive — a whole second session — but real.
     *
     * Everything else is unmeasurable from here: the cores for Reality,
     * Hysteria2 and XHTTP live in the tunnel extension, which runs one location
     * at a time. Probing them anyway produced a null, which the list drew as
     * **Offline** — working exits, marked dead, by a check that never had a way
     * to succeed.
     */
    override fun canPing(locationConfig: LocationConfig): Boolean {
        val config = locationConfig.normalized()
        if (!config.isComplete()) return false
        // Connected, the active location is still measurable: that path times a request
        // through the tunnel that is already up and joins nothing.
        if (_status.value is VpnStatus.Connected) return config == activeConfig
        // Disconnected, olcRTC is not. The only way to time a room is the room check,
        // which JOINS it as a real client, waits for the session to be ready and tears
        // it down — a genuine peer occupying a node whose entire capacity is single
        // digits, to produce a time-to-join that is not comparable with the ICMP numbers
        // on the rows beside it. A button that says "measure" and quietly connects is
        // worth less than no button.
        if (config.kind == LocationKind.Olcrtc) return false
        return serverHost(config) != null
    }

    private val echoes = EchoAsk { host, timeoutMs ->
        withContext(Dispatchers.Default) { packetTunnelBridge.icmpLatencyMs(host, timeoutMs) }
    }

    /**
     * The address a location's traffic is actually sent to, when it has one.
     *
     * olcRTC does not: it is addressed by a room on somebody else's SFU, so
     * there is no host to reach and its own prober is the only measurement.
     */
    private fun serverHost(config: LocationConfig): String? = config.pingEndpoint()?.first

    override suspend fun ping(locationConfig: LocationConfig): Long? {
        val config = locationConfig.normalized()
        if (_status.value is VpnStatus.Connected) {
            // Never the olcRTC prober while connected: it would open a second
            // session to the same room from the same device, which costs the
            // operator and has confused this before.
            return if (config == activeConfig) measureCurrentChannel() else null
        }
        if (config.kind == LocationKind.Olcrtc) {
            return runCheck(config) { request -> olcRtcBridge.ping(request) }
        }
        // Reality, Hysteria2 and XHTTP: no core here to negotiate with, so the
        // measurement is of the path. Hysteria2 in particular refuses every
        // other probe going — it answers no TCP, and its UDP is obfuscated —
        // which is why a subscription full of it had nothing to show at all.
        val label = config.displayName().ifBlank { "location" }
        val host = serverHost(config) ?: run {
            addLog("ping $label: no server address in the link")
            return null
        }
        val result = echoes.measure(host)
        // Said out loud, because this has now been guessed at twice. Whatever
        // comes back, the log names the host and what happened to it.
        addLog(
            when {
                result >= 0 -> "ping $label: $host answered in ${result}ms"
                result == ICMP_UNRESOLVED -> "ping $label: could not resolve $host"
                result == ICMP_SOCKET_REFUSED ->
                    "ping $label: this device would not open an ICMP socket"
                result == ICMP_SEND_FAILED -> "ping $label: could not send an echo to $host"
                else -> "ping $label: $host did not answer within ${EchoAsk.LIMIT_MS}ms"
            }
        )
        return result.takeIf { it >= 0 }
    }

    /**
     * Times one request through whatever is carrying traffic right now.
     *
     * A 204 is chosen so nothing is downloaded and no proxy is tempted to cache
     * it. A failure here means the tunnel is up and not carrying — which is
     * worth showing as such, and is exactly the state a user calls "connected
     * but nothing loads".
     */
    private var channelProbe: org.olcbox.app.net.ChannelLatency.Session? = null

    override suspend fun measureCurrentChannel(): Long? {
        if (status.value !is VpnStatus.Connected) return null
        val session = channelProbe ?: return null
        val epoch = generation
        val measured = session.measure()
        return measured.takeIf { status.value is VpnStatus.Connected && generation == epoch && channelProbe === session }
    }

    override suspend fun checkConnection(locationConfig: LocationConfig): Long? {
        return runCheck(locationConfig) { request -> olcRtcBridge.check(request) }
    }

    fun updateSocksProxySettings(username: String, password: String, port: Int) {
        val settings = ApplicationSocksProxySettings(
            port = sanitizePort(port),
            username = username.trim().take(MAX_CREDENTIAL_LENGTH).ifBlank { generateCredential(USERNAME_LENGTH) },
            password = password.trim().take(MAX_CREDENTIAL_LENGTH).ifBlank { generateCredential(PASSWORD_LENGTH) }
        )
        _socksProxySettings.value = settings
        saveSocksProxySettings(settings)
    }

    fun regenerateSocksProxyPassword() {
        val current = _socksProxySettings.value
        updateSocksProxySettings(
            username = current.username,
            password = generateCredential(PASSWORD_LENGTH),
            port = current.port
        )
    }

    fun close() {
        desiredConnected = false
        systemSyncJob?.cancel()
        watchdogJob?.cancel()
        reconnectJob?.cancel()
        generation++
        runCatching { olcRtcBridge.setLogWriter(null) }
        runCatching { olcRtcBridge.stop() }
        scope.cancel()
    }

    /**
     * One path for every transport.
     *
     * olcRTC used to run inside the app as a SOCKS provider that other apps had
     * to be pointed at by hand, kept alive in the background by playing silent
     * audio. It runs in the extension now, like the other three, so there is one
     * mechanism to reason about and the device's traffic goes through it.
     */
    private suspend fun startActiveLocation(
        requestedGeneration: Long,
        isRestart: Boolean,
        onlyIfDown: Boolean = false
    ) {
        // A restart goes on where the session is, not where it began.
        followSessionMove()
        val bundle = locationsRepository.getBundle()
        val entry = bundle.locations.firstOrNull { it.storageId == bundle.activeLocationId }
        val location = entry?.location?.normalized()
        if (entry == null || location == null) {
            setStatus(VpnStatus.Error("No active location"))
            addLog("Add a location before connecting")
            if (isRestart || packetTunnelBridge.restartsByItself()) stopWhatCannotBeReplaced()
            return
        }
        val routing = IosRouting(bundle, entry, providerSets::ready)
        // A list that goes by its rules: its servers and groups in one core, and the sets they name.
        val groups = locationsRepository.groupsLaunch(bundle, memberLimit)
            ?.let { if (it.services != null) it else it.with(listSets?.ready(it.url, it.groups) ?: ListSetsReady()) }
        if (groups == null) bundle.providerRoutingLogLine(entry, routing.settings)?.let { addLog(it) }
        startPacketTunnel(location, entry, bundle, routing, groups, requestedGeneration, isRestart, onlyIfDown)
    }

    /**
     * The extension goes over to another server of the country by itself when
     * the session's falls silent (LineKeeper.swift), mostly with this app
     * suspended. The one it is on becomes the active location, and the user is
     * told which it is. A location the user chose meanwhile stays theirs.
     */
    private suspend fun followSessionMove() {
        val move = packetTunnelBridge.takeSessionMove() ?: return
        val entry = locationsRepository.getAllLocations().firstOrNull { it.storageId == move.toStorageId } ?: return
        if (!locationsRepository.moveActiveLocation(move.fromStorageId, move.toStorageId, SmartConnect.groupKey(entry))) return
        val location = entry.location.normalized()
        activeConfig = location
        rememberStartedServer(move.toStorageId)
        addLog("The server stopped answering; the session went over to another one of the same country")
        _notices.emit(getString(Res.string.session_moved_to, entry.shownName()))
    }

    /**
     * A restart that could not even be asked for ends with the tunnel that
     * was running stopped, as it did while a stop went out ahead of every
     * restart. The screen is about to say Error, and has no Disconnect or
     * Cancel in that state: an Error over a tunnel still carrying traffic for
     * the server before, or over a kill switch still holding the phone's
     * network, would be a state with no way out of it. The second can be met
     * by a first connect as well, in an app opened over a phone that iOS is
     * holding, so the callers ask the profile too.
     */
    private fun stopWhatCannotBeReplaced() {
        addLog("Stopping the tunnel that was running: its replacement could not be asked for")
        packetTunnelBridge.stop()
    }

    private suspend fun startPacketTunnel(
        location: LocationConfig,
        entry: LocationEntry,
        bundle: LocationBundleV4,
        routing: IosRouting,
        groups: GroupsLaunch?,
        requestedGeneration: Long,
        isRestart: Boolean,
        onlyIfDown: Boolean
    ) {
        // The control of the session before names tags the next one may not have.
        _groupsControl.value = null
        var session: GroupsSession? = null
        setStatus(if (isRestart) VpnStatus.Reconnecting else VpnStatus.Connecting)

        val request = try {
            val made = if (groups == null) {
                packetTunnelRequest(location, entry, bundle, routing)
            } else {
                groupsRequest(groups, routing) { session = it }
            }
            made?.copy(
                killSwitch = routing.settings.killSwitch,
                onlyIfDown = onlyIfDown
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            desiredConnected = false
            setStatus(VpnStatus.Error(e.message ?: "Invalid connection configuration"))
            addLog("Packet tunnel configuration rejected: ${e.message}")
            null
        } catch (e: Exception) {
            desiredConnected = false
            setStatus(VpnStatus.Error("Could not prepare the packet tunnel configuration"))
            // The kind and no message: an exception from writing the config may quote it, keys and all.
            addLog("Packet tunnel configuration could not be prepared (${e::class.simpleName})")
            null
        } ?: run {
            if (isRestart || packetTunnelBridge.restartsByItself()) stopWhatCannotBeReplaced()
            return
        }
        // What the extension runs: hev-socks5-tunnel owns the tun and forwards
        // to the engine on a loopback SOCKS port, ghostlane-core either way:
        // its olcRTC client from olcrtc.json, its xray core from core.json.
        val engine = if (request.olcrtc != null) "olcrtc+hev" else "rust"
        val what = when {
            groups == null -> "transport=${location.kind}"
            groups.services != null -> "by the person's services"
            else -> "by the rules of ${groups.label}"
        }
        addLog("Starting packet tunnel, $what, engine=$engine")
        // Before the start: iOS may bring the tunnel up from these files with the app gone.
        val record = groups?.let { launch ->
            val made = session ?: return@let null
            GroupsRecord(GroupsRecord.listOf(launch.url), GroupsRecord.configOf(made.config), made)
        }
        locationsRepository.keepSessionRecord(record?.let { GroupsRecords.with(locationsRepository.sessionRecord(), it) })

        // What the Control Centre switch will start again, without the app.
        rememberStartedServer(entry.storageId)
        val result = startTunnel(request)
        if (requestedGeneration != generation) return

        if (result.success) {
            activeConfig = location
            setStatus(VpnStatus.Connected)
            addLog("Packet tunnel up")
            reconnectAttempt = 0
            lastReadyMark = timeSource.markNow()
            startWatchdog()
            record?.let { _groupsControl.value = groupsControl(it) }
            if (udpFailoverArmed && UdpBlockedFailover.asks(location, byRules = groups != null)) {
                scope.launch { checkUdpCarries(location, requestedGeneration) }
            }
        } else {
            val message = result.message ?: "packet tunnel start failed"
            setStatus(VpnStatus.Error(message))
            addLog("Packet tunnel start failed: $message")
            // The whole engine log, not the few lines the screen can hold. This
            // is what makes "share logs" worth asking anyone for: the last line
            // says a start timed out, and the lines above it say what it was
            // doing for those eight seconds.
            packetTunnelBridge.engineLog(
                includeDetailedLogs = locationsRepository.getRoutingSettings().verboseDebugLogs
            )
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { addLog("engine: $it") }
            if (isRestart && packetTunnelBridge.restartsByItself()) {
                // The kill switch is in the profile, and what failed was a
                // session being restarted. A stop here would switch on-demand
                // off, and from then until the next attempt the phone would
                // send everything directly, with the screen on "reconnecting".
                // So nothing is stopped: iOS goes on trying from the same
                // files and holds traffic meanwhile, and the reconnect goes on
                // beside it until one of them is up or Cancel is pressed. A
                // first connect that fails is not held like this: it ends in
                // the error it shows, with the phone's own network back.
                addLog("The kill switch stays up: iOS keeps trying, and so does the app")
                // Whatever comes up from here on comes up from this location's
                // files, whoever brings it up.
                activeConfig = location
                setStatus(VpnStatus.Reconnecting)
                scheduleReconnect("start failed", tunnelWentDown = true)
            } else {
                packetTunnelBridge.stop()
            }
        }
    }

    /**
     * What the extension needs for a session that goes by its list's rules:
     * core.json alone. No server's name is pinned into it and no other servers
     * are written beside it; the extension takes it up as it takes up any line,
     * a change of it by `reload`. A refusal is told as a line's is, by the
     * list's name.
     */
    private suspend fun groupsRequest(
        launch: GroupsLaunch,
        routing: IosRouting,
        made: (GroupsSession) -> Unit,
    ): IosPacketTunnelStartRequest? {
        if (launch.services != null && routing.settings.needsRules) addLog("Routing: ${routing.settings.logSummary()}")
        val session = try {
            groupsSession(launch, routing)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("Cannot start ${launch.label}: ${e.message}", e)
        }
        session.notes.forEach(::addLog)
        if (session.leftOut.isNotEmpty()) {
            addLog("Rules: left out here: " + session.leftOut.entries.joinToString { "${it.key} ${it.value}" })
        }
        made(session)
        return IosPacketTunnelStartRequest(coreConfig = session.config, olcrtc = null, choices = session.choicesDocument())
    }

    /** [launch] as the tunnel's core is to run it. By the person's services the mode of the settings stands behind them, with its lists. */
    private suspend fun groupsSession(launch: GroupsLaunch, routing: IosRouting): GroupsSession {
        val login = _socksProxySettings.value.let { SocksLogin.of(it.username, it.password) }
        val mode = if (launch.services == null) null else routing.rules.ready(providerSets::handToCore) {
            require(IosProviderSets.handRefilter()) { CoreConfig.BLOCKED_ONLY_REFUSAL }
            // The extension has its core read the one folder, whatever the config names.
            ""
        }
        if (mode?.setsLeftOut == true) addLog(HandedRouting.LEFT_OUT)
        return IosGroups.session(
            launch, mode?.routing ?: routing.rules, requireNotNull(login) { "No login for the core's SOCKS port" },
            routing.settings.verboseDebugLogs, mode?.lists,
        )
    }

    /** Over the tunnel's core as long as it runs the config [record] was written for; [justStarted] by this process. */
    private fun groupsControl(record: GroupsRecord, justStarted: Boolean = true): GroupsControl {
        val core = ExtensionGroupsCore(extensionMessages, record.config) { running ->
            _groupsControl.value = null
            restoreGroupsControl(running)
        }
        return SessionGroupsControl(record.session, core, keep = { group, member ->
            val url = locationsRepository.getBundle().locations.firstNotNullOfOrNull { entry ->
                entry.subscriptionUrl?.takeIf { GroupsRecord.listOf(it) == record.list }
            } ?: return@SessionGroupsControl
            locationsRepository.changeSubscriptionSettings { it.withGroupChoice(url, group, member) }
        }, write = { launch ->
            val bundle = locationsRepository.getBundle()
            val entry = requireNotNull(bundle.locations.firstOrNull { it.storageId == bundle.activeLocationId }) { "No active location" }
            groupsSession(launch, IosRouting(bundle, entry, providerSets::ready))
        }, before = { next ->
            // Under its new name before the extension is told it: the tunnel may outlive this process.
            val made = GroupsRecord(record.list, GroupsRecord.configOf(next.config), next)
            locationsRepository.keepSessionRecord(GroupsRecords.with(locationsRepository.sessionRecord(), made))
        }, justStarted = justStarted)
    }

    /**
     * The control of a tunnel this process did not start, from what was kept of the session its
     * core runs: [running] where that has been said, else it is asked.
     */
    private fun restoreGroupsControl(running: String? = null) {
        if (_groupsControl.value != null) return
        val asked = generation
        scope.launch { findGroupsControl(asked, running) }
    }

    /** [restoreGroupsControl]; false where it is not known what the tunnel runs. */
    private suspend fun findGroupsControl(asked: Long, running: String? = null): Boolean {
        // None is kept of a session by one server.
        val text = locationsRepository.sessionRecord() ?: return true
        val config = running ?: ExtensionGroupsCore(extensionMessages).selection()
            ?.let { ExtensionGroupsCore.sessionOf(it) ?: "" } ?: return false
        val record = GroupsRecords.find(text, config.ifEmpty { null }) ?: return false
        if (asked != generation || _groupsControl.value != null) return false
        if (_status.value !is VpnStatus.Connected) return false
        _groupsControl.value = groupsControl(record, justStarted = false)
        return true
    }

    /** Told once, to whoever listens first: a tunnel may be found before there is a screen. */
    private val found = Channel<Unit>(Channel.CONFLATED)
    override val adopted: Flow<Unit> = found.receiveAsFlow()

    /**
     * What the extension needs for this location, or null once the reason it
     * cannot be built has been reported.
     *
     * What starts is decided here, before the extension is asked
     * ([IosCore.start]): core.json for a line of the core, olcrtc.json for a
     * room on a carrier the Rust client carries. Anything else is refused with
     * a sentence that names the line, on the screen and in the log, and no
     * file is written: the extension carries no other engine to try.
     */
    private suspend fun packetTunnelRequest(
        location: LocationConfig,
        entry: LocationEntry,
        bundle: LocationBundleV4,
        routing: IosRouting
    ): IosPacketTunnelStartRequest? {
        // olcRTC has no link to parse (a room and a key address it), so a
        // room missing either is no location at all.
        if (location.kind == LocationKind.Olcrtc && !location.isComplete()) {
            setStatus(VpnStatus.Error("No active location"))
            addLog("Add a valid location before connecting")
            return null
        }
        val start = IosCore.start(location)
        if (start is IosStart.Refused) {
            desiredConnected = false
            setStatus(VpnStatus.Error(start.sentence))
            addLog(start.sentence)
            return null
        }
        val routingSettings = routing.settings
        if (routingSettings.needsRules) addLog("Routing: ${routingSettings.logSummary()}")
        val verboseLogs = routingSettings.verboseDebugLogs
        return when (start) {
            is IosStart.Room -> {
                // The port the user can set belongs to the in-app proxy, which
                // no longer carries the connection. Inside the extension this
                // is loopback between hev and the engine, so it is fixed, like
                // the core's.
                val settings = _socksProxySettings.value.copy(port = XrayConfig.XRAY_SOCKS_PORT)
                val directRules = OlcrtcDirectRules.forRouting(routing.rules)
                IosPacketTunnelStartRequest(
                    coreConfig = null,
                    olcrtc = location.startRequest(
                        locationsRepository.getDeviceIdentity(),
                        settings,
                        directRules,
                        entry.subscriptionUrl,
                        OlcrtcDtls.profile(routingSettings.olcrtcChromeDtls)
                    ),
                )
            }
            is IosStart.Core -> {
                // What the core does other than the link says (a Reality hello
                // it has no form of, swapped for Chrome's; a server's name the
                // tunnel resolves), told in the same log a refusal goes to.
                start.notes.forEach { addLog("Rust core: $it") }
                // Demanded by the port the extension asks the line by: it
                // reaches it on loopback, and so could any other app on the
                // phone (see SocksLogin). The extension reads the pair back
                // from core.json, as it reads the port. The settings always
                // hold a generated pair.
                val socksLogin = _socksProxySettings.value.let { SocksLogin.of(it.username, it.password) }
                // A server named by a hostname: core.json is written for the
                // placeholder and names the server at its head, and the
                // extension resolves the name outside the tunnel and writes
                // the address in before the core starts (IosCore.handOver,
                // HostPin.swift). Not here: this process's own questions go
                // through a tunnel that is up, and under the kill switch iOS
                // restarts the tunnel from the same file with no app at all.
                // The sets the list names, where the extension's core reads them.
                val handed = routing.rules.withSetsHanded { key -> providerSets.handToCore(key) }
                if (handed.setsLeftOut) addLog(HandedRouting.LEFT_OUT)
                val blockedOnly = routingSettings.mode == RoutingMode.BlockedOnly
                val lineLogin = SocksLogin(generateCredential(USERNAME_LENGTH), generateCredential(PASSWORD_LENGTH))
                val spareLines = IosSpareLines.of(entry, start, bundle, ask = lineLogin)
                IosPacketTunnelStartRequest(
                    coreConfig = IosCore.handOver(
                        start,
                        XrayConfig.buildIosCore(
                            start.spec,
                            login = requireNotNull(socksLogin) { "No login for the core's SOCKS port" },
                            routing = handed.routing,
                            geodata = routing.geodata(),
                            verboseLogs = verboseLogs,
                            refilterDat = blockedOnly && IosProviderSets.handRefilter(),
                            lineLogin = lineLogin.takeIf { spareLines != null },
                        ),
                    ),
                    olcrtc = null,
                    spareLines = spareLines,
                )
            }
            is IosStart.Refused -> null
        }
    }

    /**
     * Turns the extension's callback back into a suspending call.
     *
     * Nothing blocks while the tunnel settles, which is the whole point: the
     * shape this replaces held a thread on a semaphore for those seconds. The
     * resume is guarded because a second one is a crash, and the caller of this
     * callback is Swift.
     */
    private suspend fun startTunnel(request: IosPacketTunnelStartRequest): IosBridgeResult =
        suspendCancellableCoroutine { continuation ->
            packetTunnelBridge.start(
                request,
                object : IosBridgeCallback {
                    override fun onResult(result: IosBridgeResult) {
                        if (continuation.isActive) continuation.resume(result)
                    }
                }
            )
        }

    private suspend fun runCheck(
        locationConfig: LocationConfig,
        block: (IosOlcRtcCheckRequest) -> org.olcbox.app.ios.IosLongResult
    ): Long? = withContext(Dispatchers.Default) {
        val config = locationConfig.normalized()
        if (!config.isComplete()) return@withContext null
        // A room on a carrier the Rust client refuses is not dialled to be
        // measured either: the answer is the refusal, which a start shows.
        if (OlcSession.refusal(config) != null) return@withContext null
        // Nor a line of the external module: the module runs only in the
        // tunnel extension, and the app's own client does not carry it.
        if (OlcSession.external(config)) return@withContext null
        val request = IosOlcRtcCheckRequest(
            carrierName = config.bypassProvider,
            transportName = config.transport,
            roomId = config.id,
            clientId = locationsRepository.getDeviceIdentity(),
            keyHex = config.key,
            serverKey = config.serverKey,
            timeoutMillis = CHECK_TIMEOUT_MS,
            pingUrl = HTTP_PING_URL,
            vp8Fps = config.vp8Fps,
            vp8BatchSize = config.vp8Batch,
            dtlsProfile = OlcrtcDtls.profile(locationsRepository.getRoutingSettings().olcrtcChromeDtls)
        )
        val result = block(request)
        if (result.success && result.valueMillis >= 0L) result.valueMillis else null
    }

    /**
     * The current room list of the location the tunnel was built from, to the
     * extension. Only that location, matched by carrier and key: a list that
     * changed because the user picked another location is a restart, not an
     * update. The key alone is not enough - one origin's Telemost, WB Stream
     * and SaluteJazz lines share it, and picking a sibling carrier while
     * connected changes the selection before the restart stops this tunnel.
     */
    private suspend fun pushRoomsToRunningTunnel() {
        if (_status.value !is VpnStatus.Connected) return
        val running = activeConfig ?: return
        if (running.kind != LocationKind.Olcrtc) return
        val current = locationsRepository.getActiveLocation()?.location?.normalized() ?: return
        // Both normalized, so the providers compare as canonical names.
        if (current.kind != LocationKind.Olcrtc ||
            current.key != running.key ||
            current.bypassProvider != running.bypassProvider
        ) {
            return
        }
        if (current.failoverRooms() == running.failoverRooms() && current.serverKey == running.serverKey) return
        packetTunnelBridge.updateOlcRtcRooms(
            IosOlcRtcRoomsUpdate(
                carrierName = current.bypassProvider,
                primaryRoom = current.id,
                failoverRooms = current.failoverRoomIds,
                serverKeys = OlcrtcRoomList.Parsed.pinned(current.id, current.failoverRoomIds, current.serverKey).serverKeys
            )
        )
        activeConfig = current
        // Digests, not ids and not a bare count: a handover only works when the
        // standby the server advertised is in here, and this log is the one the
        // user exports - a room id is the address of a meeting.
        addLog(
            "olcRTC room list handed to the tunnel (${current.failoverRooms().size} rooms: " +
                current.failoverRooms().joinToString { roomDigest(it) } + ")"
        )
    }

    /**
     * The first eight hex digits of a room id's SHA-256: enough to see a
     * standby appear and to match what the extension logs, never the room
     * itself. The same digest as RoomDigest in the extension.
     */
    private fun roomDigest(room: String): String =
        PlatformCrypto.sha256(room.encodeToByteArray())
            .take(4)
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /**
     * Whether a tunnel over UDP that the system has brought up is carrying
     * anything, and what to do when it is not.
     *
     * A carrier that kills QUIC leaves everything looking right: NEVPN says
     * connected, the extension is alive, and its UDP sessions wait for packets
     * that never come (#27). The probe is the honest question — do a few
     * hundred bytes reach either of two well-known endpoints — and on iOS it
     * needs no proxy, because our own request already rides the system tunnel.
     *
     * Two failures is the verdict: one endpoint can be slow or blocked without
     * the tunnel being dead.
     *
     * ai-generated: the whole function.
     */
    private suspend fun checkUdpCarries(connected: LocationConfig, requestedGeneration: Long) {
        val byRules = locationsRepository.groupsLaunch(locationsRepository.getBundle()) != null
        if (!UdpBlockedFailover.asks(connected, byRules)) return
        val kind = connected.transportKind().label()
        val started = timeSource.markNow()
        repeat(UDP_PROBE_ATTEMPTS) {
            if (requestedGeneration != generation || !desiredConnected) return
            if (TunnelVerifier.verifySystemTunnel(timeoutMs = UDP_PROBE_TIMEOUT_MS) != null) return
        }
        if (requestedGeneration != generation || !desiredConnected || !udpFailoverArmed) return

        val silence = started.elapsedNow().inWholeSeconds
        // The entry this tunnel was built from, not merely whatever is active
        // now: a selection that moved without a restart would otherwise have
        // us look for an alternative to a location that is not carrying this.
        val failed = locationsRepository.getActiveLocation()
            ?.takeIf { it.location.normalized() == connected }
        val alternative = failed?.let {
            UdpBlockedFailover.tcpAlternative(it, locationsRepository.getAllLocations())
        }
        if (failed == null || alternative == null) {
            addLog("$kind carried nothing for ${silence}s (udp likely blocked); no line over TCP to this country in the list")
            return
        }
        // Spent before the switch, so a second verdict in this session cannot
        // move the user again. The restart goes through startVpn(), which arms
        // it afresh for whatever the user connects to next; the transport it
        // lands on now rides TCP, so this check does not run for it.
        udpFailoverArmed = false
        val transport = alternative.location.transportKind().label()
        addLog("$kind carried nothing for ${silence}s (udp likely blocked); switching to $transport")
        _notices.emit(getString(Res.string.udp_blocked_switched, kind, transport))
        locationsRepository.setActiveLocationId(alternative.storageId)
        startVpn()
    }

    private fun stopOlcRtc(): IosBridgeResult {
        return runCatching {
            olcRtcBridge.stop()
            IosBridgeResult(success = true, message = null)
        }.getOrElse {
            IosBridgeResult(success = false, message = it.message)
        }
    }

    /**
     * Parses olcRTC log lines to detect transport health. The native layer never
     * performs an ICE restart, so a dropped connection stays dead until we rebuild
     * it. We treat "connected/listening" markers as healthy and "failed/closed/
     * broken pipe" markers as a lost transport that must be reconnected.
     */
    private fun handleRtcLine(line: String) {
        if (!desiredConnected) return
        val lower = line.lowercase()

        if (lower.contains("socks5 server listening") ||
            lower.contains("ice connection state changed: connected") ||
            lower.contains("peer connection state changed: connected")
        ) {
            reconnectAttempt = 0
            lastReadyMark = timeSource.markNow()
            return
        }

        val transportLost = lower.contains("ice connection state changed: failed") ||
            lower.contains("peer connection state changed: failed") ||
            lower.contains("ice connection state changed: closed") ||
            lower.contains("peer connection state changed: closed") ||
            lower.contains("read/write on closed pipe") ||
            lower.contains("use of closed network connection")

        if (transportLost) {
            // Ignore teardown noise that immediately follows a fresh (re)connect.
            val recentlyReady = lastReadyMark
                ?.elapsedNow()
                ?.inWholeMilliseconds
                ?.let { it < POST_CONNECT_GRACE_MS }
                ?: false
            if (recentlyReady) return
            scheduleReconnect("RTC transport lost", tunnelWentDown = false)
        }
    }

    /**
     * Adopts a tunnel that is already running.
     *
     * The extension is a separate process with a life of its own. iOS suspends
     * and then terminates a backgrounded app routinely, while the tunnel keeps
     * carrying traffic — so the next launch starts from `Disconnected` with a
     * VPN plainly working on the device. Nothing here ever asked the system
     * otherwise, and the app showed "relay idle" over a live tunnel until the
     * user tapped START, which then restarted a tunnel that was fine.
     *
     * This runs whether or not the app believes it is connected, because the
     * case it exists for is precisely the one where it believes nothing.
     */
    private fun startSystemStateSync() {
        systemSyncJob?.cancel()
        systemSyncJob = scope.launch {
            while (isActive) {
                adoptRunningTunnelIfAny()
                delay(SYSTEM_SYNC_INTERVAL_MS)
            }
        }
    }

    /**
     * Reads the tunnel interface's counters, there and then. Cheap: a
     * `getifaddrs` walk.
     *
     * It used to be read on the tick of the state sync above, every three
     * seconds, into a value the screen then looked at every second: one bar in
     * three held three seconds of traffic and the two beside it nothing.
     *
     * The bridge answers zero for both when it did not find the interface, as
     * it does for a tunnel that has carried nothing. Neither is a reading worth
     * having, and the first must not be taken for one: a count that drops to
     * zero and comes back reads as a counter that started again.
     */
    override suspend fun readTraffic(): TrafficCounters? {
        if (!packetTunnelBridge.isRunning()) return null
        val bytesIn = packetTunnelBridge.tunnelBytesIn()
        val bytesOut = packetTunnelBridge.tunnelBytesOut()
        if (bytesIn == 0L && bytesOut == 0L) return null
        return TrafficCounters(bytesIn = bytesIn, bytesOut = bytesOut)
    }

    private suspend fun adoptRunningTunnelIfAny() {
        if (!canAdopt()) return
        // Under the same lock as start and stop, so a tick that coincides with a
        // tap cannot interleave with it. Re-checked inside, because the tap may
        // have been what was holding the lock.
        mutex.withLock {
            if (!canAdopt()) return@withLock

            desiredConnected = true
            reconnectAttempt = 0
            lastReadyMark = timeSource.markNow()
            // Started from outside: what it carries is what the last start of
            // the app's was for, whatever has been selected since.
            adoptedServerId(
                startedId = NSUserDefaults.standardUserDefaults.stringForKey(KEY_STARTED_SERVER),
                selectedId = locationsRepository.getActiveLocation()?.storageId,
                knownIds = locationsRepository.getAllLocations().mapTo(mutableSetOf()) { it.storageId }
            )?.let { locationsRepository.setActiveLocationId(it) }
            followSessionMove()
            activeConfig = locationsRepository.getActiveLocation()?.location?.normalized()
            setStatus(VpnStatus.Connected)
            addLog("Adopted a packet tunnel that was already running")
            startWatchdog()
            val asked = generation
            scope.launch { if (findGroupsControl(asked)) found.trySend(Unit) }
        }
    }

    private fun canAdopt(): Boolean {
        // While the user wants a connection, the watchdog owns the state.
        if (desiredConnected) return false
        if (_status.value !is VpnStatus.Disconnected) return false
        // A stop takes a moment to reach the extension, and the system reports
        // the tunnel as up throughout it. Adopting in that window would undo the
        // tap that asked for the stop.
        val stoppedRecently = lastStopMark
            ?.elapsedNow()
            ?.inWholeMilliseconds
            ?.let { it < ADOPT_AFTER_STOP_GRACE_MS }
            ?: false
        if (stoppedRecently) return false
        return packetTunnelBridge.isRunning()
    }

    /**
     * Periodically verifies the tunnel is still up while the user wants to stay
     * connected, catching silent deaths that produce no log marker.
     */
    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive && desiredConnected) {
                delay(WATCHDOG_INTERVAL_MS)
                if (!desiredConnected) break
                followSessionMove()
                if (standDownIfStoppedByControl()) break
                val stalled = _status.value is VpnStatus.Connected &&
                    reconnectJob?.isActive != true &&
                    !packetTunnelBridge.isRunning()
                if (stalled) {
                    addLog("Watchdog: the packet tunnel is down")
                    scheduleReconnect("transport stopped", tunnelWentDown = true)
                }
            }
        }
    }

    /**
     * [tunnelWentDown] is the watchdog's reason: the tunnel is not there. A
     * reconnect asked for that has nothing to do once the tunnel is up again,
     * so it looks before it stops anything. The other reason, a transport lost
     * under a tunnel that is up, has a running tunnel to replace.
     */
    private fun scheduleReconnect(reason: String, tunnelWentDown: Boolean) {
        if (!desiredConnected) return
        if (reconnectJob?.isActive == true) return
        val status = _status.value
        if (status !is VpnStatus.Connected && status !is VpnStatus.Reconnecting) return

        reconnectJob = scope.launch {
            setStatus(VpnStatus.Reconnecting)
            addLog("Auto-reconnect requested ($reason)")

            // Keep retrying until we reconnect or the user turns the connection
            // off. A single failed attempt (e.g. no network yet) must not give
            // up — that is what left the transport dead before.
            //
            // How many attempts in a row have left alone whatever was on its
            // way up, and seen it not arrive.
            var leftAlone = 0
            while (desiredConnected && isActive) {
                if (tunnelWentDown && packetTunnelBridge.restartsByItself()) {
                    // iOS is bringing it back as well, before this loop's first
                    // attempt and between its attempts, and the wait for it is
                    // what paces the loop.
                    if (systemBringsTunnelBack()) return@launch
                } else {
                    // Nobody else is bringing it back, so the loop paces itself.
                    val delayMs = nextReconnectDelay()
                    addLog("Reconnecting in ${delayMs / 1000}s")
                    awakeDelay(delayMs)
                    if (!desiredConnected) return@launch
                    // Looked at only here, after the wait. An attempt that
                    // failed has a stop on its way behind it, and a tunnel that
                    // came up a moment late under that stop is not one to take.
                    if (tunnelWentDown && adoptIfUp("The packet tunnel is up again; nothing to restart")) {
                        return@launch
                    }
                }

                // Turned off in Control Centre while this was waiting.
                if (standDownIfStoppedByControl()) return@launch

                val requestedGeneration = ++generation
                // No stop of the app's own first, as in startVpn. And when the
                // reason is a tunnel that went down, the bridge starts one
                // only if there is still none: this request takes a moment to
                // put together, the tunnel may be back by then, and under the
                // kill switch iOS is at the same attempt. Not without end,
                // though: an attempt that hangs is "on its way" for ever, and
                // only a replacement gets a session out from behind it.
                val onlyIfDown = tunnelWentDown && leftAlone < ATTEMPTS_LEFT_ALONE
                val reconnected = mutex.withLock {
                    if (requestedGeneration != generation || !desiredConnected) return@withLock false
                    startActiveLocation(requestedGeneration, isRestart = true, onlyIfDown = onlyIfDown)
                    _status.value is VpnStatus.Connected
                }

                if (reconnected || !desiredConnected) return@launch
                leftAlone = if (onlyIfDown) leftAlone + 1 else 0
                // startActiveLocation reports failure via Error status; keep the
                // user-facing state as Reconnecting so the retry loop stays coherent.
                if (_status.value !is VpnStatus.Reconnecting) setStatus(VpnStatus.Reconnecting)
            }
        }
    }

    /**
     * With the kill switch on, a tunnel that went down has two owners: iOS,
     * which brings it back by itself (the on-demand rule the kill switch
     * writes into the VPN profile) and holds traffic until it is back, and
     * this app's own reconnect, which used to begin by stopping whatever
     * tunnel there was. Left to race, the reconnect stopped the tunnel iOS had just
     * brought up, 0.66 s after it came up on the phone this was found on, and
     * started another. So when iOS is going to act it goes first: this waits
     * for the tunnel it is bringing back and takes it as the session's. The
     * app's own restart is what follows only when the system has not managed.
     *
     * Whether iOS is going to act is asked of the profile
     * ([IosPacketTunnelBridge.restartsByItself]), not of the app's setting.
     *
     * The wait is counted in polls and not by the clock. iOS suspends the app
     * in the background, and a wait measured by the clock is over the moment
     * the app wakes, before it has looked at anything.
     *
     * True when nothing is left for the app's own restart to do.
     */
    private suspend fun systemBringsTunnelBack(): Boolean {
        // Up again already, between the watchdog's look and this one.
        if (adoptIfUp("The packet tunnel is up again; nothing to restart")) return true
        if (!packetTunnelBridge.restartsByItself()) return false

        addLog("iOS brings the tunnel back by itself (on-demand is on in the VPN profile); waiting for it")
        // Looked at after every wait, the last one too: what ends this is the
        // tunnel being up, and the count only says when to stop asking.
        //
        // The count is not cut short after a long suspension, though iOS has
        // then had more than its time. From here it cannot be told whether
        // iOS has given up or is at it this very moment, its attempt frozen
        // with the phone and now running again; cutting in on that one would
        // stop a tunnel on its way up and lower the switch for a restart
        // nobody needed. Someone looking at the screen meanwhile can press
        // Cancel or choose a server, and both act at once.
        repeat(SYSTEM_RESTART_POLLS) {
            awakeDelay(SYSTEM_RESTART_POLL_MS)
            if (!desiredConnected) return true
            if (adoptIfUp("iOS brought the packet tunnel back")) return true
        }
        addLog("iOS has not brought the tunnel back; restarting it from the app")
        return false
    }

    /**
     * Waits [ms] of the app being awake.
     *
     * What `isRunning` answers is what the main thread last heard from the
     * system, and at the moment the app wakes from a suspension it has not
     * heard yet: a wait the app was suspended in ends the instant it wakes,
     * however long ago it was due. So such a wait is followed by a short one,
     * until one passes undisturbed, and the look that comes after this is at
     * something current. The wall clock, because the other one stops while
     * the phone sleeps.
     */
    private suspend fun awakeDelay(ms: Long) {
        var asked = ms
        while (true) {
            val before = kotlin.time.Clock.System.now()
            delay(asked)
            val took = (kotlin.time.Clock.System.now() - before).inWholeMilliseconds
            if (took < asked + SUSPENDED_OVERRUN_MS) return
            asked = SETTLE_MS
        }
    }

    /**
     * Takes a tunnel that is up as this session's, and says whether there was
     * one. Under the lock, like every other step to Connected, and with a
     * second look inside it: a Disconnect pressed while this was looking has
     * its turn before or after, never across it. Without the lock the status
     * could be written after that Disconnect's, and the screen said Connected
     * over a tunnel the app had just stopped.
     */
    private suspend fun adoptIfUp(how: String): Boolean {
        if (!packetTunnelBridge.isRunning()) return false
        return mutex.withLock {
            if (!desiredConnected || !packetTunnelBridge.isRunning()) return@withLock false
            reconnectAttempt = 0
            lastReadyMark = timeSource.markNow()
            setStatus(VpnStatus.Connected)
            addLog(how)
            restoreGroupsControl()
            // What a start of the app's own does when it succeeds. A session
            // can get here without one: its start was reported failed, the
            // kill switch was left up, and iOS then brought the tunnel up. It
            // has no watchdog yet, and a tunnel over UDP was never asked
            // whether it carries anything.
            startWatchdog()
            // The generation as it is now, not as it will be when the check
            // gets to run: a restart in between is what it has to notice.
            val takenAt = generation
            activeConfig
                ?.takeIf { udpFailoverArmed && UdpBlockedFailover.needsUdp(it) }
                ?.let { taken -> scope.launch { checkUdpCarries(taken, takenAt) } }
            true
        }
    }

    /**
     * A tunnel turned off with the switch in Control Centre was turned off by
     * the person: the session is over, and nothing brings it back.
     */
    private suspend fun standDownIfStoppedByControl(): Boolean {
        if (packetTunnelBridge.isRunning() || !packetTunnelBridge.stoppedByControl()) return false
        return mutex.withLock {
            val status = _status.value
            if (status !is VpnStatus.Connected && status !is VpnStatus.Reconnecting) return@withLock false
            if (!desiredConnected || packetTunnelBridge.isRunning()) return@withLock false
            desiredConnected = false
            udpFailoverArmed = false
            activeConfig = null
            setStatus(VpnStatus.Disconnected)
            addLog("Turned off in Control Centre")
            true
        }
    }

    private fun rememberStartedServer(storageId: String) {
        NSUserDefaults.standardUserDefaults.setObject(storageId, KEY_STARTED_SERVER)
    }

    private fun nextReconnectDelay(): Long {
        val multiplier = 1L shl reconnectAttempt.coerceAtMost(MAX_RECONNECT_BACKOFF_POWER)
        reconnectAttempt++
        return (RECONNECT_BASE_DELAY_MS * multiplier).coerceAtMost(RECONNECT_MAX_DELAY_MS)
    }

    private fun setStatus(status: VpnStatus) {
        // The app's sockets traverse the packet tunnel on iOS. Rebuild the
        // HTTP pool after a migration so an old connection cannot mask failure.
        if (status is VpnStatus.Connected && channelProbe == null) {
            channelProbe = org.olcbox.app.net.ChannelLatency.Session(null)
        } else if (status !is VpnStatus.Connected) {
            channelProbe?.close()
            channelProbe = null
        }
        if (status !is VpnStatus.Connected && status !is VpnStatus.Reconnecting) _groupsControl.value = null
        _status.value = status
        _isConnected.value = status is VpnStatus.Connected
        _connectedSince.value = when (status) {
            // The system's own establishment date first: after the app has been
            // killed and relaunched over a live tunnel, a clock started when
            // *this process* noticed would read minutes for a session hours old.
            // Only the first Connected of a session stamps it — a reconnect
            // passes through Reconnecting and back, and must not restart it.
            VpnStatus.Connected ->
                packetTunnelBridge.connectedSinceEpochMs().takeIf { it > 0L }
                    ?: _connectedSince.value
                    ?: nowMillis()

            VpnStatus.Reconnecting -> _connectedSince.value
            else -> null
        }
    }

    internal fun addLog(message: String) {
        // After handleRtcLine, never before it: that matcher reads the raw text.
        _logs.value =
            (_logs.value + LogScrubber.default.scrub(message)).takeLast(MAX_LOG_LINES)
    }

    private fun LocationConfig.startRequest(
        deviceId: String,
        settings: ApplicationSocksProxySettings,
        directRules: String = OlcrtcDirectRules.NONE,
        subscriptionUrl: String? = null,
        dtlsProfile: String = OlcrtcDtls.OFF
    ): IosOlcRtcStartRequest {
        val config = normalized()
        return IosOlcRtcStartRequest(
            carrierName = config.bypassProvider,
            transportName = config.transport,
            roomId = config.id,
            clientId = deviceId,
            keyHex = config.key,
            serverKey = config.serverKey,
            socksPort = settings.port,
            socksUser = settings.username,
            socksPass = settings.password,
            vp8Fps = config.vp8Fps,
            vp8BatchSize = config.vp8Batch,
            directRules = directRules,
            failoverRooms = config.failoverRoomIds,
            subscriptionUrl = subscriptionUrl?.trim()?.takeIf { it.isNotEmpty() },
            listKey = CryptCodec.listKeyFor(subscriptionUrl),
            dtlsProfile = dtlsProfile,
            externalModule = OlcSession.external(config)
        )
    }

    private fun loadSocksProxySettings(): ApplicationSocksProxySettings {
        val defaults = NSUserDefaults.standardUserDefaults
        val port = sanitizePort(defaults.integerForKey(KEY_SOCKS_PORT).toInt())
        val username = defaults.stringForKey(KEY_SOCKS_USERNAME)
            ?.takeIf { it.isNotBlank() }
            ?: generateCredential(USERNAME_LENGTH)
        val password = defaults.stringForKey(KEY_SOCKS_PASSWORD)
            ?.takeIf { it.isNotBlank() }
            ?: generateCredential(PASSWORD_LENGTH)
        return ApplicationSocksProxySettings(
            port = port,
            username = username,
            password = password
        ).also { saveSocksProxySettings(it) }
    }

    private fun saveSocksProxySettings(settings: ApplicationSocksProxySettings) {
        val defaults = NSUserDefaults.standardUserDefaults
        defaults.setInteger(settings.port.toLong(), KEY_SOCKS_PORT)
        defaults.setObject(settings.username, KEY_SOCKS_USERNAME)
        defaults.setObject(settings.password, KEY_SOCKS_PASSWORD)
    }

    private fun sanitizePort(port: Int): Int {
        return if (ApplicationSocksProxySettings.isValidPort(port)) {
            port
        } else {
            ApplicationSocksProxySettings.DEFAULT_PORT
        }
    }

    private fun generateCredential(length: Int): String {
        val boundedLength = min(max(length, 1), MAX_CREDENTIAL_LENGTH)
        return buildString(boundedLength) {
            repeat(boundedLength) {
                append(CREDENTIAL_ALPHABET[Random.nextInt(CREDENTIAL_ALPHABET.length)])
            }
        }
    }

    private companion object {
        const val KEY_SOCKS_PORT = "ios_socks_port"
        const val KEY_STARTED_SERVER = "ios_started_server"
        /** Where a build before kept the record, with the list's address in it: removed. */
        const val KEY_GROUPS_SESSION = "ios_groups_session"
        const val EXTENSION_ANSWER_MS = 10L * 60 * 1000
        const val KEY_SOCKS_USERNAME = "ios_socks_username"
        const val KEY_SOCKS_PASSWORD = "ios_socks_password"
        const val USERNAME_LENGTH = 12
        const val PASSWORD_LENGTH = 24
        const val MAX_CREDENTIAL_LENGTH = 64
        const val MAX_LOG_LINES = 500
        // Twenty, not eight: joining an olcRTC room and timing a request through
        // it is the same negotiation the tunnel makes, and eight seconds was
        // measured to be short for it. At eight this probe could not succeed,
        // and every olcRTC row it touched was drawn Offline.
        const val CHECK_TIMEOUT_MS = 20_000L
        const val PROBE_GRACE_MS = 1_000L

        // Mirrors IcmpProbe.Failure on the Swift side, as EchoAsk.SILENT does.
        const val ICMP_UNRESOLVED = -2L
        const val ICMP_SOCKET_REFUSED = -3L
        const val ICMP_SEND_FAILED = -4L
        const val HTTP_PING_URL = "https://www.google.com/generate_204"
        const val WATCHDOG_INTERVAL_MS = 10_000L
        const val SYSTEM_SYNC_INTERVAL_MS = 3_000L
        const val ADOPT_AFTER_STOP_GRACE_MS = 10_000L
        const val RECONNECT_BASE_DELAY_MS = 2_000L
        /**
         * How long the system is given to bring a tunnel back under the kill
         * switch: 45 s of the app being awake, what a start of the app's own
         * is given (`waitUntilUp` on the Swift side). A room usually opens in
         * about eight seconds, but reaching it may take twenty, and giving up
         * first stops a tunnel that was seconds from coming up.
         */
        const val SYSTEM_RESTART_POLLS = 90
        const val SYSTEM_RESTART_POLL_MS = 500L
        /**
         * How many of the reconnect's attempts in a row may leave alone a
         * tunnel that is on its way up. The next one replaces it.
         */
        const val ATTEMPTS_LEFT_ALONE = 2
        /** A wait that ran this much over was not waited: the app was suspended in it. */
        const val SUSPENDED_OVERRUN_MS = 2_000L
        /** After such a wait, what the main thread is given to hear from the system. */
        const val SETTLE_MS = 1_000L
        const val RECONNECT_MAX_DELAY_MS = 30_000L
        const val MAX_RECONNECT_BACKOFF_POWER = 3
        const val POST_CONNECT_GRACE_MS = 4_000L
        const val CREDENTIAL_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
    }
}

/** How many times a Hysteria2 tunnel is asked to carry something before it is called dead. */
private const val UDP_PROBE_ATTEMPTS = 2

/** The budget for one of those attempts. Two of them is the whole verdict. */
private const val UDP_PROBE_TIMEOUT_MS = 8_000L
