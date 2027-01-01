package org.olcbox.app.net.core.lines

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.core.CoreLine
import org.olcbox.app.net.core.CoreRefusal
import org.olcbox.app.net.core.CoreSupport
import org.olcbox.app.net.core.putLinkTls

/**
 * MASQUE (CONNECT-IP): the core's `masque` outbound over HTTP/3, or HTTP/2
 * where the ALPN asks for it, always with TLS. No fingerprint: a MASQUE link
 * names none. The refusals are the core's own rules for `masqueSettings`, over
 * which it would refuse the whole config.
 */
internal object Masque : CoreLine {
    const val SLUG = "masque"

    private const val MAX_HEADERS = 64
    private const val MAX_HEADER_BYTES = 8 * 1024
    private const val TOKEN = "!#\$%&'*+-.^_`|~"

    /** What the core replaces in a path before it looks for other braces, as Xray does. */
    private val PATH_VARIABLES = listOf(
        "{target}", "{ipproto}", "{?target,ipproto}", "{?ipproto,target}", "{&target,ipproto}", "{&ipproto,target}",
    )

    const val BROKEN_PATH = "the MASQUE path does not start with / or names a variable the core does not fill"
    const val BROKEN_HOST = "the MASQUE host is not a host name"
    const val BROKEN_HEADER = "the headers are not ones the core sends"
    const val COLON_IN_USER = "a MASQUE user name cannot hold a ':'"

    override val shapes: List<String> = listOf(SLUG)

    override fun shape(spec: OutboundSpec): String? = if (spec is OutboundSpec.Masque) SLUG else null

    override fun refusal(spec: OutboundSpec): String? {
        spec as OutboundSpec.Masque
        return when {
            spec.port !in 1..65535 -> CoreRefusal.BROKEN_PORT
            ':' in spec.user -> COLON_IN_USER
            spec.path.isNotEmpty() && !readsPath(spec.path) -> BROKEN_PATH
            spec.authority.isNotEmpty() && !isHost(spec.authority) -> BROKEN_HOST
            !sendsHeaders(spec) -> BROKEN_HEADER
            spec.tls.sni.lowercase() == CoreSupport.FROM_MITM ||
                spec.tls.alpn.any { it.lowercase() == CoreSupport.FROM_MITM } -> CoreSupport.NEEDS_MITM
            else -> CoreSupport.certificateRefusal(spec.tls.pin, spec.tls.verifyName)
        }
    }

    private fun readsPath(path: String): Boolean {
        val filled = PATH_VARIABLES.fold(path) { text, variable -> text.replace(variable, "*") }
        return filled.startsWith('/') && '{' !in filled && '}' !in filled
    }

    /** A name, an IPv4 address or a bracketed IPv6 one, each with a port or without. */
    private fun isHost(text: String): Boolean {
        if (text.any { it <= ' ' || it == '\u007f' || it in "/?#@%{}\\^`|" }) return false
        if (text.startsWith("[")) {
            val close = text.indexOf(']')
            if (close < 0 || ':' !in text.substring(1, close)) return false
            val rest = text.substring(close + 1)
            return rest.isEmpty() || rest.startsWith(":") && rest.drop(1).all { it in '0'..'9' }
        }
        val colon = text.indexOf(':')
        return '[' !in text && (colon < 0 || text.drop(colon + 1).all { it in '0'..'9' })
    }

    /**
     * Token names and values without control characters; no `Host` or
     * `Capsule-Protocol`, no `Authorization` beside a user or a password, and
     * over HTTP/2 no `TE` but `trailers`.
     */
    private fun sendsHeaders(spec: OutboundSpec.Masque): Boolean = spec.headers.size <= MAX_HEADERS &&
        spec.headers.all { (name, value) ->
            val lower = name.lowercase()
            name.isNotEmpty() && name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in TOKEN } &&
                value.encodeToByteArray().size <= MAX_HEADER_BYTES &&
                value.all { it == '\t' || it >= ' ' && it != '\u007f' } &&
                lower != "host" && lower != "capsule-protocol" &&
                !(lower == "authorization" && (spec.user.isNotEmpty() || spec.pass.isNotEmpty())) &&
                !(lower == "te" && spec.overTcp && !value.equals("trailers", ignoreCase = true))
        }

    /** The request's host falls back to the TLS server name, so the name stays there. */
    override fun pinHost(spec: OutboundSpec, address: String): OutboundSpec {
        spec as OutboundSpec.Masque
        val name = spec.host
        return spec.copy(host = address, tls = spec.tls.copy(sni = spec.tls.sni.ifBlank { name }))
    }

    override fun JsonObjectBuilder.putOutbound(spec: OutboundSpec) {
        spec as OutboundSpec.Masque
        put("protocol", "masque")
        putJsonObject("settings") {
            put("address", spec.host); put("port", spec.port)
        }
        putJsonObject("streamSettings") {
            put("network", "masque")
            putLinkTls(
                serverName = spec.tls.sni,
                fingerprint = null,
                alpn = spec.tls.alpn,
                pin = spec.tls.pin,
                verifyName = spec.tls.verifyName,
                insecure = spec.tls.insecure,
            )
            // Without settings of its own the core keeps one tunnel open.
            val settings = buildJsonObject {
                if (spec.path.isNotEmpty()) put("path", spec.path)
                if (spec.authority.isNotEmpty()) put("host", spec.authority)
                if (spec.user.isNotEmpty()) put("user", spec.user)
                if (spec.pass.isNotEmpty()) put("pass", spec.pass)
                if (spec.headers.isNotEmpty()) {
                    putJsonObject("headers") {
                        spec.headers.entries.sortedBy { it.key }.forEach { (name, value) -> put(name, value) }
                    }
                }
            }
            if (settings.isNotEmpty()) put("masqueSettings", settings)
        }
    }
}
