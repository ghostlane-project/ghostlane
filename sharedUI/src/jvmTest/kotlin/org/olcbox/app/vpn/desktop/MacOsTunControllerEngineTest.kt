package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import org.olcbox.app.vpn.desktop.engine.host.HostEvent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.deleteIfExists
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The tunnel in front of ghostlane-engine: the helper is handed typed fields
 * and runs hev, which gives what it takes to the engine's SOCKS port. These
 * tests are about the verb that starts the tunnel, what travels with it, and
 * the kill switch's block kept around it; [MacOsTunControllerTest] holds what
 * is asked of the helper without a tunnel.
 */
class MacOsTunControllerEngineTest {

    private val idle = """{"ok":true,"state":"idle","logTail":"","protocol":7,"hold":false}"""
    private val running = """{"ok":true,"state":"running","pid":5,"logTail":"","protocol":7,"hold":false}"""
    private val runningHeld = """{"ok":true,"state":"running","pid":5,"logTail":"","protocol":7,"hold":true}"""
    private val idleHeld = """{"ok":true,"state":"idle","logTail":"","protocol":7,"hold":true}"""
    /** Held for a session without the kill switch. */
    private val runningPassing = """{"ok":true,"state":"running","pid":5,"logTail":"","protocol":7,"hold":true,"passing":true}"""
    private val idlePassing = """{"ok":true,"state":"idle","logTail":"","protocol":7,"hold":true,"passing":true}"""
    private val idleHeldBeforeHev = """{"ok":true,"state":"idle","logTail":"","protocol":4,"hold":true}"""
    /** The helper from before lines: it holds a block but runs no engine. */
    private val idleHeldBeforeLines = """{"ok":true,"state":"idle","logTail":"","protocol":3,"hold":true}"""
    private val steppingAside =
        """{"ok":false,"error":"the tunnel helper was updated and is restarting","restarting":true,"logTail":"","protocol":7,"hold":false,"line":0}"""

    private val addresses = listOf("203.0.113.7", "2001:db8::1")

    private fun controller(
        daemon: FakeDaemon,
        log: MutableList<String> = mutableListOf(),
        resolved: List<String> = addresses,
        tunName: String = "utun231",
        /** The interface the engine binds to; null behind another VPN. */
        wayOut: String? = "en0"
    ) = MacOsTunController(
        log::add,
        TunnelDaemonClient(daemon.path),
        { resolved },
        { tunName },
        { wayOut },
        MacTunDaemonClient(daemon.path),
    )

    private fun MacOsTunController.startEngine(
        corePort: Int = 18821,
        username: String = "",
        password: String = "",
        serverHost: String? = null,
        serverAddress: String? = null,
        killSwitch: Boolean = false,
    ) = runBlocking {
        start(
            corePort = corePort,
            username = username,
            password = password,
            serverHost = serverHost,
            serverAddress = serverAddress,
            killSwitch = killSwitch,
        )
    }

    private fun FakeDaemon.request(index: Int): JsonObject =
        Json.parseToJsonElement(requests[index].trim()).jsonObject

    private fun JsonObject.strings(key: String): List<String> =
        this[key]!!.jsonArray.map { it.jsonPrimitive.content }

    private fun FakeDaemon.tun(index: Int = requests.lastIndex): JsonObject = request(index)

    @Test fun everyResolvedServerAddressBecomesAnExclusion() {
        assertEquals(
            listOf("203.0.113.7/32", "198.51.100.9/32", "2001:db8::1/128"),
            MacOsTunController.excludeCidrs(listOf("203.0.113.7", "198.51.100.9", "2001:db8::1"))
        )
    }

    @Test fun theInterfaceBehindTheDefaultRouteIsNotATun() {
        val route = """route to: default
            destination: default
                  interface: en0"""
        assertEquals("en0", MacOsTunController.defaultInterfaceName(route))
        assertNull(MacOsTunController.defaultInterfaceName(route.replace("en0", "utun7")))
    }

    @Test fun theTunsNameIsOneNoInterfaceHas() {
        assertEquals("utun225", MacOsTunController.freeTunName(setOf("lo0", "en0", "utun0", "utun3")))
    }

    @Test fun aHostThatDoesNotResolveIsNotSilentlyLeftUnexcluded() = withFakeDaemon(listOf(idle)) { daemon ->
        val log = mutableListOf<String>()
        val tunnel = controller(daemon, log, resolved = emptyList(), wayOut = null)
        assertFailsWith<IllegalStateException> { tunnel.startEngine(serverHost = "de1.example.org") }
        assertTrue(log.any { "de1.example.org" in it }, log.toString())
        assertEquals(listOf("status"), daemon.verbs)
    }

    /** The network's resolver may not know the server, and another one gave the line its address. */
    @Test fun theAddressTheLineDialsIsKeptOutWithoutAskingAgain() = withFakeDaemon(listOf(idle, runningPassing)) { daemon ->
        controller(daemon, resolved = emptyList(), wayOut = null).startEngine(serverHost = "de1.example.org", serverAddress = "203.0.113.9")
        assertEquals(listOf("203.0.113.9/32"), daemon.tun(1).strings("exclude"))
    }

    @Test fun anAbsentDaemonFailsLoudlyRatherThanReportingAStartedTunnel() {
        val log = mutableListOf<String>()
        val tunnel = MacOsTunController(
            log::add,
            TunnelDaemonClient(Path.of("/var/run/org.olcbox.app.tunneld.missing")),
            { addresses },
            tunClient = MacTunDaemonClient(Path.of("/var/run/org.olcbox.app.tunneld.missing")),
        )
        assertFailsWith<IllegalStateException> { runBlocking { tunnel.start(corePort = 18821, username = "", password = "", serverHost = null) } }
        assertTrue(log.any { "macOS TUN failed" in it }, log.toString())
    }

    // The helper is asked first, and what it says decides the verb. One that
    // speaks hev is given fields, never a config: the helper writes hev's
    // config itself, and a config could name a script it would run as root.
    @Test fun aStartAsksTheHelperWhatItSpeaksAndThenStartsHev() = withFakeDaemon(listOf(idle, runningPassing)) { daemon ->
        val tunnel = controller(daemon)
        tunnel.startEngine()
        assertEquals(listOf("status", "tun"), daemon.verbs)
        val request = daemon.tun(1)
        assertEquals("tun", request["verb"]!!.jsonPrimitive.content)
        assertFalse("config" in request, daemon.requests[1])
        assertFalse("files" in request, daemon.requests[1])
        assertEquals("utun231", request.jsonObject["tun"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals(18821, request.jsonObject["socks"]!!.jsonObject["port"]!!.jsonPrimitive.content.toInt())
        assertEquals(DesktopTunNames.RESOLVER, request["names"]!!.jsonPrimitive.content)
        assertEquals("172.19.0.2", request["mapdns"]!!.jsonObject["address"]!!.jsonPrimitive.content)
        assertTrue(tunnel.answersNames)
        // Every tunnel has the hold behind it; without the switch it goes with the tunnel.
        assertEquals("false", request["hold"]!!.jsonObject["keep"]!!.jsonPrimitive.content)
        assertEquals(emptyList(), request["hold"]!!.jsonObject.strings("pass"))
        assertTrue(tunnel.blockStands)
        assertFalse(tunnel.holdAfterSessionEnd(wanted = true))
        assertFalse(tunnel.holdsTraffic)
    }

    @Test fun theCorePortAndItsLoginAreWhatHevHandsTo() = withFakeDaemon(listOf(idle, runningPassing)) { daemon ->
        val tunnel = controller(daemon)
        tunnel.startEngine(corePort = 19090, username = "ghostlane", password = "p4ss w'rd", serverHost = "de1.example.org")
        val socks = daemon.tun(1)["socks"]!!.jsonObject
        assertEquals(19090, socks["port"]!!.jsonPrimitive.content.toInt())
        assertEquals("127.0.0.1", socks["address"]!!.jsonPrimitive.content)
        assertEquals("ghostlane", socks["username"]!!.jsonPrimitive.content)
        assertEquals("p4ss w'rd", socks["password"]!!.jsonPrimitive.content)
        // The line is bound to the way out and runs in the group: no hole for its server.
        assertFalse("exclude" in daemon.tun(1) && daemon.tun(1).strings("exclude").isNotEmpty())
    }

    @Test fun behindAnotherVpnTheServerIsKeptOutOfTheTunnel() = withFakeDaemon(listOf(idle, runningPassing)) { daemon ->
        controller(daemon, wayOut = null).startEngine(serverHost = "de1.example.org")
        assertEquals(listOf("203.0.113.7/32", "2001:db8::1/128"), daemon.tun(1).strings("exclude"))
    }

    @Test fun aPortThatAsksForNoLoginIsHandedNone() = withFakeDaemon(listOf(idle, runningPassing)) { daemon ->
        controller(daemon).startEngine()
        assertEquals(setOf("address", "port"), daemon.tun(1)["socks"]!!.jsonObject.keys)
    }

    private val ownRunning =
        """{"ok":true,"state":"running","pid":0,"logTail":"","protocol":7,"hold":true,"passing":true,"tunnel":"core"}"""

    @Test fun aTunnelForTheEngineIsNamedBeforeItExists() = withFakeDaemon(emptyList()) { daemon ->
        val tunnel = controller(daemon).engineTunnel()
        assertEquals("utun231", tunnel.interfaceName)
        assertEquals(TunnelDaemonClient.DEFAULT_SOCKET_PATH.toString(), tunnel.socket)
    }

    // The engine reads the utun itself: the helper is asked for no hev and no names of hev's.
    @Test fun aTunnelForTheEngineAsksForNoSocksPortAndNoMapdns() = withFakeDaemon(listOf(idle, ownRunning)) { daemon ->
        val log = mutableListOf<String>()
        val controller = controller(daemon, log)
        val handed = controller.engineTunnel()
        runBlocking {
            controller.start(corePort = 18821, username = "u", password = "p", serverHost = null, tunnel = handed)
        }
        val request = daemon.tun(1)
        assertEquals(setOf("verb", "tun", "names", "hold"), request.keys)
        val tun = request["tun"]!!.jsonObject
        assertEquals("utun231", tun["name"]!!.jsonPrimitive.content)
        assertEquals("65535", tun["mtu"]!!.jsonPrimitive.content)
        assertEquals(DesktopTunNames.RESOLVER, request["names"]!!.jsonPrimitive.content)
        assertEquals("utun231", request["hold"]!!.jsonObject["interface"]!!.jsonPrimitive.content)
        assertEquals("utun231", controller.engineTunName)
        assertTrue(controller.answersNames)
        assertTrue(log.any { "waiting for the engine to take it" in it }, log.toString())
    }

    // A helper that speaks 6 knows no tunnel of its own: it would refuse the request.
    @Test fun aHelperFromBeforeItsOwnTunnelMakesWay() = withFakeDaemon(
        listOf(
            """{"ok":true,"state":"idle","logTail":"","protocol":6,"hold":false}""",
            """{"ok":false,"error":"the tunnel helper was updated and is restarting","restarting":true,"logTail":""}""",
            idle,
            ownRunning,
        )
    ) { daemon ->
        val controller = controller(daemon)
        runBlocking {
            controller.start(corePort = 1, username = "", password = "", serverHost = null, tunnel = controller.engineTunnel())
        }
        assertEquals(listOf("status", "stop", "status", "tun"), daemon.verbs)
    }

    @Test fun theEngineIsWaitedForUntilItSaysItHasTheTunnel() = runBlocking {
        val tunnel = EngineTunnel("utun231", "/nowhere")
        val engine = tunnel.newRun()
        assertFalse(tunnel.awaitTaken(20))
        launch { engine(HostEvent.Tunnel("utun231", taken = true)) }
        assertTrue(tunnel.awaitTaken(5_000))
        // The next engine starts: what the one before said is no longer so.
        tunnel.newRun()
        assertFalse(tunnel.awaitTaken(20))
    }

    // The app installed over an older build finds that build's helper still
    // running. It knows no `tun`, so it is asked to stop, its block kept where
    // it stands, and the helper launchd brings up is the one asked.
    @Test fun aHelperFromBeforeHevIsReplacedBeforeAnEngineTunnelIsAskedFor() = withFakeDaemon(
        listOf(
            idleHeldBeforeHev,
            """{"ok":false,"error":"the tunnel helper was updated and is restarting","restarting":true,"logTail":"","hold":true}""",
            idle,
            runningHeld
        )
    ) { daemon ->
        val log = mutableListOf<String>()
        val tunnel = controller(daemon, log)
        tunnel.startEngine(killSwitch = true)
        assertEquals(listOf("status", "stop", "status", "tun"), daemon.verbs)
        assertEquals("keep", daemon.request(1)["hold"]!!.jsonPrimitive.content)
        assertEquals("utun231", daemon.tun(3)["hold"]!!.jsonObject["interface"]!!.jsonPrimitive.content)
        assertTrue(tunnel.blockStands)
        assertTrue(log.any { "older build" in it }, log.toString())
    }

    @Test fun aHelperThatStepsAsideForAnUpdateIsAskedAgainForTheTunnel() = withFakeDaemon(
        listOf(idle, steppingAside, idle, runningPassing)
    ) { daemon ->
        val log = mutableListOf<String>()
        controller(daemon, log).startEngine()
        assertEquals(listOf("status", "tun", "status", "tun"), daemon.verbs)
        assertEquals(daemon.requests[1], daemon.requests[3], "the same tunnel is asked for again")
        assertTrue(log.any { "the tunnel helper was updated" in it }, log.toString())
    }

    @Test fun underTheSwitchTheTunIsNamedAndTheHoldHasNoHoleForTheServer() = withFakeDaemon(
        listOf(idle, runningHeld)
    ) { daemon ->
        val log = mutableListOf<String>()
        val tunnel = controller(daemon, log)
        tunnel.startEngine(
            killSwitch = true,
            serverHost = "de1.example.org",
        )
        val request = daemon.tun(1)
        assertEquals("utun231", request["tun"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("utun231", request["hold"]!!.jsonObject["interface"]!!.jsonPrimitive.content)
        assertEquals("true", request["hold"]!!.jsonObject["keep"]!!.jsonPrimitive.content)
        assertEquals(emptyList(), request["hold"]!!.jsonObject.strings("pass"))
        assertFalse("exclude" in request && request.strings("exclude").isNotEmpty())
        assertTrue(tunnel.blockStands)
        assertFalse(tunnel.holdsTraffic)
        assertTrue(log.any { "kill switch in place" in it }, log.toString())
    }

    @Test fun aTunnelStartedWithNothingHoldingTrafficIsStoppedAndRefused() = withFakeDaemon(
        listOf(idle, running, idle)
    ) { daemon ->
        val log = mutableListOf<String>()
        val tunnel = controller(daemon, log)
        val failure = assertFailsWith<IllegalStateException> { tunnel.startEngine() }
        assertTrue("could hold" in failure.message.orEmpty(), failure.message)
        assertEquals(listOf("status", "tun", "stop"), daemon.verbs)
        assertFalse(tunnel.holdsTraffic)
        assertFalse(tunnel.blockStands)
        assertTrue(log.none { "kill switch in place" in it }, log.toString())
    }

    // The helper loads the block first and leaves it when hev does not come up. Nobody
    // had a session in front of it, so it is not left behind an app that says "error".
    @Test fun aStartThatFailedBehindItsOwnBlockTakesTheBlockAway() = withFakeDaemon(
        listOf(idle, """{"ok":false,"error":"hev did not bring utun231 up","logTail":"","protocol":7,"hold":true}""", idle)
    ) { daemon ->
        val tunnel = controller(daemon)
        val failure = assertFailsWith<IllegalStateException> { tunnel.startEngine(killSwitch = true) }
        assertEquals("hev did not bring utun231 up", failure.message)
        assertEquals(listOf("status", "tun", "stop"), daemon.verbs)
        assertNull(daemon.request(2)["hold"])
        assertFalse(tunnel.blockStands)
        assertFalse(tunnel.holdsTraffic)
    }

    // The block of a session that was verified, or of a run of the app that was killed, is the
    // user's to end: a connect that fails behind it leaves it where it was.
    @Test fun aStartThatFailedBehindABlockThatIsHeldLeavesIt() = withFakeDaemon(
        listOf(idleHeld, idleHeld, """{"ok":false,"error":"hev did not bring utun231 up","logTail":"","protocol":7,"hold":true}""")
    ) { daemon ->
        val tunnel = controller(daemon)
        runBlocking { tunnel.findLeftover() }
        assertFailsWith<IllegalStateException> { tunnel.startEngine(killSwitch = true) }
        assertEquals(listOf("status", "status", "tun"), daemon.verbs)
        assertTrue(tunnel.blockStands)
        assertTrue(tunnel.holdsTraffic)
    }

    @Test fun aSessionThatEndsWithoutADisconnectKeepsTheBlock() = withFakeDaemon(
        listOf(idle, runningHeld, idleHeld)
    ) { daemon ->
        val log = mutableListOf<String>()
        val tunnel = controller(daemon, log)
        tunnel.startEngine(killSwitch = true)
        assertTrue(tunnel.holdAfterSessionEnd(wanted = true))
        runBlocking { tunnel.stop() }
        assertEquals("keep", daemon.request(2)["hold"]!!.jsonPrimitive.content)
        assertTrue(tunnel.holdsTraffic)
        assertTrue(tunnel.blockStands)
        assertTrue(log.any { "holds this Mac's traffic" in it }, log.toString())
    }

    @Test fun aDisconnectTakesTheBlockAway() = withFakeDaemon(listOf(idle, runningHeld, idle)) { daemon ->
        val tunnel = controller(daemon)
        tunnel.startEngine(killSwitch = true)
        runBlocking { tunnel.stop() }
        assertNull(daemon.request(2)["hold"])
        assertFalse(tunnel.holdsTraffic)
        assertFalse(tunnel.blockStands)
    }

    @Test fun aSessionStartedAgainKeepsItsHoldForTheNextTunnel() = withFakeDaemon(
        listOf(idle, runningPassing, idlePassing, idlePassing, runningPassing, idle)
    ) { daemon ->
        val tunnel = controller(daemon)
        tunnel.startEngine()
        runBlocking { tunnel.stop(restarting = true) }
        assertEquals("keep", daemon.request(2)["hold"]!!.jsonPrimitive.content)
        assertTrue(tunnel.blockStands)
        assertFalse(tunnel.holdsTraffic, "it is no kill switch's")
        tunnel.startEngine()
        runBlocking { tunnel.endRestart() }
        runBlocking { tunnel.stop() }
        assertEquals(listOf("status", "tun", "stop", "status", "tun", "stop"), daemon.verbs)
        assertNull(daemon.request(5)["hold"])
        assertFalse(tunnel.blockStands)
    }

    @Test fun aHoldWhoseNextTunnelDoesNotComeGoes() = withFakeDaemon(
        listOf(idle, runningPassing, idlePassing, idle)
    ) { daemon ->
        val tunnel = controller(daemon)
        tunnel.startEngine()
        runBlocking { tunnel.stop(restarting = true) }
        runBlocking { tunnel.endRestart() }
        runBlocking { tunnel.endRestart() }
        assertEquals(listOf("status", "tun", "stop", "stop"), daemon.verbs)
        assertNull(daemon.request(3)["hold"])
        assertFalse(tunnel.blockStands)
    }

    // The next start asks the system for the server's address there.
    @Test fun behindAnotherVpnNoHoldIsKeptForTheNextTunnel() = withFakeDaemon(
        listOf(idle, runningPassing, idle)
    ) { daemon ->
        val tunnel = controller(daemon, wayOut = null)
        tunnel.startEngine()
        runBlocking { tunnel.stop(restarting = true) }
        assertNull(daemon.request(2)["hold"])
        assertFalse(tunnel.blockStands)
    }

    @Test fun aSwitchThatIsOffNowKeepsNothingOfASessionStartedWithIt() = withFakeDaemon(
        listOf(idle, runningHeld, idle)
    ) { daemon ->
        val tunnel = controller(daemon)
        tunnel.startEngine(killSwitch = true)
        assertFalse(tunnel.holdAfterSessionEnd(wanted = false))
        runBlocking { tunnel.stop() }
        assertNull(daemon.request(2)["hold"])
        assertFalse(tunnel.holdsTraffic)
    }

    @Test fun aSwitchTurnedOffSinceTheTunnelStartedHoldsNothing() = withFakeDaemon(
        listOf(idle, runningHeld, runningPassing, idle)
    ) { daemon ->
        val tunnel = controller(daemon)
        tunnel.startEngine(killSwitch = true)
        runBlocking { tunnel.release() }
        assertEquals("release", daemon.verbs[2])
        assertEquals("passing", daemon.request(2)["hold"]!!.jsonPrimitive.content)
        assertFalse(tunnel.holdAfterSessionEnd(wanted = true))
        runBlocking { tunnel.stop() }
        assertFalse(tunnel.holdsTraffic)
    }

    @Test fun aBlockLeftByAPreviousRunIsHeld() = withFakeDaemon(listOf(idleHeld)) { daemon ->
        val tunnel = controller(daemon)
        assertEquals(
            MacOsTunController.Leftover(tunnelRuns = false, blockStands = true),
            runBlocking { tunnel.findLeftover() }
        )
        assertTrue(tunnel.holdsTraffic)
        tunnel.endHold()
        assertFalse(tunnel.holdsTraffic)
    }

    @Test fun aSessionsHoldLeftByAKilledRunIsTakenAway() = withFakeDaemon(listOf(idlePassing, idle)) { daemon ->
        val tunnel = controller(daemon)
        assertEquals(
            MacOsTunController.Leftover(tunnelRuns = false, blockStands = false),
            runBlocking { tunnel.findLeftover() }
        )
        assertEquals(listOf("status", "release"), daemon.verbs)
        assertFalse(tunnel.holdsTraffic)
        assertFalse(tunnel.blockStands)
    }

    // A helper from before the passing hold would keep a session's hold for good.
    @Test fun aHelperFromBeforeThePassingHoldMakesWay() = withFakeDaemon(
        listOf(
            """{"ok":true,"state":"idle","logTail":"","protocol":5,"hold":false}""",
            """{"ok":false,"error":"the tunnel helper was updated and is restarting","restarting":true,"logTail":""}""",
            idle,
            idle
        )
    ) { daemon ->
        val tunnel = controller(daemon)
        assertEquals(
            MacOsTunController.Helper(blockStands = false, current = true),
            runBlocking { tunnel.helperNow() }
        )
        assertEquals(listOf("status", "stop", "status", "status"), daemon.verbs)
    }

    @Test fun aTunnelLeftRunningBehindItsBlockIsStoppedAndTheBlockKept() = withFakeDaemon(
        listOf(runningHeld, idleHeld)
    ) { daemon ->
        val tunnel = controller(daemon)
        assertEquals(
            MacOsTunController.Leftover(tunnelRuns = true, blockStands = true),
            runBlocking { tunnel.findLeftover() }
        )
        runBlocking { tunnel.stop() }
        assertEquals("keep", daemon.request(1)["hold"]!!.jsonPrimitive.content)
        assertTrue(tunnel.holdsTraffic)
    }

    @Test fun aConnectLearnsWhetherABlockStandsAndWhatTheHelperCanDo() = withFakeDaemon(listOf(idleHeld)) { daemon ->
        val tunnel = controller(daemon)
        assertEquals(
            MacOsTunController.Helper(blockStands = true, current = true),
            runBlocking { tunnel.helperNow() }
        )
        assertEquals(listOf("status"), daemon.verbs)
    }

    @Test fun aHelperThatCannotRunALineIsNotAskedTo() = withFakeDaemon(
        listOf(
            idleHeldBeforeLines,
            """{"ok":false,"error":"the tunnel helper was updated and is restarting","restarting":true,"logTail":"","hold":true}""",
            idleHeldBeforeLines,
            idleHeldBeforeLines
        )
    ) { daemon ->
        val tunnel = controller(daemon)
        assertEquals(
            MacOsTunController.Helper(blockStands = true, current = false),
            runBlocking { tunnel.helperNow() }
        )
    }

    @Test fun aLineTheHelperRunsIsHeldAsAProcessAndReadFromTheAppsFile() {
        val child = ProcessBuilder("sleep", "30").start()
        val said = Files.createTempFile("line-said", ".out")
        try {
            withFakeDaemon(
                listOf("""{"ok":true,"state":"idle","logTail":"","protocol":7,"hold":true,"line":${child.pid()},"program":"/x/olcrtc"}""")
            ) { daemon ->
                val tunnel = controller(daemon)
                val line = runBlocking {
                    tunnel.startLine(Path.of("/Users/a/bin/olcrtc-darwin-arm64"), listOf("/tmp/c.yaml"), said)
                }
                assertEquals("line", daemon.request(0)["verb"]!!.jsonPrimitive.content)
                assertEquals(child.pid(), line.pid())
                Files.writeString(said, "SOCKS5 server listening on 127.0.0.1:10808\n")
                assertEquals("SOCKS5 server listening on 127.0.0.1:10808", line.inputStream.bufferedReader().readLine())
                line.destroy()
                assertEquals(HelperLine.EXIT_NOT_KNOWN, line.waitFor())
            }
        } finally {
            child.destroyForcibly()
            Files.deleteIfExists(said)
        }
    }

    // The helper says that the program did not start and no more: it is not told how the
    // program ended. The program said it, in the app's own file, before it went.
    @Test fun aLineThatEndedBeforeTheHelperLookedIsReadToItsEnd() {
        val refusal = """{"ok":false,"error":"the line's program did not start: ","logTail":"","protocol":7,"hold":false,"line":0}"""
        val said = Files.createTempFile("line-said", ".out")
        try {
            withFakeDaemon(listOf(refusal, refusal)) { daemon ->
                val tunnel = controller(daemon)
                suspend fun start() = tunnel.startLine(Path.of("/Users/a/bin/ghostlane-engine"), listOf("run"), said)
                val silent = assertFailsWith<IllegalStateException> { runBlocking { start() } }
                assertTrue("did not start" in silent.message.orEmpty(), silent.message)

                Files.writeString(said, "address in use\n")
                val line = runBlocking { start() }
                assertFalse(line.isAlive)
                assertEquals(HelperLine.EXIT_NOT_KNOWN, line.exitValue())
                assertEquals(listOf("address in use"), line.inputStream.bufferedReader().readLines())
            }
        } finally {
            Files.deleteIfExists(said)
        }
    }

    @Test fun aLineLeftByAnAppThatIsGoneIsEnded() = withFakeDaemon(
        listOf("""{"ok":true,"state":"idle","logTail":"","protocol":7,"hold":false,"line":4711}""", idle)
    ) { daemon ->
        runBlocking { controller(daemon).findLeftover() }
        assertEquals("line-stop", daemon.request(1)["verb"]!!.jsonPrimitive.content)
    }

    /** A scripted daemon on a real unix socket: one reply per request, in order. */
    private class FakeDaemon(val path: Path) {
        val verbs = mutableListOf<String>()
        val requests = mutableListOf<String>()
    }

    private fun withFakeDaemon(replies: List<String>, body: (FakeDaemon) -> Unit) {
        val dir = Files.createTempDirectory("tunneld-engine-test")
        val daemon = FakeDaemon(dir.resolve("sock"))
        val queue = ArrayDeque(replies)
        val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
        server.bind(UnixDomainSocketAddress.of(daemon.path))
        val thread = Thread {
            runCatching {
                while (true) {
                    server.accept().use { channel ->
                        val request = readLine(channel)
                        synchronized(daemon) {
                            daemon.requests += request
                            daemon.verbs += Regex("\"verb\":\"([a-z]+)\"").find(request)?.groupValues?.get(1) ?: "?"
                        }
                        val reply = queue.removeFirstOrNull() ?: """{"ok":false,"error":"unscripted","logTail":""}"""
                        channel.write(ByteBuffer.wrap((reply + "\n").toByteArray()))
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            body(daemon)
        } finally {
            server.close()
            thread.interrupt()
            daemon.path.deleteIfExists()
        }
    }

    private fun readLine(channel: SocketChannel): String {
        val out = StringBuilder()
        val buffer = ByteBuffer.allocate(16 * 1024)
        while ('\n' !in out) {
            buffer.clear()
            if (channel.read(buffer) < 0) break
            buffer.flip()
            out.append(Charsets.UTF_8.decode(buffer))
        }
        return out.toString()
    }
}
