package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assume
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.vpn.desktop.engine.DesktopEngineHost
import org.olcbox.app.vpn.desktop.engine.LineRequest
import org.olcbox.app.vpn.desktop.engine.SessionHooks
import org.olcbox.app.vpn.desktop.engine.host.HostEngine
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The app's side of scripts/desktop-checks/linux-leaks.sh: the engine and the
 * controller as the app runs them, with the kill switch, standing still at
 * each step while the script asks its questions and reads the wire. Anywhere
 * else it is skipped.
 */
class LinuxTunLeakTest {
    @Test
    fun theTunnelStandsWhileTheCheckAsks(): Unit = runBlocking {
        val work = System.getenv("LINUX_LEAKS_WORK")?.let(::File)
        Assume.assumeTrue("set by scripts/desktop-checks/linux-leaks.sh", work != null)
        requireNotNull(work)
        val engineBinary = Path.of(System.getenv("GHOSTLANE_ENGINE_BINARY"))
        System.setProperty("olcbox.appDataDir", System.getenv("LINUX_LEAKS_APP_DATA"))
        val links = File(work, "links").readLines().filter { it.isNotBlank() }
        val sessions = Files.createTempDirectory("linux-tun-leak")
        val taken = java.util.concurrent.atomic.AtomicBoolean()
        val host = DesktopEngineHost(
            log = { println(it) },
            windowsTunOutput = {},
            session = object : SessionHooks {
                override fun lineDied(what: String) = println("the line died: $what")
                override fun wayOutChanged(interfaceName: String?) = println("the way out changed: $interfaceName")
                override fun tunnelTaken(now: Boolean) {
                    taken.set(now)
                }
            },
        )
        val login = SocksLogin("leak-user", "leak-pass-${System.nanoTime()}")
        val port = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val controller = LinuxTunController(addLog = { println(it) })
        var engine: HostEngine? = null
        var process: Process? = null

        suspend fun startLine(link: String): HostEngine {
            val started = HostEngine(host, binary = { engineBinary }, sessionParent = sessions)
            engine = started
            val result = started.line.start(
                LineRequest(
                    spec = assertNotNull(LinkParser.parse(link), "the check's link does not parse"),
                    kind = "Vless",
                    port = port,
                    routing = Routing.Global,
                    verboseLogs = false,
                    login = login,
                    serverResolver = null,
                    autoDetectInterface = true,
                    bindInterface = null,
                    anotherPort = { error("a line of one process asks for no second port") },
                    tunnel = LinuxTunController.TUN_NAME,
                )
            )
            println(result.said)
            var open = false
            repeat(200) {
                if (!open) {
                    open = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) } }.isSuccess
                    if (!open) delay(100)
                }
            }
            assertTrue(open, "the engine's port did not open")
            return started
        }

        suspend fun stand(step: String) {
            File(work, "$step.ready").createNewFile()
            val go = File(work, "$step.go")
            var waited = 0
            while (!go.exists() && !File(work, "abort").exists() && waited < 6_000) {
                delay(100)
                waited++
            }
            assertTrue(go.exists(), "the check did not let $step go on")
        }

        try {
            startLine(links[0])
            val uid = assertNotNull(LinuxTunController.userOf(Files.readString(Path.of("/proc/self/status"))))
            process = controller.startForEngine(
                LinuxTunController.EngineTunnel(uid) { taken.get() },
                port,
                killSwitch = true,
            )
            stand("up")
            engine?.line?.stopNow()
            startLine(links[1])
            stand("switched")
            // The check killed the engine and took the interface away: the app lets root's program go
            // and keeps the block.
            assertTrue(controller.engineLost(process), "the interface is gone")
            var waited = 0
            while (process.isAlive && waited < 100) {
                delay(100)
                waited++
            }
            assertTrue(controller.holdAfterTunDeath(wanted = true), "the block is kept after the tunnel's death")
            controller.stop(process)
            stand("held")
            controller.endHold()
            controller.stop(null)
            stand("released")
        } finally {
            runCatching { engine?.line?.stopNow() }
            runCatching { controller.endHold() }
            runCatching { controller.stop(process) }
            sessions.toFile().deleteRecursively()
        }
    }
}
