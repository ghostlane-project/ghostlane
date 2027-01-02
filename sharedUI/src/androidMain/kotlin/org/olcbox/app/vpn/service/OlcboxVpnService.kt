package org.olcbox.app.vpn.service


import org.olcbox.app.net.toRules
import org.olcbox.app.data.model.RoutingSettings
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.session_moved_to
import org.jetbrains.compose.resources.getString as resourceString
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import org.olcbox.app.data.TUN2SOCKS_CONFIG_FILE_NAME
import org.olcbox.app.data.datasource.AndroidLocations
import org.olcbox.app.data.datasource.LocationsDataSourceImpl
import org.olcbox.app.data.datasource.createProxyHttpClient
import org.olcbox.app.data.identity.PersistentDeviceIdentityProvider
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.providerRoutingLogLine
import org.olcbox.app.data.model.shownName
import org.olcbox.app.data.model.tunnelRouting
import org.olcbox.app.net.UpstreamDns
import org.olcbox.app.data.repository.LocationsRepository
import org.olcbox.app.data.sets.AndroidProviderSets
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SessionFailover
import org.olcbox.app.net.XrayConfig
import org.olcbox.app.net.SilentLine
import org.olcbox.app.net.SmartConnect
import org.olcbox.app.net.core.GroupsCore
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.GroupsSession
import org.olcbox.app.net.core.SessionGroupsControl
import org.olcbox.app.net.core.groupsLaunch
import org.olcbox.app.net.core.keep
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.TransportGroup
import org.olcbox.app.net.TransportProbe
import org.olcbox.app.net.TunnelExit
import org.olcbox.app.net.TunnelVerifier
import org.olcbox.app.net.WhitelistCheck
import org.olcbox.app.sharedui.R
import org.olcbox.app.vpn.AndroidConnectionMode
import org.olcbox.app.vpn.AndroidSocksProxySettings
import org.olcbox.app.vpn.AndroidSplitTunnelMode
import org.olcbox.app.vpn.BridgeTarget
import org.olcbox.app.vpn.ExpiryNotifier
import org.olcbox.app.vpn.CoreHandover
import org.olcbox.app.vpn.CoreTunnel
import org.olcbox.app.vpn.FlowOwner
import org.olcbox.app.vpn.FlowQuestion
import org.olcbox.app.vpn.HevTunnelConfig
import org.olcbox.app.vpn.NativeTunnelRun
import org.olcbox.app.vpn.SessionPort
import org.olcbox.app.vpn.SystemVpnMode
import org.olcbox.app.vpn.TunSpec
import org.olcbox.app.vpn.TunnelBridge
import org.olcbox.app.vpn.TunnelSession
import org.olcbox.app.vpn.TrafficCounters
import org.olcbox.app.vpn.UpstreamCandidate
import org.olcbox.app.vpn.UpstreamNetworkSelector
import org.olcbox.app.vpn.UpstreamSettling
import org.olcbox.app.vpn.UpstreamTransport
import org.olcbox.app.vpn.OlcrtcFailure
import org.olcbox.app.vpn.VpnStatus
import org.olcbox.app.vpn.TunnelHold
import org.olcbox.app.vpn.service.engine.EngineHost
import org.olcbox.app.vpn.service.engine.RustEngineSession
import org.olcbox.app.vpn.data.KEY_ANDROID_CONNECTION_MODE
import org.olcbox.app.vpn.data.KEY_ANDROID_SPLIT_TUNNEL_BYPASS_APPS
import org.olcbox.app.vpn.data.KEY_ANDROID_SPLIT_TUNNEL_MODE
import org.olcbox.app.vpn.data.KEY_ANDROID_SPLIT_TUNNEL_PROXY_APPS
import org.olcbox.app.vpn.data.KEY_ANDROID_SOCKS_HOST
import org.olcbox.app.vpn.data.KEY_ANDROID_SOCKS_PASSWORD
import org.olcbox.app.vpn.data.KEY_ANDROID_SOCKS_PORT
import org.olcbox.app.vpn.data.KEY_ANDROID_SOCKS_USERNAME
import org.olcbox.app.vpn.data.vpnPrefDataStore
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.coroutines.coroutineContext
import org.olcbox.app.log.LogScrubber

class OlcboxVpnService : VpnService() {

    private external fun startTun2socksNative(configPath: String, fd: Int, gateRun: Long): Int
    private external fun takeFlowQuestionNative(gateRun: Long): ByteArray?
    private external fun answerFlowQuestionNative(ticket: Int, carried: Boolean)
    private external fun stopTun2socksNative()
    private external fun getTun2socksStatsNative(): LongArray

    private val job = SupervisorJob()
    private val scope = CoroutineScope(Dispatchers.Default + job)
    private val tunnelMutex = Mutex()
    // The app's repository, not one of the service's own: one lock, so one
    // writer of the stored bundle at a time (see AndroidLocations).
    private val repository: LocationsRepository by lazy { AndroidLocations.repository(applicationContext) }
    private val locationsStore by lazy { LocationsDataSourceImpl(applicationContext) }
    private val providerSets by lazy { AndroidProviderSets.keeper(applicationContext) }
    private val deviceIdentityProvider by lazy { PersistentDeviceIdentityProvider(locationsStore) }

    private var startupJob: Job? = null
    private var watchdogJob: Job? = null
    private var cleanupJob: Job? = null
    private var networkLossJob: Job? = null
    private var recoveryJob: Job? = null
    private var reconnectAttempt = 0
    private var generation = 0L
    private var recoveryRequestedForGeneration = 0L
    private var watchdogTunStats: TunnelStats? = null
    private var watchdogStalledSamples = 0
    private var lastWakeLockRefreshAtMs = 0L
    @Volatile
    private var lastExpiryCheckAtMs = 0L
    @Volatile
    private var lastRtcConnectedAtMs = 0L
    @Volatile
    private var lastRtcFailureAtMs = 0L
    @Volatile
    private var rtcFailureCount = 0

    private var vpnInterface: ParcelFileDescriptor? = null

    /** The name of the server this session connects, as its list calls it. */
    @Volatile
    private var serverName = ""
    private var lastStartId = 0

    /** True once a failed connect has taken the service down, see [endFailedSession]. */
    private var endedOnFailure = false

    /**
     * The thread of the native tunnel run in progress, null when there is
     * none. It is the process's and not this instance's: hev and its lwIP are
     * one per process, and a run can outlive the service that started it. See
     * [NativeTunnelRun].
     */
    private val tun2socksThread: Thread?
        get() = tun2socksRun.inProgress()
    @Volatile
    private var tun2socksStarted = false
    // Atomic, not volatile: stop is asked for from the main thread, the startup
    // job and the cleanup job, and hev's stop must be called once per run. A
    // second call after hev has gone waits for the next hev to start, and then
    // stops that one.
    private val tun2socksStopRequested = AtomicBoolean(false)

    /**
     * Whether this service has a native run of its own still to stop: one it
     * started and has not told to stop. What a stop has left to take down is
     * asked here and not of [tun2socksThread]. That is the process's run: it
     * can be one this service told to stop and gave up waiting for, to which
     * a second stop has nothing more to say, or one the next service started,
     * which is not this one's to take down.
     */
    private val tun2socksToStop: Boolean
        get() = tun2socksStarted && !tun2socksStopRequested.get()

    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var connectivityManager: ConnectivityManager
    private var currentNetwork: Network? = null
    private var currentNetworkTransport: UpstreamTransport? = null
    private var isCallbackRegistered = false
    private var connectionMode = AndroidConnectionMode.Tun
    private var socksListenHost = AndroidSocksProxySettings.DEFAULT_HOST
    private var socksListenPort = AndroidSocksProxySettings.DEFAULT_PORT
    private var socksUsername = ""
    private var socksPassword = ""
    private var splitTunnelMode = AndroidSplitTunnelMode.AllApps
    private var splitTunnelProxyApps = emptySet<String>()
    private var splitTunnelBypassApps = emptySet<String>()
    private var socksProxy: AuthenticatedSocksProxy? = null

    // `activeCorePort` is the SOCKS port the hev bridge targets when a core is
    // active (null = olcrtc default), and `activeCoreLogin` the login that port
    // demands (null = none, proxy mode). The engines themselves live behind
    // EngineSession; this is what a session is given of the service.
    private val engineHost = object : EngineHost {
        override val context: Context get() = this@OlcboxVpnService
        override val scope: CoroutineScope get() = this@OlcboxVpnService.scope
        override val generation: Long get() = this@OlcboxVpnService.generation
        override val connectionMode: AndroidConnectionMode get() = this@OlcboxVpnService.connectionMode
        override val socksListenHost: String get() = this@OlcboxVpnService.socksListenHost
        override val socksListenPort: Int get() = this@OlcboxVpnService.socksListenPort
        override val socksUsername: String get() = this@OlcboxVpnService.socksUsername
        override val socksPassword: String get() = this@OlcboxVpnService.socksPassword
        override val verboseDebugLogs: Boolean get() = this@OlcboxVpnService.verboseDebugLogs
        override val routingSettings: RoutingSettings get() = this@OlcboxVpnService.routingSettings
        override fun flowAdmission(): ((FlowQuestion) -> Boolean)? = this@OlcboxVpnService.coreFlowAdmission()
        override var activeCorePort: Int?
            get() = this@OlcboxVpnService.activeCorePort
            set(value) { this@OlcboxVpnService.activeCorePort = value }
        override var activeCoreLogin: SocksLogin?
            get() = this@OlcboxVpnService.activeCoreLogin
            set(value) { this@OlcboxVpnService.activeCoreLogin = value }
        override val sessionCorePort: SessionPort get() = this@OlcboxVpnService.sessionCorePort
        override val coreReadyTimeoutMs: Long get() = MOBILE_READY_TIMEOUT_MS
        override val socksReleaseQuickTimeoutMs: Long get() = SOCKS_RELEASE_QUICK_TIMEOUT_MS
        override val storedLocationsChanges: Flow<Long> get() = repository.changes

        override fun protect(fd: Int): Boolean = this@OlcboxVpnService.protect(fd)
        override fun addLog(msg: String) = OlcboxVpnState.addLog(msg)
        override fun handleRtcLine(line: String) = this@OlcboxVpnService.handleRtcLine(line)
        override fun resetRtcHealthState() = this@OlcboxVpnService.resetRtcHealthState()
        override fun markRtcConnected() = this@OlcboxVpnService.markRtcConnected()
        override fun setStatus(status: VpnStatus) = this@OlcboxVpnService.setStatus(status)
        override fun updateNotification(text: NotificationText) = this@OlcboxVpnService.updateNotification(text)
        override suspend fun routingFor(upstream: Network?): Routing = this@OlcboxVpnService.routingFor(upstream)
        override fun upstreamDnsList(network: Network?): String = this@OlcboxVpnService.upstreamDnsList(network)
        override fun upstreamDnsAddresses(network: Network?): List<String> =
            this@OlcboxVpnService.upstreamDnsAddresses(network)
        override fun bindProcessToNetwork(network: Network?, successLog: String?) =
            this@OlcboxVpnService.bindProcessToNetwork(network, successLog)
        override fun unbindProcessFromNetwork() = this@OlcboxVpnService.unbindProcessFromNetwork()
        override fun getNetName(network: Network): String = this@OlcboxVpnService.getNetName(network)
        override fun shouldKeepProcessBound(network: Network): Boolean =
            this@OlcboxVpnService.shouldKeepProcessBound(network)
        override fun isLocalSocksPortOpen(port: Int): Boolean = this@OlcboxVpnService.isLocalSocksPortOpen(port)
        override suspend fun waitForSocksPortOpen(port: Int, timeoutMs: Long): Boolean =
            this@OlcboxVpnService.waitForSocksPortOpen(port, timeoutMs)
        override suspend fun waitForSocksPortReleased(port: Int, timeoutMs: Long) =
            this@OlcboxVpnService.waitForSocksPortReleased(port, timeoutMs)
        override fun freeLoopbackPort(): Int = this@OlcboxVpnService.freeLoopbackPort()
        override suspend fun stopTransportAndWait() = this@OlcboxVpnService.stopMobileAndWait()
        override suspend fun deviceHwid(): String? = deviceIdentityProvider.hwid()
        override suspend fun storedBundle(): LocationBundleV4 = this@OlcboxVpnService.storedBundle()
        override suspend fun groupsLaunch(): GroupsLaunch? = this@OlcboxVpnService.groupsLaunch()
        override fun appsOf(question: FlowQuestion): List<String> = this@OlcboxVpnService.appsOf(question)
        override fun publishGroups(
            launch: GroupsLaunch?, session: GroupsSession?, core: GroupsCore?, write: (suspend (GroupsLaunch) -> GroupsSession)?
        ) {
            OlcboxVpnState.groupsControl.value = if (launch == null || session == null || core == null) {
                null
            } else {
                SessionGroupsControl(session, core, keep = { group, member -> launch.keep(repository, group, member) }, write = write)
            }
        }
        override suspend fun routingNow(upstream: Network?): Routing = this@OlcboxVpnService.routingNow(upstream)
        override fun requestTransportRecovery(reason: String, fullRestart: Boolean) =
            this@OlcboxVpnService.requestTransportRecovery(reason = reason, fullRestart = fullRestart)
    }

    /** The session's engine: ghostlane-core in this process. */
    private val engine = RustEngineSession(engineHost)
    private var activeCorePort: Int? = null
    private var activeCoreLogin: SocksLogin? = null

    /**
     * The core's port for as long as one tun interface lives, and what tun2socks
     * was last started against. A reconnect in place keeps the interface and
     * tun2socks, so the core has to come back where tun2socks already points:
     * a port drawn per start left every core line connected and carrying
     * nothing after the first move between Wi-Fi and mobile data.
     */
    private val sessionCorePort = SessionPort(::freeLoopbackPort)
    private var bridgeTarget: BridgeTarget? = null

    /**
     * What the interface that is up was established with, whether what runs
     * behind it has been verified once (from then on the interface is the
     * session's and is held), and whether Android itself asked for this VPN
     * (always-on). See [TunnelSession].
     */
    private var tunSpec: TunSpec? = null

    /** The interface the running core has, when it serves the tun itself. */
    private val coreHandover = CoreHandover()
    private var sessionVerified = false
    private var startedBySystem = false

    /** The outage of the active line, while there is one; see [SessionFailover]. */
    private var outage: SessionFailover.Outage? = null

    /** The routing choice read at the last start, so a reconnect in place keeps it. */
    private var routingSettings = RoutingSettings()

    /** What the plan of the server's list did to [routingSettings], for the log; null when the list has none. */
    private var providerRoutingLog: String? = null
    private var verboseDebugLogs = false

    private data class StartOptions(
        val connectionMode: AndroidConnectionMode,
        val socksListenHost: String,
        val socksListenPort: Int,
        val socksUsername: String,
        val socksPassword: String,
        val splitTunnelMode: AndroidSplitTunnelMode,
        val splitTunnelProxyApps: Set<String>,
        val splitTunnelBypassApps: Set<String>
    )

    private data class TunnelStats(
        val txPackets: Long,
        val txBytes: Long,
        val rxPackets: Long,
        val rxBytes: Long
    )

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            handleNetworkChange(network, "Available")
        }

        override fun onLost(network: Network) {
            addLog("Network lost")
            if (network != currentNetwork) return

            networkLossJob?.cancel()
            networkLossJob = scope.launch {
                // Mobile data that is there already takes the place of a lost Wi-Fi at once:
                // the system says nothing new of it.
                val instead = findActiveUpstreamNetwork()?.transportOrNull()
                val replaced = UpstreamSettling.replacesLostWifi(currentNetworkTransport, previousIsGone = true, instead)
                if (!replaced) delay(NETWORK_LOSS_GRACE_MS)
                if (network != currentNetwork) return@launch

                val upstream = findActiveUpstreamNetwork()
                if (upstream != null) {
                    handleNetworkChange(upstream, "Fallback")
                    return@launch
                }

                if (OlcboxVpnState.status.value is VpnStatus.Connected ||
                    OlcboxVpnState.status.value is VpnStatus.Reconnecting
                ) {
                    updateUnderlyingNetwork(null)
                    unbindProcessFromNetwork()
                    setStatus(VpnStatus.Reconnecting)
                    updateNotification(NotificationText.WaitingForNetwork)
                    addLog("Waiting for upstream network")
                }
            }
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (network == currentNetwork || caps.isUsableUpstream()) {
                handleNetworkChange(network, "Capabilities")
            }
        }

        private fun handleNetworkChange(network: Network, reason: String) {
            val caps = connectivityManager.getNetworkCapabilities(network) ?: return
            if (!caps.isUsableUpstream()) return
            networkLossJob?.cancel()

            val upstream = findActiveUpstreamNetwork() ?: return
            if (currentNetwork == upstream) {
                if (OlcboxVpnState.status.value is VpnStatus.Reconnecting &&
                    startupJob?.isActive != true
                ) {
                    addLog("Network $reason: ${getNetName(upstream)}")
                    requestTransportRecovery(
                        reason = "Network available",
                        fullRestart = false,
                        delayMs = NETWORK_STABILITY_GRACE_MS
                    )
                }
                return
            }

            val previousTransport = currentNetworkTransport
            val nextTransport = upstream.transportOrNull()
            val previousIsGone = currentNetwork?.let { connectivityManager.getNetworkCapabilities(it) } == null
            val settleMs = UpstreamSettling.waitMs(previousTransport, previousIsGone, nextTransport)
            updateUnderlyingNetwork(upstream)
            addLog("Network $reason: ${getNetName(upstream)}")

            when (OlcboxVpnState.status.value) {
                is VpnStatus.Connected -> {
                    if (isBenignWifiRefresh(previousTransport, nextTransport)) {
                        addLog("Keeping transport on refreshed Wi-Fi network")
                    } else if (engine.networkChanged(settleMs)) {
                        // The engine keeps its tun and its config and meets the new network by itself.
                    } else {
                        requestTransportRecovery(
                            reason = "Upstream network changed",
                            fullRestart = false,
                            delayMs = settleMs,
                            setReconnectingImmediately = false
                        )
                    }
                }

                is VpnStatus.Reconnecting -> {
                    if (isBenignWifiRefresh(previousTransport, nextTransport) &&
                        isActiveTransportRunning() &&
                        canReconnectTransportInPlace()
                    ) {
                        setStatus(VpnStatus.Connected)
                        showConnected()
                        startWatchdog()
                    } else {
                        requestTransportRecovery(
                            reason = "Upstream network changed",
                            fullRestart = false,
                            delayMs = settleMs
                        )
                    }
                }

                else -> Unit
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        loadNotificationWords()
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Olcbox::VpnWakeLock")
            .apply { setReferenceCounted(false) }

        engine.installCallbacks()
        OlcboxVpnState.trafficReader = ::currentTraffic
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The language chosen for the app can change while the service runs.
        loadNotificationWords()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val startIntent = intent ?: run {
            cleanup()
            stopSelf()
            return START_NOT_STICKY
        }
        when (startIntent.action) {
            OlcboxVpnActions.ACTION_STOP_VPN -> {
                addLog("Stop VPN requested")
                cleanup()
                return START_NOT_STICKY
            }

            OlcboxVpnActions.ACTION_START_VPN -> Unit
            // Android's always-on VPN starts the service with the interface
            // action and nothing else, at boot and whenever it brings the VPN
            // back: connect the way a tap on Connect does, from what the app last
            // saved. It used to fall to the branch below and stop at once, so an
            // always-on VPN never came up — and with "Block connections without
            // VPN" on, neither did the phone's network.
            SERVICE_INTERFACE -> addLog("Started by Android (always-on VPN)")
            else -> {
                cleanup()
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val alwaysOn = startIntent.action == SERVICE_INTERFACE
        val redelivered = flags and START_FLAG_REDELIVERY != 0
        val bySystem = TunnelSession.startedBySystem(alwaysOnAction = alwaysOn, redelivered = redelivered)
        if (redelivered) addLog("Android gave the start again: the app had died")
        val options = loadStartOptions(startIntent)
        // Always-on is a VPN by definition: a saved proxy mode never establishes
        // the tun the system is waiting for.
        applyStartOptions(if (alwaysOn) options.copy(connectionMode = AndroidConnectionMode.Tun) else options)
        val isRestart = shouldRestartForStartCommand()
        // Android's claim lasts the session: a restart the app asks for inside
        // it (another location, an edited app list) is not a first connect again.
        startedBySystem = bySystem || (startedBySystem && isRestart)
        if (isRestart) {
            addLog("Restarting ${activeModeLabel()} for selected location")
        }
        endedOnFailure = false
        startForeground()
        startTunnel(isMigration = false, isRestart = isRestart)
        return START_REDELIVER_INTENT
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        engine.trimMemory(level)
    }

    override fun onDestroy() {
        super.onDestroy()
        OlcboxVpnState.trafficReader = null
        // A failed connect has been taken down already, and its error stays on
        // the app's screen: a cleanup would say "Disconnected" over it.
        if (!endedOnFailure) cleanup(stopService = false)
    }

    override fun onRevoke() {
        addLog("VPN permission revoked")
        cleanup()
        stopSelf()
        super.onRevoke()
    }

    private fun loadStartOptions(intent: Intent): StartOptions {
        val preferences = runCatching {
            runBlocking { applicationContext.vpnPrefDataStore.data.first() }
        }.getOrNull()

        val socksPort = if (intent.hasExtra(OlcboxVpnActions.EXTRA_SOCKS_PORT)) {
            intent.getIntExtra(
                OlcboxVpnActions.EXTRA_SOCKS_PORT,
                AndroidSocksProxySettings.DEFAULT_PORT
            )
        } else {
            preferences?.get(KEY_ANDROID_SOCKS_PORT)
        }

        return StartOptions(
            connectionMode = AndroidConnectionMode.fromValue(
                intent.getStringExtra(OlcboxVpnActions.EXTRA_CONNECTION_MODE)
                    ?: preferences?.get(KEY_ANDROID_CONNECTION_MODE)
            ),
            socksListenHost = AndroidSocksProxySettings.sanitizeHost(
                intent.getStringExtra(OlcboxVpnActions.EXTRA_SOCKS_HOST)
                    ?: preferences?.get(KEY_ANDROID_SOCKS_HOST)
            ),
            socksListenPort = AndroidSocksProxySettings.sanitizePort(socksPort),
            socksUsername = (
                intent.getStringExtra(OlcboxVpnActions.EXTRA_SOCKS_USERNAME)
                    ?: preferences?.get(KEY_ANDROID_SOCKS_USERNAME)
                ).orEmpty().takeIf { it.isNotBlank() }.orEmpty(),
            socksPassword = (
                intent.getStringExtra(OlcboxVpnActions.EXTRA_SOCKS_PASSWORD)
                    ?: preferences?.get(KEY_ANDROID_SOCKS_PASSWORD)
                ).orEmpty(),
            splitTunnelMode = AndroidSplitTunnelMode.fromValue(
                intent.getStringExtra(OlcboxVpnActions.EXTRA_SPLIT_TUNNEL_MODE)
                    ?: preferences?.get(KEY_ANDROID_SPLIT_TUNNEL_MODE)
            ),
            splitTunnelProxyApps = intent.stringCollectionExtra(
                OlcboxVpnActions.EXTRA_SPLIT_TUNNEL_PROXY_APPS
            ) ?: preferences?.get(KEY_ANDROID_SPLIT_TUNNEL_PROXY_APPS).orEmpty(),
            splitTunnelBypassApps = intent.stringCollectionExtra(
                OlcboxVpnActions.EXTRA_SPLIT_TUNNEL_BYPASS_APPS
            ) ?: preferences?.get(KEY_ANDROID_SPLIT_TUNNEL_BYPASS_APPS).orEmpty()
        )
    }

    private fun applyStartOptions(options: StartOptions) {
        connectionMode = options.connectionMode
        socksListenHost = options.socksListenHost
        socksListenPort = options.socksListenPort
        socksUsername = options.socksUsername
        socksPassword = options.socksPassword
        splitTunnelMode = options.splitTunnelMode
        splitTunnelProxyApps = options.splitTunnelProxyApps
        splitTunnelBypassApps = options.splitTunnelBypassApps
    }

    private fun Intent.stringCollectionExtra(key: String): Set<String>? {
        @Suppress("DEPRECATION")
        val value = extras?.get(key) ?: return null
        val items = when (value) {
            is ArrayList<*> -> value.asSequence()
            is Set<*> -> value.asSequence()
            is Array<*> -> value.asSequence()
            else -> return emptySet()
        }
        return items
            .mapNotNull { (it as? String)?.trim()?.takeIf { item -> item.isNotBlank() } }
            .toSet()
    }

    private fun startTunnel(
        isMigration: Boolean,
        forceFullRestart: Boolean = false,
        isRestart: Boolean = false
    ) {
        val previousStartupJob = startupJob
        val hadPendingStartup = previousStartupJob?.isActive == true
        previousStartupJob?.cancel()
        watchdogJob?.cancel()
        networkLossJob?.cancel()
        recoveryJob?.cancel()
        recoveryJob = null
        if (hadPendingStartup) {
            addLog("Canceling pending olcRTC start")
            stopMobile()
            stopTun2socks()
        }
        if (!isMigration) {
            resetRecoveryState()
        }
        val requestedGeneration = ++generation
        refreshWakeLock(force = true)

        startupJob = scope.launch {
            try {
                cleanupJob?.takeIf { it.isActive }?.let {
                    addLog("Waiting for previous olcRTC cleanup")
                    val completed = withTimeoutOrNull(PREVIOUS_STOP_WAIT_MS) {
                        it.join()
                        true
                    } ?: false

                    if (!completed) {
                        addLog("Previous olcRTC cleanup is still pending; forcing transport cleanup")
                        it.cancel()
                        stopTransportProcesses(closeTun = true, waitForSocksPort = false)
                    }
                }

                if (!isMigration) {
                    registerNetworkMonitor()
                    updateUnderlyingNetwork(findActiveUpstreamNetwork())
                }

                tunnelMutex.withLock {
                    coroutineContext.ensureActive()
                    if (requestedGeneration != generation) return@withLock

                    val tunMode = connectionMode == AndroidConnectionMode.Tun
                    // A start Android made: the interface first, and the line
                    // behind it, as a restart inside a session.
                    val raised = TunnelSession.raisesInterfaceFirst(tunMode, startedBySystem, vpnInterface != null) &&
                        raiseInterface(requestedGeneration)
                    if (requestedGeneration != generation) return@withLock
                    // The network arriving under a first connect that began
                    // without one is still that first connect.
                    val migrates = TunnelSession.migrates(isMigration, tunMode, sessionVerified, startedBySystem)
                    val behindTunnel = TunnelSession.runsBehindTunnel(
                        tunMode = tunMode,
                        interfaceHeld = TunnelSession.holdsInterface(
                            interfaceUp = vpnInterface != null,
                            verified = sessionVerified,
                            startedBySystem = startedBySystem
                        ),
                        isMigration = isMigration,
                        isRestart = isRestart || raised
                    )
                    val stored = storedBundle()
                    val active = stored.locations.firstOrNull { it.storageId == stored.activeLocationId }
                    val location = active?.location?.normalized()
                    if (active == null || location == null || !location.isComplete()) {
                        // Servers there and none picked (a refusal took the
                        // selected one) is not "no location": the screen and the
                        // notification ask for a pick.
                        val missing = TunnelHold.of(stored)
                        if (behindTunnel) {
                            // Inside a session a missing location is a reason to
                            // wait, not to let traffic out: the interface stays and
                            // the notification says what is missing. Nothing is
                            // retried; picking a location starts it again.
                            addLog(if (missing == TunnelHold.NonePicked) "No server picked; keeping the tunnel" else "No active location; keeping the tunnel")
                            stopMobileAndWait()
                            stopBridgeForHold()
                            setStatus(VpnStatus.Reconnecting, hold = missing)
                            updateNotification(missing.notification())
                            return@withLock
                        }
                        addLog("No active location")
                        setStatus(VpnStatus.Error("No active location"))
                        updateNotification(missing.notification())
                        stopTransportProcesses(closeTun = true, waitForSocksPort = false)
                        return@withLock
                    }
                    OlcboxVpnState.activeLocation = location.normalized()
                    serverName = repository.groupsLaunch(stored)?.label ?: active.shownName()
                    // The user's own routing with the plan of the server's
                    // list laid under it. What is built is this; what the
                    // screens show and save stays the user's own.
                    val routingSettings = stored.tunnelRouting(active, ready = providerSets::ready)
                    providerRoutingLog = stored.providerRoutingLogLine(active, routingSettings)
                    this@OlcboxVpnService.routingSettings = routingSettings
                    verboseDebugLogs = routingSettings.verboseDebugLogs

                    when {
                        // A tun session: whatever restarts, restarts behind the
                        // interface. What used to be a full restart (tun2socks
                        // dead, RTC lost, another location) only adds a restart of
                        // tun2socks; the interface is replaced, by handover, only
                        // when what it was built with changed. That is asked at
                        // every start, not only at the one that carried the
                        // change: that one may end before it reaches the
                        // interface (no network, superseded), and the change is
                        // still owed.
                        behindTunnel -> reconnectTransport(
                            location,
                            requestedGeneration,
                            lineId = active.storageId,
                            restartBridge = forceFullRestart,
                            replaceInterface = TunnelSession.needsHandover(
                                tunSpec,
                                currentTunSpec(CoreTunnel.serves(tunMode, location))
                            )
                        )

                        migrates && !forceFullRestart && canReconnectTransportInPlace() ->
                            reconnectTransport(location, requestedGeneration, lineId = active.storageId)

                        else -> startFullTunnel(location, requestedGeneration, migrates, isRestart)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Nothing a start throws may end the process: the interface
                // would go with it, and the hold with the interface.
                addLog("Start failed unexpectedly: ${e.message ?: e}")
                if (requestedGeneration == generation) afterUnexpectedFailure(requestedGeneration, e)
            } finally {
                if (requestedGeneration == generation) {
                    releaseWakeLock()
                }
            }
            endFailedSession(requestedGeneration)
        }
    }

    /**
     * The interface of a session with nothing behind it yet. False when Android
     * would not give one, or the app lists cannot be applied: the start then
     * goes the usual way, which says what is wrong.
     */
    private suspend fun raiseInterface(requestedGeneration: Long): Boolean {
        updateUnderlyingNetwork(findActiveUpstreamNetwork())
        // Built for the reader the line will have: a store that cannot be read now
        // only costs a handover once the line is there.
        val location = runCatching { storedBundle() }.getOrNull()
            ?.let { stored -> stored.locations.firstOrNull { it.storageId == stored.activeLocationId } }
            ?.location?.normalized()
        val spec = currentTunSpec(location != null && CoreTunnel.serves(tunMode = true, location))
        val established = establishSystemVpnTunnel(spec) as? Established.Up ?: return false
        if (!adoptInterface(established.pfd, spec, requestedGeneration)) return false
        addLog("The interface is up; nothing leaves outside it while the line comes")
        return true
    }

    /**
     * A connect that ended in an error with nothing behind it leaves no service
     * behind: its notification stays as an ordinary one that can be swiped away,
     * where an ongoing one said a VPN was running that was not. A session that
     * holds its interface, and a VPN Android itself runs (always-on), stay.
     */
    private suspend fun endFailedSession(requestedGeneration: Long) = withContext(Dispatchers.Main) {
        // On the main thread, where starts and stops arrive: none can come in between.
        if (requestedGeneration != generation) return@withContext
        val ends = TunnelSession.endsFailedSession(
            failed = OlcboxVpnState.status.value is VpnStatus.Error,
            interfaceUp = vpnInterface != null,
            alwaysOn = startedBySystem || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isAlwaysOn)
        )
        if (!ends) return@withContext
        endedOnFailure = true
        watchdogJob?.cancel()
        networkLossJob?.cancel()
        recoveryJob?.cancel()
        unregisterNetworkMonitor()
        stopAuthenticatedSocksProxy()
        updateUnderlyingNetwork(null)
        unbindProcessFromNetwork()
        ServiceCompat.stopForeground(this@OlcboxVpnService, ServiceCompat.STOP_FOREGROUND_DETACH)
        notify(buildNotification(shown, over = true))
        // Not stopSelf: a newer start that is already queued must keep the service.
        stopSelfResult(lastStartId)
    }

    private fun unregisterNetworkMonitor() {
        if (!isCallbackRegistered) return
        runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
        isCallbackRegistered = false
    }

    /**
     * What is stored, read past the repository's lock, so that a reconnect
     * waits for nothing the app is doing with the store. A list refresh used to
     * hold that lock for as long as it downloaded; it downloads outside it now,
     * and this read stays as it is. The file is replaced in one step, so what
     * is read here is a whole bundle, the old one or the new. A store with no
     * locations goes through the repository, which knows where older versions
     * kept theirs.
     */
    private suspend fun storedBundle(): LocationBundleV4 =
        locationsStore.loadLocationBundle()?.takeIf { it.locations.isNotEmpty() } ?: repository.getBundle()

    /**
     * A start threw something nothing expected (a rule file that would not be
     * written, a store that would not be read). Inside a session that is a
     * reconnect that failed, and is retried behind the interface; outside one
     * it is a connect that failed, and says so.
     */
    private suspend fun afterUnexpectedFailure(requestedGeneration: Long, error: Exception) {
        val held = connectionMode == AndroidConnectionMode.Tun && TunnelSession.holdsInterface(
            interfaceUp = vpnInterface != null,
            verified = sessionVerified,
            startedBySystem = startedBySystem
        )
        if (held) {
            setStatus(VpnStatus.Reconnecting)
            updateNotification(reconnectingText())
            scheduleTransportRetry(requestedGeneration, "an unexpected failure")
        } else {
            stopTransportProcesses(closeTun = true, waitForSocksPort = false)
            setStatus(VpnStatus.Error(error.message ?: "Connection failed"))
            updateNotification(NotificationText.ConnectionFailed)
        }
    }

    /**
     * Brings the transport back behind what is already up: the VPN interface in a
     * tun session, the SOCKS listener in proxy mode.
     *
     * [restartBridge] also restarts tun2socks, for the cases that used to close
     * the interface to get a clean one. [replaceInterface] swaps the interface
     * itself by handover. Neither leaves a moment with no interface.
     *
     * [lineId] is [location] by its id in the store: the line this start
     * connects, and so the one that failed if it fails.
     */
    private suspend fun reconnectTransport(
        location: LocationConfig,
        requestedGeneration: Long,
        lineId: String,
        restartBridge: Boolean = false,
        replaceInterface: Boolean = false
    ) {
        setStatus(VpnStatus.Reconnecting)
        updateNotification(reconnectingText())
        val upstream = findActiveUpstreamNetwork()
        if (upstream == null) {
            // Time without a network is not time the line was down: a phone in a
            // lift is not a dead server. The count starts again with the network.
            outage = null
            updateUnderlyingNetwork(null)
            unbindProcessFromNetwork()
            updateNotification(NotificationText.WaitingForNetwork)
            addLog("No upstream network; keeping tunnel alive")
            // Offline with the transport gone as well (a core that died):
            // nothing listens where tun2socks points for as long as that lasts.
            if (!isActiveTransportRunning()) stopBridgeForHold()
            scheduleTransportRetry(requestedGeneration, "no upstream network", NETWORK_RETRY_BASE_DELAY_MS)
            return
        }

        updateUnderlyingNetwork(upstream)
        stopMobileAndWait()
        coroutineContext.ensureActive()
        if (requestedGeneration != generation) return

        if ((restartBridge || replaceInterface) && !stopBridge()) {
            if (requestedGeneration != generation) return
            // tun2socks would not stop. It is one instance per process and reads
            // a descriptor of its own, so nothing can be started beside it and
            // replacing the interface would not take that descriptor from it.
            // The interface holds, and the next attempt finds out whether it
            // has gone.
            scheduleTransportRetry(requestedGeneration, "tun2socks did not stop")
            return
        }
        // An interface that cannot be replaced stays, with what it was built
        // with. That is said once the session is back, because the settings
        // now show lists the interface does not have.
        var listsNotApplied: String? = null
        if (replaceInterface) {
            val wanted = currentTunSpec(CoreTunnel.serves(tunMode = true, location))
            val listsChange = tunSpec?.sameLists(wanted) == false
            val refused = handOverInterface(wanted, requestedGeneration)
            if (listsChange) listsNotApplied = refused
        }
        coroutineContext.ensureActive()
        if (requestedGeneration != generation) return

        if (startTransport(location, upstream, requestedGeneration, setErrorOnFailure = false)) {
            if (!ensureBridge(requestedGeneration)) {
                if (requestedGeneration != generation) return
                // The transport is up and tun2socks does not reach it. Nothing
                // is given up: the interface holds, and the next attempt comes
                // after the usual backoff rather than at once.
                setStatus(VpnStatus.Reconnecting)
                updateNotification(reconnectingText())
                scheduleTransportRetry(requestedGeneration, "tun2socks did not restart")
                return
            }
            val exit = verifyTunnel()
            if (requestedGeneration != generation) return
            if (exit == null) {
                // Said before another line is tried: the core that carried
                // nothing is the one whose account is wanted, and a look at the
                // other lines stops it.
                logUnverifiedTunnel("${activeModeLabel()} transport")
                if (movedAfterFailedReconnect(upstream, requestedGeneration, lineId)) return
                if (requestedGeneration != generation) return
                updateUnderlyingNetwork(null)
                setStatus(VpnStatus.Reconnecting)
                updateNotification(NotificationText.LookingForRoute)
                scheduleTransportRetry(requestedGeneration, "tunnel carried no traffic")
                return
            }
            setStatus(VpnStatus.Connected)
            resetRecoveryState()
            if (listsNotApplied != null) {
                updateNotification(NotificationText.ListsNotApplied)
                addLog("The new app lists were not applied, the VPN keeps the previous ones: $listsNotApplied")
            } else {
                showConnected()
            }
            addLog("${activeModeLabel()} transport reconnected — exit ${exit.label()}")
            startWatchdog()
        } else {
            if (requestedGeneration != generation) return
            // Before the look at other lines, which can take minutes: nothing
            // listens where tun2socks points from here on, and the port a core
            // failed on is no longer even the session's.
            stopBridgeForHold()
            if (movedAfterFailedReconnect(upstream, requestedGeneration, lineId)) return
            if (requestedGeneration != generation) return
            updateUnderlyingNetwork(null)
            setStatus(VpnStatus.Reconnecting)
            updateNotification(NotificationText.LookingForRoute)
            scheduleTransportRetry(requestedGeneration, "transport reconnect failed")
        }
    }

    /**
     * A reconnect failed with a network present. Counts it, and once the line
     * has been down long enough and smart connect is on, looks for another line
     * of the same country. True when the session is up on one; false leaves the
     * caller to retry the line it was on.
     */
    private suspend fun movedAfterFailedReconnect(
        upstream: Network,
        requestedGeneration: Long,
        failedId: String
    ): Boolean {
        // A start that was superseded did not fail, it was stopped, and is not
        // counted. Its job is cancelled before the generation moves on, so
        // both are asked.
        coroutineContext.ensureActive()
        if (requestedGeneration != generation) return false
        // Nor is an attempt the network left half way through: that is the
        // lift again, and every other line would fail the same way.
        if (findActiveUpstreamNetwork() == null) {
            outage = null
            return false
        }
        val now = System.currentTimeMillis()
        val current = outage?.another() ?: SessionFailover.Outage(startedAtMs = now, failedAttempts = 1)
        outage = current
        val enabled = try {
            // By its list's rules the session has no one line to leave: its groups do that.
            storedBundle().settings.normalized().smartConnect && groupsLaunch() == null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!SessionFailover.due(current, now, networkPresent = true, enabled = enabled)) return false
        val moved = moveToAnotherLine(upstream, requestedGeneration, failedId)
        // A look goes on record once it has run to its end with a network under
        // it. One that was cut short (another start, the network gone half way)
        // tried nothing, and on record it would put the next look off by
        // REPEAT_MS while the dead line is retried.
        if (!moved && requestedGeneration == generation && findActiveUpstreamNetwork() != null) {
            outage = outage?.copy(lastPassAtMs = System.currentTimeMillis())
        }
        return moved
    }

    private suspend fun groupsLaunch(): GroupsLaunch? = repository.groupsLaunch(storedBundle())
        ?.let { if (it.services != null) it else it.with(AndroidProviderSets.listSets(applicationContext).ready(it.url, it.groups)) }

    /**
     * Tries the lines [SessionFailover.candidates] names, in order, behind the
     * interface that stays up, and makes the first that carries traffic the
     * active location. A core line is probed by a core of its own first, so a
     * dead one costs a probe and not a restart of the transport; an olcRTC room
     * is connected, which is its only test. When none carries, the location the
     * user had stays active and its retry goes on.
     */
    private suspend fun moveToAnotherLine(upstream: Network, requestedGeneration: Long, failedId: String): Boolean {
        val stored = storedBundle()
        // The line that failed is the one this start connected, not whatever
        // the store names by now. A list refresh may have put another entry in
        // its place, one nobody has tried: the next retry connects it, and what
        // was counted against the old one is not held against it.
        if (stored.activeLocationId != failedId) {
            outage = null
            return false
        }
        val active = stored.locations.firstOrNull { it.storageId == failedId } ?: return false
        val all = stored.locations
        val whitelist = TransportGroup.olcrtcFallbacks(active, all).isNotEmpty() && whitelistMode()
        val steps = SessionFailover.candidates(
            active,
            all,
            stored.settings.normalized().lastKnownGoodTransport[SmartConnect.groupKey(active)],
            whitelist
        )
        if (steps.isEmpty()) return false
        addLog("The line is not answering; trying ${steps.size} other line(s) of the same country")
        val resolver = DirectDns.Servers(upstreamDnsAddresses(upstream))
        val original = OlcboxVpnState.activeLocation
        val originalName = serverName

        for (step in steps) {
            coroutineContext.ensureActive()
            if (requestedGeneration != generation) return false
            val candidate = step.entry.location.normalized()
            if (step is SmartConnect.Step.Probe &&
                !TransportProbe.passes(candidate, resolver, engine.probeStarter)
            ) {
                continue
            }
            if (requestedGeneration != generation) return false
            OlcboxVpnState.activeLocation = candidate
            serverName = step.entry.shownName()
            stopMobileAndWait()
            // A room listens on another port than a core and takes half a
            // minute to join: tun2socks is not left pointing at the port that
            // has just been given up. ensureBridge starts it for the candidate.
            stopBridgeForHold()
            val exit = if (
                startTransport(candidate, upstream, requestedGeneration, setErrorOnFailure = false) &&
                    ensureBridge(requestedGeneration)
            ) {
                verifyTunnel()
            } else {
                null
            }
            if (requestedGeneration != generation) return false
            if (exit == null) continue

            // Built before the store changes: it suspends, and nothing may come
            // between the store naming the new line and the user being told.
            val notice = resourceString(
                Res.string.session_moved_to,
                step.entry.shownName()
            )
            coroutineContext.ensureActive()
            if (requestedGeneration != generation) return false
            // One change, made under the lock the app's own changes wait for,
            // and only while the location that failed is still the active one.
            // A location the user chose meanwhile is theirs, and the start that
            // comes with it is on its way. Not to be cancelled half way: a
            // start superseded inside the write would leave the store on the
            // new line, the app not told to read it again, and nobody told.
            val recorded = try {
                withContext(NonCancellable) {
                    repository.moveActiveLocation(
                        fromStorageId = failedId,
                        toStorageId = step.entry.storageId,
                        group = SmartConnect.groupKey(step.entry)
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                addLog("The move could not be stored: ${e.message ?: e}")
                false
            }
            if (!recorded) break
            // The store names the new line from here, so the app is told even
            // when this start is no longer the current one: the next start
            // connects what the store names.
            OlcboxVpnState.announce(notice)
            if (requestedGeneration != generation) return false
            setStatus(VpnStatus.Connected)
            resetRecoveryState()
            // Named where it is seen without opening the app: the session is on
            // another server than the one the user chose.
            show(Shown(literal = notice))
            addLog("Moved to another line of the same country — exit ${exit.label()}")
            startWatchdog()
            return true
        }
        // None carried, or the user chose another location meanwhile. Whatever
        // the last attempt left running goes, tun2socks with it, and the
        // location the user had is the session's again.
        stopMobileAndWait()
        stopBridgeForHold()
        OlcboxVpnState.activeLocation = original
        serverName = originalName
        return false
    }

    /** Asked directly: this app's own traffic never enters the tun. See [WhitelistCheck]. */
    private suspend fun whitelistMode(): Boolean {
        val client = createProxyHttpClient(
            null,
            connectTimeoutMs = WhitelistCheck.TIMEOUT_MS,
            requestTimeoutMs = WhitelistCheck.TIMEOUT_MS,
            socketTimeoutMs = WhitelistCheck.TIMEOUT_MS,
            followRedirects = false
        )
        return try {
            WhitelistCheck.detect(client)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        } finally {
            client.close()
        }
    }

    private suspend fun startFullTunnel(
        location: LocationConfig,
        requestedGeneration: Long,
        isMigration: Boolean,
        isRestart: Boolean
    ) {
        // Whether a failure here is retried rather than shown: always inside a
        // migration, and when Android itself asked for the VPN.
        val retries = !TunnelSession.mayFailOpen(behindTunnel = false, isMigration = isMigration, startedBySystem = startedBySystem)
        setStatus(if (isMigration || isRestart) VpnStatus.Reconnecting else VpnStatus.Connecting)
        updateNotification(NotificationText.Connecting)
        stopTransportProcesses(closeTun = true, waitForSocksPort = true)
        coroutineContext.ensureActive()
        if (requestedGeneration != generation) return

        val upstream = findActiveUpstreamNetwork()
        if (upstream == null) {
            outage = null
            updateUnderlyingNetwork(null)
            unbindProcessFromNetwork()
            addLog("No upstream network")
            setStatus(VpnStatus.Reconnecting)
            updateNotification(NotificationText.WaitingForNetwork)
            if (retries) {
                scheduleTransportRetry(requestedGeneration, "no upstream network", NETWORK_RETRY_BASE_DELAY_MS)
            }
            return
        }
        updateUnderlyingNetwork(upstream)

        if (!startTransport(location, upstream, requestedGeneration, setErrorOnFailure = !retries)) {
            // Not for a start that a stop has ended: the stop has said
            // Disconnected by now, and this would say Reconnecting after it.
            if (retries && requestedGeneration == generation) {
                updateUnderlyingNetwork(null)
                setStatus(VpnStatus.Reconnecting)
                updateNotification(NotificationText.LookingForRoute)
                scheduleTransportRetry(requestedGeneration, "transport start failed")
            }
            return
        }

        coroutineContext.ensureActive()
        if (requestedGeneration != generation) return

        if (connectionMode == AndroidConnectionMode.Proxy) {
//            if (!startAuthenticatedSocksProxy()) {
//                stopTransportProcesses(closeTun = true)
//                return
//            }
            val proxyExit = verifyTunnel()
            if (requestedGeneration != generation) return
            if (proxyExit == null) {
                failUnverifiedTunnel("Proxy mode", retries, requestedGeneration)
                return
            }
            setStatus(VpnStatus.Connected)
            resetRecoveryState()
            showConnected()
            addLog(
                "Proxy mode connected on SOCKS $socksListenHost:" +
                    "${activeCorePort ?: socksListenPort} — exit ${proxyExit.label()}"
            )
            startWatchdog()
            return
        }

        // A room's media path settles before the default network changes under
        // it. A core line has nothing to settle.
        if (inRoom()) delay(TUNNEL_HANDOFF_DELAY_MS)
        coroutineContext.ensureActive()

        // From here on a failure is shown only where a first connect may fail
        // open. A start Android asked for retries instead, as it does for every
        // other failure of that start.
        val spec = currentTunSpec(engine.servesTunnel)
        val pfd = when (val established = establishSystemVpnTunnel(spec)) {
            is Established.Up -> established.pfd

            is Established.BadLists -> {
                // Shown whoever asked for the VPN, and not retried. A retry
                // would start and stop the transport every half minute over a
                // list only the user can mend, behind a notification that says
                // nothing. The error names what to mend, and the Connect that
                // follows starts it.
                stopMobileAndWait()
                if (requestedGeneration == generation) {
                    setStatus(VpnStatus.Error(established.message))
                    updateNotification(NotificationText.AppListFailed)
                }
                return
            }

            is Established.Refused -> {
                stopMobileAndWait()
                if (requestedGeneration == generation) {
                    if (retries) {
                        setStatus(VpnStatus.Reconnecting)
                        updateNotification(NotificationText.LookingForRoute)
                        scheduleTransportRetry(requestedGeneration, "VPN interface not established")
                    } else {
                        setStatus(VpnStatus.Error(established.message))
                        updateNotification(NotificationText.ConnectionFailed)
                    }
                }
                return
            }
        }

        if (!adoptInterface(pfd, spec, requestedGeneration)) return
        val byCore = engine.servesTunnel
        val started = if (byCore) {
            handTunnelToCore(pfd, reportError = !retries)
        } else {
            startTun2socks(pfd, reportError = !retries)
        }
        if (!started) {
            stopTransportProcesses(closeTun = true)
            if (retries && requestedGeneration == generation) {
                setStatus(VpnStatus.Reconnecting)
                updateNotification(NotificationText.LookingForRoute)
                scheduleTransportRetry(
                    requestedGeneration,
                    if (byCore) "the core did not take the tunnel" else "tun2socks did not start"
                )
            }
            return
        }

        coroutineContext.ensureActive()
        if (requestedGeneration != generation) return

        val exit = verifyTunnel()
        if (requestedGeneration != generation) return
        if (exit == null) {
            failUnverifiedTunnel("VPN tunnel", retries, requestedGeneration)
            return
        }

        setStatus(VpnStatus.Connected)
        resetRecoveryState()
        showConnected()
        addLog("VPN tunnel established — exit ${exit.label()}")
        startWatchdog()
    }

    /**
     * Ask the internet what this tunnel looks like from the far end, before the app
     * is allowed to call itself connected.
     *
     * Every connect failure seen in the field so far reported success: a core whose
     * port was already taken, a hysteria2 outbound rejected at TLS, an xhttp path
     * that never carried a byte. Each of them ran its steps without error, so the
     * status meant "we did the setup", not "traffic reaches the internet". A reply
     * that came back through the tunnel is the one signal that cannot be faked.
     *
     * The probe goes through the local SOCKS port the transport opened, which proves
     * the transport itself reaches the internet. It says nothing about the
     * leg from the tun to the transport: this app's UID bypasses the tun by design, so its own
     * traffic cannot travel that path.
     */
    private suspend fun verifyTunnel(): TunnelExit? {
        updateNotification(NotificationText.Checking)
        val (username, password) = upstreamLogin()
        return TunnelVerifier.verify(
            socksHost = AndroidSocksProxySettings.connectHost(socksListenHost),
            socksPort = activeCorePort ?: socksListenPort,
            username = username,
            password = password
        )
    }

    private fun logUnverifiedTunnel(what: String) {
        addLog("$what is up but no traffic reached the internet through it")
        // The core's own account, before anything stops it: this line alone says
        // that nothing came back, never why, and the core's log is a file only
        // root can read.
        if (activeCorePort != null) addLog(activeCoreDiagnostics())
    }

    /**
     * A transport that came up but carried nothing. On a first connect that is a
     * plain failure; during a migration the recovery machinery owns the retry, the
     * same way a failed transport start is handled.
     */
    private suspend fun failUnverifiedTunnel(
        what: String,
        isMigration: Boolean,
        requestedGeneration: Long
    ) {
        logUnverifiedTunnel(what)
        if (isMigration) {
            updateUnderlyingNetwork(null)
            setStatus(VpnStatus.Reconnecting)
            updateNotification(NotificationText.LookingForRoute)
            scheduleTransportRetry(requestedGeneration, "tunnel carried no traffic")
        } else {
            stopTransportProcesses(closeTun = true, waitForSocksPort = false)
            setStatus(VpnStatus.Error("No traffic reached the internet through the tunnel"))
            updateNotification(NotificationText.ConnectionFailed)
        }
    }

    /**
     * Start the transport for [location] on the session's engine (EngineSession):
     * an olcRTC room or a core line, each leaving its SOCKS port in
     * [activeCorePort]. A core line in VPN mode takes the tun after it
     * ([handTunnelToCore]).
     */
    private suspend fun startTransport(
        location: LocationConfig,
        upstream: Network,
        requestedGeneration: Long,
        setErrorOnFailure: Boolean
    ): Boolean {
        coreHandover.coreChanged()
        return engine.start(location, upstream, requestedGeneration, setErrorOnFailure)
    }

    /**
     * Hands the running core the interface that is open, once. The core works on
     * a duplicate of the descriptor; [pfd] stays this service's. [reportError]
     * as in [startTun2socks].
     */
    private fun handTunnelToCore(pfd: ParcelFileDescriptor, reportError: Boolean): Boolean {
        if (!coreHandover.isDue(pfd)) return true
        return try {
            engine.serveTunnel(pfd.fd, tunSpec?.mtu ?: CoreTunnel.MTU)
            coreHandover.handed(pfd)
            true
        } catch (e: Exception) {
            addLog("The core did not take the tunnel: ${e.message}")
            if (reportError) {
                setStatus(VpnStatus.Error(e.message ?: "The core did not take the tunnel"))
                updateNotification(NotificationText.ConnectionFailed)
            }
            false
        }
    }

    /**
     * Who the core is to refuse on the tun it is handed ([FlowOwner]): nothing is
     * asked when the interface leaves no app out, nor below Android 10, which
     * cannot tell. Asked of the interface that is up, else of the one about to be.
     */
    private fun coreFlowAdmission(): ((FlowQuestion) -> Boolean)? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val spec = tunSpec ?: currentTunSpec(coreServes = true)
        if (!leavesAppsOut(spec)) return null
        val allowList = spec.splitMode == AndroidSplitTunnelMode.ProxySelected.value
        val refusalLogged = AtomicBoolean(false)
        return { question ->
            val carried = FlowOwner.admits(question, CoreTunnel.RESOLVER) { carriesFlow(it, allowList) }
            if (!carried && refusalLogged.compareAndSet(false, true)) addLog(REFUSED_FLOW_LOG)
            carried
        }
    }

    private fun leavesAppsOut(spec: TunSpec): Boolean =
        FlowOwner.leavesAppsOut(spec, packageName) { name ->
            runCatching { packageManager.getPackageInfo(name, 0) }.isSuccess
        }

    /**
     * A loopback port nothing holds at this moment, from the kernel's ephemeral
     * range. Another process can take it before the core binds it; the start then
     * fails the way any start does, and the next one draws again. Should the
     * kernel not hand one out, the old fixed port: the login still guards it.
     */
    private fun freeLoopbackPort(): Int = runCatching {
        ServerSocket(0, 1, InetAddress.getByName(AndroidSocksProxySettings.DEFAULT_HOST)).use { it.localPort }
    }.getOrDefault(XrayConfig.XRAY_SOCKS_PORT)

    /**
     * The login the SOCKS server behind the tun demands, as (username, password):
     * the core's on the core path, olcRTC's own pair otherwise, ("", "") for none.
     * Everything that talks to that server (tun2socks, the tunnel check, the
     * channel proxy) asks here, so none of them can disagree with what the server
     * was started with; see [HevTunnelConfig] for what a disagreement looks like.
     */
    private fun upstreamLogin(): Pair<String, String> =
        if (activeCorePort != null) {
            activeCoreLogin?.let { it.username to it.password } ?: ("" to "")
        } else {
            socksUsername to socksPassword
        }

    /** Poll until the given local SOCKS port accepts connections, or timeout. */
    private suspend fun waitForSocksPortOpen(port: Int, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (isLocalSocksPortOpen(port)) return true
            delay(SOCKS_RELEASE_POLL_MS)
        }
        return isLocalSocksPortOpen(port)
    }

    /**
     * [reportError]: whether a failure becomes the status. Only a first connect
     * may show one. Behind an interface that is held the failure goes to the
     * log and the status stays Reconnecting: an Error there says "disconnected"
     * on a phone that has no network, and the screens that react to an Error
     * (a stop, among them) would act on it.
     */
    private fun startTun2socks(pfd: ParcelFileDescriptor, reportError: Boolean): Boolean {
        return try {
            if (!ensureNativeLibrariesLoaded()) {
                addLog("tun2socks native libraries are unavailable")
                if (reportError) {
                    setStatus(VpnStatus.Error("tun2socks native libraries are unavailable"))
                    updateNotification(NotificationText.ConnectionFailed)
                }
                return false
            }

            // hev is one instance per process. A run that has not returned is
            // still that instance, whichever service started it and however
            // long ago it was told to stop, and a second one entered beside
            // it aborts the app inside lwIP ("netif already added"). Asked
            // before the descriptor is duplicated: a start that is refused
            // has nothing to close.
            if (!tun2socksRun.mayStart()) {
                addLog("tun2socks did not start: the previous run has not ended")
                if (reportError) {
                    setStatus(VpnStatus.Error("The previous tunnel has not stopped yet"))
                    updateNotification(NotificationText.ConnectionFailed)
                }
                return false
            }

            val nativeFd = ParcelFileDescriptor.dup(pfd.fileDescriptor).detachFd()
            val configFile = writeTun2socksConfig()
            bridgeTarget = currentBridgeTarget()
            val gateRun = answerFlowQuestions(tunSpec)
            tun2socksStarted = true
            tun2socksStopRequested.set(false)
            val run = thread(name = "OlcboxTun2Socks", isDaemon = true) {
                try {
                    val result = startTun2socksNative(configFile.absolutePath, nativeFd, gateRun)
                    if (result == NativeTunnelRun.RUN_IN_PROGRESS) {
                        // The native side holds the same line as the check
                        // above, by a flag of its own: hev was not entered and
                        // the descriptor is closed. A run is still in
                        // progress; no tunnel broke.
                        addLog("tun2socks did not start: a native run is still in progress")
                    } else if (OlcboxVpnState.status.value !is VpnStatus.Stopping && result != 0) {
                        addLog("tun2socks exited with code $result")
                    } else {
                        addLog("tun2socks stopped")
                    }
                } finally {
                    // The stop request is left as it is, and reset only by the
                    // next start. Cleared here, a caller that had read
                    // "started" a moment before this thread ended would pass
                    // the compare-and-set and ask a hev that is gone to stop.
                    tun2socksStarted = false
                }
            }
            tun2socksRun.started(run)
            true
        } catch (e: Exception) {
            addLog("tun2socks start failed: ${e.message}")
            if (reportError) {
                setStatus(VpnStatus.Error(e.message ?: "tun2socks failed"))
                updateNotification(NotificationText.ConnectionFailed)
            }
            false
        }
    }

    /**
     * The number under which the run about to start asks whose each new flow is
     * ([FlowOwner]), and the thread that answers it until the run ends. 0, and
     * nothing is asked, when the interface [spec] leaves no app out, and below
     * Android 10, which cannot tell.
     */
    private fun answerFlowQuestions(spec: TunSpec?): Long {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || spec == null) return 0
        if (!leavesAppsOut(spec)) return 0
        val run = flowRuns.incrementAndGet()
        val allowList = spec.splitMode == AndroidSplitTunnelMode.ProxySelected.value
        thread(name = "OlcboxFlowOwner", isDaemon = true) {
            var refusalLogged = false
            while (true) {
                val question = FlowOwner.question(takeFlowQuestionNative(run) ?: break) ?: continue
                val carried = carriesFlow(question, allowList)
                answerFlowQuestionNative(question.ticket, carried)
                if (!carried && !refusalLogged) {
                    refusalLogged = true
                    addLog(REFUSED_FLOW_LOG)
                }
            }
        }
        return run
    }

    /** Android answers a VPN about the apps it carries, from Android 10 on. */
    private fun appsOf(question: FlowQuestion): List<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val uid = connectivityManager.getConnectionOwnerUid(question.protocol, question.app, question.destination)
        if (uid == FlowOwner.UNKNOWN) return emptyList()
        return packageManager.getPackagesForUid(uid)?.toList().orEmpty()
    }

    /** A question Android fails to answer (this is not the active VPN) refuses nothing. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun carriesFlow(question: FlowQuestion, allowList: Boolean): Boolean = runCatching {
        FlowOwner.carries(
            owner = connectivityManager.getConnectionOwnerUid(question.protocol, question.app, question.destination),
            protocol = question.protocol,
            destinationPort = question.destination.port,
            allowList = allowList,
            strictPrivateDns = {
                currentNetwork?.let { connectivityManager.getLinkProperties(it) }?.privateDnsServerName != null
            }
        )
    }.getOrDefault(true)

    /**
     * Asks Android for an interface built with [spec]: the app lists as the
     * caller took them, so what is recorded as the interface's spec is what it
     * was built with, even when a start command changes the lists meanwhile.
     * It publishes nothing: what a failure means depends on who asked, a first
     * connect or a session that holds another interface.
     */
    private fun establishSystemVpnTunnel(spec: TunSpec): Established {
        return try {
            val builder = Builder()
                // What the phone's own VPN settings and dialog show, with a way back to the app.
                .setSession("Ghostlane")
                .setConfigureIntent(getAppPendingIntent())
                .setMtu(spec.mtu)
                .addAddress(TUN_IPV4_ADDRESS, IPV4_PREFIX_LENGTH)
                .addRoute("0.0.0.0", 0)
                .addDnsServer(CoreTunnel.RESOLVER)
                .setBlocking(true)

            // A VPN counts as metered unless it says otherwise, and updates and
            // backups then wait on Wi-Fi. This follows the network underneath.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

            applySplitTunneling(builder, spec)?.let { return Established.BadLists(it) }

            currentNetwork?.let { builder.setUnderlyingNetworks(arrayOf(it)) }
            // Null without an exception is Android saying this app is not the
            // prepared VPN: consent is missing, or another app has taken it.
            val pfd = builder.establish()
            if (pfd == null) {
                addLog("VPN establish failed: the app is not the prepared VPN")
                Established.Refused("VPN permission is missing")
            } else {
                Established.Up(pfd)
            }
        } catch (e: Exception) {
            addLog("VPN establish failed: ${e.message}")
            Established.Refused(e.message ?: "VPN establish failed")
        }
    }

    /** What came of asking Android for an interface. */
    private sealed interface Established {
        class Up(val pfd: ParcelFileDescriptor) : Established

        /** The app lists cannot be applied: nothing a retry mends, only another list. */
        class BadLists(val message: String) : Established

        /** Android refused, or this app is not the prepared VPN. */
        class Refused(val message: String) : Established
    }

    /** Null when the lists of [spec] were applied; otherwise what is wrong with them, for the caller to report. */
    private fun applySplitTunneling(builder: Builder, spec: TunSpec): String? {
        return when (AndroidSplitTunnelMode.fromValue(spec.splitMode)) {
            AndroidSplitTunnelMode.AllApps -> {
                addDisallowedApp(builder, packageName, "Olcbox")
                addLog("Split tunneling: all apps use TUN")
                null
            }

            AndroidSplitTunnelMode.ProxySelected -> {
                val packages = spec.proxyApps
                    .filter { it.isNotBlank() && it != packageName }
                    .distinct()

                if (packages.isEmpty()) {
                    addLog("Split tunneling proxy list is empty")
                    return OlcrtcFailure.APPS_NOT_PICKED
                }

                val applied = packages.count { addAllowedApp(builder, it) }
                if (applied == 0) {
                    addLog("Split tunneling has no valid proxy apps")
                    OlcrtcFailure.APPS_GONE
                } else {
                    // The system downloader fetches a listed app's file on that app's
                    // network and under its own uid: left out, it has no owner here.
                    // Other apps' downloads stay on their own networks.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        runCatching { builder.addAllowedApplication(SYSTEM_DOWNLOADER_PACKAGE) }
                    }
                    addLog("Split tunneling: $applied selected apps use TUN")
                    null
                }
            }

            AndroidSplitTunnelMode.BypassSelected -> {
                addDisallowedApp(builder, packageName, "Olcbox")
                val applied = spec.bypassApps
                    .filter { it.isNotBlank() && it != packageName }
                    .distinct()
                    .count { addDisallowedApp(builder, it) }

                if (applied == 0) {
                    addLog("Split tunneling: no selected apps bypass TUN")
                } else {
                    addLog("Split tunneling: $applied selected apps bypass TUN")
                }
                null
            }
        }
    }

    private fun addAllowedApp(builder: Builder, targetPackage: String): Boolean {
        return runCatching {
            builder.addAllowedApplication(targetPackage)
            true
        }.getOrElse {
            addLog("Failed to route $targetPackage through TUN: ${it.message}")
            false
        }
    }

    private fun addDisallowedApp(
        builder: Builder,
        targetPackage: String,
        label: String = targetPackage
    ): Boolean {
        return runCatching {
            builder.addDisallowedApplication(targetPackage)
            true
        }.getOrElse {
            addLog("Failed to bypass $label from TUN: ${it.message}")
            false
        }
    }

    private fun writeTun2socksConfig(): File {
        val file = File(filesDir, TUN2SOCKS_CONFIG_FILE_NAME)
        file.writeText(
            HevTunnelConfig.yaml(
                mtu = tunSpec?.mtu ?: CoreTunnel.HEV_MTU,
                ipv4 = TUN_IPV4_ADDRESS,
                socksAddress = socksConnectHost(),
                socksPort = socksListenPort,
                corePort = activeCorePort,
                username = upstreamLogin().first,
                password = upstreamLogin().second,
                // The lane the engine's SOCKS port takes UDP on (EngineSession.hevUdpLane).
                udp = engine.hevUdpLane()
            )
        )
        return file
    }

    /** Where tun2socks has to point for the transport that is up now; what [writeTun2socksConfig] writes. */
    private fun currentBridgeTarget(): BridgeTarget {
        val (username, password) = upstreamLogin()
        return BridgeTarget(socksConnectHost(), activeCorePort ?: socksListenPort, username, password)
    }

    /**
     * After a transport came back behind an interface that stayed up: make sure
     * what reads the interface reaches it.
     *
     * A move between a line the core serves and one behind hev needs an
     * interface of the other packet size first, made before the old one goes;
     * one that cannot be made leaves the old one, which either reader can use.
     *
     * A core takes the descriptor that is already open, once hev is gone: two
     * readers would share the packets between them. hev reads its target once,
     * so it is restarted, on the same descriptor, whenever the target moved or
     * hev is gone. The old instance has to be gone first: hev is one instance per
     * process, and a second one started beside it is not a restart. On false the
     * caller keeps the interface: a reconnect tries again after its backoff, a
     * look at other lines goes on to the next. hev reads a descriptor of its
     * own, so nothing done to the interface would make it let go.
     */
    private suspend fun ensureBridge(requestedGeneration: Long): Boolean {
        if (connectionMode != AndroidConnectionMode.Tun) return true
        if (vpnInterface == null) return false
        val byCore = engine.servesTunnel
        val held = tunSpec
        val mtu = CoreTunnel.mtu(byCore)
        if (held != null && held.mtu != mtu) {
            if (!stopBridge()) return false
            handOverInterface(held.copy(mtu = mtu), requestedGeneration)?.let {
                addLog("The interface keeps its packet size: $it")
            }
        }
        val pfd = vpnInterface ?: return false
        if (byCore) return stopBridge() && handTunnelToCore(pfd, reportError = false)

        val running = tun2socksThread
        val restart = TunnelBridge.needsRestart(
            running = bridgeTarget,
            alive = running?.isAlive == true,
            stopping = tun2socksStopRequested.get(),
            wanted = currentBridgeTarget()
        )
        if (!restart) return true

        addLog("tun2socks restarts to follow the transport")
        if (!stopBridge()) return false
        return startTun2socks(pfd, reportError = false)
    }

    /** Stops tun2socks and waits until it is gone; false when it would not stop. */
    private suspend fun stopBridge(): Boolean {
        val running = tun2socksThread ?: return true
        stopTun2socks()
        val ended = waitForTun2socksStopped(running, TUN2SOCKS_RESTART_WAIT_MS)
        tun2socksRun.waited(running, ended)
        return ended
    }

    /**
     * Replaces the interface without a moment with none. Android creates the new
     * one while the old descriptor is open and only then deactivates the old
     * (the "seamless handover" of VpnService.Builder.establish); if the new one
     * cannot be created the old one is untouched, and the session goes on behind
     * it. The caller has stopped tun2socks, and [ensureBridge] starts it on
     * whichever interface is up afterwards; a core that runs is handed the new
     * one before the old one is closed. Null when the interface was replaced;
     * otherwise why it was not, for the caller to say.
     */
    private fun handOverInterface(spec: TunSpec, requestedGeneration: Long): String? {
        val old = vpnInterface ?: return "there is no interface to replace"
        val fresh = when (val established = establishSystemVpnTunnel(spec)) {
            is Established.Up -> established.pfd
            is Established.BadLists -> return established.message
            is Established.Refused -> return established.message
        }
        val kept = adoptInterface(fresh, spec, requestedGeneration)
        if (kept && engine.servesTunnel) handTunnelToCore(fresh, reportError = false)
        // Deactivated when the new one was created, whoever keeps the new one.
        runCatching { old.close() }
        if (kept) addLog("VPN interface replaced")
        return if (kept) null else "a stop came in while it was being replaced"
    }

    /**
     * Takes over an interface Android has just created, unless a stop came in
     * while it was being created. A stop does not wait for a start to finish:
     * it closes the interface it knows of, and one adopted after that would
     * stay up, unread, behind a status that says Disconnected. A start that was
     * only superseded by another start keeps it: the interface is the next
     * start's to run behind.
     */
    private fun adoptInterface(fresh: ParcelFileDescriptor, spec: TunSpec, requestedGeneration: Long): Boolean {
        vpnInterface = fresh
        tunSpec = spec
        if (requestedGeneration == generation) return true
        val status = OlcboxVpnState.status.value
        if (status !is VpnStatus.Stopping && status !is VpnStatus.Disconnected) return true
        runCatching { fresh.close() }
        if (vpnInterface === fresh) cleanupVpnInterface()
        return false
    }

    /**
     * For when nothing listens where tun2socks points, and may not for a while.
     * A core that served the tun stopped with its transport; tun2socks goes as well: left running, it offers the session's SOCKS login
     * to whatever takes that loopback port next, and any app on the phone can
     * bind one. The interface stays up with nobody reading it, which is the
     * hold; [ensureBridge] starts tun2socks again with the transport.
     */
    private suspend fun stopBridgeForHold() {
        if (connectionMode == AndroidConnectionMode.Tun && vpnInterface != null) stopBridge()
    }

    private fun currentTunSpec(coreServes: Boolean): TunSpec = TunSpec(
        splitTunnelMode.value,
        splitTunnelProxyApps.toSet(),
        splitTunnelBypassApps.toSet(),
        mtu = CoreTunnel.mtu(coreServes)
    )

    /** In a tun session a reconnect is a pause for the apps on the VPN, and the notification says so. */
    private fun reconnectingText(): NotificationText =
        if (connectionMode == AndroidConnectionMode.Tun && vpnInterface != null) {
            NotificationText.Holding
        } else {
            NotificationText.Reconnecting
        }

    /**
     * The notice of a list's last days, once when the tunnel comes up and then at
     * most once an hour. It runs in the service's own scope and swallows its
     * errors, so the watchdog never waits for it.
     */
    private fun launchExpiryCheck() {
        val now = System.currentTimeMillis()
        if (now - lastExpiryCheckAtMs < EXPIRY_CHECK_INTERVAL_MS) return
        lastExpiryCheckAtMs = now
        scope.launch { ExpiryNotifier.check(applicationContext, repository, now) }
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogTunStats = null
        watchdogStalledSamples = 0
        val mode = connectionMode
        val silentLine = silentLine(mode)
        launchExpiryCheck()
        watchdogJob = scope.launch {
            while (isActive && OlcboxVpnState.status.value is VpnStatus.Connected) {
                delay(WATCHDOG_INTERVAL_MS)
                launchExpiryCheck()
                when {
                    !isActiveTransportRunning() -> {
                        val what = activeTransportLabel()
                        addLog("Watchdog: $what stopped")
                        requestTransportRecovery("$what stopped", fullRestart = false)
                        return@launch
                    }

                    mode == AndroidConnectionMode.Tun && !engine.servesTunnel && tun2socksThread?.isAlive != true -> {
                        addLog("Watchdog: tun2socks stopped")
                        requestTransportRecovery("tun2socks stopped", fullRestart = true)
                        return@launch
                    }

                    mode == AndroidConnectionMode.Proxy && !isLocalSocksPortOpen(socksListenPort) -> {
                        addLog("Watchdog: SOCKS port is not accepting connections")
                        requestTransportRecovery("SOCKS port unavailable", fullRestart = true)
                        return@launch
                    }
                }

                val upstream = findActiveUpstreamNetwork()
                if (upstream == null) {
                    addLog("Watchdog: no upstream network")
                    requestTransportRecovery("No upstream network", fullRestart = false)
                    return@launch
                }

                if (currentNetwork != upstream) {
                    val previousTransport = currentNetworkTransport
                    val nextTransport = upstream.transportOrNull()
                    updateUnderlyingNetwork(upstream)
                    if (isBenignWifiRefresh(previousTransport, nextTransport)) {
                        addLog("Watchdog: refreshed Wi-Fi upstream")
                        continue
                    }
                    addLog("Watchdog: upstream changed to ${getNetName(upstream)}")
                    requestTransportRecovery("Upstream network changed", fullRestart = false)
                    return@launch
                }

                if (mode == AndroidConnectionMode.Tun && isTunTrafficStalled()) {
                    addLog("Watchdog: TUN traffic has no upstream response")
                    // A core whose SOCKS port opened is reported as connected, and
                    // the port opens before the core has touched the server — so
                    // "connected but nothing loads" and "the exit is unreachable"
                    // look identical from here. The core knows which it is.
                    addLog(activeCoreDiagnostics())
                    requestTransportRecovery("TUN traffic stalled", fullRestart = false)
                    return@launch
                }

                val silentSince = silentLine?.read(currentTraffic(), System::currentTimeMillis)
                if (silentSince != null) {
                    // A phone that lost its network while it asked: the next
                    // round says so above.
                    if (findActiveUpstreamNetwork() == null) continue
                    addLog("Watchdog: the server left two questions unanswered")
                    addLog(activeCoreDiagnostics())
                    outage = silentSince
                    requestTransportRecovery("The server does not answer", fullRestart = false)
                    return@launch
                }
            }
        }
    }

    /**
     * The watch for a server that falls silent under a core that runs. None in
     * proxy mode, which counts no traffic, and none for a room: its engine
     * hears of its own losses, and a room under a large upload answers late.
     */
    private fun silentLine(mode: AndroidConnectionMode): SilentLine? {
        if (mode != AndroidConnectionMode.Tun || inRoom()) return null
        return SilentLine { OlcboxVpnState.channelProxy?.let { SilentLine.answersThrough(it) } ?: true }
    }

    /** Whether what runs is a room. One may be picked while the session goes by groups, over servers alone. */
    private fun inRoom(): Boolean =
        OlcboxVpnState.activeLocation?.kind == LocationKind.Olcrtc && OlcboxVpnState.groupsControl.value == null

    /**
     * The running core's account of itself, whichever core that is. An olcRTC
     * location runs neither, and saying so is the useful answer there rather than
     * an empty string that reads like a core with nothing to report.
     */
    private fun activeCoreDiagnostics(): String = engine.diagnostics()

    private fun cleanup(stopService: Boolean = true) {
        if (cleanupJob?.isActive == true) return

        val status = OlcboxVpnState.status.value
        if (status is VpnStatus.Disconnected &&
            vpnInterface == null &&
            !tun2socksToStop &&
            socksProxy == null &&
            cleanupJob?.isActive != true
        ) {
            if (stopService) endService()
            return
        }
        if (status is VpnStatus.Stopping && cleanupJob?.isActive == true) return

        val cleanupGeneration = ++generation
        startedBySystem = false
        setStatus(VpnStatus.Stopping)
        val cancelledStart = startupJob
        cancelledStart?.cancel()
        watchdogJob?.cancel()
        networkLossJob?.cancel()
        recoveryJob?.cancel()
        recoveryJob = null
        releaseWakeLock()

        unregisterNetworkMonitor()
        stopAuthenticatedSocksProxy()
        updateUnderlyingNetwork(null)
        unbindProcessFromNetwork()

        cleanupJob = scope.launch {
            try {
                stopVisibleVpnProcesses()
                if (generation == cleanupGeneration) {
                    setStatus(VpnStatus.Disconnected)
                    addLog("${activeModeLabel()} stopped")
                }

                stopMobileAndWait()
                resetRecoveryState()
                // The start this stop cancelled runs on until its next
                // suspension. It may have put up an interface or a tun2socks
                // after the pass above looked for them, or written a status
                // after the one above. Once it has ended, what it left is taken
                // down and the status is said again.
                withTimeoutOrNull(CANCELLED_START_WAIT_MS) { cancelledStart?.join() }
                if (generation == cleanupGeneration) {
                    if (vpnInterface != null || tun2socksToStop) stopVisibleVpnProcesses()
                    if (OlcboxVpnState.status.value !is VpnStatus.Disconnected) setStatus(VpnStatus.Disconnected)
                }
            } finally {
                if (stopService && generation == cleanupGeneration) endService()
            }
        }
    }

    /** Ends the service and takes its notice along, also one that a failed connect left behind ([endFailedSession]). */
    private fun endService() {
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIFICATION_ID)
        stopSelf()
    }

    private suspend fun stopVisibleVpnProcesses() {
        val tunThread = tun2socksThread
        stopAuthenticatedSocksProxy()
        stopTun2socks()
        // A core that serves the tun holds a descriptor of it: the interface goes
        // only once that one is closed too, and it has to be gone when this returns.
        if (engine.servesTunnel) stopMobile()
        cleanupVpnInterface()
        tunThread?.interrupt()
        // Forgotten only when the wait saw it end. A run that outlives the wait
        // is still the process's one run, and the next start has to find it.
        tun2socksRun.waited(tunThread, ended = waitForTun2socksStopped(tunThread))
        unbindProcessFromNetwork()
    }

    private suspend fun waitForTun2socksStopped(
        thread: Thread?,
        timeoutMs: Long = TUN2SOCKS_STOP_WAIT_MS
    ): Boolean {
        if (thread == null) return true
        val stopped = withTimeoutOrNull(timeoutMs) {
            while (thread.isAlive) {
                delay(SOCKS_RELEASE_POLL_MS)
            }
            true
        } ?: false
        if (!stopped) {
            addLog("tun2socks cleanup is still pending")
        }
        return stopped
    }

    private suspend fun stopTransportProcesses(
        closeTun: Boolean,
        waitForSocksPort: Boolean = true,
        stopMobileBeforeTun: Boolean = false
    ) {
        val tunThread = tun2socksThread
        stopAuthenticatedSocksProxy()
        if (stopMobileBeforeTun) {
            stopMobile()
        }
        stopTun2socks()
        if (closeTun) cleanupVpnInterface()
        tunThread?.interrupt()
        // As in stopVisibleVpnProcesses. Where nothing waits, nothing saw the
        // run end unless it already had.
        val ended = if (closeTun) waitForTun2socksStopped(tunThread) else tunThread?.isAlive != true
        tun2socksRun.waited(tunThread, ended)
        if (waitForSocksPort) {
            if (stopMobileBeforeTun) {
                waitForSocksPortReleased()
            } else {
                stopMobileAndWait()
            }
        } else if (!stopMobileBeforeTun) {
            stopMobile()
        }
        if (closeTun) {
            unbindProcessFromNetwork()
        }
    }

    private fun stopTun2socks() {
        if (nativeLibrariesLoaded && tun2socksStarted && tun2socksStopRequested.compareAndSet(false, true)) {
            runCatching { stopTun2socksNative() }
        }
    }

    private fun stopMobile() {
        // Whatever of the engine runs: the room client, a core (no-op if none does).
        coreHandover.coreChanged()
        engine.stop()
    }

    private fun stopAuthenticatedSocksProxy() {
        socksProxy?.stop()
        socksProxy = null
    }

    private suspend fun stopMobileAndWait() {
        val socksPort = socksListenPort
        stopMobile()
        waitForSocksPortReleased(socksPort)
    }

    private suspend fun waitForSocksPortReleased(
        port: Int = socksListenPort,
        timeoutMs: Long = SOCKS_RELEASE_TIMEOUT_MS
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!isLocalSocksPortOpen(port)) return
            delay(SOCKS_RELEASE_POLL_MS)
        }
        addLog("SOCKS port $port is still busy after stop")
    }

    private fun isLocalSocksPortOpen(port: Int): Boolean {
        return runCatching {
            Socket().use { socket ->
                socket.connect(
                    InetSocketAddress(socksConnectHost(), port),
                    SOCKET_CONNECT_TIMEOUT_MS
                )
            }
        }.isSuccess
    }

    private fun socksConnectHost(): String {
        return AndroidSocksProxySettings.connectHost(socksListenHost)
    }

    private fun handleRtcLine(line: String) {
        val lowerLine = line.lowercase()

        if (lowerLine.contains("ice connection state changed: connected") ||
            lowerLine.contains("peer connection state changed: connected") ||
            lowerLine.contains("socks5 server listening")
        ) {
            markRtcConnected()
            return
        }

        if (lowerLine.contains("ice connection state changed: failed") ||
            lowerLine.contains("peer connection state changed: failed")
        ) {
            noteRtcFailure(
                reason = "RTC failed",
                fullRestart = shouldRecreateTunnelOnRtcLoss(),
                threshold = RTC_FAILED_RECOVERY_THRESHOLD
            )
            return
        }

        if (lowerLine.contains("ice connection state changed: closed") ||
            lowerLine.contains("peer connection state changed: closed")
        ) {
            noteRtcFailure(
                reason = "RTC closed",
                fullRestart = shouldRecreateTunnelOnRtcLoss(),
                threshold = RTC_CLOSED_RECOVERY_THRESHOLD
            )
            return
        }

        if (lowerLine.contains("network is unreachable") ||
            lowerLine.contains("use of closed network connection") ||
            lowerLine.contains("read/write on closed pipe")
        ) {
            noteRtcFailure(
                reason = "RTC network path is closed",
                fullRestart = false,
                threshold = RTC_IO_ERROR_RECOVERY_THRESHOLD
            )
        }
    }

    private fun markRtcConnected() {
        lastRtcConnectedAtMs = System.currentTimeMillis()
        lastRtcFailureAtMs = 0L
        rtcFailureCount = 0
    }

    private fun resetRtcHealthState() {
        lastRtcConnectedAtMs = System.currentTimeMillis()
        lastRtcFailureAtMs = 0L
        rtcFailureCount = 0
    }

    private fun noteRtcFailure(
        reason: String,
        fullRestart: Boolean,
        threshold: Int
    ) {
        if (OlcboxVpnState.status.value !is VpnStatus.Connected) return

        val now = System.currentTimeMillis()
        if (now - lastRtcConnectedAtMs < RTC_RECOVERY_GRACE_MS) return

        rtcFailureCount = if (now - lastRtcFailureAtMs <= RTC_FAILURE_WINDOW_MS) {
            rtcFailureCount + 1
        } else {
            1
        }
        lastRtcFailureAtMs = now

        if (rtcFailureCount >= threshold) {
            requestTransportRecovery(reason, fullRestart)
        }
    }

    private fun isTunTrafficStalled(): Boolean {
        val stats = readTunnelStats() ?: return false
        val previous = watchdogTunStats
        watchdogTunStats = stats

        if (previous == null) return false

        val txDelta = stats.txPackets - previous.txPackets
        val rxDelta = stats.rxPackets - previous.rxPackets
        if (txDelta >= WATCHDOG_STALLED_TX_PACKET_DELTA && rxDelta <= 0L && isActiveTransportRunning()) {
            watchdogStalledSamples++
        } else if (rxDelta > 0L || txDelta <= 0L) {
            watchdogStalledSamples = 0
        }

        return watchdogStalledSamples >= WATCHDOG_STALLED_SAMPLE_LIMIT
    }

    /** The counters of whoever reads the tun: the core that serves it, else tun2socks. */
    private fun readTunnelStats(): TunnelStats? {
        val byCore = engine.servesTunnel
        if (!byCore && (!nativeLibrariesLoaded || !tun2socksStarted)) return null
        return runCatching {
            val values = (if (byCore) engine.tunnelStats() else getTun2socksStatsNative()) ?: return null
            if (values.size < 4) return null
            TunnelStats(
                txPackets = values[0],
                txBytes = values[1],
                rxPackets = values[2],
                rxBytes = values[3]
            )
        }.getOrNull()
    }

    /**
     * What the tun has carried, for the screen that asks once a second
     * ([OlcboxVpnState.trafficReader]). Null in proxy mode, which has no
     * tun, and whenever the figures could not be read.
     *
     * The same figures the stall watchdog reads, on the screen's clock instead
     * of the watchdog's: published from there they moved every fifteen
     * seconds, and the chart drew fifteen seconds of traffic as one.
     */
    private fun currentTraffic(): TrafficCounters? =
        readTunnelStats()?.let { TrafficCounters(bytesIn = it.rxBytes, bytesOut = it.txBytes) }

    private fun requestTransportRecovery(
        reason: String,
        fullRestart: Boolean,
        delayMs: Long = 0L,
        setReconnectingImmediately: Boolean = true
    ) {
        val status = OlcboxVpnState.status.value
        if (status !is VpnStatus.Connected && status !is VpnStatus.Reconnecting) return

        val recoveryGeneration = generation
        if (delayMs <= 0L &&
            recoveryRequestedForGeneration == recoveryGeneration &&
            recoveryJob?.isActive == true
        ) {
            return
        }

        recoveryJob?.cancel()
        if (setReconnectingImmediately && status is VpnStatus.Connected) {
            setStatus(VpnStatus.Reconnecting)
            updateNotification(NotificationText.Reconnecting)
        }

        recoveryJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            if (generation != recoveryGeneration) return@launch
            val currentStatus = OlcboxVpnState.status.value
            if (currentStatus !is VpnStatus.Connected && currentStatus !is VpnStatus.Reconnecting) {
                return@launch
            }

            recoveryRequestedForGeneration = recoveryGeneration
            if (setReconnectingImmediately && currentStatus is VpnStatus.Connected) {
                setStatus(VpnStatus.Reconnecting)
                updateNotification(NotificationText.Reconnecting)
            }

            addLog("$reason; reconnecting transport")
            recoveryJob = null
            startTunnel(isMigration = true, forceFullRestart = fullRestart)
        }
    }

    private fun refreshWakeLock(force: Boolean = false) {
        val lock = wakeLock ?: return
        val now = System.currentTimeMillis()
        if (!force &&
            lock.isHeld &&
            now - lastWakeLockRefreshAtMs < WAKE_LOCK_REFRESH_INTERVAL_MS
        ) {
            return
        }

        runCatching {
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
            lastWakeLockRefreshAtMs = now
        }.onFailure {
            Log.w(TAG, "Failed to refresh VPN wake lock", it)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }.onFailure {
            Log.w(TAG, "Failed to release VPN wake lock", it)
        }
        lastWakeLockRefreshAtMs = 0L
    }

    private fun scheduleTransportRetry(
        requestedGeneration: Long,
        reason: String,
        baseDelayMs: Long = RECONNECT_RETRY_BASE_DELAY_MS
    ) {
        val delayMs = nextReconnectRetryDelay(baseDelayMs)
        recoveryJob?.cancel()
        recoveryJob = scope.launch {
            addLog("Retrying transport after $reason in ${delayMs / 1_000}s")
            delay(delayMs)
            if (generation != requestedGeneration) return@launch
            if (OlcboxVpnState.status.value !is VpnStatus.Reconnecting) return@launch

            recoveryJob = null
            startTunnel(isMigration = true)
        }
    }

    private fun nextReconnectRetryDelay(baseDelayMs: Long): Long {
        val multiplier = 1L shl reconnectAttempt.coerceAtMost(MAX_RECONNECT_BACKOFF_POWER)
        reconnectAttempt++
        return (baseDelayMs * multiplier).coerceAtMost(RECONNECT_RETRY_MAX_DELAY_MS)
    }

    private fun resetRecoveryState() {
        outage = null
        recoveryRequestedForGeneration = 0L
        reconnectAttempt = 0
        recoveryJob?.cancel()
        recoveryJob = null
    }

    private fun shouldRecreateTunnelOnRtcLoss(): Boolean {
        return connectionMode == AndroidConnectionMode.Tun
    }

    private fun cleanupVpnInterface() {
        runCatching { vpnInterface?.close() }
        vpnInterface = null
        // The session ends with its interface: the next one draws its own port.
        sessionCorePort.release()
        bridgeTarget = null
        tunSpec = null
        sessionVerified = false
    }

    private fun canReconnectTransportInPlace(): Boolean {
        return when (connectionMode) {
            // In place means behind a core that has the interface, or behind a
            // tun2socks that is alive, has not been told to stop, and points at
            // the transport that runs. One that failed to follow the transport
            // is still a live thread.
            AndroidConnectionMode.Tun -> vpnInterface?.let { pfd ->
                if (engine.servesTunnel) {
                    !coreHandover.isDue(pfd) && isActiveTransportRunning()
                } else {
                    !TunnelBridge.needsRestart(
                        running = bridgeTarget,
                        alive = tun2socksThread?.isAlive == true,
                        stopping = tun2socksStopRequested.get(),
                        wanted = currentBridgeTarget()
                    )
                }
            } ?: false
            AndroidConnectionMode.Proxy -> isActiveTransportRunning()
        }
    }

    /**
     * Whether the transport that is supposed to be carrying traffic is still alive.
     *
     * The core and the olcRTC client run in this process. Everything here was
     * written when olcRTC was the only transport and asked the engine's
     * `isRunning()` directly — which is false whenever a core is the active
     * transport, so the watchdog declared every core connection dead fifteen
     * seconds after it came up and restarted it, forever.
     */
    private fun isActiveTransportRunning(): Boolean = engine.isTransportRunning()

    private fun activeTransportLabel(): String =
        if (activeCorePort != null) "core transport" else "olcRTC"

    private fun shouldRestartForStartCommand(): Boolean {
        return when (OlcboxVpnState.status.value) {
            VpnStatus.Connected,
            VpnStatus.Connecting,
            VpnStatus.Reconnecting,
            VpnStatus.Stopping -> true
            VpnStatus.Disconnected,
            is VpnStatus.Error -> false
        } ||
            startupJob?.isActive == true ||
            cleanupJob?.isActive == true ||
            vpnInterface != null ||
            tun2socksThread != null ||
            socksProxy != null ||
            isActiveTransportRunning()
    }

    private fun registerNetworkMonitor() {
        if (isCallbackRegistered) return
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            connectivityManager.registerNetworkCallback(request, networkCallback)
            isCallbackRegistered = true
            addLog("Network monitor registered")
        } catch (e: Exception) {
            Log.e(TAG, "Network monitor failed", e)
        }
    }

    private fun findActiveUpstreamNetwork(): Network? {
        val active = connectivityManager.activeNetwork
        val candidates = connectivityManager.allNetworks.mapNotNull { network ->
            val caps = connectivityManager.getNetworkCapabilities(network) ?: return@mapNotNull null
            if (!caps.isUsableUpstream()) return@mapNotNull null
            network to UpstreamCandidate(
                isActive = network == active,
                isValidated = caps.isValidatedUpstream(),
                transport = caps.upstreamTransport()
            )
        }
        val selectedIndex = UpstreamNetworkSelector.selectIndex(candidates.map { it.second }) ?: return null
        return candidates[selectedIndex].first
    }

    private fun NetworkCapabilities.isUsableUpstream(): Boolean {
        return !hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun NetworkCapabilities.isValidatedUpstream(): Boolean {
        return isUsableUpstream() &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun NetworkCapabilities.upstreamTransport(): UpstreamTransport {
        return when {
            hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> UpstreamTransport.Wifi
            hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> UpstreamTransport.Cellular
            else -> UpstreamTransport.Other
        }
    }

    private fun updateUnderlyingNetwork(network: Network?) {
        currentNetwork = network
        currentNetworkTransport = network?.transportOrNull()
        if (connectionMode == AndroidConnectionMode.Tun || vpnInterface != null) {
            setUnderlyingNetworks(if (network != null) arrayOf(network) else null)
        }
        if (network != null) engine.underlyingNetworkChanged(network)
    }

    /**
     * The engine's resolver list for [network]: its DNS servers as the system
     * lists them, then the public operator. See [UpstreamDns].
     */
    private fun upstreamDnsList(network: Network?): String {
        val servers = network
            ?.let { connectivityManager.getLinkProperties(it)?.dnsServers }
            ?.map { it.hostAddress ?: "" }
            .orEmpty()
        addLog("Resolvers from ${network?.let { getNetName(it) } ?: "no network"}: ${servers.size}")
        return UpstreamDns.list(servers)
    }

    /** [routingFor] by the settings as they are kept now, which are the session's from here on. */
    private suspend fun routingNow(upstream: Network?): Routing {
        val stored = storedBundle()
        val active = stored.locations.firstOrNull { it.storageId == stored.activeLocationId }
        val settings = stored.tunnelRouting(active, ready = providerSets::ready)
        providerRoutingLog = stored.providerRoutingLogLine(active, settings)
        routingSettings = settings
        return routingFor(upstream)
    }

    /**
     * What the builders get for [routingSettings]: the rules and the network's
     * resolvers for direct names.
     */
    private suspend fun routingFor(upstream: Network?): Routing {
        // Android itself blocks IPv6 at the VpnService boundary.
        // Global with no rules of the user's writes no rule files and hands the
        // engine no rules.
        if (!routingSettings.needsRules) return Routing.Global

        val dir = File(filesDir, RULE_SETS_DIR).apply { mkdirs() }
        val routing = routingSettings.toRules(
            ruleSetDir = dir.absolutePath,
            // Use the resolver supplied by the active physical network. This
            // preserves captive portals, private DNS and carrier-specific RU
            // answers. DirectDns.Servers supplies the public fallback only
            // when Android reports no usable resolver.
            directDns = DirectDns.Servers(upstreamDnsAddresses(upstream))
        )
        val own = routing.custom.direct.size + routing.custom.tunnel.size
        val whose = if (providerRoutingLog == null) "of the user's" else "of the user's and the list's"
        addLog("Routing: ${routingSettings.logSummary()}" + if (own > 0) ", $own rules $whose" else "")
        providerRoutingLog?.let { addLog(it) }
        return routing
    }

    /** The active physical network's resolvers, before the VPN replaces DNS. */
    private fun upstreamDnsAddresses(network: Network?): List<String> =
        network?.let { connectivityManager.getLinkProperties(it)?.dnsServers }
            ?.mapNotNull { it.hostAddress }
            .orEmpty()

    private fun Network.transportOrNull(): UpstreamTransport? {
        val caps = connectivityManager.getNetworkCapabilities(this) ?: return null
        if (!caps.isUsableUpstream()) return null
        return caps.upstreamTransport()
    }

    private fun isBenignWifiRefresh(
        previousTransport: UpstreamTransport?,
        nextTransport: UpstreamTransport?
    ): Boolean {
        return previousTransport == UpstreamTransport.Wifi &&
            nextTransport == UpstreamTransport.Wifi
    }

    private fun bindProcessToNetwork(network: Network?, successLog: String? = null) {
        try {
            connectivityManager.bindProcessToNetwork(network)
            if (successLog != null) addLog(successLog)
        } catch (e: Exception) {
            Log.w(TAG, "bindProcessToNetwork failed", e)
        }
    }

    private fun unbindProcessFromNetwork() {
        bindProcessToNetwork(null)
    }

    private fun getNetName(network: Network): String {
        val caps = connectivityManager.getNetworkCapabilities(network)
        return if (caps != null) getNetName(caps) else "Other"
    }

    private fun getNetName(caps: NetworkCapabilities): String = when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
        else -> "Other"
    }

    private fun shouldKeepProcessBound(network: Network): Boolean {
        val caps = connectivityManager.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }

    private fun startForeground() {
        createChannel()
        shown = Shown(NotificationText.Connecting)
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(shown),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
        )
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            "Ghostlane VPN",
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = words(NotificationText.ChannelDescription)
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
    }

    private fun updateNotification(text: NotificationText) = show(Shown(text))

    private fun showConnected() {
        val name = serverName.trim()
        show(
            when {
                name.isNotEmpty() -> Shown(NotificationText.ConnectedTo, name)
                connectionMode == AndroidConnectionMode.Proxy -> Shown(NotificationText.ProxyConnected)
                else -> Shown(NotificationText.VpnConnected)
            }
        )
    }

    private fun show(content: Shown) {
        shown = content
        notify(buildNotification(content))
    }

    private fun notify(notification: Notification) {
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .notify(NOTIFICATION_ID, notification)
    }

    /** What the notification says: a sentence of ours, with a name in it, or a text already translated. */
    private data class Shown(
        val text: NotificationText? = null,
        val name: String = "",
        val literal: String = ""
    )

    @Volatile
    private var shown = Shown(NotificationText.Connecting)

    /** Read once when the service is created; until then the notification says the English ones. */
    @Volatile
    private var notificationWords: Map<NotificationText, String> = emptyMap()

    private fun words(text: NotificationText): String = notificationWords[text] ?: text.english

    private fun loadNotificationWords() {
        scope.launch {
            notificationWords = NotificationText.entries.associateWith { resourceString(it.resource) }
            // What is on the shade already was said in English.
            withContext(Dispatchers.Main) {
                if (OlcboxVpnState.status.value.let {
                        it !is VpnStatus.Disconnected && it !is VpnStatus.Error && it !is VpnStatus.Stopping
                    }) {
                    createChannel()
                    show(shown)
                }
            }
        }
    }

    /** [over]: the connect has failed and nothing runs, so the notice can be swiped away. */
    private fun buildNotification(content: Shown, over: Boolean = false): Notification {
        val body = content.text?.let { words(it).replace("%1\$s", content.name) } ?: content.literal
        val builder = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
            .setContentTitle(
                if (connectionMode == AndroidConnectionMode.Proxy) words(NotificationText.ProxyTitle) else "Ghostlane VPN"
            )
            .setContentText(body)
            // The longer sentences are cut to one line without it.
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setSmallIcon(R.drawable.ic_stat_ghostlane)
            .setColor(NOTIFICATION_COLOR)
            .setOngoing(!over)
            .setAutoCancel(over)
            .setContentIntent(getAppPendingIntent())
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (!over) {
            val stop = PendingIntent.getService(
                this,
                0,
                Intent(this, OlcboxVpnService::class.java).apply { action = ACTION_STOP_VPN },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(
                NotificationCompat.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, words(NotificationText.Stop), stop)
                    // From a locked phone, off asks for the unlock (Android 12 on).
                    .setAuthenticationRequired(true)
                    .build()
            )
        }
        return builder.build()
    }

    private fun getAppPendingIntent(): PendingIntent {
        return PendingIntent.getActivity(
            this,
            0,
            packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /** [hold]: why a [VpnStatus.Reconnecting] holds with nothing behind it, see OlcboxVpnState.setStatus. */
    private fun setStatus(status: VpnStatus, hold: TunnelHold? = null) {
        // The first verified connection is where a tun session begins: from
        // here its interface is held (TunnelSession.holdsInterface).
        if (status is VpnStatus.Connected && connectionMode == AndroidConnectionMode.Tun && vpnInterface != null) {
            sessionVerified = true
        }
        if (status is VpnStatus.Connected) engine.connected()
        if (status is VpnStatus.Connected) {
            val (username, password) = upstreamLogin()
            OlcboxVpnState.channelProxy = org.olcbox.app.data.repository.SubscriptionFetchProxy(
                AndroidSocksProxySettings.connectHost(socksListenHost), activeCorePort ?: socksListenPort,
                username,
                password
            )
        } else {
            OlcboxVpnState.channelProxy = null
        }
        // Retire pooled sockets on migration as well as stop: they must not
        // carry a measurement from the previous network into the new session.
        if (status is VpnStatus.Connected && OlcboxVpnState.channelProbe == null) {
            OlcboxVpnState.channelProbe = org.olcbox.app.net.ChannelLatency.Session(OlcboxVpnState.channelProxy)
        } else if (status !is VpnStatus.Connected) {
            OlcboxVpnState.channelProbe?.close()
            OlcboxVpnState.channelProbe = null
        }
        OlcboxVpnState.setStatus(status, hold)
        publishSystemVpnMode(status)
    }

    /**
     * Android's always-on and lockdown, for the settings row. Only this service
     * can ask, only on Android 10 and later, and only while it runs: once it has
     * stopped the answer is withdrawn rather than remembered, because the user
     * may change the setting before the next connect.
     */
    private fun publishSystemVpnMode(status: VpnStatus) {
        val running = status !is VpnStatus.Disconnected && status !is VpnStatus.Error
        val mode = if (running && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { SystemVpnMode(alwaysOn = isAlwaysOn, lockdown = isLockdownEnabled) }.getOrNull()
        } else {
            null
        }
        OlcboxVpnState.setSystemVpnMode(mode)
    }

    private fun activeModeLabel(): String {
        return when (connectionMode) {
            AndroidConnectionMode.Tun -> "VPN"
            AndroidConnectionMode.Proxy -> "Proxy"
        }
    }

    private class AuthenticatedSocksProxy(
        private val listenPort: Int,
        private val backendPort: Int,
        private val username: String,
        private val password: String,
        private val log: (String) -> Unit
    ) {
        @Volatile
        private var stopped = false
        @Volatile
        private var serverSocket: ServerSocket? = null
        private var acceptThread: Thread? = null
        private val sockets = mutableSetOf<Socket>()

        val isRunning: Boolean
            get() = !stopped && serverSocket?.isClosed == false && acceptThread?.isAlive == true

        fun start() {
            stopped = false
            val server = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(AndroidSocksProxySettings.DEFAULT_HOST, listenPort))
            }
            serverSocket = server
            acceptThread = thread(name = "OlcboxSocksProxy", isDaemon = true) {
                acceptLoop(server)
            }
            log("SOCKS proxy listening on ${AndroidSocksProxySettings.DEFAULT_HOST}:$listenPort")
        }

        fun stop() {
            stopped = true
            runCatching { serverSocket?.close() }
            synchronized(sockets) {
                sockets.forEach { socket -> runCatching { socket.close() } }
                sockets.clear()
            }
            acceptThread?.interrupt()
            acceptThread = null
            serverSocket = null
        }

        private fun acceptLoop(server: ServerSocket) {
            while (!stopped) {
                val client = runCatching { server.accept() }
                    .onFailure { if (!stopped) log("SOCKS proxy accept failed: ${it.message}") }
                    .getOrNull() ?: continue

                synchronized(sockets) { sockets.add(client) }
                thread(name = "OlcboxSocksProxyClient", isDaemon = true) {
                    try {
                        handleClient(client)
                    } finally {
                        synchronized(sockets) { sockets.remove(client) }
                        runCatching { client.close() }
                    }
                }
            }
        }

        private fun handleClient(client: Socket) {
            val clientIn = DataInputStream(client.getInputStream())
            val clientOut = DataOutputStream(client.getOutputStream())
            if (!authenticate(clientIn, clientOut)) return

            Socket().use { backend ->
                backend.connect(
                    InetSocketAddress(AndroidSocksProxySettings.DEFAULT_HOST, backendPort),
                    SOCKET_CONNECT_TIMEOUT_MS
                )
                val backendIn = DataInputStream(backend.getInputStream())
                val backendOut = DataOutputStream(backend.getOutputStream())

                backendOut.write(byteArrayOf(SOCKS_VERSION, 0x01, SOCKS_METHOD_USERNAME_PASSWORD))
                backendOut.flush()

                if (backendIn.readUnsignedByte() != SOCKS_VERSION.toInt()) return
                if (backendIn.readUnsignedByte() != SOCKS_METHOD_USERNAME_PASSWORD.toInt()) return

                val userBytes = username.toByteArray()
                val passBytes = password.toByteArray()

                backendOut.write(SOCKS_AUTH_VERSION.toInt())
                backendOut.write(userBytes.size)
                backendOut.write(userBytes)
                backendOut.write(passBytes.size)
                backendOut.write(passBytes)
                backendOut.flush()

                if (backendIn.readUnsignedByte() != SOCKS_AUTH_VERSION.toInt()) return
                if (backendIn.readUnsignedByte() != 0x00) return // 0x00 - успешно

                val c2b = relay(client, backend, "client-to-backend")
                val b2c = relay(backend, client, "backend-to-client")
                c2b.join()
                runCatching { backend.close() }
                runCatching { client.close() }
                b2c.join(RELAY_JOIN_TIMEOUT_MS)
            }
        }

        private fun authenticate(input: DataInputStream, output: DataOutputStream): Boolean {
            if (input.readUnsignedByte() != SOCKS_VERSION.toInt()) return false
            val methodCount = input.readUnsignedByte()
            var supportsPassword = false
            repeat(methodCount) {
                if (input.readUnsignedByte() == SOCKS_METHOD_USERNAME_PASSWORD.toInt()) {
                    supportsPassword = true
                }
            }
            if (!supportsPassword) {
                output.write(byteArrayOf(SOCKS_VERSION, SOCKS_METHOD_NO_ACCEPTABLE))
                output.flush()
                return false
            }

            output.write(byteArrayOf(SOCKS_VERSION, SOCKS_METHOD_USERNAME_PASSWORD))
            output.flush()

            if (input.readUnsignedByte() != SOCKS_AUTH_VERSION.toInt()) return false
            val userBytes = ByteArray(input.readUnsignedByte())
            input.readFully(userBytes)
            val passwordBytes = ByteArray(input.readUnsignedByte())
            input.readFully(passwordBytes)

            val accepted = userBytes.decodeToString() == username &&
                passwordBytes.decodeToString() == password
            output.write(byteArrayOf(SOCKS_AUTH_VERSION, if (accepted) 0x00 else 0x01))
            output.flush()
            return accepted
        }

        private fun relay(from: Socket, to: Socket, name: String): Thread {
            return thread(name = "OlcboxSocksRelay-$name", isDaemon = true) {
                runCatching {
                    from.getInputStream().copyTo(to.getOutputStream(), RELAY_BUFFER_SIZE)
                }
                runCatching { to.shutdownOutput() }
                runCatching { from.shutdownInput() }
            }
        }

        private companion object {
            const val SOCKS_VERSION: Byte = 0x05
            const val SOCKS_AUTH_VERSION: Byte = 0x01
            const val SOCKS_METHOD_NO_AUTH: Byte = 0x00
            const val SOCKS_METHOD_USERNAME_PASSWORD: Byte = 0x02
            const val SOCKS_METHOD_NO_ACCEPTABLE: Byte = 0xFF.toByte()
            const val SOCKET_CONNECT_TIMEOUT_MS = 1_000
            const val RELAY_BUFFER_SIZE = 16 * 1024
            const val RELAY_JOIN_TIMEOUT_MS = 500L
        }
    }

    companion object {
        /**
         * The native tunnel run of this process. Here and not in the service:
         * a run that has not returned when its service is destroyed is found
         * by the next instance, which would otherwise start a second hev
         * beside it.
         */
        private val tun2socksRun = NativeTunnelRun()

        /** Numbers the runs that ask about their flows (olcbox_flow_gate.h). */
        private val flowRuns = AtomicLong()

        @Volatile
        private var nativeLibrariesLoaded = false
        private var nativeLibrariesLoadError: Throwable? = null
        private val nativeLibrariesLock = Any()

        private fun ensureNativeLibrariesLoaded(): Boolean {
            if (nativeLibrariesLoaded) return true
            nativeLibrariesLoadError?.let { return false }

            return synchronized(nativeLibrariesLock) {
                if (nativeLibrariesLoaded) {
                    true
                } else {
                    try {
                        System.loadLibrary("hev-socks5-tunnel")
                        System.loadLibrary("olcbox_tun2socks")
                        nativeLibrariesLoaded = true
                        true
                    } catch (e: UnsatisfiedLinkError) {
                        nativeLibrariesLoadError = e
                        Log.e(TAG, "Failed to load native tun2socks libraries", e)
                        false
                    }
                }
            }
        }

        const val ACTION_START_VPN = OlcboxVpnActions.ACTION_START_VPN
        const val ACTION_STOP_VPN = OlcboxVpnActions.ACTION_STOP_VPN

        private const val LOCAL_SOCKS_PORT_BASE = 10818
        private const val LOCAL_SOCKS_PORT_MAX = 10858
        private const val MOBILE_READY_TIMEOUT_MS = 25_000L
        private const val PREVIOUS_STOP_WAIT_MS = 12_000L
        private const val TUN2SOCKS_STOP_WAIT_MS = 1_000L
        private const val TUN2SOCKS_RESTART_WAIT_MS = 5_000L
        private const val CANCELLED_START_WAIT_MS = 3_000L

        private const val TUNNEL_HANDOFF_DELAY_MS = 300L
        private const val NETWORK_LOSS_GRACE_MS = 2_500L
        private const val NETWORK_STABILITY_GRACE_MS = UpstreamSettling.USUAL_MS
        private const val WATCHDOG_INTERVAL_MS = 15_000L
        private const val EXPIRY_CHECK_INTERVAL_MS = 60 * 60 * 1000L
        private const val WATCHDOG_STALLED_TX_PACKET_DELTA = 8L
        private const val WATCHDOG_STALLED_SAMPLE_LIMIT = 3
        private const val RTC_RECOVERY_GRACE_MS = 2_500L
        private const val RTC_FAILURE_WINDOW_MS = 6_000L
        private const val RTC_FAILED_RECOVERY_THRESHOLD = 1
        private const val RTC_CLOSED_RECOVERY_THRESHOLD = 2
        private const val RTC_IO_ERROR_RECOVERY_THRESHOLD = 3
        private const val RECONNECT_RETRY_BASE_DELAY_MS = 4_000L
        private const val NETWORK_RETRY_BASE_DELAY_MS = 8_000L
        private const val RECONNECT_RETRY_MAX_DELAY_MS = 30_000L
        private const val MAX_RECONNECT_BACKOFF_POWER = 3
        private const val SOCKS_RELEASE_TIMEOUT_MS = 2_500L
        private const val SOCKS_RELEASE_QUICK_TIMEOUT_MS = 500L
        private const val SOCKS_RELEASE_POLL_MS = 100L
        private const val SOCKET_CONNECT_TIMEOUT_MS = 150
        private const val WAKE_LOCK_REFRESH_INTERVAL_MS = 30_000L
        private const val WAKE_LOCK_TIMEOUT_MS = 2 * 60 * 1000L
        private const val SYSTEM_DOWNLOADER_PACKAGE = "com.android.providers.downloads"
        private const val REFUSED_FLOW_LOG =
            "Split tunneling: refused a connection whose app Android does not name"

        /** Under filesDir, so a cache sweep cannot take the lists out from under a running core. */
        private const val RULE_SETS_DIR = "rulesets"

        private const val TUN_IPV4_ADDRESS = "10.0.88.88"
        private const val IPV4_PREFIX_LENGTH = 24
        private const val NOTIFICATION_CHANNEL_ID = "olcbox_vpn"
        private const val NOTIFICATION_ID = 100
        private const val NOTIFICATION_COLOR = 0xFFB5F23D.toInt()
        private const val TAG = "OlcboxVpnService"

        private fun addLog(msg: String) {
            OlcboxVpnState.addLog(msg)
        }
    }
}

private fun TunnelHold.notification(): NotificationText = when (this) {
    TunnelHold.NoLocation -> NotificationText.NoLocation
    TunnelHold.NonePicked -> NotificationText.NoServerPicked
}
