package org.olcbox.app.data.datasource

import io.ktor.http.decodeURLPart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.olcbox.app.data.model.DeviceRefusal
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.net.ServerConfigs
import org.olcbox.app.net.serverName

/** A device refusal a panel wrote as one placeholder line in place of its list: its kind and its reason. */
internal data class PlaceholderRefusal(val kind: DeviceRefusal, val reason: String)

/**
 * The refusal in a list's body, or none.
 *
 * Some panels answer a device they turn away with a list of one line, a URI at
 * an address no server has (`0.0.0.0`, or an address of 192.0.2.0/24, the range
 * set aside for examples), and say why in `announce`. The body is read as an
 * import reads it, the base64 of the list or the list itself; exactly one line,
 * a URI at such an address, is the refusal. A body with a real server in it, or
 * with more than one line, is a list. The caller asks only of an answer that
 * says `x-hwid-active: true`.
 *
 * The reason is the [announce] when there is one, else the line's fragment
 * percent-decoded. The kind is read from the reason, trimmed and compared
 * without case: `Device limit reached`, `Device blocked`, `HWID required`;
 * any other reason is the limit, as a kind this version does not know reads.
 */
internal fun placeholderRefusal(body: String, announce: String?): PlaceholderRefusal? {
    val line = linesOf(body).singleOrNull()?.takeIf(::isPlaceholderLine) ?: return null
    val reason = announce?.trim()?.takeIf { it.isNotEmpty() } ?: wordsOf(line).take(SubscriptionMetadata.ANNOUNCE_MAX_CHARS)
    val kind = when (reason.trim().lowercase()) {
        "device blocked" -> DeviceRefusal.Blocked
        "hwid required" -> DeviceRefusal.NotSupported
        else -> DeviceRefusal.LimitReached
    }
    return PlaceholderRefusal(kind, reason)
}

/**
 * The closing of a list in a body of nothing but placeholder lines, or none.
 *
 * A panel whose customer has run out of time or traffic may write, in place of
 * the servers, lines that only say so. What ran out is read from the numbers of
 * `subscription-userinfo` and never from the words: each provider writes those
 * its own way. The words are the reason, in the order of the lines. With
 * neither run out, such a body is a list with no server in it.
 */
internal fun placeholderClosing(body: String, usedBytes: Long?, totalBytes: Long?, expiresAtEpochMs: Long?, nowEpochMs: Long): PlaceholderRefusal? {
    val kind = when {
        expiresAtEpochMs != null && expiresAtEpochMs <= nowEpochMs -> DeviceRefusal.Ended
        totalBytes != null && usedBytes != null && usedBytes >= totalBytes -> DeviceRefusal.TrafficUsed
        else -> return null
    }
    val lines = linesOf(body)
    if (lines.isEmpty() || !lines.all(::isPlaceholderLine)) return null
    return PlaceholderRefusal(kind, lines.map(::wordsOf).filter { it.isNotEmpty() }.joinToString(" · ").take(SubscriptionMetadata.ANNOUNCE_MAX_CHARS))
}

/**
 * What a host wrote for the person whose device it turned away with a 403, or
 * none. Some panels have no flag for it: the body is a sentence, or a JSON
 * object with the sentence as its `detail`. It is taken when it speaks of the
 * device, in one of the languages panels write it in. Any other 403 is a
 * rejection, and may be a guard in front of the host that takes an app for a robot.
 */
internal fun refusedDeviceWords(body: String): String? {
    val text = body.trim()
    val said = if (text.startsWith("{")) {
        val answer = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
        (answer?.get("detail") as? JsonPrimitive)?.takeIf { it.isString }?.content
    } else {
        text.takeUnless { '<' in it }
    }
    return said?.split(WHITE_SPACE)?.filter { it.isNotEmpty() }?.joinToString(" ")
        ?.takeIf { words -> DEVICE_WORDS.any { it in words.lowercase() } }
        ?.take(SubscriptionMetadata.ANNOUNCE_MAX_CHARS)
}

private val DEVICE_WORDS = listOf("device", "hwid", "устройств", "دستگاه", "设备", "設備", "جهاز", "أجهز")
private val WHITE_SPACE = Regex("\\s+")

private fun linesOf(body: String): List<String> {
    val text = body.trim()
    val decoded = if ("://" in text) text else SubscriptionBodyCodec.decodeBase64(text) ?: text
    return (ServerConfigs.linksOf(decoded) ?: decoded.lines()).map { it.trim() }.filter { it.isNotEmpty() }
}

/** The name a line gives its server, percent-decoded and without a caption. */
private fun wordsOf(line: String): String =
    line.substringAfter('#', "").let { fragment -> runCatching { fragment.decodeURLPart() }.getOrDefault(fragment) }
        .let { serverName(it).name }
        .trim()

/** Whether [line] is `scheme://[user@]host[:port]...` with a placeholder host. */
internal fun isPlaceholderLine(line: String): Boolean {
    val schemeEnd = line.indexOf("://")
    if (schemeEnd <= 0) return false
    val scheme = line.substring(0, schemeEnd)
    if (!scheme.first().isLetter() || !scheme.all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) return false
    val authority = line.substring(schemeEnd + 3).takeWhile { it != '/' && it != '?' && it != '#' }
    val host = authority.substringAfterLast('@').substringBeforeLast(':')
    if (host == "0.0.0.0") return true
    val parts = host.split('.')
    return parts.size == 4 &&
        parts[0] == "192" && parts[1] == "0" && parts[2] == "2" &&
        parts[3].isNotEmpty() && parts[3].length <= 3 && parts[3].all { it in '0'..'9' } &&
        parts[3].toInt() <= 255
}
