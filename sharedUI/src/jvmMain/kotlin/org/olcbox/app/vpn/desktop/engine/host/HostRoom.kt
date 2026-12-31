package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.net.HandedRouting
import org.olcbox.app.net.IosCore
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.withSetsHanded
import org.olcbox.app.net.core.CoreInbound
import org.olcbox.app.net.core.CoreRoomFront
import org.olcbox.app.net.core.CoreRouting
import org.olcbox.app.vpn.desktop.OlcRtcProvider
import org.olcbox.app.vpn.desktop.engine.RoomEngine
import org.olcbox.app.vpn.desktop.engine.RoomFront
import org.olcbox.app.vpn.desktop.engine.RoomLaunch
import org.olcbox.app.vpn.desktop.engine.RoomRequest
import org.olcbox.app.vpn.olc.OlcSession
import java.nio.file.Files
import java.nio.file.Path

/**
 * A room on ghostlane-engine: the same program that runs a line, given a
 * session with a room half. The manager runs it as it ran the olcRTC engine
 * (it writes the session file, starts the command, reads what it prints and
 * watches it); what differs is what the file holds and how its output is
 * read ([HostEvents]).
 *
 * The front before the room, with the session's rules, is the session's core
 * half ([CoreRoomFront]) and runs in the same process, on the port the
 * request names: [frontInRoom]. The engine's own sockets leave by the way out
 * the session names (`bind`), as the user, so a room needs no root beside the
 * Linux tunnel ([rootBesideLinuxTun]).
 *
 * [binary] is the program ([HostAssets.resolve]); [defaultInterface] the
 * interface a room beside a tunnel is bound to when the request names none.
 */
internal class HostRoom(
    private val binary: () -> Path = HostAssets::resolve,
    private val log: (String) -> Unit = {},
    private val defaultInterface: () -> String? = { null },
    private val module: () -> Path? = HostExternal::resolve,
    private val stateDir: () -> Path = { HostExternal.stateDir() },
    private val guestStore: () -> String? = DesktopPaths::roomGuestFile,
) : RoomEngine {
    @Volatile private var checked: Path? = null

    override fun binaries(): List<Path> = listOf(binary())

    /** A line of the external module runs its own program; every other room, the room program. */
    override fun binariesFor(location: LocationConfig): List<Path> =
        if (OlcSession.external(location.normalized())) {
            listOf(module() ?: error(OlcSession.unknownRefusal(location.normalized()) ?: MODULE_ABSENT))
        } else {
            binaries()
        }

    override fun moduleBinaries(): List<Path> = listOfNotNull(runCatching { module() }.getOrNull())

    override val rootBesideLinuxTun: Boolean = false

    override val frontInRoom: Boolean = true

    /** The module's process runs the session's room half alone: its front is a core of the app's own, before the room's port. */
    override fun frontInRoomFor(location: LocationConfig): Boolean =
        frontInRoom && !OlcSession.external(location.normalized())

    override fun launch(binary: Path, request: RoomRequest): RoomLaunch {
        if (OlcSession.external(request.location.normalized())) return launchExternal(binary, request)
        // A carrier this app does not carry is refused before the engine is asked, in the sentence
        // Android and the iPhone give (RustEngineSession.start, IosCore.start).
        OlcSession.unknownRefusal(request.location.normalized())?.let { error(IosCore.refused(request.location, it)) }
        checkProgram(binary)
        val bind = request.bindInterface ?: if (request.bindToWayOut) defaultInterface() else null
        if (request.bindToWayOut && bind == null) {
            log("$NAME: no default interface was found, so the room's sockets are not bound to one")
        }
        // Refused here, before anything is started or written.
        // "Only blocked sites" reads Re:filter's list from the session's geodata directory, as a line does.
        // So are the sets of the list in use.
        val (ruled, setsDir) = runBlocking { HostRoomSession.withSets(request, HostGeodata::setsDir) }
        if (ruled !== request) log(HandedRouting.LEFT_OUT)
        val geodataDir = if (HostRoomSession.blockedOnly(ruled)) runBlocking { HostGeodata.refilterDir() } else setsDir
        val session = HostRoomSession.text(ruled, bind, geodataDir, guestStore())
        return object : RoomLaunch {
            override val provider: String = OlcRtcProvider.desktopProviderArg(request.location.bypassProvider)
            override fun config(): String = session
            override fun args(configPath: Path): List<String> =
                listOf(binary.toString(), "run", "--session", configPath.toString())

            override fun saysReady(line: String): Boolean = HostEvents.parse(line) is HostEvent.Ready
            override fun saysFailed(line: String): Boolean = HostRoomSession.failed(HostEvents.parse(line))
            override fun saysTunnel(line: String): Boolean? = (HostEvents.parse(line) as? HostEvent.Tunnel)?.taken
            override fun said(line: String): String = HostRoomSession.said(line)
        }
    }

    /**
     * A line of the external module: the room program's session (the room half
     * and the way out, no front) run by the module's program with its own
     * state directory. What it prints is read as the room program's output is.
     */
    private fun launchExternal(binary: Path, request: RoomRequest): RoomLaunch {
        val bind = request.bindInterface ?: if (request.bindToWayOut) defaultInterface() else null
        if (request.bindToWayOut && bind == null) {
            log("$MODULE_NAME: no default interface was found, so the line's sockets are not bound to one")
        }
        // The program serves no SOCKS port without a login: the manager gives the line one.
        check(request.socksUser.isNotBlank() && request.socksPass.isNotBlank()) { "$MODULE_NAME needs a login on its SOCKS port" }
        val session = HostRoomSession.text(request.copy(front = null), bind, null)
        val state = stateDir().also { Files.createDirectories(it) }
        return object : RoomLaunch {
            override val provider: String = OlcRtcProvider.desktopProviderArg(request.location.bypassProvider)
            override fun config(): String = session
            override fun args(configPath: Path): List<String> = HostExternal.runArgs(binary, configPath, state)

            override fun saysReady(line: String): Boolean = HostEvents.parse(line) is HostEvent.Ready
            override fun saysFailed(line: String): Boolean = HostRoomSession.failed(HostEvents.parse(line))
            override fun said(line: String): String = HostRoomSession.said(line, MODULE_NAME)
        }
    }

    /** Once per program: a program of another protocol is refused, and what it says of itself goes into the log. */
    private fun checkProgram(program: Path) {
        if (checked == program) return
        val version = HostAssets.version(program) ?: error("$NAME printed no version: $program is not a program this app runs")
        HostAssets.refusal(version)?.let { error(it) }
        log(HostAssets.describe(version))
        checked = program
    }

    private companion object {
        const val NAME = "ghostlane-engine"
        const val MODULE_NAME = "the external module"
        const val MODULE_ABSENT = "the external module is not in this build"
    }
}

/** What a room's session holds, and how the engine's words about it are read. Pure. */
internal object HostRoomSession {
    /**
     * Keeps LAN, link-local and CGNAT traffic off a room that has no front, in
     * the engine's `route.direct` syntax: the room's own half of what the
     * front's rules do for a fronted one.
     */
    const val PRIVATE_DIRECT_RULES =
        "10.0.0.0/8\n172.16.0.0/12\n192.168.0.0/16\n100.64.0.0/10\n169.254.0.0/16\n127.0.0.0/8\nfc00::/7\nfe80::/10\n"

    /**
     * The session file's text for [request]: the room half (its carrier, rooms,
     * key, the resolver and the SOCKS port with its login), the front as the
     * core half when the request has one, and the interface to bind to.
     * [geodataDir] is the session's geodata directory with Re:filter's list in
     * it ([HostGeodata]); a front under "only blocked sites" is refused without it.
     * [guestStore] is the file the room's guest is kept in; the external module's
     * session names none, its program not knowing the field.
     * Throws IllegalStateException with a sentence for a front the core refuses.
     */
    fun text(request: RoomRequest, bind: String?, geodataDir: String? = null, guestStore: String? = null): String {
        val roomLogin = SocksLogin(request.socksUser, request.socksPass)
        val core = request.front?.let { front ->
            val own = if (front.tunnel == null) {
                CoreInbound.Proxy(front.port, front.login)
            } else {
                CoreInbound.System(
                    front.port,
                    front.login ?: throw IllegalStateException("${HostSession.REFUSED}: ${CoreInbound.LOGIN_REFUSAL}"),
                )
            }
            val plan = CoreInbound.Plan(own)
            val refilterDat = geodataDir != null && blockedOnly(request)
            CoreRoomFront.refusal(plan, roomLogin, front.routing, refilterDat = refilterDat)?.let {
                throw IllegalStateException("${HostSession.REFUSED}: $it")
            }
            CoreRoomFront.build(plan, roomLogin, front.routing, front.geodata, front.verboseLogs, refilterDat = refilterDat)
        }
        return HostSession.text(
            core = core,
            room = half(request, roomLogin, fronted = core != null, guestStore).toString(),
            bind = bind,
            geodataDir = geodataDir,
            tunnel = request.front?.tunnel,
        )
    }

    /**
     * [request] and the directory [setsDir] put the sets its front's rules name in; a request of
     * its own with the sets left out where that could not be done.
     */
    suspend fun withSets(request: RoomRequest, setsDir: suspend (key: String) -> String?): Pair<RoomRequest, String?> {
        val front = request.front ?: return request to null
        val handed = front.routing.withSetsHanded(setsDir)
        if (!handed.setsLeftOut) return request to handed.geodataDir
        val left = RoomFront(
            front.port, front.login, handed.routing as Routing.Rules, front.verboseLogs, front.geodata, front.tunnel
        )
        return request.copy(front = left) to null
    }

    /** Whether [request]'s front asks for "only blocked sites", which needs the geodata directory. */
    fun blockedOnly(request: RoomRequest): Boolean =
        request.front?.let { (CoreRouting.effective(it.routing) as? Routing.RuleBased)?.policy == Routing.Policy.BlockedOnly } ?: false

    /** The room half: what [HostProbe.Room] joins, with the resolver, the SOCKS port and its login. */
    fun half(request: RoomRequest, login: SocksLogin, fronted: Boolean, guestStore: String? = null): JsonObject {
        val room = HostProbe.Room.of(request.location, request.deviceId, request.dtlsProfile).half(guestStore)
        return buildJsonObject {
            room.forEach { (name, value) -> if (name != "device_id" || request.deviceId.isNotBlank()) put(name, value) }
            if (request.dnsServer.isNotBlank()) put("dns", request.dnsServer)
            putJsonObject("socks") {
                put("port", request.socksPort)
                if (login.username.isNotBlank()) {
                    put("user", login.username)
                    put("password", login.password)
                }
            }
            put("udp", true)
            if (!fronted) put("direct_rules", PRIVATE_DIRECT_RULES)
        }
    }

    /** [event] says the start has failed for good: the engine's own `error`, or an `ended` that is a failure. */
    fun failed(event: HostEvent): Boolean =
        event is HostEvent.Failed || (event is HostEvent.Ended && event.reason == HostEndReason.Failed)

    /** [line] as the log says it: the engine's words for an event it printed, else the line as it was. */
    fun said(line: String, who: String = "ghostlane-engine"): String {
        val event = HostEvents.parse(line)
        if (event is HostEvent.Unreadable) return line
        return HostEvents.logLine(event)?.let { "$who: $it" } ?: line
    }

    /** The session text read back, for a test. */
    internal fun parse(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject
}
