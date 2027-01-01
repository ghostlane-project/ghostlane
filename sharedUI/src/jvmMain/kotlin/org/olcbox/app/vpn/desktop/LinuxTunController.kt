package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.vpn.ADMIN_RIGHTS_REFUSED_NO_PROXY
import org.olcbox.app.vpn.AdminRightsRefused
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import java.io.File
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.Path
import kotlin.io.path.exists

internal class LinuxTunController(
    private val addLog: (String) -> Unit,
    /**
     * What every olcRTC engine of this app carries on its command line: the
     * directory and the beginning of the file name of the config it is
     * started with. In the Linux tunnel the Go engine runs as root, like hev,
     * and what this controller runs as root at a stop ends it by that name
     * ([engineEndLines]). Null where there is nothing to name.
     * ghostlane-engine runs as the user with its sockets bound to the
     * physical interface, rooms too: the app stops it, and no session file of
     * it is named here.
     */
    private val enginesNaming: () -> String? = { null },
    /** Told while root's program is waited for, which is while the system asks for the password. */
    private val askingForPassword: (Boolean) -> Unit = {},
    /** How a command is run as root. */
    private val privilege: (List<String>) -> List<String> = LinuxPrivilege::command,
    /** `ip` with these arguments: what it printed, or null when it failed. */
    private val ip: (List<String>) -> String? = ::runIp,
    private val appDir: () -> Path = { DesktopPaths.appDataDir() },
    /** How long hev is given to put the tunnel up, once it has been started. */
    private val readyTimeoutMs: Long = TUN_READY_TIMEOUT_MS
) {
    /**
     * How hev hands the tun's datagrams to the SOCKS server behind it, which
     * is the engine's: the two kinds of engine take different ones.
     */
    internal enum class Udp(val word: String) {
        /**
         * Standard UDP ASSOCIATE. The Go engines on the port (sing-box, Xray
         * and the olcRTC engine) take it and refuse anything else.
         */
        Associate("udp"),

        /**
         * hev's own FWD UDP command (0x05): each flow carried inside a TCP
         * connection to the same port, under the same login.
         * ghostlane-engine's SOCKS inbound with a login refuses an association
         * that names no port, and hev's names none; it takes this one. The
         * Rust core's tunnels on Android and the iPhone ride it too.
         */
        InTcp("tcp")
    }


    @Volatile private var routesInstalled = false

    /** The root program that has said it is running hev: it takes the tunnel down itself when told. */
    @Volatile private var supervisor: Process? = null

    /**
     * The start that just failed was refused the password. The teardowns that
     * follow must not ask for it again, until something new is asked for: a
     * connect, or the kill switch turned off.
     */
    @Volatile private var refused = false

    /**
     * hev was last started with the kill switch's scripts, so its pre-down
     * leaves the block alone unless it finds the stop was asked for.
     */
    @Volatile private var startedWithKillSwitch = false

    /**
     * The hev this controller last started, kept after a stop: one that could
     * not be ended still holds the tun, and a tun that is there without it is
     * somebody else's.
     */
    @Volatile private var ownTunnel: Process? = null

    /**
     * The kill switch's block is being kept ([LinuxKillSwitch]): from the
     * death of a verified session's tunnel, from a block found at start, or
     * from a cleanup that was refused, until [endHold]. While it is set no
     * [stop] takes the block away, so a reconnect that fails, a Cancel, a
     * quit, or anything else that tears things down leaves traffic where it
     * was: held.
     */
    @Volatile private var held = false

    /**
     * Whether the tunnel that stands takes the app's own name questions in
     * with everybody's: Linux before 5.13 has no way to tell the app's packets
     * apart ([BESIDE_GROUP]). A server's name can then be asked for only while
     * a line still answers in the tunnel.
     */
    @Volatile var namesStayInTunnel = false
        private set

    /** A block found at start lets out the questions of the run that put it there, not of this one. */
    @Volatile private var marksAnotherRun = false

    /**
     * Whether the block is being held with no session's tunnel in front of it,
     * which is a machine whose traffic goes nowhere. Read off the two flags and
     * not off the routing table: the manager asks on its way to publishing a
     * status.
     */
    val holdsTraffic: Boolean
        get() = held && !routesInstalled

    /** What the tunnel's packets are read by. */
    private sealed interface Reader {
        class Hev(val binary: Path, val sha256: String, val username: String, val password: String, val udp: Udp) : Reader
        class Engine(val tunnel: EngineTunnel, val uid: String) : Reader
    }

    /**
     * The tunnel for a session whose core serves it ([tunnel]): root makes the
     * interface for the user [uid], whom the engine runs as, and puts the
     * routes into it, and the engine takes it. It is up once the routes stand
     * and the engine has said it holds the interface. [socksPort] is the
     * engine's port, by which a tunnel left from before is asked whether
     * anything is behind it.
     */
    suspend fun startForEngine(
        tunnel: EngineTunnel,
        socksPort: Int,
        killSwitch: Boolean = false,
        uid: String = uidOfThisApp(),
        abandoned: () -> Boolean = { false }
    ): Process = bringUp(Reader.Engine(tunnel, uid), socksPort, killSwitch, abandoned)

    /** The tunnel with hev in front of a SOCKS port, for a session with no core to serve it. */
    suspend fun start(
        hevBinary: Path,
        /**
         * The SHA-256 of the program, from the resource this build bundles
         * ([LinuxRoot.bundledSha256]). Root runs a copy of [hevBinary] made in
         * a directory of its own, and only when the copy has this hash.
         */
        hevSha256: String,
        socksPort: Int = PacServer.LOCAL_SOCKS_PORT,
        killSwitch: Boolean = false,
        /** The login the server on [socksPort] demands; blank when it demands none. */
        username: String = "",
        password: String = "",
        /** How that server takes datagrams: [Udp.Associate] for a Go engine, [Udp.InTcp] for ghostlane-engine. */
        udp: Udp = Udp.Associate,
        /** True once the person has given this start up, which may be while the password is asked for. */
        abandoned: () -> Boolean = { false }
    ): Process = bringUp(Reader.Hev(hevBinary, hevSha256, username, password, udp), socksPort, killSwitch, abandoned)

    private suspend fun bringUp(
        reader: Reader,
        socksPort: Int,
        killSwitch: Boolean,
        abandoned: () -> Boolean
    ): Process {
        refused = false
        // Over a block that is being held the scripts are the kill switch's,
        // whatever the setting says by now (it may have been switched off and
        // the cleanup refused): the plain up script deletes and flushes before
        // it puts back, which would open the block on the way to a tunnel.
        val withSwitch = killSwitch || held
        // A marker left by a stop that never finished would have this tunnel's
        // pre-down take the block away without having been asked. Without the
        // switch nothing reads it, and nothing is touched.
        if (withSwitch) Files.deleteIfExists(stopAskedPath())
        // A tunnel process from before that nobody could end still holds the
        // tun: the app is not root and could not signal it, or the app was
        // killed with the tunnel up. A second one exits on finding the device
        // taken ("Device or resource busy"), so no connect gets through until
        // it is gone. Ending it needs root, which here is one more password,
        // in the one case where nothing else would do.
        // Not asked here for the engine's tunnel: root's program takes an
        // interface of the name away itself, with the one password.
        if (reader is Reader.Hev && tunExists()) {
            addLog("Linux TUN: a tunnel process from before still holds the tun; ending it first")
            // What follows decides. Before the kill switch's scripts, the
            // switch being on or its block held, only the process is ended
            // and every rule stays as it is: a block that stands under that
            // tunnel, held or not, is then never opened on the way to the new
            // one, and those scripts only add or replace and keep the
            // rp_filter values already saved. Before the plain scripts
            // everything that tunnel put in goes with it, as at a stop. Its
            // own pre-down is this file by now and removes nothing when hev
            // runs it, so nothing else would put back the rp_filter values it
            // saved, and the plain up script would save the zeroes that are
            // there now in their place: the next stop would "restore" those,
            // until the machine restarts.
            // Not the engines, either way: the one this session started is
            // running by now.
            val ending = if (withSwitch) {
                LinuxRoot.cleanup(endTunnelScriptContent() + dropUnderBlockLine() + "\n", LinuxRoot.Then.Keep)
            } else {
                LinuxRoot.cleanup(
                    cleanupScriptText(
                        removeBlockDevice = blockDeviceExists(),
                        endTunnel = true,
                        endEngines = false
                    ),
                    LinuxRoot.Then.Remove
                )
            }
            var denied: AdminRightsRefused? = null
            runCatching { runPrivileged(ending) }
                .onFailure {
                    denied = it as? AdminRightsRefused
                    addLog("Linux TUN: it could not be ended: ${denied?.said ?: it.message}")
                }
            // Still there: the password was not given. A new hev started now
            // would exit on finding the device taken, and until it did the
            // old tun, with its rule and route in place, would pass for the
            // new one being ready: Connected, said over a dialog that is
            // still open.
            if (tunExists()) {
                denied?.let {
                    refused = true
                    throw it
                }
                error(
                    "A tunnel from before still holds the tun and could not be ended: that needs the " +
                        "administrator's password. Connect again and give it"
                )
            }
        }
        startedWithKillSwitch = withSwitch
        removeOldRootFiles()
        Files.writeString(portNotePath(), socksPort.toString())
        // The scripts and the config are text handed to root, which writes
        // them in its own directory: nothing of root's is read from ours.
        val stopAsked = if (withSwitch) stopAskedPath().toString() else null
        val naming = enginesNaming()
        val gone = downScriptContent(LinuxRoot.RP_FILTER_STATE, stopAskedPath = stopAsked)
        val goneScript = if (naming != null) withEnginesEnded(gone, naming) else gone
        val stopScript = cleanupScriptText(
            removeBlockDevice = withSwitch || blockDeviceExists(),
            endTunnel = false,
            endEngines = true
        )
        val upScript = upScriptContent(LinuxRoot.RP_FILTER_STATE, withSwitch)
        val command: List<String>
        val stdin: String
        when (reader) {
            is Reader.Hev -> {
                command = LinuxRoot.hev(
                    hevSource = reader.binary.toString(),
                    hevSha256 = reader.sha256,
                    upScript = upScript,
                    downScript = downScriptContent(
                        LinuxRoot.RP_FILTER_STATE,
                        stopAskedPath = stopAsked,
                        endsRunDir = LinuxRoot.RUN_DIR
                    ),
                    goneScript = goneScript,
                    stopScript = stopScript
                )
                val config = configContent(
                    socksPort = socksPort,
                    postUpScript = LinuxRoot.UP_SCRIPT,
                    preDownScript = LinuxRoot.DOWN_SCRIPT,
                    username = reader.username,
                    password = reader.password,
                    udp = reader.udp
                )
                stdin = config + "\n" + LinuxRoot.CONFIG_END + "\n"
            }
            is Reader.Engine -> {
                // What an earlier run left under the name, as above: with the switch only the
                // process that holds it is ended and every rule stays.
                val clear = if (withSwitch) {
                    endTunnelScriptContent()
                } else {
                    cleanupScriptText(removeBlockDevice = blockDeviceExists(), endTunnel = true, endEngines = false)
                }
                command = LinuxRoot.tun(reader.uid, clear, upScript, goneScript, stopScript)
                stdin = LinuxRoot.CONFIG_END + "\n"
            }
        }
        val asRoot = privilege(command)
        // Nothing is asked of an app that is root already.
        val asks = asRoot != command
        val process = startPrivilegedProcess(asRoot, stdin = stdin)
        // Not over one that is still alive: a hev that could not be ended holds
        // the tun, the new one exits on finding it taken, and the one to
        // remember is the one that holds it.
        if (ownTunnel?.isAlive != true) ownTunnel = process
        val program = if (reader is Reader.Hev) "hev-socks5-tunnel" else "the tunnel's program"
        try {
            val said = waitForRoot(process, asks, abandoned, program)
            supervisor = process
            waitForTunReady(process, said, program, (reader as? Reader.Engine)?.tunnel)
            routesInstalled = true
            addLog("Linux TUN connected on $TUN_NAME")
            val armed = withSwitch && killSwitchRouteExists()
            // Nothing is held behind a tunnel that came up without the block:
            // the plain up script starts from an empty table, and a kernel
            // with no dummy device never had one.
            if (!armed) held = false
            if (armed) {
                addLog("Linux TUN: kill switch in place; if the tunnel's process stops, traffic is blocked on $KILL_SWITCH_DEVICE")
            } else if (withSwitch) {
                addLog(
                    "Linux TUN: the kill switch could not be put in place (no dummy network device on this " +
                        "system?); the tunnel is up without it"
                )
            }
            return process
        } catch (e: Exception) {
            if (e is AdminRightsRefused) refused = true
            withContext(NonCancellable) { stop(process) }
            throw e
        }
    }

    /**
     * Stops the tunnel's process and, unless the kill switch holds, removes
     * everything the tunnel put in.
     *
     * The process is the root program that runs hev ([LinuxRoot]): told to
     * stop, it ends hev and removes everything itself, with no second
     * password. A cleanup of the app's own, which asks again, is for what
     * that cannot reach: a tunnel left by an earlier run, or a program that
     * did not answer.
     *
     * The marker is written first, for hev's pre-down, which also runs on a
     * Ctrl-C in the terminal the app was started from.
     *
     * Held, the program is not told to stop: its input is closed, it ends hev
     * and the block stays. No marker is written: a pre-down that runs now has
     * not been asked.
     */
    suspend fun stop(process: Process?) {
        if (held) {
            stopProcess(process, ask = false)
            routesInstalled = false
            return
        }
        if (startedWithKillSwitch) {
            // Before the process is told to go: this is what its pre-down
            // looks for. If it cannot be written the pre-down keeps the block,
            // and the cleanup below removes it.
            runCatching { Files.writeString(stopAskedPath(), "") }
        }
        stopProcess(process, ask = true)

        // Refused at the start: nothing of this run is there to remove, and
        // what an earlier one left needs the answer that was just given.
        if (refused) {
            routesInstalled = false
            startedWithKillSwitch = false
            runCatching { Files.deleteIfExists(stopAskedPath()) }
            held = blockLeftStanding()
            return
        }

        if (routesInstalled) {
            waitForRoutesRemoved()
        }
        // The tunnel's process runs as root, and an app that does not cannot
        // end it: by kill(2) only root signals a root process, so the stop
        // above never arrived, and hev ignores the pipe the app closed. The
        // process is then still there, holding the tun, and the next connect's
        // would exit on finding the device taken. The cleanup runs as root,
        // so the cleanup ends it. The tun exists exactly as long as a process
        // holds it, which is what is asked here.
        val tunnelStillUp = tunExists()
        val blockDevice = blockDeviceExists()
        // A room's engine is root's as well. One that is still there is
        // reason enough for the cleanup by itself: a connect given up at the
        // tunnel's password dialog has an engine joined to its room and
        // nothing of a tunnel to remove.
        val engineStillThere = enginesLeft()
        if (tunnelStillUp || routeRuleExists() || routeTableExists() ||
            Files.exists(Path(LinuxRoot.RUN_DIR)) || blockDevice || engineStillThere
        ) {
            if (engineStillThere) {
                addLog(
                    "Linux TUN: the room's engine runs as root and the app's stop did not reach it; " +
                        "the cleanup ends it, which needs the administrator's password"
                )
            }
            runCatching {
                runPrivileged(
                    LinuxRoot.cleanup(
                        cleanupScriptText(removeBlockDevice = blockDevice, endTunnel = tunnelStillUp, endEngines = true),
                        LinuxRoot.Then.Remove
                    )
                )
            }.onFailure { addLog("Linux TUN route cleanup failed: ${it.message}") }
        }
        routesInstalled = false
        startedWithKillSwitch = false
        runCatching { Files.deleteIfExists(stopAskedPath()) }
        // The cleanup asks for the administrator, and the dialog can be
        // closed. The block is then still there, and saying "disconnected"
        // over it would leave a machine with no network and no reason given.
        held = blockLeftStanding()
        if (held) {
            addLog(
                "Linux TUN: the kill switch's block is still in place and holds this machine's traffic; " +
                    "connect again, or turn the kill switch off in the connection settings, to remove it"
            )
        }
    }

    /**
     * The hold is over: the user turned the switch off, or a new session is
     * verified and the block is back under a tunnel. From here a [stop] takes
     * everything out again.
     *
     * Nothing else ends it. Not a Cancel, not quitting the app, not a stop
     * some other part of the app asks for on its way to something else (the
     * "Lowest latency" selection stops before it measures): each of them
     * would be traffic let out by something other than the user's saying so.
     */
    fun endHold() {
        held = false
        refused = false
    }

    /**
     * The tunnel's process of a verified session is gone. True when the kill
     * switch's block is in place and is now kept: the [stop] that follows
     * leaves it alone, and so does every later one until [endHold].
     *
     * [wanted] is the setting as it is now. Switched off since the tunnel
     * started, the route is still in the table and still blocks, and the
     * session ends the way it does without the switch: with the cleanup.
     */
    suspend fun holdAfterTunDeath(wanted: Boolean): Boolean {
        held = wanted && startedWithKillSwitch && blockStands()
        if (held) {
            addLog(
                "Linux TUN: the tunnel's process stopped and the kill switch is holding this machine's traffic; " +
                    "it stays blocked until you connect again or turn the kill switch off"
            )
        }
        return held
    }

    /**
     * Asked once, when the app starts: whether a block from a previous run is
     * still in place, with no tunnel in front of it, or with one that leads
     * nowhere. The app was killed, or quit, or its cleanup was refused, while
     * the block stood, and the rules outlived it. It is kept like any other,
     * and the user is told why there is no network.
     */
    suspend fun findLeftoverBlock(): Boolean {
        if (routesInstalled) return false
        held = blockLeftStanding()
        marksAnotherRun = held
        if (held) {
            addLog(
                "Linux TUN: a kill switch block from a previous run is still in place and holds this machine's " +
                    "traffic; connect, or turn the kill switch off in the connection settings, to remove it"
            )
        }
        return held
    }

    /**
     * Before a server or a room is asked for by name: under a block that an
     * earlier run of the app left, this run is put in the place of that one,
     * or its questions would be dropped with everybody's and the connect that
     * ends the block would never get that far. Root does it, which is one more
     * password, here alone.
     */
    suspend fun letThisRunAsk() {
        if (!held || !marksAnotherRun) return
        runPrivileged(LinuxRoot.cleanup(markScriptContent(), LinuxRoot.Then.Keep))
        marksAnotherRun = false
    }

    /**
     * The app's own cleanup, as the text of a script for root to run once from
     * its own directory ([LinuxRoot.cleanup]); hev's pre-down is the same
     * file's name there.
     *
     * On a machine where the kill switch's device is not there to remove, it
     * is the plain down script, so that for someone who never turned the
     * switch on, what runs as root at a disconnect is what ran before.
     */
    private fun cleanupScriptText(
        removeBlockDevice: Boolean,
        endTunnel: Boolean,
        endEngines: Boolean
    ): String {
        val statePath = LinuxRoot.RP_FILTER_STATE
        val removal = if (removeBlockDevice) cleanupScriptContent(statePath) else downScriptContent(statePath)
        // The tunnel's process first, then the engines, then the removal: read
        // from the top of the file, since each is put right under the shebang.
        val naming = enginesNaming().takeIf { endEngines }
        val withEngines = if (naming != null) withEnginesEnded(removal, naming) else removal
        val whole = if (endTunnel) withTunnelEnded(withEngines) else withEngines
        // The engine's interface outlives its holder. Last: its routes are gone by now.
        return whole + "\nip link del $TUN_NAME 2>/dev/null || true"
    }

    /**
     * What tells hev's pre-down that the app asked for the stop. It is the
     * app's file, in the app's directory, written and removed by the app as
     * the user; the script, which runs as root, only asks whether it exists.
     */
    private fun stopAskedPath(): Path {
        return appDir().resolve("linux-tun-stop.asked")
    }

    /**
     * Waits for root's program to say it is about to start hev. Until then the
     * system may be asking the person for the password, so the tunnel's own
     * time limit does not run yet. Read a byte at a time and only what is
     * there: what follows the line is the log reader's, and the wait can be
     * given up.
     */
    private suspend fun waitForRoot(process: Process, asks: Boolean, abandoned: () -> Boolean, program: String): String {
        val said = ByteArrayOutputStream()
        val output = process.inputStream
        val deadline = System.currentTimeMillis() + PASSWORD_TIMEOUT_MS
        fun ready() = said.toString(Charsets.UTF_8).contains(LinuxRoot.READY + "\n")
        if (asks) askingForPassword(true)
        try {
            while (!ready()) {
                if (abandoned()) throw CancellationException("Desktop start superseded")
                if (output.available() > 0) {
                    val next = output.read()
                    if (next >= 0) said.write(next)
                    continue
                }
                if (!process.isAlive) {
                    said.write(output.readBytes())
                    if (ready()) return beforeReady(said)
                    failedBeforeTheTunnel(process.exitValue(), said.toString(Charsets.UTF_8), program)
                }
                if (System.currentTimeMillis() > deadline) error("the password was not given in time")
                delay(TUN_READY_POLL_MS)
            }
            return beforeReady(said)
        } finally {
            if (asks) askingForPassword(false)
        }
    }

    /** What root's program said on the way to being ready, the up script's words among it. */
    private fun beforeReady(said: ByteArrayOutputStream): String =
        said.toString(Charsets.UTF_8).lineSequence()
            .filterNot { it == LinuxRoot.ROOT || it == LinuxRoot.READY }
            .filter { it.isNotBlank() }
            .joinToString("") { it + "\n" }

    private fun failedBeforeTheTunnel(exit: Int, output: String, program: String): Nothing {
        val words = output.lineSequence().filterNot { it == LinuxRoot.ROOT }.joinToString("\n").trim()
        refusalOf(exit, output)?.let { throw it }
        error(
            buildString {
                append("$program exited before $TUN_NAME was ready")
                if (words.isNotBlank()) append(": ").append(words)
            }
        )
    }

    /**
     * The tun, its rule and route are there and the up script has said it is
     * done. A script that could not do all of its work says why, and that is
     * the failure of the connect: the rule alone may be an earlier session's
     * block, and is no proof of this one.
     */
    private suspend fun waitForTunReady(process: Process, before: String, program: String, engine: EngineTunnel?) {
        val deadline = System.currentTimeMillis() + readyTimeoutMs
        val said = ByteArrayOutputStream()
        said.write(before.toByteArray(Charsets.UTF_8))
        var routed = false
        val output = process.inputStream
        fun read() {
            while (output.available() > 0) {
                val next = output.read()
                if (next < 0) return
                said.write(next)
            }
        }
        while (System.currentTimeMillis() < deadline) {
            val alive = process.isAlive
            if (alive) read() else said.write(output.readBytes())
            val words = said.toString(Charsets.UTF_8)
            upFailure(words)?.let { why ->
                logSaid(words)
                error(why.replaceFirstChar(Char::uppercase))
            }
            if (!alive) {
                error(
                    buildString {
                        append("$program exited before $TUN_NAME was ready")
                        if (words.isNotBlank()) append(": ").append(words.trim())
                    }
                )
            }
            routed = words.lineSequence().any { it == UP_SAID } &&
                interfaceExists(TUN_NAME) && routeRuleExists() && routeTableExists()
            if (routed && engine?.taken != false) {
                logSaid(words)
                return
            }
            delay(TUN_READY_POLL_MS)
        }
        logSaid(said.toString(Charsets.UTF_8))
        error(if (routed) "the engine did not take $TUN_NAME" else "$TUN_NAME routes were not installed")
    }

    /**
     * The engine says it lost the interface. When the interface is really gone,
     * root's program is let go: it takes the rest down as for an app that is
     * gone, the kill switch's block staying, and its end is the tunnel's, which
     * is watched as hev's is. False when the interface still stands: the engine
     * that said so was one on its way out.
     */
    suspend fun engineLost(process: Process): Boolean {
        if (interfaceExists(TUN_NAME)) return false
        runCatching { process.outputStream.close() }
        return true
    }

    private fun logSaid(words: String) {
        namesStayInTunnel = words.lineSequence().any { it == UNMARKED_SAID }
        words.lineSequence().filter { it.isNotBlank() && it != UP_SAID }.forEach { addLog("Linux TUN: $it") }
    }

    private suspend fun interfaceExists(name: String): Boolean = withContext(Dispatchers.IO) {
        ip(listOf("link", "show", name)) != null
    }

    /** The tun under its name or under the one an earlier version gave it. */
    private suspend fun tunExists(): Boolean = TUN_NAMES.any { interfaceExists(it) }

    private suspend fun blockDeviceExists(): Boolean = KILL_SWITCH_DEVICES.any { interfaceExists(it) }

    private suspend fun routeRuleExists(): Boolean = withContext(Dispatchers.IO) {
        ip(listOf("rule", "show")).orEmpty().lineSequence().any { line ->
            val trimmed = line.trim()
            (trimmed.startsWith("$TUN_RULE_PREF:") || trimmed.contains("pref $TUN_RULE_PREF")) &&
                trimmed.contains("lookup $ROUTE_TABLE")
        }
    }

    private suspend fun routeTableExists(): Boolean = withContext(Dispatchers.IO) {
        ip(listOf("route", "show", "table", ROUTE_TABLE)).orEmpty().lineSequence().any { line ->
            TUN_NAMES.any { line.trim().startsWith("default dev $it ") || line.trim() == "default dev $it" }
        }
    }

    /** Whether the kill switch's own route is in the tun's table, with or without the tun's beside it. */
    private suspend fun killSwitchRouteExists(): Boolean = withContext(Dispatchers.IO) {
        LinuxKillSwitch.routeStands(ip(listOf("route", "show", "table", ROUTE_TABLE)).orEmpty())
    }

    /**
     * Whether the block is in force: the rule that sends everyone's lookups to
     * the tun's table, and in that table the route that drops them. Either
     * alone blocks nothing.
     */
    private suspend fun blockStands(): Boolean = routeRuleExists() && killSwitchRouteExists()

    /**
     * Whether the block stands with nothing in front of it that carries: no
     * tun at all, a hev of this controller's own that could not be ended, or
     * a tun that hands what it takes to nobody ([tunnelLeadsNowhere]). A tun
     * whose port answers is somebody's running tunnel, a second window of
     * this app or cores that outlived it: saying "the tunnel is down" over it
     * would be wrong, and offering to remove the block would take a live
     * tunnel's rules away.
     *
     * Asked when the app starts and after every stop. After a stop too: a
     * hold found at the start behind a tunnel from an earlier run has no hev
     * of this controller's, and a cleanup whose dialog was then closed left
     * the app saying "disconnected" over a machine that was still blocked.
     */
    private suspend fun blockLeftStanding(): Boolean =
        blockStands() && (ownTunnel?.isAlive == true || !tunExists() || tunnelLeadsNowhere())

    /**
     * Whether the tun that is there hands what it takes to nobody. hev runs
     * as root and outlives an app that could not end it, one that quit with
     * the cleanup's dialog closed. The cores it pointed at went with the app,
     * so nothing answers on the port its config names, and the machine behind
     * it has no network: that is a hold, and has to be said. A port that
     * answers is somebody's running line, a second window of this app or
     * cores that outlived a killed one, and is left alone.
     */
    private suspend fun tunnelLeadsNowhere(): Boolean = withContext(Dispatchers.IO) {
        if (!tunExists()) return@withContext false
        val port = runCatching { Files.readString(portNotePath()).trim().toInt() }.getOrNull()
            ?: return@withContext false
        runCatching {
            java.net.Socket().use {
                it.connect(java.net.InetSocketAddress(PacServer.LOCAL_SOCKS_HOST, port), PORT_ASK_MS)
            }
            false
        }.getOrDefault(true)
    }

    /**
     * The port hev was started for, in the app's own file: hev's config is
     * root's now, in root's directory, and holds the login as well.
     */
    private fun portNotePath(): Path = appDir().resolve("linux-tun.port")

    /** What an earlier version of the app left in its own directory, which root no longer reads. */
    private fun removeOldRootFiles() {
        for (name in listOf("linux-tun.yml", "linux-tun-up.sh", "linux-tun-down.sh", "linux-rp-filter.state")) {
            runCatching { Files.deleteIfExists(appDir().resolve(name)) }
        }
    }

    /**
     * Whether a process whose command line names an engine's config is
     * running. Asked as the user: /proc tells anyone the command line of
     * root's processes too.
     */
    private suspend fun enginesLeft(): Boolean = withContext(Dispatchers.IO) {
        val naming = enginesNaming()?.toByteArray() ?: return@withContext false
        runCatching {
            Files.newDirectoryStream(Path("/proc")) { entry ->
                entry.fileName.toString().all(Char::isDigit)
            }.use { processes ->
                processes.any { process ->
                    runCatching { namedIn(Files.readAllBytes(process.resolve("cmdline")), naming) }.getOrDefault(false)
                }
            }
        }.getOrDefault(false)
    }

    private suspend fun waitForRoutesRemoved() {
        val deadline = System.currentTimeMillis() + ROUTE_CLEANUP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (!routeRuleExists()) return
            delay(TUN_READY_POLL_MS)
        }
    }

    private suspend fun runPrivileged(command: List<String>) {
        runPrivilegedCommand(command)
    }

    private suspend fun runPrivilegedCommand(command: List<String>): String = withContext(Dispatchers.IO) {
        val process = ProcessBuilder(privilege(command))
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            refusalOf(exitCode, output)?.let { throw it }
            error("the privileged step failed with code $exitCode: $output")
        }
        output
    }

    /** Starts [command], which is already the one that runs it as root. */
    private fun startPrivilegedProcess(command: List<String>, stdin: String): Process {
        val process = ProcessBuilder(command)
            .redirectErrorStream(true)
            .start()
        // hev's config, which may carry the SOCKS login: on standard input and
        // not on a command line, where every user's ps would show it. The pipe
        // stays open: it is how the program is told to stop, and how it learns
        // that the app is gone.
        runCatching {
            process.outputStream.write(stdin.toByteArray(Charsets.UTF_8))
            process.outputStream.flush()
        }
        return process
    }

    /**
     * Ends the root program. One that is running is told ([ask]: take the
     * tunnel down, block and all) or just has its input closed, and is given
     * the time to do it. One that never got that far is pkexec still asking,
     * which the user's own signal can end.
     */
    private fun stopProcess(process: Process?, ask: Boolean) {
        if (process == null) return
        if (ask) {
            runCatching {
                process.outputStream.write((LinuxRoot.STOP_WORD + "\n").toByteArray())
                process.outputStream.flush()
            }
        }
        runCatching { process.outputStream.close() }
        if (process === supervisor) {
            supervisor = null
            if (process.waitFor(SUPERVISOR_STOP_TIMEOUT_MS, TimeUnit.MILLISECONDS)) return
        }
        if (!process.isAlive) return
        process.toHandle().descendants().forEach { it.destroy() }
        process.destroy()
        if (!process.waitFor(PROCESS_STOP_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            process.toHandle().descendants().forEach { it.destroyForcibly() }
            process.destroyForcibly()
            process.waitFor(PROCESS_KILL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }
    }

    internal companion object {
        const val TUN_NAME = "ghostlane-app0"

        /** What earlier versions called the tun: one can still stand after an update. */
        const val OLD_TUN_NAME = "olcbox0"
        val TUN_NAMES = listOf(TUN_NAME, OLD_TUN_NAME)
        const val TUN_MTU = 1500
        const val TUN_IPV4_ADDRESS = "10.0.88.88"

        /** The user this app runs as, and the engine with it. */
        private fun uidOfThisApp(): String = runCatching { userOf(Files.readString(Path("/proc/self/status"))) }.getOrNull()
            ?: error("the user this app runs as could not be read, and the tunnel's interface is made for it")

        /** The user of a process, out of its `/proc/<pid>/status`. */
        internal fun userOf(status: String): String? =
            status.lineSequence().firstOrNull { it.startsWith("Uid:") }
                ?.removePrefix("Uid:")?.trim()?.split(Regex("\\s+"))?.firstOrNull()
                ?.takeIf { uid -> uid.isNotEmpty() && uid.all(Char::isDigit) }

        const val MAPDNS_ADDRESS = "1.1.1.1"
        const val MAPDNS_NETWORK = "100.64.0.0"
        const val MAPDNS_NETMASK = "255.192.0.0"
        const val ROUTE_TABLE = "51820"
        /** Where the local network's rules stand, ahead of the tun's. */
        const val LOCAL_RULE_PREF = "10"
        const val TUN_RULE_PREF = "20"

        /** Private, link-local and multicast: what is reached beside the tun where the machine has a route to it. */
        val LOCAL_NETWORKS = listOf(
            "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "224.0.0.0/4",
            "255.255.255.255/32", "fc00::/7", "fe80::/10", "ff00::/8"
        )
        private const val PRIVATE_V4 = "10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16, 169.254.0.0/16"

        /** The nft table that keeps names in the tunnel. */
        const val NFT_TABLE = "ghostlane_app"

        /**
         * Whether this Linux can tell the app's own packets apart, asked before a session starts:
         * the up script's `socket cgroupv2` match is of kernel 5.13, and it needs cgroup v2.
         */
        fun canMarkOwnPackets(release: String, mounts: String, selfCgroup: String): Boolean {
            val (major, minor) = Regex("""^(\d+)\.(\d+)""").find(release)?.destructured ?: return false
            if (major.toInt() < 5 || major.toInt() == 5 && minor.toInt() < 13) return false
            return mounts.lineSequence().any { it.split(' ').getOrNull(2) == "cgroup2" } &&
                selfCgroup.lineSequence().any { it.startsWith("0::") }
        }

        /** [canMarkOwnPackets] of this machine. */
        fun machineCanMarkOwnPackets(): Boolean = canMarkOwnPackets(
            System.getProperty("os.version").orEmpty(),
            runCatching { File("/proc/mounts").readText() }.getOrDefault(""),
            runCatching { File("/proc/self/cgroup").readText() }.getOrDefault("")
        )

        /** The control group of the app and its engine, which may ask the network's resolver. */
        const val BESIDE_GROUP = "ghostlane-beside"

        /** What the up script says when it is done, and in front of why it is not. */
        const val UP_SAID = "ghostlane: up"
        const val UP_FAILED = "ghostlane: up failed: "

        /** What the up script says where the firewall cannot let the app's own questions out. */
        const val UNMARKED_SAID =
            "ghostlane: the app could not be marked, so its own name questions stay in the tunnel too"

        /** The kill switch's dummy device ([LinuxKillSwitch]). */
        const val KILL_SWITCH_DEVICE = "ghostlane-ks0"
        const val OLD_KILL_SWITCH_DEVICE = "olcboxks0"
        val KILL_SWITCH_DEVICES = listOf(KILL_SWITCH_DEVICE, OLD_KILL_SWITCH_DEVICE)

        /** The last metric there is: the tun's own default, at 0, wins for as long as the tun exists. */
        const val KILL_SWITCH_METRIC = "4294967295"
        const val TUN_READY_TIMEOUT_MS = 10_000L
        const val TUN_READY_POLL_MS = 100L
        const val ROUTE_CLEANUP_TIMEOUT_MS = 2_000L
        const val PROCESS_STOP_TIMEOUT_MS = 3_000L
        const val PROCESS_KILL_TIMEOUT_MS = 1_000L

        /** The longest the system's password question is waited on. */
        const val PASSWORD_TIMEOUT_MS = 5 * 60_000L

        /** hev's four seconds, the scripts, and the engines' three. */
        const val SUPERVISOR_STOP_TIMEOUT_MS = 15_000L

        /** How long a leftover tunnel's port is given to answer; it is on this machine. */
        const val PORT_ASK_MS = 500

        /** The port hev hands what it takes to, read back from a config [configContent] wrote. */
        internal fun socksPortOf(config: String): Int? =
            config.lineSequence()
                .dropWhile { it.trim() != "socks5:" }
                .drop(1)
                .takeWhile { it.startsWith(" ") }
                .firstOrNull { it.trim().startsWith("port:") }
                ?.substringAfter("port:")
                ?.trim()
                ?.toIntOrNull()

        fun configContent(
            socksPort: Int = PacServer.LOCAL_SOCKS_PORT,
            postUpScript: String? = null,
            preDownScript: String? = null,
            username: String = "",
            password: String = "",
            udp: Udp = Udp.Associate
        ): String {
            return buildString {
                appendLine("tunnel:")
                appendLine("  name: $TUN_NAME")
                appendLine("  mtu: $TUN_MTU")
                appendLine("  multi-queue: false")
                appendLine("  ipv4: $TUN_IPV4_ADDRESS")
                if (!postUpScript.isNullOrBlank()) {
                    appendLine("  post-up-script: $postUpScript")
                }
                if (!preDownScript.isNullOrBlank()) {
                    appendLine("  pre-down-script: $preDownScript")
                }
                appendLine()
                appendLine("socks5:")
                appendLine("  address: ${PacServer.LOCAL_SOCKS_HOST}")
                appendLine("  port: $socksPort")
                // The login the server on that port demands, when it demands
                // one. The olcRTC engine started with a SOCKS login refuses a
                // client that offers none, and this file carried none: with a
                // login set in the settings a room in the Linux tunnel said
                // Connected, because the check asks the engine directly, and
                // carried nothing, because hev was turned away. A login is a
                // username, as everywhere else that sends or demands one.
                if (username.isNotBlank()) {
                    appendLine("  username: '${yamlSingleQuoted(username)}'")
                    appendLine("  password: '${yamlSingleQuoted(password)}'")
                }
                // Standard UDP ASSOCIATE for a Go engine. 'tcp' is hev's own UDP-in-TCP
                // command (0x05), which none of the Go servers on this port speaks:
                // sing-box, Xray and the olcRTC engine refuse it, so every UDP flow died
                // at its first packet (the Android fix, HevTunnelConfig, has the
                // details). ghostlane-engine is the other way round ([Udp.InTcp]).
                appendLine("  udp: '${udp.word}'")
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
            }.trimEnd()
        }

        /**
         * Nothing goes beside the tunnel for being root's: what root runs, and
         * what the machine forwards for a container or a virtual machine, looks
         * the tun's table up like everything else. hev talks to loopback alone.
         *
         * What stays off the tun is the local network, named range by range
         * ([LOCAL_NETWORKS]) and only where the main table has a route of its
         * own for it (`suppress_prefixlength 0`): a range the machine has no
         * route to still goes into the tunnel.
         *
         * Ports 53 and 853 leave by loopback and the tun alone, by an nft table
         * of ours ([NFT_TABLE]), whoever asks and whatever it is bound to: a
         * socket bound to the network's interface passes the tun's routes, and
         * systemd-resolved binds its questions to a link. The one exception is
         * the mark of ours: the app and the programs it starts are put into a
         * control group of their own below the app's own ([BESIDE_GROUP]), so
         * the engine can ask the network's resolver for its server's name. A
         * question to a resolver on the local network is turned into one for the
         * tun's resolver, so a machine or a container that was told the router
         * still finds names, through the tunnel.
         *
         * IPv6 is claimed and blackholed, not carried. Claimed because
         * installing IPv4 rules alone leaves the machine's IPv6 default route
         * on the physical interface, and a browser, which prefers IPv6, then
         * reaches every dual-stack site outside the tunnel. Blackholed rather
         * than relayed because whether the far end has working IPv6 is a
         * property of each server. A line bound to the physical interface
         * passes over this blackhole as it passes over the tun's IPv4 route.
         * Every `ip -6` line tolerates failure: a kernel built without IPv6 has
         * no such tables.
         *
         * The script says [UP_SAID] when all of it is in, or [UP_FAILED] and
         * why, and the start waits for one of the two.
         *
         * With [killSwitch] the script is another one, [killSwitchUpScript].
         */
        fun upScriptContent(
            rpFilterStatePath: String = "/tmp/olcbox-rp-filter.state",
            killSwitch: Boolean = false,
            appPid: Long = ProcessHandle.current().pid()
        ): String {
            val statePath = shellSingleQuote(rpFilterStatePath)
            if (killSwitch) return killSwitchUpScript(statePath, appPid)
            val head = """
                #!/bin/sh
                set -eu
                rp_filter_state=$statePath
            """.trimIndent()
            val clear = """
                ip rule del lookup $ROUTE_TABLE pref $TUN_RULE_PREF 2>/dev/null || true
                ip route flush table $ROUTE_TABLE 2>/dev/null || true
                : > "${'$'}rp_filter_state"
                for setting in /proc/sys/net/ipv4/conf/*/rp_filter; do
                  if [ -r "${'$'}setting" ]; then
                    value=${'$'}(cat "${'$'}setting")
                    printf '%s=%s\n' "${'$'}setting" "${'$'}value" >> "${'$'}rp_filter_state"
                    printf '0\n' > "${'$'}setting" 2>/dev/null || true
                  fi
                done
                ip link set $TUN_NAME up
            """.trimIndent()
            val route4 = """
                ip route add default dev $TUN_NAME table $ROUTE_TABLE
            """.trimIndent()
            val rule4 = """
                ip rule add lookup $ROUTE_TABLE pref $TUN_RULE_PREF
            """.trimIndent()
            val six = """
                ip -6 rule del lookup $ROUTE_TABLE pref $TUN_RULE_PREF 2>/dev/null || true
                ip -6 route flush table $ROUTE_TABLE 2>/dev/null || true
                ip -6 route add blackhole default table $ROUTE_TABLE 2>/dev/null || true
            """.trimIndent()
            val rule6 = """
                ip -6 rule add lookup $ROUTE_TABLE pref $TUN_RULE_PREF 2>/dev/null || true
                echo "$UP_SAID"
            """.trimIndent()
            return listOf(
                head, oldRootRules(), localRules("del"), clear, guardLines(appPid), namesLines(),
                route4, localRules("add", "-4"), rule4, six, localRules("add", "-6"), rule6
            ).joinToString("\n")
        }

        /**
         * The up script with the kill switch ([LinuxKillSwitch] says what the
         * route is and why it is that one).
         *
         * It takes nothing of the block away. The plain script starts clean by
         * deleting the rules and flushing the table before it puts them back,
         * and between the two every lookup falls through to the main table.
         * That is the leak itself when the script runs for a reconnect over a
         * block that is standing. So every line here adds what is missing or
         * replaces what is there (`ip route replace`, and `ip rule add`, whose
         * "File exists" is the answer wanted; the nft table is replaced in one
         * transaction), the dummy's route goes in first, and a second run
         * leaves what the first one did.
         *
         * The dummy's lines tolerate failure, as the `ip -6` ones do: a kernel
         * without the dummy module still gets its tunnel, without the block,
         * and [start] says so in the log.
         *
         * rp_filter is saved once. The plain script writes the file anew at
         * every start; here the file of a session whose block is standing
         * holds the machine's own values, and what `/proc` has by now is the
         * zeroes that session wrote. Only a setting the file does not have is
         * added to it.
         */
        private fun killSwitchUpScript(statePath: String, appPid: Long): String {
            val head = """
                #!/bin/sh
                set -eu
                rp_filter_state=$statePath
                ip link add $KILL_SWITCH_DEVICE type dummy 2>/dev/null || true
                ip link set $KILL_SWITCH_DEVICE up 2>/dev/null || true
                ip route replace default dev $KILL_SWITCH_DEVICE metric $KILL_SWITCH_METRIC table $ROUTE_TABLE 2>/dev/null || true
                [ -e "${'$'}rp_filter_state" ] || : > "${'$'}rp_filter_state"
                for setting in /proc/sys/net/ipv4/conf/*/rp_filter; do
                  if [ -r "${'$'}setting" ]; then
                    if ! grep -qF -- "${'$'}setting=" "${'$'}rp_filter_state"; then
                      value=${'$'}(cat "${'$'}setting")
                      printf '%s=%s\n' "${'$'}setting" "${'$'}value" >> "${'$'}rp_filter_state"
                    fi
                    printf '0\n' > "${'$'}setting" 2>/dev/null || true
                  fi
                done
                ip link set $TUN_NAME up
            """.trimIndent()
            val routes = """
                ip route replace default dev $TUN_NAME table $ROUTE_TABLE
            """.trimIndent()
            val rule4 = """
                ip rule add lookup $ROUTE_TABLE pref $TUN_RULE_PREF 2>/dev/null || true
                ip -6 route replace blackhole default table $ROUTE_TABLE 2>/dev/null || true
            """.trimIndent()
            val rule6 = """
                ip -6 rule add lookup $ROUTE_TABLE pref $TUN_RULE_PREF 2>/dev/null || true
                echo "$UP_SAID"
            """.trimIndent()
            return listOf(
                head, guardLines(appPid), namesLines(), routes, localRules("add", "-4"), rule4,
                localRules("add", "-6"), rule6, oldRootRules()
            ).joinToString("\n")
        }

        /** The rules an earlier version let root past the tunnel by: one can outlive the update. */
        private fun oldRootRules(): String = listOf("ip", "ip -6").joinToString("\n") {
            "$it rule del uidrange 0-0 lookup main pref $LOCAL_RULE_PREF 2>/dev/null || true"
        }

        /**
         * The local network's rules, [verb] `add` or `del`, of one family or of
         * both. Every line tolerates failure: a rule that is there, or is not.
         */
        private fun localRules(verb: String, family: String? = null): String =
            LOCAL_NETWORKS.filter { family == null || family == familyOf(it) }.joinToString("\n") {
                val ip = if (familyOf(it) == "-6") "ip -6" else "ip"
                "$ip rule $verb to $it lookup main suppress_prefixlength 0 pref $LOCAL_RULE_PREF 2>/dev/null || true"
            }

        private fun familyOf(network: String): String = if (':' in network) "-6" else "-4"

        /** The guard on names alone, put in anew for the app of [appPid]: [letThisRunAsk]. */
        internal fun markScriptContent(appPid: Long = ProcessHandle.current().pid()): String =
            "#!/bin/sh\nset -eu\n" + guardLines(appPid) + "\n"

        /** The nft table of [upScriptContent], with the app put into the group it lets out. */
        private fun guardLines(appPid: Long): String = """
            fail() { printf '$UP_FAILED%s\n' "${'$'}1"; exit 1; }
            command -v nft >/dev/null 2>&1 || fail "nft is not installed (the nftables package), and without it names could leave outside the tunnel"
            mark=
            group=${'$'}(awk '${'$'}3 == "cgroup2" { print ${'$'}2; exit }' /proc/mounts)
            own=${'$'}(sed -n 's/^0:://p' /proc/$appPid/cgroup 2>/dev/null || true)
            if [ -n "${'$'}group" ] && [ -n "${'$'}own" ]; then
              case "${'$'}own" in
                */$BESIDE_GROUP) beside=${'$'}own ;;
                *) beside=${'$'}{own%/}/$BESIDE_GROUP ;;
              esac
              if mkdir -p "${'$'}group${'$'}beside" 2>/dev/null; then
                todo=$appPid
                while [ -n "${'$'}todo" ]; do
                  next=
                  for p in ${'$'}todo; do
                    printf '%s\n' "${'$'}p" 2>/dev/null > "${'$'}group${'$'}beside/cgroup.procs" || true
                    for c in ${'$'}(cat /proc/"${'$'}p"/task/*/children 2>/dev/null); do next="${'$'}next ${'$'}c"; done
                  done
                  todo=${'$'}next
                done
                beside=${'$'}{beside#/}
                level=${'$'}(printf '%s\n' "${'$'}beside" | awk -F/ '{ print NF }')
                mark="socket cgroupv2 level ${'$'}level \"${'$'}beside\" accept"
              fi
            fi
            guard() {
              cat <<GUARD
            table inet $NFT_TABLE
            delete table inet $NFT_TABLE
            table inet $NFT_TABLE {
              chain names {
                type nat hook output priority -100; policy accept;
                ${'$'}1
                meta l4proto { tcp, udp } th dport 53 ip daddr { $PRIVATE_V4 } fib daddr type != local dnat ip to $MAPDNS_ADDRESS
              }
              chain forwarded_names {
                type nat hook prerouting priority -100; policy accept;
                meta l4proto { tcp, udp } th dport 53 ip daddr { $PRIVATE_V4 } fib daddr type != local dnat ip to $MAPDNS_ADDRESS
              }
              chain output {
                type filter hook output priority 0; policy accept;
                oifname "lo" accept
                oifname "$TUN_NAME" accept
                ${'$'}1
                meta l4proto { tcp, udp } th dport { 53, 853 } drop
              }
              chain forward {
                type filter hook forward priority 0; policy accept;
                oifname "$TUN_NAME" accept
                meta l4proto { tcp, udp } th dport { 53, 853 } drop
              }
            }
            GUARD
            }
            if [ -z "${'$'}mark" ] || ! guard "${'$'}mark" | nft -f -; then
              echo "$UNMARKED_SAID"
              guard "" | nft -f - || fail "the firewall refused the rules that keep names in the tunnel"
            fi
        """.trimIndent()

        /**
         * resolved is told to ask through the tun. Where it runs, a refusal
         * fails the start: its questions would be dropped by the table above,
         * and nobody would know why.
         */
        private fun namesLines(): String = """
            if command -v resolvectl >/dev/null 2>&1 && resolvectl status >/dev/null 2>&1; then
              resolvectl dns $TUN_NAME $MAPDNS_ADDRESS >/dev/null 2>&1 &&
                resolvectl domain $TUN_NAME '~.' >/dev/null 2>&1 &&
                resolvectl default-route $TUN_NAME yes >/dev/null 2>&1 ||
                fail "systemd-resolved refused to ask names through the tunnel, so they would not go into it"
            fi
        """.trimIndent()

        /**
         * hev's pre-down. Without [stopAskedPath] it is what it has always
         * been, to the byte, and takes everything down whoever stopped hev.
         *
         * With it, the kill switch is on. hev runs this whenever it stops in
         * an orderly way, also when nobody asked it to; for the hev built
         * here that is a SIGINT, which a Ctrl-C in the terminal the app was
         * started from sends to hev as it does to the app. Taking the rules
         * down then is the leak the switch exists to close, so the script
         * does nothing at all unless the file the app writes just before it
         * stops hev is there; when it is, it does what [cleanupScriptContent]
         * does. The script only asks whether the file exists. It runs as root
         * and the path is the user's, so it neither reads the file nor
         * removes it: the app does that, as the user.
         */
        fun downScriptContent(
            rpFilterStatePath: String = "/tmp/olcbox-rp-filter.state",
            stopAskedPath: String? = null,
            endsRunDir: String? = null
        ): String {
            if (stopAskedPath != null) return removalScript(rpFilterStatePath, stopAskedPath, endsRunDir)
            val statePath = shellSingleQuote(rpFilterStatePath)
            val head = """
                #!/bin/sh
                rp_filter_state=$statePath
            """.trimIndent()
            val body = """
                ip rule del lookup $ROUTE_TABLE pref $TUN_RULE_PREF 2>/dev/null || true
                ip route flush table $ROUTE_TABLE 2>/dev/null || true
                ip -6 rule del lookup $ROUTE_TABLE pref $TUN_RULE_PREF 2>/dev/null || true
                ip -6 route flush table $ROUTE_TABLE 2>/dev/null || true
                nft delete table inet $NFT_TABLE 2>/dev/null || true
                if command -v resolvectl >/dev/null 2>&1; then
                  resolvectl revert $TUN_NAME >/dev/null 2>&1 || true
                fi
                if [ -r "${'$'}rp_filter_state" ]; then
                  while IFS='=' read -r setting value; do
                    case "${'$'}setting" in
                      /proc/sys/net/ipv4/conf/*/rp_filter)
                        [ -w "${'$'}setting" ] && printf '%s\n' "${'$'}value" > "${'$'}setting" 2>/dev/null || true
                        ;;
                    esac
                  done < "${'$'}rp_filter_state"
                  rm -f "${'$'}rp_filter_state"
                fi
            """.trimIndent()
            return listOf(head, oldRootRules(), localRules("del"), body).joinToString("\n") + runDirEnd(endsRunDir)
        }

        /**
         * What hev's pre-down adds at its end: root's directory goes with the
         * tunnel it was made for. hev runs the script with the tun's name and
         * index; the app's own cleanup runs it with none and takes the
         * directory away itself.
         */
        private fun runDirEnd(runDir: String?): String =
            if (runDir == null) "" else "\n" + """
                if [ "${'$'}#" -gt 0 ]; then
                  cd /
                  ${LinuxRoot.unmountLine(shellSingleQuote(runDir))}
                  rm -rf -- ${shellSingleQuote(runDir)}
                fi
            """.trimIndent()

        /**
         * The app's own cleanup where the kill switch's device exists, run as
         * root when hev's pre-down has not already done the work: a hev that
         * was killed outright never ran it, and with the kill switch on one
         * that did run it kept the block. It removes everything a tunnel of
         * this app can have put in, the device included, whatever the switch
         * says now: a block outlives the setting that asked for it.
         */
        fun cleanupScriptContent(
            rpFilterStatePath: String = "/tmp/olcbox-rp-filter.state"
        ): String = removalScript(rpFilterStatePath, stopAskedPath = null)

        /**
         * Everything out: the rules, the table, the kill switch's device,
         * resolved's settings for the tun, and rp_filter as it was. With
         * [stopAskedPath], only when that file exists.
         *
         * Two blocks joined by a newline, each trimmed by itself: a piece put
         * into a raw string with its own line breaks would set the indent
         * `trimIndent` takes off to nothing, and leave the shebang indented.
         */
        private fun removalScript(rpFilterStatePath: String, stopAskedPath: String?, endsRunDir: String? = null): String {
            val statePath = shellSingleQuote(rpFilterStatePath)
            val head = if (stopAskedPath == null) {
                """
                    #!/bin/sh
                    rp_filter_state=$statePath
                """.trimIndent()
            } else {
                val askedPath = shellSingleQuote(stopAskedPath)
                """
                    #!/bin/sh
                    rp_filter_state=$statePath
                    stop_asked=$askedPath
                    [ -e "${'$'}stop_asked" ] || exit 0
                """.trimIndent()
            }
            val body = """
                ip rule del lookup $ROUTE_TABLE pref $TUN_RULE_PREF 2>/dev/null || true
                ip route flush table $ROUTE_TABLE 2>/dev/null || true
                ip -6 rule del lookup $ROUTE_TABLE pref $TUN_RULE_PREF 2>/dev/null || true
                ip -6 route flush table $ROUTE_TABLE 2>/dev/null || true
                nft delete table inet $NFT_TABLE 2>/dev/null || true
                ip link del $KILL_SWITCH_DEVICE 2>/dev/null || true
                ip link del $OLD_KILL_SWITCH_DEVICE 2>/dev/null || true
                if command -v resolvectl >/dev/null 2>&1; then
                  resolvectl revert $TUN_NAME >/dev/null 2>&1 || true
                fi
                if [ -r "${'$'}rp_filter_state" ]; then
                  while IFS='=' read -r setting value; do
                    case "${'$'}setting" in
                      /proc/sys/net/ipv4/conf/*/rp_filter)
                        [ -w "${'$'}setting" ] && printf '%s\n' "${'$'}value" > "${'$'}setting" 2>/dev/null || true
                        ;;
                    esac
                  done < "${'$'}rp_filter_state"
                  rm -f "${'$'}rp_filter_state"
                fi
            """.trimIndent()
            return listOf(head, oldRootRules(), localRules("del"), body).joinToString("\n") + runDirEnd(endsRunDir)
        }

        /**
         * Ends whatever process holds the tun. For the scripts the app runs
         * as root, which is the only place it can be done from when the app
         * itself is not root.
         *
         * The app's own engine is left alone: it takes an interface of the name
         * as soon as there is one, and gives it up when the interface goes.
         *
         * The process is found by what it holds, not by its name or its
         * binary's path: the kernel says of every open tun descriptor which
         * device it is attached to (`iff:` in `/proc/<pid>/fdinfo`). It is
         * asked to stop the way hev stops in order, on SIGINT, which runs its
         * pre-down; one that has not gone after three seconds is killed.
         *
         * Asked once. hev's handler takes a second SIGINT, while it is
         * stopping, for a stop it has to wait out and never ends; and it
         * opens the tun without close-on-exec, so the pre-down it is then
         * running holds the tun as well and would be interrupted half way.
         * Tried against a stand-in that does both: asked every second, a
         * pre-down of a second and a half was cut and the process hung until
         * it was killed; asked once, it ended in order.
         *
         * hev runs its own scripts with the tun's name and index as
         * arguments, and the app runs this one with none. The pre-down hev is
         * told of is this same file, so without that test hev, stopping,
         * would be asked by its own pre-down to stop.
         */
        internal fun tunnelEndLines(): String = """
            if [ "${'$'}#" -eq 0 ]; then
              attempt=0
              while [ "${'$'}attempt" -lt 5 ]; do
                holders=${'$'}(grep -rlsE '^iff:[[:space:]]*($TUN_NAME|$OLD_TUN_NAME)${'$'}' /proc/[0-9]*/fdinfo 2>/dev/null | cut -d/ -f3 | sort -u | while read -r pid; do
                  case ${'$'}(cat /proc/"${'$'}pid"/comm 2>/dev/null) in (ghostlane-engin*) ;; (*) echo "${'$'}pid" ;; esac
                done)
                [ -n "${'$'}holders" ] || break
                case "${'$'}attempt" in
                  0) sig=INT ;;
                  1|2) sig= ;;
                  *) sig=KILL ;;
                esac
                if [ -n "${'$'}sig" ]; then
                  for pid in ${'$'}holders; do kill -"${'$'}sig" "${'$'}pid" 2>/dev/null || true; done
                fi
                attempt=${'$'}((attempt + 1))
                sleep 1
              done
            fi
        """.trimIndent()

        /** [script] with the tunnel's process ended first: right under its first line, the shebang. */
        internal fun withTunnelEnded(script: String): String {
            val shebang = script.substringBefore('\n')
            return shebang + "\n" + tunnelEndLines() + "\n" + script.substringAfter('\n')
        }

        /**
         * Ends every process whose command line names [naming], for the
         * cleanup the app runs as root. It is for the olcRTC engine, which in
         * the Linux tunnel runs as root like hev, so that the app's own stop
         * does not reach it either: it went on, joined to its room and
         * holding the session's port, until the next line it wrote met the
         * pipe the app had closed. [naming] is what the app's engine configs
         * are called, a directory and the beginning of a file name, which the
         * engine is started with: it finds the engine, and the sudo in front
         * of it where that is what started it. A program that happens to be
         * reading one of those files at that moment names it too and goes
         * with them; the files are the app's own and nothing else has a use
         * for them.
         *
         * The words go to grep on its standard input and not as an argument.
         * As an argument they are on grep's own command line, the list of
         * processes is made in the process that then becomes grep, and grep
         * finds itself: every round would kill a number that no longer
         * belongs to anyone, or by then to someone else.
         *
         * Asked to end, then killed after three seconds, and only when the
         * app runs the script, as [tunnelEndLines].
         *
         * The script and the program that runs it carry these words too, in
         * the text they were handed, and are left out.
         */
        internal fun engineEndLines(naming: String): String = """
            if [ "${'$'}#" -eq 0 ]; then
              naming=NAMING
              attempt=0
              while [ "${'$'}attempt" -lt 5 ]; do
                engines=${'$'}(printf '%s\n' "${'$'}naming" | grep -lasF -f - /proc/[0-9]*/cmdline 2>/dev/null | cut -d/ -f3 | sort -u | grep -vxF -e "${'$'}${'$'}" -e "${'$'}PPID" || true)
                [ -n "${'$'}engines" ] || break
                if [ "${'$'}attempt" -lt 3 ]; then sig=TERM; else sig=KILL; fi
                for pid in ${'$'}engines; do kill -"${'$'}sig" "${'$'}pid" 2>/dev/null || true; done
                attempt=${'$'}((attempt + 1))
                sleep 1
              done
            fi
        """.trimIndent().replace("NAMING", shellSingleQuote(naming))

        /** Whether [words] stand somewhere in [commandLine], as /proc gives it: the arguments, each ended by a zero. */
        internal fun namedIn(commandLine: ByteArray, words: ByteArray): Boolean {
            if (words.isEmpty() || words.size > commandLine.size) return false
            return (0..commandLine.size - words.size).any { at ->
                words.indices.all { i -> commandLine[at + i] == words[i] }
            }
        }

        /** [script] with the engines ended first: right under its first line, the shebang. */
        internal fun withEnginesEnded(script: String, naming: String): String {
            val shebang = script.substringBefore('\n')
            return shebang + "\n" + engineEndLines(naming) + "\n" + script.substringAfter('\n')
        }

        /**
         * An engine's interface outlives whoever held it, and hev is not started over one. It is
         * taken away only while the block's route stands behind its own, so that nothing is let out.
         */
        internal fun dropUnderBlockLine(): String =
            "ip route show table $ROUTE_TABLE 2>/dev/null | grep -q 'dev $KILL_SWITCH_DEVICE' && " +
                "ip link del $TUN_NAME 2>/dev/null || true"

        /** Ends the tunnel's process and removes nothing: for a start over a tunnel left from before. */
        internal fun endTunnelScriptContent(): String = "#!/bin/sh\n" + tunnelEndLines() + "\n"

        /** Why the up script could not finish, out of what it and hev printed. */
        internal fun upFailure(output: String): String? =
            output.split('\n').dropLast(1).firstOrNull { it.startsWith(UP_FAILED) }?.removePrefix(UP_FAILED)

        /** Inside single quotes YAML has one escape: a quote is written twice. */
        private fun yamlSingleQuoted(value: String): String = value.replace("'", "''")

        private fun shellSingleQuote(value: String): String {
            return "'${value.replace("'", "'\"'\"'")}'"
        }
    }
}

private fun runIp(args: List<String>): String? = runCatching {
    val process = ProcessBuilder(listOf("ip") + args).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().use { it.readText() }
    output.takeIf { process.waitFor(1, TimeUnit.SECONDS) && process.exitValue() == 0 }
}.getOrNull()

/**
 * pkexec answers 126 when its question was closed and 127 when the person was
 * not authorised. The same numbers out of a program that did start as root are
 * a fault of that program, which [LinuxRoot.ROOT] tells apart.
 */
internal fun refusalOf(exit: Int, output: String): AdminRightsRefused? =
    if ((exit == 126 || exit == 127) && LinuxRoot.ROOT !in output) {
        AdminRightsRefused(ADMIN_RIGHTS_REFUSED_NO_PROXY, output.trim().ifEmpty { "pkexec exited with $exit" })
    } else {
        null
    }

internal object LinuxPrivilege {
    fun command(command: List<String>): List<String> {
        if (isRoot()) return command
        val preferred = System.getenv("OLCBOX_LINUX_PRIVILEGE")?.lowercase()
        return when {
            preferred == "sudo" -> listOf("sudo", "-n") + command
            preferred == "pkexec" -> listOf("pkexec") + command
            executableExists("pkexec") -> listOf("pkexec") + command
            else -> listOf("sudo", "-n") + command
        }
    }

    private fun isRoot(): Boolean {
        return runCatching {
            val process = ProcessBuilder("id", "-u")
                .redirectErrorStream(true)
                .start()
            val uid = process.inputStream.bufferedReader().use { it.readText() }.trim()
            process.waitFor(1, TimeUnit.SECONDS) && uid == "0"
        }.getOrDefault(false)
    }

    private fun executableExists(name: String): Boolean {
        val path = System.getenv("PATH").orEmpty()
        return path.split(':')
            .filter { it.isNotBlank() }
            .map { Path(it).resolve(name) }
            .any { it.exists() && Files.isExecutable(it) }
    }
}
