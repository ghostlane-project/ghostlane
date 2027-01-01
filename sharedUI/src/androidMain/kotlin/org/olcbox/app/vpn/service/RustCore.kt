package org.olcbox.app.vpn.service

import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.core.GroupsCore
import org.olcbox.app.vpn.FlowQuestion

/**
 * The seam between the VpnService and ghostlane-core (the Rust library: xray-rust's
 * core through its C ABI, the olcRTC client through UniFFI).
 *
 * The service lives in this library, the library's native code and its UniFFI
 * bindings in :androidApp (build with `-PghostlaneCoreDir=<build-ghostlane-core-android.sh output>`),
 * so the service sees only this interface. The implementation is
 * `org.olcbox.app.rustcore.RustCoreEngine`, found by name:
 * a build without the core has no such class and [backend] is null, which the
 * service reports as a start that failed with a reason.
 *
 * The arrangement is iOS's (iosApp/PacketTunnel/CoreEngine.swift, OlcrtcEngine.swift):
 * a line of the core has the tun served by the core itself ([serveTunnel]), and listens
 * on a loopback SOCKS port that demands a login for what the app asks of the line; a
 * room has that port alone, and hev-socks5-tunnel owns the tun in front of it. Every
 * socket the engine opens is handed to [protect] first (VpnService.protect, as iOS
 * pins to the physical interface).
 */
interface RustCoreBackend {
    /** Loads the library; throws with the reason when it cannot. */
    fun load()

    /**
     * Starts the xray core on a complete core.json; stops a previous one first. Throws with the core's own message.
     * With [tunnel] the core is to serve the system's tunnel (core.json has its `tun` inbound), which
     * [serveTunnel] hands it once there is one.
     */
    fun startCore(
        configJson: String,
        protect: (Int) -> Boolean,
        log: (level: Int, line: String) -> Unit,
        tunnel: RustTunnel? = null
    )

    /**
     * Hands the running core, started with a [RustTunnel], the tun behind [fd], of packets up to [mtu]
     * bytes; a later call puts another in its place, whose connections end. The core works on a
     * duplicate: [fd] stays the caller's to close. Throws with the core's message.
     */
    fun serveTunnel(fd: Int, mtu: Int)

    /** What the tun the core was last handed has carried; null when no core serves one. Never waits. */
    fun tunnelTraffic(): RustTunnelTraffic?

    /** Stops and frees the xray core, if one runs. Never throws. */
    fun stopCore()
    fun isCoreRunning(): Boolean

    /**
     * The network moved: the core closes what it holds on the old path. Returns the connections it
     * closed (0 when no core runs); throws with the core's message when the reset fails.
     */
    fun resetNetwork(): Long

    /**
     * Starts the olcRTC client and waits until it is ready. Throws with the engine's message.
     * [onSessionOpened] is told the room of every session the engine opens (the first, every
     * hop, every reconnect), on the engine's thread: it must not block (OlcrtcRoomKeeper queues).
     */
    fun startOlc(
        params: RustOlcParams,
        protect: (Long) -> Boolean,
        log: (String) -> Unit,
        onSessionOpened: (room: String) -> Unit
    )

    /** Stops the olcRTC client, if one runs. Never throws. */
    fun stopOlc(timeoutMs: Long)

    /**
     * The room list of a running (or about to run) olcRTC client: the engine re-reads it at every
     * hop, so a list refreshed while the tunnel is up is applied here (RoomKeeper.swift's `apply`).
     * [serverKeys] is the server key of each room that names one; a room not in it is not pinned.
     */
    fun setRooms(primary: String, extras: List<String>, serverKeys: Map<String, String> = emptyMap())
    fun isOlcRunning(): Boolean

    /** Drops the core's pools and asks the allocator for its free pages; the bytes given back. */
    fun trim(): Long

    /** Moves the core's byte budget (0 gives the formula back), as iOS's MemoryRelief does under pressure. */
    fun setByteBudget(bytes: Long)

    /** The olcRTC client's memory figures as one JSON line. */
    fun memoryStats(): String
}

/** What a session with groups asks of the engine beside [RustCoreBackend]; its [GroupsCore] calls are the session handle's. */
interface RustGroupsBackend : GroupsCore {
    /**
     * [RustCoreBackend.startCore] for a config with groups: with [geodataDir] as the only directory
     * the core reads geodata files from, and with [programs] asked whose each connection is (the
     * names of the apps behind it) where a rule names apps.
     */
    fun startGroupsCore(
        configJson: String,
        geodataDir: String?,
        protect: (Int) -> Boolean,
        log: (level: Int, line: String) -> Unit,
        tunnel: RustTunnel?,
        programs: ((FlowQuestion) -> List<String>)?
    )

    /** `xray_sets_convert` of [request]; false where it could not write the files. Blocks, and needs no core. */
    fun convertSets(request: String): Boolean
}

/**
 * The system's tunnel, for a core that is to serve it. [admission] is asked once about each
 * connection and flow of datagrams that comes out of the tun, on the core's threads and never on
 * its packet loop; null carries everything.
 */
class RustTunnel(val admission: ((FlowQuestion) -> Boolean)?)

/** What a served tun carried: the packets the apps sent, their bytes, and the bytes they were sent. */
data class RustTunnelTraffic(val packets: Long, val sentBytes: Long, val receivedBytes: Long)

/** What the olcRTC client is given, the fields OlcrtcEngine.swift's `launch` sets. */
data class RustOlcParams(
    val provider: String,
    val transport: String,
    val room: String,
    /** The other rooms of the location's failover group, in order ([LocationConfig.failoverRoomIds]). */
    val failoverRooms: List<String>,
    val keyHex: String,
    val deviceId: String,
    val socksHost: String,
    val socksPort: Int,
    val socksUser: String,
    val socksPass: String,
    val dns: String,
    val directRules: String,
    val vp8Fps: Long,
    val vp8Batch: Long,
    val udp: Boolean,
    val dtlsProfile: String,
    /** The server key of each room that names one ([org.olcbox.app.vpn.rooms.OlcrtcServerKey]). */
    val serverKeys: Map<String, String> = emptyMap(),
) {
    companion object {
        /** OlcrtcEngine.swift's readyTimeoutMillis. */
        const val READY_TIMEOUT_MS = 35_000L
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

/**
 * The Rust core is the app's only engine. What is here is the way to it and a
 * hook of the instrumented suite.
 */
object RustCore {
    private const val ENGINE_CLASS = "org.olcbox.app.rustcore.RustCoreEngine"

    /** Test hook: a complete core.json for the given SOCKS port and login, in place of the profile's. Never set outside tests. */
    @Volatile
    var testConfig: ((port: Int, login: SocksLogin?) -> String)? = null

    /** The engine, or null in a build that does not carry ghostlane-core. */
    val backend: RustCoreBackend? by lazy {
        runCatching {
            Class.forName(ENGINE_CLASS).getField("INSTANCE").get(null) as RustCoreBackend
        }.getOrNull()
    }
}
