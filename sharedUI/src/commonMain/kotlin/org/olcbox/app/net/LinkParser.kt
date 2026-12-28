package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

object LinkParser {
    /** The schemes [parse] reads; the importer takes a line only when it starts with one. */
    val SCHEMES = listOf("vless://", "hysteria2://", "hy2://", "trojan://", "ss://", "vmess://", "socks://", "socks5://")

    fun supports(line: String): Boolean = SCHEMES.any { line.trim().startsWith(it) }

    fun parse(line: String): OutboundSpec? {
        val t = line.trim()
        return when {
            t.startsWith("vless://") -> parseVless(t)
            t.startsWith("hysteria2://") -> parseHy2(t, "hysteria2://")
            t.startsWith("hy2://") -> parseHy2(t, "hy2://")
            t.startsWith("trojan://") -> parseTrojan(t)
            t.startsWith("ss://") -> parseShadowsocks(t)
            t.startsWith("vmess://") -> parseVmess(t)
            t.startsWith("socks5://") -> parseSocks(t, "socks5://")
            t.startsWith("socks://") -> parseSocks(t, "socks://")
            else -> null
        }
    }

    private data class Parts(
        val userinfo: String,
        val host: String,
        val port: Int,
        val query: Map<String, String>,
        val tag: String,
        /** Hysteria 2's list of ports as the authority writes it, null for one port. */
        val portList: String? = null,
    )

    private fun splitLink(s: String, scheme: String, hysteria: Boolean = false): Parts? {
        val body = s.removePrefix(scheme)
        val hashIdx = body.indexOf('#')
        val tag = if (hashIdx >= 0) urlDecode(body.substring(hashIdx + 1)) else ""
        val beforeHash = if (hashIdx >= 0) body.substring(0, hashIdx) else body
        val qIdx = beforeHash.indexOf('?')
        val authority = if (qIdx >= 0) beforeHash.substring(0, qIdx) else beforeHash
        val query = if (qIdx >= 0) parseQuery(beforeHash.substring(qIdx + 1)) else emptyMap()
        val atIdx = authority.lastIndexOf('@')
        if (atIdx < 0) return null
        val userinfo = authority.substring(0, atIdx)
        val (host, written) = cutHostPort(authority.substring(atIdx + 1), hysteria) ?: return null
        val portText = if (hysteria) firstPort(written) else written
        val port = portText.toIntOrNull() ?: return null
        if (host.isBlank()) return null
        return Parts(userinfo, host, port, query, tag, written.takeIf { hysteria && portText != written })
    }

    /**
     * host:port as a link writes it, cut into the host and the port's text; null
     * where there is no port. One `/` after it is the path a link writer puts
     * before `?`, and no part of the address. Hysteria 2's own scheme lets the
     * port be left out, for 443, or be a list to hop through.
     */
    private fun cutHostPort(authority: String, hysteria: Boolean): Pair<String, String>? {
        val text = authority.removeSuffix("/")
        val colon = text.lastIndexOf(':')
        // The colons inside an IPv6 address's brackets are not the port's.
        if (hysteria && colon <= text.lastIndexOf(']')) {
            val bare = '/' !in text && (']' !in text || text.endsWith(']'))
            return if (bare) text to "443" else null
        }
        if (colon < 0) return null
        return text.substring(0, colon) to text.substring(colon + 1)
    }

    /** The first port of a list such as `443,20000-50000`; text that is no such list comes back as it is. */
    private fun firstPort(ports: String): String {
        val items = ports.split(',').map { it.split('-') }
        val list = items.all { item -> item.size <= 2 && item.all { it.toIntOrNull() in 1..65535 } }
        return if (list) items[0][0] else ports
    }

    private fun parseVless(s: String): OutboundSpec.Vless? {
        val p = splitLink(s, "vless://") ?: return null
        val type = transportName(p.query["type"].orEmpty()).ifEmpty { "tcp" }
        val transport = when (type) {
            "xhttp" -> TransportSpec.Xhttp(
                path = p.query["path"] ?: "/",
                host = p.query["host"] ?: p.query["sni"].orEmpty(),
                mode = p.query["mode"] ?: "auto",
            )
            "grpc" -> TransportSpec.Grpc(
                p.query["serviceName"] ?: p.query["servicename"].orEmpty()
            )
            "ws", "httpupgrade", "http", "h2" -> streamTransport(type, p.query)!!
            // Anything else is kept readable and stored, so the row does not
            // vanish, and is refused at connect (`unsupported`).
            else -> TransportSpec.Tcp
        }
        val publicKey = p.query["pbk"].orEmpty()
        // What a link says about its TLS matters only where there is ordinary TLS
        // to say it about: with Reality keys there is no certificate to waive and
        // no way to do without the handshake. `alpn` is read for WebSocket and
        // HTTP upgrade alone, where ProofKit's WebTunnel links carry a browser's
        // offer (`h2,http/1.1`); each core writes only what keeps those
        // handshakes HTTP/1.1 (OutboundSpec.Vless.alpn).
        val ordinaryTls = tlsOf(p.query, fallbackSni = "")
        val upgrade = transport is TransportSpec.Ws || transport is TransportSpec.HttpUpgrade
        // VLESS Encryption is known by its own scheme, and its keys by their
        // case; any other word means a line without it, as it always has.
        val encryption = p.query["encryption"]?.takeIf { it.startsWith("mlkem768x25519plus.") }
        // Vision runs on raw TCP, and an encrypted line carries it on the other
        // stream transports too; HTTP/2 has no place for it.
        val flows = transport is TransportSpec.Tcp || (encryption != null && transport !is TransportSpec.Http)
        return OutboundSpec.Vless(
            uuid = p.userinfo,
            host = p.host,
            port = p.port,
            sni = p.query["sni"].orEmpty(),
            publicKey = publicKey,
            shortId = p.query["sid"].orEmpty(),
            fingerprint = p.query["fp"] ?: "chrome",
            flow = if (flows) p.query["flow"]?.takeIf { it.isNotBlank() } else null,
            transport = transport,
            tag = p.tag.ifBlank { p.host },
            plain = publicKey.isBlank() && p.query["security"]?.trim()?.lowercase() == "none",
            insecure = publicKey.isBlank() && ordinaryTls.insecure,
            alpn = if (publicKey.isBlank() && upgrade) ordinaryTls.alpn else emptyList(),
            encryption = encryption,
            unsupported = unknownTransport(type) ?: OutboundSpec.UNCARRIED_MASK.takeIf { masksOf(p.query, hysteria = false) == null },
        )
    }

    /** A transport's name as this app writes it: Xray and sing-box each take a second name for three of them. */
    private fun transportName(written: String): String = when (val name = written.trim().lowercase()) {
        "websocket" -> "ws"
        "splithttp" -> "xhttp"
        "gun" -> "grpc"
        else -> name
    }

    private val VLESS_TYPES = setOf("tcp", "raw", "xhttp", "grpc", "ws", "httpupgrade", "http", "h2")

    private fun unknownTransport(type: String): String? {
        if (type in VLESS_TYPES) return null
        val named = if (type.length <= 16 && type.all { it.isLetterOrDigit() || it == '-' }) " (type=$type)" else ""
        return "the link asks for a transport the app does not have$named"
    }

    /**
     * The masks of the link's `fm=`, the `finalmask` of Xray as JSON, read as
     * a config's are; none for text that is no JSON object, and null when the
     * server asks for one the app does not carry.
     */
    private fun masksOf(query: Map<String, String>, hysteria: Boolean): ServerConfigs.Masks? {
        val finalmask = query["fm"]?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject
        return ServerConfigs.masksOf(finalmask ?: JsonObject(emptyMap()), hysteria)
    }

    private fun parseHy2(s: String, scheme: String): OutboundSpec.Hysteria2? {
        val p = splitLink(s, scheme, hysteria = true) ?: return null
        val masks = masksOf(p.query, hysteria = true)
        val linkObfs = p.query["obfs-password"]?.takeIf { it.isNotBlank() }
        val obfsPassword = linkObfs ?: masks?.obfs?.takeIf { it.isNotEmpty() }
        // `relay=service:room`, the link's own word before fm's mask.
        val asked = p.query["relay"]
        val relay = if (asked == null) masks?.relay else Relay.of(asked.substringBefore(':'), asked.substringAfter(':', ""))
        return OutboundSpec.Hysteria2(
            password = percentDecode(p.userinfo),
            host = p.host,
            port = p.port,
            sni = p.query["sni"].orEmpty(),
            obfsPassword = obfsPassword,
            // A pinSHA256 in the link means the operator runs a self-signed cert and
            // expects verification by fingerprint, so system-CA verification would
            // reject that certificate every time; the core's writers turn it into a pin.
            certPinSha256 = p.query["pinSHA256"]?.takeIf { it.isNotBlank() },
            insecure = p.query["insecure"] == "1" || p.query["insecure"] == "true",
            tag = p.tag.ifBlank { p.host },
            // The link's own word, and fm's sizes where it speaks of the same password.
            gecko = obfsPassword != null &&
                (linkObfs != null && p.query["obfs"]?.trim().equals("gecko", ignoreCase = true) ||
                    masks?.gecko == true && obfsPassword == masks.obfs),
            // A relay line goes to one port: the relay is asked to reach no other.
            hop = if (relay != null) {
                null
            } else {
                masks?.hop ?: p.query["mport"]?.let { PortHop.of(it) } ?: p.portList?.let { PortHop.of(it) }
            },
            unsupported = when {
                masks == null -> OutboundSpec.UNCARRIED_MASK
                asked != null && relay == null -> OutboundSpec.UNCARRIED_RELAY
                else -> null
            },
            relay = relay,
        )
    }

    /**
     * `trojan://password@host:port?security=tls&sni=…&type=ws&path=…&host=…#tag`, as
     * Xray and v2rayN share it. Trojan is TLS by definition, so a link without
     * `security` still gets it; an unknown transport is refused rather than
     * guessed, since a row that cannot work is worse than no row.
     */
    private fun parseTrojan(s: String): OutboundSpec.Trojan? {
        val p = splitLink(s, "trojan://") ?: return null
        if (p.userinfo.isBlank()) return null
        // Reality on Trojan is not what sing-box's Trojan speaks: refused, not dialled as TLS.
        if (p.query["security"]?.lowercase() == "reality") return null
        val transport = streamTransport(transportName(p.query["type"].orEmpty()), p.query) ?: return null
        return OutboundSpec.Trojan(
            password = percentDecode(p.userinfo),
            host = p.host,
            port = p.port,
            tls = tlsOf(p.query, fallbackSni = p.host),
            transport = transport,
            tag = p.tag.ifBlank { p.host },
            unsupported = OutboundSpec.UNCARRIED_MASK.takeIf { masksOf(p.query, hysteria = false) == null },
        )
    }

    /**
     * SIP002: `ss://userinfo@host:port[/][?plugin=…]#tag`, userinfo base64url of
     * `method:password` or, for the 2022 methods, `method:password` percent-encoded;
     * and the legacy form, `ss://base64(method:password@host:port)#tag`. A plugin
     * (obfs, v2ray-plugin) is refused: sing-box would have to run it, and it does not.
     */
    private fun parseShadowsocks(s: String): OutboundSpec.Shadowsocks? {
        val body = s.removePrefix("ss://")
        val hashIdx = body.indexOf('#')
        val tag = if (hashIdx >= 0) urlDecode(body.substring(hashIdx + 1)) else ""
        var main = if (hashIdx >= 0) body.substring(0, hashIdx) else body
        val qIdx = main.indexOf('?')
        if (qIdx >= 0) {
            if (!parseQuery(main.substring(qIdx + 1))["plugin"].isNullOrBlank()) return null
            main = main.substring(0, qIdx)
        }
        main = main.trimEnd('/')
        val (credentials, hostPort) = if ('@' in main) {
            val at = main.lastIndexOf('@')
            val userinfo = percentDecode(main.substring(0, at))
            (if (':' in userinfo) userinfo else decodeBase64(userinfo) ?: return null) to main.substring(at + 1)
        } else {
            val decoded = decodeBase64(main) ?: return null
            val at = decoded.lastIndexOf('@').takeIf { it > 0 } ?: return null
            decoded.substring(0, at) to decoded.substring(at + 1)
        }
        val method = credentials.substringBefore(':').trim().lowercase()
        val password = credentials.substringAfter(':', "")
        if (method !in OutboundSpec.Shadowsocks.METHODS || password.isEmpty()) return null
        val colon = hostPort.lastIndexOf(':')
        if (colon <= 0) return null
        val host = hostPort.substring(0, colon).removePrefix("[").removeSuffix("]")
        val port = hostPort.substring(colon + 1).toIntOrNull() ?: return null
        if (host.isBlank()) return null
        return OutboundSpec.Shadowsocks(method, password, host, port, tag.ifBlank { host })
    }

    /**
     * `vmess://base64(json)` in v2rayN's shape: `add`, `port`, `id`, `aid`, `scy`,
     * `net`, `host`, `path`, `tls`, `sni`, `alpn`, `fp`, `ps`. Numbers arrive as
     * strings or numbers, depending on who wrote the link. `tcp` with an HTTP
     * header disguise and the transports sing-box has no counterpart for (kcp,
     * quic) are refused.
     */
    private fun parseVmess(s: String): OutboundSpec.Vmess? {
        val json = decodeBase64(s.removePrefix("vmess://").trim())?.trim() ?: return null
        val obj = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return null
        fun str(key: String): String = (obj[key] as? JsonPrimitive)?.content?.trim().orEmpty()
        val host = str("add")
        val port = str("port").toIntOrNull() ?: return null
        val uuid = str("id")
        if (host.isBlank() || uuid.isBlank()) return null
        val net = transportName(str("net")).ifEmpty { "tcp" }
        if (net == "tcp" && str("type").lowercase().let { it.isNotEmpty() && it != "none" }) return null
        val query = mapOf("path" to str("path"), "host" to str("host"), "serviceName" to str("path"))
        val transport = when (net) {
            "grpc" -> TransportSpec.Grpc(str("path"))
            else -> streamTransport(net, query) ?: return null
        }
        val tls = if (str("tls").lowercase() == "tls") {
            tlsOf(
                mapOf("sni" to str("sni").ifEmpty { str("host") }, "alpn" to str("alpn"), "fp" to str("fp")),
                fallbackSni = host
            )
        } else {
            null
        }
        return OutboundSpec.Vmess(
            uuid = uuid,
            host = host,
            port = port,
            alterId = str("aid").toIntOrNull() ?: 0,
            security = str("scy").ifEmpty { "auto" },
            tls = tls,
            transport = transport,
            tag = str("ps").ifBlank { host },
        )
    }

    /**
     * `socks5://user:password@host:port#tag`, with the login percent-encoded or
     * left out, and `socks://base64(user:password)@host:port#tag` as v2rayN and
     * v2rayNG share it (an empty pair, `:`, is no login), or the whole of
     * `user:password@host:port` in base64. Half a login is refused, and so is a
     * link that asks for TLS or a transport: this proxy is reached over TCP as it is.
     */
    private fun parseSocks(s: String, scheme: String): OutboundSpec.Socks? {
        val body = s.removePrefix(scheme)
        val tag = if ('#' in body) urlDecode(body.substringAfter('#')) else ""
        var main = body.substringBefore('#')
        if ('?' in main) {
            val query = parseQuery(main.substringAfter('?'))
            if (query["security"].orEmpty().lowercase() !in setOf("", "none")) return null
            if (query["type"].orEmpty().lowercase() !in setOf("", "tcp", "raw")) return null
            main = main.substringBefore('?')
        }
        // In base64 the login is as it is; in the open it is percent-encoded.
        var encoded = '@' !in main && ':' !in main
        if (encoded) main = decodeBase64(main) ?: return null
        var pair = if ('@' in main) main.substringBeforeLast('@') else ""
        val hostPort = main.substringAfterLast('@').trimEnd('/')
        if (!encoded && pair.isNotEmpty() && ':' !in pair) {
            encoded = true
            pair = decodeBase64(percentDecode(pair)) ?: return null
        }
        val login = if (pair.isEmpty() || pair == ":") {
            null
        } else {
            val halves = listOf(pair.substringBefore(':'), pair.substringAfter(':', "")).map { if (encoded) it else percentDecode(it) }
            if (halves.any { it.isEmpty() }) return null
            SocksLogin(halves[0], halves[1])
        }
        val colon = hostPort.lastIndexOf(':')
        if (colon <= 0) return null
        val host = hostPort.substring(0, colon).removePrefix("[").removeSuffix("]")
        val port = hostPort.substring(colon + 1).toIntOrNull() ?: return null
        if (host.isBlank()) return null
        return OutboundSpec.Socks(login, host, port, tag.ifBlank { host })
    }

    /** tcp, ws, httpupgrade and http, the transports a link can ask for by `type`; null for any other. */
    private fun streamTransport(type: String, query: Map<String, String>): TransportSpec? = when (type) {
        "tcp", "raw", "" -> TransportSpec.Tcp
        "ws" -> TransportSpec.Ws(path = query["path"].orEmpty().ifEmpty { "/" }, host = query["host"].orEmpty())
        "httpupgrade" -> TransportSpec.HttpUpgrade(path = query["path"].orEmpty().ifEmpty { "/" }, host = query["host"].orEmpty())
        "grpc" -> TransportSpec.Grpc(query["serviceName"] ?: query["servicename"].orEmpty())
        // sing-box panels write `http`, older links `h2`; several hosts are comma-separated.
        // It used to fall through to plain TCP, which a server on this transport answers
        // with its HTTP/2 preface: the tunnel "came up" and carried nothing.
        "http", "h2" -> TransportSpec.Http(
            path = query["path"].orEmpty().ifEmpty { "/" },
            hosts = query["host"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() },
        )
        else -> null
    }

    private fun tlsOf(query: Map<String, String>, fallbackSni: String): TlsSpec = TlsSpec(
        sni = query["sni"].orEmpty().ifEmpty { query["peer"].orEmpty() }.ifEmpty { fallbackSni },
        insecure = query["allowInsecure"] == "1" || query["allowInsecure"] == "true" ||
            query["insecure"] == "1" || query["insecure"] == "true",
        fingerprint = query["fp"]?.trim()?.takeIf { it.isNotEmpty() },
        alpn = query["alpn"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() },
    )

    /** Standard or URL-safe base64, padding optional, as links carry it; null for anything else. */
    @OptIn(ExperimentalEncodingApi::class)
    private fun decodeBase64(text: String): String? {
        val compact = text.trim().replace("\n", "").replace("\r", "").replace(" ", "")
        if (compact.isEmpty()) return null
        val urlSafe = compact.replace('-', '+').replace('_', '/')
        return runCatching {
            Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(urlSafe).decodeToString()
        }.getOrNull()
    }

    private fun parseQuery(q: String): Map<String, String> =
        q.split('&').mapNotNull {
            val eq = it.indexOf('=')
            if (eq < 0) {
                null
            } else {
                urlDecode(it.substring(0, eq)) to urlDecode(it.substring(eq + 1))
            }
        }.toMap()

    /**
     * Percent-decoding that survives anything outside ASCII.
     *
     * `%XX` is a *byte*, and a character above U+007F is several of them. Turning
     * each escape straight into a Char with that code point is Latin-1 decoding,
     * which is why a subscription named `🇷🇺 EKB · Hy2 → 🌐` — on the wire
     * `%F0%9F%87%B7%F0%9F%87%BA%20EKB%20%C2%B7…` — arrived on screen as
     * `ð‡· EKB Â· Hy2 â' ð`. Consecutive escapes are
     * gathered and decoded as UTF-8 together; a run that is not valid UTF-8
     * yields replacement characters rather than throwing, because a mangled name
     * must not cost the user the whole subscription.
     */
    private fun urlDecode(s: String): String {
        val out = StringBuilder()
        val pending = mutableListOf<Byte>()

        fun flushPending() {
            if (pending.isEmpty()) return
            out.append(pending.toByteArray().decodeToString())
            pending.clear()
        }

        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '%' && i + 2 < s.length -> {
                    val hex = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (hex != null) {
                        pending.add(hex.toByte()); i += 3
                    } else {
                        flushPending(); out.append(c); i++
                    }
                }
                c == '+' -> { flushPending(); out.append(' '); i++ }
                else -> { flushPending(); out.append(c); i++ }
            }
        }
        flushPending()
        return out.toString()
    }
}
