package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.runBlocking
import org.junit.Assume
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import org.olcbox.app.vpn.desktop.engine.host.HostProcess
import org.olcbox.app.vpn.desktop.engine.host.HostEvent
import org.olcbox.app.vpn.desktop.engine.host.HostSession
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The interface watch on a real Windows as an administrator, run by
 * scripts/desktop-checks/windows-watch.ps1 (WINDOWS_WATCH_CHECK=1, HEV_OUT),
 * which fails a run in which one of these was skipped. Anywhere else each is
 * skipped.
 *
 * The machine is moved for real: hev makes a second Wintun adapter under a
 * name of its own (not the tunnel's, so the reader does not leave it out),
 * and a default route of the lowest metric is put on it, then taken away.
 * The route points nowhere useful, so it is held for seconds, and the
 * adapter and the route go in [undo] whatever happens. The tunnel under test is
 * the app's: an adapter the engine keeps, served by the core of the line's own
 * run of the engine. hev is here only to make the second adapter.
 */
class WindowsWatchRealTest {
    private val on = System.getenv("WINDOWS_WATCH_CHECK") == "1" &&
        System.getProperty("os.name").startsWith("Windows")
    private val work: Path = Files.createTempDirectory("windows-watch-")
    private val journal = WindowsTunJournal(work.resolve("windows-tun.json")) { hevFolder() }
    private val controller = WindowsTunController(addLog = { println("watch: $it") }, journal = journal)
    private var hev: Process? = null
    private var engine: HostProcess? = null
    private val tunnel = EngineTunnel(WindowsTunController.ADAPTER)
    private var unconnected: Process? = null

    @AfterTest fun undo() {
        if (!on) return
        runCatching { powershell("Remove-NetRoute -DestinationPrefix '0.0.0.0/0' -InterfaceAlias '$ALT' -Confirm:\$false -ErrorAction SilentlyContinue") }
        runCatching { runBlocking { controller.stopTunnel() } }
        engine?.let { runCatching { it.stop() } }
        hev?.let { runCatching { it.destroyForcibly().waitFor(5, TimeUnit.SECONDS) } }
        unconnected?.let {
            runCatching { it.outputStream.use { stdin -> stdin.write('\n'.code) } }
            if (!it.waitFor(15, TimeUnit.SECONDS)) it.destroyForcibly()
        }
        runCatching { work.toFile().deleteRecursively() }
    }

    private fun powershell(script: String) = windowsPowerShellBlocking(script, timeoutSeconds = 90)

    /** The folder hev runs from in this check, which the journal accepts in place of the runtime folder. */
    private fun hevFolder(): String? = System.getenv("HEV_OUT")?.let { Path.of(it).toAbsolutePath().toString() }

    private fun hevExe(): Path {
        val out = System.getenv("HEV_OUT") ?: error("HEV_OUT is not set")
        return Path.of(out, "hev.exe").also { check(Files.isRegularFile(it)) { "no hev.exe in $out" } }
    }

    /** The engine beside hev and wintun.dll, in the folder the journal takes a program from. */
    private fun engineProgram(): Path {
        val exe = System.getenv("GHOSTLANE_ENGINE") ?: error("GHOSTLANE_ENGINE is not set")
        val copy = hevExe().resolveSibling("ghostlane-engine.exe")
        if (!Files.exists(copy)) Files.copy(Path.of(exe), copy, StandardCopyOption.REPLACE_EXISTING)
        return copy
    }

    /** A second Wintun adapter, [ALT], with no default route yet. */
    private fun makeAlternativeAdapter() {
        val plan = WindowsTunPlan(socksPort = 9, adapter = ALT, dnsGuard = false, address = "198.19.0.1")
        val config = work.resolve("alt.yml")
        Files.writeString(config, WindowsTunController.hevConfig(plan))
        hev = ProcessBuilder(hevExe().toString(), config.toString())
            .directory(hevExe().parent.toFile())
            .redirectErrorStream(true)
            .redirectOutput(work.resolve("alt.log").toFile())
            .start()
        powershell(WindowsTunController.adapterUpScript(plan))
    }

    private fun putDefaultRouteOnAlternative() = powershell(
        "Set-NetIPInterface -InterfaceAlias '$ALT' -AddressFamily IPv4 -AutomaticMetric Disabled -InterfaceMetric 1; " +
            "New-NetRoute -DestinationPrefix '0.0.0.0/0' -InterfaceAlias '$ALT' -NextHop '0.0.0.0' -RouteMetric 1 -PolicyStore ActiveStore | Out-Null"
    )

    private fun removeDefaultRouteOfAlternative() =
        powershell("Remove-NetRoute -DestinationPrefix '0.0.0.0/0' -InterfaceAlias '$ALT' -Confirm:\$false")

    /** A third adapter, [DOWN], that is not connected, whose default route comes first by its metric. */
    private fun makeAdapterWithoutANetwork() {
        val process = ProcessBuilder(
            "powershell.exe", "-NoProfile", "-ExecutionPolicy", "Bypass",
            "-File", Path.of("../scripts/desktop-checks/windows-adapter-without-network.ps1").toRealPath().toString(),
            hevExe().resolveSibling("wintun.dll").toString(), DOWN,
        ).redirectErrorStream(true).start()
        unconnected = process
        val said = StringBuilder()
        val reader = process.inputStream.bufferedReader()
        while (true) {
            val line = reader.readLine() ?: error("no adapter without a network: $said")
            if (line.trim() == "ready") return
            said.appendLine(line)
        }
    }

    /** The default routes as the app reads them, before it chooses. */
    private fun ways(): List<DefaultWay> =
        WindowsWayOut.parse(powershell(psScript(WindowsTunController.PHYSICAL_ROUTE_SCRIPT)))

    /**
     * The adapter Windows itself takes to the address the app asks about. Of two
     * with one metric it takes one for some addresses and the other for the
     * rest, so a question about another address may have the other answer.
     */
    private fun systemsOwn(): String {
        val asked = Regex("-RemoteIPAddress '([0-9.]+)'").find(WindowsTunController.PHYSICAL_ROUTE_SCRIPT)!!.groupValues[1]
        return powershell("(Find-NetRoute -RemoteIPAddress '$asked' | Select-Object -Last 1).InterfaceAlias").trim()
    }

    /** The first line a web server answers through an engine held to [wayOut]; null when nothing came back. */
    private fun answeredBy(wayOut: String): String? {
        val port = startEngine(wayOut)
        return try {
            Socket(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", port))).use {
                it.soTimeout = 15_000
                it.connect(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1)), 80), 15_000)
                it.getOutputStream().write("HEAD / HTTP/1.1\r\nHost: 1.1.1.1\r\nConnection: close\r\n\r\n".toByteArray())
                it.getInputStream().bufferedReader().readLine()
            }
        } catch (_: java.io.IOException) {
            null
        } finally {
            engine?.stop()
            engine = null
        }
    }

    /** A wireless adapter off its network while the cable works: its default route stays in the table and comes first. */
    @Test fun anAdapterThatIsNotConnectedIsNotTheWayOut() = runBlocking {
        Assume.assumeTrue(on)
        val first = controller.physicalRoute().alias
        makeAdapterWithoutANetwork()
        val ways = ways()
        assertEquals(DOWN, ways.minBy { it.metric }.route.alias, "its route is there and comes first: $ways")
        assertEquals(null, answeredBy(DOWN), "nothing leaves by it")
        assertEquals(first, ways.single { it.system }.route.alias, "Windows itself passes it over: $ways")

        val way = controller.physicalRoute(say = true).alias
        assertEquals(first, way)
        assertTrue(answeredBy(way).orEmpty().startsWith("HTTP/1.1"), "a line held to the way out gets through")
        assertEquals(first, WindowsTunController.physicalAliasNow(inUse = DOWN), "a line whose adapter lost its network is told to move")
    }

    /** "No internet connection" is said of a machine with no default route, never of a question that failed. */
    @Test fun noDefaultRouteIsAnEmptyAnswerAndAFailedQuestionIsNone() {
        Assume.assumeTrue(on)
        val script = WindowsTunController.PHYSICAL_ROUTE_SCRIPT
        assertEquals(emptyList(), WindowsWayOut.parse(powershell(psScript(script.replace("0.0.0.0/0", "203.0.113.0/24")))))
        val failed = assertFails { powershell(psScript(script.replace("Get-NetRoute", "Get-NetNothing"))) }
        assertTrue("Get-NetNothing" in failed.message.orEmpty(), "it says what failed: ${failed.message}")
    }

    @Test fun ofTwoAdaptersWithOneMetricTheSystemsOwnIsTheWayOut() = runBlocking {
        Assume.assumeTrue(on)
        val first = ways().single { it.system }
        makeAlternativeAdapter()
        putDefaultRouteOnAlternative()
        powershell("Set-NetIPInterface -InterfaceAlias '$ALT' -AddressFamily IPv4 -InterfaceMetric ${first.metric - 1}")
        val ways = ways()
        assertEquals(listOf(first.metric, first.metric), ways.map { it.metric }, "one metric for both: $ways")
        val own = systemsOwn()
        println("watch: of two with one metric Windows takes $own: $ways")
        assertEquals(own, controller.physicalRoute().alias)
        // The other one in use changes nothing while Windows says which it takes.
        for (alias in listOf(ALT, first.route.alias)) assertEquals(own, WindowsTunController.physicalAliasNow(inUse = alias))
        // With the tunnel up it names the tunnel, and the two are alike: the one it took is still the answer.
        val port = startEngine(first.route.alias, tunnel)
        controller.startTunnel(engineProgram(), WindowsTunPlan(socksPort = port, dnsGuard = false, engine = tunnel))
        assertTrue(tunnel.taken, "the engine serves the adapter")
        assertTrue(ways().none { it.system }, "Windows names the tunnel: ${ways()}")
        repeat(2) { assertEquals(own, WindowsTunController.physicalAliasNow(inUse = own), "nothing has moved") }
    }

    @Test fun theReaderNamesTheWayOutManagerReadsAndNeverTheTunnel() = runBlocking {
        Assume.assumeTrue(on)
        val way = controller.physicalRoute()
        assertEquals(way.alias, WindowsTunController.physicalAliasNow(), "the watch reads what the manager reads")
        assertTrue(!WindowsTunController.isTunAdapter(way.alias), "the way out is no tunnel adapter: ${way.alias}")
        // The resolvers of the machine's own adapters: none is the tunnel's, and the read is the real one.
        val dns = WindowsTunController.physicalDnsServersNow()
        assertTrue(dns != null, "the resolvers of the adapters could be read")
        println("watch: way out ${way.alias}, resolvers $dns")
    }

    @Test fun aDefaultRouteOfAnotherAdapterMovesTheWatchAndBackAgain() = runBlocking {
        Assume.assumeTrue(on)
        val first = controller.physicalRoute().alias
        makeAlternativeAdapter()
        val moves = LinkedBlockingQueue<String>()
        val watch = PhysicalInterfaceWatch(
            onMove = { moves.put(it) },
            read = WindowsTunController::physicalAliasNow,
            indexOf = { null },
            intervalMs = 500,
        )
        try {
            watch.bound(first, askedForWayOut = true)
            watch.start()
            assertEquals(null, moves.poll(3, TimeUnit.SECONDS), "nothing moved yet")
            putDefaultRouteOnAlternative()
            assertEquals(ALT, WindowsTunController.physicalAliasNow(), "the reader names the adapter with the lowest metric")
            val moved = moves.poll(40, TimeUnit.SECONDS)
            assertEquals(ALT, moved, "the watch told the move to $ALT")
            // What the session does: the line starts again, bound to the new alias, and the watch is told so.
            watch.bound(ALT, askedForWayOut = true)
            moves.clear()
            removeDefaultRouteOfAlternative()
            val back = moves.poll(40, TimeUnit.SECONDS)
            assertNotEquals(null, back, "the watch told the move back")
            assertEquals(first, back, "back to the first adapter")
        } finally {
            watch.stop()
        }
    }

    /**
     * ghostlane-engine as the app runs it, bound to [wayOut]: a real line, so that the held state carries
     * traffic. With [served] its core serves the adapter of that name too.
     */
    private fun startEngine(wayOut: String, served: EngineTunnel? = null): Int {
        val sniffing = """"sniffing":{"enabled":true,"destOverride":["http","tls","quic"],"routeOnly":true}"""
        val tun = if (served == null) "" else """,{"tag":"tun","protocol":"tun",$sniffing}"""
        val core = """{"log":{"loglevel":"warning"},""" +
            """"inbounds":[{"tag":"in","protocol":"socks","listen":"127.0.0.1","port":0,"settings":{"udp":true}}$tun],""" +
            """"outbounds":[{"tag":"direct","protocol":"freedom"}]}"""
        val heard = served?.newRun()
        val process = HostProcess.run(
            engineProgram(), HostSession.text(core, bind = wayOut, tunnel = served),
            onEvent = { event: HostEvent -> heard?.invoke(event); Unit },
            onStderr = { println("watch: engine: $it") },
            parent = work,
        )
        engine = process
        val start = process.awaitStart(30_000)
        check(start is HostProcess.Start.Ready) { "the engine did not get ready in 30 s: $start" }
        val address = start.inbounds.firstOrNull { it.tag == "in" }?.address ?: error("no port: ${start.inbounds}")
        return address.substringAfterLast(':').toInt()
    }

    /** `index|nexthop` for each route to [prefix], whatever interface it is on. */
    private fun routesTo(prefix: String): List<String> = powershell(
        "Get-NetRoute -DestinationPrefix '$prefix' -ErrorAction SilentlyContinue | ForEach-Object { \$_.InterfaceIndex.ToString() + '|' + \$_.NextHop }; exit 0"
    ).lines().map { it.trim() }.filter { it.isNotEmpty() }

    @Test fun aSparedRouteOfTheTunFollowsTheMoveAndBackAndNothingIsLeftAtTheStop() = runBlocking {
        Assume.assumeTrue(on)
        val first = controller.physicalRoute()
        makeAlternativeAdapter()
        val port = startEngine(first.alias, tunnel)
        controller.startTunnel(
            engineProgram(),
            WindowsTunPlan(socksPort = port, spared = listOf(SPARED), dnsGuard = false, engine = tunnel),
        )
        val prefix = "$SPARED/32"
        assertEquals(listOf("${first.index}|${first.gateway}"), routesTo(prefix), "laid on the first way out")
        val up = ways()
        assertTrue(up.isNotEmpty() && up.none { it.system }, "with the tunnel up Windows names the tunnel, which is no way out: $up")
        assertEquals(first.alias, WindowsTunController.physicalAliasNow(inUse = first.alias), "and nothing has moved")
        // Moved for as long as it takes to read: the tun's own halves keep the traffic going through the engine.
        putDefaultRouteOnAlternative()
        val alt: PhysicalRoute
        try {
            alt = controller.physicalRoute()
            assertEquals(ALT, alt.alias)
            val move = controller.followWayOut()
            assertEquals(1, move?.add?.size)
            assertEquals(listOf("${alt.index}|${alt.gateway}"), routesTo(prefix), "the spared route is the new way out's, none left on the old interface")
        } finally {
            removeDefaultRouteOfAlternative()
        }
        assertEquals(1, controller.followWayOut()?.add?.size)
        assertEquals(listOf("${first.index}|${first.gateway}"), routesTo(prefix), "back on the first way out")
        controller.stopTunnel()
        assertEquals(emptyList(), routesTo(prefix), "nothing left after the stop")
        assertEquals(null, journal.read(), "the journal is cleared")
    }

    private companion object {
        const val SPARED = "203.0.113.77"
        const val ALT = "WatchAlt"
        const val DOWN = "WatchDown"
    }
}
