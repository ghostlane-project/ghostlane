package org.olcbox.app.net

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/*
 * The values of a WireGuard server as the core reads them, whatever wrote the
 * server: a link, a `.conf`, or another client's config. What the core would
 * refuse the whole config for is either left out, where leaving it out changes
 * nothing the server sees, or said in [OutboundSpec.WireGuard.unsupported].
 */

private const val HEX_DIGITS = "0123456789abcdefABCDEF"

/**
 * A WireGuard key as this app writes it, 32 bytes in padded base64, from base64
 * of either alphabet or 64 hex digits; null for anything else.
 */
@OptIn(ExperimentalEncodingApi::class)
internal fun wireGuardKey(text: String): String? {
    val written = text.trim()
    val bytes = when (written.length) {
        64 -> written.takeIf { key -> key.all { it in HEX_DIGITS } }
            ?.let { key -> ByteArray(32) { key.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }
        43, 44 -> runCatching {
            Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
                .decode(written.replace('-', '+').replace('_', '/'))
        }.getOrNull()
        else -> null
    }
    return bytes?.takeIf { it.size == 32 }?.let { Base64.encode(it) }
}

private fun ipv4Of(text: String): List<Int>? =
    if (text.length > 15 || text.any { it !in "0123456789." }) null else RoutingRule.ipv4(text)

private fun ipv6Of(text: String): List<Int>? =
    if (text.length > 39 || text.any { it != ':' && it !in HEX_DIGITS }) null else RoutingRule.ipv6(text)

/** An IP address the core takes for a device, a resolver or a peer: no unspecified, multicast, link-local or mapped one. */
internal fun isUsableIp(text: String): Boolean {
    ipv4Of(text)?.let { octets -> return octets[0] !in 224..239 && octets.any { it != 0 } && !octets.all { it == 255 } }
    val groups = ipv6Of(text) ?: return false
    val mapped = groups.take(5).all { it == 0 } && groups[5] == 0xffff
    return groups.any { it != 0 } && groups[0] shr 8 != 0xff && groups[0] and 0xffc0 != 0xfe80 && !mapped
}

/** `address/prefix` with a prefix that fits the family, a bare address given its full length; null for anything else. */
private fun prefixOf(text: String): String? {
    val address = text.substringBefore('/')
    val most = when {
        ipv4Of(address) != null -> 32
        ipv6Of(address) != null -> 128
        else -> return null
    }
    if ('/' !in text) return "$address/$most"
    val bits = text.substringAfter('/')
    if (bits.isEmpty() || bits.length > 3 || bits.any { it !in "0123456789" } || bits.toInt() > most) return null
    return "$address/${bits.toInt()}"
}

/** What a list of resolvers may hold: the first eight usable addresses; names are not asked through a tunnel. */
internal fun tunnelResolvers(written: List<String>): List<String> =
    written.map { it.trim() }.filter(::isUsableIp).distinct().take(MOST_RESOLVERS)

private const val MOST_RESOLVERS = 8
private const val MOST_ALLOWED = 256

// The sentences are the console's too (`cli/crates/gl-links`).
internal const val BROKEN_PRIVATE_KEY = "the link's WireGuard private key is not one (32 bytes)"
internal const val BROKEN_PUBLIC_KEY = "the link's WireGuard server key (publickey) is missing or not one"
internal const val BROKEN_PRESHARED_KEY = "the link's preshared key is not one"
internal const val BROKEN_TUNNEL_ADDRESS = "the link's tunnel address is not one"
internal const val BROKEN_ALLOWED_IPS = "the link's allowedips are not address ranges"
internal const val BROKEN_RESERVED = "the link's reserved is not three bytes"

/** A key of 32 zero bytes, which is none. */
internal const val NO_KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="

/** `25`, or `22-30` as AmneziaWG writes it; null for anything else, and for 0, which is none. */
private fun keepAliveOf(text: String): IntRange? {
    val ends = text.split('-').map { it.trim().toIntOrNull()?.takeIf { seconds -> seconds in 1..65535 } ?: return null }
    return if (ends.size <= 2 && ends.first() <= ends.last()) ends.first()..ends.last() else null
}

/** [text] as three bytes, `1,2,3` (in brackets or not) or their base64; null for anything else. */
@OptIn(ExperimentalEncodingApi::class)
private fun reservedOf(text: String): List<Int>? {
    if (text.length > 32) return null
    if (',' in text) {
        val bytes = text.trim('[', ']').split(',')
            .map { it.trim().toIntOrNull()?.takeIf { byte -> byte in 0..255 } ?: return null }
        return bytes.takeIf { it.size == 3 }
    }
    val decoded = runCatching {
        Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(text)
    }.getOrNull()
    return decoded?.takeIf { it.size == 3 }?.map { it.toInt() and 0xff }
}

/**
 * A WireGuard server from what a link or a `.conf` says of it, each value as it
 * was written. The first of them that cannot be carried is the server's
 * [OutboundSpec.WireGuard.unsupported]; the rest is kept as read. An MTU outside
 * what the tunnel takes is brought to the nearer end, being the device's own.
 */
internal fun wireGuardSpec(
    secretKey: String,
    publicKey: String?,
    host: String,
    port: Int,
    tag: String,
    preSharedKey: String? = null,
    address: List<String> = emptyList(),
    dns: List<String> = emptyList(),
    mtu: String? = null,
    keepAlive: String? = null,
    reserved: String? = null,
    allowedIps: List<String> = emptyList(),
    amnezia: Amnezia.Reading = Amnezia.Reading(null, broken = null),
): OutboundSpec.WireGuard {
    val problems = mutableListOf<String>()
    val secret = wireGuardKey(secretKey)?.takeIf { it != NO_KEY }
    if (secret == null) problems += BROKEN_PRIVATE_KEY
    val public = publicKey?.trim().orEmpty()
    val known = wireGuardKey(public)?.takeIf { it != NO_KEY }
    if (known == null) problems += BROKEN_PUBLIC_KEY
    val shared = preSharedKey?.trim()?.takeIf { it.isNotEmpty() }
    val preShared = shared?.let(::wireGuardKey)
    if (shared != null && preShared == null) problems += BROKEN_PRESHARED_KEY

    // The core takes one address of each family; a server says more only for other clients.
    val written = address.map { it.trim() }.filter { it.isNotEmpty() }
    if (written.any { !isUsableIp(it.substringBefore('/')) || prefixOf(it) == null }) problems += BROKEN_TUNNEL_ADDRESS
    val kept = listOfNotNull(written.firstOrNull { ':' !in it }, written.firstOrNull { ':' in it })

    val ranges = allowedIps.map { it.trim() }.filter { it.isNotEmpty() }
    val prefixes = if (ranges.size <= MOST_ALLOWED) ranges.mapNotNull(::prefixOf) else emptyList()
    if (prefixes.size != ranges.size) problems += BROKEN_ALLOWED_IPS

    val bytes = reserved?.trim()?.takeIf { it.isNotEmpty() }
    val three = bytes?.let(::reservedOf)
    if (bytes != null && three == null) problems += BROKEN_RESERVED
    amnezia.broken?.let { problems += it }

    return OutboundSpec.WireGuard(
        secretKey = secret ?: secretKey.trim(),
        publicKey = known ?: public,
        host = host,
        port = port,
        tag = tag,
        preSharedKey = preShared?.takeIf { it != NO_KEY } ?: shared?.takeIf { preShared == null },
        address = kept,
        dns = tunnelResolvers(dns),
        mtu = mtu?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            ?.coerceIn(OutboundSpec.WireGuard.MIN_MTU, OutboundSpec.WireGuard.MAX_MTU),
        keepAlive = keepAlive?.let(::keepAliveOf),
        reserved = three?.takeIf { it != listOf(0, 0, 0) }.orEmpty(),
        allowedIps = prefixes,
        amnezia = amnezia.amnezia,
        unsupported = problems.firstOrNull(),
    )
}
