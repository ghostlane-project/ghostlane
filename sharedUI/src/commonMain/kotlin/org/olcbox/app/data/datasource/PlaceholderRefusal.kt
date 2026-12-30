package org.olcbox.app.data.datasource

import io.ktor.http.decodeURLPart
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
    val text = body.trim()
    val decoded = if ("://" in text) text else SubscriptionBodyCodec.decodeBase64(text) ?: text
    val line = (ServerConfigs.linksOf(decoded) ?: decoded.lines()).map { it.trim() }.filter { it.isNotEmpty() }.singleOrNull() ?: return null
    if (!isPlaceholderLine(line)) return null
    val reason = announce?.trim()?.takeIf { it.isNotEmpty() }
        ?: line.substringAfter('#', "").let { fragment -> runCatching { fragment.decodeURLPart() }.getOrDefault(fragment) }
            .let { serverName(it).name }
            .trim()
            .take(SubscriptionMetadata.ANNOUNCE_MAX_CHARS)
    val kind = when (reason.trim().lowercase()) {
        "device blocked" -> DeviceRefusal.Blocked
        "hwid required" -> DeviceRefusal.NotSupported
        else -> DeviceRefusal.LimitReached
    }
    return PlaceholderRefusal(kind, reason)
}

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
