package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.Routing
import org.olcbox.app.vpn.desktop.engine.DesktopEngineHost
import org.olcbox.app.vpn.desktop.engine.LineRequest
import org.olcbox.app.vpn.desktop.engine.SessionHooks
import org.olcbox.app.vpn.desktop.engine.host.HostEngine
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test

/**
 * The app's side of the Mac's leak check (scripts/leak-checks/mac.sh): its own
 * tunnel controller, its own engine start and its own proxy mode, driven one
 * command a line while the script asks its questions and reads the wire.
 *
 * The helper is the checks' build of the daemon behind a socket
 * (scripts/leak-checks/mac_bridge.py). Anywhere but under that script this is
 * skipped.
 */
class MacLeakDriverTest {
    private val log: (String) -> Unit = { println(it) }

    @Test
    fun doesWhatTheCheckAsks(): Unit = runBlocking {
        val config = System.getenv(CONFIG_ENV)
        Assume.assumeTrue("set by scripts/leak-checks/mac.sh", !config.isNullOrBlank())
        val c = Json.parseToJsonElement(File(config!!).readText()).jsonObject
        fun s(name: String) = c.getValue(name).jsonPrimitive.content
        val socket = Path.of(s("socket"))
        val commands = File(s("commands"))
        val replies = File(s("replies"))

        val host = DesktopEngineHost(
            log = log,
            windowsTunOutput = {},
            session = object : SessionHooks {
                override fun lineDied(what: String) = log("line died: $what")
                override fun wayOutChanged(interfaceName: String?) {}
            },
        )
        val tunnel = MacOsTunController(log, TunnelDaemonClient(socket), tunClient = MacTunDaemonClient(socket))
        val engine = HostEngine(
            host,
            defaultInterface = { MacOsTunController.defaultInterfaceName() },
            sessionParent = Files.createTempDirectory("mac-leaks"),
        )
        val proxy = MacOsProxyController(journal = Path.of(s("journal")))
        var port = 0

        /** [byHelper]: in a tunnel the helper runs the engine; in proxy mode the app does. */
        suspend fun startLine(link: String, at: Int = ServerSocket(0).use { it.localPort }, byHelper: Boolean = true) {
            port = at
            val line = engine.line.start(
                LineRequest(
                    spec = requireNotNull(LinkParser.parse(link)) { "the check's link does not parse" },
                    kind = "Vless", port = port, routing = Routing.Global, verboseLogs = false, login = null,
                    serverResolver = null, autoDetectInterface = true,
                    bindInterface = null,
                    anotherPort = { error("a line of one process asks for no second port") },
                    runner = tunnel.takeIf { byHelper },
                )
            )
            repeat(100) {
                if (runCatching { Socket().use { s -> s.connect(InetSocketAddress("127.0.0.1", port), 200) } }.isSuccess) return
                check(line.alive()) { "the engine ended" }
                delay(100)
            }
            error("the engine's port did not open")
        }

        suspend fun startTunnel(killSwitch: Boolean) {
            tunnel.start(port, "", "", s("server"), s("server"), killSwitch = killSwitch)
        }

        suspend fun stop() {
            engine.line.stopNow()
            tunnel.stop()
        }

        var done = 0
        val until = System.currentTimeMillis() + PATIENCE_MS
        while (System.currentTimeMillis() < until) {
            val asked = if (commands.exists()) commands.readLines() else emptyList()
            if (asked.size <= done) {
                delay(200)
                continue
            }
            val command = asked[done++].trim()
            val outcome = runCatching {
                when (command) {
                    "connect", "connect-kill" -> {
                        check(tunnel.helperNow().current) { "the helper is not this build's" }
                        startLine(s("link"))
                        startTunnel(killSwitch = command == "connect-kill")
                    }
                    // Another line behind the tunnel that stands.
                    "switch" -> {
                        engine.line.stopNow()
                        // On the port the tunnel already hands to, as the app does.
                        startLine(s("link2"), at = port)
                    }
                    "stop" -> stop()
                    "proxy-on" -> {
                        startLine(s("link"), byHelper = false)
                        proxy.enable(DesktopProxyTarget("http://127.0.0.1:${PacServer.PAC_PORT}/proxy.pac", "127.0.0.1", port))
                    }
                    "proxy-off" -> {
                        proxy.restore()
                        engine.line.stopNow()
                    }
                    "end" -> Unit
                    else -> error("no such command")
                }
            }
            replies.appendText(
                outcome.fold({ "done $command\n" }, { "fail $command ${it.message?.lineSequence()?.first()}\n" })
            )
            if (command == "end") break
        }
        engine.line.stopNow()
    }

    private companion object {
        const val CONFIG_ENV = "GHOSTLANE_MAC_LEAKS"
        const val PATIENCE_MS = 20 * 60_000L
    }
}
