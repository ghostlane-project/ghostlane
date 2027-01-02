package org.olcbox.app.rustcore

import com.sun.jna.Callback
import com.sun.jna.CallbackThreadInitializer
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.NativeLongByReference
import com.sun.jna.ptr.PointerByReference
import org.ghostlane.olcrtc.LogWriter
import org.ghostlane.olcrtc.OlcrtcRuntime
import org.ghostlane.olcrtc.SessionListener
import org.ghostlane.olcrtc.SocketProtector
import org.ghostlane.olcrtc.memoryStats as coreMemoryStats
import org.ghostlane.olcrtc.setByteBudget as coreSetByteBudget
import org.ghostlane.olcrtc.setLogWriter
import org.ghostlane.olcrtc.trim as coreTrim
import org.olcbox.app.net.core.GroupsSession
import org.olcbox.app.vpn.FlowOwner
import org.olcbox.app.vpn.FlowQuestion
import org.olcbox.app.vpn.CoreTunnel
import org.olcbox.app.vpn.olc.RustCarriers
import org.olcbox.app.vpn.service.RustCoreBackend
import org.olcbox.app.vpn.service.RustGroupsBackend
import org.olcbox.app.vpn.service.RustOlcParams
import org.olcbox.app.vpn.service.RustTunnel
import org.olcbox.app.vpn.service.RustTunnelTraffic
import org.olcbox.app.vpn.service.engine.RustGeodataBackend
import org.olcbox.app.vpn.service.engine.RustProbeBackend
import org.olcbox.app.vpn.service.engine.RustProbeCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.withLock

/**
 * ghostlane-core on Android: xray-rust's core through xray-ffi's C ABI (JNA, as
 * CoreEngine.swift uses it through its header) and the olcRTC client through the
 * UniFFI bindings (as OlcrtcEngine.swift). Compiled only when the build was given
 * `-PghostlaneCoreDir` (androidApp/build.gradle.kts); the service finds it by name
 * (RustCore.backend).
 *
 * A core handle takes exactly one config, so every start makes a new handle and
 * every stop frees it (CoreEngine.swift). The session has one handle; each probe
 * (smart connect's, the failover's) has one of its own beside it, started and
 * freed by that probe ([startProbeCore]). A session's handle can be told the one directory its
 * core reads geodata files from ([startCoreWithGeodata]), before its config is loaded.
 */
object RustCoreEngine : RustCoreBackend, RustProbeBackend, RustGeodataBackend, RustGroupsBackend {

    /** xray-ffi's C ABI (crates/xray-ffi/include/xray_ffi.h), the part the engine uses. */
    interface XrayFfi : Library {
        fun xray_ffi_version_major(): Int
        fun xray_core_new(error: PointerByReference): Pointer?
        fun xray_core_set_socket_protect_callback(core: Pointer, cb: ProtectCallback, user: Pointer?, error: PointerByReference): Int
        fun xray_core_set_log_callback(core: Pointer, cb: LogCallback, release: LogRelease, user: Pointer?, error: PointerByReference): Int
        fun xray_core_set_geodata_search_dir_exclusive(core: Pointer, dir: String, error: PointerByReference): Int
        fun xray_core_load_config_json(core: Pointer, json: String, error: PointerByReference): Int
        fun xray_core_start(core: Pointer, error: PointerByReference): Int
        fun xray_core_stop(core: Pointer, error: PointerByReference): Int
        fun xray_core_free(core: Pointer)
        fun xray_core_reset_network(core: Pointer, closed: LongByReference, error: PointerByReference): Int
        fun xray_core_serve_tunnel(core: Pointer, fd: Int, packetFormat: Int, mtu: Int, error: PointerByReference): Int
        fun xray_core_tunnel_traffic(
            core: Pointer,
            packets: LongByReference,
            sent: LongByReference,
            received: LongByReference,
            error: PointerByReference
        ): Int
        fun xray_core_set_tun_admission(
            core: Pointer,
            cb: AdmissionCallback,
            release: AdmissionRelease,
            user: Pointer?,
            timeoutMs: Int,
            failOpen: Int,
            error: PointerByReference
        ): Int
        fun xray_core_set_program_callback(
            core: Pointer,
            cb: ProgramCallback,
            release: AdmissionRelease,
            user: Pointer?,
            error: PointerByReference
        ): Int
        fun xray_core_outbound_selection_snapshot_json(
            core: Pointer, buffer: ByteArray?, len: NativeLong, written: NativeLongByReference, error: PointerByReference
        ): Int
        fun xray_core_connection_snapshot_json(
            core: Pointer, buffer: ByteArray?, len: NativeLong, written: NativeLongByReference, error: PointerByReference
        ): Int
        fun xray_core_set_outbound_selector_override(core: Pointer, group: String, outbound: String, error: PointerByReference): Int
        fun xray_core_clear_outbound_selector_override(core: Pointer, group: String, error: PointerByReference): Int
        fun xray_core_close_balancer_connections(core: Pointer, tag: String, closed: LongByReference, error: PointerByReference): Int
        fun xray_core_close_connection(core: Pointer, id: Long, error: PointerByReference): Int
        fun xray_core_replace_routing_policy_json(core: Pointer, json: String, error: PointerByReference): Int
        fun xray_core_close_rerouted_connections(core: Pointer, closed: LongByReference, error: PointerByReference): Int
        fun xray_core_check_balancer(core: Pointer, tag: String, error: PointerByReference): Int
        fun xray_core_cancel_inflight_outbound_probes(core: Pointer, error: PointerByReference): Int
        fun xray_sets_convert(request: ByteArray, len: NativeLong, error: PointerByReference): Int
        fun xray_error_message(error: Pointer): String?
        fun xray_error_free(error: Pointer)
    }

    /** `int32_t (*)(int32_t fd, void *user_data)`: nonzero is "protected". */
    interface ProtectCallback : Callback {
        fun invoke(fd: Int, user: Pointer?): Int
    }

    /** `void (*)(int32_t level, const char *line, size_t len, void *user_data)`. */
    interface LogCallback : Callback {
        fun invoke(level: Int, line: Pointer?, len: NativeLong, user: Pointer?)
    }

    interface LogRelease : Callback {
        fun invoke(user: Pointer?)
    }

    /** `int32_t (*)(const XrayTunFlow *flow, void *user_data)`: 1 carries the flow. */
    interface AdmissionCallback : Callback {
        fun invoke(flow: Pointer?, user: Pointer?): Int
    }

    interface AdmissionRelease : Callback {
        fun invoke(user: Pointer?)
    }

    /** `size_t (*)(const XrayProgramFlow *flow, char *names, size_t len, void *user_data)`: the bytes written. */
    interface ProgramCallback : Callback {
        fun invoke(flow: Pointer?, names: Pointer?, len: NativeLong, user: Pointer?): NativeLong
    }

    /** XrayTunFdPacketFormat's raw IP: what Android's tun reads and writes. */
    private const val RAW_IP = 0

    /** How long the core waits for an answer about a flow; without one the flow is refused. */
    private const val ADMISSION_TIMEOUT_MS = 1_000
    private const val ADMISSION_FAIL_CLOSED = 0

    /** How often a stop asks a check under way to end. */
    private const val CANCEL_EVERY_MS = 100L

    /** The largest snapshot read: far past what 200 groups or the core's connections come to. */
    private const val MAX_DOCUMENT = 16 * 1024 * 1024

    /**
     * Test hook: the carrier every olcRTC room is started on, in place of the location's.
     * `none` makes the room an engine's address dialled directly (`tcp://host:port/name`, the
     * interop pipe), so a test reaches no carrier. Never set outside tests.
     */
    @Volatile
    var testCarrier: String? = null

    /**
     * Test hook: the core.json a probe's handle is started from, made from the one the probe
     * wrote (same inbound, another way out). Never set outside tests.
     */
    @Volatile
    var testProbeConfig: ((String) -> String)? = null

    /** The probe handles that run now, beside the session's. */
    fun probeHandles(): Int = probes.size

    private val ffi: XrayFfi by lazy {
        Native.load("ghostlane_core", XrayFfi::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
    }

    private val lock = Any()

    /**
     * Held for whatever changes the session's handle under a tun's counters being read
     * (taken after [lock], never before): [tunnelTraffic] only tries it, so the screen that
     * asks once a second never waits for a start or a stop.
     */
    private val tunnelLock = ReentrantLock()

    /**
     * Held to read by what only looks at or steers the session's handle, and to write by what frees
     * it: a check of a group blocks for as long as its servers take to answer.
     */
    private val shared = ReentrantReadWriteLock()

    /** The session's handle. */
    @Volatile
    private var handle: Pointer? = null

    /** The session's handle has been handed a tun. */
    @Volatile
    private var tunnelServed = false

    @Volatile
    private var lastTraffic: RustTunnelTraffic? = null

    // Every admission the core may still call, until it has released it (which may be after
    // the handle is freed, on any thread). A released one stays until the next is made: the
    // release's own call must not be collected while it runs.
    private val admissions: MutableSet<Admission> = ConcurrentHashMap.newKeySet()
    private val programs: MutableSet<Programs> = ConcurrentHashMap.newKeySet()

    // The native side holds the session handle's callbacks for the handle's life: kept here, never collected.
    private var callbacks: Callbacks? = null

    // The probe handles that run, each with its callbacks: reachable from here until it is freed.
    private val probes: MutableSet<ProbeCore> = ConcurrentHashMap.newKeySet()

    /** The callbacks one handle is given (a protector only when there is one to call). */
    private class Callbacks(onProtect: ((Int) -> Boolean)?, onLog: (Int, String) -> Unit) {
        val protect: ProtectCallback? = onProtect?.let { p ->
            object : ProtectCallback {
                override fun invoke(fd: Int, user: Pointer?): Int = if (p(fd)) 1 else 0
            }
        }
        val log = object : LogCallback {
            override fun invoke(level: Int, line: Pointer?, len: NativeLong, user: Pointer?) {
                if (line == null) return
                val n = len.toInt().coerceIn(0, 65_536)
                onLog(level, String(line.getByteArray(0, n), Charsets.UTF_8))
            }
        }
        val release = object : LogRelease {
            override fun invoke(user: Pointer?) = Unit
        }
    }

    /** The two callbacks of one handle's admission. */
    private class Admission(decide: (FlowQuestion) -> Boolean) {
        @Volatile
        var released = false

        val callback = object : AdmissionCallback {
            override fun invoke(flow: Pointer?, user: Pointer?): Int {
                val question = flow?.let { question(it) } ?: return 0
                // Nothing may unwind into the core: a question that fails is refused.
                return if (runCatching { decide(question) }.getOrDefault(false)) 1 else 0
            }
        }
        val release = object : AdmissionRelease {
            override fun invoke(user: Pointer?) {
                released = true
            }
        }

        /** XrayTunFlow: id, protocol, family, the two ports, two reserved bytes, the two addresses. */
        private fun question(flow: Pointer): FlowQuestion? = FlowOwner.question(
            protocol = flow.getByte(8).toInt() and 0xFF,
            family = flow.getByte(9).toInt() and 0xFF,
            sourcePort = flow.getShort(10).toInt() and 0xFFFF,
            destinationPort = flow.getShort(12).toInt() and 0xFFFF,
            source = flow.getByteArray(16, 16),
            destination = flow.getByteArray(32, 16)
        )
    }

    /** The callback of one handle that says whose a connection is. */
    private class Programs(namesOf: (FlowQuestion) -> List<String>) {
        @Volatile
        var released = false

        val callback = object : ProgramCallback {
            override fun invoke(flow: Pointer?, names: Pointer?, len: NativeLong, user: Pointer?): NativeLong {
                if (flow == null || names == null) return NativeLong(0)
                // XrayProgramFlow: protocol, family, the two ports, two reserved bytes, the two addresses.
                val question = FlowOwner.question(
                    protocol = flow.getByte(0).toInt() and 0xFF,
                    family = flow.getByte(1).toInt() and 0xFF,
                    sourcePort = flow.getShort(2).toInt() and 0xFFFF,
                    destinationPort = flow.getShort(4).toInt() and 0xFFFF,
                    source = flow.getByteArray(8, 16),
                    destination = flow.getByteArray(24, 16)
                ) ?: return NativeLong(0)
                // Nothing may unwind into the core: a question that fails has no answer.
                val bytes = runCatching { namesOf(question).joinToString("\n").toByteArray(Charsets.UTF_8) }
                    .getOrNull() ?: return NativeLong(0)
                if (bytes.isEmpty() || bytes.size > len.toLong()) return NativeLong(0)
                names.write(0, bytes, 0, bytes.size)
                return NativeLong(bytes.size.toLong())
            }
        }
        val release = object : AdmissionRelease {
            override fun invoke(user: Pointer?) {
                released = true
            }
        }
    }

    /** One probe's handle: freed by its probe, never by the session's start or stop. */
    private class ProbeCore(val callbacks: Callbacks) : RustProbeCore {
        @Volatile
        var core: Pointer? = null

        override fun isRunning(): Boolean = core != null

        override fun stop() {
            val c = synchronized(this) { core.also { core = null } } ?: return
            runCatching { RustCoreEngine.close(c) }
            // Only now: the native side may call back until the handle is freed.
            RustCoreEngine.probes -= this
        }
    }

    // Built on the first olcRTC start: a process that never runs olcRTC builds none.
    @Volatile
    private var olcRuntime: OlcrtcRuntime? = null

    private fun runtime(): OlcrtcRuntime = olcRuntime ?: synchronized(lock) {
        olcRuntime ?: OlcrtcRuntime().also { olcRuntime = it }
    }

    override fun load() {
        ffi.xray_ffi_version_major()
    }

    private fun message(error: PointerByReference): String {
        val e = error.value ?: return "no reason given"
        return ffi.xray_error_message(e) ?: "no reason given"
    }

    private fun freeError(error: PointerByReference) {
        error.value?.let { ffi.xray_error_free(it) }
        error.value = null
    }

    private fun failure(what: String, error: PointerByReference): IllegalStateException {
        val text = "core $what: ${message(error)}"
        freeError(error)
        return IllegalStateException(text)
    }

    /** Installs [decide] as the handle's admission; before the config is loaded. */
    private fun admit(core: Pointer, decide: (FlowQuestion) -> Boolean, error: PointerByReference) {
        admissions.removeAll { it.released }
        val admission = Admission(decide)
        admissions += admission
        // The core asks on four threads of its own that live as long as the process: they stay
        // attached to the runtime once, not for every flow.
        Native.setCallbackThreadInitializer(
            admission.callback,
            CallbackThreadInitializer(true, false, "ghostlane-admission")
        )
        val status = ffi.xray_core_set_tun_admission(
            core, admission.callback, admission.release, null, ADMISSION_TIMEOUT_MS, ADMISSION_FAIL_CLOSED, error
        )
        if (status != 0) {
            // The core took nothing over.
            admissions -= admission
            throw failure("admission", error)
        }
    }

    /** Installs [namesOf] as the handle's answer to whose a connection is; before the config is loaded. */
    private fun tellPrograms(core: Pointer, namesOf: (FlowQuestion) -> List<String>, error: PointerByReference) {
        programs.removeAll { it.released }
        val asked = Programs(namesOf)
        programs += asked
        Native.setCallbackThreadInitializer(asked.callback, CallbackThreadInitializer(true, false, "ghostlane-programs"))
        if (ffi.xray_core_set_program_callback(core, asked.callback, asked.release, null, error) != 0) {
            programs -= asked
            throw failure("programs", error)
        }
    }

    /**
     * A new core handle running [configJson], with [cbs] installed first and, with [geodataDir],
     * that directory as the only one the core reads geodata files from; with [tunnel] it serves
     * the system's tunnel, which it is handed later. Freed again when any step fails. Whoever
     * calls keeps [cbs] reachable for the handle's life.
     */
    private fun open(
        configJson: String,
        cbs: Callbacks,
        geodataDir: String? = null,
        tunnel: RustTunnel? = null,
        namesOf: ((FlowQuestion) -> List<String>)? = null
    ): Pointer {
        val error = PointerByReference()
        val core = ffi.xray_core_new(error) ?: throw failure("xray_core_new", error)
        // Before the config is loaded, as iOS: every socket the core opens is protected
        // before it connects, or it would loop into our own tun.
        val pcb = cbs.protect
        if (pcb != null && ffi.xray_core_set_socket_protect_callback(core, pcb, null, error) != 0) {
            val f = failure("protect callback", error)
            ffi.xray_core_free(core)
            throw f
        }
        if (ffi.xray_core_set_log_callback(core, cbs.log, cbs.release, null, error) != 0) {
            // Not fatal: a core without its log still carries the line.
            freeError(error)
        }
        // Before the config too: the core reads an `ext:` list while it loads the config, from
        // here and nowhere else, so a list that is not here fails the load.
        if (geodataDir != null && ffi.xray_core_set_geodata_search_dir_exclusive(core, geodataDir, error) != 0) {
            val f = failure("geodata directory", error)
            ffi.xray_core_free(core)
            throw f
        }
        val admission = tunnel?.admission
        if (admission != null) {
            try {
                admit(core, admission, error)
            } catch (e: Throwable) {
                ffi.xray_core_free(core)
                throw e
            }
        }
        if (namesOf != null) {
            try {
                tellPrograms(core, namesOf, error)
            } catch (e: Throwable) {
                ffi.xray_core_free(core)
                throw e
            }
        }
        if (ffi.xray_core_load_config_json(core, configJson, error) != 0) {
            val f = failure("core.json", error)
            ffi.xray_core_free(core)
            throw f
        }
        // The first call is before the start, with no tun yet: the interface comes later.
        if (tunnel != null && ffi.xray_core_serve_tunnel(core, -1, RAW_IP, CoreTunnel.MTU, error) != 0) {
            val f = failure("the tun", error)
            ffi.xray_core_free(core)
            throw f
        }
        if (ffi.xray_core_start(core, error) != 0) {
            val f = failure("start", error)
            ffi.xray_core_free(core)
            throw f
        }
        return core
    }

    /** Stops and frees a handle [open] made. */
    private fun close(core: Pointer) {
        val error = PointerByReference()
        if (ffi.xray_core_stop(core, error) != 0) freeError(error)
        ffi.xray_core_free(core)
    }

    override fun startCore(configJson: String, protect: (Int) -> Boolean, log: (Int, String) -> Unit, tunnel: RustTunnel?) =
        startSession(configJson, null, protect, log, tunnel)

    override fun startCoreWithGeodata(
        configJson: String,
        geodataDir: String,
        protect: (Int) -> Boolean,
        log: (level: Int, line: String) -> Unit,
        tunnel: RustTunnel?
    ) = startSession(configJson, geodataDir, protect, log, tunnel)

    override fun startGroupsCore(
        configJson: String,
        geodataDir: String?,
        protect: (Int) -> Boolean,
        log: (level: Int, line: String) -> Unit,
        tunnel: RustTunnel?,
        programs: ((FlowQuestion) -> List<String>)?
    ) = startSession(configJson, geodataDir, protect, log, tunnel, programs)

    private fun startSession(
        configJson: String,
        geodataDir: String?,
        protect: (Int) -> Boolean,
        log: (Int, String) -> Unit,
        tunnel: RustTunnel?,
        namesOf: ((FlowQuestion) -> List<String>)? = null
    ) = synchronized(lock) {
        stopCore()
        val cbs = Callbacks(protect, log)
        callbacks = cbs
        handle = open(configJson, cbs, geodataDir, tunnel, namesOf)
    }

    override fun stopCore() = synchronized(lock) {
        val core = handle ?: return@synchronized
        // A check of a group holds the handle until its servers have answered: it is ended first.
        while (!shared.writeLock().tryLock(CANCEL_EVERY_MS, TimeUnit.MILLISECONDS)) {
            val error = PointerByReference()
            if (ffi.xray_core_cancel_inflight_outbound_probes(core, error) != 0) freeError(error)
        }
        try {
            tunnelLock.withLock {
                handle = null
                tunnelServed = false
                lastTraffic = null
                close(core)
            }
        } finally {
            shared.writeLock().unlock()
        }
    }

    /** [call] on the session's handle while it cannot be freed; null with no core running. */
    private suspend fun <T> onSession(call: (Pointer, PointerByReference) -> T?): T? = withContext(Dispatchers.IO) {
        shared.readLock().withLock {
            val core = handle ?: return@withLock null
            val error = PointerByReference()
            try {
                call(core, error)
            } finally {
                freeError(error)
            }
        }
    }

    /** A snapshot by the C ABI's two calls: the length first, then the document. */
    private fun snapshot(
        call: (ByteArray?, NativeLong, NativeLongByReference, PointerByReference) -> Int,
        error: PointerByReference
    ): String? {
        var buffer: ByteArray? = null
        val written = NativeLongByReference()
        // It may have grown between the two calls.
        repeat(3) {
            val status = call(buffer, NativeLong(buffer?.size?.toLong() ?: 0), written, error)
            val length = written.value.toInt()
            val held = buffer
            if (status == 0 && held != null && length < held.size) return String(held, 0, length, Charsets.UTF_8)
            freeError(error)
            if (length <= 0 || length > MAX_DOCUMENT) return null
            buffer = ByteArray(length + 1 + length / 8)
        }
        return null
    }

    override fun convertSets(request: String): Boolean {
        val bytes = request.toByteArray(Charsets.UTF_8)
        val error = PointerByReference()
        val status = ffi.xray_sets_convert(bytes, NativeLong(bytes.size.toLong()), error)
        freeError(error)
        return status == 0
    }

    override suspend fun selection(): String? = onSession { core, error ->
        snapshot({ b, l, w, e -> ffi.xray_core_outbound_selection_snapshot_json(core, b, l, w, e) }, error)
    }

    override suspend fun connections(): String? = onSession { core, error ->
        snapshot({ b, l, w, e -> ffi.xray_core_connection_snapshot_json(core, b, l, w, e) }, error)
    }

    override suspend fun select(group: String, member: String?) {
        onSession { core, error ->
            val status = if (member == null) ffi.xray_core_clear_outbound_selector_override(core, group, error)
            else ffi.xray_core_set_outbound_selector_override(core, group, member, error)
            // What went by the group before would go on by the old choice.
            if (status == 0) ffi.xray_core_close_balancer_connections(core, group, LongByReference(), error)
            Unit
        }
    }

    override suspend fun rules(config: String): Boolean {
        val rules = GroupsSession.rulesOf(config)
        return onSession { core, error ->
            val taken = ffi.xray_core_replace_routing_policy_json(core, rules, error) == 0
            if (taken) ffi.xray_core_close_rerouted_connections(core, LongByReference(), error)
            taken
        } ?: false
    }

    override suspend fun check(group: String) {
        onSession { core, error -> ffi.xray_core_check_balancer(core, group, error) }
    }

    override suspend fun close(connection: Long) {
        onSession { core, error -> ffi.xray_core_close_connection(core, connection, error) }
    }

    override fun serveTunnel(fd: Int, mtu: Int) = synchronized(lock) {
        tunnelLock.withLock {
            val core = checkNotNull(handle) { "the core is not running" }
            val error = PointerByReference()
            if (ffi.xray_core_serve_tunnel(core, fd, RAW_IP, mtu, error) != 0) throw failure("the tun", error)
            tunnelServed = true
        }
    }

    override fun tunnelTraffic(): RustTunnelTraffic? {
        if (!tunnelLock.tryLock()) return lastTraffic
        try {
            val core = handle ?: return null
            if (!tunnelServed) return null
            val packets = LongByReference()
            val sent = LongByReference()
            val received = LongByReference()
            val error = PointerByReference()
            if (ffi.xray_core_tunnel_traffic(core, packets, sent, received, error) != 0) {
                freeError(error)
                return lastTraffic
            }
            return RustTunnelTraffic(packets.value, sent.value, received.value).also { lastTraffic = it }
        } finally {
            tunnelLock.unlock()
        }
    }

    /**
     * A probe's core on a handle of its own: the session's handle and its lock are not
     * touched, so a probe neither waits for nor stops a session's start, and a session's
     * stop leaves the probe to end by itself. The handle is counted ([probeHandles]) from
     * before it is made until it is freed.
     */
    override fun startProbeCore(
        configJson: String,
        protect: ((fd: Int) -> Boolean)?,
        log: (level: Int, line: String) -> Unit
    ): RustProbeCore {
        val probe = ProbeCore(Callbacks(protect, log))
        probes += probe
        try {
            probe.core = open(testProbeConfig?.invoke(configJson) ?: configJson, probe.callbacks)
        } catch (e: Throwable) {
            probes -= probe
            throw e
        }
        return probe
    }

    override fun isCoreRunning(): Boolean = synchronized(lock) { handle != null }

    override fun resetNetwork(): Long = synchronized(lock) {
        tunnelLock.withLock {
            val core = handle ?: return@synchronized 0L
            val closed = LongByReference()
            val error = PointerByReference()
            if (ffi.xray_core_reset_network(core, closed, error) != 0) throw failure("reset", error)
            closed.value
        }
    }

    override fun startOlc(
        params: RustOlcParams,
        protect: (Long) -> Boolean,
        log: (String) -> Unit,
        onSessionOpened: (room: String) -> Unit
    ) {
        // A carrier or a lane the Rust client does not carry is refused before the runtime is told
        // anything, in the sentence the session and the iPhone give (OlcSession.refusal's rule).
        RustCarriers.refusal(params.provider, params.transport)?.let { throw IllegalStateException(it) }
        RustRoomGuests.keep()
        val rt = runtime()
        val protectFd = protect
        val sessionOpened = onSessionOpened
        setLogWriter(object : LogWriter {
            override fun writeLog(msg: String) = log(msg)
        })
        rt.setDebug(false)
        // Before anything dials: an unprotected socket would loop into our own tun.
        rt.setProtector(object : SocketProtector {
            override fun protect(fd: Long): Boolean = protectFd(fd)
        })
        rt.setTransport(params.transport)
        rt.setDns(params.dns)
        rt.setDirectRules(params.directRules)
        rt.setVp8Options(params.vp8Fps, params.vp8Batch)
        rt.setUdp(params.udp)
        // Set on every start, "off" included: the runtime is the process's and keeps a profile.
        rt.setDtlsProfile(params.dtlsProfile)
        rt.setSocksListenHost(params.socksHost)
        rt.setProvider(testCarrier ?: params.provider)
        // Each session the engine opens (the first, every hop, every reconnect) is reported; the
        // room's name is not logged, only that it happened. The room keeper is told the room.
        rt.setSessionListener(object : SessionListener {
            override fun onSessionOpened(room: String, sessionId: String) {
                log("olcRTC session opened")
                sessionOpened(room)
            }
        })
        // The runtime is the process's and keeps its settings: the last location's server keys go.
        rt.setServerKey("")
        setRooms(params.room, params.failoverRooms, params.serverKeys)
        rt.setDeviceId(params.deviceId)
        rt.setKey(params.keyHex)
        rt.setSocksPort(params.socksPort.toLong())
        rt.setSocksCredentials(params.socksUser, params.socksPass)
        // A previous tunnel that died without tearing down would hold the port.
        if (rt.isRunning()) runCatching { rt.stop(RustOlcParams.STOP_TIMEOUT_MS) }
        try {
            rt.start()
            rt.waitReady(RustOlcParams.READY_TIMEOUT_MS)
        } catch (e: Exception) {
            // A half-started engine would hold the SOCKS port against the next attempt.
            runCatching { rt.stop(RustOlcParams.STOP_TIMEOUT_MS) }
            throw IllegalStateException(e.message ?: "olcRTC did not become ready")
        }
    }

    override fun setRooms(primary: String, extras: List<String>, serverKeys: Map<String, String>) {
        val rt = runtime()
        // Keys first: a hop between the two calls must not reach a new room unpinned.
        for (room in listOf(primary) + extras) rt.setRoomServerKey(room, serverKeys[room].orEmpty())
        rt.setRoom(primary)
        rt.clearFailoverRooms()
        for (room in extras) rt.addFailoverRoom(room)
    }

    override fun stopOlc(timeoutMs: Long) {
        val rt = olcRuntime ?: return
        if (rt.isRunning()) runCatching { rt.stop(timeoutMs) }
    }

    override fun isOlcRunning(): Boolean = olcRuntime?.isRunning() == true

    override fun trim(): Long = coreTrim().toLong()

    override fun setByteBudget(bytes: Long) = coreSetByteBudget(bytes.toULong())

    override fun memoryStats(): String = coreMemoryStats()
}
