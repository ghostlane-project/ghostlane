package org.olcbox.app.vpn.desktop

import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.vpn.desktop.engine.LineRunner
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.util.Hashtable
import javax.naming.Context
import javax.naming.directory.InitialDirContext
import kotlin.io.path.exists

/**
 * macOS TUN: asks the daemon to run the tunnel, and keeps what the app must
 * know of the block behind it. The tunnel is hev in front of ghostlane-engine,
 * asked for in typed fields so that no config of the app's can name a script
 * the daemon would run as root.
 *
 * The routes are deliberately not this class's business. The helper lays hev's
 * around what the tunnel keeps out, taking them away with the process. That is why there is nothing here resembling the
 * up/down scripts the Linux controller needs and the route bookkeeping the
 * Windows one carries.
 *
 * Two things only root can hold are the daemon's, asked for here: who the system
 * asks for names while the tunnel runs, and the kill switch's block
 * ([MacKillSwitch]). What this class keeps of the block is whether it is being
 * held, which is the app's to decide: the daemon only loads the rules and takes
 * them away.
 */
internal class MacOsTunController(
    private val addLog: (String) -> Unit,
    private val client: TunnelDaemonClient = TunnelDaemonClient(),
    private val resolve: (String) -> List<String> = ::resolveAllAddresses,
    /** A name for the tun that no interface has: the block is written for it before it exists. */
    private val tunName: () -> String = ::freeTunName,
    /** The addresses the tun's own resolver gives for a name; empty for none. */
    private val askTun: (String) -> List<String> = ::askTheTun,
    /** The current helper's `tun` verb, over the same socket as the other verbs. */
    private val tunClient: MacTunDaemonClient = MacTunDaemonClient(),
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
     * Whether the daemon said, the last time it said anything, that the block
     * stands. A program the app starts itself gets nothing out beside the
     * tunnel then; one the helper starts does ([startLine]).
     */
    @Volatile override var blockStands = false
        private set

    /** What the helper last said it can do ([helperNow]): run a line's own program, and hold a block. */
    @Volatile private var runsLines = false
    @Volatile private var canHold = false

    /**
     * Whether a line's program is the helper's to run: it can run one, and the
     * kill switch is on or its block stands. The block lets out what runs in
     * the tunnel's group, and only the helper can put a program there
     * ([TunnelDaemonProtocol.PROTOCOL_LINE]).
     */
    fun runsLineUnder(killSwitch: Boolean): Boolean = runsLines && (blockStands || (killSwitch && canHold))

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
                if (helper < TunnelDaemonProtocol.PROTOCOL_LINE) {
                    error("the tunnel helper that came up cannot run a line's program")
                }
                reply = ask()
            }
        }
        return when (reply) {
            is DaemonReply.Ok -> {
                if (reply.line <= 0) error("the tunnel helper started no program for the line")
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

    /** The block is held with no tunnel in front of it: a Mac whose traffic goes nowhere. */
    val holdsTraffic: Boolean
        get() = held && !tunUp

    /**
     * Starts the tunnel in front of the engine that listens on [corePort] and
     * takes the SOCKS login [username]/[password] (empty for none): hev, asked
     * of the helper in fields ([DaemonTun]), and the helper has to be the
     * current one: a helper from before it makes way for the one on disk.
     * [serverHost] is kept out of the tunnel: by [serverAddress], the one the
     * line dials, when the line was given one, else by every address it
     * resolves to. Null for a line that is started after the tunnel, behind it.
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
        /** The tunnel is started behind the kill switch's block ([MacKillSwitch]). */
        killSwitch: Boolean = false,
    ): Boolean {
        // What the daemon speaks decides what it is handed. One that does not
        // answer is told so by the start below, in its own words.
        val helper = (client.status() as? DaemonReply.Ok)?.protocol

        val addresses = serverHost?.let { host -> serverAddress?.let(::listOf) ?: resolve(host) }.orEmpty()
        if (serverHost != null && addresses.isEmpty()) {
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
            addresses = addresses,
            killSwitch = killSwitch,
            firstHelper = helper,
        )
        reportStart(reply, killSwitch)
        return true
    }

    /**
     * An engine's tunnel: hev from the helper's own fields, handing what it
     * takes to the engine's SOCKS port on the loopback. No config is sent: the
     * daemon writes hev's config itself, and a request with a script in it is
     * refused there before it can run as root.
     *
     * A helper from before hev knows no `tun` and would carry a different
     * tunnel. It is asked to stop, keeping any block it
     * loaded (the block is the kernel's and outlives the process), and the one
     * launchd brings up in its place is the one asked.
     */
    private suspend fun startEngineTunnel(
        corePort: Int,
        username: String,
        password: String,
        addresses: List<String>,
        killSwitch: Boolean,
        firstHelper: Int?
    ): DaemonReply {
        var helper = firstHelper
        if (helper != null && helper < TunnelDaemonProtocol.PROTOCOL_HEV) {
            addLog("the tunnel helper is from an older build; waiting for the one that runs hev")
            client.stop(keepHold = true)
            helper = awaitDaemon()
            if (helper == null || helper < TunnelDaemonProtocol.PROTOCOL_HEV) {
                error(
                    "restart the tunnel helper (sudo launchctl kickstart -k system/${TunnelDaemonProtocol.LABEL}) " +
                        "or the Mac, then connect again"
                )
            }
        }

        val interfaceName = tunName()
        engineTunName = interfaceName
        suspend fun ask(protocol: Int): DaemonReply {
            val names = protocol >= TunnelDaemonProtocol.PROTOCOL_HOLD
            val tun = DaemonTun(
                interfaceName = interfaceName,
                socksPort = corePort,
                login = SocksLogin(username, password).takeIf { username.isNotBlank() || password.isNotBlank() },
                exclude = excludeCidrs(addresses),
                names = DesktopTunNames.RESOLVER.takeIf { names },
                hold = if (killSwitch) DaemonHold(interfaceName = interfaceName, passes = addresses) else null,
            )
            answersNames = names
            return tunClient.tun(tun)
        }

        var reply = ask(helper ?: TunnelDaemonProtocol.PROTOCOL_FIRST)
        if (reply is DaemonReply.Failure && reply.restarting) {
            addLog("the tunnel helper was updated; waiting for the new one to come up")
            val newer = awaitDaemon()
            if (newer != null) {
                if (newer < TunnelDaemonProtocol.PROTOCOL_HEV) {
                    error("the tunnel helper that came up cannot run an engine's tunnel")
                }
                reply = ask(newer)
            }
        }
        return reply
    }

    /** What a start said, whatever the tunnel was made of. */
    private suspend fun reportStart(reply: DaemonReply, killSwitch: Boolean) {
        if (reply is DaemonReply.Ok && killSwitch && !reply.holds) {
            // Asked for behind the block and up without one. Not the tunnel
            // that was asked for, so not one to call a session over: the
            // status would promise a hold that is not there.
            addLog("macOS TUN: the tunnel came up with no kill switch behind it; stopping it")
            blockStands = client.stop().holds
            error("the kill switch could not be put in place, so the tunnel was not started")
        }
        when (reply) {
            is DaemonReply.Ok -> {
                tunUp = true
                armed = reply.holds
                blockStands = reply.holds
                addLog("macOS TUN running (pid ${reply.pid})")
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
     */
    suspend fun stop() {
        val reply = client.stop(keepHold = held)
        tunUp = false
        armed = false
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
     * Takes the block away and leaves a tunnel that runs running: the switch
     * turned off. The daemon needs no password for it, so unlike on Linux it
     * is done at once, under a session too.
     */
    suspend fun release() {
        held = false
        armed = false
        when (val reply = client.release()) {
            is DaemonReply.Ok -> {
                blockStands = reply.holds
                addLog("macOS TUN: the kill switch's block is removed")
            }
            // A daemon from before the block knows no such verb, and has no block.
            is DaemonReply.Failure -> blockStands = reply.holds
        }
    }

    /** What a previous run of the app left behind. */
    data class Leftover(val tunnelRuns: Boolean, val blockStands: Boolean)

    /**
     * Asked once, when the app starts. A block that stands is held from here,
     * like any other: the app was killed, or quit, while it stood, and what
     * held the Mac's traffic then holds it still.
     */
    suspend fun findLeftover(): Leftover {
        val status = client.status() as? DaemonReply.Ok ?: return Leftover(tunnelRuns = false, blockStands = false)
        blockStands = status.holds
        if (status.holds) held = true
        // A line's program the helper ran for a run of the app that is gone: nobody reads it now.
        if (status.line != 0L) client.lineStop()
        return Leftover(tunnelRuns = status.state == DaemonReply.STATE_RUNNING, blockStands = status.holds)
    }

    /** What the daemon says of itself, for a connect about to choose its order. */
    data class Helper(
        /** The kill switch's block stands now. */
        val blockStands: Boolean,
        /** It can be asked for a block, and to have the system ask the tun for names. */
        val canHold: Boolean,
        /** It can be asked to run a line's own program, in the group its block lets out. */
        val runsLines: Boolean = false
    )

    /**
     * Asks the daemon, with no tunnel of this app's up. One that does not
     * answer has no block and can hold none.
     *
     * A daemon from before the block is first given the chance to make way.
     * After an update of the app the previous build's daemon is still the one
     * running, and it steps aside for the one on disk when it is told to start
     * or to stop. Left to the start, that would be after the connect had
     * chosen its order by what the old one can do: a room under the switch
     * joined first and then cut off by a block the new one loaded. A stop
     * costs a daemon with no tunnel nothing, and a daemon this old has no
     * block for it to take away.
     */
    suspend fun helperNow(): Helper {
        var status = client.status() as? DaemonReply.Ok ?: return Helper(blockStands = blockStands, canHold = false)
        // The helper on disk runs hev now; one from before it would silently
        // drop a `tun` request and carry a different tunnel. With no tunnel of
        // its own to lose it makes way here, as one from before lines did.
        if (status.protocol < TunnelDaemonProtocol.PROTOCOL_HEV && status.state != DaemonReply.STATE_RUNNING) {
            // Its block, where it holds one, is left where it is: the daemon
            // that comes next finds it standing.
            val stopped = client.stop(keepHold = true)
            if (stopped is DaemonReply.Failure && stopped.restarting) {
                addLog("the tunnel helper was updated; waiting for the new one to come up")
                awaitDaemon()
                status = client.status() as? DaemonReply.Ok ?: return Helper(blockStands = false, canHold = false)
            }
        }
        blockStands = status.holds
        canHold = status.protocol >= TunnelDaemonProtocol.PROTOCOL_HOLD
        runsLines = status.protocol >= TunnelDaemonProtocol.PROTOCOL_LINE
        return Helper(blockStands = status.holds, canHold = canHold, runsLines = runsLines)
    }

    /**
     * Waits until the tun names the program behind a connection, which it does
     * not do in its first moments ([DesktopTunNames.NAMES_PROGRAMS_PROBE]). True
     * when it said so within [timeoutMs]. A line is started either way: a tun
     * that never answers is one whose lines will say what is wrong with it.
     */
    suspend fun awaitNamesPrograms(timeoutMs: Long = NAMES_PROGRAMS_TIMEOUT_MS): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            val answered = withContext(Dispatchers.IO) { askTun(DesktopTunNames.NAMES_PROGRAMS_PROBE) }
            if (DesktopTunNames.NAMES_PROGRAMS_ANSWER in answered) return true
            if (System.currentTimeMillis() >= deadline) {
                addLog("macOS TUN: the tunnel has not begun to tell programs apart; starting the line anyway")
                return false
            }
            delay(NAMES_PROGRAMS_POLL_MS)
        }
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
        private const val NAMES_PROGRAMS_TIMEOUT_MS = 12_000L
        private const val NAMES_PROGRAMS_POLL_MS = 300L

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

        /**
         * Asks the tun's own resolver for [name]'s addresses, from this process
         * and by datagram, so that the question is this program's own when the
         * tun looks for who asked. Not the system's resolver: that one asks on
         * every program's behalf, and the tun would see it and not us.
         */
        private fun askTheTun(name: String): List<String> = runCatching {
            val environment = Hashtable<String, String>().apply {
                put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.dns.DnsContextFactory")
                put(Context.PROVIDER_URL, "dns://${DesktopTunNames.RESOLVER}")
                put("com.sun.jndi.dns.timeout.initial", "400")
                put("com.sun.jndi.dns.timeout.retries", "1")
            }
            val context = InitialDirContext(environment)
            try {
                val answers = context.getAttributes(name, arrayOf("A")).get("A") ?: return@runCatching emptyList()
                (0 until answers.size()).map { answers.get(it).toString() }
            } finally {
                context.close()
            }
        }.getOrDefault(emptyList())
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
