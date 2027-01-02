package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.HandedRouting
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.ReadyRouting
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.XrayConfig
import org.olcbox.app.net.ready
import org.olcbox.app.net.core.CoreConfig
import org.olcbox.app.net.core.CoreDns
import org.olcbox.app.net.core.CoreInbound
import org.olcbox.app.net.core.CoreLines
import org.olcbox.app.net.core.CoreRefusal
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.GroupsSession
import org.olcbox.app.net.core.ProgramSupport
import org.olcbox.app.vpn.DesktopLanProxy
import org.olcbox.app.vpn.DesktopSocksProxySettings
import org.olcbox.app.vpn.LanCores
import org.olcbox.app.vpn.desktop.DesktopDnsResolver
import org.olcbox.app.vpn.desktop.engine.DesktopEngine
import org.olcbox.app.vpn.desktop.engine.DesktopEngineHost
import org.olcbox.app.vpn.desktop.engine.FrontRequest
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import org.olcbox.app.vpn.desktop.engine.LineEngine
import org.olcbox.app.vpn.desktop.engine.LineRequest
import org.olcbox.app.vpn.desktop.engine.LineStarted
import org.olcbox.app.vpn.desktop.engine.ProbeEngine
import org.olcbox.app.vpn.desktop.engine.RoomEngine
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Path

/**
 * The desktop's engine on the Rust core: ghostlane-engine, one program run as
 * a child of the app, or for it by the Mac's tunnel helper ([HostProcess]), is
 * the line of a session. A core line
 * is handed to it as a session file whose core half is the config the app's
 * one builder writes (`net/core`), on the port the session names, demanding
 * the login it names or, in proxy mode, none.
 *
 * A room is the same program with a room half ([HostRoom]), and the front
 * before it, with the session's rules, is the session's core half in that one
 * process; the probes are its one-shots ([HostProbe]). Nothing here starts
 * another program. In a tunnel the core serves the system's interface itself
 * (`tunnel` in the session); only a line of the external module has no core to
 * do that with, and hev hands the machine's traffic to its port. The line and
 * the room are bound to the interface the machine leaves by (`bind`; on Windows
 * the adapter's alias, IP_UNICAST_IF in the engine).
 * This is the desktop's default on every system ([org.olcbox.app.vpn.desktop.engine.DesktopEngines.defaultFor]).
 *
 * [binary] is the program ([HostAssets.resolve]); [serverAddress] the
 * address of a server named by a hostname, asked before the engine starts,
 * the way the line will leave ([HostServerNames], the default); [defaultInterface]
 * the interface a line beside the
 * Linux tun is bound to; [sessionParent] where the session files go (the
 * system's temporary directory when null). [lanSettings] is the manager's
 * current LAN sharing settings, and [lanNetworkProblem] says when the network
 * they name is no longer the one the machine is on; [lanPortHeld] probes the
 * LAN port before the run. A line whose LAN must be left out for any of these
 * reasons, or whose plan the core refuses, is written and logged without it.
 */
internal class HostEngine(
    host: DesktopEngineHost,
    binary: () -> Path = HostAssets::resolve,
    serverAddress: ServerAddress? = null,
    defaultInterface: () -> String? = ::linuxDefaultInterface,
    sessionParent: Path? = null,
    lanSettings: () -> DesktopSocksProxySettings = { LanCores.currentSettings() },
    lanNetworkProblem: () -> String? = { DesktopLanProxy.networkProblem(LanCores.currentSettings()) },
    lanPortHeld: (CoreInbound.Lan) -> Boolean = ::lanPortHeldByAnother,
    module: () -> Path? = HostExternal::resolve,
) : DesktopEngine {
    /** One for the lines and the probes: what a check of the list learnt of a name, a line can fall back on. */
    private val names = HostNameAsker(binary, sessionParent, host.log).let { asker ->
        HostServerNames(beside = asker::ask, behindBlock = asker::askBy)
    }
    private val address: ServerAddress = serverAddress ?: names::address

    override val line: LineEngine = HostLine(
        host.log, binary, address, defaultInterface, sessionParent, lanSettings, lanNetworkProblem,
        lanPortHeld, names,
    )
    override val room: RoomEngine = HostRoom(binary, host.log, defaultInterface, module)
    override val probes: ProbeEngine =
        HostProbe(binary, sessionParent, address, host.log, detailedLog = host.detailedLog).probes()
}

private fun linuxDefaultInterface(): String? =
    if (DesktopPaths.os == DesktopOs.Linux) DesktopDnsResolver.linuxDefaultInterface() else null

/** Whether another program already holds the LAN port the line would bind. */
internal fun lanPortHeldByAnother(lan: CoreInbound.Lan): Boolean = runCatching {
    ServerSocket().use { socket ->
        socket.reuseAddress = false
        socket.bind(InetSocketAddress(lan.address, lan.port))
    }
}.isFailure

/**
 * What the engine is told for a line: the session file's halves, written by
 * the app's builder.
 */
internal object HostSession {
    /**
     * A core line as the engine runs it: [spec] is the line with its server
     * pinned to an address when it was named by a hostname ([pinned]), [core]
     * the core half, [bind] the interface every socket but loopback's leaves
     * by, or null, and [lan] the inbound LAN sharing added to that core, or
     * null.
     */
    class Line(
        val spec: OutboundSpec,
        val core: String,
        val bind: String?,
        val pinned: Boolean,
        val lan: CoreInbound.Lan?,
        val geodataDir: String? = null,
        val setsLeftOut: Boolean = false,
        val groups: GroupsSession? = null,
    )

    /** The words a refused line is reported in, before what the builder says of it. */
    const val REFUSED = "ghostlane-engine cannot carry this line"

    /**
     * [request] as the engine is to run it. A server named by a hostname is
     * resolved here, by [serverAddress], on the interface the line will be
     * bound to, and the line is written with the address
     * ([CoreLines.pinHost]): the engine's core would ask the
     * system's resolver, which behind a tun is the tun's. [lanSettings] is
     * written into the same core as one more inbound when sharing is on, so a
     * LAN client follows the line's rules over the same line, datagrams too.
     * Throws IllegalStateException with a sentence for a line the core
     * refuses, before anything is started.
     */
    suspend fun line(
        request: LineRequest,
        serverAddress: ServerAddress,
        lanSettings: DesktopSocksProxySettings = DesktopSocksProxySettings(),
        geodataDir: (suspend () -> String)? = null,
        setsDir: suspend (key: String) -> String? = { null },
        defaultInterface: () -> String?,
    ): Line {
        val bind = request.bindInterface ?: if (request.autoDetectInterface) defaultInterface() else null
        // The sets of the list in use are read from the engine's geodata directory, as Re:filter's
        // list is for "only blocked sites".
        val ready: suspend () -> ReadyRouting = {
            request.routing.ready(setsDir) { (geodataDir ?: refuse(CoreConfig.BLOCKED_ONLY_REFUSAL))() }
        }
        request.groups?.let { return groups(request, it, lanSettings, bind, ready) }
        val asked = request.spec
        CoreLines.of(asked) ?: refuse(CoreRefusal.noLine(asked))
        val named = !XrayConfig.isIpLiteral(asked.host)
        val pinned = if (named) CoreLines.pinHost(asked, serverAddress(asked.host, request.serverResolver, bind)) else asked
        val whole = CoreLines.downloadName(pinned)
            ?.let { CoreLines.pinDownload(pinned, serverAddress(it, request.serverResolver, bind)) } ?: pinned
        val spec = CoreLines.relayResolvers(whole, relayResolvers(request.serverResolver, bind))
        CoreRefusal.of(spec)?.let { refuse(it) }
        val routing = ready()
        val lan = lanInbound(lanSettings)
        val plan = CoreInbound.Plan(own(request.port, request.login, request.tunnel), lan)
        CoreInbound.refusal(plan)?.let { refuse(it) }
        val core = try {
            CoreInbound.build(spec, plan, routing.routing, routing.lists, request.verboseLogs, refilterDat = routing.blockedOnly)
        } catch (e: IllegalArgumentException) {
            refuse(e.message ?: "the core refuses this config")
        }
        return Line(spec, core, bind, named, lan, routing.geodataDir, routing.setsLeftOut)
    }

    /**
     * A session that goes by its list's rules, or by the person's services, which the mode of the
     * settings stands behind. No server is looked up or pinned: the core does that as it dials, asking
     * the resolvers named here, on the interface the session is bound to.
     */
    private suspend fun groups(
        request: LineRequest,
        launch: GroupsLaunch,
        lanSettings: DesktopSocksProxySettings,
        bind: String?,
        ready: suspend () -> ReadyRouting,
    ): Line {
        val mode = if (launch.services == null) null else ready()
        val input = launch.input(
            routing = mode?.routing ?: request.routing,
            resolvers = request.serverResolver as? DirectDns.Servers ?: DirectDns.Servers(emptyList()),
            programs = ProgramSupport.BY_PATH,
            lists = mode?.lists,
        )
        val lan = lanInbound(lanSettings)
        val plan = CoreInbound.Plan(own(request.port, request.login, request.tunnel), lan)
        CoreInbound.refusal(plan)?.let { refuse(it) }
        val session = try {
            CoreInbound.groups(input, plan, request.verboseLogs)
        } catch (e: IllegalArgumentException) {
            refuse(e.message ?: "the core refuses this config")
        }
        return Line(
            request.spec, session.config, bind, pinned = false, lan,
            if (mode == null) launch.sets.geodataDir else mode.geodataDir, mode?.setsLeftOut == true, session,
        )
    }

    private fun lanInbound(settings: DesktopSocksProxySettings): CoreInbound.Lan? =
        if (!settings.shareOnLan) null else CoreInbound.Lan(
            settings.lanAddress, settings.lanPort, SocksLogin(settings.lanUsername, settings.lanPassword),
        )

    /**
     * Who a relay's line asks for the names on the way to the relay: inside a
     * tunnel, or bound past one, the system's resolver may be the tunnel's own,
     * so the network's and the public ones are named. A system proxy's line
     * leaves it to the system.
     */
    fun relayResolvers(resolver: DirectDns?, bind: String?): List<String> {
        val named = resolver as? DirectDns.Servers
        if (bind == null && named == null) return emptyList()
        return CoreDns.directResolvers(named ?: DirectDns.Servers(emptyList()))
    }

    /**
     * The core's own inbound: proxy mode's port, and with a [tunnel] of the
     * system's the core's `tun` inbound beside it, the port then asking for the
     * session's login.
     */
    fun own(port: Int, login: SocksLogin?, tunnel: EngineTunnel?): CoreInbound.Own =
        if (tunnel == null) CoreInbound.Proxy(port, login)
        else CoreInbound.System(port, login ?: refuse(CoreInbound.LOGIN_REFUSAL))

    /**
     * The session file: protocol 1, the halves given, the interface to bind to
     * and the system's tunnel the core half serves.
     */
    fun text(
        core: String?,
        room: String? = null,
        bind: String? = null,
        geodataDir: String? = null,
        tunnel: EngineTunnel? = null,
    ): String = buildJsonObject {
        put("version", HostAssets.PROTOCOL)
        core?.let { put("core", Json.parseToJsonElement(it)) }
        room?.let { put("room", Json.parseToJsonElement(it)) }
        bind?.let { name -> putJsonObject("bind") { put("interface", name) } }
        geodataDir?.let { put("geodata_dir", it) }
        tunnel?.let {
            putJsonObject("tunnel") {
                put("interface", it.interfaceName)
                it.socket?.let { socket -> put("socket", socket) }
            }
        }
    }.toString()

    private fun refuse(why: String): Nothing = throw IllegalStateException("$REFUSED: $why")
}

/**
 * A core line on ghostlane-engine. The front before a room is not a line of
 * its own: it is in the room's process ([HostRoom]).
 */
private class HostLine(
    private val log: (String) -> Unit,
    private val binary: () -> Path,
    private val serverAddress: ServerAddress,
    private val defaultInterface: () -> String?,
    private val sessionParent: Path?,
    private val lanSettings: () -> DesktopSocksProxySettings,
    private val lanNetworkProblem: () -> String?,
    private val lanPortHeld: (CoreInbound.Lan) -> Boolean,
    private val names: HostServerNames,
) : LineEngine {
    @Volatile private var current: HostProcess? = null
    @Volatile private var checked: Path? = null

    /**
     * What the line can be given without losing it. LAN sharing is one inbound
     * of the core: a port another program holds, or a plan the core refuses,
     * costs that inbound and nothing else. The reason is kept for the proxy,
     * which otherwise binds the port itself.
     */
    private fun withoutLan(
        request: LineRequest,
        sharing: DesktopSocksProxySettings,
    ): Pair<DesktopSocksProxySettings, String?> {
        if (!sharing.shareOnLan) return sharing to null
        val problem = lanNetworkProblem()
        if (problem != null) {
            log("$NAME: LAN sharing was left out: $problem")
            return sharing.copy(shareOnLan = false) to problem
        }
        val own = HostSession.own(request.port, request.login, request.tunnel)
        // A line the core refuses for its own sake is still refused below:
        // only what the LAN inbound adds is left out here.
        if (CoreInbound.refusal(CoreInbound.Plan(own)) == null) {
            val lan = CoreInbound.Lan(
                sharing.lanAddress, sharing.lanPort, SocksLogin(sharing.lanUsername, sharing.lanPassword)
            )
            CoreInbound.refusal(CoreInbound.Plan(own, lan))?.let { refused ->
                log("$NAME: LAN sharing was left out: $refused")
                return sharing.copy(shareOnLan = false) to refused
            }
            if (lanPortHeld(lan)) {
                val reason = "LAN port ${lan.address}:${lan.port} is already in use"
                log("$NAME: LAN sharing was left out: $reason")
                return sharing.copy(shareOnLan = false) to reason
            }
        }
        return sharing to null
    }

    override suspend fun start(request: LineRequest): LineStarted = withContext(Dispatchers.IO) {
        LanCores.lineStopped()
        val (effective, lanProblem) = withoutLan(request, lanSettings())
        val runner = request.runner
        // Behind a block the app's own questions are refused with everything else it sends.
        val address: ServerAddress = runner?.takeIf { it.blockStands }?.let { behind ->
            { name, resolver, bind -> names.addressBehindBlock(behind, name, resolver, bind) }
        } ?: serverAddress
        val line = HostSession.line(request, address, effective, HostGeodata::refilterDir, HostGeodata::setsDir, defaultInterface)
        if (line.setsLeftOut) log(HandedRouting.LEFT_OUT)
        stopEngine()
        val program = binary()
        checkProgram(program)
        if (line.pinned) log("$NAME: the server's name resolved to an address, which the engine is given")
        if (request.autoDetectInterface && line.bind == null) {
            log("$NAME: no default interface was found, so the line's sockets are not bound to one")
        }
        // A session with groups has many servers and no one address to be told of.
        val download = if (line.groups == null) CoreLines.downloadServer(line.spec) else null
        if (line.groups == null) request.beforeLaunch(line.spec.host, download)
        line.groups?.notes?.forEach { log("$NAME: $it") }
        line.groups?.leftOut?.takeIf { it.isNotEmpty() }?.let { out ->
            log("$NAME: rules left out here: " + out.entries.joinToString { "${it.key} ${it.value}" })
        }
        val session = HostSession.text(line.core, bind = line.bind, geodataDir = line.geodataDir, tunnel = request.tunnel)
        val tunnel = request.tunnel?.newRun()
        val onEvent = { event: HostEvent ->
            // Said before it is acted on: whoever waits for it goes on at once.
            HostEvents.logLine(event)?.let { log("$NAME: $it") }
            tunnel?.invoke(event) ?: Unit
        }
        val onStderr = { text: String -> log("$NAME: $text") }
        val run = if (runner == null) {
            HostProcess.run(program, session, onEvent, onStderr, sessionParent).also { current = it }
        } else {
            log("$NAME: run by the tunnel helper, in the group the kill switch lets out")
            // Not to be cancelled between the helper's start and this app's knowing of it:
            // nobody could stop that program then.
            withContext(NonCancellable) {
                HostProcess.runBy(runner, program, session, onEvent, onStderr, sessionParent).also { current = it }
            }
        }
        when (val start = run.awaitStart(START_WAIT_MS)) {
            is HostProcess.Start.Ended -> {
                run.stop()
                LanCores.lineStopped()
                val why = start.ended?.let { ended ->
                    listOfNotNull(ended.code?.word, ended.message).joinToString(": ").ifEmpty { ended.reason.word }
                } ?: "it exited with code ${start.exitCode}"
                error("$NAME did not start the line: $why")
            }
            is HostProcess.Start.Ready, HostProcess.Start.Waiting -> Unit
        }
        LanCores.lineStarted(line.lan, lanProblem)
        LineStarted(
            said = "$NAME (${request.kind}) starting on 127.0.0.1:${request.port}" +
                (line.bind?.let { ", its sockets bound to $it" }.orEmpty()),
            alive = { run.isAlive() },
            exitCode = { run.exitCode() },
            server = line.spec.host.takeIf { line.pinned },
            download = download,
            groups = line.groups,
            core = if (line.groups != null && run.takesCommands) HostGroupsCore(run) else null,
            rewrite = { launch, routing ->
                HostSession.line(
                    request.by(launch, routing), address, effective, HostGeodata::refilterDir, HostGeodata::setsDir, defaultInterface
                ).groups ?: error("a session with groups was written without them")
            },
        )
    }

    /** Once per program: what it says of itself goes into the log, and a program of another protocol is refused. */
    private fun checkProgram(program: Path) {
        if (checked == program) return
        val version = HostAssets.version(program) ?: error("$NAME printed no version: $program is not a program this app runs")
        HostAssets.refusal(version)?.let { error(it) }
        log(HostAssets.describe(version))
        checked = program
    }

    private fun stopEngine() {
        current?.stop()
        current = null
        LanCores.lineStopped()
    }

    override suspend fun startFront(request: FrontRequest) =
        error("$NAME runs a room's front inside the room's own process; no front is started on its own")

    override fun alive(spec: OutboundSpec, routing: Routing): () -> Boolean = { current?.isAlive() == true }

    override val frontAlive: () -> Boolean get() = { false }

    override fun frontExitCode(): Int? = null

    override fun lastAddressOf(host: String): String? = names.lastKnown(host)

    override suspend fun learnThroughTunnel(host: String) {
        if (!XrayConfig.isIpLiteral(host)) names.learnThroughTunnel(host)
    }

    override fun anyRunning(): Boolean = current?.isAlive() == true

    override fun exitCodeOrNull(): Int? = current?.exitCode()

    override fun runningProcesses(): List<Process> = listOfNotNull(current?.child?.takeIf { it.isAlive })

    override fun binaries(): List<Path> = listOfNotNull(runCatching { binary() }.getOrNull())

    override fun stopNow() = stopEngine()

    private companion object {
        const val NAME = "ghostlane-engine"

        /** How long a start waits for the engine to say it serves or failed; past it the manager's own wait decides. */
        const val START_WAIT_MS = 10_000L
    }
}
