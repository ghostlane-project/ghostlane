package org.olcbox.app.net

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import org.olcbox.app.data.datasource.MAX_LIST_SERVERS

/**
 * A `wg-quick` or AmneziaWG `.conf`, the `vpn://` key that is such a file in
 * base64, or AmneziaVPN's own with one in it ([AmneziaKey]), and a WireGuard
 * link with a file in base64 where its keys and host would stand. Each `[Peer]`
 * with an `Endpoint` comes out as a `wireguard://` link, which says what is
 * wrong with it when it is read; the values go into it as the file writes them.
 * The console reads the same (`cli/crates/gl-links`, `wgconf.rs`).
 */
internal object WgQuick {
    const val VPN_SCHEME = "vpn://"

    /** A list's body is not longer, and neither are the links made of one file together. */
    private const val MAX_CONF = 4 shl 20
    private const val MAX_VPN_LINK = 256 * 1024
    private const val MAX_REMARK = 200

    /** What the `vpn://` links of one list may be unpacked to, all of them. */
    private const val MAX_UNPACKED = 32 shl 20

    /**
     * The links made of a list's configs, files and keys are not longer than
     * this together: what one of them says once stands in the link of each server.
     */
    const val MAX_MADE_LINKS = 8 shl 20

    /** What the lines of one list may still be unpacked to, and the links made of them. */
    class Left {
        var unpacked = MAX_UNPACKED
        var links = MAX_MADE_LINKS
    }

    private class Section {
        /** By name in lower case; a name written twice holds each value, as `Address` and `AllowedIPs` may. */
        val values = mutableMapOf<String, MutableList<String>>()
        var name: String? = null
        /** What a comment beside a `[Peer]` says, which is how a panel or a provider names one without `Name =`. */
        var remark: String? = null

        /** Every value of [key], joined. */
        fun all(key: String): String = values[key].orEmpty().filter { it.isNotEmpty() }.joinToString(",")

        fun last(key: String): String = values[key]?.lastOrNull().orEmpty()
    }

    private class Conf(val device: Section, val peers: List<Section>)

    /** `Name = …` behind a `#`. */
    private fun named(comment: String): String? {
        val rest = comment.trimStart('#').trimStart()
        if (!rest.startsWith("name", ignoreCase = true)) return null
        val value = rest.substring(4).trimStart()
        if (!value.startsWith("=")) return null
        return value.substring(1).trim().ifEmpty { null }
    }

    /** A comment's words, or null for one that holds none or a setting somebody took out. */
    private fun remark(comment: String): String? =
        comment.trimStart('#').trim().takeIf { it.isNotEmpty() && '=' !in it && it.length <= MAX_REMARK }

    /**
     * The file [text] is, or null: its first line that says something is a
     * section's head, and one of the sections is `[Interface]`.
     */
    private fun read(text: String): Conf? {
        if (text.length > MAX_CONF) return null
        val device = Section()
        val peers = mutableListOf<Section>()
        var started = false
        var hasDevice = false
        var inPeer = false
        // A name said above a `[Peer]` is that peer's.
        var pending: String? = null
        // The words of a comment right above this line, and whether this line is right below a `[Peer]`.
        var above: String? = null
        var below = false
        for (raw in text.removePrefix("\uFEFF").lineSequence()) {
            val trimmed = raw.trim()
            if (trimmed.startsWith("#")) {
                pending = named(trimmed) ?: pending
                above = remark(trimmed)
                if (below) peers.last().run { remark = remark ?: above }
                below = false
                continue
            }
            val beside = above
            above = null
            below = false
            val line = trimmed.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val isDevice = line.equals("[Interface]", ignoreCase = true)
            val peer = line.equals("[Peer]", ignoreCase = true)
            if (isDevice || peer) {
                started = true
                inPeer = peer
                hasDevice = hasDevice || isDevice
                if (peer) {
                    if (peers.size == MAX_LIST_SERVERS) break
                    peers += Section().apply { remark = beside }
                    below = true
                }
            } else if (!started) {
                return null
            }
            val section = if (inPeer) peers.last() else device
            pending?.let { section.name = it }
            pending = null
            val eq = line.indexOf('=')
            if (eq >= 0) {
                section.values.getOrPut(line.substring(0, eq).trim().lowercase()) { mutableListOf() }
                    .add(line.substring(eq + 1).trim())
            }
        }
        if (device.name == null) device.name = pending
        return if (hasDevice) Conf(device, peers) else null
    }

    /**
     * The links of the peers of [text], or null when it is no such file. [name]
     * is used where the file names a server nowhere.
     */
    fun links(text: String, name: String = ""): List<String>? {
        val conf = read(text) ?: return null
        val device = conf.device
        val address = device.all("address")
        val dns = device.all("dns")
        // Each link repeats the interface's values, so all of them together are bounded too.
        var length = 0
        return conf.peers.asSequence().mapNotNull { peer ->
            val (host, port) = ProxyLinks.authority(peer.last("endpoint")) ?: return@mapNotNull null
            if (port == null) return@mapNotNull null
            val params = listOf(
                "publickey" to peer.last("publickey"),
                "presharedkey" to peer.last("presharedkey"),
                "address" to address,
                "dns" to dns,
                "mtu" to device.last("mtu"),
                "keepalive" to peer.last("persistentkeepalive"),
                "allowedips" to peer.all("allowedips"),
            ) + Amnezia.NAMES.map { it to device.last(it) }
            val said = peer.name ?: device.name ?: peer.remark ?: name.ifEmpty { host }
            ProxyLinks.write("wireguard", percentEncode(device.last("privatekey")), host, port, params, said)
        }.takeWhile { link ->
            length += link.length
            length <= MAX_CONF
        }.toList()
    }

    /**
     * The links of what a `vpn://` link holds: a file, as 3x-ui shares a server,
     * or AmneziaVPN's own key; or of a WireGuard link that is a file in base64.
     * Null for a link that holds neither. A few kilobytes may hold megabytes, so
     * the links of one list share what is [left], and one past that gives none.
     */
    fun linksOfKey(link: String, left: Left = Left()): List<String>? {
        if (link.length > MAX_VPN_LINK) return null
        val held = when {
            !link.startsWith(VPN_SCHEME) -> linksOfFileLink(link)
            left.unpacked == 0 || left.links == 0 -> emptyList()
            else -> linksOfVpn(link, left)
        }
        return held?.takeWhile {
            left.links = maxOf(0, left.links - it.length)
            left.links > 0
        }
    }

    private fun linksOfVpn(link: String, left: Left): List<String>? {
        val body = link.substring(VPN_SCHEME.length).substringBefore('#')
        val bytes = fromBase64(body) ?: return null
        val text = AmneziaKey.unpacked(bytes, minOf(MAX_CONF, left.unpacked)) { left.unpacked -= it }.decodeToString()
        val name = nameOf(link)
        return (links(text, name) ?: AmneziaKey.links(text, name))?.ifEmpty { null }
    }

    /** `<scheme>://<file in base64>#name`; the name is the server's where the file has one. */
    private fun linksOfFileLink(link: String): List<String>? {
        val scheme = ProxyLinks.WIREGUARD_SCHEMES.firstOrNull { link.startsWith(it) } ?: return null
        val body = link.substring(scheme.length).substringBefore('#').substringBefore('?')
        // A link with keys and a host of its own, the usual kind.
        if ('@' in body) return null
        val bytes = fromBase64(body) ?: return null
        val text = runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }.getOrNull() ?: return null
        val name = nameOf(link)
        val links = links(text, name)?.ifEmpty { null } ?: return null
        if (links.size != 1 || name.isEmpty()) return links
        return listOf(links.single().substringBeforeLast('#') + "#" + percentEncode(name))
    }

    private fun nameOf(link: String): String = LinkParser.urlDecode(link.substringAfter('#', "")).trim()

    /** Base64 of either alphabet, padded or not. */
    @OptIn(ExperimentalEncodingApi::class)
    private fun fromBase64(text: String): ByteArray? = runCatching {
        Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
            .decode(text.trim().replace('-', '+').replace('_', '/'))
    }.getOrNull()
}
