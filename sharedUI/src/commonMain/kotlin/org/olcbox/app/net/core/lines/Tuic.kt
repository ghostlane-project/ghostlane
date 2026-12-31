package org.olcbox.app.net.core.lines

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.core.CoreLine
import org.olcbox.app.net.core.CoreRefusal
import org.olcbox.app.net.core.CoreSupport
import org.olcbox.app.net.core.putLinkTls

/**
 * TUIC version 5: the core's `tuic` protocol over its own QUIC transport with
 * TLS. No fingerprint, as on every QUIC line, and no ALPN unless the link
 * names one: the core's own is `h3`.
 */
internal object Tuic : CoreLine {
    const val SLUG = "tuic"

    private const val MAX_PASSWORD_BYTES = 4096

    override val shapes: List<String> = listOf(SLUG)

    override fun shape(spec: OutboundSpec): String? = if (spec is OutboundSpec.Tuic) SLUG else null

    override fun refusal(spec: OutboundSpec): String? {
        spec as OutboundSpec.Tuic
        return when {
            spec.password.encodeToByteArray().size > MAX_PASSWORD_BYTES -> "a TUIC password longer than the app sends"
            spec.port !in 1..65535 -> CoreRefusal.BROKEN_PORT
            spec.tls.sni.lowercase() == CoreSupport.FROM_MITM ||
                spec.tls.alpn.any { it.lowercase() == CoreSupport.FROM_MITM } -> CoreSupport.NEEDS_MITM
            else -> CoreSupport.certificateRefusal(spec.tls.pin, spec.tls.verifyName)
        }
    }

    override fun pinHost(spec: OutboundSpec, address: String): OutboundSpec {
        spec as OutboundSpec.Tuic
        val name = spec.host
        return spec.copy(host = address, tls = spec.tls.copy(sni = spec.tls.sni.ifBlank { name }))
    }

    override fun JsonObjectBuilder.putOutbound(spec: OutboundSpec) {
        spec as OutboundSpec.Tuic
        put("protocol", "tuic")
        putJsonObject("settings") {
            put("address", spec.host); put("port", spec.port)
            put("uuid", spec.uuid); put("password", spec.password)
            spec.congestion?.let { put("congestion", it) }
            spec.udpRelayMode?.let { put("udpRelayMode", it) }
            if (spec.zeroRtt) put("zeroRtt", true)
        }
        putJsonObject("streamSettings") {
            put("network", "tuic")
            putLinkTls(
                serverName = spec.tls.sni,
                fingerprint = null,
                alpn = spec.tls.alpn,
                pin = spec.tls.pin,
                verifyName = spec.tls.verifyName,
                insecure = spec.tls.insecure,
            )
        }
    }
}
