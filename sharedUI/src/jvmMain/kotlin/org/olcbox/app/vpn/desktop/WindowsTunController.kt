package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import org.olcbox.app.desktop.DesktopStartArguments
import org.olcbox.app.vpn.ADMIN_RIGHTS_REFUSED
import org.olcbox.app.vpn.AdminRightsRefused
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.system.exitProcess
import java.nio.file.Path

/** How the machine leaves now: the interface of its default route and the next hop. */
internal data class PhysicalRoute(val alias: String, val index: Int, val gateway: String)

/**
 * One IPv4 default route whose adapter is not the tunnel's. [metric] is the
 * route's and the adapter's together, as Windows adds them up. An adapter that
 * is not [connected] may keep its route in the table, and Windows passes it
 * over. [dead] is a gateway Windows found silent. [system] marks the way the
 * machine's own connections take now.
 */
internal data class DefaultWay(
    val route: PhysicalRoute,
    val metric: Int,
    val connected: Boolean,
    val dead: Boolean = false,
    val system: Boolean = false,
)

/** What the hev tunnel is told. */
internal data class WindowsTunPlan(
    val socksPort: Int,
    val spared: List<String> = emptyList(),
    val username: String = "",
    val password: String = "",
    val dnsGuard: Boolean = true,
    val adapter: String = WindowsTunController.HEV_ADAPTER,
    /** The adapter's own address; another tunnel's adapter beside it (a check's) needs a different one. */
    val address: String = WindowsTunController.HEV_ADDRESS,
    /** hev names each flow's program-side source in its login, so the engine can tell the program. */
    val sourceInUsername: Boolean = false,
    /** The programs the hold ([WindowsTrafficHold]) lets out by any adapter. */
    val holdPrograms: List<String> = emptyList(),
    /** A server another program has to reach past the tunnel; null when the engine alone dials it. */
    val server: HeldServer? = null,
    /** The adapter's own IPv6 address, a local one, so that IPv6 has a way into the tunnel. */
    val address6: String = WindowsTunController.HEV_ADDRESS6,
)

/** What a move of the way out does to the spared routes: [keep] stays, [remove] goes, [add] is laid. */
internal data class SparedMove(
    val remove: List<WindowsRouteRecord>,
    val add: List<WindowsRouteRecord>,
    val keep: List<WindowsRouteRecord>,
)

/**
 * The /32 routes of the spared addresses, laid outside the tunnel's adapter.
 * The journal names each before it is made and none that was there already:
 * the sweep takes away what the journal names, and such a one is another
 * program's.
 */
internal class WindowsSparedRoutes(
    private val journal: WindowsTunJournal,
    private val addLog: (String) -> Unit,
    private val run: suspend (String) -> String = { windowsPowerShell(it, timeoutSeconds = 60) },
) {
    /** Runs [script]: the journal's routes are what [before] makes of them until it has ended well, and [after] from then on. */
    suspend fun lay(
        script: String,
        before: (List<WindowsRouteRecord>) -> List<WindowsRouteRecord>,
        after: (List<WindowsRouteRecord>) -> List<WindowsRouteRecord>,
    ) {
        journal.update { it.copy(routes = before(it.routes)) }
        val said = try {
            run(script)
        } catch (failure: IllegalStateException) {
            // One that fails or is ended part way has said which it found laid before that.
            leaveOthers(failure.message.orEmpty())
            throw failure
        }
        journal.update { it.copy(routes = after(it.routes)) }
        leaveOthers(said)
    }

    /** Takes out of the journal the routes a script said it found laid: they are not this tunnel's to remove. */
    private fun leaveOthers(said: String) {
        val others = WindowsTunController.routesFound(said)
        if (others.isEmpty()) return
        journal.update { it.copy(routes = it.routes.filter { route -> route.prefix !in others }) }
        addLog("Windows TUN: the route to the server was there already; it is used and left in place")
    }
}

internal class WindowsTunController(
    private val addLog: (String) -> Unit,
    internal val journal: WindowsTunJournal = WindowsTunJournal(Path.of("windows-tun.json")),
    /** What holds the traffic in the tunnel; null for a check that runs without it. */
    private val hold: WindowsTrafficHold? = null,
) {
    private val sweeper = WindowsSweeper(journal, addLog)
    private val guard = WindowsDnsGuard(journal, addLog)
    private val sparedRoutes = WindowsSparedRoutes(journal, addLog)
    private val job = WindowsJob(addLog)

    @Volatile
    private var running: Process? = null

    /** The way out the spared routes are laid on now; null with no tunnel up. */
    @Volatile
    private var physical: PhysicalRoute? = null
    private val moveLock = kotlinx.coroutines.sync.Mutex()

    /** What the hold was last laid from, for a server that has to be let past it later. */
    @Volatile
    private var heldPlan: HoldPlan? = null

    /** Whether the last start came up without the hold, because the platform refused it. */
    @Volatile
    var holdRefused = false
        private set

    /**
     * The interface the machine leaves by, with the address of its next hop,
     * as [wayOut] chooses it. Asked before the tunnel's routes are in, and
     * again while the tunnel is up: its own adapter is not counted (the script
     * names ours and the old tun's). It throws when there is none. With [say]
     * the log is told the answer and every way that was passed over.
     */
    suspend fun physicalRoute(say: Boolean = false): PhysicalRoute {
        val ways = parseDefaultWays(windowsPowerShell(psScript(PHYSICAL_ROUTE_SCRIPT), timeoutSeconds = 60))
        val way = wayOut(ways, inUse = physical?.alias)
        if (say) addLog(wayOutSaid(ways, way))
        return checkNotNull(way) { "No physical IPv4 default route" }
    }

    /**
     * Brings the tunnel up: what an earlier run left is swept first, then hev
     * makes its Wintun adapter, the default route is split onto it with each of
     * [WindowsTunPlan.spared] left on the physical way, and the DNS guard goes
     * in. Everything made outside the adapter is in the journal before it is
     * made; a failure part way undoes what was done and throws.
     *
     * The hold goes in as soon as the adapter is there, before its routes and
     * the guard. A stop does not take it away: that is its owner's to say.
     *
     * [hev] is hev.exe with wintun.dll beside it.
     */
    suspend fun startTunnel(hev: Path, plan: WindowsTunPlan): Process {
        sweep()
        val physical = physicalRoute()
        plan.spared.forEach { require(IPV4.matches(it)) { "a spared address is an IPv4 address: $it" } }
        val spared = plan.spared.filter(::wantsRoute).map { WindowsRouteRecord("$it/32", physical.index, physical.gateway) }
        // No route yet: the sweep takes away every one the journal names, and until
        // the script has said which were there already, one may be another program's.
        journal.write(WindowsTunRecord(adapter = plan.adapter, hev = hev.toAbsolutePath().toString()))
        // Beside hev, which is in the directory only administrators can write: its config and its log
        // are as much the elevated process's as the program is.
        val directory = hev.toAbsolutePath().parent
        val config = directory.resolve("hev.yml")
        val log = directory.resolve("hev.log")
        withContext(Dispatchers.IO) { java.nio.file.Files.writeString(config, hevConfig(plan)) }
        val process = withContext(Dispatchers.IO) {
            ProcessBuilder(hev.toAbsolutePath().toString(), config.toString())
                .directory(hev.toAbsolutePath().parent.toFile())
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start()
        }
        running = process
        job.endWithApp(process.pid())
        this.physical = physical
        journal.update { it.copy(hevPid = process.pid()) }
        try {
            windowsPowerShell(adapterUpScript(plan), timeoutSeconds = 90)
            check(process.isAlive) { "hev ended" }
            layHold(plan)
            sparedRoutes.lay(
                routesUpScript(plan, physical, spared, heldByFilters = hold != null && !holdRefused),
                before = { spared }, after = { spared }
            )
            if (plan.dnsGuard) guard.apply(plan.adapter, MAPDNS_ADDRESS)
            check(ownsDefaultRoutes(plan.adapter)) { "the adapter ${plan.adapter} does not carry the default route" }
        } catch (failure: Throwable) {
            val tail = runCatching { java.nio.file.Files.readString(log).takeLast(1500) }.getOrDefault("")
            addLog("Windows TUN: the tunnel did not come up: ${failure.message}\n$tail")
            withContext(kotlinx.coroutines.NonCancellable) { stopTunnel() }
            throw failure
        }
        addLog("Windows TUN: the tunnel is up on ${plan.adapter}, leaving by ${physical.alias}")
        return process
    }

    /**
     * The hold for [plan]'s adapter, in place of the one of the tunnel before
     * it. Refused where nothing stood before, the tunnel comes up without it
     * and [holdRefused] says so. Refused while one stands, the start fails: the
     * old one lets nothing into this adapter.
     */
    private fun layHold(plan: WindowsTunPlan) {
        val holding = hold ?: return
        holdRefused = false
        val luid = holding.luid(plan.adapter)
        if (luid == null) addLog("Windows TUN hold: the system names no LUID for ${plan.adapter}")
        val wanted = luid?.let { HoldPlan(plan.holdPrograms, it, plan.server) }
        if (wanted != null && holding.lay(wanted)) {
            heldPlan = wanted
            return
        }
        check(!holding.holds) { "the filters that hold the traffic could not be laid for the new tunnel" }
        holdRefused = true
    }

    /** Lets [server] past the hold, for the program that takes the engine's connections over. */
    fun permitServer(server: HeldServer) {
        val holding = hold?.takeIf { it.holds } ?: return
        val now = heldPlan ?: return
        if (now.server == server) return
        val next = now.copy(server = server)
        if (holding.lay(next)) heldPlan = next
    }

    /** Takes down what [startTunnel] made. May be called with nothing up. */
    suspend fun stopTunnel() {
        running?.destroyForcibly()
        running = null
        physical = null
        sweep()
        forgetTunnelAnswers()
    }

    /**
     * The machine now leaves by another interface: the spared /32 routes are
     * taken from the old one and laid again on the way out as it reads now
     * (its gateway and its interface index). [addresses] are the line's
     * addresses read again; without them, or with none usable, the same
     * addresses are kept. The journal names a new route before it is made, so
     * a stop or a sweep after a failure part way leaves none on the old
     * interface. Null with no tunnel up.
     */
    suspend fun followWayOut(addresses: List<String>? = null): SparedMove? = moveLock.withLock {
        if (running == null) return@withLock null
        val record = journal.read() ?: return@withLock null
        val now = physicalRoute()
        val move = planSparedMove(record.routes, now, addresses)
        if (move.remove.isNotEmpty() || move.add.isNotEmpty()) {
            sparedRoutes.lay(moveSparedScript(move, now), before = { it + move.add }, after = { move.keep + move.add })
            addLog("Windows TUN: the spared routes follow the way out to ${now.alias} (${now.gateway}): " +
                "${move.remove.size} taken, ${move.add.size} laid")
        }
        physical = now
        move
    }

    /**
     * [address], the server of a line that comes later in the session, is left
     * on the physical way in the place of the one before it. With no tunnel up
     * nothing is done, and nothing is asked of the system for an address that
     * is there already ([sparesOnly]).
     */
    suspend fun spare(address: String) {
        if (running == null || !wantsRoute(address) || journal.read()?.sparesOnly(address) == true) return
        followWayOut(listOf(address))
    }

    /** What an earlier run left, taken away; what was taken, one line each. */
    suspend fun sweep(): List<String> = sweeper.sweep()

    suspend fun ensureAdministratorOrRequestRestart() {
        // Before the question and after it: a program with administrator rights takes no options from a person's variables.
        val options = JavaOptionVariables.offendingNow()
        if (options.isNotEmpty()) {
            addLog("Windows TUN: ${options.joinToString()} is set for this user")
            error(org.olcbox.app.vpn.JAVA_OPTIONS_REFUSED)
        }
        if (isAdministrator()) return

        addLog("Requesting Windows administrator privileges for TUN mode")
        requestAdministratorRestart()
        leaveForAnotherCopy()
    }

    /**
     * Whether sing-box's auto-route has taken the machine's IPv4 traffic onto
     * the tun's adapter ([coversDefaultRoute] says what counts as that).
     */
    suspend fun ownsDefaultRoutes(interfaceName: String): Boolean = runCatching {
        coversDefaultRoute(
            runPowerShell("""
                ${'$'}ErrorActionPreference = 'Stop'
                Get-NetRoute -AddressFamily IPv4 -InterfaceAlias ${interfaceName.powershellLiteral()} |
                  Select-Object -ExpandProperty DestinationPrefix
            """.trimIndent()).lines()
        )
    }.getOrDefault(false)

    /**
     * Empties the system's resolver cache, for when a tun has gone.
     *
     * While it was up the tun answered names with addresses that mean
     * something only to it (the tun's fake range), each good for ten
     * minutes by the tun's count. Left in the cache they are handed out
     * after the tun has gone, to connections nothing takes. Whether Windows
     * drops them by itself when the adapter goes was not established, so they
     * are dropped here. Not waited for: the stop this belongs to is not held up.
     */
    fun forgetTunnelAnswers() {
        runCatching {
            ProcessBuilder(flushResolverCacheCommand())
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
        }.onFailure { addLog("Windows TUN: the resolver cache was not emptied: ${it.message}") }
    }

    private suspend fun isAdministrator(): Boolean {
        val isAdmin = runPowerShell(
            """
            ${'$'}principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
            if (${'$'}principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) { 'true' } else { 'false' }
            """.trimIndent()
        ).trim().equals("true", ignoreCase = true)

        return isAdmin
    }

    private suspend fun requestAdministratorRestart() {
        val processInfo = ProcessHandle.current().info()
        val currentCommand = processInfo.command().orElse(null)
            ?: error("Ghostlane cannot resolve its Windows launcher for administrator restart")
        // A link start hands nothing on: the restart is no link start, and text a page
        // put after its link would be read as switches.
        val currentArguments = DesktopStartArguments.forRestart(processInfo.arguments().orElse(emptyArray()).toList())
        val restartArguments = if (ELEVATED_START_ARGUMENT in currentArguments) {
            currentArguments
        } else {
            currentArguments + ELEVATED_START_ARGUMENT
        }

        val (exit, said) = powerShell(
            restartAsAdministratorScript(
                command = currentCommand,
                arguments = restartArguments,
                // The app's own folder, and not wherever this copy was started from.
                workingDirectory = java.io.File(currentCommand).absoluteFile.parent.orEmpty()
            )
        )
        elevationFailure(exit, said)?.let { throw it }
    }

    private suspend fun runPowerShell(script: String): String {
        val (exitCode, output) = powerShell(script)
        if (exitCode != 0) {
            error("PowerShell failed with code $exitCode: $output")
        }
        return output
    }

    /** What [script] exited with and printed. */
    private suspend fun powerShell(script: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        val process = WindowsSystem.process(
            listOf(
                "powershell.exe",
                "-NoProfile",
                "-ExecutionPolicy",
                "Bypass",
                "-Command",
                windowsPowerShellCommand(script)
            )
        )
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        process.waitFor() to output
    }

    internal companion object {
        /**
         * The ways out, as `physicalRoute` asks for them and the interface
         * watch asks again: a line for each IPv4 default route whose adapter is
         * not the tunnel's (the old Olcbox name, nor `Ghostlane-*`),
         * `alias|index|gateway|metric|connection|state|system`. [wayOut]
         * chooses among them.
         *
         * The last field says which one Windows itself takes, for an address
         * nobody has a route of its own for; nothing is sent. With the tunnel
         * up Windows answers the tunnel's adapter, whose two halves (/1) come
         * before every default route, and the field is True for none.
         */
        const val PHYSICAL_ROUTE_SCRIPT = """
            §ErrorActionPreference = 'Stop'
            §system = (Find-NetRoute -RemoteIPAddress '192.0.2.1' -ErrorAction SilentlyContinue | Select-Object -Last 1).InterfaceIndex
            Get-NetRoute -DestinationPrefix '0.0.0.0/0' |
              Where-Object { §_.InterfaceAlias -ne 'Olcbox' -and §_.InterfaceAlias -notlike 'Ghostlane-*' } |
              ForEach-Object {
                §ip = Get-NetIPInterface -InterfaceIndex §_.InterfaceIndex -AddressFamily IPv4
                (§_.InterfaceAlias, §_.InterfaceIndex, §_.NextHop, (§_.RouteMetric + §ip.InterfaceMetric), §ip.ConnectionState, §_.State, (§_.InterfaceIndex -eq §system)) -join '|'
              }
        """

        /**
         * One line for each IPv4 resolver list of an adapter that is up, the
         * adapter first: `alias|1.2.3.4,5.6.7.8`, by interface metric. The
         * adapters are not filtered here: [physicalDnsServers] drops the
         * tunnel's by name.
         */
        const val DNS_BY_ADAPTER_SCRIPT = """
            §ErrorActionPreference = 'Stop'
            Get-DnsClientServerAddress -AddressFamily IPv4 |
              Where-Object { §_.ServerAddresses.Count -gt 0 -and (Get-NetAdapter -InterfaceIndex §_.InterfaceIndex -ErrorAction SilentlyContinue).Status -eq 'Up' } |
              Sort-Object { (Get-NetIPInterface -InterfaceIndex §_.InterfaceIndex -AddressFamily IPv4).InterfaceMetric } |
              ForEach-Object { §_.InterfaceAlias + '|' + (§_.ServerAddresses -join ',') }
        """

        /** The alias of the way out now, for a line that leaves by [inUse]; null when there is none or the system did not answer. */
        fun physicalAliasNow(inUse: String? = null): String? = runCatching {
            wayOut(parseDefaultWays(windowsPowerShellBlocking(psScript(PHYSICAL_ROUTE_SCRIPT), timeoutSeconds = 12)), inUse)?.alias
        }.getOrNull()

        /** The lines of [PHYSICAL_ROUTE_SCRIPT]; whatever else was printed with them is left out. */
        fun parseDefaultWays(output: String): List<DefaultWay> = output.lines().mapNotNull { line ->
            val parts = line.trim().split('|')
            if (parts.size != 7 || parts[0].isBlank()) return@mapNotNull null
            DefaultWay(
                route = PhysicalRoute(parts[0], parts[1].toIntOrNull() ?: return@mapNotNull null, parts[2]),
                metric = parts[3].toIntOrNull() ?: return@mapNotNull null,
                connected = parts[4] == "Connected",
                dead = parts[5] == "Dead",
                system = parts[6] == "True",
            )
        }

        /**
         * The way out among [ways]: the one Windows itself takes. Where it does
         * not say, because the tunnel is up, it is the lowest metric, a silent
         * gateway last; of several alike the one [inUse], for nothing has moved
         * then, or else the first.
         *
         * An adapter that is not connected is never the way out, whatever its
         * metric: Windows refuses a socket held to it at once, as an
         * unreachable host (10065).
         */
        fun wayOut(ways: List<DefaultWay>, inUse: String? = null): PhysicalRoute? {
            val connected = ways.filter { it.connected }
            val order = compareBy<DefaultWay>({ it.dead }, { it.metric })
            val best = connected.minWithOrNull(order) ?: return null
            val chosen = connected.firstOrNull { it.system }
                ?: connected.firstOrNull { it.route.alias == inUse && order.compare(it, best) == 0 }
                ?: best
            return chosen.route
        }

        /** The log's line: the way out [chosen], its gateway, and the other default routes there are. */
        fun wayOutSaid(ways: List<DefaultWay>, chosen: PhysicalRoute?): String {
            val others = ways.filter { it.route != chosen }.joinToString { way ->
                val why = when {
                    !way.connected -> ", not connected"
                    way.dead -> ", its gateway does not answer"
                    else -> ""
                }
                "${way.route.alias} (${way.route.gateway}$why)"
            }
            val leaves = chosen?.let { "Windows leaves by ${it.alias} (${it.gateway})" } ?: "Windows has no way out"
            return if (others.isEmpty()) leaves else "$leaves; passed over: $others"
        }

        /** Whether [alias] is an adapter of the tunnel: ours, or the old one's. */
        fun isTunAdapter(alias: String): Boolean =
            alias.equals(TUN_NAME, ignoreCase = true) || alias.startsWith("Ghostlane-", ignoreCase = true)

        /**
         * The resolvers of [DNS_BY_ADAPTER_SCRIPT]'s output without any that
         * belong to a tunnel adapter, by the adapter and not by the address:
         * the tunnel's resolver is whatever the tunnel names, 1.1.1.1 today.
         * In the order read, without repeats.
         */
        fun physicalDnsServers(output: String): List<String> =
            output.lines().map { it.trim() }.filter { '|' in it }
                .filterNot { isTunAdapter(it.substringBefore('|').trim()) }
                .flatMap { it.substringAfter('|').split(',') }
                .map { it.trim() }.filter { IPV4.matches(it) }.distinct()

        /** [physicalDnsServers] of the system now; null when it cannot be read. */
        fun physicalDnsServersNow(): List<String>? = runCatching {
            physicalDnsServers(windowsPowerShellBlocking(psScript(DNS_BY_ADAPTER_SCRIPT), timeoutSeconds = 20))
        }.getOrNull()

        const val TUN_NAME = "Olcbox"
        const val HEV_ADAPTER = "Ghostlane-Tun"
        const val HEV_ADDRESS = "198.18.0.1"
        const val HEV_ADDRESS6 = "fd67:686c:6e00::1"
        const val HEV_MTU = 1500

        /** The resolver the tunnel names: hev answers it, and it is the only one the DNS guard lets the system ask. */
        const val MAPDNS_ADDRESS = "1.1.1.1"
        const val MAPDNS_NETWORK = "100.64.0.0"
        const val MAPDNS_NETMASK = "255.192.0.0"
        private val IPV4 = Regex("""(\d{1,3}\.){3}\d{1,3}""")

        /** hev's file. In front of ghostlane-engine its datagrams go on the FWD UDP lane. */
        fun hevConfig(plan: WindowsTunPlan): String = buildString {
            appendLine("tunnel:")
            appendLine("  name: ${plan.adapter}")
            appendLine("  mtu: $HEV_MTU")
            appendLine("  ipv4: ${plan.address}")
            appendLine()
            appendLine("socks5:")
            appendLine("  address: 127.0.0.1")
            appendLine("  port: ${plan.socksPort}")
            if (plan.username.isNotBlank()) {
                appendLine("  username: '${plan.username.replace("'", "''")}'")
                appendLine("  password: '${plan.password.replace("'", "''")}'")
                if (plan.sourceInUsername) appendLine("  source-in-username: true")
            }
            appendLine("  udp: '${LinuxTunController.Udp.InTcp.word}'")
            appendLine("  pipeline: false")
            appendLine()
            appendLine("mapdns:")
            appendLine("  address: $MAPDNS_ADDRESS")
            appendLine("  port: 53")
            appendLine("  network: $MAPDNS_NETWORK")
            appendLine("  netmask: $MAPDNS_NETMASK")
            appendLine("  cache-size: 10000")
            appendLine()
            appendLine("misc:")
            appendLine("  task-stack-size: 24576")
            appendLine("  tcp-buffer-size: 4096")
            appendLine("  max-session-count: 1200")
            appendLine("  connect-timeout: 10000")
            appendLine("  tcp-read-write-timeout: 300000")
            appendLine("  udp-read-write-timeout: 60000")
            appendLine("  log-file: stderr")
            appendLine("  log-level: warn")
        }

        /** Waits for hev's adapter to be listed with its address; throws when it is not within 30 s. */
        fun adapterUpScript(plan: WindowsTunPlan): String = psScript(
            """
            §ErrorActionPreference = 'SilentlyContinue'
            for (§i = 0; §i -lt 60; §i++) {
              if ((Get-NetAdapter -Name ${plan.adapter.powershellString()}) -and
                  (Get-NetIPAddress -InterfaceAlias ${plan.adapter.powershellString()} -AddressFamily IPv4 | Where-Object { §_.IPAddress -eq '${plan.address}' -and §_.AddressState -eq 'Preferred' })) { 'up'; exit 0 }
              Start-Sleep -Milliseconds 500
            }
            §seen = (Get-NetAdapter | ForEach-Object { §_.Name + '=' + §_.Status }) -join ', '
            §addresses = (Get-NetIPAddress -AddressFamily IPv4 | ForEach-Object { §_.InterfaceAlias + ' ' + §_.IPAddress + ' ' + §_.AddressState }) -join '; '
            [Console]::Error.WriteLine('the adapter ${plan.adapter} did not come up in 30 s. Adapters: ' + §seen + '. Addresses: ' + §addresses)
            exit 1
            """
        )

        /**
         * The tunnel's own targets: its resolver and the range it answers names
         * from. Routed to the adapter by name, and more closely than a network
         * can push them, so that neither is taken from under the tunnel.
         */
        val OWN_PREFIXES = listOf("$MAPDNS_ADDRESS/32", "100.64.0.0/11", "100.96.0.0/11")

        /**
         * The default route split in two halves on the adapter (a longer prefix
         * than the machine's own 0.0.0.0/0, so it wins without touching it),
         * [OWN_PREFIXES], IPv6 claimed the same way from an address of the
         * adapter's own, and a /32 on the physical way for each address that
         * must stay outside. An adapter that does not take the IPv6 halves fails
         * the start, unless the hold refuses IPv6 elsewhere ([heldByFilters]).
         */
        fun routesUpScript(
            plan: WindowsTunPlan,
            physical: PhysicalRoute,
            spared: List<WindowsRouteRecord>,
            heldByFilters: Boolean = false,
        ): String = psScript(
            buildString {
                val adapter = plan.adapter.powershellString()
                appendLine("§ErrorActionPreference = 'Stop'")
                appendLine("Set-NetIPInterface -InterfaceAlias $adapter -AddressFamily IPv4 -AutomaticMetric Disabled -InterfaceMetric 1")
                for (route in spared) appendLine(sparedRouteLine(route, physical))
                for (half in listOf("0.0.0.0/1", "128.0.0.0/1") + OWN_PREFIXES) {
                    appendLine(
                        "New-NetRoute -DestinationPrefix '$half' -InterfaceAlias $adapter -NextHop '0.0.0.0' " +
                            "-RouteMetric 1 -PolicyStore ActiveStore | Out-Null"
                    )
                }
                // The IPv6 side of a new adapter can be a moment behind its IPv4 one.
                appendLine(
                    "for (§i = 0; §i -lt 20; §i++) { §six = Get-NetIPInterface -InterfaceAlias $adapter -AddressFamily IPv6 " +
                        "-ErrorAction SilentlyContinue; if (§six) { break }; Start-Sleep -Milliseconds 500 }"
                )
                val six = "New-NetIPAddress -InterfaceAlias $adapter -IPAddress ${plan.address6.powershellString()} " +
                    "-PrefixLength 128 -PolicyStore ActiveStore | Out-Null; " +
                    "foreach (§half in '::/1', '8000::/1') { New-NetRoute -DestinationPrefix §half -InterfaceAlias $adapter " +
                    "-NextHop '::' -RouteMetric 1 -PolicyStore ActiveStore | Out-Null }"
                if (heldByFilters) {
                    appendLine("try { $six } catch { 'IPv6 did not go into the adapter, and is refused outside it: ' + §_.Exception.Message }")
                } else {
                    // No IPv6 on the adapter while the machine has a way out by it: the start fails.
                    appendLine("if (§six) { $six }")
                    appendLine(
                        "elseif (Get-NetRoute -DestinationPrefix '::/0' -ErrorAction SilentlyContinue) " +
                            "{ throw 'the adapter has no IPv6, and IPv6 would go around the tunnel' }"
                    )
                }
            }
        )

        /**
         * Lays [route], or says it was there ([routesFound] reads that).
         * Windows refuses to make the same route twice, and another program
         * may hold it: a second VPN with the same server does. It serves as
         * well as one of ours.
         */
        private fun sparedRouteLine(route: WindowsRouteRecord, physical: PhysicalRoute): String {
            val key = "-DestinationPrefix ${route.prefix.powershellString()} -InterfaceIndex ${route.interfaceIndex} " +
                "-NextHop ${physical.gateway.powershellString()}"
            return "try { New-NetRoute $key -RouteMetric 1 -PolicyStore ActiveStore | Out-Null } " +
                "catch { if (-not (Get-NetRoute $key -ErrorAction SilentlyContinue)) { throw }; ${(ROUTE_FOUND + route.prefix).powershellString()} }"
        }

        private const val ROUTE_FOUND = "found the route "

        /** The prefixes of the routes a script found laid and did not make. */
        fun routesFound(said: String): Set<String> =
            said.lines().map { it.trim() }.filter { it.startsWith(ROUTE_FOUND) }.map { it.removePrefix(ROUTE_FOUND) }.toSet()

        /**
         * Whether a server at [address] is kept out of the tunnel by a route.
         * None is laid for one of the tunnel's own answers, nor for this
         * machine: what goes there never leaves it, by the gateway it is not
         * reached, and Windows takes a route for 127.0.0.1 and then refuses to
         * remove it, so the next tunnel would find it there.
         */
        fun wantsRoute(address: String): Boolean =
            IPV4.matches(address) && !isMapdnsAddress(address) && !isThisMachine(address)

        private fun isThisMachine(address: String): Boolean = address.startsWith("127.") ||
            runCatching { java.net.NetworkInterface.getByInetAddress(java.net.InetAddress.getByName(address)) != null }.getOrDefault(false)

        /** Whether [address] is the one address left on the physical way. */
        fun WindowsTunRecord.sparesOnly(address: String): Boolean = routes.map { it.prefix } == listOf("$address/32")

        /** Whether [address] is in the range the tunnel's resolver hands out (it is no server's address). */
        fun isMapdnsAddress(address: String): Boolean {
            val octets = address.split('.').mapNotNull { it.toIntOrNull() }
            return octets.size == 4 && octets[0] == 100 && octets[1] in 64..127
        }

        /**
         * The spared routes for a move of the way out to [physical]: the
         * routes of [current] that are already that route stay; the others go;
         * each wanted address not yet on it is laid. The wanted addresses are
         * [addresses] (IPv4, never one of the tunnel's own answers), else the
         * ones [current] holds.
         */
        fun planSparedMove(current: List<WindowsRouteRecord>, physical: PhysicalRoute, addresses: List<String>?): SparedMove {
            val prefixes = addresses.orEmpty()
                .filter(::wantsRoute).map { "$it/32" }.distinct()
                .ifEmpty { current.map { it.prefix }.distinct() }
            val wanted = prefixes.map { WindowsRouteRecord(it, physical.index, physical.gateway) }
            val keep = current.filter { it in wanted }.distinct()
            return SparedMove(remove = current.filter { it !in keep }, add = wanted.filter { it !in keep }, keep = keep)
        }

        /** The old routes out first (a same-index one with another hop shares its key with the new), then the new. */
        fun moveSparedScript(move: SparedMove, physical: PhysicalRoute): String = psScript(
            buildString {
                appendLine("§ErrorActionPreference = 'Stop'")
                appendLine("function Step(§what, [scriptblock]§block) { try { & §block } catch { [Console]::Error.WriteLine(§what + ' failed: ' + §_.Exception.Message); exit 1 } }")
                for (route in move.remove) {
                    // By its hop too: another program's route to the same server by another one stays.
                    val hop = route.nextHop?.let { "-NextHop ${it.powershellString()} " }.orEmpty()
                    appendLine(
                        "Step ${("Remove-NetRoute " + route.prefix + " if " + route.interfaceIndex).powershellString()} { " +
                            "Remove-NetRoute -DestinationPrefix ${route.prefix.powershellString()} -InterfaceIndex ${route.interfaceIndex} " +
                            "$hop-Confirm:§false -ErrorAction SilentlyContinue }"
                    )
                }
                for (route in move.add) {
                    appendLine(
                        "Step ${("New-NetRoute " + route.prefix + " if " + route.interfaceIndex + " via " + physical.gateway).powershellString()} { " +
                            sparedRouteLine(route, physical) + " }"
                    )
                }
            }
        )

        const val ELEVATED_START_ARGUMENT = "--olcbox-start-vpn-after-elevation"

        /**
         * Whether a line of the tun core's output says the system's filtering
         * engine refused `strict_route`. sing-box names the call that failed,
         * and each of them begins the same way (FwpmEngineOpen0 when the Base
         * Filtering Engine service is not running, FwpmSubLayerAdd0,
         * FwpmFilterAdd0). It then exits: on such a machine a tun that insists
         * on the filters does not start at all.
         *
         * One failure is not told from here: the lookup of the binary's own
         * application id, whose error sing-tun hands on without the call's
         * name. Taking every exit of the tun core for a refusal would cover
         * it, and would also drop the filters after an adapter that was only
         * slow to come up, which is the common reason for a second attempt.
         */
        fun filterEngineRefused(line: String): Boolean = "Fwpm" in line

        /**
         * By its full path: this process is elevated, and a bare name is
         * looked for in the working directory before the system's.
         */
        fun flushResolverCacheCommand(systemRoot: String? = WindowsSystem.windowsDirectory): List<String> {
            val windows = systemRoot?.trimEnd('\\')?.takeIf { it.isNotBlank() } ?: "C:\\Windows"
            return listOf("$windows\\System32\\ipconfig.exe", "/flushdns")
        }

        /** Windows' ERROR_CANCELLED: what a No to the administrator question is. */
        const val ELEVATION_CANCELLED = 1223

        /**
         * Starts the app again as administrator. Through .NET and not
         * `Start-Process`, which keeps the system's sentence and loses its
         * number: the number is what says the person answered No, in any
         * language. It is the exit code then.
         */
        fun restartAsAdministratorScript(
            command: String,
            arguments: List<String>,
            workingDirectory: String
        ): String {
            val quotedArguments = arguments
                .joinToString(separator = " ") { it.windowsCommandLineArgument() }
                .powershellLiteral()
            val lines = buildList {
                add("\$ErrorActionPreference = 'Stop'")
                add("[Console]::OutputEncoding = [System.Text.Encoding]::UTF8")
                add("\$start = New-Object System.Diagnostics.ProcessStartInfo")
                add("\$start.FileName = " + command.powershellLiteral())
                add("\$start.Arguments = " + quotedArguments)
                if (workingDirectory.isNotBlank()) {
                    add("\$start.WorkingDirectory = " + workingDirectory.powershellLiteral())
                }
                add("\$start.Verb = 'runas'")
                add("\$start.UseShellExecute = \$true")
                add("try { [System.Diagnostics.Process]::Start(\$start) | Out-Null } catch {")
                add("  \$e = \$_.Exception")
                add("  while (\$null -ne \$e) {")
                add(
                    "    if (\$e -is [System.ComponentModel.Win32Exception] -and \$e.NativeErrorCode -eq " +
                        "$ELEVATION_CANCELLED) { exit $ELEVATION_CANCELLED }"
                )
                add("    \$e = \$e.InnerException")
                add("  }")
                add("  throw")
                add("}")
            }
            return lines.joinToString("\n")
        }

        /** What a restart that did not happen is thrown as; null when it did. */
        fun elevationFailure(exit: Int, output: String): Exception? = when (exit) {
            0 -> null
            ELEVATION_CANCELLED -> AdminRightsRefused(
                ADMIN_RIGHTS_REFUSED,
                output.trim().ifEmpty { "the administrator question was answered No" }
            )
            else -> IllegalStateException("PowerShell failed with code $exit: $output")
        }

        /**
         * Whether [prefixes], the IPv4 routes on the tun's adapter as
         * `Get-NetRoute` prints them, take the machine's traffic: together
         * they leave out no more than [spared] addresses of the whole space.
         *
         * Not "has `0.0.0.0/0`, or both halves of it", which is what this
         * asked before. That is what sing-box installs for a tun that leaves
         * nothing out. A tun told to leave an address out, and every line a
         * core carries has its server's address left out, gets the whole
         * space minus that address as the shortest list of prefixes that
         * makes it: thirty-two of them for one address, with one of the two
         * halves among them and never both, and no default route at all. The
         * old question could not be answered yes for such a tun, so its
         * session never passed its check however well it carried.
         *
         * What is left out is the servers' own addresses, a handful; the
         * limit is a /24's worth, far above that and far below what a tun
         * whose routes are not in yet leaves out, which is nearly everything.
         * Routes Windows puts on every adapter by itself (its own subnet,
         * multicast, broadcast) overlap the others and are counted once.
         */
        fun coversDefaultRoute(prefixes: List<String>, spared: Long = ROUTES_MAY_SPARE): Boolean {
            val ranges = prefixes.mapNotNull(::ipv4Range).sortedBy { it.first }
            var covered = 0L
            var reached = -1L
            for ((start, end) in ranges) {
                if (end <= reached) continue
                covered += end - maxOf(start, reached + 1) + 1
                reached = end
            }
            return IPV4_ADDRESSES - covered <= spared
        }

        /** `a.b.c.d/n` as its first and last address; null for anything else. */
        private fun ipv4Range(prefix: String): Pair<Long, Long>? {
            val address = prefix.trim().substringBefore('/')
            val bits = prefix.trim().substringAfter('/', "").toIntOrNull()?.takeIf { it in 0..32 } ?: return null
            val octets = address.split('.').map { it.toIntOrNull()?.takeIf { octet -> octet in 0..255 } ?: return null }
            if (octets.size != 4) return null
            val value = octets.fold(0L) { acc, octet -> acc * 256 + octet }
            val size = 1L shl (32 - bits)
            val start = value / size * size
            return start to start + size - 1
        }

        private const val IPV4_ADDRESSES = 1L shl 32
        const val ROUTES_MAY_SPARE = 256L

        private fun String.powershellLiteral(): String = powershellString()

        private fun String.windowsCommandLineArgument(): String {
            if (isEmpty()) return "\"\""
            if (none { it.isWhitespace() || it == '"' }) return this

            val quoted = StringBuilder("\"")
            var pendingBackslashes = 0
            for (char in this) {
                when (char) {
                    '\\' -> pendingBackslashes++
                    '"' -> {
                        repeat(pendingBackslashes * 2 + 1) { quoted.append('\\') }
                        quoted.append(char)
                        pendingBackslashes = 0
                    }
                    else -> {
                        repeat(pendingBackslashes) { quoted.append('\\') }
                        pendingBackslashes = 0
                        quoted.append(char)
                    }
                }
            }
            repeat(pendingBackslashes * 2) { quoted.append('\\') }
            return quoted.append('"').toString()
        }
    }
}

/**
 * Ends this program from inside a start. The shutdown hook takes the session
 * down under the same lock the start holds, and `exit` does not return until
 * the hook has: called from here it would wait for itself for ever, and the
 * copy taking over would find this one still running. So the exit gets a thread
 * of its own, and the start is cancelled to let the lock go.
 */
internal fun leaveForAnotherCopy(exit: () -> Unit = { exitProcess(0) }): Nothing {
    Thread({ exit() }, "ghostlane-leave").start()
    throw CancellationException("Restarting as administrator")
}
