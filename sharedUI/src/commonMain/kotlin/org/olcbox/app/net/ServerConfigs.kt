package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * A list that is not links but whole configs of another client: Xray's JSON, one
 * config or an array of them, sing-box's, or Clash's YAML. Each server in it
 * comes out as the share link [LinkParser] reads, so such a list is kept, shown,
 * refreshed and dialled as any other.
 *
 * Only the servers are taken. The DNS and the inbounds of a config are the
 * other client's own, and so is its routing but for a Clash config's rules
 * (`clashRouting`). A server that needs what a link cannot say (a
 * chain through another server, a disguise, mKCP) is left out: a row that
 * cannot work is worse than no row.
 *
 * The CLI reads the same lists with the same rules (`cli/crates/gl-links`,
 * `configs.rs`); `vectors/configs.json` holds both.
 */
object ServerConfigs {
    /**
     * The links of the servers in [text], or null when it is not a list of configs. For a
     * Clash config [names] gets what the config calls the server of each link: its
     * groups name their members so.
     */
    fun linksOf(text: String, names: MutableMap<String, String>? = null): List<String>? {
        val body = text.trim()
        // Told apart first: its lines are never links, and one is a private key.
        WgQuick.links(body)?.let { return it }
        val framed = (body.startsWith("{") && body.endsWith("}")) || (body.startsWith("[") && body.endsWith("]"))
        if (!framed) return YamlTree.entry(body, "proxies")?.let { clashLinks(it, names) }
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: return null
        val configs = (root as? JsonArray ?: listOf(root))
            .filterIsInstance<JsonObject>()
            .filter(::isConfig)
        // Clash reads its config written as JSON too.
        if (configs.isEmpty()) return (root as? JsonObject)?.get("proxies")?.let { clashLinks(it, names) }
        return linksOf(configs.map(::readConfig))
    }

    /** An Xray or a sing-box config: it has outbounds, or sing-box's endpoints with a WireGuard among them. */
    private fun isConfig(config: JsonObject): Boolean =
        config["outbounds"] is JsonArray || config.objects("endpoints").any { it.text("type").lowercase() == "wireguard" }

    private val ROUTING_KEYS = listOf("proxies", "proxy-providers", "mode", "rules", "proxy-groups", "geox-url")

    /** What a Clash config has its servers in: its own, or the lists it names for them. */
    private val CLASH_SERVERS = setOf("proxies", "proxy-providers")

    /** The parts [keys] of a Clash config that say where traffic goes, or null when [text] is no such config. */
    internal fun clashConfig(text: String, keys: List<String> = ROUTING_KEYS): JsonObject? {
        val body = text.trim()
        val config = if (body.startsWith("{")) {
            runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
        } else {
            YamlTree.entries(body, CLASH_SERVERS, keys) ?: return null
        }
        val own = config["proxies"]
        // One that leaves its servers to other lists may have no `proxies`, or nothing behind the word.
        val isOne = own is JsonArray || (own == null || own is JsonNull) && config["proxy-providers"] is JsonObject
        return config.takeIf { isOne && it["outbounds"] == null }
    }

    /**
     * A config of several servers is another client's group ("the fastest of
     * these"); its servers are listed one by one, without those the list also
     * names on their own.
     */
    private fun linksOf(configs: List<Config>): List<String> {
        val taken = configs.filter { it.servers.size == 1 }.mapTo(mutableSetOf()) { it.servers.single().link("") }
        // A name said once for a group stands in the link of each.
        var length = 0
        return configs.asSequence().flatMap { config ->
            val only = config.servers.singleOrNull()
            if (only != null) return@flatMap sequenceOf(only.link(config.described(config.remarks.ifEmpty { only.name })))
            var numbered = 0
            config.servers.asSequence().filter { taken.add(it.link("")) }.map { server ->
                if (server.name.isNotEmpty()) return@map server.link(config.described(server.name))
                numbered++
                val number = if (config.remarks.isEmpty() || numbered == 1) "" else " $numbered"
                server.link(config.described(config.remarks, number))
            }
        }.takeWhile { link ->
            length += link.length
            length <= WgQuick.MAX_MADE_LINKS
        }.toList()
    }

    /** The obfuscations of Hysteria 2 a link can say, and none. */
    private val OBFUSCATIONS = setOf("", "salamander", "gecko")

    /** A server of a config, and the link of its kind. */
    internal interface Listed {
        val name: String
        fun link(name: String): String
    }

    /** [description] is Happ's `meta.serverDescription`, the caption under the server's name. */
    private class Config(val remarks: String, val servers: List<Listed>, val description: String) {
        /**
         * [name] and [number], with the caption as links carry it. The config's own goes before one
         * that [name] was written with.
         */
        fun described(name: String, number: String = ""): String {
            val said = serverName(name)
            val caption = description.ifEmpty { said.caption.orEmpty() }
            if (caption.isEmpty()) return said.name + number
            return said.name + number + writtenCaption(caption)
        }
    }

    /** More than a caption shows, and no more of a stranger's text than that. */
    private const val MAX_DESCRIPTION = 200

    /** The first [MAX_DESCRIPTION] characters, a pair of surrogates counted as one and never cut. */
    private fun captionOf(config: JsonObject): String {
        val text = (config.obj("meta")["serverDescription"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty().trim()
        var end = 0
        var count = 0
        while (end < text.length && count < MAX_DESCRIPTION) {
            end += if (text[end].isHighSurrogate() && text.getOrNull(end + 1)?.isLowSurrogate() == true) 2 else 1
            count++
        }
        return text.substring(0, end)
    }

    private fun readConfig(config: JsonObject): Config {
        val outbounds = config.objects("outbounds")
        val direct = leavingHere(outbounds)
        val hops = outbounds.mapNotNull { it.xrayHop().takeIf { hop -> hop.isNotEmpty() && hop !in direct } }.toSet()
        val fragments = outbounds.mapNotNull { it.fragmenting() }.toMap()
        fun leavesFromHere(outbound: JsonObject) = outbound.text("detour").let { it.isEmpty() || it in direct }
        val servers = outbounds.flatMap { outbound ->
            when {
                "protocol" in outbound -> when {
                    outbound.xrayHop() in hops || outbound.text("tag") in hops -> emptyList()
                    NativeConfigs.isXray(outbound) -> NativeConfigs.ofXray(outbound)
                    else -> listOfNotNull(xrayServer(outbound, fragments[outbound.xrayHop()]))
                }
                !leavesFromHere(outbound) -> emptyList()
                NativeConfigs.isSingBox(outbound) -> NativeConfigs.ofSingBox(outbound)
                else -> listOfNotNull(singBoxServer(outbound))
            }
        }
        val endpoints = config.objects("endpoints")
            .filter { it.text("type").lowercase() == "wireguard" && leavesFromHere(it) }
            .flatMap(NativeConfigs::ofSingBox)
        return Config(config.text("remarks"), servers + endpoints, captionOf(config))
    }

    /**
     * The tags of the outbounds that send straight out. One that dials through
     * a server itself is a link of a chain, as any server is.
     */
    private fun leavingHere(outbounds: List<JsonObject>): Set<String> {
        val hops = outbounds.filter { it.text("protocol") == "freedom" || it.text("type") == "direct" }
            .associate { it.text("tag") to it.xrayHop().ifEmpty { it.text("detour") } }
        // As many steps as there are such outbounds: a circle among them leaves nowhere.
        return hops.keys.filterTo(mutableSetOf()) { tag ->
            generateSequence(tag) { hops[it] }.take(hops.size).any { hops[it]?.isEmpty() == true }
        }
    }

    /**
     * The tag and the fragment of a freedom outbound that only cuts what goes
     * through it: a server that dials through one is no chain, and the cutting
     * is that server's line's. One that sends elsewhere does more than cut, and
     * one with no tag is dialled through by nobody.
     */
    private fun JsonObject.fragmenting(): Pair<String, String>? {
        val settings = obj("settings")
        if (text("protocol") != "freedom" || text("tag").isEmpty()) return null
        if (xrayHop().isNotEmpty() || settings.text("redirect").isNotEmpty()) return null
        if (settings.text("proxyProtocol") !in setOf("", "0")) return null
        val fragment = settings["fragment"]?.let { it as? JsonObject }?.let(Fragment::ofFreedom)
            ?: masksOf(obj("streamSettings").obj("finalmask"), hysteria = false)?.fragment
        return fragment?.let { text("tag") to it }
    }

    /** The outbound an Xray outbound dials through, empty for none. */
    private fun JsonObject.xrayHop(): String =
        obj("streamSettings").obj("sockopt").text("dialerProxy").ifEmpty { obj("proxySettings").text("tag") }

    /**
     * What a VLESS user's `encryption` says: empty for a line without it, the
     * value of Xray's VLESS Encryption as it stands (its keys go by their case),
     * and null for one the app does not have.
     */
    private fun vlessEncryption(said: String): String? = when {
        said.isEmpty() || said.equals("none", ignoreCase = true) -> ""
        said.startsWith("mlkem768x25519plus.") -> said
        else -> null
    }

    /** What a tag says of its server: nothing, when it is the word every config uses. */
    internal fun nameOf(tag: String): String =
        if (tag == "proxy" || listOf("proxy-", "proxy_", "bal-").any { tag.startsWith(it) }) "" else tag

    // Xray

    private fun xrayServer(outbound: JsonObject, dialedThrough: String?): Server? {
        val settings = outbound.obj("settings")
        val at = settings.objects("vnext").firstOrNull() ?: settings.objects("servers").firstOrNull() ?: settings
        val user = at.objects("users").firstOrNull() ?: at
        val stream = outbound.obj("streamSettings")
        val hysteria = stream.obj("hysteriaSettings")
        val protocol = when (outbound.text("protocol").lowercase()) {
            "vless" -> "vless"
            "vmess" -> "vmess"
            "trojan" -> "trojan"
            "shadowsocks" -> "ss"
            "hysteria", "hysteria2" -> "hysteria2"
            else -> return null
        }
        val encryption = if (protocol == "vless") vlessEncryption(user.text("encryption")) ?: return null else ""
        if (protocol == "hysteria2" &&
            listOf(settings.text("version"), hysteria.text("version")).any { it != "" && it != "2" }
        ) {
            return null
        }
        val tls = when (stream.text("security").lowercase()) {
            "", "none" -> if (protocol == "hysteria2") xrayTls(stream.obj("tlsSettings")) else null
            "tls" -> xrayTls(stream.obj("tlsSettings"))
            "reality" -> stream.obj("realitySettings").let {
                Tls(
                    sni = it.text("serverName"),
                    fingerprint = it.text("fingerprint"),
                    publicKey = it.text("publicKey").ifEmpty { it.text("password") }.ifEmpty { return null },
                    shortId = it.text("shortId"),
                    spiderX = it.text("spiderX"),
                    mldsa65Verify = it.text("mldsa65Verify"),
                )
            }
            else -> return null
        }
        val transport = if (protocol == "hysteria2") Transport("tcp") else xrayTransport(stream) ?: return null
        val overQuic = protocol == "hysteria2" ||
            transport.type == "xhttp" && tls?.publicKey.isNullOrEmpty() && tls?.alpn == listOf("h3")
        val masks = masksOf(stream.obj("finalmask"), protocol == "hysteria2", overQuic) ?: return null
        return Server(
            protocol = protocol,
            name = nameOf(outbound.text("tag")),
            host = at.text("address"),
            port = at.port("port") ?: return null,
            credential = when (protocol) {
                "vless", "vmess" -> user.text("id")
                "hysteria2" -> hysteria.text("auth")
                else -> user.text("password")
            }.ifEmpty { return null },
            method = if (protocol == "ss") user.text("method") else user.text("security"),
            encryption = encryption,
            flow = user.text("flow"),
            alterId = user.text("alterId"),
            obfs = masks.obfs,
            gecko = masks.gecko,
            hop = masks.hop,
            relay = masks.relay,
            fragment = if (protocol == "hysteria2") null else masks.fragment ?: dialedThrough,
            noise = masks.noise,
            tls = tls,
            transport = transport,
        ).takeIf { it.canBeSaid() }
    }

    /** What a link can say of Xray's `finalmask`. */
    internal class Masks(
        val obfs: String,
        val gecko: Boolean,
        val hop: PortHop?,
        val relay: Relay?,
        /** A TCP line's [Fragment], and a QUIC line's noise: the client's own, and never a reason to refuse. */
        val fragment: String? = null,
        val noise: UdpNoise? = null,
    )

    /**
     * The masks of an Xray `finalmask`, from a config or from a link's `fm=`;
     * null when one of them is something the server has to know and the app
     * does not carry. For [hysteria] that is any UDP mask but Salamander, port
     * hopping, noise and a relay of a service the app knows (no hop with it);
     * for another line over [quic], which is XHTTP's over h3, any but hopping
     * and noise. The other lines run over TCP and never meet one.
     */
    internal fun masksOf(finalmask: JsonObject, hysteria: Boolean, quic: Boolean = hysteria): Masks? {
        var obfs = ""
        var gecko = false
        var hop: PortHop? = null
        var hopMask = false
        var relay: Relay? = null
        var noise: UdpNoise? = null
        var salamander = false
        var noiseFirst = false
        for (mask in finalmask.objects("udp")) {
            val settings = mask.obj("settings")
            when (mask.text("type").lowercase()) {
                "salamander" -> {
                    if (quic && !hysteria) return null
                    salamander = true
                    obfs = settings.text("password")
                    gecko = saysSizes(settings.text("packetSize"))
                }
                // A mode of local hops alone keeps the port: nothing of it is the server's.
                "udphop" -> {
                    hopMask = true
                    if (hop == null && settings.text("mode").let { it.isEmpty() || it.contains("remote", ignoreCase = true) }) {
                        hop = PortHop.of(settings.text("remotePorts"), settings.text("interval"))
                    }
                }
                "noise" -> if (hysteria && noise == null) {
                    noise = Noise.ofMask(settings)
                    noiseFirst = !salamander
                }
                // One relay, of a service that takes a room: `turn`, with its servers, is not carried.
                "relay" -> if (quic) {
                    if (!hysteria || relay != null) return null
                    relay = Relay.of(settings.text("service"), settings.text("room")) ?: return null
                }
                else -> if (quic) return null
            }
        }
        // The older spelling of a hop, which the core still takes.
        if (!hopMask) {
            val older = finalmask.obj("quicParams").obj("udpHop")
            hop = PortHop.of(older.text("ports"), older.text("interval"))
        }
        // A fragment is cut by the client alone; any other mask the server has to know.
        // A line over QUIC never meets a TCP one.
        if (!quic && finalmask.objects("tcp").any { it.text("type").lowercase() != "fragment" }) return null
        val fragment = finalmask.objects("tcp").firstOrNull { it.text("type").lowercase() == "fragment" }
            ?.takeIf { !quic }
            ?.let { Fragment.ofMask(it.obj("settings")) }
        return Masks(
            obfs, gecko, hop.takeIf { relay == null }, relay,
            fragment = fragment,
            noise = noise?.copy(beforeSalamander = noiseFirst && salamander),
        )
    }

    /** Salamander's `packetSize`: a size or a range of them, and Gecko where its upper bound is above 0. */
    private fun saysSizes(size: String): Boolean = size.split('-').any { (it.trim().toIntOrNull() ?: 0) > 0 }

    private fun xrayTls(tls: JsonObject) = Tls(
        sni = tls.text("serverName"),
        fingerprint = tls.text("fingerprint"),
        alpn = tls.texts("alpn"),
        insecure = tls.flag("allowInsecure"),
        pin = tls.texts("pinnedPeerCertSha256").joinToString(","),
        verifyName = tls.texts("verifyPeerCertByName").joinToString(","),
    )

    private fun xrayTransport(stream: JsonObject): Transport? {
        fun settings(vararg names: String) = names.map { stream.obj("${it}Settings") }.firstOrNull { it.isNotEmpty() } ?: NOTHING
        return when (stream.text("network").lowercase()) {
            // The core reads `rawSettings` over `tcpSettings`, its older name.
            "", "tcp", "raw" -> rawTransport(settings("raw", "tcp").obj("header"))
            "ws", "websocket" -> settings("ws").let { Transport("ws", it.hostHeader(), it.text("path")) }
            "httpupgrade" -> settings("httpupgrade").let { Transport("httpupgrade", it.hostHeader(), it.text("path")) }
            "http", "h2" -> settings("http").let { Transport("http", it.texts("host").joinToString(","), it.text("path")) }
            "xhttp", "splithttp" -> settings("xhttp", "splithttp").let {
                if (tooDeep(it, MAX_XHTTP_DEPTH)) return null
                Transport("xhttp", it.hostHeader(), it.text("path"), mode = it.text("mode"), extra = xhttpExtra(it) ?: return null)
            }
            "grpc", "gun" -> settings("grpc").let {
                Transport(
                    "grpc",
                    mode = if (it.flag("multiMode")) "multi" else "",
                    serviceName = it.text("serviceName"),
                    authority = it.text("authority"),
                )
            }
            else -> null
        }
    }

    /** A TCP stream as its `header` has it: bare, or disguised as HTTP with the names and paths of its request. */
    private fun rawTransport(header: JsonObject): Transport? = when (header.text("type").lowercase()) {
        "", "none" -> Transport("tcp")
        "http" -> header.obj("request").let { request ->
            val names = request.obj("headers")
            val host = names.keys.firstOrNull { it.equals("host", ignoreCase = true) }?.let { names.texts(it) }.orEmpty()
            Transport("tcp", host.joinToString(","), request.texts("path").joinToString(","), headerType = "http")
        }
        else -> null
    }

    /**
     * XHTTP's settings beyond host, path and mode, as the JSON of a link's
     * `extra`: the config's own `extra` when it has one, which replaces the rest
     * as it does in Xray, and otherwise the fields beside them. Empty for none,
     * null for an `extra` that is no object. Keys are sorted, so that the CLI,
     * whose JSON keeps them so, writes the same link.
     */
    private fun xhttpExtra(settings: JsonObject): String? {
        val given = settings["extra"]
        if (given != null && given !is JsonNull && given !is JsonObject) return null
        val fields = given as? JsonObject ?: beside(settings)
        return if (fields.isEmpty()) "" else sorted(fields).toString()
    }

    /** The fields beside host, path and mode. The Host header is the link's `host`, and the core refuses it here. */
    private fun beside(settings: JsonObject): JsonObject {
        val headers = JsonObject(settings.obj("headers").filterKeys { !it.equals("host", ignoreCase = true) })
        val rest = settings.filterKeys { it !in setOf("host", "path", "mode", "extra", "headers") }
        return JsonObject(if (headers.isEmpty()) rest else rest + ("headers" to headers))
    }

    /** Whether objects and arrays stand more than [levels] inside one another; it looks no further. */
    internal fun tooDeep(element: JsonElement, levels: Int): Boolean {
        val inner = when (element) {
            is JsonObject -> element.values
            is JsonArray -> element
            else -> return false
        }
        return levels == 0 || inner.any { tooDeep(it, levels - 1) }
    }

    /** [element] with the keys of every object in order. Only for one that is not [tooDeep]. */
    internal fun sorted(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.keys.sorted().associateWith { sorted(element.getValue(it)) })
        is JsonArray -> JsonArray(element.map(::sorted))
        else -> element
    }

    // sing-box

    private fun singBoxServer(outbound: JsonObject): Server? {
        val protocol = when (outbound.text("type").lowercase()) {
            "vless" -> "vless"
            "vmess" -> "vmess"
            "trojan" -> "trojan"
            "shadowsocks" -> "ss"
            "hysteria2" -> "hysteria2"
            else -> return null
        }
        if (outbound.text("plugin").isNotEmpty()) return null
        val obfs = outbound.obj("obfs")
        if (obfs.text("type").lowercase() !in OBFUSCATIONS) return null
        val tls = outbound.obj("tls").takeIf { it.flag("enabled") }?.let {
            val reality = it.obj("reality").takeIf { keys -> keys.flag("enabled") }
            Tls(
                sni = it.text("server_name"),
                fingerprint = it.obj("utls").takeIf { utls -> utls.flag("enabled") }?.text("fingerprint").orEmpty(),
                alpn = if (reality == null) it.texts("alpn") else emptyList(),
                insecure = reality == null && it.flag("insecure"),
                publicKey = reality?.let { keys -> keys.text("public_key").ifEmpty { return null } }.orEmpty(),
                shortId = reality?.text("short_id").orEmpty(),
            )
        }
        val by = outbound.obj("transport")
        val transport = when (val type = by.text("type").lowercase()) {
            "" -> Transport("tcp")
            "ws", "httpupgrade" -> Transport(type, by.hostHeader(), by.text("path"))
            "http" -> Transport("http", by.texts("host").joinToString(","), by.text("path"))
            "xhttp" -> Transport("xhttp", by.hostHeader(), by.text("path"), mode = by.text("mode"))
            "grpc" -> Transport("grpc", serviceName = by.text("service_name"))
            else -> return null
        }
        return Server(
            protocol = protocol,
            name = nameOf(outbound.text("tag")),
            host = outbound.text("server"),
            port = outbound.port("server_port") ?: outbound.port("server_ports") ?: return null,
            credential = outbound.text(if (protocol == "vless" || protocol == "vmess") "uuid" else "password")
                .ifEmpty { return null },
            method = outbound.text(if (protocol == "ss") "method" else "security"),
            flow = outbound.text("flow"),
            alterId = outbound.text("alter_id"),
            obfs = obfs.text("password"),
            gecko = obfs.text("type").lowercase() == "gecko",
            hop = if (protocol == "hysteria2") {
                PortHop.of(outbound.texts("server_ports").joinToString(",") { it.replace(':', '-') }, outbound.text("hop_interval"))
            } else {
                null
            },
            tls = tls,
            transport = transport,
        ).takeIf { it.canBeSaid() }
    }

    // Clash, as Mihomo reads it

    /** The links of a Clash config's `proxies`, or null when they are no list. */
    private fun clashLinks(proxies: JsonElement, names: MutableMap<String, String>?): List<String>? = (proxies as? JsonArray)
        ?.filterIsInstance<JsonObject>()
        ?.flatMap { proxy ->
            val called = proxy.text("name")
            clashFound(proxy).map { server ->
                server.link(server.name).also { link ->
                    if (names != null && called.isNotEmpty() && link !in names) names[link] = called
                }
            }
        }

    private fun clashFound(proxy: JsonObject): List<Listed> = when {
        saysNoLink(proxy) -> emptyList()
        NativeConfigs.isClash(proxy) -> NativeConfigs.ofClash(proxy)
        else -> listOfNotNull(clashServer(proxy))
    }

    /** Whether a proxy goes through another, or wears a disguise or a key that no link says. */
    private fun saysNoLink(proxy: JsonObject): Boolean = proxy.text("dialer-proxy") !in setOf("", "DIRECT") ||
        CLASH_DISGUISES.any { proxy.obj(it).isNotEmpty() } || proxy.obj("ech-opts").flag("enable") ||
        proxy.obj("ss-opts").flag("enabled") || proxy.obj("realm-opts").flag("enable") ||
        listOf("plugin", "certificate").any { proxy.text(it).isNotEmpty() }

    private fun clashServer(proxy: JsonObject): Server? {
        val protocol = when (proxy.text("type").lowercase()) {
            "vless" -> "vless"
            "vmess" -> "vmess"
            "trojan" -> "trojan"
            "ss" -> "ss"
            "hysteria2" -> "hysteria2"
            else -> return null
        }
        val encryption = if (protocol == "vless") vlessEncryption(proxy.text("encryption")) ?: return null else ""
        if (protocol == "hysteria2" && proxy.text("obfs").lowercase() !in OBFUSCATIONS) return null
        val transport = when (protocol) {
            "ss", "hysteria2" -> Transport("tcp")
            else -> clashTransport(proxy) ?: return null
        }
        val always = protocol == "trojan" || protocol == "hysteria2"
        val tls = if (protocol == "ss" || !(always || proxy.flag("tls"))) {
            null
        } else {
            val keys = proxy.obj("reality-opts")
            val reality = keys.isNotEmpty()
            Tls(
                // Without a name of its own a WebSocket server is asked for by its Host.
                sni = proxy.text("servername").ifEmpty { proxy.text("sni") }
                    .ifEmpty { if (protocol != "trojan" && proxy.text("network").lowercase() == "ws") transport.host else "" },
                fingerprint = proxy.text("client-fingerprint"),
                alpn = if (reality) emptyList() else proxy.texts("alpn"),
                insecure = !reality && proxy.flag("skip-cert-verify"),
                pin = proxy.text("fingerprint"),
                publicKey = if (reality) keys.text("public-key").ifEmpty { return null } else "",
                shortId = keys.text("short-id"),
            )
        }
        // Mihomo takes `/` between the ports as it takes a comma.
        val hop = if (protocol == "hysteria2") {
            PortHop.of(proxy.texts("ports").joinToString(",").replace('/', ','), proxy.text("hop-interval"))
        } else {
            null
        }
        return Server(
            protocol = protocol,
            name = proxy.text("name"),
            host = proxy.text("server"),
            port = proxy.port("port") ?: hop?.first ?: proxy.port("ports") ?: return null,
            credential = proxy.text(if (protocol == "vless" || protocol == "vmess") "uuid" else "password")
                .ifEmpty { return null },
            method = proxy.text("cipher"),
            encryption = encryption,
            flow = proxy.text("flow"),
            alterId = proxy.text("alterId"),
            obfs = if (proxy.text("obfs").isEmpty()) "" else proxy.text("obfs-password"),
            gecko = proxy.text("obfs").lowercase() == "gecko",
            hop = hop,
            tls = tls,
            transport = transport,
        ).takeIf { it.canBeSaid() }
    }

    private val CLASH_DISGUISES = listOf("shadow-tls-opts", "restls-opts", "jls-opts", "tlsmirror-opts")

    /** XHTTP's settings a server has to share. */
    private val CLASH_XHTTP_UNSAID = listOf(
        "x-padding-key", "x-padding-header", "x-padding-placement", "x-padding-method", "uplink-http-method",
        "session-placement", "session-key", "seq-placement", "seq-key", "uplink-data-placement", "uplink-data-key",
    )

    private fun clashTransport(proxy: JsonObject): Transport? = when (proxy.text("network").lowercase()) {
        "", "tcp" -> Transport("tcp")
        "ws" -> proxy.obj("ws-opts").let {
            Transport(if (it.flag("v2ray-http-upgrade")) "httpupgrade" else "ws", it.hostHeader(), it.text("path"))
        }
        "h2" -> proxy.obj("h2-opts").let { Transport("http", it.texts("host").joinToString(","), it.text("path")) }
        "grpc" -> Transport("grpc", serviceName = proxy.obj("grpc-opts").text("grpc-service-name"))
        "xhttp" -> proxy.obj("xhttp-opts")
            .takeIf { by ->
                by.obj("download-settings").isEmpty() && !by.flag("x-padding-obfs-mode") &&
                    CLASH_XHTTP_UNSAID.all { by.text(it).isEmpty() }
            }
            ?.let { Transport("xhttp", it.hostHeader(), it.text("path"), mode = it.text("mode")) }
        else -> null
    }

    // A server, and its link

    private class Tls(
        val sni: String,
        val fingerprint: String,
        val alpn: List<String> = emptyList(),
        val insecure: Boolean = false,
        val pin: String = "",
        /** With a key it is Reality, without one ordinary TLS. */
        val publicKey: String = "",
        val shortId: String = "",
        val spiderX: String = "",
        val mldsa65Verify: String = "",
        /** The names the certificate may be for, comma separated. */
        val verifyName: String = "",
    )

    private class Transport(
        val type: String,
        val host: String = "",
        val path: String = "",
        val mode: String = "",
        val serviceName: String = "",
        val authority: String = "",
        /** `http` for a TCP stream disguised as it. */
        val headerType: String = "",
        /** XHTTP's further settings, as JSON. */
        val extra: String = "",
    )

    private class Server(
        val protocol: String,
        override val name: String,
        val host: String,
        val port: Int,
        val credential: String,
        val method: String,
        /** VLESS Encryption as the server gave it, empty for a line without. */
        val encryption: String = "",
        val flow: String,
        val alterId: String,
        val obfs: String,
        /** [obfs] is the password of Gecko, not of Salamander. */
        val gecko: Boolean = false,
        /** Hysteria 2's ports to hop through. */
        val hop: PortHop? = null,
        /** The relay a Hysteria 2 line goes through. */
        val relay: Relay? = null,
        /** The line's [Fragment], or null. */
        val fragment: String? = null,
        /** A Hysteria 2 line's noise, or null. */
        val noise: UdpNoise? = null,
        val tls: Tls?,
        val transport: Transport,
    ) : Listed {
        /** A Shadowsocks link says neither a transport nor TLS, a VMess link no Reality. */
        fun canBeSaid(): Boolean = host.isNotEmpty() && when (protocol) {
            "ss" -> method.isNotEmpty() && tls == null && transport.type == "tcp" && transport.headerType.isEmpty()
            "vmess" -> tls?.publicKey.isNullOrEmpty()
            else -> true
        }

        @OptIn(ExperimentalEncodingApi::class)
        override fun link(name: String): String {
            if (protocol == "vmess") return vmessLink(name)
            val user = if (protocol == "ss") {
                Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode("$method:$credential".encodeToByteArray())
            } else {
                percentEncode(credential)
            }
            val at = if (':' in host && !host.startsWith("[")) "[$host]" else host
            val query = when (protocol) {
                "ss" -> fragmentQuery()
                "hysteria2" -> listOf(
                    "sni" to tls?.sni,
                    "obfs" to if (obfs.isEmpty()) "" else if (gecko) "gecko" else "salamander",
                    "obfs-password" to obfs,
                    "insecure" to if (tls?.insecure == true) "1" else "",
                    // A Hysteria 2 link names one pin.
                    "pinSHA256" to tls?.pin?.substringBefore(','),
                    "vcn" to tls?.verifyName,
                    "mport" to hop?.ports,
                    // `mport` has no place for the interval, nor the link for noise: they go as masks.
                    "fm" to udpMasks(),
                    "relay" to relay?.let { "${it.service}:${it.room}" },
                )
                else -> streamQuery() + fragmentQuery()
            }.filter { !it.second.isNullOrEmpty() }
                .joinToString("&") { (key, value) -> "$key=${percentEncode(value.orEmpty())}" }
            return "$protocol://$user@$at:$port" +
                (if (query.isEmpty()) "" else "?$query") +
                (if (name.isEmpty()) "" else "#${percentEncode(name)}")
        }

        /** `fragment=` where it can say the mask, else the mask itself. */
        private fun fragmentQuery(): List<Pair<String, String?>> {
            val value = fragment?.let(Fragment::linkValue)
            val asMask = fragment?.takeIf { value == null }?.let { maskList("tcp", listOf("fragment" to it)) }
            return listOf("fragment" to value, "fm" to asMask)
        }

        /** A Hysteria 2 link's `fm=`: its noise, in its place beside Salamander, and a hop with an interval. */
        private fun udpMasks(): String {
            val masks = mutableListOf<Pair<String, String>>()
            noise?.let { noise ->
                masks += "noise" to noise.settings
                if (noise.beforeSalamander && obfs.isNotEmpty()) {
                    masks += "salamander" to buildJsonObject { put("password", obfs) }.toString()
                }
            }
            if (hop?.interval != null) {
                masks += "udphop" to buildJsonObject {
                    put("mode", "intervalRemote")
                    put("remotePorts", hop.ports)
                    put("interval", hop.interval)
                }.toString()
            }
            return if (masks.isEmpty()) "" else maskList("udp", masks)
        }

        private fun streamQuery(): List<Pair<String, String?>> {
            val reality = !tls?.publicKey.isNullOrEmpty()
            return listOf(
                "encryption" to if (protocol == "vless") encryption.ifEmpty { "none" } else "",
                "security" to if (tls == null) "none" else if (reality) "reality" else "tls",
                "sni" to tls?.sni,
                "fp" to tls?.fingerprint,
                "alpn" to tls?.alpn?.joinToString(","),
                "allowInsecure" to if (tls?.insecure == true) "1" else "",
                "pbk" to tls?.publicKey,
                "sid" to tls?.shortId,
                "spx" to tls?.spiderX,
                "pqv" to tls?.mldsa65Verify,
                "pcs" to if (reality) "" else tls?.pin,
                "vcn" to tls?.verifyName,
                "flow" to if (protocol == "vless") flow else "",
                "type" to transport.type,
                "headerType" to transport.headerType,
                "host" to transport.host,
                "path" to transport.path,
                "mode" to transport.mode,
                "serviceName" to transport.serviceName,
                "authority" to transport.authority,
                "extra" to transport.extra,
            )
        }

        /** v2rayN's link: base64 of a JSON object, its keys in this order. */
        @OptIn(ExperimentalEncodingApi::class)
        private fun vmessLink(name: String): String {
            val fields = listOf(
                "v" to "2",
                "ps" to name,
                "add" to host,
                "port" to port.toString(),
                "id" to credential,
                "aid" to alterId.ifEmpty { "0" },
                "scy" to method.ifEmpty { "auto" },
                "net" to transport.type,
                // v2rayN keeps a TCP line's header here, and a gRPC one's mode and authority.
                "type" to transport.headerType.ifEmpty { transport.mode.takeIf { transport.type == "grpc" }.orEmpty() }
                    .ifEmpty { "none" },
                "host" to transport.host.ifEmpty { transport.authority },
                "path" to transport.path.ifEmpty { transport.serviceName },
                "tls" to if (tls == null) "" else "tls",
                "sni" to tls?.sni.orEmpty(),
                "alpn" to tls?.alpn.orEmpty().joinToString(","),
                "fp" to tls?.fingerprint.orEmpty(),
            ) + (
                listOf(
                    "allowInsecure" to if (tls?.insecure == true) "1" else "",
                    "pcs" to tls?.pin.orEmpty(),
                    "vcn" to tls?.verifyName.orEmpty(),
                ) + fragmentQuery().map { it.first to it.second.orEmpty() }
                ).filter { it.second.isNotEmpty() }
            val json = fields.joinToString(",", "{", "}") { (key, value) -> "\"$key\":${JsonPrimitive(value)}" }
            return "vmess://" + Base64.Default.encode(json.encodeToByteArray())
        }
    }

    // JSON, read leniently: a value of another kind than asked for is no value

    private val NOTHING = JsonObject(emptyMap())

    /** The deepest XHTTP's settings are read: past the depth a link's `extra` is read at. */
    private const val MAX_XHTTP_DEPTH = 32

    internal fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: NOTHING

    internal fun JsonObject.objects(key: String): List<JsonObject> =
        (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    private fun scalar(value: JsonElement?): String =
        if (value is JsonPrimitive && value !is JsonNull) value.content.trim() else ""

    internal fun JsonObject.text(key: String): String = scalar(this[key])

    internal fun JsonObject.flag(key: String): Boolean = text(key).lowercase() == "true"

    /** A list, or one text with commas in it. */
    internal fun JsonObject.texts(key: String): List<String> = when (val value = this[key]) {
        is JsonArray -> value.map(::scalar)
        else -> scalar(value).split(',').map { it.trim() }
    }.filter { it.isNotEmpty() }

    /** A port, or the first one of a range of them (`20000:30000`, `20000-30000`). */
    internal fun JsonObject.port(key: String): Int? =
        texts(key).firstOrNull()?.takeWhile { it != ':' && it != '-' }?.toIntOrNull()?.takeIf { it in 1..65535 }

    /** The Host a transport asks for, in a field of its own or among its headers. */
    private fun JsonObject.hostHeader(): String = texts("host").firstOrNull()
        ?: obj("headers").let { headers ->
            headers.keys.firstOrNull { it.equals("host", ignoreCase = true) }?.let { headers.texts(it).firstOrNull() }
        }.orEmpty()
}
