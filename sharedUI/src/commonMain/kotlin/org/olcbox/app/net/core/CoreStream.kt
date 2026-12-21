package org.olcbox.app.net.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.net.TransportSpec

/*
 * What stands under an outbound's `streamSettings` and is no one kind's: the
 * transport a link names, ordinary TLS, and Reality. A kind's file calls
 * these in the order its outbound is written in; which links it gives them is
 * its own rule.
 */

/**
 * [this] outbound with [window] as its XHTTP `h2StreamReceiveWindow`. `null`
 * writes none, and an outbound with no XHTTP settings is returned as it is.
 */
internal fun JsonObject.withXhttpStreamWindow(window: Int?): JsonObject {
    if (window == null) return this
    val stream = this["streamSettings"] as? JsonObject ?: return this
    val xhttp = stream["xhttpSettings"] as? JsonObject ?: return this
    val settings = JsonObject(xhttp + ("h2StreamReceiveWindow" to JsonPrimitive(window)))
    return JsonObject(this + ("streamSettings" to JsonObject(stream + ("xhttpSettings" to settings))))
}

/** `network` and the transport's own settings. */
internal fun JsonObjectBuilder.putTransport(transport: TransportSpec) {
    when (transport) {
        TransportSpec.Tcp -> put("network", "raw")
        is TransportSpec.Grpc -> {
            put("network", "grpc")
            putJsonObject("grpcSettings") { put("serviceName", transport.serviceName) }
        }
        is TransportSpec.Ws -> {
            put("network", "ws")
            putJsonObject("wsSettings") {
                put("path", transport.path)
                if (transport.host.isNotBlank()) put("host", transport.host)
            }
        }
        is TransportSpec.HttpUpgrade -> {
            put("network", "httpupgrade")
            putJsonObject("httpupgradeSettings") {
                put("path", transport.path)
                if (transport.host.isNotBlank()) put("host", transport.host)
            }
        }
        is TransportSpec.Xhttp -> {
            put("network", "xhttp")
            putJsonObject("xhttpSettings") {
                put("path", transport.path)
                put("host", transport.host)
                put("mode", transport.mode)
                // No size of ours. Without `scMaxEachPostBytes` the transport
                // sizes its own upload pipe where the process's memory is
                // limited. Without `h2StreamReceiveWindow` it opens the window
                // its host can hold; [withXhttpStreamWindow] writes one for the
                // iPhone.
            }
        }
        is TransportSpec.Http -> error("no kind of line writes HTTP/2 (type=http) for the core")
    }
}

/**
 * `security: tls` and `tlsSettings`. [serverName] empty is the server's own
 * name. [fingerprint] is the hello's name, null where the core takes none
 * (its QUIC transports). [alpn] is the link's as it gives it, which Xray's own
 * client writes too: on WebSocket and HTTP upgrade the core keeps exactly
 * `h2, http/1.1` (a browser's offer, ProofKit's WebTunnel links) and turns any
 * other list, or none, into `http/1.1` alone, the fingerprint those links
 * avoid. [pin] is a certificate's SHA-256 as [CoreSupport.pin] spells it.
 *
 * [insecure] is the link's own wish to waive certificate checks, written as
 * `allowInsecure` when a kind hands it on and never otherwise: not as `false`
 * either, so the config of a link that waives nothing is what it was. The
 * core honours it only where this file's callers write it (ordinary TLS, with
 * no [pin] beside it: Hysteria2 leaves it out when it pins) and says so in
 * its log; [CoreSupport.waiverNote] is the app's own sentence for the same.
 */
internal fun JsonObjectBuilder.putTls(
    serverName: String,
    fingerprint: String? = null,
    alpn: List<String> = emptyList(),
    pin: String? = null,
    insecure: Boolean = false,
) {
    put("security", "tls")
    putJsonObject("tlsSettings") {
        if (serverName.isNotBlank()) put("serverName", serverName)
        if (insecure) put("allowInsecure", true)
        if (fingerprint != null) put("fingerprint", fingerprint)
        if (alpn.isNotEmpty()) putJsonArray("alpn") { alpn.forEach { add(it) } }
        if (pin != null) put("pinnedPeerCertSha256", pin)
    }
}

/** `security: reality` and `realitySettings`. */
internal fun JsonObjectBuilder.putReality(serverName: String, fingerprint: String, publicKey: String, shortId: String) {
    put("security", "reality")
    putJsonObject("realitySettings") {
        put("serverName", serverName)
        put("fingerprint", fingerprint)
        put("publicKey", publicKey)
        put("shortId", shortId)
    }
}
