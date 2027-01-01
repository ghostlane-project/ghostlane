package org.olcbox.app.vpn.desktop

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.net.InetAddress
import java.util.UUID
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.core.CoreLines
import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC_WINDOWS
import org.olcbox.app.vpn.VpnStatus
import org.olcbox.app.vpn.shownUnderKillSwitch

/** A server a program outside the engine has to reach: one address, one port (null for any) and one protocol. */
internal data class HeldServer(val address: String, val port: Int?, val udp: Boolean)

/** What one session's filters are built from. */
internal data class HoldPlan(
    /** The programs that may go out by any adapter: the engine, the module's program, the app. */
    val programs: List<String>,
    /** The tunnel's adapter, by its LUID. */
    val tunnelLuid: Long,
    val servers: List<HeldServer> = emptyList(),
)

/** The four places of the platform where a connection is allowed or refused. */
internal enum class HoldLayer(val key: String, val v6: Boolean, val outbound: Boolean) {
    ConnectV4("c38d57d1-05a7-4c33-904f-7fbceee60e82", v6 = false, outbound = true),
    ConnectV6("4a72393b-319f-44bc-84c3-ba54dcb3b6b4", v6 = true, outbound = true),
    AcceptV4("e1cd9fe7-f4b5-4273-96c0-592e487b8650", v6 = false, outbound = false),
    AcceptV6("a3b42c97-9f04-4672-b87e-cee9c483257f", v6 = true, outbound = false),
}

/**
 * One thing a filter asks of a connection. Conditions on the same field are
 * alternatives, conditions on different fields all have to hold.
 */
internal sealed interface HoldCondition {
    data object Loopback : HoldCondition
    data class Program(val path: String) : HoldCondition
    data class Interface(val luid: Long) : HoldCondition
    data class Protocol(val number: Int) : HoldCondition
    data class RemotePort(val port: Int) : HoldCondition

    /** The local port; for ICMPv6 the type of the message. */
    data class LocalPort(val port: Int) : HoldCondition
    data class Remote(val address: String, val prefix: Int) : HoldCondition
}

internal data class HoldFilter(
    val name: String,
    val layer: HoldLayer,
    /** 0 to 15: the higher is asked first, and its answer is the sublayer's. */
    val weight: Int,
    val permit: Boolean,
    val conditions: List<HoldCondition>,
)

/** The local network by address, as the Mac's block names it (TrafficHold.swift). */
internal val HOLD_LOCAL_V4 = listOf(
    "10.0.0.0" to 8, "172.16.0.0" to 12, "192.168.0.0" to 16, "169.254.0.0" to 16,
    "224.0.0.0" to 4, "255.255.255.255" to 32,
)
internal val HOLD_LOCAL_V6 = listOf("fe80::" to 10, "fc00::" to 7, "ff02::" to 16)

private const val UDP = 17
private const val TCP = 6
private const val ICMPV6 = 58

/**
 * The filters of [plan], in the order they are weighed. Ours, the tunnel and
 * the loopback go out. A name is asked nowhere else: port 53 and 853 are
 * refused before the local network is let out, for the router is on it. LLMNR
 * and NetBIOS name questions are refused too; mDNS stays, printers and casting
 * find each other by it. Then the local network by address, and then nothing.
 */
internal fun holdFilters(plan: HoldPlan): List<HoldFilter> = buildList {
    for (layer in HoldLayer.entries) {
        fun permit(name: String, weight: Int, vararg conditions: HoldCondition) =
            add(HoldFilter(name, layer, weight, true, conditions.toList()))
        fun refuse(name: String, weight: Int, vararg conditions: HoldCondition) =
            add(HoldFilter(name, layer, weight, false, conditions.toList()))

        plan.programs.distinct().forEach { permit("program", 15, HoldCondition.Program(it)) }
        if (layer == HoldLayer.ConnectV4) plan.servers.forEach { server ->
            val only = listOfNotNull(
                HoldCondition.Remote(server.address, 32),
                server.port?.let { HoldCondition.RemotePort(it) },
                HoldCondition.Protocol(if (server.udp) UDP else TCP),
            )
            permit("server", 15, *only.toTypedArray())
        }
        permit("loopback", 14, HoldCondition.Loopback)
        permit("tunnel", 14, HoldCondition.Interface(plan.tunnelLuid))
        refuse("names elsewhere", 13, HoldCondition.RemotePort(53), HoldCondition.RemotePort(853))
        if (!layer.v6) {
            permit("DHCP", 12, HoldCondition.Protocol(UDP), HoldCondition.LocalPort(68), HoldCondition.RemotePort(67))
            // This PC gives addresses itself to a virtual machine or to the phones on its hotspot: the
            // question comes from 0.0.0.0, which is in no local range.
            if (!layer.outbound) {
                permit("DHCP asked of this PC", 12, HoldCondition.Protocol(UDP), HoldCondition.LocalPort(67), HoldCondition.RemotePort(68))
            }
        } else {
            permit("DHCPv6", 12, HoldCondition.Protocol(UDP), HoldCondition.LocalPort(546), HoldCondition.RemotePort(547))
            permit(
                "neighbour discovery", 12, HoldCondition.Protocol(ICMPV6),
                *(133..137).map { HoldCondition.LocalPort(it) }.toTypedArray()
            )
        }
        if (layer.outbound) {
            refuse("local name questions", 12, HoldCondition.RemotePort(5355), HoldCondition.RemotePort(137))
        }
        val local = if (layer.v6) HOLD_LOCAL_V6 else HOLD_LOCAL_V4
        permit("local network", 11, *local.map { HoldCondition.Remote(it.first, it.second) }.toTypedArray())
        refuse("everything else", 0)
    }
}

/** The calls of the Windows Filtering Platform; each answers the system's error code, 0 for none. */
internal interface WfpCalls {
    fun open(session: Pointer, engine: PointerByReference): Int
    fun close(engine: Pointer): Int
    fun begin(engine: Pointer): Int
    fun commit(engine: Pointer): Int
    fun abort(engine: Pointer): Int
    fun addSubLayer(engine: Pointer, subLayer: Pointer): Int
    fun addFilter(engine: Pointer, filter: Pointer, id: LongByReference): Int
    fun deleteFilter(engine: Pointer, id: Long): Int
    fun appId(path: String, blob: PointerByReference): Int
    fun free(blob: PointerByReference)

    /** The LUID of the adapter named [alias]; null when the system names none. */
    fun luid(alias: String): Long?
}

private class SystemWfp : WfpCalls {
    private interface Fwpuclnt : StdCallLibrary {
        fun FwpmEngineOpen0(server: WString?, authn: Int, identity: Pointer?, session: Pointer, engine: PointerByReference): Int
        fun FwpmEngineClose0(engine: Pointer): Int
        fun FwpmTransactionBegin0(engine: Pointer, flags: Int): Int
        fun FwpmTransactionCommit0(engine: Pointer): Int
        fun FwpmTransactionAbort0(engine: Pointer): Int
        fun FwpmSubLayerAdd0(engine: Pointer, subLayer: Pointer, descriptor: Pointer?): Int
        fun FwpmFilterAdd0(engine: Pointer, filter: Pointer, descriptor: Pointer?, id: LongByReference): Int
        fun FwpmFilterDeleteById0(engine: Pointer, id: Long): Int
        fun FwpmGetAppIdFromFileName0(path: WString, blob: PointerByReference): Int
        fun FwpmFreeMemory0(memory: PointerByReference)
    }

    private interface Iphlpapi : StdCallLibrary {
        fun ConvertInterfaceAliasToLuid(alias: WString, luid: LongByReference): Int
    }

    private val fwp = Native.load("${WindowsSystem.system32}\\Fwpuclnt.dll", Fwpuclnt::class.java)
    private val ip = Native.load("${WindowsSystem.system32}\\iphlpapi.dll", Iphlpapi::class.java)

    /** RPC_C_AUTHN_WINNT. */
    override fun open(session: Pointer, engine: PointerByReference) = fwp.FwpmEngineOpen0(null, 10, null, session, engine)
    override fun close(engine: Pointer) = fwp.FwpmEngineClose0(engine)
    override fun begin(engine: Pointer) = fwp.FwpmTransactionBegin0(engine, 0)
    override fun commit(engine: Pointer) = fwp.FwpmTransactionCommit0(engine)
    override fun abort(engine: Pointer) = fwp.FwpmTransactionAbort0(engine)
    override fun addSubLayer(engine: Pointer, subLayer: Pointer) = fwp.FwpmSubLayerAdd0(engine, subLayer, null)
    override fun addFilter(engine: Pointer, filter: Pointer, id: LongByReference) =
        fwp.FwpmFilterAdd0(engine, filter, null, id)
    override fun deleteFilter(engine: Pointer, id: Long) = fwp.FwpmFilterDeleteById0(engine, id)
    override fun appId(path: String, blob: PointerByReference) = fwp.FwpmGetAppIdFromFileName0(WString(path), blob)
    override fun free(blob: PointerByReference) = fwp.FwpmFreeMemory0(blob)
    override fun luid(alias: String): Long? {
        val out = LongByReference()
        return if (ip.ConvertInterfaceAliasToLuid(WString(alias), out) == 0) out.value else null
    }
}

/** The system's error [code] by name, as the headers call it. */
internal fun wfpError(code: Int): String {
    val name = when (code) {
        2 -> "ERROR_FILE_NOT_FOUND"
        3 -> "ERROR_PATH_NOT_FOUND"
        5 -> "ERROR_ACCESS_DENIED"
        87 -> "ERROR_INVALID_PARAMETER"
        1722 -> "RPC_S_SERVER_UNAVAILABLE"
        1753 -> "EPT_S_NOT_REGISTERED (is the Base Filtering Engine service running?)"
        0x80320002.toInt() -> "FWP_E_CONDITION_NOT_FOUND"
        0x80320004.toInt() -> "FWP_E_LAYER_NOT_FOUND"
        0x80320007.toInt() -> "FWP_E_SUBLAYER_NOT_FOUND"
        0x80320008.toInt() -> "FWP_E_NOT_FOUND"
        0x80320009.toInt() -> "FWP_E_ALREADY_EXISTS"
        0x80320012.toInt() -> "FWP_E_TIMEOUT"
        0x80320023.toInt() -> "FWP_E_NULL_DISPLAY_NAME"
        0x80320024.toInt() -> "FWP_E_INVALID_ACTION_TYPE"
        0x80320026.toInt() -> "FWP_E_MATCH_TYPE_MISMATCH"
        0x80320027.toInt() -> "FWP_E_TYPE_MISMATCH"
        0x80320028.toInt() -> "FWP_E_OUT_OF_BOUNDS"
        else -> "error"
    }
    return "$name (0x${code.toUInt().toString(16).padStart(8, '0')})"
}

/**
 * The platform's structures, laid out by hand: the layout of 64-bit Windows,
 * which x64 and arm64 share. What a structure points to is kept in [held] for
 * as long as this object lives.
 */
internal class WfpMemory {
    private val held = mutableListOf<Memory>()

    fun alloc(size: Long): Memory = Memory(size).also { it.clear(); held += it }

    private fun text(value: String): Memory =
        alloc((value.length + 1L) * 2).also { m -> value.forEachIndexed { i, c -> m.setChar2(i * 2L, c) } }

    private fun Pointer.setChar2(offset: Long, c: Char) = setShort(offset, c.code.toShort())

    /** FWPM_SESSION0 of a dynamic session: what it added goes when its process does. */
    fun session(): Memory = alloc(SESSION_SIZE).also {
        it.setPointer(16, text("Ghostlane"))
        it.setInt(32, FWPM_SESSION_FLAG_DYNAMIC)
    }

    /** FWPM_SUBLAYER0 with the highest weight there is. */
    fun subLayer(key: String): Memory = alloc(SUBLAYER_SIZE).also {
        writeGuid(it, 0, key)
        it.setPointer(16, text("Ghostlane: the tunnel holds the machine's traffic"))
        it.setShort(64, 0xFFFF.toShort())
    }

    /** FWPM_FILTER0; [appId] is the platform's own name of a program's path. */
    fun filter(filter: HoldFilter, subLayer: String, appId: (String) -> Pointer): Memory {
        val memory = alloc(FILTER_SIZE)
        memory.setPointer(16, text("Ghostlane: ${filter.name}"))
        writeGuid(memory, 64, filter.layer.key)
        writeGuid(memory, 80, subLayer)
        memory.setInt(96, FWP_UINT8)
        memory.setByte(104, filter.weight.toByte())
        memory.setInt(112, filter.conditions.size)
        if (filter.conditions.isNotEmpty()) {
            val conditions = alloc(CONDITION_SIZE * filter.conditions.size)
            filter.conditions.forEachIndexed { i, c -> condition(conditions, i * CONDITION_SIZE, c, appId) }
            memory.setPointer(120, conditions)
        }
        memory.setInt(128, if (filter.permit) FWP_ACTION_PERMIT else FWP_ACTION_BLOCK)
        return memory
    }

    /** FWPM_FILTER_CONDITION0 at [at]. */
    private fun condition(memory: Memory, at: Long, condition: HoldCondition, appId: (String) -> Pointer) {
        fun put(field: String, type: Int, match: Int = FWP_MATCH_EQUAL, value: (Long) -> Unit) {
            writeGuid(memory, at, field)
            memory.setInt(at + 16, match)
            memory.setInt(at + 24, type)
            value(at + 32)
        }
        when (condition) {
            HoldCondition.Loopback -> put(FIELD_FLAGS, FWP_UINT32, FWP_MATCH_FLAGS_ANY_SET) {
                memory.setInt(it, FWP_CONDITION_FLAG_IS_LOOPBACK)
            }
            is HoldCondition.Program -> put(FIELD_APP_ID, FWP_BYTE_BLOB_TYPE) { memory.setPointer(it, appId(condition.path)) }
            is HoldCondition.Interface -> put(FIELD_LOCAL_INTERFACE, FWP_UINT64) {
                val luid = alloc(8)
                luid.setLong(0, condition.luid)
                memory.setPointer(it, luid)
            }
            is HoldCondition.Protocol -> put(FIELD_PROTOCOL, FWP_UINT8) { memory.setByte(it, condition.number.toByte()) }
            is HoldCondition.RemotePort -> put(FIELD_REMOTE_PORT, FWP_UINT16) { memory.setShort(it, condition.port.toShort()) }
            is HoldCondition.LocalPort -> put(FIELD_LOCAL_PORT, FWP_UINT16) { memory.setShort(it, condition.port.toShort()) }
            is HoldCondition.Remote -> {
                val bytes = InetAddress.getByName(condition.address).address
                if (bytes.size == 4) {
                    // FWP_V4_ADDR_AND_MASK: both in the machine's own byte order.
                    val pair = alloc(8)
                    pair.setInt(0, bytes.fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) })
                    pair.setInt(4, if (condition.prefix == 0) 0 else -1 shl (32 - condition.prefix))
                    put(FIELD_REMOTE_ADDRESS, FWP_V4_ADDR_MASK) { memory.setPointer(it, pair) }
                } else {
                    // FWP_V6_ADDR_AND_MASK: sixteen bytes and the prefix's length.
                    val pair = alloc(17)
                    pair.write(0, bytes, 0, 16)
                    pair.setByte(16, condition.prefix.toByte())
                    put(FIELD_REMOTE_ADDRESS, FWP_V6_ADDR_MASK) { memory.setPointer(it, pair) }
                }
            }
        }
    }

    companion object {
        const val SESSION_SIZE = 72L
        const val SUBLAYER_SIZE = 72L
        const val FILTER_SIZE = 200L
        const val CONDITION_SIZE = 40L

        const val FWPM_SESSION_FLAG_DYNAMIC = 1
        const val FWP_UINT8 = 1
        const val FWP_UINT16 = 2
        const val FWP_UINT32 = 3
        const val FWP_UINT64 = 4
        const val FWP_BYTE_BLOB_TYPE = 12
        const val FWP_V4_ADDR_MASK = 0x100
        const val FWP_V6_ADDR_MASK = 0x101
        const val FWP_MATCH_EQUAL = 0
        const val FWP_MATCH_FLAGS_ANY_SET = 7
        const val FWP_ACTION_BLOCK = 0x1001
        const val FWP_ACTION_PERMIT = 0x1002
        const val FWP_CONDITION_FLAG_IS_LOOPBACK = 1

        const val FIELD_APP_ID = "d78e1e87-8644-4ea5-9437-d809ecefc971"
        const val FIELD_LOCAL_INTERFACE = "4cd62a49-59c3-4969-b7f3-bda5d32890a4"
        const val FIELD_REMOTE_ADDRESS = "b235ae9a-1d64-49b8-a44c-5ff3d9095045"
        const val FIELD_REMOTE_PORT = "c35a604d-d22b-4e1a-91b4-68f674ee674b"
        const val FIELD_LOCAL_PORT = "0c1ba1af-5765-453f-af22-a8f791ac775b"
        const val FIELD_PROTOCOL = "3971ef2b-623e-4f9a-8cb1-6e79b806b9a7"
        const val FIELD_FLAGS = "632ce23b-5167-435c-86d7-e903684aa80c"
    }
}

/**
 * What keeps the machine's traffic in the Windows tunnel: filters of the
 * Windows Filtering Platform, laid by this process in a dynamic session, so
 * that they are gone the moment the process is, whatever ends it. The routes
 * say where traffic should go; these say where it may.
 *
 * [lay] puts [holdFilters] of a plan in one transaction, in place of the ones
 * before it, so there is no moment with neither. A connection that was open
 * before is weighed again by the platform when the filters change. The hold
 * stays until [release], through a server changed, an engine or a tunnel's
 * program that died and the tunnel started again.
 */
internal class WindowsTrafficHold(
    private val addLog: (String) -> Unit = {},
    private val system: () -> WfpCalls = ::SystemWfp,
) {
    private var calls: WfpCalls? = null
    private var engine: Pointer? = null
    private var laid = listOf<Long>()
    private val subLayer = UUID.randomUUID().toString()

    /** Whether filters stand now. */
    @Volatile
    var holds = false
        private set

    fun luid(alias: String): Long? = runCatching { (calls ?: system().also { calls = it }).luid(alias) }.getOrNull()

    /** Lays [plan]. False when the platform refused: what stood before, if anything, still stands. */
    @Synchronized
    fun lay(plan: HoldPlan): Boolean {
        var opened = false
        try {
            val wfp = calls ?: system().also { calls = it }
            val memory = WfpMemory()
            var handle = engine
            if (handle == null) {
                val out = PointerByReference()
                call("FwpmEngineOpen0", wfp.open(memory.session(), out))
                handle = out.value ?: error("FwpmEngineOpen0 gave no engine")
                engine = handle
                opened = true
            }
            val blobs = mutableMapOf<String, PointerByReference>()
            try {
                // A program the system cannot name is left out: it is then refused, and the log says which.
                val programs = plan.programs.distinct().filter { path ->
                    val blob = PointerByReference()
                    val result = wfp.appId(path, blob)
                    if (result == 0) blobs[path] = blob
                    else addLog("Windows TUN hold: $path could not be named to the platform: ${wfpError(result)}")
                    result == 0
                }
                val filters = holdFilters(plan.copy(programs = programs))
                call("FwpmTransactionBegin0", wfp.begin(handle))
                val added = mutableListOf<Long>()
                try {
                    if (opened) call("FwpmSubLayerAdd0", wfp.addSubLayer(handle, memory.subLayer(subLayer)))
                    laid.forEach { call("FwpmFilterDeleteById0", wfp.deleteFilter(handle, it)) }
                    for (filter in filters) {
                        val id = LongByReference()
                        val encoded = memory.filter(filter, subLayer) { blobs.getValue(it).value }
                        call("FwpmFilterAdd0 (${filter.name}, ${filter.layer})", wfp.addFilter(handle, encoded, id))
                        added += id.value
                    }
                    call("FwpmTransactionCommit0", wfp.commit(handle))
                } catch (failure: Throwable) {
                    wfp.abort(handle)
                    throw failure
                }
                laid = added
                holds = true
                addLog("Windows TUN hold: ${added.size} filters stand; only the tunnel, this app's programs and the local network get out")
                return true
            } finally {
                blobs.values.forEach { wfp.free(it) }
            }
        } catch (failure: Throwable) {
            addLog("Windows TUN hold: the platform refused: ${failure.message}")
            if (opened) release()
            return false
        }
    }

    /** Takes the filters away, by ending the session that owns them. */
    @Synchronized
    fun release() {
        val handle = engine ?: return
        engine = null
        laid = emptyList()
        val stood = holds
        holds = false
        val result = runCatching { calls?.close(handle) ?: 0 }.getOrDefault(0)
        if (result != 0) addLog("Windows TUN hold: FwpmEngineClose0 said ${wfpError(result)}")
        if (stood) addLog("Windows TUN hold: taken away")
    }

    private fun call(name: String, result: Int) {
        check(result == 0) { "$name said ${wfpError(result)}" }
    }
}

/**
 * The kill switch on Windows: the hold of a verified session is left standing
 * when its tunnel is lost, until a connect, until the switch is turned off, or
 * until the app ends, which ends the hold's session by itself.
 */
internal object WindowsKillSwitch {
    fun keeps(switchOn: Boolean, verified: Boolean): Boolean = switchOn && verified

    fun shown(status: VpnStatus, heldDown: Boolean): VpnStatus =
        shownUnderKillSwitch(status, heldDown, KILL_SWITCH_HOLDS_TRAFFIC_WINDOWS)
}

/**
 * The servers of [link] as the hold lets them through, each at its port and
 * by its protocol and nothing else: the line's at [address], and at [second]
 * the one an XHTTP line takes its answers from. A line that hops ports names
 * none. The hold's place for them is IPv4's.
 */
internal fun heldServers(link: String?, address: String, second: String? = null): List<HeldServer> {
    val spec = link?.let { LinkParser.parse(it) }
    val hysteria = spec as? OutboundSpec.Hysteria2
    val port = if (hysteria?.hop != null) null else spec?.port?.takeIf { it > 0 }
    val own = HeldServer(address, port, udp = spec?.overUdp == true)
    val answering = second?.let { HeldServer(it, spec?.let(CoreLines::downloadPort), udp = false) }
    return listOfNotNull(own, answering).filter { ':' !in it.address }.distinct()
}
