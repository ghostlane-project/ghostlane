package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.olcbox.app.vpn.TrafficCounters
import java.util.concurrent.TimeUnit

/**
 * Windows, the engine's tun: the adapter's own counters, which Windows keeps
 * and any user may read (`Get-NetAdapterStatistics`). As on Linux and macOS
 * they count what crosses the tunnel interface: `ReceivedBytes` is on its way
 * in, `SentBytes` on its way out, and the lines behind the tun, which leave
 * beside it, are in neither.
 *
 * An adapter that is not there, an answer that cannot be read and a negative
 * count are no reading, never a zero: a zero would say a tunnel that started
 * again had carried nothing.
 */
internal class WindowsAdapterTraffic(
    private val adapter: String,
    private val ask: suspend (script: String) -> String? = { script ->
        runCatching { windowsPowerShell(script) }.getOrNull()
    },
) : TunnelTraffic {
    override suspend fun read(): TrafficCounters? = ask(script(adapter))?.let(::counters)

    internal companion object {
        /** One object with the two counts, as JSON; nothing at all for an adapter that is not there. */
        fun script(adapter: String): String =
            "\$ErrorActionPreference = 'Stop'; " +
                "Get-NetAdapterStatistics -Name ${adapter.powershellString()} | Select-Object -First 1 " +
                "ReceivedBytes, SentBytes | ConvertTo-Json -Compress"

        fun counters(output: String): TrafficCounters? {
            val parsed = runCatching { Json.parseToJsonElement(output.trim()) }.getOrNull() ?: return null
            val row = (if (parsed is JsonArray) parsed.firstOrNull() else parsed) as? JsonObject ?: return null
            val received = row["ReceivedBytes"]?.jsonPrimitive?.longOrNull ?: return null
            val sent = row["SentBytes"]?.jsonPrimitive?.longOrNull ?: return null
            if (received < 0 || sent < 0) return null
            return TrafficCounters(bytesIn = received, bytesOut = sent)
        }
    }
}

/**
 * PowerShell reads the typographic quotes U+2018 to U+201B as a single quote
 * and U+201C to U+201E as a double one, so a value holding one cannot sit
 * between plain quotes; a backtick is the escape character everywhere but in
 * a single-quoted string, where nothing is left of it to trust.
 */
private val POWERSHELL_SPECIAL = setOf('\u2018', '\u2019', '\u201A', '\u201B', '\u201C', '\u201D', '\u201E', '`')

/**
 * A PowerShell string with exactly this text. Plain text is single-quoted with
 * its quote doubled. A text that holds one of [POWERSHELL_SPECIAL] is put
 * together instead from quoted pieces and `[char]` codes, so that no such
 * character is in the script at all.
 */
internal fun String.powershellString(): String {
    if (none { it in POWERSHELL_SPECIAL }) return "'" + replace("'", "''") + "'"
    val parts = mutableListOf("''")
    val plain = StringBuilder()
    fun flush() {
        if (plain.isNotEmpty()) parts += "'" + plain.toString().replace("'", "''") + "'"
        plain.clear()
    }
    for (c in this) {
        if (c in POWERSHELL_SPECIAL) {
            flush()
            parts += "[char]0x%X".format(c.code)
        } else {
            plain.append(c)
        }
    }
    flush()
    return parts.joinToString(" + ", prefix = "(", postfix = ")")
}

/**
 * Runs a script in Windows PowerShell and returns what it printed. A non-zero
 * exit and a script that outlives [timeoutSeconds] are failures, said with
 * what the script wrote.
 */
internal suspend fun windowsPowerShell(script: String, timeoutSeconds: Long = 15): String =
    withContext(Dispatchers.IO) { windowsPowerShellBlocking(script, timeoutSeconds) }

/**
 * [script] as PowerShell is given it: told first to print in UTF-8. Left to
 * itself Windows PowerShell prints in the console's code page (866 on a
 * Russian Windows), and an adapter named in the system's language, "Беспроводная
 * сеть", came back as other letters: the engine was then told to leave by an
 * interface that does not exist, and no line started
 * (ghostlane-project/ghostlane#315). A process with no console cannot be
 * told, so the line never fails the script.
 */
internal fun windowsPowerShellCommand(script: String): String =
    "try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch {}\n" +
        // The system's own modules and no others: a module in the person's folder could stand in for one.
        // With no double quote: Windows hands a program its arguments as one line, and takes them out of it.
        "\$env:PSModulePath = \$PSHOME + '\\Modules'\n$script"

internal fun windowsPowerShellBlocking(script: String, timeoutSeconds: Long = 15): String {
    val process = WindowsSystem.process(
        listOf(
            "powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command",
            windowsPowerShellCommand(script)
        )
    ).redirectErrorStream(true).start()
    process.outputStream.close()
    return outcome(process, "PowerShell", timeoutSeconds)
}

/** What [process], called [name], printed once it has ended well; a failure says what it had printed by then. */
internal fun outcome(process: Process, name: String, timeoutSeconds: Long): String {
    val output = StringBuffer()
    val reader = Thread {
        // Kept as it comes: one that is ended half way has said something too.
        runCatching {
            process.inputStream.bufferedReader(Charsets.UTF_8).use { text ->
                val piece = CharArray(4096)
                while (true) {
                    val count = text.read(piece)
                    if (count < 0) break
                    output.append(piece, 0, count)
                }
            }
        }
    }.also { it.isDaemon = true; it.start() }
    val ended = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
    if (!ended) process.destroyForcibly()
    reader.join(2_000)
    val text = output.toString().trim()
    if (!ended) error("$name timed out after $timeoutSeconds s\n$text".trim())
    check(process.exitValue() == 0) { text.ifBlank { "$name failed with code ${process.exitValue()}" } }
    return text
}
