package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.olcbox.app.desktop.DesktopPaths
import java.nio.file.Files
import java.nio.file.Path

internal data class MacOsAutoProxyState(
    val service: String,
    val enabled: Boolean,
    val url: String?
)

/** One of a service's fixed proxies (web, secure web, SOCKS) as it was. */
@Serializable
internal data class MacOsProxyEntry(
    val enabled: Boolean = false,
    val server: String = "",
    val port: Int = 0
)

/** Everything of one network service that proxy mode changes, as it was before. */
@Serializable
internal data class MacOsServiceProxies(
    val service: String,
    val web: MacOsProxyEntry = MacOsProxyEntry(),
    val secureWeb: MacOsProxyEntry = MacOsProxyEntry(),
    val socks: MacOsProxyEntry = MacOsProxyEntry(),
    val pacEnabled: Boolean = false,
    val pacUrl: String? = null,
    val discovery: Boolean = false
)

/** What is on disk while the system's proxies are ours. It holds no login. */
@Serializable
internal data class MacOsProxyJournal(
    /** The process that changed them: the watch over its end acts on its own journal alone. */
    val app: Long,
    val services: List<MacOsServiceProxies>
)

/**
 * Proxy mode on a Mac: every network service is pointed at the line's SOCKS
 * port, and everything that would take a program elsewhere is switched off:
 * a web or secure web proxy the person had (macOS asks those before SOCKS),
 * a PAC and automatic proxy discovery.
 *
 * The SOCKS proxy is set natively and not by a PAC: CFNetwork reads the first
 * proxy token in a PAC's result and gives up on one it does not know, and
 * "SOCKS5" is a Chrome and Firefox extension.
 *
 * What was there is written to [journal] before anything is changed. It is put
 * back at a stop; by a small watch over this process's end, if the app is
 * killed; and at the next start ([recover]), if the machine went down with it.
 * A network service that appears while the session runs is given the same.
 *
 * The one thing that cannot be put back is the password of an authenticated
 * proxy the person had as their SOCKS proxy: the system does not say it.
 */
internal class MacOsProxyController(
    private val run: suspend (List<String>) -> String = ::runNetworksetup,
    private val journal: Path? = defaultJournal(),
    /** Starts a shell that outlives this process and runs [script]; closing it ends it. */
    private val watch: (script: String) -> AutoCloseable? = ::watchingShell,
    private val appPid: Long = ProcessHandle.current().pid(),
    /** How often the services are looked at again while the session runs; null for never. */
    private val lookAgainEveryMs: Long? = 5_000,
) : DesktopProxyController {
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var session: Session? = null
    private var looking: Job? = null
    private var watching: AutoCloseable? = null

    private class Session(val target: DesktopProxyTarget, var services: List<MacOsServiceProxies>)

    override suspend fun enable(target: DesktopProxyTarget) {
        lock.withLock {
            // A second enable, or a journal left behind, must not have our own values taken for the person's.
            if (session == null) recoverLocked() else restoreLocked()
            val opened = Session(target, emptyList())
            session = opened
            try {
                takeOver(opened, enabledNetworkServices())
            } catch (e: Throwable) {
                restoreLocked()
                throw e
            }
        }
        lookAgainEveryMs?.let { every ->
            looking = scope.launch {
                while (isActive) {
                    delay(every)
                    runCatching { lookAgain() }
                }
            }
        }
    }

    /** A network service that was not there when the session started is taken over as the others were. */
    suspend fun lookAgain() {
        lock.withLock {
            val open = session ?: return
            val known = open.services.map { it.service }.toSet()
            val new = enabledNetworkServices().filterNot { it in known }
            if (new.isNotEmpty()) takeOver(open, new)
        }
    }

    private suspend fun takeOver(open: Session, services: List<String>) {
        for (service in services) {
            val before = read(service, open.target)
            open.services = open.services + before
            // On disk before the service is touched.
            writeJournal(open.services)
            enableCommands(listOf(service), open.target).forEach { apply(it, open.target) }
        }
        watching?.close()
        watching = journal?.let { watch(watchScript(appPid, it, restoreCommands(open.services))) }
    }

    override suspend fun restore() {
        looking?.cancel()
        looking = null
        lock.withLock { restoreLocked() }
    }

    override suspend fun recover() {
        lock.withLock { if (session == null) recoverLocked() }
    }

    private suspend fun restoreLocked() {
        val open = session ?: return
        session = null
        watching?.close()
        watching = null
        putBack(open.services)
    }

    private suspend fun recoverLocked() {
        val left = readJournal() ?: return
        putBack(left.services)
    }

    /** The journal stays while something of a service that is still there could not be put back. */
    private suspend fun putBack(services: List<MacOsServiceProxies>) {
        val there = runCatching { allNetworkServices() }.getOrNull()
        var whole = true
        for (state in services) {
            if (there != null && state.service !in there) continue
            for (command in restoreCommands(listOf(state))) {
                if (runCatching { run(command) }.isFailure) whole = false
            }
        }
        if (whole) deleteJournal()
    }

    override suspend fun clearOwnLeftovers() {
        lock.withLock {
            // Our own session is on: not the moment to touch anything.
            if (session != null) return
            val states = enabledNetworkServices().map { readAutoProxyState(it) }
            staleOwnPacCommands(states).forEach { runCatching { run(it) } }
        }
    }

    private suspend fun apply(command: List<String>, target: DesktopProxyTarget) {
        try {
            run(command)
        } catch (e: Exception) {
            // The command carries the line's login: it goes into no message.
            var said = e.message.orEmpty()
            if (target.password.isNotBlank()) said = said.replace(target.password, "***")
            if (target.username.isNotBlank()) said = said.replace(target.username, "***")
            error("networksetup ${command.getOrNull(1)} failed for ${command.getOrNull(2)}: $said")
        }
    }

    private suspend fun allNetworkServices(): List<String> =
        run(listOf("networksetup", "-listallnetworkservices"))
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("An asterisk") }
            .map { it.removePrefix("*") }
            .toList()

    private suspend fun enabledNetworkServices(): List<String> =
        run(listOf("networksetup", "-listallnetworkservices"))
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("An asterisk") && !it.startsWith("*") }
            .toList()

    private suspend fun read(service: String, target: DesktopProxyTarget): MacOsServiceProxies {
        suspend fun entry(verb: String): MacOsProxyEntry {
            val said = fields(run(listOf("networksetup", verb, service)))
            return MacOsProxyEntry(
                enabled = said["enabled"].equals("Yes", ignoreCase = true),
                server = said["server"].orEmpty(),
                port = said["port"]?.toIntOrNull() ?: 0
            )
        }
        val socks = entry("-getsocksfirewallproxy")
        val auto = readAutoProxyState(service)
        val discovery = fields(run(listOf("networksetup", "-getproxyautodiscovery", service)))
        return MacOsServiceProxies(
            service = service,
            web = entry("-getwebproxy"),
            secureWeb = entry("-getsecurewebproxy"),
            // Our own port, left by a run that could not put things back, is nobody's proxy.
            socks = if (socks.server == target.socksHost && socks.port == target.socksPort) MacOsProxyEntry() else socks,
            pacEnabled = auto.enabled,
            pacUrl = auto.url,
            discovery = discovery["auto proxy discovery"].equals("On", ignoreCase = true)
        )
    }

    private suspend fun readAutoProxyState(service: String): MacOsAutoProxyState {
        val said = fields(run(listOf("networksetup", "-getautoproxyurl", service)))
        return MacOsAutoProxyState(
            service,
            enabled = said["enabled"].equals("Yes", ignoreCase = true),
            url = said["url"]?.takeIf { it.isNotBlank() && it != "(null)" }
        )
    }

    /** `Name: value` lines, the names lowercased. */
    private fun fields(output: String): Map<String, String> =
        output.lineSequence()
            .filter { ':' in it }
            .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }

    private suspend fun writeJournal(services: List<MacOsServiceProxies>) {
        val file = journal ?: return
        val text = Json.encodeToString(MacOsProxyJournal.serializer(), MacOsProxyJournal(appPid, services))
        withContext(Dispatchers.IO) {
            file.toAbsolutePath().parent?.let { Files.createDirectories(it) }
            Files.writeString(file, text)
        }
    }

    private suspend fun readJournal(): MacOsProxyJournal? {
        val file = journal ?: return null
        return withContext(Dispatchers.IO) {
            if (!Files.isRegularFile(file)) return@withContext null
            runCatching { Json.decodeFromString(MacOsProxyJournal.serializer(), Files.readString(file)) }
                .getOrNull()
                .also { if (it == null) runCatching { Files.deleteIfExists(file) } }
        }
    }

    private suspend fun deleteJournal() {
        val file = journal ?: return
        withContext(Dispatchers.IO) { runCatching { Files.deleteIfExists(file) } }
    }

    companion object {
        fun defaultJournal(): Path = DesktopPaths.appDataDir().resolve("macos-proxy.json")

        fun enableCommands(services: List<String>, target: DesktopProxyTarget): List<List<String>> =
            services.flatMap { service ->
                val set = mutableListOf(
                    "networksetup", "-setsocksfirewallproxy", service,
                    target.socksHost, target.socksPort.toString()
                )
                // "off" said out loud: without it macOS keeps the authenticated
                // flag and the credentials of the last proxy that had any, and a
                // front that takes none is then greeted with somebody else's login.
                set += if (target.username.isNotBlank()) {
                    listOf("on", target.username, target.password)
                } else {
                    listOf("off")
                }
                listOf(
                    set.toList(),
                    listOf("networksetup", "-setsocksfirewallproxystate", service, "on"),
                    listOf("networksetup", "-setwebproxystate", service, "off"),
                    listOf("networksetup", "-setsecurewebproxystate", service, "off"),
                    listOf("networksetup", "-setautoproxystate", service, "off"),
                    listOf("networksetup", "-setproxyautodiscovery", service, "off")
                )
            }

        /** Switches off the autoproxy of each service where it is enabled with a URL of ours; nothing else. */
        fun staleOwnPacCommands(states: List<MacOsAutoProxyState>): List<List<String>> =
            states
                .filter { it.enabled && OwnPacUrl.isOurs(it.url) }
                .map { listOf("networksetup", "-setautoproxystate", it.service, "off") }

        /** Each service's proxies as they were. */
        fun restoreCommands(states: List<MacOsServiceProxies>): List<List<String>> =
            states.flatMap { state ->
                val commands = mutableListOf<List<String>>()
                fun net(vararg arguments: String) {
                    commands += listOf("networksetup", *arguments)
                }
                if (state.socks.server.isNotBlank()) {
                    net("-setsocksfirewallproxy", state.service, state.socks.server, state.socks.port.toString(), "off")
                }
                net("-setsocksfirewallproxystate", state.service, if (state.socks.enabled) "on" else "off")
                // Their values were never touched: the state is all there is to put back.
                if (state.web.enabled) net("-setwebproxystate", state.service, "on")
                if (state.secureWeb.enabled) net("-setsecurewebproxystate", state.service, "on")
                // A PAC URL of ours is never put back: it is a leftover, not the person's.
                if (state.pacEnabled && !state.pacUrl.isNullOrBlank() && !OwnPacUrl.isOurs(state.pacUrl)) {
                    net("-setautoproxyurl", state.service, state.pacUrl)
                    net("-setautoproxystate", state.service, "on")
                } else {
                    net("-setautoproxystate", state.service, "off")
                }
                if (state.discovery) net("-setproxyautodiscovery", state.service, "on")
                commands
            }

        /**
         * Waits for process [app] to end, and then runs [commands], if the
         * journal at [journal] is still that process's: a run that stopped in
         * order has deleted it, and a later run has written its own.
         */
        fun watchScript(app: Long, journal: Path, commands: List<List<String>>): String {
            val file = quoted(journal.toString())
            return buildString {
                appendLine("while kill -0 $app 2>/dev/null; do sleep 1; done")
                appendLine("grep -q '\"app\":$app,' $file 2>/dev/null || exit 0")
                appendLine("whole=yes")
                for (command in commands) appendLine(command.joinToString(" ", transform = ::quoted) + " || whole=no")
                appendLine("[ \$whole = yes ] && rm -f $file")
            }
        }

        private fun quoted(word: String): String = "'" + word.replace("'", "'\\''") + "'"
    }
}

private suspend fun runNetworksetup(command: List<String>): String = withContext(Dispatchers.IO) {
    val process = ProcessBuilder(command).redirectErrorStream(true).start()
    process.outputStream.close()
    val output = process.inputStream.bufferedReader().use { it.readText() }
    val exitCode = process.waitFor()
    // Not the whole command: it may carry a login.
    if (exitCode != 0) error("${command.take(3).joinToString(" ")} failed with code $exitCode: $output")
    output
}

private fun watchingShell(script: String): AutoCloseable? = runCatching {
    val process = ProcessBuilder("/bin/sh", "-c", script)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    AutoCloseable { process.destroy() }
}.getOrNull()
