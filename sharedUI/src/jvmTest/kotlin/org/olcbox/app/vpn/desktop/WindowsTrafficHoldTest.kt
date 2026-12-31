package org.olcbox.app.vpn.desktop

import com.sun.jna.Memory
import com.sun.jna.Pointer
import com.sun.jna.ptr.LongByReference
import com.sun.jna.ptr.PointerByReference
import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC_WINDOWS
import org.olcbox.app.vpn.VpnStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Windows hold against a platform that is a list; the filters themselves run on every OS. */
class WindowsTrafficHoldTest {
    private val engine = "C:\\g\\engine.exe"
    private val app = "C:\\g\\Ghostlane.exe"
    private val plan = HoldPlan(listOf(engine, app), tunnelLuid = 0x0006000001000000)

    private class FakeWfp : WfpCalls {
        val calls = mutableListOf<String>()
        val standing = linkedSetOf<Long>()
        private var pending: LinkedHashSet<Long>? = null
        private var next = 1L
        var refuseFilterNumber = -1
        var openResult = 0
        var unknownProgram: String? = null
        private var added = 0

        override fun open(session: Pointer, engine: PointerByReference): Int {
            calls += "open"
            engine.value = Memory(8)
            return openResult
        }
        override fun close(engine: Pointer): Int { calls += "close"; standing.clear(); return 0 }
        override fun begin(engine: Pointer): Int { pending = LinkedHashSet(standing); calls += "begin"; return 0 }
        override fun commit(engine: Pointer): Int {
            standing.clear(); standing.addAll(pending!!); pending = null; calls += "commit"; return 0
        }
        override fun abort(engine: Pointer): Int { pending = null; calls += "abort"; return 0 }
        override fun addSubLayer(engine: Pointer, subLayer: Pointer): Int { calls += "sublayer"; return 0 }
        override fun addFilter(engine: Pointer, filter: Pointer, id: LongByReference): Int {
            if (added++ == refuseFilterNumber) return 0x80320027.toInt()
            id.value = next++
            pending!!.add(id.value)
            return 0
        }
        override fun deleteFilter(engine: Pointer, id: Long): Int = if (pending!!.remove(id)) 0 else 0x80320003.toInt()
        override fun appId(path: String, blob: PointerByReference): Int {
            if (path == unknownProgram) return 2
            blob.value = Memory(16)
            return 0
        }
        override fun free(blob: PointerByReference) {}
        override fun luid(alias: String): Long? = 7
    }

    private fun ofLayer(plan: HoldPlan, layer: HoldLayer) = holdFilters(plan).filter { it.layer == layer }

    @Test fun everyLayerPermitsOursTheTunnelAndTheLocalNetworkAndRefusesTheRest() {
        for (layer in HoldLayer.entries) {
            val filters = ofLayer(plan, layer)
            val names = filters.sortedByDescending { it.weight }.map { "${it.weight} ${if (it.permit) "+" else "-"}${it.name}" }
            val expected = buildList {
                add("15 +program"); add("15 +program")
                add("14 +loopback"); add("14 +tunnel")
                add("13 -names elsewhere")
                if (layer.v6) { add("12 +DHCPv6"); add("12 +neighbour discovery") } else add("12 +DHCP")
                if (layer == HoldLayer.AcceptV4) add("12 +DHCP asked of this PC")
                if (layer.outbound) add("12 -local name questions")
                add("11 +local network")
                add("0 -everything else")
            }
            assertEquals(expected, names, "$layer")
            assertEquals(emptyList(), filters.single { it.name == "everything else" }.conditions)
        }
    }

    // The router is on the local network: a name asked of it has to be refused before the network is let out.
    @Test fun namesAreRefusedAboveTheLocalNetworkAndBelowOursAndTheTunnel() {
        val filters = ofLayer(plan, HoldLayer.ConnectV4).associateBy { it.name }
        val names = filters.getValue("names elsewhere")
        assertEquals(listOf<HoldCondition>(HoldCondition.RemotePort(53), HoldCondition.RemotePort(853)), names.conditions)
        assertTrue(names.weight > filters.getValue("local network").weight)
        assertTrue(names.weight < filters.getValue("tunnel").weight && names.weight < filters.getValue("program").weight)
        assertEquals(
            listOf(5355, 137),
            filters.getValue("local name questions").conditions.map { (it as HoldCondition.RemotePort).port },
        )
        assertFalse(holdFilters(plan).any { f -> f.conditions.any { it == HoldCondition.RemotePort(5353) } }, "mDNS stays")
    }

    // A virtual machine or a phone on this PC's hotspot asks for an address before it has one.
    @Test fun aGuestOfThisPcIsGivenAnAddress() {
        val asked = holdFilters(plan).single { it.name == "DHCP asked of this PC" }
        assertEquals(HoldLayer.AcceptV4, asked.layer)
        assertTrue(asked.permit)
        assertEquals(
            listOf(HoldCondition.Protocol(17), HoldCondition.LocalPort(67), HoldCondition.RemotePort(68)),
            asked.conditions,
        )
    }

    @Test fun theLocalRangesAreTheOnesByAddress() {
        fun ranges(layer: HoldLayer) = ofLayer(plan, layer).single { it.name == "local network" }.conditions
            .map { it as HoldCondition.Remote }.map { "${it.address}/${it.prefix}" }
        assertEquals(
            listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "224.0.0.0/4", "255.255.255.255/32"),
            ranges(HoldLayer.ConnectV4),
        )
        assertEquals(listOf("fe80::/10", "fc00::/7", "ff02::/16"), ranges(HoldLayer.AcceptV6))
    }

    @Test fun aServerIsLetThroughByAddressPortAndProtocolOutwardOnly() {
        val with = plan.copy(servers = listOf(HeldServer("203.0.113.9", 443, udp = false)))
        val server = holdFilters(with).single { it.name == "server" }
        assertEquals(HoldLayer.ConnectV4, server.layer)
        assertEquals(
            listOf(HoldCondition.Remote("203.0.113.9", 32), HoldCondition.RemotePort(443), HoldCondition.Protocol(6)),
            server.conditions,
        )
        assertTrue(holdFilters(plan).none { it.name == "server" })
        val hopping = plan.copy(servers = listOf(HeldServer("203.0.113.9", null, udp = true)))
        assertEquals(
            listOf(HoldCondition.Remote("203.0.113.9", 32), HoldCondition.Protocol(17)),
            holdFilters(hopping).single { it.name == "server" }.conditions,
        )
    }

    @Test fun theStructuresAreLaidOutAsSixtyFourBitWindowsReadsThem() {
        val memory = WfpMemory()
        assertEquals(1, memory.session().getInt(32), "a dynamic session")
        val subLayer = memory.subLayer("00112233-4455-6677-8899-aabbccddeeff")
        assertEquals(0x00112233, subLayer.getInt(0))
        assertEquals(0x4455.toShort(), subLayer.getShort(4))
        assertEquals(0x6677.toShort(), subLayer.getShort(6))
        assertEquals(0x88.toByte(), subLayer.getByte(8))
        assertEquals(0xFF.toByte(), subLayer.getByte(15))
        assertEquals((-1).toShort(), subLayer.getShort(64))

        val filter = HoldFilter(
            "t", HoldLayer.ConnectV4, 11, true,
            listOf(
                HoldCondition.Remote("10.0.0.0", 8), HoldCondition.Loopback, HoldCondition.Interface(77),
                HoldCondition.Program(engine), HoldCondition.Remote("fe80::", 10),
            ),
        )
        val blob = Memory(16)
        val laid = memory.filter(filter, "00112233-4455-6677-8899-aabbccddeeff") { blob }
        assertEquals(0xc38d57d1.toInt(), laid.getInt(64), "the layer")
        assertEquals(0x00112233, laid.getInt(80), "our sublayer")
        assertEquals(1 to 11.toByte(), laid.getInt(96) to laid.getByte(104))
        assertEquals(5, laid.getInt(112))
        assertEquals(0x1002, laid.getInt(128))
        val conditions = laid.getPointer(120)
        fun type(i: Int) = conditions.getInt(i * 40L + 24)
        fun value(i: Int) = i * 40L + 32
        assertEquals(0xb235ae9a.toInt(), conditions.getInt(0))
        assertEquals(0x100, type(0))
        assertEquals(0x0a000000, conditions.getPointer(value(0)).getInt(0))
        assertEquals(0xff000000.toInt(), conditions.getPointer(value(0)).getInt(4))
        assertEquals(7 to 3, conditions.getInt(40L + 16) to type(1))
        assertEquals(1, conditions.getInt(value(1)))
        assertEquals(4, type(2))
        assertEquals(77L, conditions.getPointer(value(2)).getLong(0))
        assertEquals(12, type(3))
        assertEquals(Pointer.nativeValue(blob), Pointer.nativeValue(conditions.getPointer(value(3))))
        assertEquals(0x101, type(4))
        val six = conditions.getPointer(value(4))
        assertEquals(0xfe.toByte() to 0x80.toByte(), six.getByte(0) to six.getByte(1))
        assertEquals(10.toByte(), six.getByte(16))
        assertEquals(0x1001, memory.filter(filter.copy(permit = false), "00112233-4455-6677-8899-aabbccddeeff") { blob }.getInt(128))
    }

    @Test fun aNewPlanReplacesTheOldInOneTransactionAndReleaseEndsTheSession() {
        val wfp = FakeWfp()
        val hold = WindowsTrafficHold({}) { wfp }
        assertTrue(hold.lay(plan))
        val first = wfp.standing.toList()
        assertEquals(holdFilters(plan).size, first.size)
        assertTrue(hold.lay(plan.copy(tunnelLuid = 9, servers = listOf(HeldServer("203.0.113.9", 443, false)))))
        assertEquals(first.size + 1, wfp.standing.size)
        assertTrue(wfp.standing.none { it in first })
        assertEquals(listOf("open", "begin", "sublayer", "commit", "begin", "commit"), wfp.calls)
        hold.release()
        assertEquals("close", wfp.calls.last())
        assertFalse(hold.holds)
    }

    @Test fun aRefusalLeavesWhatStoodAndSaysTheErrorByName() {
        val wfp = FakeWfp()
        val log = mutableListOf<String>()
        val hold = WindowsTrafficHold({ log += it }) { wfp }
        assertTrue(hold.lay(plan))
        val stood = wfp.standing.toList()
        wfp.refuseFilterNumber = stood.size + 3
        assertFalse(hold.lay(plan.copy(tunnelLuid = 9)))
        assertEquals(stood, wfp.standing.toList())
        assertTrue(hold.holds)
        assertTrue(log.any { "FWP_E_TYPE_MISMATCH" in it }, "$log")
    }

    @Test fun aPlatformThatSaysNoAtOnceHoldsNothing() {
        val wfp = FakeWfp().apply { openResult = 1753 }
        val log = mutableListOf<String>()
        val hold = WindowsTrafficHold({ log += it }) { wfp }
        assertFalse(hold.lay(plan))
        assertFalse(hold.holds)
        assertTrue(log.any { "Base Filtering Engine" in it }, "$log")
    }

    @Test fun aProgramThePlatformCannotNameIsLeftOutAndSaid() {
        val wfp = FakeWfp().apply { unknownProgram = app }
        val log = mutableListOf<String>()
        val hold = WindowsTrafficHold({ log += it }) { wfp }
        assertTrue(hold.lay(plan))
        assertEquals(holdFilters(plan.copy(programs = listOf(engine))).size, wfp.standing.size)
        assertTrue(log.any { app in it && "ERROR_FILE_NOT_FOUND" in it }, "$log")
    }

    @Test fun theKillSwitchKeepsTheHoldOfAVerifiedSessionAndSaysSo() {
        assertTrue(WindowsKillSwitch.keeps(switchOn = true, verified = true))
        assertFalse(WindowsKillSwitch.keeps(switchOn = false, verified = true))
        assertFalse(WindowsKillSwitch.keeps(switchOn = true, verified = false))
        val held = VpnStatus.Error(KILL_SWITCH_HOLDS_TRAFFIC_WINDOWS)
        assertEquals(held, WindowsKillSwitch.shown(VpnStatus.Disconnected, heldDown = true))
        assertEquals(held, WindowsKillSwitch.shown(VpnStatus.Error("x"), heldDown = true))
        assertEquals(VpnStatus.Connecting, WindowsKillSwitch.shown(VpnStatus.Connecting, heldDown = true))
        assertEquals(VpnStatus.Disconnected, WindowsKillSwitch.shown(VpnStatus.Disconnected, heldDown = false))
    }

    @Test fun aServerIsHeldOnItsLinesPortAndProtocol() {
        val hysteria = heldServers("hysteria2://pw@example.com:8443?sni=a.example.com", "203.0.113.9")
        assertEquals(listOf(HeldServer("203.0.113.9", 8443, udp = true)), hysteria)
        val trojan = heldServers("trojan://pw@example.com:443?sni=a.example.com", "203.0.113.9")
        assertEquals(listOf(HeldServer("203.0.113.9", 443, udp = false)), trojan)
    }

    /** A line whose answers come from a second server has two to be let through, each on a port of its own. */
    @Test fun bothServersOfALineAreHeld() {
        val extra = """{"downloadSettings":{"address":"down.example.com","port":8443,"security":"tls"}}"""
        val link = "vless://u@example.com:443?security=tls&sni=s.example&type=xhttp&extra=" +
            java.net.URLEncoder.encode(extra, Charsets.UTF_8)
        val both = listOf(HeldServer("203.0.113.9", 443, udp = false), HeldServer("203.0.113.10", 8443, udp = false))
        assertEquals(both, heldServers(link, "203.0.113.9", "203.0.113.10"))
        assertEquals(both.drop(1), heldServers(link, "2001:db8::9", "203.0.113.10"), "the way past the tunnel is IPv4's")
        assertEquals(both.map { it.address }, holdFilters(plan.copy(servers = both)).filter { it.name == "server" }
            .map { (it.conditions.first() as HoldCondition.Remote).address })
    }

    // The manager cannot be started in a test: the hold's life is read in it.
    @Test fun theManagerLetsTheHoldGoOnlyAtAFinalStopOrAGivingUp() {
        val manager = java.io.File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText()
        assertTrue("if (finalStatus) endWindowsHold()" in manager)
        assertTrue("if (DesktopMode.current() != DesktopMode.WindowsTun) endWindowsHold()" in manager)
        assertTrue("if (restartWindowsTun(line, requestGeneration)) return" in manager)
        assertEquals(1, Regex("windowsHold\\.release\\(\\)").findAll(manager).count())
    }
}
