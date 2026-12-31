package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.net.CustomRules
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.core.CoreBlockedOnly
import org.olcbox.app.net.core.CoreConfig
import org.olcbox.app.net.core.CoreFixtures
import org.olcbox.app.vpn.desktop.engine.DesktopRulesHome
import org.olcbox.app.vpn.desktop.engine.LineRequest
import org.olcbox.app.vpn.desktop.engine.desktopRulesHome
import java.io.File
import java.nio.file.Files
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The routing modes in the macOS tunnel on ghostlane-engine. The helper has no
 * sing-box: hev hands every connection to the engine's core, so the core
 * holds the rules and sends what they do not claim straight out of the
 * physical interface (the session's `bind`). "Only blocked sites" is the
 * core's, read from refilter.dat in the session's geodata directory.
 */
class MacRoutingTest {
    private val reality =
        "vless://11111111-1111-1111-1111-111111111111@192.0.2.7:443?security=reality&encryption=none" +
            "&pbk=${CoreFixtures.PUBLIC_KEY}&sid=ab12cd34&fp=chrome&sni=www.microsoft.com&flow=xtls-rprx-vision&type=tcp#line"

    private val blockedOnly =
        Routing.Rules("/unused", DirectDns.Servers(listOf("192.0.2.53")), Routing.Policy.BlockedOnly, CustomRules.of(emptyList(), emptyList()))

    private fun request(routing: Routing) = LineRequest(
        spec = requireNotNull(LinkParser.parse(reality)),
        kind = "Vless",
        port = 10808,
        routing = routing,
        verboseLogs = false,
        login = SocksLogin("session-user", "session-pass"),
        serverResolver = null,
        autoDetectInterface = true,
        bindInterface = "en0",
        anotherPort = { error("one process, one port") },
    )

    private val noName: ServerAddress = { host, _, _ -> error("asked for $host") }

    @Test
    fun aCoreLineInTheMacTunnelKeepsItsRulesInTheCore() {
        assertEquals(DesktopRulesHome.Core, desktopRulesHome(needsRules = true))
        assertEquals(DesktopRulesHome.Nowhere, desktopRulesHome(needsRules = false))
    }

    @Test
    fun theMacSessionsCoreCarriesTheBlockedOnlyRoutingAndTheGeodataDirectory() = runTest {
        var asked = 0
        val line = HostSession.line(request(blockedOnly), noName, geodataDir = { asked++; "/data/geodata" }) { "en0" }
        assertEquals(1, asked)
        assertEquals("en0", line.bind)
        assertEquals("/data/geodata", line.geodataDir)

        val core = Json.parseToJsonElement(line.core).jsonObject
        val rules = core.getValue("routing").jsonObject.getValue("rules").jsonArray.map { it.jsonObject }
        val byLine = rules.filter { it["outboundTag"]?.jsonPrimitive?.content == "out" }
        assertTrue(
            byLine.any { CoreBlockedOnly.NAMES in it["domain"]?.jsonArray?.map { d -> d.jsonPrimitive.content }.orEmpty() },
            "the listed names go by the line",
        )
        assertTrue(
            byLine.any { CoreBlockedOnly.ADDRESSES in it["ip"]?.jsonArray?.map { d -> d.jsonPrimitive.content }.orEmpty() },
            "the listed addresses go by the line",
        )
        val last = rules.last()
        assertEquals("direct", last.getValue("outboundTag").jsonPrimitive.content, "what no rule claims goes straight out")

        val session = Json.parseToJsonElement(
            HostSession.text(line.core, bind = line.bind, geodataDir = line.geodataDir)
        ).jsonObject
        assertEquals("/data/geodata", session.getValue("geodata_dir").jsonPrimitive.content)
        assertEquals("en0", session.getValue("bind").jsonObject.getValue("interface").jsonPrimitive.content)
    }

    @Test
    fun aSessionWithoutAGeodataDirectoryStillRefusesBlockedOnlyAndOthersNameNone() = runTest {
        val refused = assertFailsWith<IllegalStateException> { HostSession.line(request(blockedOnly), noName) { null } }
        assertEquals("${HostSession.REFUSED}: ${CoreConfig.BLOCKED_ONLY_REFUSAL}", refused.message)

        var asked = 0
        val global = HostSession.line(request(Routing.Global), noName, geodataDir = { asked++; "/never" }) { null }
        assertEquals(0, asked)
        assertNull(global.geodataDir)
        assertFalse("geodata_dir" in HostSession.text(global.core, geodataDir = global.geodataDir))
    }

    @Test
    fun theListIsPutInTheDirectoryAsBuiltAndRepaired() = runTest {
        val dir = Files.createTempDirectory("mac-routing-geodata").resolve("geodata")
        try {
            assertEquals(dir.toString(), HostGeodata.refilterIn(dir))
            val file = dir.resolve(CoreBlockedOnly.FILE.name)
            val first = Files.readAllBytes(file)
            Files.write(file, byteArrayOf(1, 2, 3))
            HostGeodata.refilterIn(dir)
            assertTrue(first.contentEquals(Files.readAllBytes(file)), "a file that is not the built one is replaced")
            assertFalse(Files.exists(dir.resolve("${CoreBlockedOnly.FILE.name}.partial")))
        } finally {
            dir.parent.toFile().deleteRecursively()
        }
    }

    /** A source test: the manager cannot be started in a test (it owns a tunnel and the system's proxy). */
    @Test
    fun theManagerAsksWhereARulesLiveFromTheRoutingSettingsAlone() {
        val manager = File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText()
        assertEquals(
            2,
            manager.split("desktopRulesHome(routingSettings.needsRules)").size - 1,
            "the connect and a line behind the tunnel each ask"
        )
        assertEquals(3, manager.split("coreDirectDns(").size - 1, "the definition and the two askers")
    }

    /** A source test too: whom each line of a session asks for its server's name, on which interface, and what the tunnel keeps out. */
    @Test
    fun everyLineOfASessionIsToldWhomToAskForItsServersName() {
        val manager = File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText()
        fun part(from: String, to: String) = manager.substringAfter(from).substringBefore(to).also { assertTrue(it.length < 8_000, from) }

        val first = part("suspend fun startFirstLine() {", "if (requestGeneration != generation)")
        assertTrue("resolvers = ownResolvers" in first, "a first line is not told the network's resolvers")
        assertTrue("dnsServer = ownResolvers?.let(DesktopDnsResolver::engineServers)" in first, "nor is a room")
        assertTrue("if (desktopMode == DesktopMode.SystemProxy) null else machinesResolvers" in manager)

        val looked = part("val boundInterface = when (line.desktopMode) {", "for (step in toTry.steps) {")
        assertTrue("DesktopMode.MacTun -> MacOsTunController.defaultInterfaceName()" in looked, "a Mac's probe asks inside the tunnel")

        val tunnel = part("private suspend fun startMacTun(", "private suspend fun clearOwnProxyLeftovers()")
        assertTrue("serverAddress = lineServer" in tunnel, "behind another VPN, the address the line dials is kept out")

        val spared = part("private fun windowsSpared(", "\n    }\n")
        assertTrue("lineServer" in spared, "the Windows tunnel spares another address than the line dials")
    }

    /** A source test as well: the Mac tunnel's hold refuses what the app runs itself, so no line of a session is left to the app. */
    @Test
    fun everyLineOfAMacTunnelSessionIsRunByTheHelper() {
        val manager = File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText()
        fun count(what: String) = manager.split(what).size - 1

        assertEquals(1, count("val lineByHelper = desktopMode == DesktopMode.MacTun"))
        assertEquals(2, count("byHelper = lineByHelper"), "a first line: a room and a core")
        assertEquals(2, count("byHelper = line.runByHelper()"), "a line that comes later: a room and a core")
        assertEquals(1, count("LineRequest("), "a line is asked for in one place")
        assertEquals(1, count("runner = macOsTunController.takeIf { byHelper }"))

        val look = manager.substringAfter("for (step in toTry.steps) {").substringBefore("when (tryBehindTun(")
        assertTrue(look.length < 2_000)
        assertTrue(
            "!(line.desktopMode == DesktopMode.MacTun && macOsTunController.blockStands)" in look,
            "a probe is the app's own program: behind the hold every other server would fail it"
        )
    }

    /** And one more: a session started again keeps its hold, and every way a start can end gives it back. */
    @Test
    fun aSessionStartedAgainKeepsTheHoldAndAFailedStartEndsIt() {
        val manager = File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText()

        val again = manager.substringAfter("addLog(\"Restarting desktop VPN for selected location\")").lines().take(3).joinToString("\n")
        assertTrue("stopDesktopMode(finalStatus = false, restarting = true)" in again, again)

        val stop = manager.substringAfter("private suspend fun stopDesktopMode(").substringBefore("pacServer.stop()")
        assertTrue("macOsTunController.stop(restarting && DesktopMode.current() == DesktopMode.MacTun)" in stop)
        assertTrue("} else if (!restarting) {\n                    macOsTunController.endRestart()" in stop, "a start that failed before its tunnel")

        val start = manager.substringAfter("private suspend fun startDesktopMode(").substringBefore("try {")
        assertEquals(2, start.split("macOsTunController.endRestart()").size - 1, "another mode, and no server to start")
    }

    // The session the engine serves the Mac's tunnel from: the core's `tun`
    // inbound beside its port, the name rule naming both, and the interface
    // with the socket the engine asks for its descriptor on.
    @Test
    fun aLineInATunnelTheEngineServesNamesTheInterfaceAndTheSocket() = runTest {
        val handed = EngineTunnel("utun231", "/var/run/org.olcbox.app.tunneld.sock")
        val asked = LineRequest(
            spec = requireNotNull(LinkParser.parse(reality)),
            kind = "Vless",
            port = 10808,
            routing = Routing.Global,
            verboseLogs = false,
            login = SocksLogin("session-user", "session-pass"),
            serverResolver = null,
            autoDetectInterface = true,
            bindInterface = "en0",
            anotherPort = { error("one process, one port") },
            tunnel = handed,
        )
        val line = HostSession.line(asked, noName) { "en0" }
        val core = Json.parseToJsonElement(line.core).jsonObject
        val inbounds = core.getValue("inbounds").jsonArray.map { it.jsonObject }
        assertEquals(listOf("in", "tun"), inbounds.map { it.getValue("tag").jsonPrimitive.content })
        assertEquals("password", inbounds[0].getValue("settings").jsonObject.getValue("auth").jsonPrimitive.content)
        val session = Json.parseToJsonElement(HostSession.text(line.core, bind = line.bind, tunnel = handed)).jsonObject
        val tunnel = session.getValue("tunnel").jsonObject
        assertEquals("utun231", tunnel.getValue("interface").jsonPrimitive.content)
        assertEquals("/var/run/org.olcbox.app.tunneld.sock", tunnel.getValue("socket").jsonPrimitive.content)
    }
}
