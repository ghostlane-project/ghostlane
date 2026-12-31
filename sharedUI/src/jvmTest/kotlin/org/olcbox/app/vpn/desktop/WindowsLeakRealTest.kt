package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.runBlocking
import org.junit.Assume
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import org.olcbox.app.vpn.desktop.engine.host.HostEvent
import org.olcbox.app.vpn.desktop.engine.host.HostEvents
import org.olcbox.app.vpn.desktop.engine.host.HostProcess
import org.olcbox.app.vpn.desktop.engine.host.HostSession
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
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
 * real controller, the real hold and the real engine are used, and the tunnel
 * is started as the app starts it: one run of the engine keeps the adapter and
 * the session's run serves it. A short round at the end does the same with
 * hev, which a line of the external module still uses. Only the far side is a
 * sink on this machine. With WINDOWS_LEAK_WITHOUT_HOLD=1 the hold is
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
    /**
     * The tunnel's programs in a folder of their own, with wintun.dll beside them: the one folder the
     * journal takes a program from. The app has the engine and hev in one such folder too.
     */
    private val programs: Path by lazy {
        val folder = Files.createDirectories(out.resolve("tun-programs")).toAbsolutePath()
        val hevOut = Path.of(need("HEV_OUT"))
        val files = mapOf(
            "ghostlane-engine.exe" to Path.of(need("GHOSTLANE_ENGINE")),
            "hev.exe" to hevOut.resolve("hev.exe"),
            "wintun.dll" to hevOut.resolve("wintun.dll"),
        )
        files.forEach { (name, from) -> Files.copy(from, folder.resolve(name), StandardCopyOption.REPLACE_EXISTING) }
        folder
    }
    private val engineProgram: Path by lazy { programs.resolve("ghostlane-engine.exe") }
    private val journal by lazy { WindowsTunJournal(out.resolve("windows-tun.json")) { programs.toString() } }
    private val hold = if (withoutHold) null else WindowsTrafficHold({ println("hold: $it") })
    private val controller by lazy { WindowsTunController({ println("tun: $it") }, journal, hold) }
    private var engine: HostProcess? = null
    /** What the session's runs of the engine say of the adapter. */
    private val tunnel = EngineTunnel(WindowsTunController.ADAPTER)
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
        runCatching { engine?.stop() }
        holder?.destroyForcibly()
        runCatching { runBlocking { controller.sweep() } }
    }

    /** A step, on the console and in a file the script prints whatever Gradle shows. */
    private fun say(what: String) {
        println("leaks: $what")
        runCatching {
            Files.writeString(out.resolve("steps.log"), "$run: $what\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND)
        }
    }

    /**
     * The check's core. Everything that is not the check's own goes on directly, so that the runner keeps its
     * connection. With [served] it has the `tun` inbound and answers the tunnel's names as the app's core
     * does, with made-up addresses; what the runner's programs ask for is then dialed by name. Every name
     * the core looks up goes to a resolver it reaches itself, outside the tunnel (`https+local`, which is
     * bound like its other sockets): the system's resolver would be asked inside the tunnel, and would
     * answer with a made-up address again.
     */
    private fun core(port: Int, served: Boolean): String {
        val sink = """"outboundTag":"sink","type":"field""""
        val sniffing = """"sniffing":{"enabled":true,"destOverride":["http","tls","quic"],"routeOnly":true}"""
        val fake = if (served) ""","fakeIp":{"enabled":true,"ipv4Pool":"198.18.0.0/15"}""" else ""
        val names = if (!served) "" else
            """{"type":"field","inboundTag":["in","tun"],"network":"tcp,udp","port":53,"outboundTag":"dns-out"},"""
        val dnsOut = if (!served) "" else
            """,{"tag":"dns-out","protocol":"dns","settings":{"rules":[{"action":"return","qType":65,"rCode":5},""" +
                """{"action":"forward","qType":"2-27,29-64,66-65535","address":"1.1.1.1","port":53,"outboundTag":"sink"}]}}"""
        val socks = """{"tag":"in","protocol":"socks","listen":"127.0.0.1","port":$port,"settings":{"udp":true},$sniffing}"""
        val inbounds = if (served) """$socks,{"tag":"tun","protocol":"tun",$sniffing}""" else socks
        return """{"log":{"loglevel":"warning","access":"none"},""" +
            """"dns":{"queryStrategy":"UseIPv4","servers":["https+local://8.8.4.4/dns-query"]$fake},""" +
            """"inbounds":[$inbounds],""" +
            """"outbounds":[{"tag":"direct","protocol":"freedom"},""" +
            """{"tag":"sink","protocol":"freedom","settings":{"redirect":"127.0.0.1:0"}}$dnsOut],""" +
            """"routing":{"domainStrategy":"AsIs","rules":[$names""" +
            """{$sink,"domain":["domain:example.com"]},""" +
            """{$sink,"ip":["198.51.100.0/24","203.0.113.0/24","192.0.2.0/24","2001:db8::/32","1.1.1.1/32",""" +
            """"100.64.0.0/10","198.18.0.0/15"]},""" +
            """{$sink,"port":"53,853"}]}}"""
    }

    /**
     * ghostlane-engine as the app runs it, on [port] (0: any), its sockets held to [wayOut]. With [served]
     * the session names the tunnel, and the run's events tell [tunnel] whether it has the adapter.
     */
    private fun startEngine(wayOut: String, port: Int, served: Boolean = true): Int {
        val heard = if (served) tunnel.newRun() else null
        val errors = out.resolve("engine.err")
        val log = { text: String ->
            say("engine: $text")
            runCatching { Files.writeString(errors, "$text\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND) }
            Unit
        }
        val process = HostProcess.run(
            engineProgram,
            HostSession.text(core(port, served), bind = wayOut, tunnel = tunnel.takeIf { served }),
            onEvent = { event: HostEvent ->
                heard?.invoke(event)
                HostEvents.logLine(event)?.let(log)
                if (event is HostEvent.Ended) log("ended: ${event.reason.word} ${event.message.orEmpty()}")
            },
            onStderr = log,
            parent = out,
        )
        engine = process
        val start = process.awaitStart(30_000)
        check(start is HostProcess.Start.Ready) {
            "the engine did not get ready in 30 s ($start): see engine.err"
        }
        val address = start.inbounds.firstOrNull { it.tag == "in" }?.address
            ?: error("the engine named no address for its port: ${start.inbounds}")
        say("the engine is ready on $address" + if (served) ", its session naming the tunnel" else ", with no tunnel")
        return address.substringAfterLast(':').toInt()
    }

    private fun killEngine() {
        val process = engine ?: return
        say("killing the session's engine")
        process.child.destroyForcibly().waitFor(10, TimeUnit.SECONDS)
        process.stop()
        tunnel.lost()
        engine = null
    }

    /** A later run of the engine takes the adapter that stayed. */
    private fun awaitTaken(after: String) = runBlocking {
        check(tunnel.awaitTaken(30_000)) { "$after, the new engine did not take the adapter in 30 s: see engine.err" }
        say("$after, the engine has the adapter")
    }

    /** Ends the program the journal names as the tunnel's, which keeps the adapter. */
    private fun killTunnelProgram(what: String) {
        val pid = journal.read()?.programPid ?: error("the journal names no program for the $what")
        val process = ProcessHandle.of(pid).orElse(null) ?: error("the $what (pid $pid) is gone before the check killed it")
        say("killing the $what (pid $pid)")
        process.destroyForcibly()
        process.onExit().get(10, TimeUnit.SECONDS)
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
        say("moment $moment")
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

    /** The plan the app makes: the core's tunnel where [served], hev's where not. */
    private fun plan(port: Int, server: HeldServer? = null, served: Boolean = true): WindowsTunPlan = WindowsTunPlan(
        socksPort = port,
        engine = tunnel.takeIf { served },
        spared = listOfNotNull(server?.address),
        holdPrograms = listOf(engineProgram.toString(), ProcessHandle.current().info().command().orElseThrow()) +
            // The runner's own programs, so that the job is not lost. In the check's plan only.
            need("LEAK_RUNNER").split(';').filter { it.isNotBlank() },
        servers = listOfNotNull(server),
    )

    @Test fun nothingLeavesBesideTheTunnel() = runBlocking {
        Assume.assumeTrue(on)
        val hev = programs.resolve("hev.exe")
        val way = controller.physicalRoute().alias
        say("the way out is $way")

        startHolder()
        say("moment ctl")
        mark("ctl")
        ask("ctl")
        browsers("ctl")

        val port = startEngine(way, 0)
        var connecting = true
        val meanwhile = thread { while (connecting) ask("connect") }
        say("starting the tunnel as the app does")
        controller.startTunnel(engineProgram, plan(port))
        check(withoutHold || (hold!!.holds && !controller.holdRefused)) { "the hold was refused: see the log" }
        check(tunnel.taken) { "the tunnel came up and the engine does not say it has the adapter" }
        connecting = false
        meanwhile.join()
        Thread.sleep(3_000)

        closed("tun")
        browsers("tun")

        killEngine()
        closed("switch")
        startEngine(way, port)
        awaitTaken("after the switch")
        ask("switch")

        killEngine()
        closed("engdead")
        startEngine(way, port)
        awaitTaken("after the engine's death")

        killTunnelProgram("program that keeps the adapter")
        closed("holderdead")

        controller.stopTunnel()
        closed("restart")

        controller.startTunnel(engineProgram, plan(port))
        Thread.sleep(3_000)
        closed("again")

        // A server another program takes the line's connections to: it alone gets a way past.
        controller.stopTunnel()
        controller.startTunnel(engineProgram, plan(port, HeldServer(need("LEAK_SERVER"), 443, udp = false)))
        Thread.sleep(3_000)
        closed("server")

        // hev, for a line with no core: the engine serves no tunnel then, hev hands it what it reads.
        controller.stopTunnel()
        killEngine()
        startEngine(way, port, served = false)
        say("starting hev's tunnel")
        controller.startTunnel(hev, plan(port, served = false))
        Thread.sleep(3_000)
        closed("hevup")
        killTunnelProgram("hev")
        closed("hevdead")

        // A system resolver asks an unanswered name again for some seconds.
        Thread.sleep(15_000)
        say("stopping the tunnel and releasing the hold")
        controller.stopTunnel()
        // What the old connection says again from here on is what was held back.
        val released = System.currentTimeMillis() / 1000.0
        hold?.release()
        killEngine()
        say("moment after")
        mark("after")
        ask("after")

        proxyMode(way)
        writeMoments(released)
        say("every moment was asked")
    }

    private val PROXY_ASKED = "asked-proxy.jsonl"

    /** The system proxy mode: only the programs that read the setting are its matter, and their names. */
    private suspend fun proxyMode(way: String) {
        val http = listOf("http")
        ask("pctl", PROXY_ASKED, http)
        browsers("pctl", PROXY_ASKED, listOf("wininet"))
        val port = startEngine(way, 0, served = false)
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
        val closed = listOf("tun", "switch", "engdead", "holderdead", "restart", "again", "server", "hevup", "hevdead")
        val arrived = ""","through":["http","sni","tcp"]"""
        val through = mapOf("tun" to arrived, "hevup" to arrived)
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
