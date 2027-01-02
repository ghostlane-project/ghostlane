package org.olcbox.app.vpn.service.engine

import android.content.Context
import android.net.Network
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.TransportProbe
import org.olcbox.app.net.core.GroupsCore
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.GroupsSession
import org.olcbox.app.vpn.service.NotificationText
import org.olcbox.app.vpn.AndroidConnectionMode
import org.olcbox.app.vpn.FlowQuestion
import org.olcbox.app.vpn.SessionPort
import org.olcbox.app.vpn.VpnStatus

/**
 * The seam between the VpnService and whatever carries the transport: the
 * service owns the tun, the bridge in front of a room's SOCKS port, the
 * network callbacks and the status; a session owns the engine. The service
 * asks a session and never names an engine's own classes.
 *
 * The service holds the one session, [RustEngineSession]: the gomobile olcRTC
 * runtime and the sing-box and Xray child processes are gone from the app.
 */
internal interface EngineSession {
    /** Hands the engine the service's socket protector and log sink; safe to repeat. */
    fun installCallbacks()

    /**
     * Starts the transport for [location] on [upstream] and waits until its SOCKS
     * port answers. Leaves [EngineHost.activeCorePort] and [EngineHost.activeCoreLogin]
     * saying where the bridge must point. False when the start failed or was
     * superseded; with [setErrorOnFailure] the failure becomes the status.
     */
    suspend fun start(
        location: LocationConfig,
        upstream: Network,
        requestedGeneration: Long,
        setErrorOnFailure: Boolean
    ): Boolean

    /** Stops whatever of the engine runs; a no-op when nothing does. Never throws. */
    fun stop()

    /** Whether the transport that should be carrying traffic is alive. */
    fun isTransportRunning(): Boolean

    /** The running core's own account of itself, for the log. */
    fun diagnostics(): String

    /**
     * The upstream network changed under a connected session. True when the
     * engine deals with it by itself and the service must not restart the line.
     * It waits [settleMs] before it does ([org.olcbox.app.vpn.UpstreamSettling]).
     */
    fun networkChanged(settleMs: Long): Boolean

    /** The service was told its underlying network: the engine re-points what follows it. */
    fun underlyingNetworkChanged(network: Network)

    /** The system's memory signal (ComponentCallbacks2 levels). */
    fun trimMemory(level: Int)

    /** The tunnel was verified and the status became Connected. */
    fun connected()

    /**
     * Whether what runs is a core line that serves the tun itself, once handed it
     * ([serveTunnel]); otherwise hev stands in front of the engine's SOCKS port.
     */
    val servesTunnel: Boolean

    /** Hands the core the tun behind [fd], of packets up to [mtu] bytes. Throws with the reason. */
    fun serveTunnel(fd: Int, mtu: Int)

    /** What the tun the core serves has carried, in hev's order; null when the core serves none. */
    fun tunnelStats(): LongArray?

    /** The lane hev carries UDP on towards the engine's SOCKS port: "udp" or "tcp". */
    fun hevUdpLane(): String

    /** Starts a candidate line's own core for a probe, beside the session's. */
    val probeStarter: TransportProbe.Starter
}

/**
 * What a session needs of the service. The service implements it over its own
 * state, so a session's code reads as it did when it was the service's.
 */
internal interface EngineHost {
    val context: Context
    val scope: CoroutineScope
    val generation: Long
    val connectionMode: AndroidConnectionMode
    val socksListenHost: String
    val socksListenPort: Int
    val socksUsername: String
    val socksPassword: String
    val verboseDebugLogs: Boolean
    val routingSettings: RoutingSettings

    /**
     * Who the core is to refuse on the tun it serves, asked of each flow; null when
     * the interface leaves no app out.
     */
    fun flowAdmission(): ((FlowQuestion) -> Boolean)?

    /** The SOCKS port the bridge targets when a core is active (null: the olcRTC port). */
    var activeCorePort: Int?

    /** The login that port demands (null: none). */
    var activeCoreLogin: SocksLogin?
    val sessionCorePort: SessionPort

    /** How long a core's SOCKS port may take to answer. */
    val coreReadyTimeoutMs: Long
    val socksReleaseQuickTimeoutMs: Long

    /** Bumps whenever the stored locations change. */
    val storedLocationsChanges: Flow<Long>

    fun protect(fd: Int): Boolean
    fun addLog(msg: String)
    fun handleRtcLine(line: String)
    fun resetRtcHealthState()
    fun markRtcConnected()
    fun setStatus(status: VpnStatus)
    fun updateNotification(text: NotificationText)
    suspend fun routingFor(upstream: Network?): Routing
    fun upstreamDnsList(network: Network?): String
    fun upstreamDnsAddresses(network: Network?): List<String>
    fun bindProcessToNetwork(network: Network?, successLog: String?)
    fun unbindProcessFromNetwork()
    fun getNetName(network: Network): String
    fun shouldKeepProcessBound(network: Network): Boolean
    fun isLocalSocksPortOpen(port: Int): Boolean
    suspend fun waitForSocksPortOpen(port: Int, timeoutMs: Long): Boolean
    suspend fun waitForSocksPortReleased(port: Int, timeoutMs: Long)
    fun freeLoopbackPort(): Int

    /** Stops the session's transport and waits for the SOCKS port to be free. */
    suspend fun stopTransportAndWait()
    suspend fun deviceHwid(): String?
    suspend fun storedBundle(): LocationBundleV4
    /** What the session is started from when it goes by its list's rules; null when by a server. */
    suspend fun groupsLaunch(): GroupsLaunch?
    /** The names of the apps behind a connection of the core's; empty where Android does not say. */
    fun appsOf(question: FlowQuestion): List<String>
    /** What the screens steer the running session with; all null when it has no groups any more. */
    fun publishGroups(
        launch: GroupsLaunch?, session: GroupsSession?, core: GroupsCore?, write: (suspend (GroupsLaunch) -> GroupsSession)? = null
    )

    /** [routingFor] by the settings as they are kept now, which the session then has: for new rules while it runs. */
    suspend fun routingNow(upstream: Network?): Routing
    fun requestTransportRecovery(reason: String, fullRestart: Boolean)
}
