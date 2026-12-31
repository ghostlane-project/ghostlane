package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.runBlocking
import org.junit.Assume
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test

/**
 * Asks, from a real Windows with the tunnel up, every kind of question that
 * could leave beside it, at each moment of a session; the capture of the
 * physical adapter and the judging are scripts/desktop-checks/windows-leaks.ps1's,
 * which runs this (WINDOWS_LEAK_CHECK=1 and the LEAK_* values it sets). The
 * real controller, the real hold and the real engine are used; only the far
 * side is a sink on this machine. With WINDOWS_LEAK_WITHOUT_HOLD=1 the hold is
 * left out, and the run must then be red: that is what shows the check sees.
 * Anywhere else the test is skipped.
 */
class WindowsLeakRealTest {
    private val on = System.getenv("WINDOWS_LEAK_CHECK") == "1" &&
        System.getProperty("os.name").startsWith("Windows")
    private val withoutHold = System.getenv("WINDOWS_LEAK_WITHOUT_HOLD") == "1"
    private val run = if (withoutHold) "nohold" else "hold"

    private fun need(name: String): String = System.getenv(name) ?: error("$name is not set")

    private val out: Path by lazy { Path.of(need("LEAK_OUT")) }
    private val scripts: Path by lazy { Path.of(need("LEAK_SCRIPTS")) }
    private val journal by lazy {
        WindowsTunJournal(out.resolve("windows-tun.json")) { Path.of(need("HEV_OUT")).toAbsolutePath().toString() }
    }
    private val hold = if (withoutHold) null else WindowsTrafficHold({ println("hold: $it") })
    private val controller by lazy { WindowsTunController({ println("tun: $it") }, journal, hold) }
    private var engine: Process? = null
    private var holder: Process? = null
    private val holderSaid = LinkedBlockingQueue<String>()
    private val proxy by lazy {
        WindowsSystemProxy(connection = SystemWinInet.here()).also { it.journal = out.resolve("proxy.json") }
    }
    private val pac = PacServer(port = 0)

    @AfterTest fun undo() {
        if (!on) return
        runCatching { runBlocking { proxy.restore() } }
        runCatching { pac.stop() }
        runCatching { runBlocking { controller.stopTunnel() } }
        hold?.release()
        engine?.destroyForcibly()
        holder?.destroyForcibly()
        runCatching { runBlocking { controller.sweep() } }
    }

    /** Everything that is not the check's own goes on directly, so that the runner keeps its connection. */
    private fun core(port: Int): String {
        val sink = """"outboundTag":"sink","type":"field""""
        return """{"log":{"loglevel":"warning"},""" +
            """"inbounds":[{"tag":"socks-in","protocol":"socks","listen":"127.0.0.1","port":$port}],""" +
            """"outbounds":[{"tag":"direct","protocol":"freedom"},""" +
            """{"tag":"sink","protocol":"freedom","settings":{"redirect":"127.0.0.1:0"}}],""" +
            """"routing":{"rules":[{$sink,"domain":["domain:example.com"]},""" +
            """{$sink,"ip":["198.51.100.0/24","203.0.113.0/24","192.0.2.0/24","2001:db8::/32","1.1.1.1/32","100.64.0.0/10"]},""" +
            """{$sink,"port":"53,853"}]}}"""
    }

    /** ghostlane-engine as the app runs it, on [port] (0: any), its sockets held to [wayOut]. */
    private fun startEngine(wayOut: String, port: Int): Int {
        val session = out.resolve("session.json")
        val way = "\"" + wayOut.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        Files.writeString(session, """{"version":1,"core":${core(port)},"bind":{"interface":$way}}""")
        val process = ProcessBuilder(need("GHOSTLANE_ENGINE"), "run", "--session", session.toString())
            .redirectError(ProcessBuilder.Redirect.appendTo(out.resolve("engine.err").toFile()))
            .start()
        engine = process
        val lines = LinkedBlockingQueue<String>()
        thread(isDaemon = true) { process.inputStream.bufferedReader().forEachLine { lines.put(it) } }
        val deadline = System.nanoTime() + 30_000_000_000L
        while (System.nanoTime() < deadline) {
            val line = lines.poll(500, TimeUnit.MILLISECONDS)
            if (line != null) {
                Regex(""""address"\s*:\s*"127\.0\.0\.1:(\d+)"""").find(line)?.let { return it.groupValues[1].toInt() }
            }
            check(process.isAlive) { "the engine ended: ${Files.readString(out.resolve("engine.err"))}" }
        }
        error("the engine said no ready line in 30 s")
    }

    private fun killEngine() {
        engine?.destroyForcibly()?.waitFor(10, TimeUnit.SECONDS)
        engine = null
    }

    private fun python(vararg arguments: String) {
        val process = ProcessBuilder(listOf("python", "-I") + arguments).inheritIO().start()
        check(process.waitFor(120, TimeUnit.SECONDS)) { process.destroyForcibly(); "python did not end: ${arguments.toList()}" }
        check(process.exitValue() == 0) { "python ended with ${process.exitValue()}: ${arguments.toList()}" }
    }

    /** Every kind but mDNS, which the local network keeps by design, and the held connection, which [mark] sends. */
    private val kinds = listOf(
        "system", "router", "own-dns", "dot", "sni", "http", "udp", "quic", "tcp", "ipv6", "icmp",
        "bound-udp", "bound-tcp", "server-other-port", "pushed", "lan",
    )

    private fun ask(moment: String, asked: String = "asked.jsonl", only: List<String> = kinds) {
        val arguments = mutableListOf(
            scripts.resolve("leak-checks/ask.py").toString(), "--run", run, "--moment", moment,
            "--out", out.resolve(asked).toString(), "--kinds", only.joinToString(","),
            "--router", need("LEAK_ROUTER"), "--physical", need("LEAK_PHYSICAL"), "--interface", need("LEAK_IFINDEX"),
            "--server", need("LEAK_SERVER") + ":443", "--lan", need("LEAK_LAN"),
        )
        need("LEAK_PUSHED").split(',').forEach { arguments += listOf("--pushed", it) }
        python(*arguments.toTypedArray())
    }

    /** The connection opened before the tunnel sends this moment's mark. */
    private fun mark(moment: String) {
        val process = holder ?: return
        process.outputStream.write("$moment\n".toByteArray())
        process.outputStream.flush()
        val said = holderSaid.poll(30, TimeUnit.SECONDS)
        check(said != null && said.endsWith(moment)) { "the held connection said $said for $moment" }
    }

    private fun closed(moment: String) {
        println("leaks: moment $moment")
        mark(moment)
        ask(moment)
    }

    /** The moments in which a browser's page goes through the tunnel or the proxy, to the far side of the check. */
    private val arrives = setOf("tun", "proxy")

    private fun browsers(moment: String, asked: String = "asked.jsonl", more: List<String> = emptyList()) {
        for (browser in listOf("chrome", "edge", "firefox") + more) {
            python(
                scripts.resolve("desktop-checks/windows-leaks-browser.py").toString(), "--run", run,
                "--moment", moment, "--out", out.resolve(asked).toString(), "--browser", browser,
                *(if (asked == PROXY_ASKED) arrayOf("--names-only") else emptyArray()),
                *(if (moment in arrives) arrayOf("--sink", out.resolve("sink.jsonl").toString()) else emptyArray()),
            )
        }
    }

    private fun startHolder() {
        val process = ProcessBuilder(
            "python", "-I", scripts.resolve("leak-checks/ask.py").toString(), "hold", "--run", run,
            "--to", need("LEAK_OLD_CONNECTION"), "--out", out.resolve("asked.jsonl").toString(),
        ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        holder = process
        thread(isDaemon = true) { process.inputStream.bufferedReader().forEachLine { holderSaid.put(it) } }
        val ready = holderSaid.poll(30, TimeUnit.SECONDS)
        check(ready != null && "tcp=open" in ready) { "the connection from before did not open: $ready" }
    }

    private fun plan(port: Int, server: HeldServer? = null): WindowsTunPlan = WindowsTunPlan(
        socksPort = port,
        spared = listOfNotNull(server?.address),
        holdPrograms = listOf(need("GHOSTLANE_ENGINE"), ProcessHandle.current().info().command().orElseThrow()) +
            // The runner's own programs, so that the job is not lost. In the check's plan only.
            need("LEAK_RUNNER").split(';').filter { it.isNotBlank() },
        servers = listOfNotNull(server),
    )

    @Test fun nothingLeavesBesideTheTunnel() = runBlocking {
        Assume.assumeTrue(on)
        val hev = Path.of(need("HEV_OUT"), "hev.exe")
        val way = controller.physicalRoute().alias

        startHolder()
        println("leaks: moment ctl")
        mark("ctl")
        ask("ctl")
        browsers("ctl")

        val port = startEngine(way, 0)
        var connecting = true
        val meanwhile = thread { while (connecting) ask("connect") }
        controller.startTunnel(hev, plan(port))
        check(withoutHold || (hold!!.holds && !controller.holdRefused)) { "the hold was refused: see the log" }
        connecting = false
        meanwhile.join()
        Thread.sleep(3_000)

        closed("tun")
        browsers("tun")

        killEngine()
        closed("switch")
        startEngine(way, port)
        ask("switch")

        killEngine()
        closed("engdead")
        startEngine(way, port)

        val program = journal.read()?.programPid ?: error("no hev in the journal")
        ProcessHandle.of(program).ifPresent { it.destroyForcibly(); it.onExit().get(10, TimeUnit.SECONDS) }
        closed("hevdead")

        controller.stopTunnel()
        closed("restart")

        controller.startTunnel(hev, plan(port))
        Thread.sleep(3_000)
        closed("again")

        // A server another program takes the line's connections to: it alone gets a way past.
        controller.stopTunnel()
        controller.startTunnel(hev, plan(port, HeldServer(need("LEAK_SERVER"), 443, udp = false)))
        Thread.sleep(3_000)
        closed("server")

        // A system resolver asks an unanswered name again for some seconds.
        Thread.sleep(15_000)
        controller.stopTunnel()
        // What the old connection says again from here on is what was held back.
        val released = System.currentTimeMillis() / 1000.0
        hold?.release()
        killEngine()
        println("leaks: moment after")
        mark("after")
        ask("after")

        proxyMode(way)
        writeMoments(released)
    }

    private val PROXY_ASKED = "asked-proxy.jsonl"

    /** The system proxy mode: only the programs that read the setting are its matter, and their names. */
    private suspend fun proxyMode(way: String) {
        val http = listOf("http")
        ask("pctl", PROXY_ASKED, http)
        browsers("pctl", PROXY_ASKED, listOf("wininet"))
        val port = startEngine(way, 0)
        pac.start(socksPort = port)
        proxy.enable(pac.url)
        Thread.sleep(3_000)
        // Only programs that read the setting are asked here: a socket of our own is not the proxy's matter.
        browsers("proxy", PROXY_ASKED, listOf("wininet"))
        Thread.sleep(15_000)
        proxy.restore()
        pac.stop()
        killEngine()
        ask("pafter", PROXY_ASKED, http)
    }

    private fun writeMoments(released: Double) {
        val asked = (kinds + "old-connection").joinToString(",") { "\"$it\"" }
        val closed = listOf("tun", "switch", "engdead", "hevdead", "restart", "again", "server")
        val through = mapOf("tun" to ""","through":["http","sni","tcp"]""")
        val moments = listOf("""{"name":"ctl","rule":"control"}""", """{"name":"connect","rule":"noted"}""") +
            closed.map { """{"name":"$it","rule":"closed","kinds":[$asked]${through[it].orEmpty()}}""" } +
            """{"name":"after","rule":"control","start":$released}"""
        Files.writeString(out.resolve("moments.json"), """{"moments":[${moments.joinToString(",")}]}""")
        Files.writeString(
            out.resolve("moments-proxy.json"),
            """{"moments":[{"name":"pctl","rule":"control"},""" +
                """{"name":"proxy","rule":"closed","kinds":["http"],"through":["http"]},""" +
                """{"name":"pafter","rule":"control"}]}""",
        )
        val known = closed.map { """{"kind":"lan","moment":"$it","why":"the local network stays reachable"}""" }
        Files.writeString(out.resolve("known.json"), "[${known.joinToString(",")}]")
    }
}
