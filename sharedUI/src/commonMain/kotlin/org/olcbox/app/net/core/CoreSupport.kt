package org.olcbox.app.net.core

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.net.Fragment
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.TlsSpec
import org.olcbox.app.net.TransportSpec
import org.olcbox.app.net.XhttpExtra

/** What more than one kind of line reads or writes the same way. */
internal object CoreSupport {
    /** The names [helloName] answers as they are; a link's other spellings are read as the nearest of them. */
    private val HELLO_NAMES = setOf("chrome", "firefox", "edge", "safari", "360", "qq", "ios", "android", "random", "randomized")

    /**
     * The sentence for the caller's log when [waiverNote] says the line is
     * written with `allowInsecure`. It names nothing of the link, no address.
     */
    const val WAIVER_NOTE =
        "the link waives certificate checks (allowInsecure): the server's certificate is not verified, so anyone on the path can pose as that server"

    /**
     * [WAIVER_NOTE] when the config written for [spec] carries `allowInsecure`
     * on ordinary TLS (VLESS, Trojan, VMess, TUIC, AnyTLS, MASQUE), or null: a link that waives
     * nothing, one that also pins or names the certificate, a Reality line (the key means nothing there and is not
     * written), a link with no TLS, and Hysteria2 (the core warns itself).
     * Any caller may ask it about every line.
     */
    fun waiverNote(spec: OutboundSpec): String? {
        // Beside a pin or a name to check the certificate by, nothing is waived.
        fun TlsSpec.waives() = insecure && pin == null && verifyName == null
        val waives = when (spec) {
            is OutboundSpec.Vless ->
                spec.insecure && spec.pin == null && spec.verifyName == null && !spec.plain && spec.publicKey.isBlank()
            is OutboundSpec.Trojan -> spec.tls.waives()
            is OutboundSpec.Vmess -> spec.tls?.waives() == true
            is OutboundSpec.Tuic -> spec.tls.waives()
            is OutboundSpec.AnyTls -> spec.reality == null && spec.tls.waives()
            is OutboundSpec.Masque -> spec.tls.waives()
            else -> false
        }
        return if (waives) WAIVER_NOTE else null
    }

    /** Whether nothing checks the certificate of [spec]'s server: [waiverNote]'s lines, and Hysteria2's of the same kind. */
    fun checksNothing(spec: OutboundSpec): Boolean = waiverNote(spec) != null ||
        spec is OutboundSpec.Hysteria2 && spec.insecure && spec.certPinSha256.isNullOrBlank() && spec.verifyName == null

    /**
     * The fragment [spec]'s config is written with, or null: a line that has
     * none, and one the core refuses it on, which is then dialled without it.
     * The core cuts no TLS hello where there is no TLS, and nothing of an
     * XHTTP line that runs over QUIC or downloads by a second connection.
     */
    fun fragmentFor(spec: OutboundSpec): String? = when (spec) {
        is OutboundSpec.Vless -> {
            val plain = spec.plain && spec.publicKey.isBlank()
            spec.fragment?.takeUnless { plain && Fragment.cutsTlsHello(it) || splitsXhttp(spec) }
        }
        is OutboundSpec.Trojan -> spec.fragment
        is OutboundSpec.Vmess -> spec.fragment?.takeUnless { spec.tls == null && Fragment.cutsTlsHello(it) }
        is OutboundSpec.Shadowsocks -> spec.fragment?.takeUnless { Fragment.cutsTlsHello(it) }
        is OutboundSpec.Socks -> spec.fragment?.takeUnless { Fragment.cutsTlsHello(it) }
        is OutboundSpec.Hysteria2, is OutboundSpec.Tuic, is OutboundSpec.AnyTls, is OutboundSpec.WireGuard,
        is OutboundSpec.Masque -> null
    }

    private fun splitsXhttp(spec: OutboundSpec.Vless): Boolean {
        val xhttp = spec.transport as? TransportSpec.Xhttp ?: return false
        val overQuic = spec.publicKey.isBlank() && !spec.plain && spec.alpn == listOf("h3")
        return overQuic || XhttpExtra.downloadServer(xhttp.extra) != null
    }

    /** Why a link with a VLESS encryption the core cannot read is refused. It names nothing of the value. */
    const val BROKEN_ENCRYPTION =
        "the link's VLESS encryption is malformed: a mode, a padding or a server key in it is not one the core reads"

    private val VISION_FLOWS = setOf("xtls-rprx-vision", "xtls-rprx-vision-udp443")

    /**
     * A link's `fp` as the core is given it: one of the uTLS names in
     * [HELLO_NAMES], with the chrome variants (`chrome_psk`, `chrome_pq`, …)
     * read as chrome, the only names of theirs the core lacks. Links carry Xray's names too
     * (`hellochrome_133`, `hellofirefox_148`, `randomizednoalpn`, `unsafe`, or
     * `Chrome`): each is read as the nearest name here, and a name with none,
     * or no `fp` at all, as chrome.
     */
    fun helloName(fp: String?): String {
        val name = fp?.trim()?.lowercase().orEmpty()
        return when {
            name.isEmpty() -> "chrome"
            name in HELLO_NAMES -> name
            name.startsWith("chrome") || name.startsWith("hellochrome") -> "chrome"
            name.startsWith("hellofirefox") -> "firefox"
            name.startsWith("hellosafari") -> "safari"
            name.startsWith("helloios") -> "ios"
            name.startsWith("helloedge") -> "edge"
            name.startsWith("hello360") -> "360"
            name.startsWith("helloqq") -> "qq"
            name.startsWith("helloandroid") -> "android"
            name.startsWith("randomized") -> "randomized"
            else -> "chrome"
        }
    }

    /**
     * The names [helloName] answers that xray-rust has no REALITY hello for:
     * android and 360 offer no X25519 key share, and the core refuses them
     * under `realitySettings`.
     */
    private val NO_REALITY_HELLO = setOf("android", "360")

    /** A link's `fp` as `realitySettings` takes it: [helloName], with the Chrome hello where the core has none. */
    fun realityHello(fp: String?): String = helloName(fp).let { if (it in NO_REALITY_HELLO) "chrome" else it }

    /**
     * A certificate pin as the core reads `pinnedPeerCertSha256`: compact
     * lower-case hex, colons dropped (OpenSSL's spelling is the usual one in
     * links). Null unless it is 32 bytes of hex.
     */
    fun pin(raw: String): String? {
        val hex = raw.trim().replace(":", "").lowercase()
        return hex.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    /**
     * The pins of [raw], a comma separated list of them, as the core reads
     * `pinnedPeerCertSha256`, or null when one of them is no SHA-256 in hex.
     */
    fun pins(raw: String): String? {
        if (raw.length > MAX_CHECKED) return null
        val each = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        return each.map { pin(it) ?: return null }.takeIf { it.isNotEmpty() }?.joinToString(",")
    }

    /** Why the core would refuse what a link says of the server's certificate, or null. */
    fun certificateRefusal(pin: String?, verifyName: String?): String? = when {
        pin != null && pins(pin) == null -> BROKEN_PIN
        verifyName != null && verifyName.length > MAX_CHECKED -> "the certificate's names are longer than the app reads"
        verifyName != null && verifyName.split(',').any { it.trim().lowercase() == FROM_MITM } -> NEEDS_MITM
        else -> null
    }

    const val BROKEN_PIN = "the certificate pin is not a SHA-256 in hex"

    /** Xray's name for a value taken from its MITM inbound, which the core refuses. */
    const val FROM_MITM = "frommitm"
    const val NEEDS_MITM = "the link asks for fromMitm, which only Xray's MITM inbound gives"

    private const val MAX_CHECKED = 2048

    const val BROKEN_MLDSA = "the link's post-quantum server key (pqv) is not one the core reads"

    const val DISGUISE_WITH_VISION =
        "the link asks for Vision with an HTTP header disguise (headerType=http), and Vision cannot run inside one"

    /** Reality's `pqv`: an ML-DSA-65 public key, 1952 bytes in unpadded URL-safe base64. */
    @OptIn(ExperimentalEncodingApi::class)
    fun mldsaRefusal(key: String?): String? {
        if (key == null) return null
        val codec = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        val bytes = if (key.length == 2603) runCatching { codec.decode(key) }.getOrNull() else null
        return if (bytes != null && bytes.size == 1952 && codec.encode(bytes) == key) null else BROKEN_MLDSA
    }

    /** Why the core would refuse a VLESS link's [flow], or null: it knows Vision and no other. */
    fun flowRefusal(flow: String?): String? =
        if (flow != null && flow.trim().lowercase() !in VISION_FLOWS) "the core knows no flow but Vision" else null

    /**
     * Why the core would refuse a VLESS link's [encryption], or null: a line
     * without one, or a value its reader takes. The rules are that reader's
     * (`xray-vless-encryption`, `Encryption::from_str` and `Padding::parse`):
     * `mlkem768x25519plus.<mode>.<round trip>[.<padding>…].<key>[.<key>…]`.
     */
    fun encryptionRefusal(encryption: String?): String? =
        if (encryption == null || readsEncryption(encryption)) null else BROKEN_ENCRYPTION

    private fun readsEncryption(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size < 4 || parts[0] != "mlkem768x25519plus") return false
        if (parts[1] !in setOf("native", "xorpub", "random") || parts[2] !in setOf("1rtt", "0rtt")) return false
        val rest = parts.drop(3)
        // The keys begin at the first part too long to be a padding.
        val keys = rest.indexOfFirst { it.length >= 20 }
        return keys >= 0 && rest.size - keys <= 8 && readsPadding(rest.take(keys)) && rest.drop(keys).all(::isServerKey)
    }

    /**
     * `probability-from-to`, at most 32 of them: lengths and gaps in turn, the
     * first a length that is always sent and is at least 35.
     */
    private fun readsPadding(parts: List<String>): Boolean {
        if (parts.size > 32) return false
        var lengths = 0L
        var gaps = 0L
        for ((index, part) in parts.withIndex()) {
            val fields = part.split('-')
            if (fields.size != 3 || fields.any { field -> field.any { it !in '0'..'9' } }) return false
            val (chance, one, other) = fields.map { it.toUIntOrNull()?.toLong() ?: return false }
            val most = maxOf(one, other)
            if (chance > 100 || (index == 0 && (chance != 100L || minOf(one, other) < 35))) return false
            if (index % 2 == 0) {
                lengths += most
            } else {
                if (most > 1000) return false
                gaps += most
            }
        }
        return lengths <= 65553 && gaps <= 5000
    }

    /**
     * A server's public key as a link carries it, unpadded URL-safe base64:
     * X25519 (32 bytes) or ML-KEM-768 (1184).
     */
    @OptIn(ExperimentalEncodingApi::class)
    private fun isServerKey(text: String): Boolean {
        if (text.length != 43 && text.length != 1579) return false
        val codec = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
        val key = try {
            codec.decode(text)
        } catch (_: IllegalArgumentException) {
            return false
        }
        // Written back, so that spare bits set in the last character are refused, as the core refuses them.
        if (codec.encode(key) != text) return false
        return if (key.size == 32) !isSmallOrder(key) else isMlKemKey(key)
    }

    /** Whether an X25519 key is a point of small order, which no handshake can use; its top bit does not count. */
    private fun isSmallOrder(key: ByteArray): Boolean {
        val point = key.copyOf()
        point[31] = (point[31].toInt() and 0x7f).toByte()
        return point.toHexString() in SMALL_ORDER
    }

    private val SMALL_ORDER = setOf(
        "00".repeat(32),
        "01" + "00".repeat(31),
        "e0eb7a7c3b41b8ae1656e3faf19fc46ada098deb9c32b1fd866205165f49b800",
        "5f9c95bca3508c24b1d0b1559c83ef5b04445cc4581c8e86d8224eddd09f1157",
        "ec" + "ff".repeat(30) + "7f",
        "ed" + "ff".repeat(30) + "7f",
        "ee" + "ff".repeat(30) + "7f",
    )

    /** Whether each 12-bit coefficient of an ML-KEM-768 key, the first 1152 of its bytes, is under the modulus. */
    private fun isMlKemKey(key: ByteArray): Boolean = (0 until 1152 step 3).all { at ->
        val (low, middle, high) = List(3) { key[at + it].toInt() and 0xff }
        (low or (middle and 0x0f shl 8)) < 3329 && (middle shr 4 or (high shl 4)) < 3329
    }

    /**
     * A VLESS [spec] written with [address] for its server ([CoreLine.pinHost]):
     * the name stays the TLS server name and the Host of the transport where
     * the link left them to be the server's own.
     */
    fun pinVless(spec: OutboundSpec.Vless, address: String): OutboundSpec.Vless {
        val name = spec.host
        return spec.copy(
            host = address,
            sni = spec.sni.ifBlank { name },
            transport = when (val t = spec.transport) {
                is TransportSpec.Ws -> t.copy(host = t.host.ifBlank { name })
                is TransportSpec.HttpUpgrade -> t.copy(host = t.host.ifBlank { name })
                is TransportSpec.Xhttp -> t.copy(host = t.host.ifBlank { name })
                is TransportSpec.Http -> t.copy(hosts = t.hosts.ifEmpty { listOf(name) })
                else -> t
            },
        )
    }
}

/**
 * Ordinary TLS as a link asks for it: its pins as the core reads them, and
 * `allowInsecure` only where no pin and no name check the certificate instead,
 * the core ignoring it beside either. A pin the kind has not refused is read.
 */
internal fun JsonObjectBuilder.putLinkTls(
    serverName: String,
    fingerprint: String?,
    alpn: List<String>,
    pin: String?,
    verifyName: String?,
    insecure: Boolean,
) {
    putTls(
        serverName = serverName,
        fingerprint = fingerprint,
        alpn = alpn,
        pin = pin?.let { requireNotNull(CoreSupport.pins(it)) },
        verifyName = verifyName,
        insecure = insecure && pin == null && verifyName == null,
    )
}

/** `finalmask` with the one TCP mask, last under `streamSettings`; nothing without a [fragment]. */
internal fun JsonObjectBuilder.putFragment(fragment: String?) {
    if (fragment == null) return
    putJsonObject("finalmask") {
        putJsonArray("tcp") {
            addJsonObject {
                put("type", "fragment")
                put("settings", Json.parseToJsonElement(fragment))
            }
        }
    }
}

/** A VLESS outbound's `protocol` and `settings`: one server, one user. */
internal fun JsonObjectBuilder.putVless(spec: OutboundSpec.Vless) {
    put("protocol", "vless")
    putJsonObject("settings") {
        putJsonArray("vnext") {
            addJsonObject {
                put("address", spec.host); put("port", spec.port)
                putJsonArray("users") {
                    addJsonObject {
                        put("id", spec.uuid); put("encryption", spec.encryption ?: "none")
                        // Vision as the -udp443 variant: the server is sent
                        // plain Vision either way, and this lets QUIC to
                        // port 443 through, which plain Vision refuses and
                        // sing-box's Vision carries over XUDP.
                        if (spec.flow != null) put("flow", "xtls-rprx-vision-udp443")
                    }
                }
            }
        }
    }
}
