package org.olcbox.app.net

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry

/** What a location actually speaks, derived from its own link. */
enum class TransportKind {
    Reality,
    Hysteria2,
    Xhttp,
    /**
     * VLESS over an HTTP upgrade inside ordinary TLS: what an observer sees is
     * a browser on a website with a certificate of its own. Lists name such a
     * line WebTunnel, and so does the app.
     */
    WebTunnel,
    Grpc,
    /** VLESS over TLS without Reality keys, and not [WebTunnel]. */
    Tls,
    /** VLESS with no TLS at all (`security=none`). */
    Plain,
    Trojan,
    Shadowsocks,
    Vmess,
    /** A plain SOCKS5 proxy: nothing on the way to it is encrypted. */
    Socks,
    Olcrtc;

    /** Short label for the UI. */
    fun label(): String = when (this) {
        Reality -> "Reality"
        Hysteria2 -> "Hysteria2"
        Xhttp -> "XHTTP"
        WebTunnel -> "WebTunnel"
        Grpc -> "gRPC"
        Tls -> "TLS"
        Plain -> "No TLS"
        Trojan -> "Trojan"
        Shadowsocks -> "Shadowsocks"
        Vmess -> "VMess"
        Socks -> "SOCKS5"
        Olcrtc -> "olcRTC"
    }
}

fun LocationConfig.transportKind(): TransportKind = when (kind) {
    LocationKind.Olcrtc -> TransportKind.Olcrtc
    LocationKind.Hysteria2 -> TransportKind.Hysteria2
    LocationKind.Trojan -> TransportKind.Trojan
    LocationKind.Shadowsocks -> TransportKind.Shadowsocks
    LocationKind.Vmess -> TransportKind.Vmess
    LocationKind.Socks -> TransportKind.Socks
    LocationKind.Vless -> {
        when (val spec = rawLink?.let { LinkParser.parse(it) }) {
            is OutboundSpec.Vless ->
                when {
                    spec.transport is TransportSpec.Xhttp -> TransportKind.Xhttp
                    spec.transport is TransportSpec.Grpc -> TransportKind.Grpc
                    spec.publicKey.isNotBlank() -> TransportKind.Reality
                    spec.plain -> TransportKind.Plain
                    spec.transport is TransportSpec.HttpUpgrade -> TransportKind.WebTunnel
                    else -> TransportKind.Tls
                }
            else -> TransportKind.Tls
        }
    }
}

object TransportSelector {

    /**
     * Reality first: fastest and usually passes. Hysteria2 next: fast wherever UDP
     * survives. WebTunnel before XHTTP: one stream, where XHTTP is a request at
     * a time. XHTTP last: the most DPI-resistant and the slowest.
     */
    private val DEFAULT_ORDER = listOf(
        TransportKind.Reality,
        TransportKind.Hysteria2,
        TransportKind.Grpc,
        TransportKind.WebTunnel,
        TransportKind.Xhttp,
        TransportKind.Tls,
        TransportKind.Trojan,
        TransportKind.Vmess,
        TransportKind.Shadowsocks,
        TransportKind.Plain
    )

    /**
     * Candidates to try, best first.
     *
     * [lastKnownGood] (a storageId) is promoted to the front so the common case
     * probes exactly once; the rest keep the default order. olcRTC is never a
     * candidate — see TransportGroup. Nor is a SOCKS5 proxy: it is not encrypted,
     * and the app moves nobody to it by itself.
     */
    fun orderCandidates(
        group: List<LocationEntry>,
        lastKnownGood: String? = null
    ): List<LocationEntry> {
        val usable = group.filter { it.location.kind != LocationKind.Olcrtc && it.location.kind != LocationKind.Socks }
        val byPreference = usable.sortedBy { entry ->
            val index = DEFAULT_ORDER.indexOf(entry.location.transportKind())
            if (index < 0) DEFAULT_ORDER.size else index
        }
        val promoted = byPreference.firstOrNull { it.storageId == lastKnownGood }
            ?: return byPreference
        return listOf(promoted) + byPreference.filterNot { it.storageId == promoted.storageId }
    }
}
