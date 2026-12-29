package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.runBlocking
import org.junit.Assume
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * K9, the Windows tun, against a real Windows as an administrator: hev's
 * Wintun adapter, the split default route with the server's address left out,
 * the engine's sockets leaving by the physical interface, the DNS guard, and
 * the sweep after a run that was killed. Run by
 * scripts/desktop-checks/windows-tun.ps1 (WINDOWS_TUN_CHECK=1, HEV_OUT,
 * GHOSTLANE_ENGINE), which fails a run in which one of them was skipped or did
 * not run. Anywhere else each test is skipped.
 */
class WindowsTunRealTest {
    private val on = System.getenv("WINDOWS_TUN_CHECK") == "1" &&
        System.getProperty("os.name").startsWith("Windows")
    private val work: Path = Files.createTempDirectory("windows-tun-")
    private val journal = WindowsTunJournal(work.resolve("windows-tun.json")) { hevFolder() }
    private val said = mutableListOf<String>()
    private val controller = WindowsTunController(addLog = { synchronized(said) { said += it; println("tun: $it") } }, journal = journal)
    private val engines = mutableListOf<Process>()

    @AfterTest fun undo() {
        if (!on) return
        runCatching { runBlocking { controller.stopTunnel() } }
        engines.forEach { runCatching { it.destroyForcibly().waitFor(5, TimeUnit.SECONDS) } }
        runCatching { runBlocking { controller.sweep() } }
        runCatching { work.toFile().deleteRecursively() }
    }

    /** The folder hev runs from in this check, which the journal accepts in place of the runtime folder. */
    private fun hevFolder(): String? = System.getenv("HEV_OUT")?.let { Path.of(it).toAbsolutePath().toString() }

    private fun hev(): Path {
        val out = System.getenv("HEV_OUT") ?: error("HEV_OUT is not set")
        return Path.of(out, "hev.exe").also { check(Files.isRegularFile(it)) { "no hev.exe in $out" } }
    }

    private fun powershell(script: String) = windowsPowerShellBlocking(script, timeoutSeconds = 90)

    private class Engine(val process: Process, val port: Int)

    private companion object {
        const val DIRECT_CORE =
            """{"log":{"loglevel":"warning"},"inbounds":[{"tag":"socks-in","protocol":"socks","listen":"127.0.0.1","port":0}],"outbounds":[{"tag":"direct","protocol":"freedom"}]}"""

        /** The login hev gives the engine in the program checks, and the one the engine's account list holds. */
        const val LOGIN_USER = "gl"
        const val LOGIN_PASS = "pw"
        const val LINE_MARK = "X-Ghostlane-Line"

        /** nslookup's answer for github.com: the name, then an Address line (the Name: label differs by Windows build). */
        val ANSWER = Regex("""github\.com\s+Address(es)?:\s+[0-9a-fA-F.:]+""")
    }

    /** ghostlane-engine as the app runs it: a SOCKS5 inbound on loopback and a direct way out, bound to [wayOut]. */
    private fun startEngine(wayOut: String, core: String = DIRECT_CORE): Engine {
        val exe = System.getenv("GHOSTLANE_ENGINE") ?: error("GHOSTLANE_ENGINE is not set")
        check(Files.isRegularFile(Path.of(exe))) { "no engine at $exe" }
        val session = work.resolve("session-${engines.size}.json")
        Files.writeString(
            session,
            """{"version":1,"core":$core,"bind":{"interface":${jsonString(wayOut)}}}"""
        )
        val process = ProcessBuilder(exe, "run", "--session", session.toString())
            .redirectError(work.resolve("engine-${engines.size}.err").toFile())
            .start()
        engines += process
        val lines = LinkedBlockingQueue<String>()
        thread(isDaemon = true) { process.inputStream.bufferedReader().forEachLine { lines.put(it) } }
        val seen = mutableListOf<String>()
        val deadline = System.nanoTime() + 30_000_000_000L
        while (System.nanoTime() < deadline) {
            val line = lines.poll(500, TimeUnit.MILLISECONDS)
            if (line != null) {
                seen += line
                Regex(""""address"\s*:\s*"127\.0\.0\.1:(\d+)"""").find(line)?.let { return Engine(process, it.groupValues[1].toInt()) }
            }
            check(process.isAlive) { "the engine ended: ${seen.joinToString("\n")}\n${engineErr()}" }
        }
        error("the engine said no ready line in 30 s: ${seen.joinToString("\n")}\n${engineErr()}")
    }

    private fun engineErr(): String = work.toFile().listFiles { f -> f.name.endsWith(".err") }
        ?.joinToString("\n") { it.readText() }.orEmpty()

    private fun jsonString(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun adapterThere(name: String = WindowsTunController.HEV_ADAPTER): Boolean =
        powershell("@(Get-NetAdapter -Name ${name.powershellString()} -ErrorAction SilentlyContinue).Count").trim() != "0"

    private fun routeCount(prefix: String): Int =
        powershell("@(Get-NetRoute -DestinationPrefix ${prefix.powershellString()} -ErrorAction SilentlyContinue).Count").trim().toInt()

    private fun guardPieces(): Pair<Int, Int> {
        val rules = powershell("@(Get-NetFirewallRule -Name '${WindowsDnsGuard.RULE_PREFIX}-*' -ErrorAction SilentlyContinue).Count").trim().toInt()
        val nrpt = powershell("@(Get-DnsClientNrptRule -ErrorAction SilentlyContinue | Where-Object { \$_.DisplayName -eq '${WindowsDnsGuard.NRPT_NAME}' }).Count").trim().toInt()
        return rules to nrpt
    }

    private fun aliveHev(pid: Long): Boolean = ProcessHandle.of(pid).map { it.isAlive }.orElse(false)

    private val plan = { engine: Engine, spared: List<String> ->
        WindowsTunPlan(socksPort = engine.port, spared = spared)
    }

    @Test fun aFetchCrossesTheTunnelAndTheEnginesSocketsLeaveByTheWayOut() = runBlocking {
        Assume.assumeTrue(on)
        val way = controller.physicalRoute()
        val physicalAddress = powershell(
            "(Get-NetIPAddress -InterfaceIndex ${way.index} -AddressFamily IPv4 | Select-Object -First 1).IPAddress"
        ).trim()
        val target = InetAddress.getAllByName("github.com").filterIsInstance<Inet4Address>().first()
        val engine = startEngine(way.alias)
        val hev = controller.startTunnel(hev(), plan(engine, listOf("203.0.113.77")))
        assertTrue(hev.isAlive, "hev ended at once")
        val counters = WindowsAdapterTraffic(WindowsTunController.HEV_ADAPTER)
        val before = counters.read()
        assertTrue(before != null, "the adapter has no counters")

        Socket().use { socket ->
            socket.soTimeout = 20_000
            socket.connect(InetSocketAddress(target, 80), 20_000)
            val out = socket.getOutputStream()
            // The head, without its last blank line: the connection stays open while it is looked at.
            out.write("GET / HTTP/1.1\r\nHost: github.com\r\nConnection: close\r\n".toByteArray())
            out.flush()
            val local = powershell(
                "Get-NetTCPConnection -OwningProcess ${engine.process.pid()} -RemoteAddress ${target.hostAddress.powershellString()} -RemotePort 80 " +
                    "-ErrorAction Stop | Select-Object -First 1 -ExpandProperty LocalAddress"
            ).trim()
            assertEquals(physicalAddress, local, "the engine's socket to $target left by the way out, not by the tunnel")
            out.write("\r\n".toByteArray())
            out.flush()
            val head = socket.getInputStream().bufferedReader().readLine().orEmpty()
            assertTrue(head.startsWith("HTTP/1."), "the answer through the tunnel and the engine: '$head'")
        }
        val after = counters.read()!!
        assertTrue(after.bytesIn > before!!.bytesIn && after.bytesOut > before.bytesOut, "the adapter carried it: $before then $after")
    }

    /**
     * Two servers whose route is not the tunnel's to lay: one a second VPN
     * holds the same route to, and one on this machine. The second connect is
     * the one that failed: Windows does not lay a route twice, and one to
     * 127.0.0.1 it does not remove either.
     */
    @Test fun aRouteAnotherProgramHoldsStaysAndAServerOnThisMachineGetsNone() = runBlocking {
        Assume.assumeTrue(on)
        val way = controller.physicalRoute()
        val engine = startEngine(way.alias)
        val loopback = routeCount("127.0.0.1/32")
        powershell("route.exe add 203.0.113.78 mask 255.255.255.255 ${way.gateway} if ${way.index} | Out-Null")
        try {
            assertEquals(1, routeCount("203.0.113.78/32"), "the other program's route")
            repeat(2) { connect ->
                controller.startTunnel(hev(), plan(engine, listOf("203.0.113.78", "127.0.0.1")))
                assertTrue(adapterThere(), "connect ${connect + 1}: the adapter is up")
                assertEquals(loopback, routeCount("127.0.0.1/32"), "connect ${connect + 1}: a route was laid to this machine")
                controller.stopTunnel()
                assertEquals(1, routeCount("203.0.113.78/32"), "connect ${connect + 1}: the other program's route went with the tunnel")
            }
        } finally {
            powershell("Remove-NetRoute -DestinationPrefix '203.0.113.78/32' -Confirm:\$false -ErrorAction SilentlyContinue")
        }
    }

    @Test fun theDefaultRouteIsSplitOntoTheAdapterAndTheServerStaysOut() = runBlocking {
        Assume.assumeTrue(on)
        val way = controller.physicalRoute()
        val engine = startEngine(way.alias)
        controller.startTunnel(hev(), plan(engine, listOf("203.0.113.77")))
        assertTrue(adapterThere(), "the adapter is up")
        val prefixes = powershell(
            "Get-NetRoute -AddressFamily IPv4 -InterfaceAlias ${WindowsTunController.HEV_ADAPTER.powershellString()} | ForEach-Object { \$_.DestinationPrefix }"
        ).lines().map { it.trim() }.filter { it.isNotEmpty() }
        assertTrue("0.0.0.0/1" in prefixes && "128.0.0.0/1" in prefixes, "both halves are on the adapter: $prefixes")
        val six = powershell(
            "Get-NetRoute -AddressFamily IPv6 -InterfaceAlias ${WindowsTunController.HEV_ADAPTER.powershellString()} | ForEach-Object { \$_.DestinationPrefix }"
        ).lines().map { it.trim() }.filter { it.isNotEmpty() }
        assertTrue("::/1" in six && "8000::/1" in six, "IPv6 is claimed too, so none of it leaves beside the tunnel: $six")
        fun leavesBy(address: String) =
            powershell("(Find-NetRoute -RemoteIPAddress '$address' | Where-Object { \$_.InterfaceAlias } | Select-Object -First 1).InterfaceAlias").trim()
        assertEquals(WindowsTunController.HEV_ADAPTER, leavesBy("203.0.113.10"), "an address in the world takes the tunnel")
        assertEquals(WindowsTunController.HEV_ADAPTER, leavesBy("8.8.8.8"))
        assertEquals(way.alias, leavesBy("203.0.113.77"), "the spared address keeps the physical way")

        controller.stopTunnel()
        assertFalse(adapterThere(), "the adapter is gone after the stop")
        assertEquals(0, routeCount("203.0.113.77/32"), "the spared route is gone")
        assertEquals(0, routeCount("0.0.0.0/1"), "the half routes are gone")
        assertEquals(0, routeCount("128.0.0.0/1"))
        assertEquals(null, journal.read(), "nothing is owed after the stop")
        assertEquals(way.alias, controller.physicalRoute().alias, "the machine leaves as it did")
    }

    @Test fun namesAreAnsweredInTheTunnelAndNoResolverOutsideItIsAskedFor() = runBlocking {
        Assume.assumeTrue(on)
        val way = controller.physicalRoute()
        val engine = startEngine(way.alias)
        controller.startTunnel(hev(), plan(engine, emptyList()))
        val (rules, nrpt) = guardPieces()
        assertTrue(rules >= 2, "the firewall rules of the guard stand: $rules")
        assertEquals(1, nrpt, "the catch-all name rule stands")
        val states = powershell(
            "Get-NetFirewallRule -Name '${WindowsDnsGuard.RULE_PREFIX}-*' | ForEach-Object { ('{0} {1} {2}' -f \$_.Enabled, \$_.Action, \$_.Direction) } | Sort-Object -Unique"
        ).lines().map { it.trim() }.filter { it.isNotEmpty() }
        assertEquals(listOf("True Block Outbound"), states, "every rule of the guard blocks outbound")
        powershell("Clear-DnsClientCache")
        // A name no resolver knows: only the tunnel's own answers it, with an address of its own range.
        val name = "leak-${System.nanoTime().toString(36)}.guard.test"
        val answer = InetAddress.getByName(name).hostAddress
        assertTrue(answer.startsWith("100.") && answer.split('.')[1].toInt() in 64..127, "'$name' was answered by the tunnel, not outside it: $answer")

        controller.stopTunnel()
        assertEquals(0 to 0, guardPieces(), "the guard is gone after the stop")
    }

    @Test fun afterAKillTheNextStartSweepsWhatWasLeft() = runBlocking {
        Assume.assumeTrue(on)
        val way = controller.physicalRoute()
        val engine = startEngine(way.alias)

        // The tunnel's program is killed and the app never stops it: the routes and the guard stay.
        val first = controller.startTunnel(hev(), plan(engine, listOf("203.0.113.77")))
        val pid = first.pid()
        val killed = ProcessBuilder("taskkill", "/F", "/PID", pid.toString()).redirectErrorStream(true).start()
        killed.inputStream.readBytes()
        assertTrue(first.waitFor(15, TimeUnit.SECONDS), "hev is dead")
        assertEquals(1, routeCount("203.0.113.77/32"), "the spared route stays behind a kill")
        assertNotEquals(0 to 0, guardPieces(), "the guard stays behind a kill")
        val fresh = WindowsTunController(addLog = { println("tun: $it") }, journal = journal)
        val removed = fresh.sweep()
        assertTrue(removed.isNotEmpty(), "the sweep says what it removed")
        assertEquals(0, routeCount("203.0.113.77/32"))
        assertEquals(0 to 0, guardPieces())
        assertFalse(adapterThere())
        assertEquals(null, journal.read())

        // The app is killed and hev lives on: the sweep ends it.
        val second = controller.startTunnel(hev(), plan(engine, listOf("203.0.113.77")))
        val secondPid = second.pid()
        val later = WindowsTunController(addLog = { println("tun: $it") }, journal = journal)
        later.sweep()
        assertFalse(aliveHev(secondPid), "the program of the killed run is ended")
        assertFalse(adapterThere())
        assertEquals(0, routeCount("203.0.113.77/32"))
        assertEquals(0 to 0, guardPieces())

        // Nothing owed, nothing done.
        assertEquals(emptyList(), WindowsTunController(addLog = {}, journal = journal).sweep())
    }

    /**
     * The far side of a stand-in line: a SOCKS5 server on loopback that serves every CONNECT itself (an answer
     * carrying [LINE_MARK]) and records where it was asked to go, and refuses UDP. What reaches it passed the line;
     * what does not came out by the machine's own connection. It makes no connection of its own: the machine's
     * default route is the tunnel, and this process is not listed.
     */
    private class FarSide(private val serves: String = "") : AutoCloseable {
        private val server = java.net.ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val port: Int get() = server.localPort
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()

        init {
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val client = runCatching { server.accept() }.getOrNull() ?: break
                    thread(isDaemon = true) { runCatching { client.use { serve(it) } } }
                }
            }
        }

        private fun serve(client: Socket) {
            client.soTimeout = 20_000
            val input = client.getInputStream()
            val out = client.getOutputStream()
            fun u8() = input.read().also { check(it >= 0) { "closed" } }
            check(u8() == 5)
            repeat(u8()) { u8() }
            out.write(byteArrayOf(5, 0))
            check(u8() == 5)
            val command = u8()
            u8()
            val host = when (val type = u8()) {
                1 -> (1..4).joinToString(".") { u8().toString() }
                3 -> String(ByteArray(u8()) { u8().toByte() })
                4 -> (1..8).joinToString(":") { ((u8() shl 8) or u8()).toString(16) }
                else -> error("address type $type")
            }
            val port = (u8() shl 8) or u8()
            if (command != 1) {
                out.write(byteArrayOf(5, 7, 0, 1, 0, 0, 0, 0, 0, 0))
                return
            }
            asked += "$host:$port"
            if (host != serves) {
                // Nothing but the address this check fetches is answered: the machine's other traffic is refused, not made up.
                out.write(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0))
                return
            }
            out.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) head.append(u8().toChar())
            out.write("HTTP/1.1 200 OK\r\n$LINE_MARK: far\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            out.flush()
        }

        override fun close() = runCatching { server.close() }.let { }
    }

    /** The engine of the program checks: the stand-in line by default, and [listed] programs out by the machine's own way. */
    private fun programEngine(way: String, far: FarSide, listed: List<String>): Engine {
        val rule = listed.joinToString(",") { jsonString(it) }
        val core = """{"log":{"loglevel":"warning"},""" +
            """"inbounds":[{"tag":"socks-in","protocol":"socks","listen":"127.0.0.1","port":0,"settings":{"auth":"password",""" +
            """"accounts":[{"user":"$LOGIN_USER","pass":"$LOGIN_PASS"}],"udp":true,"userCarriesSource":true}}],""" +
            """"outbounds":[{"tag":"line","protocol":"socks","settings":{"address":"127.0.0.1","port":${far.port}}},""" +
            """{"tag":"direct","protocol":"freedom"}],""" +
            """"routing":{"rules":[{"type":"field","process":[$rule],"outboundTag":"direct"}]}}"""
        return startEngine(way, core)
    }

    private fun programPlan(engine: Engine) = WindowsTunPlan(
        socksPort = engine.port, username = LOGIN_USER, password = LOGIN_PASS, dnsGuard = false, sourceInUsername = true,
    )

    /** A copy of a system program under [folder], so that its image path is its own. */
    private fun copyOf(system: String, folder: Path): Path {
        Files.createDirectories(folder)
        val from = Path.of(System.getenv("SystemRoot") ?: "C:\\Windows", "System32", system)
        return Files.copy(from, folder.resolve(system))
    }

    private fun output(exe: Path, vararg args: String, seconds: Long = 60): String {
        val process = ProcessBuilder(exe.toString(), *args).redirectErrorStream(true).start()
        val text = LinkedBlockingQueue<String>()
        thread(isDaemon = true) { text.put(process.inputStream.bufferedReader().readText()) }
        if (!process.waitFor(seconds, TimeUnit.SECONDS)) process.destroyForcibly()
        return text.poll(5, TimeUnit.SECONDS).orEmpty()
    }

    /** What a fetch by [exe] of [ip]:80 answered, with its headers. */
    private fun fetch(exe: Path, ip: String): String =
        output(exe, "-s", "-i", "-m", "30", "--noproxy", "*", "-H", "Host: github.com", "http://$ip/")

    private fun githubAddress(): String =
        InetAddress.getAllByName("github.com").filterIsInstance<Inet4Address>().first().hostAddress

    @Test fun aListedProgramLeavesByTheMachinesOwnWayAndOneNotListedPassesTheLine() = runBlocking {
        Assume.assumeTrue(on)
        val ip = githubAddress()
        val apps = work.toRealPath().resolve("apps")
        val listed = copyOf("curl.exe", apps.resolve("listed"))
        val other = copyOf("curl.exe", apps.resolve("other"))
        val way = controller.physicalRoute()
        FarSide(ip).use { far ->
            val engine = programEngine(way.alias, far, listOf(listed.toString()))
            controller.startTunnel(hev(), programPlan(engine))

            val own = fetch(listed, ip)
            assertTrue(own.startsWith("HTTP/"), "the listed program got an answer from the server: '$own'\n${engineErr()}")
            assertFalse(LINE_MARK in own, "the listed program's answer did not come from the line: '$own'")
            assertFalse(far.asked.any { it.startsWith("$ip:") }, "the line was not asked for the listed program: ${far.asked}")

            val line = fetch(other, ip)
            assertTrue(LINE_MARK in line, "the same program, not listed, passed the line: '$line'\n${engineErr()}")
            assertTrue(far.asked.contains("$ip:80"), "the line was asked for the program not listed: ${far.asked}")
        }
    }

    @Test fun aListedFolderTakesEveryProgramUnderIt() = runBlocking {
        Assume.assumeTrue(on)
        val ip = githubAddress()
        val apps = work.toRealPath().resolve("apps")
        val inside = copyOf("curl.exe", apps.resolve("games").resolve("bin"))
        val outside = copyOf("curl.exe", apps.resolve("gamesbox"))
        val folder = apps.resolve("games").toString() + "\\"
        val way = controller.physicalRoute()
        FarSide(ip).use { far ->
            controller.startTunnel(hev(), programPlan(programEngine(way.alias, far, listOf(folder))))

            val own = fetch(inside, ip)
            assertTrue(own.startsWith("HTTP/") && LINE_MARK !in own, "a program under the folder went out directly: '$own'")
            assertFalse(far.asked.any { it.startsWith("$ip:") }, "the line was not asked for it: ${far.asked}")

            // A folder that only shares the start of the name is not under it.
            val line = fetch(outside, ip)
            assertTrue(LINE_MARK in line, "a program beside the folder passed the line: '$line'")
        }
    }

    @Test fun aListedProgramsDatagramsLeaveDirectlyAndAnotherProgramsDoNot() = runBlocking {
        Assume.assumeTrue(on)
        val apps = work.toRealPath().resolve("apps")
        val listed = copyOf("nslookup.exe", apps.resolve("dns"))
        val other = copyOf("nslookup.exe", apps.resolve("dns-other"))
        val way = controller.physicalRoute()
        FarSide().use { far ->
            controller.startTunnel(hev(), programPlan(programEngine(way.alias, far, listOf(listed.toString()))))

            // The stand-in line carries no datagrams, so an answer can only have come by the machine's own way.
            val answered = output(listed, "-timeout=10", "-retry=1", "github.com", "8.8.8.8")
            assertTrue(ANSWER.containsMatchIn(answered),
                "the listed program's query was answered: '$answered'\n${engineErr()}")

            val refused = output(other, "-timeout=3", "-retry=1", "github.com", "8.8.8.8")
            assertFalse(ANSWER.containsMatchIn(refused), "the program not listed got no answer by the line: '$refused'")
        }
    }

    /**
     * A program that sends IPv4 from an IPv6 socket with IPV6_V6ONLY off (the JVM's default, .NET's DualMode) is
     * listed in the IPv6 tables. Windows PowerShell has its own image path, is not this JVM, and makes such a socket.
     * What its rows look like is printed to the log of the run.
     */
    @Test fun aListedProgramOnADualStackSocketLeavesDirectlyOverIpv4() = runBlocking {
        Assume.assumeTrue(on)
        val ip = githubAddress()
        val shell = Path.of(System.getenv("SystemRoot") ?: "C:\\Windows", "System32", "WindowsPowerShell", "v1.0", "powershell.exe").toRealPath()
        val script = work.resolve("dual-stack.ps1")
        Files.writeString(
            script,
            """
            ${'$'}ErrorActionPreference = 'Stop'
            ${'$'}t = New-Object System.Net.Sockets.Socket([System.Net.Sockets.AddressFamily]::InterNetworkV6, [System.Net.Sockets.SocketType]::Stream, [System.Net.Sockets.ProtocolType]::Tcp)
            ${'$'}t.DualMode = ${'$'}true
            ${'$'}t.ReceiveTimeout = 20000
            ${'$'}t.Connect([System.Net.IPAddress]::Parse('$ip'), 80)
            ${'$'}t.Send([Text.Encoding]::ASCII.GetBytes("GET / HTTP/1.1`r`nHost: github.com`r`nConnection: close`r`n`r`n")) | Out-Null
            ${'$'}buf = New-Object byte[] 4096
            ${'$'}n = ${'$'}t.Receive(${'$'}buf)
            'TCPROW ' + ((Get-NetTCPConnection -OwningProcess ${'$'}PID -RemotePort 80 | ForEach-Object { ${'$'}_.LocalAddress + ':' + ${'$'}_.LocalPort }) -join ',')
            'TCPHEAD ' + [Text.Encoding]::ASCII.GetString(${'$'}buf, 0, [Math]::Min(${'$'}n, 15))
            ${'$'}u = New-Object System.Net.Sockets.Socket([System.Net.Sockets.AddressFamily]::InterNetworkV6, [System.Net.Sockets.SocketType]::Dgram, [System.Net.Sockets.ProtocolType]::Udp)
            ${'$'}u.DualMode = ${'$'}true
            ${'$'}u.ReceiveTimeout = 10000
            ${'$'}q = [byte[]](0x12,0x34,1,0,0,1,0,0,0,0,0,0,6,103,105,116,104,117,98,3,99,111,109,0,0,1,0,1)
            ${'$'}u.SendTo(${'$'}q, (New-Object System.Net.IPEndPoint([System.Net.IPAddress]::Parse('8.8.8.8'), 53))) | Out-Null
            'UDPROW ' + ((Get-NetUDPEndpoint -OwningProcess ${'$'}PID | ForEach-Object { ${'$'}_.LocalAddress + ':' + ${'$'}_.LocalPort }) -join ',')
            ${'$'}r = New-Object byte[] 512
            ${'$'}ep = New-Object System.Net.IPEndPoint([System.Net.IPAddress]::IPv6Any, 0)
            try { ${'$'}m = ${'$'}u.ReceiveFrom(${'$'}r, [ref]${'$'}ep); 'UDPREPLY ' + ${'$'}m } catch { 'UDPNONE' }
            """.trimIndent()
        )
        val way = controller.physicalRoute()
        FarSide(ip).use { far ->
            controller.startTunnel(hev(), programPlan(programEngine(way.alias, far, listOf(shell.toString()))))
            val text = output(shell, "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script.toString(), seconds = 90)
            println("dual-stack program said:\n$text")
            assertTrue("TCPHEAD HTTP/" in text, "the dual-stack TCP fetch got the server's answer: '$text'\n${engineErr()}")
            assertFalse(far.asked.any { it.startsWith("$ip:") }, "the line was not asked for it: ${far.asked}")
            assertTrue("UDPREPLY" in text, "the dual-stack UDP query was answered, so it left directly: '$text'\n${engineErr()}")
        }
    }
}
