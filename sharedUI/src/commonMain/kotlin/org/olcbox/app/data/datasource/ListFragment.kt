package org.olcbox.app.data.datasource

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.olcbox.app.net.percentDecode

/** The links a list-wide fragment is written into. A VMess link is base64 JSON and is left as it is. */
private val FRAGMENTED_SCHEMES = listOf("vless://", "trojan://")

/**
 * The fragment a list asks for all its links (Happ's `fragmentation-*` names),
 * as a link writes it, `length,interval,packets[,maxSplit]`; null when it is not
 * turned on, or one of its values is missing or outside what the core takes.
 * [value] gives an answer's header, or the list's line of that name.
 */
internal fun listFragment(value: (String) -> String?): String? {
    val on = value("fragmentation-enable")?.trim() ?: return null
    if (on != "1" && !on.equals("true", ignoreCase = true)) return null
    fun said(name: String) = value("fragmentation-$name")?.trim().orEmpty()
    val length = said("length").takeIf { isRange(it, 1, 16_384) } ?: return null
    val interval = said("interval").takeIf { isRange(it, 0, 1_000) } ?: return null
    val written = said("packets")
    val packets = when {
        written.equals("tlshello", ignoreCase = true) -> "tlshello"
        isRange(written, 1, Int.MAX_VALUE, ordered = true) -> written
        else -> return null
    }
    val maxSplit = said("maxsplit")
    if (maxSplit.isNotEmpty() && !isRange(maxSplit, 0, 4_096)) return null
    return listOf(length, interval, packets, maxSplit).filter { it.isNotEmpty() }.joinToString(",")
}

/** A number or `from-to` within [min]..[max]; [ordered] asks that `from` is not past `to`. */
private fun isRange(text: String, min: Int, max: Int, ordered: Boolean = false): Boolean {
    val parts = text.split('-')
    if (parts.size > 2) return false
    val numbers = parts.map { part ->
        part.takeIf { digits -> digits.all { it in '0'..'9' } }?.toIntOrNull()?.takeIf { it in min..max } ?: return false
    }
    return !ordered || numbers.first() <= numbers.last()
}

/**
 * [link] with [fragment] in its query, when it is a link that takes one and says
 * nothing of its own: neither `fragment=` nor a fragment mask in `fm=`.
 */
internal fun withFragment(link: String, fragment: String): String {
    if (FRAGMENTED_SCHEMES.none { link.startsWith(it) }) return link
    val head = link.substringBefore('#')
    val tail = link.substring(head.length)
    val query = head.substringAfter('?', "")
    if (saysFragment(query)) return link
    val joint = when {
        '?' !in head -> "?"
        query.isEmpty() || query.endsWith('&') -> ""
        else -> "&"
    }
    return "$head${joint}fragment=$fragment$tail"
}

private fun saysFragment(query: String): Boolean = query.split('&').any { pair ->
    when (pair.substringBefore('=').lowercase()) {
        "fragment" -> true
        "fm" -> hasFragmentMask(percentDecode(pair.substringAfter('=', "")))
        else -> false
    }
}

private fun hasFragmentMask(finalmask: String): Boolean {
    val masks = (runCatching { Json.parseToJsonElement(finalmask) }.getOrNull() as? JsonObject)?.get("tcp") as? JsonArray
    return masks.orEmpty().any { ((it as? JsonObject)?.get("type") as? JsonPrimitive)?.content == "fragment" }
}
