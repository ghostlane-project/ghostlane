package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

object LinkParser {
    /** The longest value of a link that is read into a config, and the deepest an `extra` object goes. */
    private const val MAX_VALUE = 2048
    private const val MAX_EXTRA = 16_384
    private const val MAX_EXTRA_DEPTH = 16
    private val JSON_WORDS = setOf("true", "false", "null")
    private val JSON_NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

    /** Shadowsocks ciphers under their other names. */
    private val SHADOWSOCKS_NAMES = mapOf(
        "chacha20-poly1305" to "chacha20-ietf-poly1305",
        "xchacha20-poly1305" to "xchacha20-ietf-poly1305",
    )

    /** The schemes [parse] reads; the importer takes a line only when it starts with one. */
    val SCHEMES = listOf(
        "vless://", "hysteria2://", "hy2://", "trojan://", "ss://", "vmess://", "socks://", "socks5://",
        "tuic://", "anytls://", "masque://", WgQuick.VPN_SCHEME,
    ) + ProxyLinks.WIREGUARD_SCHEMES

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
            t.startsWith("tuic://") -> ProxyLinks.tuic(t)
            t.startsWith("anytls://") -> ProxyLinks.anyTls(t)
            t.startsWith("masque://") -> ProxyLinks.masque(t)
            // One link is one server: the first of those the key holds.
            t.startsWith(WgQuick.VPN_SCHEME) -> WgQuick.linksOfKey(t)?.firstOrNull()?.let(::parse)
            else -> ProxyLinks.WIREGUARD_SCHEMES.firstOrNull { t.startsWith(it) }?.let { scheme ->
                // A link that is a file in base64 is read as the file.
                WgQuick.linksOfKey(t)?.let { parse(it.first()) } ?: ProxyLinks.wireGuard(t, scheme)
            }
        }
    }

    private data class Parts(
        val userinfo: String,
        val host: String,
        val port: Int,
        val query: Query,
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
        val query = if (qIdx >= 0) parseQuery(beforeHash.substring(qIdx + 1)) else Query(emptyList())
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
        val publicKey = p.query["pbk"].orEmpty()
        val plain = publicKey.isBlank() && p.query["security"]?.trim()?.lowercase() == "none"
        val extra = if (type == "xhttp") xhttpExtra(p.query, plain) else XhttpExtra.Held()
        val transport = when (type) {
            "xhttp" -> TransportSpec.Xhttp(
                path = p.query["path"] ?: "/",
                host = p.query["host"] ?: p.query["sni"].orEmpty(),
                mode = p.query["mode"] ?: "auto",
                extra = extra.json,
            )
            "grpc", "ws", "httpupgrade", "http", "h2" -> streamTransport(type, p.query)!!
            // Anything else is kept readable and stored, so the row does not
            // vanish, and is refused at connect (`unsupported`).
            else -> TransportSpec.Tcp
        }
        // What a link says about its TLS matters only where there is ordinary TLS
        // to say it about: with Reality keys there is no certificate to waive and
        // no way to do without the handshake. HTTP/2 offers `h2` alone and reads
        // no `alpn`; WebSocket and HTTP upgrade keep theirs whatever the
        // security says, as they always have.
        val ordinaryTls = tlsOf(p.query, fallbackSni = "")
        val upgrade = transport is TransportSpec.Ws || transport is TransportSpec.HttpUpgrade
        val certificate = publicKey.isBlank() && !plain
        val reality = publicKey.isNotBlank()
        // XHTTP runs over QUIC where h3 is all the line offers, and a UDP mask is the server's too there.
        val overQuic = type == "xhttp" && certificate && ordinaryTls.alpn == listOf("h3")
        // VLESS Encryption is known by its own scheme, and its keys by their
        // case; any other word means a line without it, as it always has.
        val encryption = p.query["encryption"]?.takeIf { it.startsWith("mlkem768x25519plus.") }
        // Vision runs on raw TCP, and an encrypted line carries it on the other
        // stream transports too; HTTP/2 has no place for it.
        val flows = transport is TransportSpec.Tcp || (encryption != null && transport !is TransportSpec.Http)
        val header = headerOf(p.query, transport)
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
            plain = plain,
            insecure = publicKey.isBlank() && ordinaryTls.insecure,
            alpn = if (publicKey.isBlank() && (upgrade || !plain && transport !is TransportSpec.Http)) {
                ordinaryTls.alpn
            } else {
                emptyList()
            },
            encryption = encryption,
            unsupported = unknownTransport(type)
                ?: OutboundSpec.UNCARRIED_MASK.takeIf { masksOf(p.query, hysteria = false, quic = overQuic) == null }
                ?: extra.refusal
                ?: header.refusal,
            disguise = header.disguise,
            // An empty value is not written, and a path that is not absolute is
            // the client's own to drop: the core refuses the whole config for it.
            spiderX = p.query["spx"]?.takeIf { reality && it.startsWith("/") && it.length <= MAX_VALUE },
            mldsa65Verify = p.query["pqv"]?.takeIf { reality && it.isNotBlank() },
            pin = ordinaryTls.pin.takeIf { certificate },
            verifyName = ordinaryTls.verifyName.takeIf { certificate },
            fragment = fragmentOf(p.query),
        )
    }

    /** What a link's `headerType` asks of a TCP line: the header to send, or why the line is not dialled. */
    private class Header(val disguise: HttpDisguise? = null, val refusal: String? = null)

    private fun headerOf(query: Query, transport: TransportSpec): Header {
        if (transport != TransportSpec.Tcp) return Header()
        return headerOf(query["headerType"].orEmpty(), query["host"].orEmpty(), query["path"].orEmpty())
    }

    private fun headerOf(type: String, host: String, path: String): Header {
        val refused = Header(refusal = OutboundSpec.UNCARRIED_HEADER)
        return when (type.trim().lowercase()) {
            "", "none" -> Header()
            // The core refuses a line break in a head, and a head of any length is no head.
            "http" -> if (listOf(host, path).any { text -> text.length > MAX_VALUE || text.any { it.isISOControl() } }) {
                refused
            } else {
                Header(HttpDisguise(commaList(host), commaList(path)))
            }
            else -> refused
        }
    }

    private fun commaList(text: String): List<String> = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** XHTTP's `extra` as the core takes it. An empty object changes nothing, and is not written. */
    private fun xhttpExtra(query: Query, plain: Boolean): XhttpExtra.Held {
        val written = query["extra"]
        if (written.isNullOrBlank()) return XhttpExtra.Held()
        // Some links percent-encode the object twice.
        val said = objectOf(written) ?: objectOf(percentDecode(written))
            ?: return XhttpExtra.Held(refusal = OutboundSpec.UNREADABLE_EXTRA)
        return XhttpExtra.held(said, mode = query["mode"].orEmpty(), plain = plain)
    }

    /** [text] as a JSON object, or null when it is none, too long or too deep. */
    private fun objectOf(text: String): JsonObject? {
        if (text.length > MAX_EXTRA || depthOf(text) > MAX_EXTRA_DEPTH) return null
        val parsed = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
        return parsed?.takeIf(::isStrictJson)
    }

    /** How many objects and arrays stand inside one another at most, counted before anything recurses over them. */
    private fun depthOf(text: String): Int {
        var depth = 0
        var deepest = 0
        var quoted = false
        var escaped = false
        for (c in text) {
            when {
                escaped -> escaped = false
                quoted && c == '\\' -> escaped = true
                c == '"' -> quoted = !quoted
                quoted -> Unit
                c == '{' || c == '[' -> deepest = maxOf(deepest, ++depth)
                c == '}' || c == ']' -> depth--
            }
        }
        return deepest
    }

    /** The reader takes a bare word as a value; JSON does not, and neither does the core. */
    private fun isStrictJson(element: JsonElement): Boolean = when (element) {
        is JsonObject -> element.values.all(::isStrictJson)
        is JsonArray -> element.all(::isStrictJson)
        is JsonPrimitive -> element.isString || element.content in JSON_WORDS || JSON_NUMBER.matches(element.content)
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
     * The mask that cuts a TCP line's first bytes: the link's own `fragment=`,
     * or else the one its `fm=` asks for.
     */
    private fun fragmentOf(query: Query): String? {
        val own = query["fragment"]
        return if (own != null) Fragment.ofLink(own) else masksOf(query, hysteria = false)?.fragment
    }

    /**
     * The masks of the link's `fm=`, the `finalmask` of Xray as JSON, read as
     * a config's are; none for text that is no JSON object, and null when the
     * server asks for one the app does not carry.
     */
    private fun masksOf(query: Query, hysteria: Boolean, quic: Boolean = hysteria): ServerConfigs.Masks? {
        val finalmask = query["fm"]?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject
        return ServerConfigs.masksOf(finalmask ?: JsonObject(emptyMap()), hysteria, quic)
    }

    /** Why a TCP line of a kind that has no other refusal is not dialled: a mask its server has to know. */
    private fun uncarriedMask(query: Query): String? =
        OutboundSpec.UNCARRIED_MASK.takeIf { masksOf(query, hysteria = false) == null }

    private fun parseHy2(s: String, scheme: String): OutboundSpec.Hysteria2? {
        val p = splitLink(s, scheme, hysteria = true) ?: return null
        val masks = masksOf(p.query, hysteria = true)
        val linkObfs = p.query["obfs-password"]?.takeIf { it.isNotBlank() }
        val obfsPassword = linkObfs ?: masks?.obfs?.takeIf { it.isNotEmpty() }
        // `relay=service:room`, the link's own word before fm's mask.
        val asked = p.query["relay"]
        val relay = if (asked == null) masks?.relay else Relay.of(asked.substringBefore(':'), asked.substringAfter(':', ""))
        val noises = p.query["noises"]
        return OutboundSpec.Hysteria2(
            password = percentDecode(p.userinfo),
            host = p.host,
            port = p.port,
            sni = p.query["sni"].orEmpty().ifEmpty { p.query["peer"].orEmpty() },
            obfsPassword = obfsPassword,
            // A pinSHA256 in the link means the operator runs a self-signed cert and
            // expects verification by fingerprint, so system-CA verification would
            // reject that certificate every time; the core's writers turn it into a pin.
            // Xray's own share links say it as `pcs`, as on every other line.
            certPinSha256 = listOf("pinSHA256", "pcs").firstNotNullOfOrNull { name -> p.query[name]?.takeIf { it.isNotBlank() } },
            verifyName = p.query["vcn"]?.trim()?.takeIf { it.isNotEmpty() },
            insecure = flag(p.query, "insecure", "allowInsecure", "allow_insecure"),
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
            noise = if (noises != null) Noise.ofLink(noises) else masks?.noise,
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
        val header = headerOf(p.query, transport)
        return OutboundSpec.Trojan(
            password = percentDecode(p.userinfo),
            host = p.host,
            port = p.port,
            tls = tlsOf(p.query, fallbackSni = p.host),
            transport = transport,
            tag = p.tag.ifBlank { p.host },
            unsupported = uncarriedMask(p.query) ?: header.refusal,
            disguise = header.disguise,
            fragment = fragmentOf(p.query),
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
        var fragment: String? = null
        var unsupported: String? = null
        if (qIdx >= 0) {
            val query = parseQuery(main.substring(qIdx + 1))
            if (!query["plugin"].isNullOrBlank()) return null
            fragment = fragmentOf(query)
            unsupported = uncarriedMask(query)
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
        val written = credentials.substringBefore(':').trim().lowercase()
        val method = SHADOWSOCKS_NAMES[written] ?: written
        val password = credentials.substringAfter(':', "")
        if (method !in OutboundSpec.Shadowsocks.METHODS || password.isEmpty()) return null
        val colon = hostPort.lastIndexOf(':')
        if (colon <= 0) return null
        val host = hostPort.substring(0, colon).removePrefix("[").removeSuffix("]")
        val port = hostPort.substring(colon + 1).toIntOrNull() ?: return null
        if (host.isBlank()) return null
        return OutboundSpec.Shadowsocks(method, password, host, port, tag.ifBlank { host }, fragment, unsupported)
    }

    /**
     * `vmess://base64(json)` in v2rayN's shape: `add`, `port`, `id`, `aid`, `scy`,
     * `net`, `type`, `host`, `path`, `tls`, `sni`, `alpn`, `fp`, `pcs`, `vcn`,
     * `ps`. Numbers arrive as strings or numbers, depending on who wrote the
     * link. `type` is the header of a `tcp` line and the mode of a gRPC one,
     * whose `host` is the authority. The transports sing-box has no counterpart
     * for (kcp, quic) are refused.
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
        val query = Query(listOf("path" to str("path"), "host" to str("host")))
        val transport = when (net) {
            "grpc" -> TransportSpec.Grpc(str("path"), multi = str("type").lowercase() == "multi", authority = str("host"))
            else -> streamTransport(net, query) ?: return null
        }
        val header = if (transport == TransportSpec.Tcp) headerOf(str("type"), str("host"), str("path")) else Header()
        // A VMess link has no query: what other links say there stands in its JSON.
        val masks = Query(listOf("fragment", "fm").mapNotNull { key -> str(key).takeIf { it.isNotEmpty() }?.let { key to it } })
        return OutboundSpec.Vmess(
            uuid = uuid,
            host = host,
            port = port,
            alterId = str("aid").toIntOrNull() ?: 0,
            security = str("scy").ifEmpty { "auto" },
            tls = if (str("tls").lowercase() == "tls") vmessTls(::str, host) else null,
            transport = transport,
            tag = str("ps").ifBlank { host },
            unsupported = uncarriedMask(masks) ?: header.refusal,
            disguise = header.disguise,
            fragment = fragmentOf(masks),
        )
    }

    private fun vmessTls(str: (String) -> String, host: String): TlsSpec {
        val waived = listOf("allowInsecure", "insecure", "skip-cert-verify").any { str(it).lowercase() in setOf("1", "true") }
        val fields = listOf("alpn", "fp", "pcs", "pinSHA256", "vcn").map { it to str(it) }
        val named = listOf("sni" to str("sni").ifEmpty { str("host") }, "insecure" to if (waived) "1" else "")
        return tlsOf(Query(fields + named), fallbackSni = host)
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
        var fragment: String? = null
        var unsupported: String? = null
        if ('?' in main) {
            val query = parseQuery(main.substringAfter('?'))
            if (query["security"].orEmpty().lowercase() !in setOf("", "none")) return null
            if (query["type"].orEmpty().lowercase() !in setOf("", "tcp", "raw")) return null
            fragment = fragmentOf(query)
            unsupported = uncarriedMask(query)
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
        return OutboundSpec.Socks(login, host, port, tag.ifBlank { host }, fragment, unsupported)
    }

    /** tcp, ws, httpupgrade and http, the transports a link can ask for by `type`; null for any other. */
    private fun streamTransport(type: String, query: Query): TransportSpec? = when (type) {
        "tcp", "raw", "" -> TransportSpec.Tcp
        "ws" -> TransportSpec.Ws(path = query["path"].orEmpty().ifEmpty { "/" }, host = query["host"].orEmpty())
        "httpupgrade" -> TransportSpec.HttpUpgrade(path = query["path"].orEmpty().ifEmpty { "/" }, host = query["host"].orEmpty())
        "grpc" -> TransportSpec.Grpc(
            query["serviceName"].orEmpty(),
            multi = query["mode"]?.trim()?.lowercase() == "multi",
            authority = query["authority"].orEmpty(),
        )
        // sing-box panels write `http`, older links `h2`; several hosts are comma-separated.
        // It used to fall through to plain TCP, which a server on this transport answers
        // with its HTTP/2 preface: the tunnel "came up" and carried nothing.
        "http", "h2" -> TransportSpec.Http(
            path = query["path"].orEmpty().ifEmpty { "/" },
            hosts = query["host"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() },
        )
        else -> null
    }

    /** Whether any of [keys] is set, as `1` or `true`. */
    private fun flag(query: Query, vararg keys: String): Boolean = keys.any { query[it] == "1" || query[it] == "true" }

    private fun tlsOf(query: Query, fallbackSni: String): TlsSpec = TlsSpec(
        sni = query["sni"].orEmpty().ifEmpty { query["peer"].orEmpty() }.ifEmpty { fallbackSni },
        insecure = flag(query, "allowInsecure", "insecure"),
        pin = (query["pcs"]?.takeIf { it.isNotBlank() } ?: query["pinSHA256"])?.trim()?.takeIf { it.isNotEmpty() },
        verifyName = query["vcn"]?.trim()?.takeIf { it.isNotEmpty() },
        fingerprint = query["fp"]?.trim()?.takeIf { it.isNotEmpty() },
        alpn = query["alpn"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() },
    )

    /** Standard or URL-safe base64, padding optional, as links carry it; null for anything else. */
    @OptIn(ExperimentalEncodingApi::class)
    internal fun decodeBase64(text: String): String? {
        val compact = text.trim().replace("\n", "").replace("\r", "").replace(" ", "")
        if (compact.isEmpty()) return null
        val urlSafe = compact.replace('-', '+').replace('_', '/')
        return runCatching {
            Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(urlSafe).decodeToString()
        }.getOrNull()
    }

    /** A link's query by key, in any case, as the core reads them. A key written twice keeps its last value. */
    private class Query(pairs: List<Pair<String, String>>) {
        private val values = pairs.associate { (key, value) -> key.lowercase() to value }

        operator fun get(key: String): String? = values[key.lowercase()]
    }

    private fun parseQuery(q: String): Query = Query(
        q.split('&').mapNotNull {
            val eq = it.indexOf('=')
            if (eq < 0) {
                null
            } else {
                urlDecode(it.substring(0, eq)) to urlDecode(it.substring(eq + 1))
            }
        },
    )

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
    internal fun urlDecode(s: String): String {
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
