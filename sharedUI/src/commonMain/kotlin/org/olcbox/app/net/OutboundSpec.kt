package org.olcbox.app.net

import kotlinx.serialization.Serializable

@Serializable
enum class LocationKind { Olcrtc, Vless, Hysteria2, Trojan, Shadowsocks, Vmess, Socks, Tuic, AnyTls, WireGuard, Masque }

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

    /**
     * Whether the line reaches its server over UDP by its protocol: what a
     * network that drops UDP silences, and what a firewall has to let out. An
     * XHTTP line over HTTP/3 is not counted.
     */
    val overUdp: Boolean get() = false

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
        override val overUdp: Boolean get() = true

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

    /** TUIC version 5: QUIC with TLS, and a UUID with a password. */
    data class Tuic(
        val uuid: String,
        val password: String,
        override val host: String,
        override val port: Int,
        /** No fingerprint: there is no uTLS hello on QUIC. An empty [TlsSpec.alpn] is the core's `h3`. */
        val tls: TlsSpec,
        override val tag: String,
        /** `bbr`, `cubic` or `newreno`; null leaves the core's own, `bbr`. */
        val congestion: String? = null,
        /** `native` or `quic`; null leaves the core's own, `native`. */
        val udpRelayMode: String? = null,
        val zeroRtt: Boolean = false,
        override val unsupported: String? = null,
    ) : OutboundSpec {
        override val overUdp: Boolean get() = true
    }

    /** AnyTLS: over TCP with TLS, or with Reality when [reality] is set. */
    data class AnyTls(
        val password: String,
        override val host: String,
        override val port: Int,
        val tls: TlsSpec,
        override val tag: String,
        /** The keys of a Reality line, whose certificate settings in [tls] are not read. */
        val reality: RealityKeys? = null,
        override val unsupported: String? = null,
    ) : OutboundSpec

    /**
     * WireGuard with one peer, and AmneziaWG when [amnezia] changes anything.
     * [host] and [port] are the peer's endpoint.
     */
    data class WireGuard(
        /** The device's private key. */
        val secretKey: String,
        /** The peer's public key; empty where a link names none. */
        val publicKey: String,
        override val host: String,
        override val port: Int,
        override val tag: String,
        val preSharedKey: String? = null,
        /** The device's addresses inside the tunnel, at most one of each family; empty leaves the core's own. */
        val address: List<String> = emptyList(),
        /** Resolvers to ask through the tunnel, addresses only. */
        val dns: List<String> = emptyList(),
        /** 1280..1420, or null for the core's 1420. */
        val mtu: Int? = null,
        /** Seconds between keepalives, picked anew each time where there is a choice; null for none. */
        val keepAlive: IntRange? = null,
        /** Three bytes some servers ask to see in each packet, or empty. */
        val reserved: List<Int> = emptyList(),
        /** Prefixes the peer takes; empty is everything. */
        val allowedIps: List<String> = emptyList(),
        val amnezia: Amnezia? = null,
        override val unsupported: String? = null,
    ) : OutboundSpec {
        override val overUdp: Boolean get() = true

        /**
         * What makes two lines one server: the keys, the endpoint and what
         * changes the bytes on the wire; null for one that cannot be dialled.
         * The tunnel's address, resolvers, MTU, keepalive and ranges are the
         * client's own, and a panel may write them differently in two forms.
         */
        fun sameServerAs(): Any? = if (unsupported != null) {
            null
        } else {
            listOf(secretKey, publicKey, preSharedKey, host.lowercase(), port, reserved, amnezia?.onTheWire())
        }

        /** Whether the server speaks AmneziaWG, which a plain WireGuard client cannot. */
        val obfuscated: Boolean get() = amnezia?.changesAnything == true

        companion object {
            const val MIN_MTU = 1280
            const val MAX_MTU = 1420
        }
    }

    /** MASQUE: CONNECT-IP over HTTP/3, or over HTTP/2 where the ALPN asks for it ([overTcp]). */
    data class Masque(
        override val host: String,
        override val port: Int,
        val tls: TlsSpec,
        override val tag: String,
        /** The request's path; empty leaves the core's own. */
        val path: String = "",
        /** The request's `Host`; empty leaves the server's name. */
        val authority: String = "",
        val user: String = "",
        val pass: String = "",
        val headers: Map<String, String> = emptyMap(),
        override val unsupported: String? = null,
    ) : OutboundSpec {
        /** The core's rule: HTTP/2, over TCP, where the ALPN names `h2` and not `h3`. */
        val overTcp: Boolean get() = "h2" in tls.alpn && "h3" !in tls.alpn

        override val overUdp: Boolean get() = !overTcp
    }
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

/** What a Reality line says of its server. */
data class RealityKeys(
    val publicKey: String,
    val shortId: String = "",
    /** As [OutboundSpec.Vless.spiderX]. */
    val spiderX: String? = null,
    /** As [OutboundSpec.Vless.mldsa65Verify]. */
    val mldsa65Verify: String? = null,
)

/**
 * AmneziaWG's parameters, as a `.conf` of its own names them: junk packets
 * (`Jc`, `Jmin`, `Jmax`), padding of the handshake and data packets
 * (`S1`..`S4`), the message types (`H1`..`H4`, a number or a `from-to` range),
 * the packets sent before a handshake (`I1`..`I5`), and what its third version
 * added: a key that covers the messages' heads, bytes added inside and behind
 * them, no cookie replies, and WireGuard's own times as ranges to pick from.
 * The server holds the same values, so what is read is written as it was.
 */
data class Amnezia(
    val jc: Int? = null,
    val jmin: Int? = null,
    val jmax: Int? = null,
    val s1: Int? = null,
    val s2: Int? = null,
    val s3: Int? = null,
    val s4: Int? = null,
    val h1: String? = null,
    val h2: String? = null,
    val h3: String? = null,
    val h4: String? = null,
    val i1: String? = null,
    val i2: String? = null,
    val i3: String? = null,
    val i4: String? = null,
    val i5: String? = null,
    /** 32 bytes in base64. */
    val headerProtectionKey: String? = null,
    val contentPaddingAddition: String? = null,
    val rekeyAfterTime: String? = null,
    val rekeyTimeout: String? = null,
    val rejectAfterTime: String? = null,
    val keepaliveTimeout: String? = null,
    val maxHandshakeAttempts: String? = null,
    val randomTrailers: Boolean = false,
    val disableCookies: Boolean = false,
) {
    /** The numbers, by name, in the order a `.conf` writes them. */
    val numbers: List<Pair<String, Int?>>
        get() = listOf("jc" to jc, "jmin" to jmin, "jmax" to jmax, "s1" to s1, "s2" to s2, "s3" to s3, "s4" to s4)

    val types: List<Pair<String, String?>> get() = listOf("h1" to h1, "h2" to h2, "h3" to h3, "h4" to h4)

    val packets: List<Pair<String, String?>> get() = listOf("i1" to i1, "i2" to i2, "i3" to i3, "i4" to i4, "i5" to i5)

    /** The third version's texts, by the names the core has for them. */
    val later: List<Pair<String, String?>>
        get() = listOf(
            "headerProtectionKey" to headerProtectionKey, "contentPaddingAddition" to contentPaddingAddition,
            "rekeyAfterTime" to rekeyAfterTime, "rekeyTimeout" to rekeyTimeout, "rejectAfterTime" to rejectAfterTime,
            "keepaliveTimeout" to keepaliveTimeout, "maxHandshakeAttempts" to maxHandshakeAttempts,
        )

    val switches: List<Pair<String, Boolean>>
        get() = listOf("randomTrailers" to randomTrailers, "disableCookies" to disableCookies)

    /**
     * Whether a tunnel with these differs from plain WireGuard: junk packets,
     * padding, a message type other than WireGuard's own, a packet before the
     * handshake, or anything of the third version. `Jmin` and `Jmax` without a
     * `Jc` change nothing.
     */
    val changesAnything: Boolean
        get() = (jc ?: 0) > 0 || listOf(s1, s2, s3, s4).any { (it ?: 0) > 0 } ||
            types.withIndex().any { (index, type) -> type.second != null && type.second != "${index + 1}" } ||
            packets.any { !it.second.isNullOrBlank() } || later.any { it.second != null } || switches.any { it.second }

    /** The values without the ones that say what is so anyway, so that two ways of writing one server compare equal. */
    fun onTheWire(): Amnezia {
        fun size(value: Int?): Int? = value?.takeIf { it > 0 }
        val junk = size(jc) != null
        return copy(
            jc = size(jc),
            jmin = size(jmin).takeIf { junk },
            jmax = size(jmax).takeIf { junk },
            s1 = size(s1), s2 = size(s2), s3 = size(s3), s4 = size(s4),
            h1 = h1?.takeIf { it != "1" },
            h2 = h2?.takeIf { it != "2" },
            h3 = h3?.takeIf { it != "3" },
            h4 = h4?.takeIf { it != "4" },
        )
    }

    /**
     * What [of] found: the parameters, or null where none changes anything, and
     * why one could not be read.
     */
    data class Reading(val amnezia: Amnezia?, val broken: String?)

    companion object {
        /** The names [of] asks for: a `.conf`'s in lower case, which are a link's too. */
        val NAMES = listOf(
            "jc", "jmin", "jmax", "s1", "s2", "s3", "s4", "h1", "h2", "h3", "h4", "i1", "i2", "i3", "i4", "i5",
            "headerprotectionkey", "contentpaddingaddition", "rekeyaftertime", "rekeytimeout", "rejectaftertime",
            "keepalivetimeout", "maxhandshakeattempts", "randomtrailers", "disablecookies",
        )

        /** Longer than this, one packet's description is not read. */
        private const val MAX_PACKET_TEXT = 16 * 1024
        private val TYPE = Regex("([0-9]{1,10})(?:-([0-9]{1,10}))?")

        /** The head's key is used with the padding before each message, which has to be this long. */
        private const val PROTECTED_PADDING = 12
        private val ON = setOf("1", "true", "on", "yes")
        private val OFF = setOf("0", "false", "off", "no")

        /**
         * The parameters [value] answers for, by the names in [NAMES]; an empty
         * answer is none. A number that is no number, a message type that is no
         * 32-bit number or range of them, a packet with a control character or
         * past [MAX_PACKET_TEXT], and a key that is none or has no padding to
         * go with are said in [Reading.broken]: a client that left one out
         * would not be understood.
         */
        fun of(value: (String) -> String?): Reading {
            var broken: String? = null
            fun unread(why: String): Nothing? {
                broken = broken ?: why
                return null
            }
            fun text(name: String): String? = value(name)?.trim()?.takeIf { it.isNotEmpty() }
            fun notNumber(name: String) = unread("the link's AmneziaWG value $name is not a number")
            fun number(name: String): Int? = text(name)?.let { written ->
                written.toIntOrNull()?.takeIf { it >= 0 } ?: notNumber(name)
            }
            fun type(name: String): String? = text(name)?.let { written ->
                val ends = TYPE.matchEntire(written)?.groupValues?.drop(1)?.filter { it.isNotEmpty() }
                    ?.map { it.toUIntOrNull() ?: return@let notNumber(name) }
                if (ends == null || ends.first() > ends.last()) return@let notNumber(name)
                if (ends.first() == ends.last()) "${ends.first()}" else "${ends.first()}-${ends.last()}"
            }
            fun packet(name: String): String? = text(name)?.let { written ->
                written.takeIf { it.length <= MAX_PACKET_TEXT && it.none { c -> c.isISOControl() } }
                    ?: unread("the link's AmneziaWG signature packet is too long or not text")
            }
            // WireGuard's own is said by nothing at all, by a zero, or in a word.
            fun range(name: String): String? = text(name)?.takeIf { it != "(off)" }?.let { type(name) }?.takeIf { it != "0" }
            fun switch(name: String): Boolean {
                val said = text(name)?.lowercase() ?: return false
                if (said !in ON && said !in OFF) unread("the link's AmneziaWG value $name is not on or off")
                return said in ON
            }
            fun key(name: String): String? = text(name)?.let { written ->
                wireGuardKey(written.replace(' ', '+')) ?: unread("the link's AmneziaWG header protection key is not one")
            }?.takeIf { it != NO_KEY }
            val read = Amnezia(
                number("jc"), number("jmin"), number("jmax"),
                number("s1"), number("s2"), number("s3"), number("s4"),
                type("h1"), type("h2"), type("h3"), type("h4"),
                packet("i1"), packet("i2"), packet("i3"), packet("i4"), packet("i5"),
                key("headerprotectionkey"), range("contentpaddingaddition"), range("rekeyaftertime"), range("rekeytimeout"),
                range("rejectaftertime"), range("keepalivetimeout"), range("maxhandshakeattempts"),
                switch("randomtrailers"), switch("disablecookies"),
            )
            if (read.headerProtectionKey != null && listOf(read.s1, read.s2, read.s3, read.s4).any { (it ?: 0) < PROTECTED_PADDING }) {
                unread("the link's AmneziaWG header protection needs s1, s2, s3 and s4 of 12 or more")
            }
            return Reading(read.takeIf { it.changesAnything }, broken)
        }
    }
}
