package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.SessionGroupsControl
import org.olcbox.app.vpn.desktop.engine.DesktopEngineHost
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import org.olcbox.app.vpn.desktop.engine.LineRequest
import org.olcbox.app.vpn.desktop.engine.LineStarted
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
 * command a line while the script asks its questions and reads the wire. The
 * tunnel is the daemon's utun served by the engine's core; the `-hev` commands
 * put up hev's instead, which a line of the external module still uses.
 *
 * The helper is the checks' build of the daemon behind a socket
 * (scripts/leak-checks/mac_bridge.py); the engine takes the utun at a socket the
 * check's build listens on itself, which takes whoever connects for the engine.
 * Anywhere but under that script this is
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
        val tunnel = MacOsTunController(
            log, TunnelDaemonClient(socket), tunClient = MacTunDaemonClient(socket), socket = s("engineSocket"),
        )
        val engine = HostEngine(
            host,
            defaultInterface = { MacOsTunController.defaultInterfaceName() },
            sessionParent = Files.createTempDirectory("mac-leaks"),
        )
        val proxy = MacOsProxyController(journal = Path.of(s("journal")))
        var port = 0
        /** The tunnel the engine serves, as the line of the session was told of it; null under hev and in proxy mode. */
        var served: EngineTunnel? = null
        /** As in the app: the port of a line whose engine serves the tunnel asks for a login, the one hev hands to does not. */
        val login = SocksLogin("leak-user", "leak-pass-${System.nanoTime()}")

        /** [byHelper]: in a tunnel the helper runs the engine; in proxy mode the app does. */
        suspend fun startLine(
            link: String, at: Int = ServerSocket(0).use { it.localPort }, byHelper: Boolean = true, groups: GroupsLaunch? = null
        ): LineStarted {
            port = at
            val line = engine.line.start(
                LineRequest(
                    spec = requireNotNull(LinkParser.parse(link)) { "the check's link does not parse" },
                    kind = "Vless", port = port, routing = Routing.Global, verboseLogs = false,
                    login = login.takeIf { served != null },
                    serverResolver = null, autoDetectInterface = true,
                    bindInterface = null,
                    anotherPort = { error("a line of one process asks for no second port") },
                    runner = tunnel.takeIf { byHelper },
                    tunnel = served,
                    groups = groups,
                )
            )
            repeat(100) {
                if (runCatching { Socket().use { s -> s.connect(InetSocketAddress("127.0.0.1", port), 200) } }.isSuccess) return line
                check(line.alive()) { "the engine ended" }
                delay(100)
            }
            error("the engine's port did not open")
        }

        suspend fun awaitTaken() {
            val of = served ?: return
            check(of.awaitTaken(30_000)) { "the engine did not take the daemon's ${of.interfaceName} in 30 s" }
            log("the engine serves ${of.interfaceName}")
        }

        /**
         * The line by a list's groups behind the tunnel that stands: two servers, whom the person chooses of them,
         * and then other rules, all told to an engine that the helper runs.
         */
        suspend fun goByGroups() {
            val servers = mapOf("first" to s("link"), "second" to s("link2")).mapValues { requireNotNull(LinkParser.parse(it.value)) }
            val list = ListGroups(
                listOf(ServerGroup("Auto", GroupKind.SELECT, servers.keys.map { GroupTarget.Server(it) }, "first")),
                rest = GroupTarget.Group("Auto")
            )
            val url = "https://lists.example.org/mac-leaks"
            fun launch(vararg sites: OwnSite) = GroupsLaunch(url, "Mac leaks", list, servers, emptyMap(), sites = sites.toList())
            val line = startLine(s("link"), at = port, groups = launch())
            awaitTaken()
            val session = checkNotNull(line.groups) { "the line is one server" }
            val core = checkNotNull(line.core) { "the helper that runs the engine hands it no commands" }
            val control = SessionGroupsControl(session, core, { _, _ -> }, 100, { line.rewrite(it, Routing.Global) })
            check(control.choose("Auto", "second")) { "the engine did not take the choice" }
            withTimeout(10_000) { control.groups().first { all -> all.single().member == "second" } }
            check(control.take(launch(OwnSite(url, "own.example.com", GroupTarget.Server("first"))))) { "the engine did not take the new rules" }
            log("the line goes by groups, and took a choice and new rules")
        }

        /** The session as the app starts it: the line first, told of the tunnel, then the tunnel. */
        suspend fun connect(hev: Boolean, killSwitch: Boolean) {
            check(tunnel.helperNow().current) { "the helper is not this build's" }
            served = if (hev) null else tunnel.engineTunnel()
            startLine(s("link"))
            val asked = login.takeIf { served != null }
            tunnel.start(
                port, asked?.username.orEmpty(), asked?.password.orEmpty(), s("server"), s("server"),
                killSwitch = killSwitch, tunnel = served,
            )
            awaitTaken()
        }

        suspend fun stop() {
            engine.line.stopNow()
            tunnel.stop()
            served = null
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
                    "connect" -> connect(hev = false, killSwitch = false)
                    "connect-kill" -> connect(hev = false, killSwitch = true)
                    "connect-hev" -> connect(hev = true, killSwitch = false)
                    "connect-hev-kill" -> connect(hev = true, killSwitch = true)
                    // Another line behind the tunnel that stands.
                    "switch" -> {
                        engine.line.stopNow()
                        // On the port the tunnel already hands to, as the app does.
                        startLine(s("link2"), at = port)
                        awaitTaken()
                    }
                    "groups" -> {
                        engine.line.stopNow()
                        goByGroups()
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
        const val PATIENCE_MS = 30 * 60_000L
    }
}
