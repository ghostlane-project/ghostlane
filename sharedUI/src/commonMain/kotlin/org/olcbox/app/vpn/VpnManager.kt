package org.olcbox.app.vpn

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import org.olcbox.app.net.core.GroupsControl
import org.olcbox.app.data.model.ListGroupsLimits
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.repository.SubscriptionFetchProxy

/** Bytes carried by the current session, as the platform counts them. */
data class TrafficCounters(val bytesIn: Long, val bytesOut: Long)

sealed class VpnStatus {
    object Disconnected : VpnStatus()
    object Connecting : VpnStatus()
    object Connected : VpnStatus()
    object Reconnecting : VpnStatus()
    object Stopping : VpnStatus()
    data class Error(val message: String) : VpnStatus()
}

interface VpnManager {
    val logs: StateFlow<List<String>>
    val status: StateFlow<VpnStatus>
    val isConnected: StateFlow<Boolean>

    /**
     * Things the tunnel did on its own that the person should be told about,
     * as one-off sentences ready for the screen.
     *
     * Today there is one: a session over UDP moved to a TCP transport because
     * the carrier was killing its UDP (#27). The log records it too, but a
     * change the app makes to the user's own choice has to be visible without
     * opening the log. Empty where a platform has nothing to say.
     */
    val notices: SharedFlow<String> get() = MutableSharedFlow()

    /**
     * Why the tunnel holds with nothing behind it, while it does (its status
     * is then [VpnStatus.Reconnecting]), or null. Only Android's service holds
     * so; elsewhere a start with nothing to connect ends, and this stays null.
     */
    val hold: StateFlow<TunnelHold?> get() = NOT_HOLDING

    /**
     * True while the system is being asked for the administrator's password on
     * the app's behalf, so the screen can say what the question is for. Only
     * the Linux desktop asks in the middle of a connect.
     */
    val askingForAdminPassword: StateFlow<Boolean> get() = NOT_ASKING

    /**
     * When the current session came up, in epoch milliseconds, or null when
     * there is no session.
     *
     * A reconnect carries the value over rather than restarting it: rebuilding
     * the tunnel after a network handover is not a new session, and a timer
     * that resets every time the phone changes network says nothing useful.
     */
    val connectedSince: StateFlow<Long?>

    /**
     * The session's counters as they stand at this call, or null where there is
     * nothing to read: no session, or a platform or a mode that counts none.
     * Null rather than zeroes: a pair of counters frozen at 0 looks like a
     * tunnel carrying nothing, which is a very different thing from a tunnel
     * nobody is measuring. For the same reason a reading that failed is null,
     * never zeroes: a count that drops is taken for a counter that started
     * again.
     *
     * Read when asked, not kept up to date for whoever looks. It was a value
     * each platform refreshed on a timer of its own — every three seconds on
     * iOS, every fifteen on Android, never on a desktop — and the chart, which
     * draws the difference between two readings a second apart, drew one second
     * holding all of them and nothing in the seconds between.
     */
    suspend fun readTraffic(): TrafficCounters? = null

    /**
     * Whether a session here has its traffic counted, as things stand: what
     * [readTraffic] would have something to say about once one is up.
     *
     * Asked before a session exists. The status strip is a chart taller where
     * there will be one, from the press that asks for a session, and it has to
     * know at that press — not seconds later, when the first reading does or
     * does not arrive.
     */
    val countsTraffic: Boolean get() = false

    fun needsPermission(): Boolean

    /**
     * Whether [ping] can produce a real figure for this location right now.
     *
     * Asked before probing, because a probe with no way of succeeding does not
     * return "unknown" — it returns null, and the list drew null as **Offline**.
     * A working exit marked dead is worse than no figure at all.
     */
    fun canPing(locationConfig: LocationConfig): Boolean = locationConfig.isPingable()
    fun startVpn()
    fun stopVpn()
    suspend fun ping(locationConfig: LocationConfig): Long?
    suspend fun checkConnection(locationConfig: LocationConfig): Long?

    /** Measure the active channel without starting another engine or room. */
    suspend fun measureCurrentChannel(): Long? = null

    /**
     * Whether [locationConfig]'s transport carries traffic past a DPI freeze, asked
     * through its own core before any tunnel exists (smart connect, TransportCheck).
     * Null where this platform cannot run a core on its own.
     */
    suspend fun probeTransport(locationConfig: LocationConfig): Boolean? = null

    /** Whether a session here can go by a list's rules: its servers, groups and rules in one core. */
    val takesGroups: Boolean get() = false

    /** The most servers such a session holds here. */
    val memberLimit: Int get() = ListGroupsLimits.MEMBERS

    /** The running session's groups, to show and steer; null while there is none to ask. */
    val groupsControl: StateFlow<GroupsControl?> get() = NO_GROUPS_CONTROL

    /**
     * Tells of a tunnel taken over that runs by its last start, whatever has been changed in the app since:
     * the iPhone's own switches start one without the app. [groupsControl] has been looked for by then.
     */
    val adopted: Flow<Unit> get() = emptyFlow()

    /** Whether [probeTransport] can answer here; smart connect runs only where it can. */
    val canProbeTransports: Boolean get() = false

    /**
     * Whether the device is on any network. Asked before smart connect looks
     * beyond the tapped server: without a network every line is silent, and
     * that says nothing about the server. True where the platform cannot say.
     */
    suspend fun networkPresent(): Boolean = true

    /**
     * Whether [VpnStatus.Connected] here says that traffic went through, and not
     * only that the tunnel started. Where it does, smart connect remembers the
     * line a session came up on.
     */
    val connectedMeansTraffic: Boolean get() = true
    fun subscriptionFetchProxy(): SubscriptionFetchProxy? = null

    /**
     * Whether a running tunnel carries the app's own requests by itself, so that
     * one made with no proxy still goes through the line.
     */
    val tunnelCarriesOwnRequests: Boolean get() = false

    /**
     * What the platform's tunnel component wrote, for the exported log only.
     *
     * On iOS the tunnel is another process, and its files reached [logs] only
     * when a start had failed — a session that connected and then routed
     * wrongly exported nothing about itself. Empty where the tunnel runs
     * in-process and its lines already reach [logs].
     */
    suspend fun diagnosticsLog(): String = ""

    /**
     * The commit of the Rust core the session ran on, or null when it ran none (a Go
     * core, or a build with no Rust core). The exported log's head names a core only
     * from this; a manager that says nothing says no Rust core.
     */
    suspend fun corePin(): String? = null
}

/** [VpnManager.hold] of a platform that never holds. */
private val NOT_HOLDING: StateFlow<TunnelHold?> = MutableStateFlow<TunnelHold?>(null).asStateFlow()
private val NOT_ASKING: StateFlow<Boolean> = MutableStateFlow(false)

private val NO_GROUPS_CONTROL: StateFlow<GroupsControl?> = MutableStateFlow<GroupsControl?>(null).asStateFlow()
