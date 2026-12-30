package org.olcbox.app.data.datasource

import org.olcbox.app.net.LinkParser

/** The most of a list's own lines that are read, and the most bytes of them. */
internal const val LIST_LINES_MAX = 200
internal const val LIST_LINES_MAX_BYTES = 64 * 1024

private val LIST_LINE_NAMES = setOf(
    "profile-title", "profile-update-interval", "subscription-userinfo", "support-url", "profile-web-page-url",
    "announce", "sub-expire", "sub-expire-button-link", "notification-subs-expire", "hide-settings", "routing",
    "routing-enable", "new-url", "new-domain", "fallback-url"
)
private val LIST_LINE_FAMILIES = listOf("sub-info-", "fragmentation-")
private val ROUTING_LINE_STARTS = listOf("happ://routing/", "incy://routing/")

/** Whether [line] is a routing profile standing by itself in a list, which is the `routing` header. */
internal fun isRoutingLine(line: String): Boolean =
    ROUTING_LINE_STARTS.any { line.startsWith(it, ignoreCase = true) }

/**
 * What a list says of itself in its own lines, `#name: value`, under the names
 * of the headers that say the same: for a panel that cannot set headers. A bare
 * routing link is `routing`. Only a list of links has such lines, plain or
 * base64: in a config of another client a `#` is that client's comment. A name
 * nobody knows is a comment too, and is not counted against the bounds. The
 * first line of a name stands. A stranger's text: at most [LIST_LINES_MAX]
 * lines and [LIST_LINES_MAX_BYTES] of them.
 */
internal fun listLines(content: String): Map<String, String> {
    val text = content.normalizedImportText()
    val body = SubscriptionBodyCodec.decodeBase64(text) ?: text
    val lines = body.lineSequence().map { it.normalizedImportText() }
    if (lines.none { LinkParser.supports(it) || it.startsWith("olcrtc://") }) return emptyMap()
    val said = LinkedHashMap<String, String>()
    var count = 0
    var bytes = 0
    for (line in lines) {
        val (name, value) = listLine(line) ?: continue
        // A character is a byte at least, so a huge line is never encoded to be measured.
        if (count == LIST_LINES_MAX || line.length > LIST_LINES_MAX_BYTES - bytes) break
        bytes += line.encodeToByteArray().size
        if (bytes > LIST_LINES_MAX_BYTES) break
        count++
        if (name !in said) said[name] = value
    }
    return said
}

/** The name and value [line] says, or null for a line that says nothing of the list. */
private fun listLine(line: String): Pair<String, String>? {
    if (isRoutingLine(line)) return "routing" to line
    if (!line.startsWith("#")) return null
    val colon = line.indexOf(':')
    if (colon < 0) return null
    val name = line.substring(1, colon).trim().lowercase()
    if (name !in LIST_LINE_NAMES && LIST_LINE_FAMILIES.none { name.startsWith(it) }) return null
    return name to line.substring(colon + 1).trim()
}
