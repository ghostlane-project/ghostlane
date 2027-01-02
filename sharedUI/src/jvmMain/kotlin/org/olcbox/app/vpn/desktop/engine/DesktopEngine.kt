package org.olcbox.app.vpn.desktop.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.withTimeoutOrNull
import org.olcbox.app.net.core.GroupsCore
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.GroupsSession
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.TransportProbe
import org.olcbox.app.net.XrayGeodata
import org.olcbox.app.net.core.CoreRouting
import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.vpn.DesktopMode
import org.olcbox.app.vpn.desktop.PhysicalInterfaceWatch
import org.olcbox.app.vpn.desktop.WatchedEngine
import org.olcbox.app.vpn.desktop.engine.host.HostEngine
import org.olcbox.app.vpn.desktop.engine.host.HostEvent
import java.nio.file.Path

/**
 * What carries the lines of a desktop session.
 *
 * The manager decides what a session is: its mode, its endpoint, what it
 * holds (a tun or the system's proxy setting), when a line is restarted and
 * what the user is told. Everything a line runs to be that endpoint is asked
 * of an engine, so another engine is another implementation of this file and
 * not another manager.
 *
 * One engine belongs to one manager and lives as long as it does. Whatever it
 * started is stopped by the manager's own stop paths, through the same calls.
 */
internal interface DesktopEngine {
    /** The line of the session: a core line, or the front before a room. */
    val line: LineEngine

    /** A room: what is run for it. The manager runs it. */
    val room: RoomEngine

    /** Cores that try a line beside the session's and are thrown away. */
    val probes: ProbeEngine

    /**
     * The session's first line passed its check: the session is Connected in
     * [mode]. An engine that watches something for a session, the interface
     * the machine leaves by for one, begins here and reports through
     * [SessionHooks].
     */
    fun sessionUp(mode: DesktopMode) {}

    /**
     * The session is being stopped. It may come more than once, and with no
     * session up.
     */
    fun sessionDown() {}
}

/**
 * What an engine may ask of the session it carries. The answer to both is the
 * restart behind the tun: what the session holds, the tun or in proxy mode
 * the system's proxy setting, is not touched, and the line is started again
 * behind it for as long as the session lasts.
 *
 * May be called from any thread and at any time; a call with no session up,
 * or for a session that has ended since, does nothing.
 */
internal interface SessionHooks {
    /**
     * The engine learned by itself that the session's line is gone: its
     * program said so, or ended. [what] is the log's line. The manager also
     * asks [LineEngine.alive] on its own clock, so an engine that only
     * answers that question never needs this.
     */
    fun lineDied(what: String)

    /**
     * The interface the machine leaves by changed ([interfaceName], or null
     * when there is none now). Whatever of the line runs is stopped and
     * started again, bound to what is there now.
     */
    fun wayOutChanged(interfaceName: String?)
}

/** What an engine is given by the manager it serves. */
internal class DesktopEngineHost(
    /** The app's log; what a line's processes print goes there. */
    val log: (String) -> Unit,
    /** Where the Windows tun's core is read: the manager looks for what the system refused. */
    val windowsTunOutput: (String) -> Unit,
    val session: SessionHooks,
    /** Whether the user asked for the detailed log. */
    val detailedLog: suspend () -> Boolean = { false },
)

/** Which engine a manager gets. One place, so that changing it touches no manager. */
internal object DesktopEngines {
    @Volatile
    var factory: (DesktopEngineHost) -> DesktopEngine = { host -> defaultFor(DesktopPaths.os, host) }

    /**
     * What a build runs on [os]: ghostlane-engine, whose packages carry no Go
     * core, watched on Linux, macOS and Windows for a change of the way out.
     * On Windows the manager reads the way out before the tun
     * (`WindowsTunController.physicalRoute`) and hands its alias to every line
     * and room as the session's `bind` (IP_UNICAST_IF in the engine); the watch
     * asks the same question again (`physicalAliasNow`) and, when the answer
     * is another adapter, the session restarts the line behind the tun, and the
     * manager takes the new alias for the line and the room.
     */
    fun defaultFor(os: DesktopOs, host: DesktopEngineHost): DesktopEngine = when (os) {
        DesktopOs.Linux, DesktopOs.MacOS -> PhysicalInterfaceWatch.around(HostEngine(host), host)
        DesktopOs.Windows -> PhysicalInterfaceWatch.around(
            HostEngine(host), host, intervalMs = PhysicalInterfaceWatch.INTERVAL_WINDOWS_MS,
        )
        DesktopOs.Other -> HostEngine(host)
    }

    /** Whether [engine] is ghostlane-engine's, watched or not. */
    fun runsOnRust(engine: DesktopEngine): Boolean =
        engine is HostEngine || (engine as? WatchedEngine)?.inner is HostEngine

    fun create(host: DesktopEngineHost): DesktopEngine = factory(host)
}

/**
 * The system's tunnel that a session's engine serves itself (`tunnel` in its
 * session): the interface's name, the [socket] its maker hands it over on where
 * it cannot be taken by name (the Mac's helper), and what the run of the engine
 * now says of it. One for a session, for the interface outlives the engines
 * that serve it. [onLost] is called when the engine says that the interface it
 * had is gone.
 */
internal class EngineTunnel(
    val interfaceName: String,
    val socket: String? = null,
    private val onLost: () -> Unit = {}
) {
    private data class State(val run: Int = 0, val taken: Boolean = false, val ended: Boolean = false)

    private val state = MutableStateFlow(State())

    /** Whether the run that is heard has the interface. */
    val taken: Boolean get() = state.value.taken

    /**
     * For a new run of the engine: nothing is taken yet, and the runs before it
     * are no longer heard. What it returns is given every event of the run.
     */
    fun newRun(): (HostEvent) -> Unit {
        val run = state.updateAndGet { State(it.run + 1) }.run
        return { event ->
            val said = (event as? HostEvent.Tunnel)?.takeIf { it.interfaceName == interfaceName }?.taken
            val before = state.getAndUpdate {
                when {
                    it.run != run -> it
                    said != null -> it.copy(taken = said)
                    event is HostEvent.Ended -> it.copy(taken = false, ended = true)
                    else -> it
                }
            }
            if (said == false && before.run == run && before.taken) onLost()
        }
    }

    /** The interface was taken away by whoever made it: what the engine said of it holds no longer. */
    fun lost() = state.update { it.copy(taken = false) }

    /** True once the engine has the interface; false when it ended, or did not within [timeoutMs]. */
    suspend fun awaitTaken(timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) { state.first { it.taken || it.ended }.taken } == true
}

/**
 * A core line as the session's endpoint: what listens on [port] and demands
 * [login], and how it leaves the machine.
 */
internal class LineRequest(
    val spec: OutboundSpec,
    /** How the location names its kind, for the log. */
    val kind: String,
    val port: Int,
    val routing: Routing,
    val verboseLogs: Boolean,
    val login: SocksLogin?,
    val serverResolver: DirectDns?,
    val autoDetectInterface: Boolean,
    val bindInterface: String?,
    /**
     * A free loopback port that is not the one given. Asked only by an engine
     * whose line is more than one listener, and only when it is.
     */
    val anotherPort: (Int) -> Int,
    /** Who runs the line's program where this app cannot; null where it does itself. */
    val runner: LineRunner? = null,
    /**
     * Told the address the line will dial once it is known, and that of the
     * second server its answers come from where it has one, and waited for
     * before the line's program runs.
     */
    val beforeLaunch: suspend (server: String, second: String?) -> Unit = { _, _ -> },
    /** The system's tunnel the line's core serves beside [port], which then demands [login]; null where another program does. */
    val tunnel: EngineTunnel? = null,
    /**
     * Set when the session goes by its list's rules or by the person's services: the line is then their
     * servers, and [spec] is not read.
     */
    val groups: GroupsLaunch? = null
) {
    /** The same line by other [groups] and [routing]. */
    fun by(groups: GroupsLaunch, routing: Routing) = like(routing, groups = groups)

    /** The same line with its sockets bound to [name]. */
    fun boundTo(name: String) = like(bindInterface = name)

    /** The one place that makes a request of another: what is missing here the line goes without, and nobody says so. */
    private fun like(
        routing: Routing = this.routing, bindInterface: String? = this.bindInterface, groups: GroupsLaunch? = this.groups
    ) = LineRequest(
        spec, kind, port, routing, verboseLogs, login, serverResolver, autoDetectInterface, bindInterface, anotherPort,
        runner, beforeLaunch, tunnel, groups
    )
}

/**
 * Who runs a line's program where the app cannot: the Mac's tunnel helper,
 * under the kill switch. The block refuses whatever the app starts itself
 * beside the tunnel, on any interface; the helper runs a program in the group
 * the block lets out ([org.olcbox.app.vpn.desktop.MacKillSwitch]). It runs one
 * at a time: a start ends the one before it.
 */
internal interface LineRunner {
    /** The block stands now, so nothing the app itself starts, or asks, gets out beside the tunnel. */
    val blockStands: Boolean

    /**
     * Runs [binary] with [arguments], as this app's user. [said] is a file of
     * this app's, there and empty: what the program prints is appended to it,
     * and read from it as the output of the process this returns.
     */
    suspend fun startLine(binary: Path, arguments: List<String>, said: Path): Process

    /** Whether [say] reaches the line that [startLine] last started. Not with an older helper. */
    val takesLines: Boolean get() = false

    /** Writes [text] and a line break to the stdin of the line whose process is [pid]; false when it did not. */
    suspend fun say(pid: Long, text: String): Boolean = false
}

/** The front before a room: it listens on [port], demands [login] and hands on to the room's own port. */
internal class FrontRequest(
    val enginePort: Int,
    val engineUsername: String,
    val enginePassword: String,
    val port: Int,
    val routing: Routing.Rules,
    val verboseLogs: Boolean,
    val login: SocksLogin?
)

/** A line that was started. Started is not ready: the manager waits for the port and then asks [alive]. */
internal class LineStarted(
    /** What the log says of the start. */
    val said: String,
    /** Whether everything this start began still runs. */
    val alive: () -> Boolean,
    /** How the part that owns the port ended, or null while it runs. */
    val exitCode: () -> Int?,
    /** The address the line was given for a server named by a hostname; null for one given by its address. */
    val server: String? = null,
    /** The address of the second server the line's answers come from; null for a line with one server. */
    val download: String? = null,
    /** What was written for a session with groups; null for a line of one server. */
    val groups: GroupsSession? = null,
    /** The running core's calls for such a session; null where this app cannot ask it (an older helper of the Mac runs it). */
    val core: GroupsCore? = null,
    /** Writes what such a session would be by other groups and routing, with everything else as it runs; it starts nothing. */
    val rewrite: suspend (GroupsLaunch, Routing) -> GroupsSession = { _, _ -> error("a line of one server has no groups") },
)

internal interface LineEngine {
    /** Starts the line; whatever of an earlier one runs is stopped by the caller first ([stopNow]). */
    suspend fun start(request: LineRequest): LineStarted

    /** Starts the front before a room that is already running. */
    suspend fun startFront(request: FrontRequest)

    /**
     * Whether everything runs that a line of this shape is made of. Asked for
     * a line that is not started yet, and kept by the session's watcher.
     */
    fun alive(spec: OutboundSpec, routing: Routing): () -> Boolean

    /** Whether the front before a room runs. */
    val frontAlive: () -> Boolean

    /** How the front ended, or null while it runs. */
    fun frontExitCode(): Int?

    /** The address a server named [host] was last given, or null: asks nobody. */
    fun lastAddressOf(host: String): String? = null

    /**
     * Learns the address of a server named [host] through the tunnel that
     * stands, for a line that will be started when nothing answers in it any
     * more. Quiet: a name nobody knows is told of when the line starts.
     */
    suspend fun learnThroughTunnel(host: String) {}

    /** Whether anything of a core line runs. */
    fun anyRunning(): Boolean

    /** How a dead part of the line ended, or null. */
    fun exitCodeOrNull(): Int?

    /** The line's own processes, for a tun that lets them out by their paths. */
    fun runningProcesses(): List<Process>

    /** The programs a line may run, for the same tun when a process does not say its path. */
    fun binaries(): List<Path>

    /** Stops the line and the front, and returns when they are gone. Not a coroutine: stop paths are not. */
    fun stopNow()
}

/**
 * A room as the session's endpoint: the SOCKS listener it opens, with its
 * login, and what it is told about the machine.
 */
internal data class RoomRequest(
    val location: LocationConfig,
    val socksHost: String,
    val socksPort: Int,
    val socksUser: String,
    val socksPass: String,
    val dnsServer: String,
    val dtlsProfile: String,
    /** The device's identity, for an engine that names it to the carrier. */
    val deviceId: String = "",
    /**
     * The front that stands before the room, in an engine whose room carries
     * its own ([RoomEngine.frontInRoom]); null for a room reached directly.
     */
    val front: RoomFront? = null,
    /**
     * The room's sockets leave by the interface the machine leaves by: beside
     * the Linux tunnel and behind the macOS one, whose tun takes every route
     * they would otherwise follow.
     */
    val bindToWayOut: Boolean = false,
    /**
     * The interface they leave by, when the caller has read it already
     * ([PhysicalInterfaceWatch] does on Linux and macOS; the manager does on
     * Windows, where it is the adapter's alias read before the tun); null lets
     * the engine ask.
     */
    val bindInterface: String? = null,
    /** The system's tunnel the front serves; only with a [front], whose port then demands its login. */
    val tunnel: EngineTunnel? = null
)

/** The front before a room, as the room's own process runs it: it listens on [port], demands [login] and applies [routing]. */
internal class RoomFront(
    val port: Int,
    val login: SocksLogin?,
    val routing: Routing.Rules,
    val verboseLogs: Boolean,
    /** The lists of a bypass's region, which are written into the front inline; null under any other policy. */
    val geodata: XrayGeodata.Lists? = null
) {
    companion object {
        /** A front with the lists [routing]'s policy needs, read here because reading them suspends. */
        suspend fun of(port: Int, login: SocksLogin?, routing: Routing.Rules, verboseLogs: Boolean): RoomFront {
            val effective = CoreRouting.effective(routing) as? Routing.RuleBased
            val lists = (effective?.policy as? Routing.Policy.Bypass)?.let { XrayGeodata.lists(it.region) }
            return RoomFront(port, login, routing, verboseLogs, lists)
        }
    }
}

/**
 * What is run for a room. The manager writes [config] into a file only the
 * user reads, runs [args] (itself, as root, or through the Mac's helper),
 * reads what the program prints and watches it; nothing secret is in [args].
 */
internal interface RoomLaunch {
    /** How the program names the carrier, for the log. */
    val provider: String

    /** Every line the program printed, as it came. */
    fun heard(line: String) {}

    /** The text of the file the program reads. */
    fun config(): String

    /** The command line: the program, then what it is given, with the file's path in it. */
    fun args(configPath: Path): List<String>

    /** [line], printed by the program, says the room's listener is open. */
    fun saysReady(line: String): Boolean

    /** [line] says this start has failed for good. */
    fun saysFailed(line: String): Boolean

    /** [line] as the log and a failure say it; what the program printed when it needs no reading. */
    fun said(line: String): String = line
}

internal interface RoomEngine {
    /** The programs that can carry a room, the preferred one first; the next is tried when one does not start. */
    fun binaries(): List<Path>

    fun launch(binary: Path, request: RoomRequest): RoomLaunch

    /**
     * The programs for the room of [location], the preferred one first: [binaries]
     * for a carrier the app carries, the external module's program for a line
     * of the module ([moduleBinaries]).
     */
    fun binariesFor(location: LocationConfig): List<Path> = binaries()

    /**
     * The external module's program when this build carries one, else none. It
     * leaves a tunnel and passes a kill switch as the room's own program does,
     * so every rule that names [binaries] names it too.
     */
    fun moduleBinaries(): List<Path> = emptyList()

    /**
     * Whether a room's program has to be root in the Linux tunnel, where only
     * root's traffic keeps the main table. False for one that binds its
     * sockets to the physical interface instead.
     */
    val rootBesideLinuxTun: Boolean

    /**
     * Whether a room's process also runs the front before it ([RoomRequest.front]),
     * so that nothing else is started for it ([LineEngine.startFront]).
     */
    val frontInRoom: Boolean get() = false

    /**
     * [frontInRoom] for the room of [location]: a line of the external module
     * has no front in its process. A room that can have one gets it in every
     * mode, with rules or none ([org.olcbox.app.net.core.CoreRoomFront]).
     *
     * In a tunnel the front's core is what serves it. In proxy mode the room's
     * own listener speaks SOCKS5 alone, and programs on WinINET speak HTTP
     * CONNECT or SOCKS4: without the front they ask every name themselves and
     * get nothing. And the system's proxy setting has no place for a login that
     * every browser reads: written into the Windows proxy file it made Chrome
     * and Edge drop the entry and go past the proxy, every site by the real
     * address, while the app said Connected. The front asks for no login there
     * and signs in to the room itself.
     */
    fun frontInRoomFor(location: LocationConfig): Boolean = frontInRoom
}

internal interface ProbeEngine {
    /** A core of its own for every probe, started for it and stopped by it. */
    val fresh: TransportProbe.Starter

    /**
     * The core of a line a session probes while it looks for another one: a
     * candidate's own, beside the session's, which is not touched.
     *
     * Kept, where [fresh] makes one for every probe. A look tries one line at
     * a time, so one is enough, and a session that is stopped can then stop a
     * probe that is running with everything else it stops ([stopKept]). Left
     * to the probe's own coroutine, the core is stopped when that coroutine
     * next runs, and after Quit it never does: the process would outlive the
     * app.
     */
    val kept: TransportProbe.Starter

    fun stopKept()
}
