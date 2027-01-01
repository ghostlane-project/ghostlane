package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The links of TUIC, AnyTLS, WireGuard with AmneziaWG, and MASQUE, read and
 * written. A parameter's name is read in any case with `-` and `_` alike; its
 * value is decoded once, as the other links' are, so a `+` in a query is a
 * space and a base64 key's own `+` is put back. A link the core cannot carry
 * is read all the same and says why in [OutboundSpec.unsupported].
 */
internal object ProxyLinks {
    /** A longer line is no link: the largest, AmneziaWG's five packets, is a tenth of this. */
    private const val MAX_LINK = 128 * 1024
    private const val MAX_HEADERS_TEXT = 64 * 1024

    val WIREGUARD_SCHEMES = listOf("wireguard://", "wg://", "awg://", "amneziawg://")

    // The sentences are the console's too (`cli/crates/gl-links`).
    const val TUIC_VERSION_4 = "the link is TUIC version 4 (a token), and the app speaks version 5 only"
    const val BROKEN_UUID = "the link's TUIC user is not a UUID"
    const val TUIC_NOT_TLS = "TUIC runs over TLS, and the link asks for another security"
    const val ANYTLS_NOT_TLS = "AnyTLS runs over TLS or REALITY, and the link asks for neither"
    const val MASQUE_NOT_TLS = "MASQUE runs over TLS, and the link asks for another security"
    const val MASQUE_WARP = "the server is Cloudflare WARP's MASQUE, whose keys the app does not read from a link"
    const val BROKEN_HEADERS = "the link's headers are not ones the core sends"

    private val CONGESTION = setOf("bbr", "cubic", "newreno")
    private val UDP_RELAY_MODES = setOf("native", "quic")

    private val UUID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private val BARE_UUID = Regex("[0-9a-fA-F]{32}")

    /** [text] as a UUID, hyphenated where it is written without; null for anything else. */
    private fun uuidOf(text: String): String? = when {
        UUID.matches(text) -> text
        BARE_UUID.matches(text) -> "${text.take(8)}-${text.substring(8, 12)}-${text.substring(12, 16)}-" +
            "${text.substring(16, 20)}-${text.substring(20)}"
        else -> null
    }

    private class Link(
        /** What stands before the `@`, still encoded; null where there is none. */
        val user: String?,
        val host: String,
        val port: Int?,
        private val values: Map<String, String>,
        val name: String,
    ) {
        /** The first of [names] that says something, without the blanks around it. */
        operator fun get(vararg names: String): String? = names.firstNotNullOfOrNull { values[it]?.trim()?.takeIf { v -> v.isNotEmpty() } }

        /** A base64 value: a query reads its `+` as a space, and one may begin or end it. */
        fun key(vararg names: String): String? = names.firstNotNullOfOrNull { values[it]?.takeIf { v -> v.isNotEmpty() } }
            ?.trim { it.isWhitespace() && it != ' ' }?.replace(' ', '+')

        fun flag(vararg names: String): Boolean = names.any { values[it] == "1" || values[it].equals("true", ignoreCase = true) }

        fun list(vararg names: String): List<String> =
            get(*names).orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** [text] after [scheme] as its parts, or null for what is no link: no host, or a port that is no number. */
    private fun split(text: String, scheme: String): Link? {
        if (text.length > MAX_LINK) return null
        val body = text.substring(scheme.length)
        val main = body.substringBefore('#')
        val whole = main.substringBefore('?').removeSuffix("/")
        val at = whole.lastIndexOf('@')
        val (host, port) = authority(whole.substring(at + 1)) ?: return null
        val values = main.substringAfter('?', "").split('&').mapNotNull { pair ->
            val eq = pair.indexOf('=')
            if (eq < 0) {
                null
            } else {
                folded(LinkParser.urlDecode(pair.substring(0, eq))) to LinkParser.urlDecode(pair.substring(eq + 1))
            }
        }.toMap()
        val user = if (at < 0) null else whole.substring(0, at)
        return Link(user, host, port, values, LinkParser.urlDecode(body.substringAfter('#', "")).trim())
    }

    private fun folded(name: String): String = name.lowercase().filterNot { it == '-' || it == '_' }

    /** A port as digits, from 1 to 65535; null for anything else. */
    private fun portOf(text: String): Int? =
        text.takeIf { it.length in 1..5 && it.all { c -> c in '0'..'9' } }?.toInt()?.takeIf { it in 1..65535 }

    /**
     * `host`, `host:port`, `[v6]` or `[v6]:port`, one `/` after it allowed; an
     * IPv6 address without its brackets is none of them.
     */
    fun authority(text: String): Pair<String, Int?>? {
        val (host, written) = hostAndPort(text.removeSuffix("/")) ?: return null
        if (host.isEmpty() || host.any { it.isWhitespace() || it.isISOControl() || it in "/[]@" }) return null
        return host to if (written == null) null else portOf(written) ?: return null
    }

    private fun hostAndPort(text: String): Pair<String, String?>? {
        if (text.startsWith("[")) {
            val close = text.indexOf(']')
            if (close < 0) return null
            val rest = text.substring(close + 1)
            val port = when {
                rest.isEmpty() -> null
                rest.startsWith(":") -> rest.substring(1)
                else -> return null
            }
            return text.substring(1, close) to port
        }
        val colon = text.indexOf(':')
        if (colon < 0) return text to null
        if (text.lastIndexOf(':') != colon) return null
        return text.substring(0, colon) to text.substring(colon + 1)
    }

    private fun tlsOf(link: Link): TlsSpec = TlsSpec(
        sni = link["sni", "peer"].orEmpty(),
        insecure = link.flag("allowinsecure", "insecure", "skipcertverify"),
        alpn = link.list("alpn"),
        pin = link["pcs"],
    )

    fun tuic(text: String): OutboundSpec.Tuic? {
        val link = split(text, "tuic://") ?: return null
        val port = link.port ?: return null
        val user = percentDecode(link.user ?: return null)
        if (user.isEmpty()) return null
        // Version 4 signed in with one token: no `:` and no UUID.
        val old = link["version"] == "4" || user.substringAfter(':', "").isEmpty() && uuidOf(user.substringBefore(':')) == null
        val uuid = if (old) null else uuidOf(user.substringBefore(':'))
        // No fingerprint: there is no uTLS hello on QUIC.
        val tls = tlsOf(link).copy(verifyName = link["vcn"])
        return OutboundSpec.Tuic(
            uuid = uuid.orEmpty(),
            password = if (old) user else user.substringAfter(':', ""),
            host = link.host,
            port = port,
            tls = tls,
            tag = link.name.ifBlank { link.host },
            congestion = link["congestioncontrol", "congestioncontroller", "congestion"]
                ?.lowercase()?.replace("_", "")?.replace("-", "")?.takeIf { it in CONGESTION },
            udpRelayMode = link["udprelaymode"]?.lowercase()?.takeIf { it in UDP_RELAY_MODES },
            zeroRtt = link.flag("zerortthandshake", "reducertt", "zerortt"),
            unsupported = when {
                old -> TUIC_VERSION_4
                uuid == null -> BROKEN_UUID
                link["security"]?.lowercase() !in setOf(null, "tls") -> TUIC_NOT_TLS
                else -> null
            },
        )
    }

    fun anyTls(text: String): OutboundSpec.AnyTls? {
        val link = split(text, "anytls://") ?: return null
        val password = percentDecode(link.user ?: return null)
        if (password.isEmpty()) return null
        val security = link["security"]?.lowercase()
        val reality = security == "reality" || security == null && link["pbk"] != null
        val tls = tlsOf(link).copy(fingerprint = link["fp"])
        return OutboundSpec.AnyTls(
            password = password,
            host = link.host,
            port = link.port ?: 443,
            // Over Reality the keys say what is checked: no ALPN and no pin of the link's.
            tls = if (reality) tls.copy(alpn = emptyList(), pin = null) else tls,
            tag = link.name.ifBlank { link.host },
            reality = if (!reality) {
                null
            } else {
                RealityKeys(
                    publicKey = link["pbk"].orEmpty(),
                    shortId = link["sid"].orEmpty(),
                    // As a VLESS link's: a path that is not absolute is the client's own to drop.
                    spiderX = link["spx"]?.takeIf { it.startsWith("/") && it.length <= 2048 },
                    mldsa65Verify = link["pqv"],
                )
            },
            unsupported = if (security in setOf(null, "tls", "reality")) null else ANYTLS_NOT_TLS,
        )
    }

    fun wireGuard(text: String, scheme: String): OutboundSpec.WireGuard? {
        val link = split(text, scheme) ?: return null
        val port = link.port ?: return null
        val secret = percentDecode(link.user ?: return null)
        if (secret.isEmpty()) return null
        return wireGuardSpec(
            secretKey = secret.replace(' ', '+'),
            publicKey = link.key("publickey", "peerpublickey"),
            host = link.host,
            port = port,
            tag = link.name.ifBlank { link.host },
            preSharedKey = link.key("presharedkey", "psk"),
            address = link.list("address", "ip", "localaddress"),
            dns = link.list("dns"),
            mtu = link["mtu"],
            keepAlive = link["keepalive", "persistentkeepalive"],
            reserved = link.key("reserved"),
            allowedIps = link.list("allowedips"),
            amnezia = Amnezia.of { name -> link[name] },
        )
    }

    fun masque(text: String): OutboundSpec.Masque? {
        val link = split(text, "masque://") ?: return null
        val port = link.port ?: return null
        val written = link["headers"]
        val headers = written?.let(::headersOf)
        val security = link["security"]?.lowercase()
        val tls = tlsOf(link)
        return OutboundSpec.Masque(
            host = link.host,
            port = port,
            tls = tls.copy(alpn = tls.alpn.filter { it == "h2" || it == "h3" }),
            tag = link.name.ifBlank { link.host },
            path = link["path"].orEmpty(),
            authority = link["host"].orEmpty(),
            user = percentDecode(link.user.orEmpty().substringBefore(':')),
            pass = percentDecode(link.user.orEmpty().substringAfter(':', "")),
            headers = headers.orEmpty(),
            unsupported = when {
                security == "warp" -> MASQUE_WARP
                security != null && security != "tls" -> MASQUE_NOT_TLS
                written != null && headers == null -> BROKEN_HEADERS
                else -> null
            },
        )
    }

    private fun headersOf(text: String): Map<String, String>? {
        // Flat by its shape: anything nested is refused before the reader recurses into it.
        if (text.length > MAX_HEADERS_TEXT || text.count { it == '{' || it == '[' } > MAX_BRACKETS) return null
        val parsed = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
        return parsed.mapValues { (_, value) -> (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null }
    }

    /** Braces in a header's value count too; a hand-written object has far fewer. */
    private const val MAX_BRACKETS = 64

    /**
     * A link as it is shared: [user] as it is to be written, each of [params]
     * that says something, percent-encoded, and the name.
     */
    fun write(
        scheme: String,
        user: String,
        host: String,
        port: Int,
        params: List<Pair<String, String>>,
        name: String,
    ): String = buildString {
        append(scheme).append("://")
        if (user.isNotEmpty()) append(user).append('@')
        append(if (':' in host && !host.startsWith("[")) "[$host]" else host).append(':').append(port)
        val said = params.filter { it.second.isNotEmpty() }
        if (said.isNotEmpty()) append('?').append(said.joinToString("&") { (key, value) -> "$key=${percentEncode(value)}" })
        if (name.isNotEmpty()) append('#').append(percentEncode(name))
    }
}
