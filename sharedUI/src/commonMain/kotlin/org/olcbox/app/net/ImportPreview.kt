package org.olcbox.app.net

import org.olcbox.app.crypt.CryptCodec

/**
 * What an import that began outside the person's own typing says about itself,
 * before anything is fetched: a server list or one server, and the host it
 * comes from, written out whole so a name that only resembles another can be seen for what it is.
 * A list of several lines names how many servers it holds and every distinct host,
 * not the first alone.
 * A hidden list (a crypt link, a partner's link) has no host to show.
 */
data class ImportPreview(
    val kind: Kind,
    val host: String?,
    val count: Int = 1,
    val hosts: List<String> = listOfNotNull(host)
) {
    enum class Kind { List, Server, Hidden }

    companion object {
        fun of(payload: String): ImportPreview {
            val text = ImportLink.unwrap(payload.trim())
            if (CryptCodec.isCryptLink(text) || isPartnerLink(text)) return ImportPreview(Kind.Hidden, null)
            val lines = (ServerConfigs.linksOf(text) ?: text.lines()).map { it.trim() }.filter { it.isNotEmpty() }
            val first = lines.firstOrNull().orEmpty()
            val lower = first.lowercase()
            val isList = lower.startsWith("http://") || lower.startsWith("https://") || lines.size > 1
            val hosts = lines.mapNotNull { hostOf(it) }.distinct()
            return ImportPreview(if (isList) Kind.List else Kind.Server, hostOf(first), lines.size.coerceAtLeast(1), hosts)
        }

        /** The authority of a link, without a login, as written. */
        internal fun hostOf(link: String): String? {
            val afterScheme = link.substringAfter("://", missingDelimiterValue = "")
            if (afterScheme.isEmpty()) return null
            val authority = afterScheme.takeWhile { it != '/' && it != '?' && it != '#' }
            val host = authority.substringAfterLast('@').trim().lowercase()
            return host.takeIf { it.isNotEmpty() }
        }
    }
}
