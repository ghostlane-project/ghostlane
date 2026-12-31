package org.olcbox.app.net

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.net.core.CoreLines
import org.olcbox.app.net.core.CoreSupport

/** What a server's card says of the server's own line, beside its other facts. */
enum class ServerNote {
    /** The server is on the person's own network. */
    LocalNetwork,

    /** Nothing between the app and the server is encrypted. */
    NotEncrypted,

    /** The line is encrypted, and the server's certificate is not checked. */
    Unverified
}

/**
 * Where a server is, read from the address as written. Nothing is looked up: a
 * name that resolves to one of these is not told apart.
 */
object ServerAddress {
    /** The host a server is dialled at; null for a room, which has none. */
    fun hostOf(location: LocationConfig): String? =
        location.rawLink?.let(LinkParser::parse)?.host?.takeIf { it.isNotEmpty() }

    /** Whether [location] dials the device itself: at its server's address, or at the one its answers come from. */
    fun isThisDevice(location: LocationConfig): Boolean =
        location.rawLink?.let(LinkParser::parse)?.let(::dialled).orEmpty().any(::isThisDevice)

    /** The addresses a line dials: its server's, and its second server's where it has one. */
    private fun dialled(spec: OutboundSpec): List<String> = listOfNotNull(spec.host, CoreLines.downloadServer(spec))

    /** The device's own addresses: loopback, the unspecified address, `localhost`. */
    fun isThisDevice(host: String): Boolean {
        val name = bare(host)
        if (name == "localhost" || name.endsWith(".localhost") || name == "localhost.localdomain") return true
        ipv4(name)?.let { return it[0] == 127 || it[0] == 0 }
        // An IPv4 address written inside an IPv6 one, dotted: `::ffff:127.0.0.1`.
        if (name.startsWith("::ffff:")) ipv4(name.removePrefix("::ffff:"))?.let { return it[0] == 127 || it[0] == 0 }
        val groups = RoutingRule.ipv6(name.substringBefore('%')) ?: return false
        if (groups.take(7).all { it == 0 } && groups[7] <= 1) return true
        return mapped(groups)?.let { it[0] == 127 || it[0] == 0 } == true
    }

    /** An address that means something only on the network around the device. */
    fun isLocalNetwork(host: String): Boolean {
        val name = bare(host)
        ipv4(name)?.let { return localV4(it) }
        val groups = RoutingRule.ipv6(name.substringBefore('%'))
        if (groups != null) {
            mapped(groups)?.let { return localV4(it) }
            // fc00::/7 and fe80::/10.
            return groups[0] and 0xfe00 == 0xfc00 || groups[0] and 0xffc0 == 0xfe80
        }
        if (name.isEmpty() || ':' in name) return false
        return '.' !in name || LOCAL_SUFFIXES.any { name.endsWith(it) }
    }

    /** What the card of [location] says of its line; empty for a room and for a line with nothing to say. */
    fun notes(location: LocationConfig): List<ServerNote> {
        val spec = location.rawLink?.let(LinkParser::parse) ?: return emptyList()
        return listOfNotNull(
            ServerNote.LocalNetwork.takeIf { dialled(spec).any { isThisDevice(it) || isLocalNetwork(it) } },
            ServerNote.NotEncrypted.takeIf { notEncrypted(spec) },
            ServerNote.Unverified.takeIf { CoreSupport.checksNothing(spec) }
        )
    }

    private fun notEncrypted(spec: OutboundSpec): Boolean = when (spec) {
        is OutboundSpec.Vless -> spec.plain && spec.encryption == null
        is OutboundSpec.Vmess -> spec.tls == null && spec.security.lowercase() in setOf("none", "zero")
        is OutboundSpec.Socks -> true
        // Hysteria 2 and TUIC are QUIC, Trojan and AnyTLS here are TLS, the Shadowsocks methods taken
        // are all AEAD, and WireGuard and MASQUE encrypt by their nature.
        is OutboundSpec.Hysteria2, is OutboundSpec.Trojan, is OutboundSpec.Shadowsocks, is OutboundSpec.Tuic,
        is OutboundSpec.AnyTls, is OutboundSpec.WireGuard, is OutboundSpec.Masque -> false
    }

    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".internal")

    private fun bare(host: String): String =
        host.trim().lowercase().removePrefix("[").removeSuffix("]").removeSuffix(".")

    private fun localV4(octets: List<Int>): Boolean {
        val (a, b) = octets
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
            (a == 169 && b == 254) || (a == 100 && b in 64..127)
    }

    private fun mapped(groups: List<Int>): List<Int>? {
        if (!(groups.take(5).all { it == 0 } && groups[5] == 0xffff)) return null
        return listOf(groups[6] shr 8, groups[6] and 0xff, groups[7] shr 8, groups[7] and 0xff)
    }

    /**
     * An IPv4 address in any form a resolver reads as a number: one to four
     * parts, each decimal, octal or hexadecimal, the last filling what is left.
     */
    private fun ipv4(name: String): List<Int>? {
        val parts = name.split('.')
        if (parts.size > 4) return null
        val numbers = parts.map { part ->
            val number = when {
                part.startsWith("0x") -> part.substring(2).toLongOrNull(16)
                part.length > 1 && part.startsWith("0") -> part.toLongOrNull(8)
                else -> part.toLongOrNull()
            }
            number?.takeIf { it >= 0 } ?: return null
        }
        var value = 0L
        for (index in 0 until numbers.size - 1) {
            if (numbers[index] > 255) return null
            value = value or (numbers[index] shl (24 - 8 * index))
        }
        val rest = 32 - 8 * (numbers.size - 1)
        if (numbers.last() >= 1L shl rest) return null
        value = value or numbers.last()
        return listOf(24, 16, 8, 0).map { ((value shr it) and 0xff).toInt() }
    }
}
