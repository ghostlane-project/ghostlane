package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.ListedSets
import org.olcbox.app.net.ReadySets
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.core.CoreConfig
import org.olcbox.app.net.core.CoreFixtures
import org.olcbox.app.net.core.CoreInbound
import org.olcbox.app.net.core.CoreLines
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.ProgramSupport
import org.olcbox.app.vpn.DesktopSocksProxySettings
import org.olcbox.app.vpn.LanCores
import org.olcbox.app.vpn.desktop.engine.DesktopEngineHost
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import org.olcbox.app.vpn.desktop.engine.LineRequest
import org.olcbox.app.vpn.desktop.engine.LineRunner
import org.olcbox.app.vpn.desktop.engine.SessionHooks
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The engine host without the engine: what the session file holds for a
 * line, how a server named by a hostname is asked for and pinned, and how a
 * run is started, read and stopped, against stand-in programs that speak the
 * engine's contract (on a system with a POSIX shell). The real engine runs in
 * HostEngineRealTest, under scripts/desktop-checks/proxy.sh.
 */
class HostEngineTest {
    private val scratch: Path = Files.createTempDirectory("host-engine-test")
    private val programs: Path = Files.createDirectories(scratch.resolve("programs"))
    private val sessions: Path = Files.createDirectories(scratch.resolve("sessions"))

    @AfterTest
    fun clean() {
        scratch.toFile().deleteRecursively()
    }

    private val reality =
        "vless://11111111-1111-1111-1111-111111111111@192.0.2.7:443?security=reality&encryption=none" +
            "&pbk=${CoreFixtures.PUBLIC_KEY}&sid=ab12cd34&fp=chrome&sni=www.microsoft.com&flow=xtls-rprx-vision&type=tcp#line"
    private val named = reality.replace("@192.0.2.7:", "@server.example.test:")

    private fun request(
        link: String,
        port: Int = 10808,
        login: SocksLogin? = null,
        routing: Routing = Routing.Global,
        resolver: DirectDns? = null,
        autoDetect: Boolean = false,
        bind: String? = null,
        runner: LineRunner? = null,
        beforeLaunch: suspend (String, String?) -> Unit = { _, _ -> },
        tunnel: EngineTunnel? = null,
        groups: GroupsLaunch? = null,
    ) = LineRequest(
        spec = requireNotNull(LinkParser.parse(link)),
        kind = "Vless",
        port = port,
        routing = routing,
        verboseLogs = false,
        login = login,
        serverResolver = resolver,
        autoDetectInterface = autoDetect,
        bindInterface = bind,
        anotherPort = { error("a line of one process asks for no second port") },
        runner = runner,
        beforeLaunch = beforeLaunch,
        tunnel = tunnel,
        groups = groups,
    )

    private val noName: ServerAddress = { host, _, _ -> error("asked for $host") }

    private val log = mutableListOf<String>()

    private val host = DesktopEngineHost(
        log = { line -> synchronized(log) { log += line } },
        windowsTunOutput = {},
        session = object : SessionHooks {
            override fun lineDied(what: String) {}
            override fun wayOutChanged(interfaceName: String?) {}
        },
    )

    private fun logText(): String = synchronized(log) { log.joinToString("\n") }

    @Test
    fun aSessionWithGroupsLooksNoServerUpAndPinsNone() = runTest {
        val launch = GroupsLaunch(
            url = "https://lists.example.org/abc",
            label = "lists",
            groups = ListGroups(
                listOf(ServerGroup("Main", GroupKind.SELECT, listOf(GroupTarget.Server("NL")), "NL")),
                emptyList(), emptyList(), GroupTarget.Group("Main")
            ),
            servers = mapOf("NL" to LinkParser.parse("trojan://made-up@nl.example.com:443#nl")!!),
            choices = emptyMap(),
        )
        val login = SocksLogin("session-user", "session-pass")
        val asked = request(reality, login = login, tunnel = EngineTunnel("Ghostlane-Tun"), groups = launch)
        val line = HostSession.line(asked, noName) { null }

        assertFalse(line.pinned)
        assertEquals(1, line.groups?.servers)
        assertTrue("nl.example.com" in line.core)
        val input = launch.input(asked.routing, DirectDns.Servers(emptyList()), ProgramSupport.BY_PATH)
        assertEquals(
            CoreInbound.groups(input, CoreInbound.Plan(CoreInbound.System(10808, login))).config,
            line.core
        )
    }

    @Test
    fun aLineIsTheBuildersConfigInASessionOfProtocolOne() = runTest {
        val asked = request(reality)
        val line = HostSession.line(asked, noName) { null }
        assertEquals(CoreInbound.build(asked.spec, CoreInbound.Plan(CoreInbound.Proxy(10808))), line.core)
        assertFalse(line.pinned)
        assertNull(line.bind)

        val session = Json.parseToJsonElement(HostSession.text(line.core, bind = line.bind)).jsonObject
        assertEquals(setOf("version", "core"), session.keys)
        assertEquals(1, session.getValue("version").jsonPrimitive.int)
        assertEquals(Json.parseToJsonElement(line.core), session.getValue("core"))
        // Proxy mode with no login: the port is the device's apps', on loopback.
        val inbound = session.getValue("core").jsonObject.getValue("inbounds").jsonArray.single().jsonObject
        assertEquals("127.0.0.1", inbound.getValue("listen").jsonPrimitive.content)
        assertEquals(10808, inbound.getValue("port").jsonPrimitive.int)
        assertEquals("noauth", inbound.getValue("settings").jsonObject.getValue("auth").jsonPrimitive.content)
    }

    @Test
    fun aLineWhoseCoreServesTheTunnelIsTheSystemsPlanAndItsSessionNamesTheInterface() = runTest {
        val login = SocksLogin("session-user", "session-pass")
        val asked = request(reality, login = login, tunnel = EngineTunnel("Ghostlane-Tun"))
        val line = HostSession.line(asked, noName) { null }
        assertEquals(CoreInbound.build(asked.spec, CoreInbound.Plan(CoreInbound.System(10808, login))), line.core)
        val inbounds = Json.parseToJsonElement(line.core).jsonObject.getValue("inbounds").jsonArray
        assertEquals(listOf("socks", "tun"), inbounds.map { it.jsonObject.getValue("protocol").jsonPrimitive.content })

        val session = Json.parseToJsonElement(HostSession.text(line.core, tunnel = asked.tunnel)).jsonObject
        assertEquals("Ghostlane-Tun", session.getValue("tunnel").jsonObject.getValue("interface").jsonPrimitive.content)
        // The port beside the tunnel is the app's alone.
        assertFailsWith<IllegalStateException> { HostSession.line(request(reality, tunnel = EngineTunnel("Ghostlane-Tun")), noName) { null } }
    }

    @Test
    fun theLoginTheSessionNamesIsDemanded() = runTest {
        val login = SocksLogin("session-user", "session-pass")
        val line = HostSession.line(request(reality, login = login), noName) { null }
        val settings = Json.parseToJsonElement(line.core).jsonObject.getValue("inbounds").jsonArray.single()
            .jsonObject.getValue("settings").jsonObject
        assertEquals("password", settings.getValue("auth").jsonPrimitive.content)
        val account = settings.getValue("accounts").jsonArray.single().jsonObject
        assertEquals("session-user", account.getValue("user").jsonPrimitive.content)
        assertEquals("session-pass", account.getValue("pass").jsonPrimitive.content)
    }

    @Test
    fun lanSharingWritesTheLanInboundWithItsLoginIntoTheLinesCoreAndNoneWhenOff() = runTest {
        val sharing = DesktopSocksProxySettings(
            shareOnLan = true,
            lanAddress = "192.168.50.10",
            lanNetworkId = "192.168.50.1|aa:bb:cc:dd:ee:ff",
            lanPort = 10818,
            lanUsername = "ghostlane-guest",
            lanPassword = "generated-lan-password",
        )
        val asked = request(reality)

        val off = HostSession.line(asked, noName, sharing.copy(shareOnLan = false)) { null }
        assertNull(off.lan)
        assertEquals(CoreInbound.build(asked.spec, CoreInbound.Plan(CoreInbound.Proxy(10808))), off.core)
        val offInbounds = Json.parseToJsonElement(off.core).jsonObject.getValue("inbounds").jsonArray.map { it.jsonObject }
        assertEquals(listOf(CoreInbound.TAG), offInbounds.map { it.getValue("tag").jsonPrimitive.content })
        assertFalse("ghostlane-guest" in off.core)
        assertFalse("generated-lan-password" in off.core)

        val on = HostSession.line(asked, noName, sharing) { null }
        assertEquals(
            CoreInbound.build(
                asked.spec,
                CoreInbound.Plan(
                    CoreInbound.Proxy(10808),
                    CoreInbound.Lan("192.168.50.10", 10818, SocksLogin("ghostlane-guest", "generated-lan-password")),
                ),
            ),
            on.core,
        )
        val inbounds = Json.parseToJsonElement(on.core).jsonObject.getValue("inbounds").jsonArray.map { it.jsonObject }
        assertEquals(listOf(CoreInbound.TAG, CoreInbound.LAN_TAG), inbounds.map { it.getValue("tag").jsonPrimitive.content })
        val lan = inbounds.last()
        assertEquals("socks", lan.getValue("protocol").jsonPrimitive.content)
        assertEquals("192.168.50.10", lan.getValue("listen").jsonPrimitive.content)
        assertEquals(10818, lan.getValue("port").jsonPrimitive.int)
        val settings = lan.getValue("settings").jsonObject
        assertEquals("password", settings.getValue("auth").jsonPrimitive.content)
        assertTrue(settings.getValue("udp").jsonPrimitive.boolean)
        assertTrue(settings.getValue("allowUnauthenticatedLan").jsonPrimitive.boolean)
        val account = settings.getValue("accounts").jsonArray.single().jsonObject
        assertEquals("ghostlane-guest", account.getValue("user").jsonPrimitive.content)
        assertEquals("generated-lan-password", account.getValue("pass").jsonPrimitive.content)

        val badAddress = assertFailsWith<IllegalStateException> {
            HostSession.line(asked, noName, sharing.copy(lanAddress = "0.0.0.0")) { null }
        }
        assertEquals("${HostSession.REFUSED}: ${CoreInbound.LAN_ADDRESS_REFUSAL}", badAddress.message)
        val blankLogin = assertFailsWith<IllegalStateException> {
            HostSession.line(asked, noName, sharing.copy(lanPassword = " ")) { null }
        }
        assertEquals("${HostSession.REFUSED}: ${CoreInbound.LAN_LOGIN_REFUSAL}", blankLogin.message)
        val clash = assertFailsWith<IllegalStateException> {
            HostSession.line(request(reality, port = 10818), noName, sharing) { null }
        }
        assertEquals("${HostSession.REFUSED}: ${CoreInbound.LAN_PORT_REFUSAL}", clash.message)
    }

    @Test
    fun theEngineReadsTheSessionsLanSettingsAndSkipsAnUntrustedNetwork() = runTest {
        if (!posix()) return@runTest
        val program = standIn(protocol = 1, run = SERVES)
        val sharing = DesktopSocksProxySettings(
            shareOnLan = true,
            lanAddress = "192.168.50.10",
            lanNetworkId = "192.168.50.1|aa:bb:cc:dd:ee:ff",
            lanPort = 10818,
            lanUsername = "ghostlane-guest",
            lanPassword = "generated-lan-password",
        )
        val trusted = HostEngine(
            host,
            binary = { program },
            serverAddress = noName,
            sessionParent = sessions,
            lanSettings = { sharing },
            lanNetworkProblem = { null },
            lanPortHeld = { false },
        )
        val started = trusted.line.start(request(reality, port = 41080))
        try {
            val written = sessions.toFile().listFiles()!!.single().resolve(HostProcess.SESSION_FILE).readText()
            val tags = Json.parseToJsonElement(written).jsonObject.getValue("core").jsonObject
                .getValue("inbounds").jsonArray.map { it.jsonObject.getValue("tag").jsonPrimitive.content }
            assertEquals(listOf(CoreInbound.TAG, CoreInbound.LAN_TAG), tags)
        } finally {
            trusted.line.stopNow()
        }
        assertFalse(started.alive())

        val untrusted = HostEngine(
            host,
            binary = { program },
            serverAddress = noName,
            sessionParent = sessions,
            lanSettings = { sharing },
            lanNetworkProblem = { "This is a different local network; select the LAN interface again before sharing" },
            lanPortHeld = { false },
        )
        val withoutLan = untrusted.line.start(request(reality, port = 41080))
        try {
            val written = sessions.toFile().listFiles()!!.single().resolve(HostProcess.SESSION_FILE).readText()
            val tags = Json.parseToJsonElement(written).jsonObject.getValue("core").jsonObject
                .getValue("inbounds").jsonArray.map { it.jsonObject.getValue("tag").jsonPrimitive.content }
            assertEquals(listOf(CoreInbound.TAG), tags)
        } finally {
            untrusted.line.stopNow()
        }
        assertFalse(withoutLan.alive())
        assertTrue("different local network" in logText(), logText())
    }

    /**
     * A LAN port held by another program, or a LAN plan the core refuses, costs
     * LAN sharing alone. The line still starts, and the session says why there
     * is no LAN inbound for the proxy to bind.
     */
    @Test
    fun aHeldOrRefusedLanPortLeavesTheLineRunningWithoutLan() = runTest {
        if (!posix()) return@runTest
        val program = standIn(protocol = 1, run = SERVES)
        val sharing = DesktopSocksProxySettings(
            shareOnLan = true,
            lanAddress = "192.168.50.10",
            lanNetworkId = "192.168.50.1|aa:bb:cc:dd:ee:ff",
            lanPort = 10818,
            lanUsername = "ghostlane-guest",
            lanPassword = "generated-lan-password",
        )
        fun writtenTags(): List<String> = sessions.toFile().listFiles()!!.single()
            .resolve(HostProcess.SESSION_FILE).readText()
            .let { Json.parseToJsonElement(it).jsonObject.getValue("core").jsonObject }
            .getValue("inbounds").jsonArray.map { it.jsonObject.getValue("tag").jsonPrimitive.content }

        val held = HostEngine(
            host,
            binary = { program },
            serverAddress = noName,
            sessionParent = sessions,
            lanSettings = { sharing },
            lanNetworkProblem = { null },
            lanPortHeld = { true },
        )
        val withHeldPort = held.line.start(request(reality, port = 41080))
        try {
            assertEquals(listOf(CoreInbound.TAG), writtenTags(), "the line is written without the LAN inbound")
            assertNull(LanCores.currentLine().lan)
            assertTrue("already in use" in LanCores.currentLine().reason.orEmpty(), "the reason is kept for the proxy")
            assertTrue("LAN sharing was left out" in logText(), logText())
        } finally {
            held.line.stopNow()
        }
        assertFalse(withHeldPort.alive())

        val refused = HostEngine(
            host,
            binary = { program },
            serverAddress = noName,
            sessionParent = sessions,
            lanSettings = { sharing.copy(lanPort = 41080) },
            lanNetworkProblem = { null },
            lanPortHeld = { false },
        )
        val withRefusedPlan = refused.line.start(request(reality, port = 41080))
        try {
            assertEquals(listOf(CoreInbound.TAG), writtenTags(), "the line is written without the LAN inbound")
            assertEquals(CoreInbound.LAN_PORT_REFUSAL, LanCores.currentLine().reason)
        } finally {
            refused.line.stopNow()
        }
        assertFalse(withRefusedPlan.alive())
    }

    /**
     * Asked of the resolver the session names, before anything runs, and the
     * engine is given the address: the core would ask the system's resolver,
     * which behind a tun is the tun's.
     */
    @Test
    fun aServerNamedByAHostnameIsAskedOfTheSessionsResolverAndPinned() = runTest {
        val asked = mutableListOf<Pair<String, DirectDns?>>()
        val resolver = DirectDns.Servers(listOf("198.51.100.53"))
        val request = request(named, resolver = resolver)
        val line = HostSession.line(request, { name, on, _ -> asked += name to on; "192.0.2.9" }) { null }
        assertEquals(listOf<Pair<String, DirectDns?>>("server.example.test" to resolver), asked)
        assertTrue(line.pinned)
        assertEquals(
            CoreInbound.build(CoreLines.pinHost(request.spec, "192.0.2.9"), CoreInbound.Plan(CoreInbound.Proxy(10808))),
            line.core
        )
        assertTrue("\"192.0.2.9\"" in line.core, "the address is not in the core half")
        assertFalse("server.example.test" in line.core, "the core half still names the server by its name")
    }

    @Test
    fun aNameThatDoesNotResolveStartsNoEngine() = runTest {
        var programs = 0
        val engine = HostEngine(
            host,
            binary = { programs++; error("no program in this test") },
            serverAddress = { _, _, _ -> error("the server's name did not resolve") },
        )
        val failed = assertFailsWith<IllegalStateException> { engine.line.start(request(named)) }
        assertEquals("the server's name did not resolve", failed.message)
        assertEquals(0, programs, "a program was looked for before the line was written")
    }

    @Test
    fun aLineTheCoreRefusesStartsNoEngine() = runTest {
        var programs = 0
        val engine = HostEngine(host, binary = { programs++; error("no program in this test") }, serverAddress = noName)
        val blocked = Routing.Rules(scratch.toString(), DirectDns.System, Routing.Policy.BlockedOnly)
        val onlyBlocked = assertFailsWith<IllegalStateException> { engine.line.start(request(reality, routing = blocked)) }
        // The list is the app's to give (HostGeodata); what the core refuses here is a resolver it cannot name.
        assertEquals(
            "${HostSession.REFUSED}: the Rust core cannot name the system resolver: give it an address",
            onlyBlocked.message
        )
        val noPort = assertFailsWith<IllegalStateException> { engine.line.start(request(reality, port = 0)) }
        assertEquals("${HostSession.REFUSED}: ${CoreInbound.PORT_REFUSAL}", noPort.message)
        assertEquals(0, programs)
    }

    /** The sets a server list names: a file in the engine's geodata directory, or left out with a word in the log. */
    @Test
    fun aListsSetsAreReadFromTheDirectoryTheyWerePutIn() = runTest {
        val dns = DirectDns.Servers(listOf("192.0.2.53"))
        val listed = ListedSets(
            block = listOf("bad.example"), ready = ReadySets("key", names = setOf(RouteStep.Tunnel), addresses = emptySet()), onlyListed = true,
        )
        val asked = request(reality, routing = Routing.Rules("/unused", dns, Routing.Policy.Tunnel, listed = listed))
        val line = HostSession.line(asked, noName, setsDir = { key -> "/data/$key" }) { null }
        assertEquals("/data/key", line.geodataDir)
        assertFalse(line.setsLeftOut)
        assertTrue("ext:listed.dat:tunnel" in line.core, line.core)

        val without = HostSession.line(asked, noName, setsDir = { null }) { null }
        assertNull(without.geodataDir)
        assertTrue(without.setsLeftOut)
        assertFalse("listed.dat" in without.core, without.core)
        assertTrue("domain:bad.example" in without.core, without.core)

        // Beside Re:filter's list, whose directory it is.
        val blocked = request(reality, routing = Routing.Rules("/unused", dns, Routing.Policy.BlockedOnly, listed = listed))
        val both = HostSession.line(blocked, noName, geodataDir = { "/data/geodata" }, setsDir = { "/data/geodata" }) { null }
        assertEquals("/data/geodata", both.geodataDir)
        assertTrue("ext:listed.dat:tunnel" in both.core && "ext:refilter.dat:domains" in both.core, both.core)
    }

    @Test
    fun besideTheLinuxTunTheSocketsAreBound() = runTest {
        val found = HostSession.line(request(reality, autoDetect = true), noName) { "eth7" }
        assertEquals("eth7", found.bind)
        val session = Json.parseToJsonElement(HostSession.text(found.core, bind = found.bind)).jsonObject
        assertEquals("eth7", session.getValue("bind").jsonObject.getValue("interface").jsonPrimitive.content)
        assertEquals("wlan3", HostSession.line(request(reality, autoDetect = true, bind = "wlan3"), noName) { "eth7" }.bind)
        assertNull(HostSession.line(request(reality), noName) { "eth7" }.bind)
    }

    /** A name is asked for the way its line will leave: on the interface the line is bound to, the machine's own included. */
    @Test
    fun aServersNameIsAskedOnTheInterfaceItsLineIsBoundTo() = runTest {
        val asked = mutableListOf<String?>()
        val address: ServerAddress = { _, _, bind -> asked += bind; "192.0.2.9" }
        for (request in listOf(request(named, autoDetect = true), request(named, autoDetect = true, bind = "wlan3"), request(named))) {
            val line = HostSession.line(request, address) { "eth7" }
            assertEquals(line.bind, asked.last())
        }
        assertEquals(listOf("eth7", "wlan3", null), asked)
    }

    @Test
    fun theSessionFileIsTheUsersAlone() {
        if (!posix()) return
        val directory = HostProcess.privateDirectory(scratch)
        val file = HostProcess.writeSession(directory, "{}")
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(directory)))
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        assertEquals("{}", file.toFile().readText())
    }

    /** A run as the engine's contract has it: ready, served until its stdin closes, ended, its session gone. */
    @Test
    fun aRunServesUntilItsStdinClosesAndLeavesNoSession() {
        if (!posix()) return
        val program = standIn(protocol = 1, run = SERVES)
        val events = mutableListOf<HostEvent>()
        val run = HostProcess.run(program, """{"version":1,"core":{}}""", { synchronized(events) { events += it } }, {}, sessions)
        try {
            val start = run.awaitStart(10_000)
            assertIs<HostProcess.Start.Ready>(start)
            assertEquals("127.0.0.1:41080", start.inbounds.single().address)
            assertTrue(run.isAlive())
            assertEquals("""{"version":1,"core":{}}""", run.sessionFile.toFile().readText())
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(run.sessionFile)))
        } finally {
            run.stop()
        }
        assertFalse(run.isAlive())
        assertEquals(0, run.exitCode())
        assertTrue(run.stopAsked)
        assertEquals(HostEndReason.StdinClosed, run.ended?.reason)
        assertFalse(Files.exists(run.sessionFile.parent), "the session's directory outlived the run")
        assertTrue(synchronized(events) { events.any { it is HostEvent.Log && it.line == "standing in" } })
    }

    @Test
    fun aRunThatEndsAtOnceSaysWhy() {
        if (!posix()) return
        val run = HostProcess.run(standIn(protocol = 1, run = FAILS), """{"version":1,"core":{}}""", {}, {}, sessions)
        val start = assertIs<HostProcess.Start.Ended>(run.awaitStart(10_000))
        assertEquals(HostFailure.Start, start.ended?.code)
        assertEquals("the core could not start: address in use", start.ended?.message)
        assertEquals(1, start.exitCode)
        run.stop()
        assertFalse(Files.exists(run.sessionFile.parent))
    }

    /** The line of a session on the engine, from the start to the stop, with the stand-in as the engine. */
    @Test
    fun aLineIsStartedAndStoppedThroughTheEngine() = runTest {
        if (!posix()) return@runTest
        val program = standIn(protocol = 1, run = SERVES)
        val engine = HostEngine(host, binary = { program }, serverAddress = noName, sessionParent = sessions)
        val started = engine.line.start(request(reality, port = 41080))
        assertTrue(started.alive())
        assertTrue(engine.line.anyRunning())
        assertNull(started.exitCode())
        assertTrue(engine.line.runningProcesses().isNotEmpty())
        assertTrue("ghostlane-engine (Vless) starting on 127.0.0.1:41080" in started.said, started.said)
        engine.line.stopNow()
        assertFalse(started.alive())
        assertFalse(engine.line.anyRunning())
        assertEquals(0, started.exitCode())
        val said = logText()
        assertTrue("ghostlane-engine 0.10.0 at 0123456789ab" in said, said)
        assertTrue("ghostlane-engine: core: standing in" in said, said)
        assertTrue("ghostlane-engine: ended (stdin_closed)" in said, said)
        assertEquals(emptyList(), sessions.toFile().listFiles().orEmpty().toList(), "a session file outlived its run")
    }

    /** Whoever asked for the line hears which address it will dial, and the line's program waits for them. */
    @Test
    fun theServersAddressIsToldBeforeTheLinesProgramRuns() = runTest {
        if (!posix()) return@runTest
        val program = standIn(protocol = 1, run = SERVES)
        val engine = HostEngine(host, binary = { program }, serverAddress = { _, _, _ -> "192.0.2.9" }, sessionParent = sessions)
        for ((link, address) in listOf(named to "192.0.2.9", reality to "192.0.2.7")) {
            val told = mutableListOf<Pair<String, Boolean>>()
            val asked = request(link, beforeLaunch = { server, _ ->
                delay(50)
                told += server to engine.line.anyRunning()
            })
            engine.line.start(asked)
            assertEquals(listOf(address to false), told, "the address, and whether the program ran already")
            assertTrue(engine.line.anyRunning())
            engine.line.stopNow()
        }
    }

    /** The second server an XHTTP line may take its answers from is resolved as the first is, and named for who keeps it out of the tunnel. */
    @Test
    fun theSecondServersNameIsResolvedOutsideTheTunnelToo() = runTest {
        if (!posix()) return@runTest
        val names = mutableListOf<String>()
        val addresses = mapOf("cdn.example.com" to "192.0.2.9", "down.example.com" to "192.0.2.10")
        val engine = HostEngine(
            host, binary = { standIn(protocol = 1, run = SERVES) },
            serverAddress = { name, _, _ -> names += name; addresses.getValue(name) }, sessionParent = sessions,
        )
        fun split(server: String, second: String) = "vless://u@$server:443?security=tls&sni=s.example&type=xhttp&extra=" +
            java.net.URLEncoder.encode("""{"downloadSettings":{"address":"$second","port":443,"security":"tls"}}""", Charsets.UTF_8)
        for ((link, want, before) in listOf(
            Triple(split("cdn.example.com", "down.example.com"), "192.0.2.9" to "192.0.2.10", "192.0.2.9" to "192.0.2.10"),
            // A server given by its address is known from the link.
            Triple(split("192.0.2.7", "192.0.2.8"), null to "192.0.2.8", "192.0.2.7" to "192.0.2.8"),
            Triple(reality, null to null, "192.0.2.7" to null),
        )) {
            val told = mutableListOf<Pair<String, String?>>()
            val started = engine.line.start(request(link, beforeLaunch = { server, second -> told += server to second }))
            assertEquals(want, started.server to started.download, link)
            assertEquals(listOf(before), told, "both are kept out of the tunnel before the line's program runs")
            engine.line.stopNow()
        }
        assertEquals(addresses.keys.toList(), names)
    }

    /**
     * Under the Mac's kill switch the line's program is the helper's to run. The app reads it from the file it
     * named, events and other lines alike, and ends it without waiting for a stdin that is not its own to close.
     */
    @Test
    fun aLineTheHelperRunsIsReadFromItsFileAndEndedAtOnce() = runTest {
        if (!posix()) return@runTest
        val program = standIn(protocol = 1, run = SERVES_AND_GRUMBLES)
        val engine = HostEngine(host, binary = { program }, serverAddress = noName, sessionParent = sessions)
        val helper = StandInHelper()
        val started = engine.line.start(request(reality, port = 41080, runner = helper))
        val process = helper.ran.single()
        assertTrue(started.alive())
        assertNull(started.exitCode())
        assertEquals(listOf(process.pid()), engine.line.runningProcesses().map { it.pid() })

        val stopping = TimeSource.Monotonic.markNow()
        engine.line.stopNow()
        val took = stopping.elapsedNow()
        assertFalse(process.isAlive)
        assertFalse(started.alive())
        assertTrue(took < 2.seconds, "the stop waited $took for a stdin the app does not hold")
        val said = logText()
        assertTrue("run by the tunnel helper" in said, said)
        assertTrue("ghostlane-engine: core: standing in" in said, said)
        assertTrue("ghostlane-engine: a line for people" in said, said)
        assertEquals(emptyList(), sessions.toFile().listFiles().orEmpty().toList(), "a session file outlived its run")
    }

    @Test
    fun aLineTheHelperDoesNotRunLeavesNothing() = runTest {
        if (!posix()) return@runTest
        val program = standIn(protocol = 1, run = SERVES)
        val engine = HostEngine(host, binary = { program }, serverAddress = noName, sessionParent = sessions)
        val refuses = object : LineRunner {
            override val blockStands = true
            override suspend fun startLine(binary: Path, arguments: List<String>, said: Path): Process =
                error("the tunnel helper could not run the line's program: not signed by this team")
        }
        val failed = assertFailsWith<IllegalStateException> { engine.line.start(request(reality, runner = refuses)) }
        assertEquals("the tunnel helper could not run the line's program: not signed by this team", failed.message)
        assertFalse(engine.line.anyRunning())
        assertEquals(emptyList(), sessions.toFile().listFiles().orEmpty().toList(), "a session file outlived its run")
    }

    /** Gone before the helper could name its process: what it printed is what the connect that failed says. */
    @Test
    fun aLineThatEndsBeforeTheHelperLooksFailsWithTheEnginesSentence() = runTest {
        if (!posix()) return@runTest
        val program = standIn(protocol = 1, run = FAILS)
        val engine = HostEngine(host, binary = { program }, serverAddress = noName, sessionParent = sessions)
        val failed = assertFailsWith<IllegalStateException> { engine.line.start(request(reality, runner = StandInHelper())) }
        assertEquals("ghostlane-engine did not start the line: start: the core could not start: address in use", failed.message)
        assertFalse(engine.line.anyRunning())
        assertEquals(emptyList(), sessions.toFile().listFiles().orEmpty().toList(), "a session file outlived its run")
    }

    /** Given up while the helper still starts the program: the app knows of it all the same, and ends it. */
    @Test
    fun aStartThatIsGivenUpLeavesNoProgramNobodyCanEnd(): Unit = runBlocking {
        if (!posix()) return@runBlocking
        val program = standIn(protocol = 1, run = SERVES_AND_GRUMBLES)
        val engine = HostEngine(host, binary = { program }, serverAddress = noName, sessionParent = sessions)
        val helper = StandInHelper()
        val starting = launch(Dispatchers.Default) { engine.line.start(request(reality, port = 41080, runner = helper)) }
        withTimeout(10.seconds) { while (helper.ran.isEmpty()) delay(10) }
        starting.cancelAndJoin()
        engine.line.stopNow()
        assertFalse(helper.ran.single().isAlive, "a program nobody knows of was left in the group the block lets out")
        assertEquals(emptyList(), sessions.toFile().listFiles().orEmpty().toList(), "a session file outlived its run")
    }

    @Test
    fun aStartTheEngineRefusesFailsWithTheEnginesSentence() = runTest {
        if (!posix()) return@runTest
        val program = standIn(protocol = 1, run = FAILS)
        val engine = HostEngine(host, binary = { program }, serverAddress = noName, sessionParent = sessions)
        val failed = assertFailsWith<IllegalStateException> { engine.line.start(request(reality)) }
        assertEquals("ghostlane-engine did not start the line: start: the core could not start: address in use", failed.message)
        assertFalse(engine.line.anyRunning())
    }

    @Test
    fun aProgramOfAnotherProtocolIsNotRun() = runTest {
        if (!posix()) return@runTest
        val program = standIn(protocol = 2, run = SERVES)
        val engine = HostEngine(host, binary = { program }, serverAddress = noName, sessionParent = sessions)
        val failed = assertFailsWith<IllegalStateException> { engine.line.start(request(reality)) }
        assertEquals("ghostlane-engine reads protocol 2; this app writes protocol 1", failed.message)
        assertFalse(engine.line.anyRunning())
    }

    private fun posix(): Boolean = "posix" in FileSystems.getDefault().supportedFileAttributeViews()

    /** A program that answers `version` with [protocol] and `run` as [run] says, as the engine prints its lines. */
    @Test
    fun theLineHearsThatItsEngineTookTheTunnel() = runBlocking {
        if (!posix()) return@runBlocking
        val serving = listOf(
            SERVES[0],
            """    echo '{"event":"tunnel","interface":"utun231","taken":true}'""",
            "    cat > /dev/null",
        )
        val program = standIn(protocol = 1, run = serving)
        val engine = HostEngine(host, binary = { program }, serverAddress = noName, sessionParent = sessions)
        val handed = EngineTunnel("utun231", "/var/run/tunneld")
        // Said by the engine before this one: not so for the one being started.
        val before = handed.newRun()
        before(HostEvent.Tunnel("utun231", taken = true))
        assertTrue(handed.taken)
        val asked = request(reality, port = 41080, login = SocksLogin("session-user", "session-pass"))
        engine.line.start(
            LineRequest(
                spec = asked.spec, kind = asked.kind, port = asked.port, routing = asked.routing, verboseLogs = false,
                login = asked.login, serverResolver = null, autoDetectInterface = false, bindInterface = null,
                anotherPort = asked.anotherPort, tunnel = handed,
            )
        )
        try {
            assertTrue(handed.awaitTaken(10_000))
            before(HostEvent.Ended(HostEndReason.StdinClosed, null, null))
            assertTrue(handed.taken, "the engine before is no longer heard")
            assertTrue("the engine serves the tunnel utun231" in logText(), logText())
        } finally {
            engine.line.stopNow()
        }
    }

    private fun standIn(protocol: Int, run: List<String>): Path {
        val name = "stand-in-$protocol-" + (if (run === FAILS) "fails" else "serves")
        val script = listOf(
            "#!/bin/sh",
            "case \"${'$'}1\" in",
            "  version)",
            "    echo '{\"event\":\"version\",\"engine\":\"0.10.0\",\"protocol\":$protocol," +
                "\"pin\":\"0123456789abcdef0123456789abcdef01234567\",\"boringssl\":true,\"rooms\":true,\"target\":\"stand-in\"}'",
            "    ;;",
            "  run)",
            "    [ \"${'$'}2\" = --session ] && [ -s \"${'$'}3\" ] || exit 2",
        ) + run + listOf(
            "    ;;",
            "  *) exit 2 ;;",
            "esac",
        )
        val file = programs.resolve(name).toFile()
        file.writeText(script.joinToString("\n", postfix = "\n"))
        file.setExecutable(true, true)
        return file.toPath()
    }

    private companion object {
        /** `run` that serves: ready, a log line, then held until stdin closes, then ended. */
        val SERVES = listOf(
            """    echo '{"event":"ready","inbounds":[{"tag":"in","address":"127.0.0.1:41080"}]}'""",
            """    echo '{"event":"log","source":"core","level":"info","line":"standing in"}'""",
            "    cat > /dev/null",
            """    echo '{"event":"ended","reason":"stdin_closed","code":null,"message":null}'""",
        )

        /** The same with a line on stderr, held by a process that a signal ends. */
        val SERVES_AND_GRUMBLES = listOf(
            "    echo 'a line for people' >&2",
            SERVES[0],
            SERVES[1],
            "    exec cat",
        )

        /** `run` that fails at once, as the engine does when its port is taken. */
        val FAILS = listOf(
            """    echo '{"event":"ended","reason":"failed","code":"start","message":"the core could not start: address in use"}'""",
            "    exit 1",
        )
    }
}
