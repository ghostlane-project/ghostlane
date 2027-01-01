package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.net.core.CoreSupport
import org.olcbox.app.net.core.addUdpHop
import org.olcbox.app.net.core.lines.Vmess
import org.olcbox.app.net.core.lines.addNoise
import org.olcbox.app.net.core.putFragment
import org.olcbox.app.net.core.putRawHeader

/**
 * A location in the forms a router takes. OpenWrt's Podkop reads a share link (its
 * "URL" mode) or a sing-box outbound (its "outbound" mode); Keenetic's XKeen runs Xray
 * and reads an Xray outbound. Each outbound is one object tagged [TAG], printed to be
 * pasted into a file — the router's own config decides what goes through it.
 *
 * olcRTC has no router form: a room needs the engine, which no router runs.
 * TUIC, AnyTLS, WireGuard, AmneziaWG and MASQUE have none either: such a server
 * is exported as its link alone.
 */
object RouterExport {
    const val TAG = "proxy"

    private const val NO_ROUTER_FORM = "a server of this kind is exported as its link alone"

    private val pretty = Json { prettyPrint = true }

    private fun print(element: JsonElement): String = pretty.encodeToString(JsonElement.serializer(), element)

    /**
     * A sing-box outbound, exactly what the app's own sing-box would dial; null for
     * XHTTP, which sing-box does not speak (Podkop cannot carry it either — XKeen can),
     * for VLESS encryption, which is Xray's, and for what sing-box has no field for
     * ([singBoxKeeps]).
     */
    fun singBoxOutbound(spec: OutboundSpec): String? =
        if (spec.unsupported != null || needsRelay(spec) || linkOnly(spec) || !singBoxKeeps(spec)) null
        else print(singBox(spec))

    /**
     * Whether sing-box dials [spec] as its link asks. It has no header disguise and no
     * gRPC authority of its own, checks a certificate neither by its SHA-256 nor by
     * other names than the `sni`, and does not ask a Reality server for its `pqv`:
     * such a line would not connect, or would connect to a server nobody checked.
     */
    private fun singBoxKeeps(spec: OutboundSpec): Boolean {
        val transport = transportOf(spec)
        val tls = tlsOf(spec)
        return transport !is TransportSpec.Xhttp &&
            (spec as? OutboundSpec.Vless)?.encryption == null &&
            disguiseOf(spec) == null &&
            tls?.pin == null && tls?.verifyName == null && (spec as? OutboundSpec.Hysteria2)?.verifyName == null &&
            (spec as? OutboundSpec.Vless)?.mldsa65Verify == null &&
            (transport !is TransportSpec.Grpc || transport.authority.isBlank() || transport.authority == tls?.sni)
    }

    /**
     * An Xray outbound for the same server; null for the HTTP transport, which
     * Xray dropped in favour of XHTTP and a router's Xray would refuse, and for a
     * Hysteria2 server whose certificate nothing vouches for: every Xray that speaks
     * Hysteria2 refuses to start without the check, and takes a pin in its place.
     * Null too for a link no Xray runs: a pin, a name or a `pqv` it does not read, and
     * Vision inside a header disguise.
     */
    fun xrayOutbound(spec: OutboundSpec): String? = when {
        spec.unsupported != null || needsRelay(spec) || linkOnly(spec) -> null
        transportOf(spec) is TransportSpec.Http -> null
        spec is OutboundSpec.Hysteria2 && CoreSupport.checksNothing(spec) -> null
        tlsOf(spec)?.let { CoreSupport.certificateRefusal(it.pin, it.verifyName) } != null -> null
        spec is OutboundSpec.Vless && CoreSupport.mldsaRefusal(spec.mldsa65Verify) != null -> null
        spec is OutboundSpec.Vless && spec.disguise != null && !spec.flow.isNullOrBlank() -> null
        else -> print(xray(spec))
    }

    /**
     * A line that goes through a relay, or asks for one the app does not know:
     * no other program knows the mask, and one that reads such a link without it
     * would go past the relay.
     */
    internal fun needsRelay(spec: OutboundSpec): Boolean =
        spec is OutboundSpec.Hysteria2 && (spec.relay != null || spec.unsupported == OutboundSpec.UNCARRIED_RELAY)

    private fun linkOnly(spec: OutboundSpec): Boolean =
        spec is OutboundSpec.Tuic || spec is OutboundSpec.AnyTls || spec is OutboundSpec.WireGuard ||
            spec is OutboundSpec.Masque

    /** The ordinary TLS a line runs over, or null for Reality, for none, and for what brings its own. */
    private fun tlsOf(spec: OutboundSpec): TlsSpec? = when (spec) {
        is OutboundSpec.Vless -> if (spec.plain || spec.publicKey.isNotBlank()) null else TlsSpec(
            spec.sni, insecure = spec.insecure, fingerprint = spec.fingerprint, alpn = spec.alpn,
            pin = spec.pin, verifyName = spec.verifyName,
        )
        is OutboundSpec.Trojan -> spec.tls
        is OutboundSpec.Vmess -> spec.tls
        is OutboundSpec.Hysteria2, is OutboundSpec.Shadowsocks, is OutboundSpec.Socks,
        is OutboundSpec.Tuic, is OutboundSpec.AnyTls, is OutboundSpec.WireGuard, is OutboundSpec.Masque -> null
    }

    private fun disguiseOf(spec: OutboundSpec): HttpDisguise? = when (spec) {
        is OutboundSpec.Vless -> spec.disguise
        is OutboundSpec.Trojan -> spec.disguise
        is OutboundSpec.Vmess -> spec.disguise
        is OutboundSpec.Hysteria2, is OutboundSpec.Shadowsocks, is OutboundSpec.Socks,
        is OutboundSpec.Tuic, is OutboundSpec.AnyTls, is OutboundSpec.WireGuard, is OutboundSpec.Masque -> null
    }

    private fun transportOf(spec: OutboundSpec): TransportSpec? = when (spec) {
        is OutboundSpec.Vless -> spec.transport
        is OutboundSpec.Trojan -> spec.transport
        is OutboundSpec.Vmess -> spec.transport
        is OutboundSpec.Hysteria2, is OutboundSpec.Shadowsocks, is OutboundSpec.Socks,
        is OutboundSpec.Tuic, is OutboundSpec.AnyTls, is OutboundSpec.WireGuard, is OutboundSpec.Masque -> null
    }

    /**
     * The oldest Xray that reads [spec]'s outbound, where that is newer than any Xray
     * a router is likely to carry: native Hysteria2 arrived in Xray 26.3, Gecko in
     * 26.6 (one before it takes the config and speaks plain Salamander), the
     * `udphop` mask in 26.9.9. Null when any current Xray does.
     */
    fun xrayMinimumVersion(spec: OutboundSpec): String? = when {
        spec !is OutboundSpec.Hysteria2 -> null
        spec.hop != null -> "26.9.9"
        spec.gecko -> "26.6"
        else -> "26.3"
    }

    /** The same of sing-box: one before 1.14 knows no Gecko, one before 1.11 no `server_ports`. */
    fun singBoxMinimumVersion(spec: OutboundSpec): String? = when {
        spec !is OutboundSpec.Hysteria2 -> null
        spec.gecko -> "1.14"
        spec.hop != null -> "1.11"
        else -> null
    }

    internal fun xray(spec: OutboundSpec): JsonObject = buildJsonObject {
        put("tag", TAG)
        when (spec) {
            is OutboundSpec.Vless -> {
                put("protocol", "vless")
                putJsonObject("settings") {
                    putJsonArray("vnext") {
                        addJsonObject {
                            put("address", spec.host); put("port", spec.port)
                            putJsonArray("users") {
                                addJsonObject {
                                    put("id", spec.uuid); put("encryption", spec.encryption ?: "none")
                                    // Vision is a TCP thing, and XHTTP with it fails at runtime,
                                    // unless the line is encrypted.
                                    val flows = spec.transport == TransportSpec.Tcp || spec.encryption != null
                                    if (!spec.flow.isNullOrBlank() && flows) put("flow", spec.flow)
                                }
                            }
                        }
                    }
                }
                putJsonObject("streamSettings") {
                    putTransport(spec.transport, spec.disguise)
                    if (spec.publicKey.isNotBlank()) {
                        put("security", "reality")
                        putJsonObject("realitySettings") {
                            put("serverName", spec.sni)
                            put("fingerprint", spec.fingerprint)
                            put("publicKey", spec.publicKey)
                            put("shortId", spec.shortId)
                            spec.spiderX?.let { put("spiderX", it) }
                            spec.mldsa65Verify?.let { put("mldsa65Verify", it) }
                        }
                    } else {
                        tlsOf(spec)?.let { putTls(it) } ?: put("security", "none")
                    }
                    putFragment(CoreSupport.fragmentFor(spec))
                }
            }
            is OutboundSpec.Trojan -> {
                put("protocol", "trojan")
                putJsonObject("settings") {
                    putJsonArray("servers") {
                        addJsonObject { put("address", spec.host); put("port", spec.port); put("password", spec.password) }
                    }
                }
                putJsonObject("streamSettings") {
                    putTransport(spec.transport, spec.disguise)
                    putTls(spec.tls)
                    putFragment(CoreSupport.fragmentFor(spec))
                }
            }
            is OutboundSpec.Shadowsocks -> {
                put("protocol", "shadowsocks")
                putJsonObject("settings") {
                    putJsonArray("servers") {
                        addJsonObject {
                            put("address", spec.host); put("port", spec.port)
                            put("method", spec.method); put("password", spec.password)
                        }
                    }
                }
                CoreSupport.fragmentFor(spec)?.let { putJsonObject("streamSettings") { putFragment(it) } }
            }
            is OutboundSpec.Socks -> {
                put("protocol", "socks")
                putJsonObject("settings") {
                    putJsonArray("servers") {
                        addJsonObject {
                            put("address", spec.host); put("port", spec.port)
                            spec.login?.let { login ->
                                putJsonArray("users") {
                                    addJsonObject { put("user", login.username); put("pass", login.password) }
                                }
                            }
                        }
                    }
                }
                CoreSupport.fragmentFor(spec)?.let { putJsonObject("streamSettings") { putFragment(it) } }
            }
            is OutboundSpec.Vmess -> {
                put("protocol", "vmess")
                putJsonObject("settings") {
                    putJsonArray("vnext") {
                        addJsonObject {
                            put("address", spec.host); put("port", spec.port)
                            putJsonArray("users") {
                                addJsonObject { put("id", spec.uuid); put("alterId", spec.alterId); put("security", Vmess.cipher(spec)) }
                            }
                        }
                    }
                }
                putJsonObject("streamSettings") {
                    putTransport(spec.transport, spec.disguise)
                    spec.tls?.let { putTls(it) } ?: put("security", "none")
                    putFragment(CoreSupport.fragmentFor(spec))
                }
            }
            // Xray's native Hysteria2: the credential is hysteriaSettings.auth, Salamander
            // lives under finalmask.udp (Gecko is the same mask with sizes), and the pin is
            // one lowercase-hex string — the same shape ProofKit's own Xray client profile uses.
            is OutboundSpec.Hysteria2 -> {
                put("protocol", "hysteria")
                putJsonObject("settings") { put("version", 2); put("address", spec.host); put("port", spec.port) }
                putJsonObject("streamSettings") {
                    put("network", "hysteria")
                    put("security", "tls")
                    putJsonObject("hysteriaSettings") { put("version", 2); put("auth", spec.password) }
                    putJsonObject("tlsSettings") {
                        put("serverName", spec.sni)
                        putJsonArray("alpn") { add("h3") }
                        spec.certPinSha256?.takeIf { it.isNotBlank() }?.let { put("pinnedPeerCertSha256", it.lowercase()) }
                        spec.verifyName?.let { put("verifyPeerCertByName", it) }
                    }
                    val password = spec.obfsPassword?.takeIf { it.isNotBlank() }
                    val noise = spec.noise
                    if (password != null || spec.hop != null || noise != null) {
                        putJsonObject("finalmask") {
                            putJsonArray("udp") {
                                if (noise?.beforeSalamander == true) addNoise(noise)
                                if (password != null) {
                                    addJsonObject {
                                        put("type", "salamander")
                                        putJsonObject("settings") {
                                            put("password", password)
                                            if (spec.gecko) put("packetSize", OutboundSpec.Hysteria2.GECKO_SIZES)
                                        }
                                    }
                                }
                                if (noise != null && !noise.beforeSalamander) addNoise(noise)
                                spec.hop?.let { addUdpHop(it) }
                            }
                        }
                    }
                }
            }
            is OutboundSpec.Tuic, is OutboundSpec.AnyTls, is OutboundSpec.WireGuard, is OutboundSpec.Masque ->
                error(NO_ROUTER_FORM)
        }
    }

    private fun JsonObjectBuilder.putTransport(transport: TransportSpec, disguise: HttpDisguise?) {
        when (transport) {
            TransportSpec.Tcp -> {
                put("network", "tcp")
                if (disguise != null) putRawHeader(disguise, block = "tcpSettings")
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
                    put("path", transport.path.ifBlank { "/" })
                    if (transport.host.isNotBlank()) put("host", transport.host)
                }
            }
            is TransportSpec.HttpUpgrade -> {
                put("network", "httpupgrade")
                putJsonObject("httpupgradeSettings") {
                    put("path", transport.path.ifBlank { "/" })
                    if (transport.host.isNotBlank()) put("host", transport.host)
                }
            }
            is TransportSpec.Xhttp -> {
                put("network", "xhttp")
                putJsonObject("xhttpSettings") {
                    put("path", transport.path)
                    if (transport.host.isNotBlank()) put("host", transport.host)
                    put("mode", transport.mode)
                    transport.extra?.let { put("extra", Json.parseToJsonElement(it)) }
                }
            }
            is TransportSpec.Http -> error("Xray has no HTTP transport: xrayOutbound answers null for it")
        }
    }

    private fun JsonObjectBuilder.putTls(tls: TlsSpec) {
        put("security", "tls")
        putJsonObject("tlsSettings") {
            put("serverName", tls.sni)
            tls.fingerprint?.takeIf { it.isNotBlank() }?.let { put("fingerprint", it) }
            if (tls.alpn.isNotEmpty()) putJsonArray("alpn") { tls.alpn.forEach { add(it) } }
            // As the app dials it: beside a pin or a name to check by, nothing is waived.
            if (tls.insecure && tls.pin == null && tls.verifyName == null) put("allowInsecure", true)
            tls.pin?.let { put("pinnedPeerCertSha256", requireNotNull(CoreSupport.pins(it))) }
            tls.verifyName?.let { put("verifyPeerCertByName", it) }
        }
    }

    // The sing-box outbound, built here so the router export reads nothing of the
    // app's own sing-box config builder. The shapes are the ones that builder wrote
    // for the same specs (RouterExportNoSingBoxTest compares them).
    private fun singBox(spec: OutboundSpec): JsonObject {
        val built = buildJsonArray { addOutbound(spec) }.single().jsonObject
        return JsonObject(built + ("tag" to JsonPrimitive(TAG)))
    }

    private val BROWSER_ALPN = listOf("h2", "http/1.1")

    private fun singBoxFlow(flow: String?): String? {
        val written = flow?.trim().orEmpty()
        return when (written.lowercase()) {
            "" -> null
            "xtls-rprx-vision", "xtls-rprx-vision-udp443" -> "xtls-rprx-vision"
            else -> written
        }
    }

    private fun singBoxFingerprint(fp: String?): String {
        val name = fp?.trim()?.lowercase().orEmpty()
        return when {
            name.isEmpty() -> "chrome"
            name in SINGBOX_FINGERPRINTS -> name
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

    private val SINGBOX_FINGERPRINTS = setOf(
        "chrome", "firefox", "edge", "safari", "360", "qq", "ios", "android", "random", "randomized",
        "chrome_psk", "chrome_psk_shuffle", "chrome_padding_psk_shuffle", "chrome_pq", "chrome_pq_psk",
    )

    private fun JsonArrayBuilder.addOutbound(spec: OutboundSpec) {
        when (spec) {
            is OutboundSpec.Vless -> addJsonObject {
                put("type", "vless"); put("tag", "out")
                put("server", spec.host); put("server_port", spec.port)
                put("uuid", spec.uuid); put("packet_encoding", "xudp")
                singBoxFlow(spec.flow)?.let { put("flow", it) }
                putSbTransport(spec.transport)
                // `security=none` is VLESS in the clear, and a `tls` block there is
                // a handshake the server answers with a reset.
                if (!spec.plain) putJsonObject("tls") {
                    put("enabled", true); put("server_name", spec.sni)
                    if (spec.insecure && spec.publicKey.isBlank()) put("insecure", true)
                    // sing-box offers `http/1.1` alone on WebSocket and HTTP
                    // upgrade when given no ALPN, the fingerprint ProofKit's
                    // WebTunnel links avoid by asking for a browser's
                    // `h2, http/1.1`. Written for exactly that list, as Xray
                    // and xray-rust keep it; any other stays unwritten, since
                    // sing-box would offer it as given and a server that picks
                    // h2 would end the upgrade. On TCP it goes as the link gives
                    // it, and gRPC brings its own.
                    val upgrade = spec.transport is TransportSpec.Ws || spec.transport is TransportSpec.HttpUpgrade
                    val offered = spec.transport == TransportSpec.Tcp || upgrade && spec.alpn == BROWSER_ALPN
                    if (offered && spec.alpn.isNotEmpty() && spec.publicKey.isBlank()) {
                        putJsonArray("alpn") { spec.alpn.forEach { add(it) } }
                    }
                    putJsonObject("utls") { put("enabled", true); put("fingerprint", singBoxFingerprint(spec.fingerprint)) }
                    // Same rule as XrayConfig: a link without a public key is
                    // VLESS over ordinary TLS, and `TransportKind.Tls` exists to
                    // name exactly that case. A reality block with an empty key
                    // is not a weaker handshake, it is a rejected config.
                    if (spec.publicKey.isNotBlank()) {
                        putJsonObject("reality") {
                            put("enabled", true)
                            put("public_key", spec.publicKey)
                            put("short_id", spec.shortId)
                        }
                    }
                }
                // Deliberately loud rather than best-effort. sing-box has no
                // xhttp transport (see XrayConfig), and emitting one anyway
                // produced a config the core silently refused — on iOS that
                // looked like a tunnel that connected and carried nothing.
                // xhttp belongs to Xray; callers route it there.
                require(spec.transport !is TransportSpec.Xhttp) {
                    "sing-box cannot speak xhttp — build this location with the Xray form"
                }
            }
            is OutboundSpec.Hysteria2 -> addJsonObject {
                put("type", "hysteria2"); put("tag", "out")
                put("server", spec.host)
                val hop = spec.hop
                if (hop == null) {
                    put("server_port", spec.port)
                } else {
                    // sing-box takes ranges alone, `from:to`, and no `server_port` beside them.
                    putJsonArray("server_ports") {
                        hop.ports.split(',').forEach { add(it.substringBefore('-') + ":" + it.substringAfter('-')) }
                    }
                    hop.interval?.let { put("hop_interval", it.substringBefore('-') + "s") }
                }
                put("password", spec.password)
                if (spec.obfsPassword != null) {
                    putJsonObject("obfs") {
                        put("type", if (spec.gecko) "gecko" else "salamander"); put("password", spec.obfsPassword)
                    }
                }
                putJsonObject("tls") {
                    put("enabled", true); put("server_name", spec.sni)
                    // A published pin means the server presents a self-signed
                    // certificate that no CA store can validate. sing-box has no
                    // pinning option, so verifying against the system store would
                    // reject every connection — which is exactly what it did. Skip
                    // verification in that case; the Salamander obfuscation and the
                    // auth password still gate the connection, but note that the
                    // fingerprint the operator published is NOT being checked.
                    put("insecure", spec.insecure || spec.certPinSha256 != null)
                }
            }
            is OutboundSpec.Trojan -> addJsonObject {
                put("type", "trojan"); put("tag", "out")
                put("server", spec.host); put("server_port", spec.port)
                put("password", spec.password)
                putSbTls(spec.tls)
                putSbTransport(spec.transport)
            }
            is OutboundSpec.Shadowsocks -> addJsonObject {
                put("type", "shadowsocks"); put("tag", "out")
                put("server", spec.host); put("server_port", spec.port)
                put("method", spec.method); put("password", spec.password)
            }
            is OutboundSpec.Socks -> addJsonObject {
                put("type", "socks"); put("tag", "out")
                put("server", spec.host); put("server_port", spec.port)
                put("version", "5")
                spec.login?.let { put("username", it.username); put("password", it.password) }
            }
            is OutboundSpec.Vmess -> addJsonObject {
                put("type", "vmess"); put("tag", "out")
                put("server", spec.host); put("server_port", spec.port)
                // No alter_id, which would turn the old handshake on, and a cipher word sing-box knows.
                put("uuid", spec.uuid); put("security", Vmess.cipher(spec))
                spec.tls?.let { putSbTls(it) }
                putSbTransport(spec.transport)
            }
            is OutboundSpec.Tuic, is OutboundSpec.AnyTls, is OutboundSpec.WireGuard, is OutboundSpec.Masque ->
                error(NO_ROUTER_FORM)
        }
    }

    /** Ordinary TLS, as Trojan and VMess links ask for it. */
    private fun JsonObjectBuilder.putSbTls(tls: TlsSpec) {
        putJsonObject("tls") {
            put("enabled", true); put("server_name", tls.sni)
            if (tls.insecure) put("insecure", true)
            if (tls.alpn.isNotEmpty()) putJsonArray("alpn") { tls.alpn.forEach { add(it) } }
            tls.fingerprint?.let { fp ->
                putJsonObject("utls") { put("enabled", true); put("fingerprint", singBoxFingerprint(fp)) }
            }
        }
    }

    /** The stream transport, when it is not plain TCP. xhttp never reaches here (Xray's). */
    private fun JsonObjectBuilder.putSbTransport(transport: TransportSpec) {
        when (transport) {
            TransportSpec.Tcp, is TransportSpec.Xhttp -> Unit
            is TransportSpec.Grpc -> putJsonObject("transport") {
                put("type", "grpc")
                put("service_name", transport.serviceName)
            }
            is TransportSpec.Ws -> putJsonObject("transport") {
                put("type", "ws"); put("path", transport.path)
                if (transport.host.isNotBlank()) putJsonObject("headers") { put("Host", transport.host) }
            }
            is TransportSpec.HttpUpgrade -> putJsonObject("transport") {
                put("type", "httpupgrade"); put("path", transport.path)
                if (transport.host.isNotBlank()) put("host", transport.host)
            }
            is TransportSpec.Http -> putJsonObject("transport") {
                put("type", "http")
                if (transport.hosts.isNotEmpty()) putJsonArray("host") { transport.hosts.forEach { add(it) } }
                put("path", transport.path)
            }
        }
    }
}
