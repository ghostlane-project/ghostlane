package org.olcbox.app.net.core.lines

import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.core.CoreLine
import org.olcbox.app.net.core.CoreRefusal
import org.olcbox.app.net.core.CoreSupport
import org.olcbox.app.net.core.putLinkTls
import org.olcbox.app.net.core.putReality

/** AnyTLS over TCP, with ordinary TLS or with Reality. */
internal object AnyTls : CoreLine {
    const val TLS = "anytls"
    const val REALITY = "anytls-reality"

    private const val MAX_PASSWORD_BYTES = 4096

    override val shapes: List<String> = listOf(TLS, REALITY)

    override fun shape(spec: OutboundSpec): String? = when {
        spec !is OutboundSpec.AnyTls -> null
        spec.reality != null -> REALITY
        else -> TLS
    }

    override fun refusal(spec: OutboundSpec): String? {
        spec as OutboundSpec.AnyTls
        val reality = spec.reality
        return when {
            spec.password.isEmpty() || spec.password.encodeToByteArray().size > MAX_PASSWORD_BYTES ->
                "an AnyTLS password the core does not send (it sends 1 to 4096 bytes)"
            spec.port !in 1..65535 -> CoreRefusal.BROKEN_PORT
            spec.tls.sni.lowercase() == CoreSupport.FROM_MITM -> CoreSupport.NEEDS_MITM
            reality == null -> CoreSupport.certificateRefusal(spec.tls.pin, spec.tls.verifyName)
                ?: CoreSupport.NEEDS_MITM.takeIf { spec.tls.alpn.any { it.lowercase() == CoreSupport.FROM_MITM } }
            spec.tls.insecure -> CoreRefusal.WAIVED_CHECKS
            reality.publicKey.isBlank() -> "a Reality line with no public key"
            spec.tls.sni.isBlank() -> "a Reality line with no server name"
            else -> CoreSupport.mldsaRefusal(reality.mldsa65Verify)
        }
    }

    override fun pinHost(spec: OutboundSpec, address: String): OutboundSpec {
        spec as OutboundSpec.AnyTls
        val name = spec.host
        return spec.copy(host = address, tls = spec.tls.copy(sni = spec.tls.sni.ifBlank { name }))
    }

    override fun JsonObjectBuilder.putOutbound(spec: OutboundSpec) {
        spec as OutboundSpec.AnyTls
        put("protocol", "anytls")
        putJsonObject("settings") {
            put("address", spec.host); put("port", spec.port)
            put("password", spec.password)
        }
        putJsonObject("streamSettings") {
            put("network", "raw")
            val reality = spec.reality
            if (reality != null) {
                putReality(
                    serverName = spec.tls.sni,
                    fingerprint = CoreSupport.realityHello(spec.tls.fingerprint),
                    publicKey = reality.publicKey,
                    shortId = reality.shortId,
                    spiderX = reality.spiderX,
                    mldsa65Verify = reality.mldsa65Verify,
                )
            } else {
                putLinkTls(
                    serverName = spec.tls.sni,
                    fingerprint = CoreSupport.helloName(spec.tls.fingerprint),
                    alpn = spec.tls.alpn,
                    pin = spec.tls.pin,
                    verifyName = spec.tls.verifyName,
                    insecure = spec.tls.insecure,
                )
            }
        }
    }
}
