package org.olcbox.app.net.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.net.HttpDisguise
import org.olcbox.app.net.PortHop
import org.olcbox.app.net.TransportSpec

/*
 * What stands under an outbound's `streamSettings` and is no one kind's: the
 * transport a link names, ordinary TLS, and Reality. A kind's file calls
 * these in the order its outbound is written in; which links it gives them is
 * its own rule.
 */

/** `network` and the transport's own settings. [disguise] is the header a TCP line starts with. */
internal fun JsonObjectBuilder.putTransport(transport: TransportSpec, disguise: HttpDisguise? = null) {
    when (transport) {
        TransportSpec.Tcp -> {
            put("network", "raw")
            if (disguise != null) putRawHeader(disguise)
        }
        is TransportSpec.Grpc -> {
            put("network", "grpc")
            putJsonObject("grpcSettings") {
                put("serviceName", transport.serviceName)
                if (transport.authority.isNotBlank()) put("authority", transport.authority)
                if (transport.multi) put("multiMode", true)
            }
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
                // The link's own object, which the parser has read as one.
                if (transport.extra != null) put("extra", Json.parseToJsonElement(transport.extra))
                // No size of ours. Without `scMaxEachPostBytes` the transport
                // sizes its own upload pipe, and without `h2StreamReceiveWindow`
                // the window of each download, both from what the process may
                // hold. A written window is the most a download moves in one
                // round trip.
            }
        }
        is TransportSpec.Http -> error("no kind of line writes HTTP/2 (type=http) for the core")
    }
}

/**
 * `rawSettings.header`: the HTTP request the core sends before the line's first
 * bytes. What a link leaves unsaid is the core's own (the path `/`, a
 * browser's headers). [block] is the name the settings had before
 * (`tcpSettings`), which a router's older Xray knows alone.
 */
internal fun JsonObjectBuilder.putRawHeader(disguise: HttpDisguise, block: String = "rawSettings") {
    putJsonObject(block) {
        putJsonObject("header") {
            put("type", "http")
            if (disguise.hosts.isNotEmpty() || disguise.paths.isNotEmpty()) {
                putJsonObject("request") {
                    if (disguise.paths.isNotEmpty()) putJsonArray("path") { disguise.paths.forEach { add(it) } }
                    if (disguise.hosts.isNotEmpty()) {
                        putJsonObject("headers") { putJsonArray("Host") { disguise.hosts.forEach { add(it) } } }
                    }
                }
            }
        }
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
    verifyName: String? = null,
) {
    put("security", "tls")
    putJsonObject("tlsSettings") {
        if (serverName.isNotBlank()) put("serverName", serverName)
        if (insecure) put("allowInsecure", true)
        if (fingerprint != null) put("fingerprint", fingerprint)
        if (alpn.isNotEmpty()) putJsonArray("alpn") { alpn.forEach { add(it) } }
        if (pin != null) put("pinnedPeerCertSha256", pin)
        if (verifyName != null) put("verifyPeerCertByName", verifyName)
    }
}

/**
 * The `udphop` mask: the connection moves among [hop]'s ports on the server,
 * from its first packet on. It has to be the last of the UDP masks: the core
 * dials only an outermost one.
 */
internal fun JsonArrayBuilder.addUdpHop(hop: PortHop) {
    addJsonObject {
        put("type", "udphop")
        putJsonObject("settings") {
            put("mode", "intervalRemote")
            put("remotePorts", hop.ports)
            if (hop.interval != null) put("interval", hop.interval)
        }
    }
}

/** `security: reality` and `realitySettings`. */
internal fun JsonObjectBuilder.putReality(
    serverName: String,
    fingerprint: String,
    publicKey: String,
    shortId: String,
    spiderX: String? = null,
    mldsa65Verify: String? = null,
) {
    put("security", "reality")
    putJsonObject("realitySettings") {
        put("serverName", serverName)
        put("fingerprint", fingerprint)
        put("publicKey", publicKey)
        put("shortId", shortId)
        if (spiderX != null) put("spiderX", spiderX)
        if (mldsa65Verify != null) put("mldsa65Verify", mldsa65Verify)
    }
}
