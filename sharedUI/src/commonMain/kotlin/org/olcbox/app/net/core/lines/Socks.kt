package org.olcbox.app.net.core.lines

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.core.CoreLine
import org.olcbox.app.net.core.CoreSupport
import org.olcbox.app.net.core.putFragment

/**
 * A plain SOCKS5 proxy over TCP, with a login or without: CONNECT for TCP,
 * UDP ASSOCIATE for UDP where the proxy has it. No TLS, no other transport.
 */
internal object Socks : CoreLine {
    const val SLUG = "socks"

    /** RFC 1929 gives each half of the login one byte for its length. */
    private const val MAX_BYTES = 255

    const val LONG_LOGIN = "a SOCKS5 login the core does not send: each half is 1 to $MAX_BYTES bytes"
    const val PORT = "a SOCKS5 port that is none: 1 to 65535"

    override val shapes: List<String> = listOf(SLUG)

    override fun shape(spec: OutboundSpec): String? = if (spec is OutboundSpec.Socks) SLUG else null

    /** Refused: a login longer than the protocol can say, and a port that is none. Neither is quoted. */
    override fun refusal(spec: OutboundSpec): String? {
        spec as OutboundSpec.Socks
        val login = spec.login
        return when {
            login != null && listOf(login.username, login.password).any { it.encodeToByteArray().size !in 1..MAX_BYTES } -> LONG_LOGIN
            spec.port !in 1..65535 -> PORT
            else -> null
        }
    }

    override fun pinHost(spec: OutboundSpec, address: String): OutboundSpec =
        (spec as OutboundSpec.Socks).copy(host = address)

    /** The core's `socks` protocol with one flattened server, over the core's default stream (raw TCP, no TLS). */
    override fun JsonObjectBuilder.putOutbound(spec: OutboundSpec) {
        spec as OutboundSpec.Socks
        put("protocol", "socks")
        putJsonObject("settings") {
            put("address", spec.host); put("port", spec.port)
            spec.login?.let { put("user", it.username); put("pass", it.password) }
        }
        CoreSupport.fragmentFor(spec)?.let { putJsonObject("streamSettings") { putFragment(it) } }
    }
}
