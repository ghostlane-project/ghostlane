package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.olcbox.app.data.datasource.Socks5SocketFactory
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.RoutingDefaults
import org.olcbox.app.net.ServerNames
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.abandoned
import org.olcbox.app.net.core.CoreDns
import org.olcbox.app.net.core.CoreInbound
import org.olcbox.app.vpn.desktop.WindowsTunController
import org.olcbox.app.vpn.desktop.engine.LineRunner
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Path
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The address of a server named by a hostname, for a line that is about to
 * start: the resolvers the session names (the network's own, read outside the
 * tunnel; null in proxy mode) and the interface the line's sockets are bound
 * to, null when they are bound to none. Throws when nobody knows the name.
 */
internal typealias ServerAddress = suspend (host: String, resolver: DirectDns?, bind: String?) -> String

/**
 * A server's name is asked for the way its line will leave.
 *
 * A line bound to an interface leaves beside any tunnel, and so does the
 * question. The system's resolver is still asked first: without a tunnel it is
 * the network's, and answers at once. With one it answers every name with an
 * address the tunnel made up ([madeUp]), which only exists inside it. That is
 * no answer for this line, and the name is asked [beside] the tunnel, of the
 * session's resolvers and the public ones. A system that knows nothing or keeps
 * silent is no tunnel's, and there the app asks them itself as well: that takes
 * no program to start.
 *
 * A line bound to nothing goes where the app's own sockets go, and the
 * question with it: of the resolvers the session names, of the system's when
 * it names none, and of the public ones when those do not know the name or
 * keep silent ([ServerNames]). With resolvers named it is bound to nothing
 * because the machine has no way out at the moment, and what the tunnel makes
 * up is no answer there either.
 *
 * Under the Mac's kill switch nothing the app sends leaves beside the tunnel,
 * and the program that asks is run by the helper ([addressBehindBlock]).
 *
 * The last address a name had is kept while the app runs, for when nobody
 * answers. It is the one that was used, or one that came too late when none was.
 * An IPv4 address is preferred: the desktop's tunnels carry no IPv6.
 */
internal class HostServerNames(
    private val beside: (host: String, servers: List<String>, bind: String) -> List<String>,
    private val behindBlock: suspend (runner: LineRunner, host: String, servers: List<String>, bind: String) -> List<String> =
        { _, host, servers, bind -> beside(host, servers, bind) },
    private val ask: (server: String, host: String) -> List<String> = { server, name -> ServerNames.ask(server, name) },
    private val system: (String) -> List<String> = { InetAddress.getAllByName(it).mapNotNull { a -> a.hostAddress } },
    private val madeUp: (String) -> Boolean = { madeUpBy(DesktopPaths.os, it) },
    private val slowMs: Long = ServerNames.SLOW_MS,
) {
    private val kept = ConcurrentHashMap<String, String>()

    suspend fun address(host: String, resolver: DirectDns?, bind: String?): String {
        val named = resolver as? DirectDns.Servers
        val inTunnel = AtomicBoolean()
        val outside = { said: List<String> -> said.filterNot { a -> madeUp(a).also { if (it) inTunnel.set(true) } } }
        val askers = when {
            bind != null -> {
                val servers = CoreDns.directResolvers(named ?: DirectDns.Servers(emptyList()))
                listOf({ outside(system(host)) }, { beside(host, servers, bind) }) +
                    each(host, servers).map { asker -> { if (inTunnel.get()) emptyList() else outside(asker()) } }
            }
            named != null -> {
                val own = named.own.take(2).ifEmpty { listOf(named.pick()) }
                each(host, own + RoutingDefaults.PUBLIC_DNS).map { asker -> { outside(asker()) } }
            }
            else -> listOf({ system(host) }) + each(host, RoutingDefaults.PUBLIC_DNS)
        }
        val last = kept[host]
        val question = Question(host)
        val said = ServerNames.firstToKnow(
            askers.map { asker -> { asker().also(question::said) } },
            slowMs = slowMs,
            giveUpMs = if (last == null) ServerNames.GIVE_UP_MS else KEPT_AFTER_MS
        )
        return ServerNames.pick(said)?.also { question.used(said) } ?: last ?: error("the server's name did not resolve")
    }

    /**
     * What is kept of one question: the answer that is used. A slower one of
     * another of the server's addresses is not put in its place: the Mac's
     * block lets out the one that was used, and a line that starts again
     * behind it is given what is kept.
     */
    private inner class Question(private val host: String) {
        private var used = false

        @Synchronized
        fun said(addresses: List<String>) {
            if (!used) keep(addresses)
        }

        @Synchronized
        fun used(addresses: List<String>) {
            used = true
            keep(addresses)
        }

        private fun keep(addresses: List<String>) {
            ServerNames.pick(addresses)?.takeUnless(madeUp)?.let { kept[host] = it }
        }
    }

    /**
     * [address] while a block lets nothing out but what [runner] runs. The
     * system and the app's own sockets are refused there or answered by the
     * tunnel, so the program is asked alone. It is gone before the address is
     * used: the helper runs one program at a time, and the line's is the next.
     */
    suspend fun addressBehindBlock(runner: LineRunner, host: String, resolver: DirectDns?, bind: String?): String {
        val servers = CoreDns.directResolvers(resolver as? DirectDns.Servers ?: DirectDns.Servers(emptyList()))
        val said = if (bind == null) emptyList() else behindBlock(runner, host, servers, bind)
        return ServerNames.pick(said.filterNot(madeUp))?.also { kept[host] = it }
            ?: lastKnown(host)
            ?: error("the server's name did not resolve")
    }

    /**
     * Asks the public resolvers for [host] with the app's own sockets, which
     * the tunnel carries, and keeps what they say: where nothing the app sends
     * passes beside the tunnel, this is the last moment at which the name of
     * the next line's server can be asked. What the tunnel itself makes up is
     * no answer, and with no answer what was known stays.
     */
    suspend fun learnThroughTunnel(host: String) {
        val askers = each(host, RoutingDefaults.PUBLIC_DNS).map { asker -> { asker().filterNot(madeUp) } }
        ServerNames.pick(ServerNames.firstToKnow(askers, slowMs))?.let { kept[host] = it }
    }

    /** The address [host] was last given, or null: asks nobody. */
    fun lastKnown(host: String): String? = kept[host]

    private fun each(host: String, servers: List<String>): List<() -> List<String>> =
        servers.distinct().map { server -> { ask(server, host) } }

    companion object {
        /** How long a name is asked for when an address it had is known. */
        private const val KEPT_AFTER_MS = 1_500L

        /** Whether [address] is of the range the tunnel of [os] answers names from. */
        fun madeUpBy(os: DesktopOs, address: String): Boolean = when (os) {
            DesktopOs.MacOS -> address.startsWith("198.18.") || address.startsWith("198.19.")
            DesktopOs.Windows -> WindowsTunController.isTunnelAnswer(address)
            // hev's alone: a gateway may well answer from another system's range.
            else -> WindowsTunController.isHevAnswer(address)
        }
    }
}

/**
 * Asks for a server's name beside a tunnel. The app's own sockets enter the
 * tunnel like every program's, and binding one to an interface takes what the
 * JVM does not have. The program that runs the lines does it for them, so it
 * asks as well: a throw-away `run` whose core answers names alone
 * ([CoreDns.asker]), its sockets bound as the line's will be, asked through its
 * loopback port behind a login made up for it.
 */
internal class HostNameAsker(
    private val binary: () -> Path,
    private val sessionParent: Path? = null,
    private val log: (String) -> Unit = {},
) {
    /**
     * [host]'s addresses from whichever of [servers] answers, the first alone
     * while it does (the core's own choice). Empty when nobody knows the name
     * or the program does not start. Blocking, and bounded.
     */
    fun ask(host: String, servers: List<String>, bind: String): List<String> {
        val login = SocksLogin(token(), token())
        val run = HostProcess.run(
            binary(),
            HostSession.text(CoreDns.asker(servers, login), bind = bind),
            onEvent = {},
            onStderr = {},
            parent = sessionParent,
        )
        try {
            return answer(run, login, host)
        } finally {
            // Nobody waits for the program to be gone: the answer is already here.
            abandoned { run.stop() }
        }
    }

    /**
     * [ask] by a program that [runner] runs, and gone when this returns: one
     * still there would be in the place of the line's own. Empty when the
     * helper runs none.
     */
    suspend fun askBy(runner: LineRunner, host: String, servers: List<String>, bind: String): List<String> {
        val login = SocksLogin(token(), token())
        var run: HostProcess? = null
        return try {
            withContext(NonCancellable + Dispatchers.IO) {
                run = HostProcess.runBy(
                    runner,
                    binary(),
                    HostSession.text(CoreDns.asker(servers, login), bind = bind),
                    onEvent = {},
                    onStderr = {},
                    parent = sessionParent,
                )
            }
            runInterruptible(Dispatchers.IO) { answer(checkNotNull(run), login, host) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("the server's name could not be asked for behind the kill switch: ${e.message}")
            emptyList()
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { run?.stop() }
        }
    }

    private fun answer(run: HostProcess, login: SocksLogin, host: String): List<String> {
        val start = run.awaitStart(START_WAIT_MS)
        if (start !is HostProcess.Start.Ready) {
            val why = (start as? HostProcess.Start.Ended)?.ended?.message ?: "it did not say it served"
            log("ghostlane-engine did not start to ask for the server's name: $why")
            return emptyList()
        }
        val port = start.inbounds.single().address.substringAfterLast(':').toInt()
        val proxy = SubscriptionFetchProxy(CoreInbound.LOOPBACK, port, login.username, login.password)
        return Socks5SocketFactory(proxy).createSocket().use { socket ->
            socket.connect(InetSocketAddress(InetAddress.getByName(CoreDns.DIRECT_DNS_FALLBACK), 53), ANSWER_MS)
            socket.soTimeout = ANSWER_MS
            ServerNames.askOver(socket.getInputStream(), socket.getOutputStream(), host)
        }
    }

    private companion object {
        const val START_WAIT_MS = 5_000L

        /** Past the core's own limit for a question to every server. */
        const val ANSWER_MS = 3_000

        val random = SecureRandom()

        fun token(): String = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
    }
}
