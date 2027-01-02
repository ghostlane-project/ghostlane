package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.net.CustomRules
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.SessionGroupsControl
import org.olcbox.app.vpn.desktop.DesktopNativeAssets
import org.olcbox.app.vpn.desktop.WindowsAdapterTraffic
import org.olcbox.app.vpn.desktop.WindowsTunController
import org.olcbox.app.vpn.desktop.WindowsTunJournal
import org.olcbox.app.vpn.desktop.WindowsTunPlan
import org.olcbox.app.vpn.desktop.engine.DesktopEngineHost
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import org.olcbox.app.vpn.desktop.engine.LineRequest
import org.olcbox.app.vpn.desktop.engine.LineStarted
import org.olcbox.app.vpn.desktop.engine.SessionHooks
import org.olcbox.app.vpn.desktop.windowsPowerShellBlocking
import org.olcbox.app.vpn.desktop.powershellString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Windows desktop on ghostlane-engine, as the manager runs it and not as
 * the engine alone: the app's own [HostEngine] (the default engine of every
 * system) starts a VLESS REALITY line to the official Xray on loopback, bound
 * to the interface the machine leaves by (the adapter's alias, read before the
 * tun as the manager reads it), and the Wintun adapter that another run of the
 * engine keeps ([WindowsTunController], the Windows tun) is served by the line's
 * own core, as for every line. A page is then
 * fetched by the plain stack of this JVM, with no proxy set, from an address
 * that only the server's redirect turns into a page (TEST-NET-3): it can only
 * have crossed the adapter, the engine and the line.
 *
 * The second test gives the session the rules the Windows tunnel now keeps in
 * the core ([org.olcbox.app.vpn.desktop.engine.desktopRulesHome]): one address
 * the user sends straight out. The engine's socket for it is bound to the
 * physical interface and the line's server would have turned it into the page,
 * so a page that does not come back means it did not go by the line, and the
 * address that is not listed still does.
 *
 * The third and the fourth give it the rules a person writes in "Your rules": site
 * NAMES. The machine asks for a name nothing outside the tunnel resolves, the
 * core answers with an address of its range and the engine is handed the name
 * (the way every site reaches it on Windows). A name sent direct, and a name
 * under it, is asked of the resolver of the check and reaches a page on this
 * machine's own address that the line's server cannot reach; a name on no list, and
 * one that only ends like the listed name, rides the line. In "only blocked sites"
 * the person's lists win over Re:filter's: a name they send direct goes out though
 * the list holds it, and a name they send through the tunnel rides the line though it
 * does not.
 *
 * One goes by a list's groups: whom the person chooses of two servers, and a site they
 * send direct, are told to the engine while it runs.
 *
 * Run by scripts/desktop-checks/windows-engine.sh (rust-desktop.yml's Windows
 * leg), as an administrator, with HEV_OUT holding hev.exe and wintun.dll.
 * Anywhere else each test is skipped, and the script fails a run in which one
 * was.
 */
class WindowsHostEngineRealTest {
    private class Check(
        val link: String,
        val target: String,
        val unlisted: String,
        val resolver: String,
        val directPort: Int,
        val dnsLog: File,
        val listedName: String,
        val downBytes: Int,
        val downSha256: String,
        val outcomes: File,
    ) {
        companion object {
            fun read(file: File): Check {
                val o = Json.parseToJsonElement(file.readText()).jsonObject
                fun s(name: String) = o.getValue(name).jsonPrimitive.content
                return Check(
                    link = s("link"), target = s("target"), unlisted = s("unlisted"),
                    resolver = s("resolver"), directPort = o.getValue("direct_port").jsonPrimitive.int,
                    dnsLog = File(s("dns_log")), listedName = s("listed_name"),
                    downBytes = o.getValue("down_bytes").jsonPrimitive.int, downSha256 = s("down_sha256"),
                    outcomes = File(s("outcomes")),
                )
            }
        }
    }

    private lateinit var check: Check
    private lateinit var work: Path
    private lateinit var controller: WindowsTunController
    private lateinit var engine: HostEngine
    /** What [connect] started. */
    private lateinit var line: LineStarted
    private val log = mutableListOf<String>()

    private val host = DesktopEngineHost(
        log = { line -> synchronized(log) { log += line }; println(line) },
        windowsTunOutput = {},
        session = object : SessionHooks {
            override fun lineDied(what: String) {}
            override fun wayOutChanged(interfaceName: String?) {}
        },
    )

    @BeforeTest
    fun onlyUnderTheCheck() {
        val file = System.getenv(CHECK_ENV)
        Assume.assumeTrue(
            "set by scripts/desktop-checks/windows-engine.sh",
            !file.isNullOrBlank() && System.getProperty("os.name").startsWith("Windows"),
        )
        check = Check.read(File(file))
        work = Files.createTempDirectory("windows-host-engine")
        controller = WindowsTunController(
            addLog = { line -> synchronized(log) { log += line }; println("tun: $line") },
            journal = WindowsTunJournal(work.resolve("windows-tun.json")) { tunnelFolder().toString() },
        )
        engine = HostEngine(host, sessionParent = work)
    }

    @AfterTest
    fun undo() {
        if (!::work.isInitialized) return
        runCatching { engine.line.stopNow() }
        runCatching { runBlocking { controller.stopTunnel() } }
        runCatching { runBlocking { controller.sweep() } }
        runCatching { work.toFile().deleteRecursively() }
    }

    /**
     * The folder the adapter's program runs from in this check, which the journal accepts in
     * place of the runtime folder: the engine, with wintun.dll beside it.
     */
    private fun tunnelFolder(): Path = Files.createDirectories(work.resolve("tunnel")).toRealPath()

    private fun tunnelProgram(): Path {
        val engine = Path.of(System.getenv("GHOSTLANE_ENGINE") ?: error("GHOSTLANE_ENGINE is not set"))
        val out = System.getenv("HEV_OUT") ?: error("HEV_OUT is not set")
        val program = tunnelFolder().resolve("ghostlane-engine.exe")
        if (!Files.exists(program)) {
            Files.copy(engine, program)
            Files.copy(Path.of(out, "wintun.dll"), tunnelFolder().resolve("wintun.dll"))
        }
        return program
    }

    private val login = SocksLogin("tun-user", "tun-pass")

    private fun request(
        port: Int, routing: Routing, wayOut: String, tunnel: EngineTunnel, login: SocksLogin = this.login, groups: GroupsLaunch? = null
    ) = LineRequest(
        spec = requireNotNull(LinkParser.parse(check.link)) { "the check's link does not parse" },
        kind = "Vless",
        port = port,
        routing = routing,
        verboseLogs = false,
        login = login,
        serverResolver = groups?.let { DirectDns.Servers(listOf(check.resolver)) },
        // As the manager asks on Windows: no search for a way out, the one it read before the tun.
        autoDetectInterface = false,
        bindInterface = wayOut,
        anotherPort = { error("a line of one process asks for no second port") },
        tunnel = tunnel,
        groups = groups,
    )

    /** The session as the manager starts it: sweep, read the way out, the line bound to it, then the adapter. */
    private fun connect(routing: Routing, outsideApps: Boolean = false, groups: GroupsLaunch? = null): String = runBlocking {
        controller.sweep()
        val way = controller.physicalRoute()
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        // With programs outside the line the manager signs the session in with a login of its own, made
        // for the session (DesktopVpnManager.sessionLogin).
        val sessionLogin = if (outsideApps) SocksLogin("ghostlane-${System.nanoTime().toString(36)}", "pw-${System.nanoTime().toString(36)}") else login
        val tunnel = EngineTunnel(WindowsTunController.ADAPTER)
        // As the manager does for a tun: the line's engine loads the driver from beside itself.
        DesktopNativeAssets.ensureWintunRuntime()
        val started = engine.line.start(request(port, routing, way.alias, tunnel, sessionLogin, groups))
        line = started
        assertTrue(waitForPort(port, started.alive), "the engine's port did not open\n${logTail()}")
        assertTrue(
            started.said.contains("bound to ${way.alias}"),
            "the line's sockets are not bound to the way out `${way.alias}`: ${started.said}",
        )
        val process = controller.startTunnel(tunnelProgram(), WindowsTunPlan(socksPort = port, engine = tunnel))
        assertTrue(process.isAlive, "the adapter's program ended at once")
        assertTrue(tunnel.taken, "the engine did not take the adapter\n${logTail()}")
        assertTrue(started.alive(), "the engine ended while the tunnel came up\n${logTail()}")
        way.alias
    }

    @Test
    fun aLineOfTheAppsEngineIsCarriedByTheWindowsTunnelAndEverythingIsGoneAfterTheStop(): Unit = runBlocking {
        val way = connect(Routing.Global)
        val counters = WindowsAdapterTraffic(WindowsTunController.ADAPTER)
        val before = counters.read()
        assertTrue(before != null, "the adapter has no counters")

        val page = eventually { get(check.target, "/") }
        assertEquals("page", page, "the page behind the line, asked of an address only the line reaches")
        val down = eventually { getBytes(check.target, "/down") }
        assertEquals(check.downBytes, down.size, "the download's size")
        assertEquals(check.downSha256, sha256(down), "the download, byte for byte")
        val after = counters.read()!!
        assertTrue(
            after.bytesIn > before!!.bytesIn && after.bytesOut > before.bytesOut,
            "the adapter carried it: $before then $after",
        )

        engine.line.stopNow()
        controller.stopTunnel()
        assertEquals("0", powershell("@(Get-NetAdapter -Name ${WindowsTunController.ADAPTER.powershellString()} -ErrorAction SilentlyContinue).Count").trim(), "the adapter is gone")
        assertEquals(null, controller.journal.read(), "nothing is owed after the stop")
        assertEquals(way, controller.physicalRoute().alias, "the machine leaves as it did")
        check.outcomes.appendText(
            "Windows tunnel: HostEngine's line bound to `$way` carried a page and ${check.downBytes} bytes byte for byte " +
                "through the core and Wintun, the adapter's counters moved, and the stop left no adapter and no record\n"
        )
    }

    @Test
    fun anAddressTheUserSendsDirectLeavesTheCoreByTheBoundSocketAndTheRestStillRidesTheLine(): Unit = runBlocking {
        val rules = Routing.Rules(
            "/unused", DirectDns.Servers(listOf("192.0.2.53")), Routing.Policy.Tunnel,
            CustomRules.of(direct = listOf(check.unlisted), tunnel = emptyList()),
        )
        connect(rules)
        assertEquals("page", eventually { get(check.target, "/") }, "an address on no list still rides the line")
        // The line's server would turn this address into the page; straight out, from the physical interface,
        // it is TEST-NET-3 and answers nothing.
        val direct = runCatching { get(check.unlisted, "/", timeoutMs = 8_000) }
        assertNotEquals("page", direct.getOrNull(), "an address sent direct went by the line")
        check.outcomes.appendText(
            "Windows tunnel with rules in the core: an address on no list rode the line, the one sent direct did not\n"
        )
        assertTrue(engine.line.anyRunning(), "the engine ended while it served\n${logTail()}")
    }

    private fun siteRules(policy: Routing.Policy, direct: List<String>, tunnel: List<String>) = Routing.Rules(
        "/unused", DirectDns.Servers(listOf(check.resolver)), policy, CustomRules.of(direct = direct, tunnel = tunnel),
    )

    /** A name nothing has asked for before: the machine's and the tunnel's caches never hold it. */
    private fun freshName(what: String) = "$what-${System.nanoTime().toString(36)}.desktop-check.test"

    /** The names the engine asked the check's resolver for, as the resolver logged them. */
    private fun askedOfTheResolver(): Set<String> =
        check.dnsLog.readLines().mapNotNull { it.split(' ').firstOrNull()?.takeIf(String::isNotEmpty) }.toSet()

    /** The page a name reaches by this machine's own stack, on the port where the direct page listens. */
    private fun pageOf(name: String): String = eventually { get(name, "/", port = check.directPort) }

    @Test
    fun aSiteTheUserSendsDirectLeavesByTheBoundSocketAndItsSubdomainsWithItWhileOtherNamesRideTheLine(): Unit = runBlocking {
        val site = freshName("site")
        val other = freshName("other")
        val lookalike = "not-$site"
        connect(siteRules(Routing.Policy.Tunnel, direct = listOf(site), tunnel = emptyList()))
        assertEquals("direct", pageOf(site), "a name sent direct reaches the page on this machine's own address")
        assertEquals("direct", pageOf("www.$site"), "a subdomain of a name sent direct follows it")
        assertEquals("page", pageOf(other), "a name on no list rides the line, whose server turns every destination into the page")
        assertEquals("page", pageOf(lookalike), "a name that only ends like the listed one is no subdomain of it and rides the line")
        val asked = askedOfTheResolver()
        assertTrue(site in asked && "www.$site" in asked, "the names sent direct were resolved outside the line: $asked")
        assertTrue(other !in asked && lookalike !in asked, "a name that rides the line was resolved outside it: $asked")
        check.outcomes.appendText(
            "Windows tunnel, a site name sent direct (rules in the core): the name and its subdomain reached the page on this machine's own " +
                "address by a resolver outside the line, a name on no list and a lookalike rode the line\n"
        )
        assertTrue(engine.line.anyRunning(), "the engine ended while it served\n${logTail()}")
    }

    @Test
    fun yourOwnListsWinOverTheBlockedListOnWindowsToo(): Unit = runBlocking {
        val own = freshName("own")
        val free = freshName("free")
        val blocked = check.listedName
        // The list holds this name and the person sends nothing of it direct: it rides the line.
        connect(siteRules(Routing.Policy.BlockedOnly, direct = emptyList(), tunnel = listOf(own)))
        assertEquals("page", pageOf(blocked), "a name the blocked list holds rides the line")
        assertEquals("page", pageOf(own), "a name the person sends through the tunnel rides the line, though the list does not hold it")
        assertEquals("direct", pageOf(free), "a name on no list goes straight out in this mode")
        engine.line.stopNow()
        controller.stopTunnel()

        // The same name in the person's direct list goes out.
        connect(siteRules(Routing.Policy.BlockedOnly, direct = listOf(blocked), tunnel = listOf(own)))
        assertEquals("direct", pageOf(blocked), "a name the blocked list holds goes straight out when the person sends it direct")
        assertEquals("direct", pageOf("www.$blocked"), "and so does a subdomain of it")
        assertEquals("page", pageOf(own), "the name sent through the tunnel still rides the line")
        check.outcomes.appendText(
            "Windows tunnel, only blocked sites: a listed name rode the line until the person sent it direct; a name of the person's " +
                "tunnel list rode it though the list does not hold it; a name on no list went out\n"
        )
        assertTrue(engine.line.anyRunning(), "the engine ended while it served\n${logTail()}")
    }


    @Test
    fun aLineByAListsGroupsTakesAChoiceAndNewRulesBehindTheWindowsTunnel(): Unit = runBlocking {
        val site = freshName("taken")
        val servers = listOf("first", "second").associateWith { requireNotNull(LinkParser.parse(check.link)) }
        val list = ListGroups(
            listOf(ServerGroup("Auto", GroupKind.SELECT, servers.keys.map { GroupTarget.Server(it) }, "first")),
            rest = GroupTarget.Group("Auto"),
        )
        val url = "https://lists.example.org/desktop-check"
        fun launch(vararg sites: OwnSite) = GroupsLaunch(url, "Desktop check", list, servers, emptyMap(), sites = sites.toList())
        connect(Routing.Global, groups = launch())
        assertEquals("page", pageOf(site), "a name that no rule takes rides the server the list starts with")

        val session = assertNotNull(line.groups, "the line is one server\n${logTail()}")
        val core = assertNotNull(line.core, "the engine takes no commands\n${logTail()}")
        val control = SessionGroupsControl(session, core, { _, _ -> }, 100, { line.rewrite(it, Routing.Global) })
        assertTrue(control.choose("Auto", "second"), "the engine did not take the choice\n${logTail()}")
        withTimeout(10_000) { control.groups().first { it.single().member == "second" } }
        assertEquals("page", pageOf(freshName("chosen")), "and the server the person chose carries it")

        assertTrue(control.take(launch(OwnSite(url, site, GroupTarget.Direct()))), "the engine did not take the new rules\n${logTail()}")
        assertEquals("direct", pageOf(site), "the site the person sends direct while it runs goes straight out")
        assertEquals("page", pageOf(freshName("rest")), "and the rest still rides the server")
        check.outcomes.appendText(
            "Windows tunnel, by a list's groups: a name rode the server the list starts with and the one the person chose, and a site " +
                "sent direct while it ran went out\n"
        )
        assertTrue(engine.line.anyRunning(), "the engine ended while it served\n${logTail()}")
    }

    /** A copy of a system program under [folder], so that its image path is its own. */
    private fun copyOf(system: String, folder: Path): Path {
        Files.createDirectories(folder)
        val from = Path.of(System.getenv("SystemRoot") ?: "C:\\Windows", "System32", system)
        return Files.copy(from, folder.resolve(system))
    }

    /** What [exe] (curl) was answered by [name]:[port], as the program itself fetched it, no proxy. */
    private fun fetchBy(exe: Path, name: String, port: Int): String {
        val process = ProcessBuilder(exe.toString(), "-s", "-m", "30", "--noproxy", "*", "http://$name:$port/")
            .redirectErrorStream(true).start()
        val text = java.util.concurrent.LinkedBlockingQueue<String>()
        Thread { text.put(process.inputStream.bufferedReader().readText()) }.apply { isDaemon = true }.start()
        if (!process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS)) process.destroyForcibly()
        return text.poll(5, java.util.concurrent.TimeUnit.SECONDS).orEmpty().trim()
    }

    @Test
    fun aProgramInTheAppsOutsideListLeavesByTheMachinesOwnWayThroughTheAppsOwnConfigAndEverythingElseRidesTheLine(): Unit = runBlocking {
        val apps = work.toRealPath().resolve("apps")
        val listed = copyOf("curl.exe", apps.resolve("listed"))
        val other = copyOf("curl.exe", apps.resolve("other"))
        val name = freshName("outside")
        // As the manager builds the routing of a session with a list: the person's rules (none here), the
        // resolver of the check for the names that go out, and the list on the one routing the core's config reads.
        val rules = Routing.Rules(
            "/unused", DirectDns.Servers(listOf(check.resolver)), Routing.Policy.Tunnel,
            CustomRules.of(direct = emptyList(), tunnel = emptyList()), outsideApps = listOf(listed.toString()),
        )
        connect(rules, outsideApps = true)
        assertEquals("direct", fetchBy(listed, name, check.directPort), "the listed program's fetch left by the machine's own way\n${logTail()}")
        assertEquals("page", fetchBy(other, name, check.directPort), "the same program, not listed, rode the line\n${logTail()}")
        assertEquals("page", eventually { get(check.target, "/") }, "an ordinary fetch by this process still rides the line")
        assertTrue(name in askedOfTheResolver(), "the listed program's name was resolved outside the line: ${askedOfTheResolver()}")
        check.outcomes.appendText(
            "Windows tunnel, apps outside the VPN through the app's own config: a listed program's fetch left by the machine's own way, " +
                "the same program not listed and this process rode the line\n"
        )
        assertTrue(engine.line.anyRunning(), "the engine ended while it served\n${logTail()}")
    }

    private fun powershell(script: String) = windowsPowerShellBlocking(script, timeoutSeconds = 90)

    /** The body of a plain HTTP/1.0 GET to [address]:80 by this machine's own stack, or an IOException. */
    private fun get(address: String, path: String, timeoutMs: Int = 30_000, port: Int = 80): String =
        String(getBytes(address, path, timeoutMs, port), Charsets.ISO_8859_1)

    private fun getBytes(address: String, path: String, timeoutMs: Int = 30_000, port: Int = 80): ByteArray {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(address, port), timeoutMs)
            socket.soTimeout = timeoutMs
            socket.getOutputStream().apply {
                write("GET $path HTTP/1.0\r\nHost: $address\r\nConnection: close\r\n\r\n".toByteArray())
                flush()
            }
            val all = ByteArrayOutputStream()
            socket.getInputStream().copyTo(all)
            val bytes = all.toByteArray()
            val head = bytes.indexOfSequence("\r\n\r\n".toByteArray())
            if (head < 0 || !String(bytes, 0, minOf(8, bytes.size)).startsWith("HTTP/1.")) {
                throw IOException("no HTTP answer from $address: ${String(bytes, 0, minOf(40, bytes.size))}")
            }
            return bytes.copyOfRange(head + 4, bytes.size)
        }
    }

    private fun ByteArray.indexOfSequence(needle: ByteArray): Int {
        outer@ for (i in 0..size - needle.size) {
            for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
            return i
        }
        return -1
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun <T> eventually(tries: Int = 4, body: () -> T): T {
        var last: Exception? = null
        repeat(tries) {
            try {
                return body()
            } catch (e: IOException) {
                last = e
                Thread.sleep(750)
            }
        }
        throw AssertionError("still failing after $tries tries: $last\n${logTail()}", last)
    }

    private fun waitForPort(port: Int, alive: () -> Boolean, timeoutMs: Long = 20_000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && alive()) {
            if (runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) } }.isSuccess) return true
            Thread.sleep(100)
        }
        return false
    }

    private fun logTail(lines: Int = 40): String = synchronized(log) { log.takeLast(lines).joinToString("\n") }

    private companion object {
        const val CHECK_ENV = "WINDOWS_ENGINE_CHECK"
    }
}
