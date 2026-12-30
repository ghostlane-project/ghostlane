package org.olcbox.app.net

import io.ktor.http.Url
import org.olcbox.app.crypt.CryptCodec
import org.olcbox.app.data.datasource.ImportMode
import org.olcbox.app.data.datasource.ListReader
import org.olcbox.app.data.datasource.normalizedImportText
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.plainText

/**
 * What an import says of itself before anything is fetched or stored: a server
 * list or one server, and where it comes from, written out whole so a name that
 * only resembles another can be seen for what it is.
 *
 * The servers named are the ones the importer itself would take from the text,
 * read by it: a comment or a server's name puts no host here. A room has no
 * host, and is told by its carrier. A hidden list (a crypt link, a partner's
 * link) has nothing to show.
 */
data class ImportPreview(
    val kind: Kind,
    val host: String?,
    val count: Int = 1,
    val hosts: List<String> = listOfNotNull(host),
    /** The carriers of the rooms among the servers. */
    val rooms: List<String> = emptyList(),
    /**
     * A list address over plain `http://` that is not on the person's own
     * network: anyone on the way can change what it answers.
     */
    val unprotected: Boolean = false,
    /** The host of the spare address a list's address names, asked when the first does not answer. */
    val spareHost: String? = null
) {
    enum class Kind { List, Server, Hidden, Backup }

    companion object {
        fun of(payload: String): ImportPreview {
            val text = ImportLink.unwrap(payload.normalizedImportText()).normalizedImportText()
            if (CryptCodec.isCryptLink(text) || isPartnerLink(text)) return ImportPreview(Kind.Hidden, null)
            if (isAddress(text)) {
                val listed = ListAddress.of(text)
                return ImportPreview(
                    Kind.List,
                    addressOf(listed.address),
                    unprotected = isUnprotected(text),
                    spareHost = listed.spare?.let(::addressOf)
                )
            }
            val read = ListReader.read(text) ?: return ImportPreview(Kind.Server, null)
            return of(read.bundle.locations, read.mode == ImportMode.Restore)
        }

        private fun of(servers: List<LocationEntry>, saved: Boolean): ImportPreview {
            val hosts = LinkedHashSet<String>()
            val rooms = LinkedHashSet<String>()
            for (entry in servers) {
                val spec = entry.rawLink?.let(LinkParser::parse)
                if (spec == null) {
                    rooms += entry.location.providerName()
                } else {
                    val host = plainText(spec.host).trim().lowercase()
                    val name = if (':' in host) "[$host]" else host
                    hosts += "$name:${spec.port}"
                }
            }
            val kind = when {
                saved -> Kind.Backup
                servers.size > 1 -> Kind.List
                else -> Kind.Server
            }
            return ImportPreview(kind, hosts.firstOrNull(), servers.size.coerceAtLeast(1), hosts.toList(), rooms.toList())
        }

        private fun isAddress(text: String): Boolean =
            text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)

        /** Whether [text] is a list address anyone on the way can answer in place of its host. */
        fun isUnprotected(text: String): Boolean {
            val address = ImportLink.unwrap(text.normalizedImportText()).normalizedImportText()
            if (!address.startsWith("http://", ignoreCase = true)) return false
            val host = runCatching { Url(address).host }.getOrNull() ?: return true
            return !ServerAddress.isThisDevice(host) && !ServerAddress.isLocalNetwork(host)
        }

        /** The host the request for [address] goes to, as the client reads the address, without a login. */
        private fun addressOf(address: String): String? {
            val url = runCatching { Url(address) }.getOrNull() ?: return null
            val host = plainText(url.host).trim().lowercase()
            if (host.isEmpty()) return null
            val port = url.specifiedPort
            val name = if (':' in host && !host.startsWith("[")) "[$host]" else host
            return if (port > 0) "$name:$port" else name
        }
    }
}
