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
    Tuic,
    AnyTls,
    WireGuard,
    /** WireGuard with AmneziaWG's parameters that change what goes on the wire. */
    AmneziaWG,
    Masque,
    /** A plain SOCKS5 proxy: nothing on the way to it is encrypted. */
    Socks,
    /**
     * Hysteria2 through a relay (`relay=`). A kind of its own: what the app
     * learns of Hysteria2 on a network says nothing of it.
     */
    Relay,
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
        Tuic -> "TUIC"
        AnyTls -> "AnyTLS"
        WireGuard -> "WireGuard"
        AmneziaWG -> "AmneziaWG"
        Masque -> "MASQUE"
        Socks -> "SOCKS5"
        Relay -> "Relay"
        Olcrtc -> "olcRTC"
    }
}

fun LocationConfig.transportKind(): TransportKind = when (kind) {
    LocationKind.Olcrtc -> TransportKind.Olcrtc
    LocationKind.Hysteria2 ->
        if (hysteria2()?.relay != null) TransportKind.Relay else TransportKind.Hysteria2
    LocationKind.Trojan -> TransportKind.Trojan
    LocationKind.Shadowsocks -> TransportKind.Shadowsocks
    LocationKind.Vmess -> TransportKind.Vmess
    LocationKind.Socks -> TransportKind.Socks
    LocationKind.Tuic -> TransportKind.Tuic
    LocationKind.AnyTls -> TransportKind.AnyTls
    LocationKind.WireGuard ->
        if ((rawLink?.let { LinkParser.parse(it) } as? OutboundSpec.WireGuard)?.obfuscated == true) {
            TransportKind.AmneziaWG
        } else {
            TransportKind.WireGuard
        }
    LocationKind.Masque -> TransportKind.Masque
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

private fun LocationConfig.hysteria2(): OutboundSpec.Hysteria2? =
    rawLink?.let { LinkParser.parse(it) } as? OutboundSpec.Hysteria2

/**
 * The server and port a ping of a line that nothing is connected to asks, or
 * null where there is none: a link that does not parse, and a relay line, whose
 * server is not to be reached but through the relay.
 */
fun LocationConfig.pingEndpoint(): Pair<String, Int>? =
    rawLink?.let { LinkParser.parse(it) }
        ?.takeIf { it.host.isNotBlank() && (it as? OutboundSpec.Hysteria2)?.relay == null }
        ?.let { it.host to it.port }

object TransportSelector {

    /**
     * Reality first: fastest and usually passes. Hysteria2 next: fast wherever UDP
     * survives. WebTunnel before XHTTP: one stream, where XHTTP is a request at
     * a time. XHTTP last: the most DPI-resistant and the slowest. WireGuard as
     * it is comes late: its handshake is known on sight. A relay line after
     * every direct one: it goes a longer way, through somebody else.
     */
    private val DEFAULT_ORDER = listOf(
        TransportKind.Reality,
        TransportKind.Hysteria2,
        TransportKind.Tuic,
        TransportKind.Grpc,
        TransportKind.WebTunnel,
        TransportKind.Xhttp,
        TransportKind.Tls,
        TransportKind.Trojan,
        TransportKind.AnyTls,
        TransportKind.Vmess,
        TransportKind.Shadowsocks,
        TransportKind.AmneziaWG,
        TransportKind.Masque,
        TransportKind.WireGuard,
        TransportKind.Plain,
        TransportKind.Relay
    )

    /** Where [kind] stands in the order of preference: the less, the sooner it is tried. */
    fun rank(kind: TransportKind): Int = DEFAULT_ORDER.indexOf(kind).let { if (it < 0) DEFAULT_ORDER.size else it }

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
        val byPreference = usable.sortedBy { rank(it.location.transportKind()) }
        val promoted = byPreference.firstOrNull { it.storageId == lastKnownGood }
            ?: return byPreference
        return listOf(promoted) + byPreference.filterNot { it.storageId == promoted.storageId }
    }
}
