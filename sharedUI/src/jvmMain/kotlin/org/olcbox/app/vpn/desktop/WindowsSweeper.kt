package org.olcbox.app.vpn.desktop

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** One route made outside the tunnel's own adapter: it outlives the adapter, so it is written down. */
@Serializable
internal data class WindowsRouteRecord(val prefix: String, val interfaceIndex: Int, val nextHop: String? = null)

/** What a run of the Windows tunnel owes the machine, written before each change. */
@Serializable
internal data class WindowsTunRecord(
    val adapter: String,
    /** The tunnel's program and its process, by the names earlier runs wrote them under. */
    @SerialName("hev") val program: String? = null,
    @SerialName("hevPid") val programPid: Long? = null,
    val routes: List<WindowsRouteRecord> = emptyList(),
    val guard: Boolean = false,
)

private val ADAPTER_ALIAS = Regex("[A-Za-z0-9][A-Za-z0-9 _.-]{0,63}")
private val IPV4 = Regex("(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])(\\.(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])){3}")
private val IPV6 = Regex("[0-9A-Fa-f:]{2,39}")
private val GUID = Regex("[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}")
private val WINDOWS_PATH = Regex("[A-Za-z]:\\\\[^\\u0000-\\u001F\"<>|*?]{1,500}")

internal fun isIpv4Address(text: String): Boolean = IPV4.matches(text)

/** An IPv6 address in the plain colon form: groups of up to four hex digits, at most one "::". */
internal fun isIpv6Address(text: String): Boolean {
    if (!IPV6.matches(text) || ":::" in text || text.split("::").size > 2) return false
    val groups = text.split(':')
    return groups.all { it.length <= 4 } && (":" !in text || groups.size in 3..8)
}

internal fun isGuid(text: String): Boolean = GUID.matches(text)

/** A route's destination: an IPv4 or IPv6 address and the length of its prefix. */
internal fun isRoutePrefix(text: String): Boolean {
    val at = text.indexOf('/')
    if (at < 0) return false
    val length = text.substring(at + 1).takeIf { it.length in 1..3 && it.all(Char::isDigit) }?.toInt() ?: return false
    val address = text.substring(0, at)
    return (isIpv4Address(address) && length <= 32) || (isIpv6Address(address) && length <= 128)
}

/** The folder only administrators write, where the run's program is always placed; null where Windows names none. */
internal fun defaultProgramDirectory(): String? = runCatching { WindowsSecureDir.directory().toString() }.getOrNull()

/** What the tunnel's program may be called: hev, or the engine keeping the adapter. */
private val TUNNEL_PROGRAMS = listOf("hev.exe", "ghostlane-engine.exe")

/** True when [path] is one of [TUNNEL_PROGRAMS] directly inside [directory] (letter case does not matter on Windows). */
internal fun isInProgramDirectory(path: String, directory: String?): Boolean {
    if (directory == null) return false
    val at = path.lastIndexOf('\\')
    if (at < 0) return false
    return path.substring(0, at).equals(directory.trimEnd('\\'), ignoreCase = true) &&
        TUNNEL_PROGRAMS.any { path.substring(at + 1).equals(it, ignoreCase = true) }
}

/**
 * Why a journal is not read, or null. Every value the journal holds ends up in
 * a script an administrator runs or in a process that is ended by its name, so
 * each has the one shape the app writes it in; a file that holds another is not
 * this app's.
 */
internal fun WindowsTunRecord.refusal(programDirectory: String? = defaultProgramDirectory()): String? {
    if (!ADAPTER_ALIAS.matches(adapter)) return "the adapter's name"
    if (program != null && !WINDOWS_PATH.matches(program)) return "the program's path"
    if (program != null && !isInProgramDirectory(program, programDirectory)) return "the program's folder"
    if (programPid != null && programPid <= 0) return "the program's process number"
    for (route in routes) {
        // The one route the app lays outside its adapter: to one server's IPv4 address.
        if (!isRoutePrefix(route.prefix) || !route.prefix.endsWith("/32") || !isIpv4Address(route.prefix.dropLast(3))) {
            return "a route's prefix"
        }
        if (route.interfaceIndex <= 0) return "a route's interface index"
        if (route.nextHop != null && !isIpv4Address(route.nextHop)) return "a route's next hop"
    }
    return null
}

/** The record of what the run in progress owes, a file the next start reads. */
internal class WindowsTunJournal(
    val file: Path,
    private val programDirectory: () -> String? = ::defaultProgramDirectory,
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The record, or null when there is none or the file is not one this app
     * wrote: its values go into scripts an administrator runs, so a file with
     * any value of a shape the app never writes is refused whole
     * ([WindowsTunRecord.refusal]).
     */
    @Synchronized
    fun read(): WindowsTunRecord? = runCatching {
        if (!Files.isRegularFile(file)) null
        else json.decodeFromString<WindowsTunRecord>(Files.readString(file)).takeIf { it.refusal(programDirectory()) == null }
    }.getOrNull()

    @Synchronized
    fun write(record: WindowsTunRecord) {
        file.parent?.let { Files.createDirectories(it) }
        val next = file.resolveSibling("${file.fileName}.new")
        Files.writeString(next, json.encodeToString(record))
        Files.move(next, file, StandardCopyOption.REPLACE_EXISTING)
    }

    @Synchronized
    fun update(change: (WindowsTunRecord) -> WindowsTunRecord) {
        val now = read() ?: return
        write(change(now))
    }

    @Synchronized
    fun clear() {
        runCatching { Files.deleteIfExists(file) }
    }
}

/**
 * A PowerShell script written with `§` where it means `$`: a Kotlin string
 * reads every `$name` as a template, and a script is mostly variables.
 */
internal fun psScript(script: String): String = script.trimIndent().replace('§', '$')

/**
 * What is left of a run of the Windows tunnel that did not stop itself: the
 * program of a killed app, the routes it made outside its own adapter, the DNS
 * guard's rules. Read from the journal the run wrote before each change, and
 * by name for what a name can find (the guard's rules and name rule), so a
 * journal that is gone does not leave the guard in place.
 *
 * Run at every start, and by the stop itself, which is the same work. The
 * journal is let go only for what a second look shows gone: without
 * administrator rights nothing here can be taken away, and the next start that
 * has them does it.
 */
internal class WindowsSweeper(
    private val journal: WindowsTunJournal,
    private val addLog: (String) -> Unit = {},
    private val run: suspend (String) -> String = { windowsPowerShell(it, timeoutSeconds = 90) },
) {
    /** What it removed, one line each; empty when there was nothing. */
    suspend fun sweep(): List<String> {
        val record = journal.read()
        val removed = mutableListOf<String>()
        var programLeft = false
        if (record?.programPid != null && record.program != null) {
            when (endProgram(record.programPid, record.program)) {
                true -> removed += "the tunnel's program (pid ${record.programPid})"
                false -> programLeft = true
                null -> {}
            }
        }
        var looked = true
        val output = runCatching { run(removeScript(record?.routes.orEmpty())) }
            .onFailure { looked = false; addLog("Windows TUN sweep: ${it.message}") }
            .getOrDefault("")
        val (left, gone) = output.lines().map { it.trim() }.filter { it.isNotEmpty() }.partition { it.startsWith(LEFT) }
        removed += gone
        val leftRoutes = record?.routes.orEmpty().filter { "${LEFT}route ${it.prefix}" in left }
        val guardLeft = left.any { it.startsWith("${LEFT}firewall ") || it.startsWith("${LEFT}name rule ") }
        if (record != null) {
            if (!adapterGone(record.adapter)) addLog("Windows TUN sweep: the adapter ${record.adapter} is still listed")
            when {
                // Nothing is known to be gone: all of it stays written down.
                !looked -> {}
                leftRoutes.isEmpty() && !guardLeft && !programLeft -> journal.clear()
                else -> journal.write(
                    record.copy(
                        routes = leftRoutes,
                        guard = guardLeft,
                        programPid = record.programPid.takeIf { programLeft },
                    )
                )
            }
        }
        if (left.isNotEmpty() || programLeft) {
            addLog(
                "Windows TUN sweep: not everything could be taken away, which takes administrator rights: " +
                    (left.map { it.removePrefix(LEFT) } + listOfNotNull("the tunnel's program".takeIf { programLeft }))
                        .joinToString() + ". It is done at the next connect."
            )
        }
        removed.forEach { addLog("Windows TUN sweep removed $it") }
        return removed
    }

    /**
     * Ends [pid] when it is still [path]: true when it was ended, false when it
     * lives on, null when there is no such program to end. A process that is not
     * that program is not ours.
     */
    private suspend fun endProgram(pid: Long, path: String): Boolean? = withContext(Dispatchers.IO) {
        val handle = ProcessHandle.of(pid).orElse(null) ?: return@withContext null
        val command = handle.info().command().orElse(null) ?: return@withContext null
        if (!command.equals(path, ignoreCase = true)) return@withContext null
        handle.destroyForcibly()
        runCatching { handle.onExit().get(10, TimeUnit.SECONDS) }
        !handle.isAlive
    }

    private suspend fun adapterGone(adapter: String): Boolean {
        repeat(30) {
            val there = runCatching {
                run("@(Get-NetAdapter -Name ${adapter.powershellString()} -ErrorAction SilentlyContinue).Count").trim() != "0"
            }.getOrDefault(false)
            if (!there) return true
            delay(500)
        }
        return false
    }

    internal companion object {
        /** How a line of the script begins for a thing that is still there when it looks again. */
        const val LEFT = "left "

        /** What the script prints, a line for each thing it took away and one for each still there. */
        fun removeScript(routes: List<WindowsRouteRecord>): String = psScript(
            buildString {
                appendLine("§ErrorActionPreference = 'SilentlyContinue'")
                for (r in routes) {
                    val hop = r.nextHop?.let { " -NextHop " + it.powershellString() }.orEmpty()
                    appendLine("§p = ${r.prefix.powershellString()}; §i = ${r.interfaceIndex}")
                    appendLine(
                        "if (Get-NetRoute -DestinationPrefix §p -InterfaceIndex §i$hop) { " +
                            "Remove-NetRoute -DestinationPrefix §p -InterfaceIndex §i$hop -Confirm:§false; if (§?) { 'route ' + §p } }"
                    )
                }
                append(WindowsDnsGuard.removeLines(announce = true))
                // The second look.
                for (r in routes) {
                    val hop = r.nextHop?.let { " -NextHop " + it.powershellString() }.orEmpty()
                    appendLine(
                        "if (Get-NetRoute -DestinationPrefix ${r.prefix.powershellString()} -InterfaceIndex ${r.interfaceIndex}$hop) " +
                            "{ ${(LEFT + "route " + r.prefix).powershellString()} }"
                    )
                }
                appendLine(
                    "foreach (§r in @(Get-NetFirewallRule -Name '${WindowsDnsGuard.RULE_PREFIX}-*')) { '${LEFT}firewall ' + §r.Name }"
                )
                appendLine(
                    "foreach (§x in @(Get-DnsClientNrptRule | Where-Object { §_.DisplayName -eq '${WindowsDnsGuard.NRPT_NAME}' })) " +
                        "{ '${LEFT}name rule ' + §x.Name }"
                )
            }
        )
    }
}
