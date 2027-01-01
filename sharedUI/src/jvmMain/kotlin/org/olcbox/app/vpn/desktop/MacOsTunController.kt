package org.olcbox.app.vpn.desktop

import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import org.olcbox.app.vpn.desktop.engine.LineRunner
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import kotlin.io.path.exists

/**
 * macOS TUN: asks the daemon for the tunnel, and keeps what the app must
 * know of the block behind it. The daemon makes a utun, and the engine takes it
 * and serves it itself ([engineTunnel]); a line of the external module, which has
 * no core of the engine's, has hev in front of its SOCKS port. Either is asked
 * for in typed fields, so that no config of the app's can name a script the
 * daemon would run as root.
 *
 * The routes are deliberately not this class's business. The helper lays them
 * around what the tunnel keeps out, and takes them away with it. That is why there is nothing here resembling the
 * up/down scripts the Linux controller needs and the route bookkeeping the
 * Windows one carries.
 *
 * Two things only root can hold are the daemon's, asked for here: who the system
 * asks for names while the tunnel runs, and the hold, which every tunnel has
 * behind it: nothing leaves beside the tunnel while it runs. The kill switch
 * ([MacKillSwitch]) is the hold that stays when the tunnel is gone. What this
 * class keeps of it is whether it is being held, which is the app's to decide:
 * the daemon only loads the rules and takes them away.
 */
internal class MacOsTunController(
    private val addLog: (String) -> Unit,
    private val client: TunnelDaemonClient = TunnelDaemonClient(),
    private val resolve: (String) -> List<String> = ::resolveAllAddresses,
    /** A name for the tun that no interface has: the block is written for it before it exists. */
    private val tunName: () -> String = ::freeTunName,
    /** The interface that carries the internet, which the engine binds to; null behind another VPN. */
    private val wayOut: () -> String? = { defaultInterfaceName() },
    /** The current helper's `tun` verb, over the same socket as the other verbs. */
    private val tunClient: MacTunDaemonClient = MacTunDaemonClient(),
    /** Where the engine asks the daemon for a tunnel's descriptor. */
    private val socket: String = TunnelDaemonClient.DEFAULT_SOCKET_PATH.toString(),
) : LineRunner {
    /**
     * Whether the tun that was last started answers the system's names, which
     * a helper from before [TunnelDaemonProtocol.PROTOCOL_HOLD] cannot be asked
     * for. What asks the system behind such a tun is answered by the tun
     * ([DesktopTunNames.RESOLVER]), so the name of a later line's server is not
     * asked of the system ([org.olcbox.app.vpn.desktop.engine.host.HostNameAsker]).
     */
    @Volatile var answersNames = false
        private set

    /** A tunnel this controller started is up, as far as it has been told. */
    @Volatile private var tunUp = false

    /** That tunnel was started behind the block, so the block is there to keep when it dies. */
    @Volatile private var armed = false

    /**
     * The block is being kept, as on Linux ([LinuxTunController.holdsTraffic]):
     * from the end of a verified session that nobody ended, or from a block
     * found at start, until [endHold]. While it is set no [stop] takes the
     * block away.
     */
    @Volatile private var held = false

    /**
     * A session's hold is kept without the kill switch, from the stop of one
     * tunnel to the start of the next ([stop], [endRestart]).
     */
    @Volatile private var between = false

    /**
     * Whether the daemon said, the last time it said anything, that the block
     * stands. A program the app starts itself gets nothing out beside the
     * tunnel then; one the helper starts does ([startLine]).
     */
    @Volatile override var blockStands = false
        private set

    /** What the helper last said it can do ([helperNow]): run a line's own program, and hold the traffic. */
    @Volatile private var runsLines = false

    /** Whether the helper that runs the line can be handed a line for its stdin, as it said when it started it. */
    @Volatile override var takesLines = false
        private set

    /** Hands [text] to the stdin of the line [pid] that the helper runs. */
    override suspend fun say(pid: Long, text: String): Boolean =
        takesLines && text.encodeToByteArray().size <= TunnelDaemonProtocol.LONGEST_SAID_LINE &&
            client.lineSay(pid, text) is DaemonReply.Ok

    /** Where the helper's copy of a line's program lies, which is the name a tun knows it by. */
    fun lineProgram(binary: Path): String = "${TunnelDaemonProtocol.LINES_DIR}/${binary.fileName}"

    /**
     * Has the helper run [binary] with [arguments], as this app's user and in
     * the tunnel's group. [said] is a file of this app's, there and empty: what
     * the program prints is appended to it, and read from it here as a
     * process's output is read.
     */
    override suspend fun startLine(binary: Path, arguments: List<String>, said: Path): Process {
        suspend fun ask() = client.line(binary.toString(), arguments, said.toString())
        var reply = ask()
        if (reply is DaemonReply.Failure && reply.restarting) {
            // The first connect after an update of the app, when the build
            // before it ran lines as well: [helperNow] tells only a helper
            // that cannot run one to make way, so this one is still the old
            // build's, and it steps aside when it is asked for the line. On
            // 1.0.464 that ended the connect, and was the first thing an
            // updated app said. The one on disk is asked instead.
            addLog("the tunnel helper was updated; waiting for the new one to come up")
            val helper = awaitDaemon()
            if (helper != null) {
                if (helper < TunnelDaemonProtocol.PROTOCOL_OWN) {
                    error("the tunnel helper that came up cannot run a line's program")
                }
                reply = ask()
            }
        }
        return when (reply) {
            is DaemonReply.Ok -> {
                if (reply.line <= 0) error("the tunnel helper started no program for the line")
                // The daemon that started it says, not the one that was asked about before.
                takesLines = reply.protocol >= TunnelDaemonProtocol.PROTOCOL_SAY
                val handle = ProcessHandle.of(reply.line).orElse(null)
                HelperLine(reply.line, FollowedFile(said, alive = { handle?.isAlive == true }), handle)
            }
            is DaemonReply.Failure -> {
                // A program that ends at once (its port is taken) is gone before the
                // helper looks whether it runs, and the helper knows no more than
                // that. Why is in what it printed, and there it is read as of any
                // program that ended.
                val printed = runCatching { Files.size(said) }.getOrDefault(0L) > 0
                if (!printed) error("the tunnel helper could not run the line's program: ${reply.message}")
                HelperLine.gone(said)
            }
        }
    }

    /**
     * The name the last engine tunnel was asked to take, for the interface's
     * byte counts ([MacTunTraffic]); null before one was started.
     */
    @Volatile
    var engineTunName: String? = null
        private set

    /**
     * A tunnel for the session that is about to start, to be served by its
     * engine: the line is told of it before the tunnel exists, and asks for it
     * until [start] has made it.
     */
    fun engineTunnel(): EngineTunnel = EngineTunnel(tunName(), socket)

    /** The block is held with no tunnel in front of it: a Mac whose traffic goes nowhere. */
    val holdsTraffic: Boolean
        get() = held && !tunUp

    /**
     * Starts the tunnel, asked of the helper in fields ([DaemonTun]): with
     * [tunnel] a utun of the helper's own that the running engine takes, else
     * hev in front of the engine that listens on [corePort] and takes the SOCKS
     * login [username]/[password] (empty for none). The helper has to be the
     * current one: a helper from before it makes way for the one on disk.
     * [serverHost] needs no way around the tunnel: the line runs in the group
     * the hold lets out, bound to the interface that carries the internet.
     * Only where there is no such interface (another VPN holds the default
     * route) is the server kept out of the tunnel: by [serverAddress], the one
     * the line dials, when the line was given one, else by every address it
     * resolves to.
     *
     * True: the engine's lines leave by the interface they are bound to, which
     * needs no rule on a program, so every line of the session can get out.
     */
    suspend fun start(
        corePort: Int,
        username: String,
        password: String,
        serverHost: String?,
        serverAddress: String? = null,
        /** The second server the line's answers come from, by its address: kept out as the first is. */
        downloadAddress: String? = null,
        /** The kill switch is on: the hold stays when the tunnel is gone ([MacKillSwitch]). */
        killSwitch: Boolean = false,
        /** The tunnel the line's engine was told of ([engineTunnel]). */
        tunnel: EngineTunnel? = null,
        /** The session goes by its list's rules: there is no one server to keep out of the tunnel. */
        manyServers: Boolean = false,
    ): Boolean {
        // What the daemon speaks decides what it is handed. One that does not
        // answer is told so by the start below, in its own words.
        val helper = (client.status() as? DaemonReply.Ok)?.protocol

        // Without an interface to bind to, the engine's own packets are kept out of the tunnel by
        // the server's address, which many servers do not have: refused rather than looped.
        if (manyServers && wayOut() == null) error(MANY_SERVERS_NO_WAY_OUT)
        val keptOut = serverHost?.takeIf { wayOut() == null }
        val addresses = keptOut?.let { host -> serverAddress?.let(::listOf) ?: resolve(host) }.orEmpty()
        if (keptOut != null && addresses.isEmpty()) {
            // Starting anyway would put the engine's own packets into the tunnel the
            // engine is dialling through. That does not degrade: it deadlocks, and it reads
            // as a broken server rather than as a missing route.
            addLog("cannot resolve $serverHost, so its traffic cannot be kept out of the tunnel")
            error("cannot resolve $serverHost")
        }

        val reply = startEngineTunnel(
            corePort = corePort,
            username = username,
            password = password,
            addresses = if (keptOut == null) addresses else addresses + listOfNotNull(downloadAddress),
            killSwitch = killSwitch,
            firstHelper = helper,
            tunnel = tunnel,
        )
        reportStart(reply, killSwitch)
        return true
    }

    /**
     * The tunnel from the helper's own fields: its own utun for [tunnel], or
     * hev, handing what it takes to the engine's SOCKS port on the loopback. No
     * config is sent: the daemon writes hev's config itself, and a request with
     * a script in it is refused there before it can run as root.
     *
     * A helper from before protocol 7 makes no tunnel of its own. It is asked to stop, keeping any block it
     * loaded (the block is the kernel's and outlives the process), and the one
     * launchd brings up in its place is the one asked.
     */
    private suspend fun startEngineTunnel(
        corePort: Int,
        username: String,
        password: String,
        addresses: List<String>,
        killSwitch: Boolean,
        firstHelper: Int?,
        tunnel: EngineTunnel?
    ): DaemonReply {
        var helper = firstHelper
        if (helper != null && helper < TunnelDaemonProtocol.PROTOCOL_OWN) {
            addLog("the tunnel helper is from an older build; waiting for the one of this build")
            client.stop(keepHold = true)
            helper = awaitDaemon()
            if (helper == null || helper < TunnelDaemonProtocol.PROTOCOL_OWN) {
                error(
                    "restart the tunnel helper (sudo launchctl kickstart -k system/${TunnelDaemonProtocol.LABEL}) " +
                        "or the Mac, then connect again"
                )
            }
        }

        val interfaceName = tunnel?.interfaceName ?: tunName()
        engineTunName = interfaceName
        suspend fun ask(): DaemonReply {
            val tun = DaemonTun(
                interfaceName = interfaceName,
                socksPort = corePort.takeIf { tunnel == null },
                login = SocksLogin(username, password)
                    .takeIf { tunnel == null && (username.isNotBlank() || password.isNotBlank()) },
                mtu = if (tunnel == null) DaemonTun.MTU else DaemonTun.OWN_MTU,
                exclude = excludeCidrs(addresses),
                names = DesktopTunNames.RESOLVER,
                hold = DaemonHold(interfaceName = interfaceName, keep = killSwitch),
            )
            answersNames = true
            return tunClient.tun(tun)
        }

        var reply = ask()
        if (reply is DaemonReply.Failure && reply.restarting) {
            addLog("the tunnel helper was updated; waiting for the new one to come up")
            val newer = awaitDaemon()
            if (newer != null) {
                if (newer < TunnelDaemonProtocol.PROTOCOL_OWN) {
                    error("the tunnel helper that came up is from an older build")
                }
                reply = ask()
            }
        }
        return reply
    }

    /** What a start said, whatever the tunnel was made of. */
    private suspend fun reportStart(reply: DaemonReply, killSwitch: Boolean) {
        between = false
        if (reply is DaemonReply.Ok && !reply.holds) {
            // Asked for behind the hold and up without one. Not the tunnel
            // that was asked for, so not one to call a session over: traffic
            // would leave beside it while the app said connected.
            addLog("macOS TUN: the tunnel came up with nothing holding traffic behind it; stopping it")
            blockStands = client.stop().holds
            error("nothing could hold this Mac's traffic to the tunnel, so it was not started")
        }
        when (reply) {
            is DaemonReply.Ok -> {
                tunUp = true
                armed = reply.holds && killSwitch
                blockStands = reply.holds
                // The helper's own utun is no process of its: it names no pid.
                addLog(
                    if ((reply.pid ?: 0) > 0) "macOS TUN running (pid ${reply.pid})"
                    else "macOS TUN up as $engineTunName; waiting for the engine to take it"
                )
                if (answersNames) addLog("macOS TUN: the system asks the tunnel for names while it runs")
                if (armed) {
                    addLog("macOS TUN: kill switch in place; if the tunnel's process stops, traffic is blocked")
                }
            }
            is DaemonReply.Failure -> {
                blockStands = reply.holds
                addLog("macOS TUN failed: ${reply.message}")
                if (reply.logTail.isNotBlank()) addLog(reply.logTail)
                if (blockStands && !held) {
                    // The helper loads the block before the tunnel and leaves it when the
                    // tunnel does not come up. No session was verified in front of this
                    // one, so it holds nothing for anybody: left there it is a Mac with no
                    // network, and nothing on the screen that says so.
                    addLog("macOS TUN: taking away the block that was loaded for it")
                    blockStands = client.stop().holds
                }
                error(reply.message)
            }
        }
    }

    /** What the daemon that came up speaks, or null when none did. */
    private suspend fun awaitDaemon(): Int? {
        repeat(RESTART_ATTEMPTS) { attempt ->
            if (attempt > 0) delay(RESTART_POLL_MS)
            (client.status() as? DaemonReply.Ok)?.let { return it.protocol }
        }
        return null
    }

    /**
     * Stops the tunnel and, unless the block is being held, takes the block
     * away with it: a stop is a Disconnect unless [holdAfterSessionEnd] or
     * [findLeftover] said otherwise first.
     *
     * [restarting]: the next tunnel is on its way, so the hold stays for it
     * without the switch as well, and nothing goes out in between. The daemon
     * takes it away by itself when none comes; [endRestart] does it at once.
     * Not behind another VPN, where the next start asks the system for the
     * server's address, which the hold would refuse.
     */
    suspend fun stop(restarting: Boolean = false) {
        val passOn = restarting && !held && wayOut() != null
        val reply = client.stop(keepHold = held || passOn)
        tunUp = false
        armed = false
        between = passOn && reply.holds
        when (reply) {
            is DaemonReply.Ok -> {
                blockStands = reply.holds
                addLog("macOS TUN stopped")
            }
            is DaemonReply.Failure -> {
                blockStands = reply.holds
                addLog("macOS TUN stop failed: ${reply.message}")
            }
        }
        // Held, and the daemon says no block is there: somebody took it away,
        // or the Mac restarted. Nothing is held then, whatever was meant.
        if (held && !blockStands) held = false
        if (held) {
            addLog(
                "macOS TUN: the kill switch's block is in place and holds this Mac's traffic; " +
                    "connect again, or turn the kill switch off in the connection settings, to remove it"
            )
        }
    }

    /** The tunnel a hold was kept for ([stop]) does not come: the hold goes. */
    suspend fun endRestart() {
        if (!between) return
        between = false
        blockStands = client.stop().holds
    }

    /**
     * A verified session is being taken down without a Disconnect: its tunnel
     * died, or the app is on its way to another one. True when the block was
     * under it and is now kept: the [stop] that follows leaves it alone, and so
     * does every later one until [endHold], so the way to the next tunnel has
     * no moment with the Mac's traffic going out directly.
     *
     * [wanted] is the setting as it is now. Switched off since the tunnel
     * started, the block was taken away then ([release]).
     */
    fun holdAfterSessionEnd(wanted: Boolean): Boolean {
        held = wanted && armed
        return held
    }

    /** The hold is over: the user turned the switch off, or a new session is verified over the block. */
    fun endHold() {
        held = false
    }

    /**
     * The kill switch turned off: a tunnel that runs keeps running, and keeps
     * its hold until it is stopped; with none the hold goes at once. The daemon
     * needs no password for it, so unlike on Linux it is done under a session
     * too.
     */
    suspend fun release() {
        held = false
        armed = false
        when (val reply = client.release()) {
            is DaemonReply.Ok -> {
                blockStands = reply.holds
                addLog(
                    if (reply.holds) "macOS TUN: the kill switch is off; traffic stays held only while the tunnel runs"
                    else "macOS TUN: the kill switch's block is removed"
                )
            }
            // A daemon from before the block knows no such verb, and has no block.
            is DaemonReply.Failure -> blockStands = reply.holds
        }
    }

    /** What a previous run of the app left behind. */
    data class Leftover(val tunnelRuns: Boolean, val blockStands: Boolean)

    /**
     * Asked once, when the app starts. A kill switch's block that stands is held
     * from here, like any other: the app was killed, or quit, while it stood,
     * and what held the Mac's traffic then holds it still. A hold of a session
     * without the switch is nobody's now and goes.
     */
    suspend fun findLeftover(): Leftover {
        val status = client.status() as? DaemonReply.Ok ?: return Leftover(tunnelRuns = false, blockStands = false)
        blockStands = status.holds
        val kept = status.holds && !status.passing
        if (kept) held = true
        // A line's program the helper ran for a run of the app that is gone: nobody reads it now.
        if (status.line != 0L) client.lineStop()
        val running = status.state == DaemonReply.STATE_RUNNING
        // Under a tunnel that still runs, the stop of that tunnel takes it.
        if (status.holds && status.passing && !running) release()
        return Leftover(tunnelRuns = running, blockStands = kept)
    }

    /** What the daemon says of itself, for a connect. */
    data class Helper(
        /** The hold stands now. */
        val blockStands: Boolean,
        /** It is this build's: it holds the traffic with every tunnel, runs a line's program and makes a utun for the engine. */
        val current: Boolean
    )

    /**
     * Asks the daemon, with no tunnel of this app's up. One that does not
     * answer has no block and can do nothing.
     *
     * A daemon from an older build is first given the chance to make way.
     * After an update of the app the previous build's daemon is still the one
     * running, and it steps aside for the one on disk when it is told to start
     * or to stop. Left to the start, that would be after the line had been
     * started by the old one.
     */
    suspend fun helperNow(): Helper {
        var status = client.status() as? DaemonReply.Ok ?: return Helper(blockStands = blockStands, current = false)
        if (status.protocol < TunnelDaemonProtocol.PROTOCOL_OWN && status.state != DaemonReply.STATE_RUNNING) {
            // Its block, where it holds one, is left where it is: the daemon
            // that comes next finds it standing.
            val stopped = client.stop(keepHold = true)
            if (stopped is DaemonReply.Failure && stopped.restarting) {
                addLog("the tunnel helper was updated; waiting for the new one to come up")
                awaitDaemon()
                status = client.status() as? DaemonReply.Ok ?: return Helper(blockStands = false, current = false)
            }
        }
        blockStands = status.holds
        runsLines = status.protocol >= TunnelDaemonProtocol.PROTOCOL_OWN
        return Helper(blockStands = status.holds, current = runsLines)
    }

    suspend fun isRunning(): Boolean =
        (client.status() as? DaemonReply.Ok)?.state == DaemonReply.STATE_RUNNING

    /** Bounded daemon tail returned over its existing local status protocol. */
    suspend fun diagnostics(): String = when (val reply = client.status()) {
        is DaemonReply.Ok -> reply.logTail
        is DaemonReply.Failure -> reply.logTail.ifBlank { reply.message }
    }

    internal companion object {
        private const val RESTART_ATTEMPTS = 10
        private const val RESTART_POLL_MS = 1_000L

        /**
         * Every address the server resolves to, not the first one.
         *
         * A server that answers with four addresses and is excluded on one is a
         * tunnel that works until the core redials and happens to pick another —
         * a failure that looks intermittent and is not.
         */
        fun excludeCidrs(addresses: List<String>): List<String> =
            addresses.map { if (':' in it) "$it/128" else "$it/32" }

        /**
         * The interface behind the default route, from `route -n get default`,
         * which prints a line `interface: en0`. A utun is not an answer: it is
         * the tunnel being replaced, still up from the session before.
         */
        fun defaultInterfaceName(output: String = routeGetDefault()): String? =
            routeInterface(output)?.takeIf { !it.startsWith("utun") }

        /**
         * Whether there is a default route at all, whoever's interface holds it:
         * behind another VPN that is its utun, and there is a network all the
         * same. [defaultInterfaceName] answers a different question.
         */
        fun hasDefaultRoute(output: String = routeGetDefault()): Boolean = routeInterface(output) != null

        private fun routeInterface(output: String): String? =
            output.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("interface:") }
                ?.substringAfter("interface:")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }

        private fun routeGetDefault(): String = runCatching {
            val process = ProcessBuilder("route", "-n", "get", "default")
                .redirectErrorStream(true)
                .start()
            val text = process.inputStream.bufferedReader().readText()
            process.waitFor()
            text
        }.getOrDefault("")

        /**
         * The first of the utun names from [FIRST_TUN_NUMBER] up that [taken]
         * does not hold. Far above the numbers the system hands out by itself,
         * which start at 0 and are taken by its own services and by other VPNs.
         */
        fun freeTunName(taken: Set<String> = interfaceNames()): String =
            (FIRST_TUN_NUMBER until FIRST_TUN_NUMBER + TUN_NUMBERS)
                .map { "utun$it" }
                .firstOrNull { it !in taken }
                ?: "utun$FIRST_TUN_NUMBER"

        private const val FIRST_TUN_NUMBER = 225
        private const val TUN_NUMBERS = 30

        private fun interfaceNames(): Set<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence().map { it.name }.toSet()
        }.getOrDefault(emptySet())
    }
}

private fun String.isIpLiteral(): Boolean =
    ':' in this || split('.').let { parts ->
        parts.size == 4 && parts.all { it.toIntOrNull() != null }
    }

internal fun resolveAllAddresses(host: String): List<String> =
    runCatching {
        InetAddress.getAllByName(host).mapNotNull { it.hostAddress?.substringBefore('%') }
    }.getOrDefault(emptyList())

/**
 * The helper's `tun` verb over its unix socket: one connection per request,
 * answered once, as every other verb is ([TunnelDaemonClient]). The request
 * is built from [DaemonTun]'s typed fields by [TunnelDaemonProtocol], never
 * from a config of the app's: the daemon runs hev as root and refuses a
 * request that could name a script.
 */
internal class MacTunDaemonClient(
    private val socketPath: Path = TunnelDaemonClient.DEFAULT_SOCKET_PATH
) {
    suspend fun tun(request: DaemonTun): DaemonReply = withContext(Dispatchers.IO) {
        if (!socketPath.exists()) {
            return@withContext DaemonReply.Failure("the tunnel daemon is not installed", "")
        }
        runCatching {
            SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
                channel.connect(UnixDomainSocketAddress.of(socketPath))
                val out = ByteBuffer.wrap(TunnelDaemonProtocol.tunRequest(request).toByteArray())
                while (out.hasRemaining()) channel.write(out)
                readLine(channel)
            }
        }.fold(
            onSuccess = TunnelDaemonProtocol::parseReply,
            onFailure = { DaemonReply.Failure(it.message ?: "the tunnel daemon did not answer", "") }
        )
    }

    private fun readLine(channel: SocketChannel): String {
        val buffer = ByteBuffer.allocate(REPLY_LIMIT)
        while (buffer.hasRemaining()) {
            if (channel.read(buffer) < 0) break
            val seen = String(buffer.array(), 0, buffer.position())
            if ('\n' in seen) return seen
        }
        return String(buffer.array(), 0, buffer.position())
    }

    companion object {
        private const val REPLY_LIMIT = 64 * 1024
    }
}

/** Why a Mac's tunnel does not take a session with many servers when it cannot tell the way out. */
internal const val MANY_SERVERS_NO_WAY_OUT =
    "the Mac's way to the internet cannot be told, so the tunnel cannot take a list's rules: choose a server instead"
