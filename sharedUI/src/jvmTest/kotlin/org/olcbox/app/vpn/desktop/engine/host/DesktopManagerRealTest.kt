package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume
import org.olcbox.app.data.datasource.LocationsDataSource
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.net.LocationKind
import org.olcbox.app.vpn.DesktopVpnManager
import org.olcbox.app.vpn.VpnStatus
import org.olcbox.app.vpn.desktop.DesktopNativeAssets
import org.olcbox.app.vpn.desktop.LinuxTunController
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import java.io.File
import java.net.Authenticator
import java.net.PasswordAuthentication
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * E2E: a session started through the app's own manager. The other desktop
 * checks run HostEngine, HostProcess or LinuxTunController by hand; this one
 * builds a [DesktopVpnManager] over a store that holds one VLESS REALITY
 * Vision location, with the default engine factory, and presses Connect and
 * Disconnect as the screen does; in between, another location, whose server
 * is named by a hostname.
 *
 * Run by scripts/desktop-checks/manager.sh (rust-desktop.yml's Linux leg),
 * which makes the namespaces, builds hev, starts the far side (DNS, an HTTP
 * origin, the exit check at 1.1.1.1, Xray 26.4.25) and writes what this test
 * reads into the file [CHECK_ENV] names. Anywhere else the test is skipped,
 * and the script fails a run in which it was skipped or did not run.
 */
class DesktopManagerRealTest {
    private class Check(
        val engine: String,
        val hev: String,
        val link: String,
        val namedLink: String,
        val name: String,
        val appData: String,
        val logs: File,
        val xrayAccess: File,
        val outcomes: File,
    ) {
        companion object {
            fun read(file: File): Check {
                val o = Json.parseToJsonElement(file.readText()).jsonObject
                fun s(name: String) = o.getValue(name).jsonPrimitive.content
                return Check(
                    engine = s("engine"),
                    hev = s("hev"),
                    link = s("link"),
                    namedLink = s("named_link"),
                    name = s("name"),
                    appData = s("app_data"),
                    logs = File(s("logs")),
                    xrayAccess = File(s("xray_access")),
                    outcomes = File(s("outcomes")),
                )
            }
        }
    }

    @Test
    fun theManagerConnectsFetchesInBothModesAndLeavesNothing(): Unit = runBlocking {
        val file = System.getenv(CHECK_ENV)
        Assume.assumeTrue("set by scripts/desktop-checks/manager.sh", !file.isNullOrBlank())
        val check = Check.read(File(requireNotNull(file)))
        System.setProperty("olcbox.appDataDir", check.appData)
        // The exit check's certificate is this run's own: the script gives this JVM a trust store that holds it.
        assertTrue(
            System.getProperty("javax.net.ssl.trustStore").orEmpty().endsWith("trust.p12"),
            "the JVM trusts the exit check's certificate: ${System.getProperty("javax.net.ssl.trustStore")}"
        )

        val before = rpFilter()
        val left = leftovers()
        assertTrue(left.isEmpty(), "the check began over what another run left: $left")
        assertTrue(ours(check).isEmpty(), "no engine or hev stands before the session: ${ours(check)}")

        val store = object : LocationsDataSource {
            private var bundle = LocationBundleV4()
            override suspend fun loadLocationBundle(): LocationBundleV4 = bundle
            override suspend fun saveLocationBundle(bundle: LocationBundleV4) { this.bundle = bundle }
            override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
            override suspend fun loadLegacyActiveLocationId(): String? = null
        }
        val repository = LocationsRepositoryImpl(store)
        repository.saveLocation(
            "e2e-manager",
            LocationConfig(name = "e2e line", kind = LocationKind.Vless, rawLink = check.link),
        )

        // The default engine factory: nothing here names an engine.
        val manager = DesktopVpnManager(repository)
        try {
            manager.startVpn()
            val reached = waitUntil(CONNECT_MS) {
                manager.status.value is VpnStatus.Connected || manager.status.value is VpnStatus.Error
            }
            val status = manager.status.value
            assertTrue(reached && status is VpnStatus.Connected, "the manager connected: $status\n${logs(manager)}")
            assertTrue(manager.isConnected.value, "isConnected says so")

            // The engine the manager started is the program of this run's pin, and serves the tunnel itself.
            val running = ours(check)
            assertTrue(
                running.any { it.contains(File(check.engine).name) } && hevs(check).isEmpty(),
                "the session runs ghostlane-engine and no hev: $running\n${logs(manager)}"
            )
            assertTrue(
                logs(manager).contains("connected"),
                "the manager says it connected: ${logs(manager)}"
            )

            // The proxy mode: the session's own SOCKS listener, the one the app fetches through.
            val listener = assertNotNull(manager.subscriptionFetchProxy(), "a connected session has its listener")
            // Beside a tunnel the engine serves, the listener demands the session's own login.
            assertTrue(listener.username.isNotBlank() && listener.password.isNotBlank(), "the listener has a login")
            val viaProxy = fetchThroughSocks(listener, ORIGIN, "/mgr/proxy")
            assertTrue(page(viaProxy), "a page through the session's SOCKS listener: $viaProxy\n${logs(manager)}")
            val proxySeen = requests(check, "/mgr/proxy")
            assertTrue(
                proxySeen.isNotEmpty() && OUT4 !in proxySeen,
                "the origin saw the proxy fetch from the far side alone: $proxySeen"
            )

            // The tun mode: a program that knows of no proxy, its traffic taken by the tun.
            val viaTun = fetchPage(ORIGIN, "/mgr/tun")
            assertTrue(page(viaTun), "a page through the tun: $viaTun\n${logs(manager)}")
            val tunSeen = requests(check, "/mgr/tun")
            assertTrue(
                tunSeen.isNotEmpty() && OUT4 !in tunSeen,
                "the origin saw the tun fetch from the far side alone: $tunSeen"
            )
            assertTrue(
                waitUntil(3_000) { ORIGIN in lineCarried(check) },
                "the line carried both: ${check.xrayAccess.readText().takeLast(1500)}"
            )

            // A meeting room is picked, and the services are on: none of it goes by the room, whose line no one here
            // answers, but by the servers there are; and that behind the tunnel that stands, as another location does.
            repository.saveLocation(
                "e2e-room",
                LocationConfig(name = "e2e room", kind = LocationKind.Olcrtc, id = "no-such-room", key = "0".repeat(64)),
            )
            repository.setActiveLocationId("e2e-room")
            repository.changeSubscriptionSettings { it.copy(services = ServiceRoutes(on = true)) }
            val tunnel = interfaceIndex()
            assertNotNull(tunnel, "the tunnel's interface stands")
            manager.startVpn()
            assertTrue(
                waitUntil(CONNECT_MS) { manager.status.value is VpnStatus.Connected && manager.groupsControl.value?.byServices == true },
                "by the services with a room picked: ${manager.status.value}, ${manager.groupsControl.value}\n${logs(manager)}"
            )
            val viaServices = fetchPage(PUBLIC_ORIGIN, "/mgr/services")
            assertTrue(page(viaServices), "a page through the tun and the services' server: $viaServices\n${logs(manager)}")
            val servicesSeen = requests(check, "/mgr/services")
            assertTrue(servicesSeen.isNotEmpty() && OUT4 !in servicesSeen, "the origin saw it from the far side alone: $servicesSeen")
            val near = fetchPage(ORIGIN, "/mgr/near")
            assertTrue(page(near), "a page of a local network, whose addresses go directly by the services: $near\n${logs(manager)}")
            assertEquals(listOf(OUT4), requests(check, "/mgr/near").distinct(), "and it leaves by the way out")
            repository.changeSubscriptionSettings { it.copy(services = ServiceRoutes()) }

            // Another location inside the session: the interface stays, and the core answers every name with an address it
            // made up. This one's server is named, so its name has to be asked for beside the tunnel.
            repository.saveLocation(
                "e2e-named",
                LocationConfig(name = "e2e named line", kind = LocationKind.Vless, rawLink = check.namedLink),
            )
            repository.setActiveLocationId("e2e-named")
            assertEquals(emptyList(), asksFor(check.name, check), "nobody asked for the name before")
            manager.startVpn()
            assertTrue(
                waitUntil(30_000) { Regex("Changing to the selected location behind the").findAll(logs(manager)).count() == 2 },
                "the new location is taken behind the tunnel that stands\n${logs(manager)}"
            )
            val again = waitUntil(CONNECT_MS) { manager.status.value is VpnStatus.Connected && manager.groupsControl.value == null }
            assertTrue(again, "the manager connected the named server: ${manager.status.value}\n${logs(manager)}")
            val viaNamed = fetchPage(ORIGIN, "/mgr/named")
            assertTrue(page(viaNamed), "a page through the tun and the named server's line: $viaNamed\n${logs(manager)}")
            val namedSeen = requests(check, "/mgr/named")
            assertTrue(namedSeen.isNotEmpty() && OUT4 !in namedSeen, "the origin saw it from the far side alone: $namedSeen")
            assertEquals(tunnel, interfaceIndex(), "the tunnel was not taken down for it")
            assertEquals(
                listOf(OUT4), asksFor(check.name, check).distinct(),
                "the server's name reached the network's resolver, beside the tunnel"
            )

            val rules = leftovers()
            assertTrue(rules.any { "lookup ${LinuxTunController.ROUTE_TABLE}" in it }, "the tunnel's rules stand while it is up: $rules")

            manager.stopVpn()
            val stopped = waitUntil(STOP_MS) { manager.status.value is VpnStatus.Disconnected }
            assertTrue(stopped, "the manager disconnected: ${manager.status.value}\n${logs(manager)}")
            assertTrue(!manager.isConnected.value, "isConnected says no")

            assertTrue(waitUntil(10_000) { ours(check).isEmpty() }, "no engine or hev is left: ${ours(check)}\n${logs(manager)}")
            val standing = leftovers()
            assertTrue(standing.isEmpty(), "the stop left $standing\n${logs(manager)}")
            val after = rpFilter()
            val changed = before.filter { (name, value) -> after[name] != null && after[name] != value }
            assertTrue(changed.isEmpty(), "rp_filter is not back: ${changed.map { (name, value) -> "$name $value -> ${after[name]}" }}")
            val back = fetchPage(ORIGIN, "/mgr/after")
            assertTrue(page(back), "the machine's own way is back: $back")
            assertEquals(listOf(OUT4), requests(check, "/mgr/after").distinct(), "and it leaves by the way out")
            check.outcomes.appendText(
                "the manager connected a VLESS line (default engine, ghostlane-engine and hev running); a page by its SOCKS " +
                    "listener and one through the tun, both from the far side's address; another location, its server " +
                    "named by a hostname, came up behind the same tunnel; its stop left no rule, route, " +
                    "device, process or rp_filter change\n"
            )
        } finally {
            runCatching { manager.close() }
            println(logs(manager))
        }
    }

    // ---- what the namespace says ------------------------------------------------

    private fun logs(manager: DesktopVpnManager): String = manager.logs.value.takeLast(60).joinToString("\n")

    private fun cmd(vararg command: String): String {
        val process = ProcessBuilder(*command).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        process.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)
        return out
    }

    private fun routes(family: String): List<String> =
        cmd("ip", family, "route", "show", "table", LinuxTunController.ROUTE_TABLE).lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("Error") && !it.startsWith("Dump terminated") }

    /** What of a tunnel is in the namespace: rules, routes of its table, its devices. Empty when nothing is. */
    private fun leftovers(): List<String> = buildList {
        for (family in listOf("-4", "-6")) {
            cmd("ip", family, "rule", "show").lines()
                .filter { "lookup ${LinuxTunController.ROUTE_TABLE}" in it || "uidrange 0-0" in it }
                .forEach { add("ip $family rule: ${it.trim()}") }
            routes(family).forEach { add("ip $family route in ${LinuxTunController.ROUTE_TABLE}: $it") }
        }
        for (name in listOf(LinuxTunController.TUN_NAME, LinuxTunController.KILL_SWITCH_DEVICE)) {
            if (File("/sys/class/net/$name").exists()) add("device $name")
        }
    }

    /** Every interface's rp_filter but the tunnel's own devices'. */
    private fun rpFilter(): Map<String, String> =
        File("/proc/sys/net/ipv4/conf").listFiles().orEmpty()
            .filter { it.name != LinuxTunController.TUN_NAME && it.name != LinuxTunController.KILL_SWITCH_DEVICE }
            .associate { it.name to File(it, "rp_filter").readText().trim() }

    /** The engine's file name, and hev's under the name the manager stages its copy by (`hev-socks5-tunnel-linux-<arch>`). */
    private fun programs(check: Check): Set<String> =
        setOf(File(check.engine).name, File(check.hev).name, DesktopNativeAssets.hevSocks5TunnelFileName())

    private val assignment = Regex("^[A-Za-z_][A-Za-z0-9_]*=.*", RegexOption.DOT_MATCHES_ALL)

    /** The command lines of the processes of the engine's program and of hev (under the sudo that runs it). */
    private fun ours(check: Check): List<String> = running(programs(check)).values.toList()

    /** The number the kernel gave the tunnel's interface: another one once it has been made again. */
    private fun interfaceIndex(): String? =
        File("/sys/class/net/${LinuxTunController.TUN_NAME}/ifindex").takeIf { it.exists() }?.readText()?.trim()

    /** The processes of hev, by their numbers. */
    private fun hevs(check: Check): Set<String> = running(programs(check) - File(check.engine).name).keys

    /** The processes of [programs]: number to command line. */
    private fun running(programs: Set<String>): Map<String, String> =
        File("/proc").listFiles().orEmpty()
            .filter { it.name.all(Char::isDigit) }
            .mapNotNull { process ->
                runCatching { File(process, "cmdline").readBytes().decodeToString().split('\u0000') }.getOrNull()
                    ?.let { process.name to it }
            }
            // An argument that is the program, not a `KEY=value` assignment: the test's own
            // `sudo env HEV_..._BINARY=<path> gradle` names the paths only that way and must not count,
            // while hev runs under sudo through a shell line that names its path.
            // By file name: the manager runs hev from the copy it stages in the app's data directory.
            .filter { (_, args) -> args.any { a -> !assignment.matches(a) && a.substringAfterLast('/') in programs } }
            .associate { (number, args) -> number to args.joinToString(" ") }

    private fun world(service: String, check: Check): List<List<String>> =
        File(check.logs, "world-$service.log").takeIf { it.exists() }?.readLines().orEmpty()
            .filter { it.isNotBlank() && it != "ready" }
            .map { it.split(' ') }

    private fun requests(check: Check, path: String): List<String> =
        world("origin", check).filter { it.size >= 3 && it[0] == "request" && it[2] == path }.map { it[1] }

    /** Who asked the network's resolver, which the tunnel answers for inside it, for [name]. */
    private fun asksFor(name: String, check: Check): List<String> =
        world("dns", check).filter { it.size >= 5 && it[0] == "query" && it[2] == name && it[4] == "1.1.1.1" }.map { it[1] }

    /** Where the line's server was asked to go by connections that came to it from [OUT4]. */
    private fun lineCarried(check: Check): List<String> {
        val accepted = Regex("from (?:tcp:|udp:)?${Regex.escape(OUT4)}:\\d+ accepted (?:tcp:|udp:)?(\\S+):\\d+")
        return check.xrayAccess.readLines().mapNotNull { accepted.find(it)?.groupValues?.get(1) }
    }

    // ---- what the user's programs do --------------------------------------------

    private fun request(socket: Socket, address: String, path: String): String {
        val request = "GET $path HTTP/1.1\r\nHost: $address\r\nConnection: close\r\n\r\n"
        socket.getOutputStream().write(request.toByteArray(Charsets.US_ASCII))
        return socket.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
    }

    private fun fetch(address: String, path: String, timeoutMs: Int = 8_000): String = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(address, 80), timeoutMs)
            socket.soTimeout = timeoutMs
            request(socket, address, path)
        }
    }.getOrElse { "${it::class.simpleName}: ${it.message}" }

    private fun fetchThroughSocks(listener: SubscriptionFetchProxy, address: String, path: String): String = runCatching {
        Authenticator.setDefault(object : Authenticator() {
            override fun getPasswordAuthentication() =
                PasswordAuthentication(listener.username, listener.password.toCharArray())
        })
        Socket(Proxy(Proxy.Type.SOCKS, InetSocketAddress(listener.host, listener.port))).use { socket ->
            socket.soTimeout = 15_000
            socket.connect(InetSocketAddress(address, 80), 15_000)
            request(socket, address, path)
        }
    }.getOrElse { "${it::class.simpleName}: ${it.message}" }.also { Authenticator.setDefault(null) }

    private suspend fun fetchPage(address: String, path: String, withinMs: Long = 15_000): String {
        val deadline = System.currentTimeMillis() + withinMs
        while (true) {
            val got = fetch(address, path)
            if (page(got) || System.currentTimeMillis() > deadline) return got
            delay(500)
        }
    }

    private fun page(response: String): Boolean = response.startsWith("HTTP/1.1 200") && response.endsWith(BODY)

    private suspend fun waitUntil(withinMs: Long, what: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + withinMs
        while (System.currentTimeMillis() < deadline) {
            if (what()) return true
            delay(100)
        }
        return what()
    }

    private companion object {
        const val CHECK_ENV = "MANAGER_CHECK"

        /** The client namespace's address (manager.sh makes it) and the far side's origin. */
        const val OUT4 = "10.231.0.2"
        const val ORIGIN = "10.232.0.30"
        /** The same one by an address that is of no local network. */
        const val PUBLIC_ORIGIN = "203.0.113.30"
        const val BODY = "the world says hello\n"

        /** A connect verifies the exit through the line; a stop takes the tunnel down and waits for the processes. */
        const val CONNECT_MS = 120_000L
        const val STOP_MS = 60_000L
    }
}
