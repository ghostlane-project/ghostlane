package org.olcbox.app.net

import org.olcbox.app.crypt.CryptCodec

/**
 * What another app shared to Ghostlane as plain text. The text is anyone's, so
 * only what is plainly a link, or lines of server links, is taken; what comes
 * out goes to the same "add this?" question as a pressed link.
 */
object SharedText {
    /** Far longer than any link or short list; more is not somebody sharing a server. */
    private const val LIMIT = 64 * 1024

    /** What to import from [text], or null when there is no server list in it. */
    fun importPayload(text: String): String? {
        val body = text.trim()
        if (body.isEmpty() || body.length > LIMIT) return null
        ImportLink.payloadOf(body)?.let { return it }
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val single = lines.singleOrNull()
        if (single != null && (ImportLink.listAddressOf(single) != null || isListOrServer(single))) return single
        if (lines.size > 1 && lines.all(::isServer)) return body
        // A config of another client, pasted whole (Clash, sing-box, Xray).
        return body.takeIf { ServerConfigs.linksOf(body)?.isNotEmpty() == true }
    }

    private fun isListOrServer(line: String): Boolean {
        if (line.any { it.isWhitespace() }) return false
        val lower = line.lowercase()
        val web = listOf("https://", "http://").firstOrNull { lower.startsWith(it) }
        if (web != null) return line.length > web.length
        return isServer(line) || CryptCodec.isCryptLink(line) || isPartnerLink(line)
    }

    private fun isServer(line: String): Boolean {
        val lower = line.lowercase()
        return (LinkParser.SCHEMES + "olcrtc://").any { lower.startsWith(it) && lower.length > it.length }
    }
}
