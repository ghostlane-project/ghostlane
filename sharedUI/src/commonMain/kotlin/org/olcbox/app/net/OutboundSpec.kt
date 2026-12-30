package org.olcbox.app.net

import kotlinx.serialization.Serializable

@Serializable
enum class LocationKind { Olcrtc, Vless, Hysteria2, Trojan, Shadowsocks, Vmess, Socks }

sealed interface TransportSpec {
    data object Tcp : TransportSpec
    /** gRPC; [multi] is `mode=multi`, and [authority] is empty for the core's own. */
    data class Grpc(val serviceName: String, val multi: Boolean = false, val authority: String = "") : TransportSpec
    /** XHTTP; [extra] is the link's `extra` object as compact JSON, or null. */
    data class Xhttp(val path: String, val host: String, val mode: String, val extra: String? = null) : TransportSpec
    /** WebSocket (`type=ws`); [host] is the Host header, empty for the server's own name. */
    data class Ws(val path: String, val host: String) : TransportSpec
    /** HTTP upgrade (`type=httpupgrade`), the lighter WebSocket handshake. */
    data class HttpUpgrade(val path: String, val host: String) : TransportSpec
    /**
     * sing-box's HTTP transport (`type=http`, or `h2` as older links spell it):
     * HTTP/2 over the outbound's TLS. [hosts] is empty for the server's own name.
     */
    data class Http(val path: String, val hosts: List<String>) : TransportSpec
}

/**
 * The HTTP header a TCP line is disguised as (`headerType=http`): the request
 * the core sends before its first bytes. Empty lists leave the core's own.
 */
data class HttpDisguise(val hosts: List<String>, val paths: List<String>)

/** Ordinary TLS as a Trojan or VMess link spells it (`sni`, `allowInsecure`, `fp`, `alpn`). */
data class TlsSpec(
    val sni: String,
    val insecure: Boolean = false,
    /** uTLS fingerprint; null leaves the core's own ClientHello. */
    val fingerprint: String? = null,
    val alpn: List<String> = emptyList(),
    /** `pcs`: the SHA-256 of the certificates the server may show, as the link writes it. */
    val pin: String? = null,
    /** `vcn`: the names the server's certificate may be for, comma separated. */
    val verifyName: String? = null,
)

sealed interface OutboundSpec {
    val host: String
    val port: Int
    val tag: String

    /**
     * Why no core can carry what the link asks for, as the sentence a person is
     * told, or null. Such a line is kept and shown, and never dialled.
     */
    val unsupported: String? get() = null

    companion object {
        const val UNCARRIED_MASK =
            "the link asks for a disguise (finalmask) the app does not carry, and the server would not understand a line without it"
        const val UNCARRIED_RELAY =
            "the link asks for a relay the app does not know, or names no room for it, and a line that went past the relay is not dialled"
        const val UNREADABLE_EXTRA =
            "the link's XHTTP settings (extra) are not a JSON object the app can read, and the server would not understand a line without them"
        const val UNCARRIED_HEADER =
            "the link asks for a header disguise (headerType) the app does not carry, and the server would not understand a line without it"
    }

    data class Vless(
        val uuid: String,
        override val host: String,
        override val port: Int,
        val sni: String,
        val publicKey: String,   // Reality pbk
        val shortId: String,     // Reality sid
        val fingerprint: String, // fp, default "chrome"
        val flow: String?,       // e.g. xtls-rprx-vision; null for xhttp
        val transport: TransportSpec,
        override val tag: String,
        /**
         * `security=none`: no TLS at all. This and the one below are last and
         * defaulted, so positional construction keeps compiling and a link that
         * says nothing about them reads as it always did.
         */
        val plain: Boolean = false,
        /** `allowInsecure=1` on ordinary TLS. Never set with Reality keys: there is no certificate to waive. */
        val insecure: Boolean = false,
        /**
         * The link's `alpn`, on every line over ordinary TLS but HTTP/2 (empty
         * for anything else): ProofKit's WebTunnel links say `h2,http/1.1`, a
         * browser's offer, because `http/1.1` alone is the fingerprint of such a
         * line. What each core writes of it is its own rule ([IosCore]). Last
         * and defaulted, as the two above.
         */
        val alpn: List<String> = emptyList(),
        /**
         * Xray's VLESS Encryption as the link writes it, case kept
         * (`mlkem768x25519plus.…`, the server's public keys in it), or null for
         * a line without it. A value the core cannot read is kept too, so that
         * the line is refused and never dialled without it. Last and defaulted,
         * as the ones above.
         */
        val encryption: String? = null,
        override val unsupported: String? = null,
        /** The HTTP header of a TCP line, or null. This and the ones below are last and defaulted. */
        val disguise: HttpDisguise? = null,
        /** Reality's `spx`, an absolute path, or null. */
        val spiderX: String? = null,
        /** Reality's `pqv`, the server's ML-DSA-65 key, or null. */
        val mldsa65Verify: String? = null,
        /** `pcs` of an ordinary TLS line ([TlsSpec.pin]). */
        val pin: String? = null,
        /** `vcn` of an ordinary TLS line ([TlsSpec.verifyName]). */
        val verifyName: String? = null,
        /** The mask that cuts the line's first bytes ([Fragment]), or null. */
        val fragment: String? = null,
    ) : OutboundSpec

    data class Hysteria2(
        val password: String,
        override val host: String,
        override val port: Int,
        val sni: String,
        /** Salamander's password, or Gecko's ([gecko]); null for a line without either. */
        val obfsPassword: String?,
        val insecure: Boolean,
        override val tag: String,
        /**
         * Operator-published certificate fingerprint, present when the server runs a
         * self-signed certificate. Last and defaulted so existing positional
         * construction keeps compiling.
         */
        val certPinSha256: String? = null,
        /**
         * The obfuscation is Gecko: Salamander, and under it the packets of the
         * handshake cut into pieces of random sizes. A server of one does not
         * understand a client of the other. False without an [obfsPassword].
         * Last and defaulted, as the one above.
         */
        val gecko: Boolean = false,
        /** The server's ports to hop through, or null for the one port. Last and defaulted. */
        val hop: PortHop? = null,
        override val unsupported: String? = null,
        /** The relay the line goes through, or null for one that goes straight to the server. Last and defaulted. */
        val relay: Relay? = null,
        /** Datagrams of noise before the line's own, or null. Last and defaulted. */
        val noise: UdpNoise? = null,
        /** `vcn` ([TlsSpec.verifyName]). Last and defaulted. */
        val verifyName: String? = null,
    ) : OutboundSpec {
        companion object {
            /**
             * What a client of Hysteria's own sends Gecko's pieces in when it is
             * told no sizes, and a link has no place for them. Whatever sizes a
             * server was given, it reads these: they are the sender's business.
             */
            const val GECKO_SIZES = "512-1200"
        }
    }

    data class Trojan(
        val password: String,
        override val host: String,
        override val port: Int,
        val tls: TlsSpec,
        val transport: TransportSpec,
        override val tag: String,
        override val unsupported: String? = null,
        /** The HTTP header of a TCP line, or null. Last and defaulted. */
        val disguise: HttpDisguise? = null,
        /** As [Vless.fragment]. */
        val fragment: String? = null,
    ) : OutboundSpec

    /** SIP002 Shadowsocks: an AEAD or 2022 [method] (see [Shadowsocks.METHODS]), no plugin. */
    data class Shadowsocks(
        val method: String,
        val password: String,
        override val host: String,
        override val port: Int,
        override val tag: String,
        /** As [Vless.fragment]. */
        val fragment: String? = null,
        override val unsupported: String? = null,
    ) : OutboundSpec {
        companion object {
            /**
             * What sing-box 1.13 speaks and providers still hand out; the
             * stream ciphers are gone. aes-192-gcm is kept so that a line of it
             * is shown and told why it is not dialled.
             */
            val METHODS = setOf(
                "aes-128-gcm", "aes-192-gcm", "aes-256-gcm",
                "chacha20-ietf-poly1305", "xchacha20-ietf-poly1305",
                "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm", "2022-blake3-chacha20-poly1305",
            )
        }
    }

    /** v2rayN's VMess share link (base64 JSON); [tls] null means plain. */
    data class Vmess(
        val uuid: String,
        override val host: String,
        override val port: Int,
        val alterId: Int,
        val security: String,
        val tls: TlsSpec?,
        val transport: TransportSpec,
        override val tag: String,
        override val unsupported: String? = null,
        /** The HTTP header of a TCP line, or null. Last and defaulted. */
        val disguise: HttpDisguise? = null,
        /** As [Vless.fragment]. */
        val fragment: String? = null,
    ) : OutboundSpec

    /**
     * A plain SOCKS5 proxy; [login] null when it asks for none. Nothing on the
     * way to it is encrypted by the app, the login included, so it is connected
     * when the user picks it and never chosen for them ([TransportSelector]).
     */
    data class Socks(
        val login: SocksLogin?,
        override val host: String,
        override val port: Int,
        override val tag: String,
        /** As [Vless.fragment]. */
        val fragment: String? = null,
        override val unsupported: String? = null,
    ) : OutboundSpec
}

/**
 * The relay of a Hysteria 2 line, as the core's `relay` mask takes it: at each
 * dial the core asks [service] for a relay, with [room] as what lets it in. The
 * room is as secret as the line's password.
 */
data class Relay(
    val service: String,
    val room: String,
    /**
     * Who is asked for the names on the way to the relay, as addresses, all at
     * once, past any tunnel; empty for the system's resolver. A platform sets
     * them before a build ([org.olcbox.app.net.core.CoreLines.relayResolvers]):
     * no link says them.
     */
    val resolvers: List<String> = emptyList(),
) {
    companion object {
        /** The services this version knows. */
        private val SERVICES = setOf("dion")
        private const val ROOM_LENGTH = 512

        /**
         * [service] by its name in any case and [room] as it is written, or null
         * for a service the app does not know, and for a room that is empty,
         * longer than 512 characters or holds a space or a control character.
         */
        fun of(service: String, room: String): Relay? {
            val name = service.lowercase()
            val carried = name in SERVICES && room.isNotEmpty() &&
                room.count { !it.isLowSurrogate() } <= ROOM_LENGTH &&
                room.none { it.isWhitespace() || it.isISOControl() }
            return Relay(name, room).takeIf { carried }
        }
    }
}

/** A Hysteria 2 server's ports to hop through, as the core's `udphop` mask takes them. */
data class PortHop(
    /** Ports and ranges of them, `443,8443-8445`. */
    val ports: String,
    /** Seconds, or a range of them (`10-30`), none under 5; null for the core's own 30. */
    val interval: String? = null,
) {
    /** The first of [ports]. */
    val first: Int get() = ports.takeWhile { it.isDigit() }.toInt()

    companion object {
        /**
         * [ports] as a list such as `443,8443-8445`, with [interval] as whoever
         * wrote the server spelt it (`30`, `10-30`, `1m30s`). Null when the list
         * is none the core takes: a port outside 1 to 65535, a range backwards,
         * more than 65535 of them.
         */
        fun of(ports: String, interval: String = ""): PortHop? {
            var count = 0
            val written = ports.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { item ->
                val ends = item.split('-').map { it.trim().toIntOrNull() ?: return null }
                if (ends.size > 2 || ends.any { it !in 1..65535 } || ends.first() > ends.last()) return null
                count += ends.last() - ends.first() + 1
                if (count > 65535) return null
                ends.joinToString("-")
            }
            if (written.isEmpty()) return null
            return PortHop(written.joinToString(","), seconds(interval))
        }

        /** The interval as the core reads it, or null: none given, none read, or one under 5 seconds. */
        private fun seconds(text: String): String? {
            // A stranger's text: the pattern below recurses once for each of its parts.
            if (text.length > INTERVAL_TEXT) return null
            val bounds = text.trim().split('-').map { duration(it.trim()) ?: return null }
            if (bounds.size > 2 || bounds.any { it < 5 }) return null
            return bounds.sorted().distinct().joinToString("-")
        }

        /** `30`, or a duration as sing-box writes one (`30s`, `1m30s`), in whole seconds. */
        private fun duration(text: String): Int? {
            text.toIntOrNull()?.let { return it }
            if (!DURATION.matches(text)) return null
            return DURATION_PART.findAll(text).sumOf { part ->
                val (number, unit) = part.destructured
                // Bounded before it is multiplied, so that the sum cannot wrap round.
                val count = number.toIntOrNull() ?: return null
                count.toLong() * if (unit == "h") 3600 else if (unit == "m") 60 else 1
            }.takeIf { it <= Int.MAX_VALUE }?.toInt()
        }

        private const val INTERVAL_TEXT = 32
        private val DURATION = Regex("([0-9]+[hms])+")
        private val DURATION_PART = Regex("([0-9]+)([hms])")
    }
}
