package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * A list that is not links but whole configs of another client: Xray's JSON, one
 * config or an array of them, or sing-box's. Each server in it comes out as the
 * share link [LinkParser] reads, so such a list is kept, shown, refreshed and
 * dialled as any other.
 *
 * Only the servers are taken. The DNS, the inbounds and the routing of a config
 * are the other client's own. A server that needs what a link cannot say (a
 * chain through another server, a disguise, mKCP) is left out: a row that
 * cannot work is worse than no row.
 *
 * The CLI reads the same lists with the same rules (`cli/crates/gl-links`,
 * `configs.rs`); `vectors/configs.json` holds both.
 */
object ServerConfigs {
    /** The links of the servers in [text], or null when it is not a list of configs. */
    fun linksOf(text: String): List<String>? {
        val body = text.trim()
        val framed = (body.startsWith("{") && body.endsWith("}")) || (body.startsWith("[") && body.endsWith("]"))
        if (!framed) return null
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: return null
        val configs = (root as? JsonArray ?: listOf(root))
            .filterIsInstance<JsonObject>()
            .filter { it["outbounds"] is JsonArray }
        if (configs.isEmpty()) return null
        return linksOf(configs.map(::readConfig))
    }

    /**
     * A config of several servers is another client's group ("the fastest of
     * these"); its servers are listed one by one, without those the list also
     * names on their own.
     */
    private fun linksOf(configs: List<Config>): List<String> {
        val taken = configs.filter { it.servers.size == 1 }.mapTo(mutableSetOf()) { it.servers.single().link("") }
        return configs.flatMap { config ->
            val only = config.servers.singleOrNull()
            if (only != null) return@flatMap listOf(only.link(config.remarks.ifEmpty { only.name }))
            var numbered = 0
            config.servers.filter { taken.add(it.link("")) }.map { server ->
                val name = server.name.ifEmpty {
                    numbered++
                    if (config.remarks.isEmpty() || numbered == 1) config.remarks else "${config.remarks} $numbered"
                }
                server.link(name)
            }
        }
    }

    private class Config(val remarks: String, val servers: List<Server>)

    private fun readConfig(config: JsonObject): Config {
        val outbounds = config.objects("outbounds")
        val direct = outbounds.filter { it.text("protocol") == "freedom" || it.text("type") == "direct" }
            .mapTo(mutableSetOf()) { it.text("tag") }
        val hops = outbounds.mapNotNull { it.xrayHop().takeIf { hop -> hop.isNotEmpty() && hop !in direct } }.toSet()
        val servers = outbounds.mapNotNull { outbound ->
            when {
                "protocol" in outbound ->
                    if (outbound.xrayHop() in hops || outbound.text("tag") in hops) null else xrayServer(outbound)
                outbound.text("detour").let { it.isEmpty() || it in direct } -> singBoxServer(outbound)
                else -> null
            }
        }
        return Config(config.text("remarks"), servers)
    }

    /** The outbound an Xray outbound dials through, empty for none. */
    private fun JsonObject.xrayHop(): String =
        obj("streamSettings").obj("sockopt").text("dialerProxy").ifEmpty { obj("proxySettings").text("tag") }

    /** What a tag says of its server: nothing, when it is the word every config uses. */
    private fun nameOf(tag: String): String =
        if (tag == "proxy" || listOf("proxy-", "proxy_", "bal-").any { tag.startsWith(it) }) "" else tag

    // Xray

    private fun xrayServer(outbound: JsonObject): Server? {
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
        if (protocol == "vless" && user.text("encryption").lowercase() !in setOf("", "none")) return null
        if (protocol == "hysteria2" &&
            listOf(settings.text("version"), hysteria.text("version")).any { it != "" && it != "2" }
        ) {
            return null
        }
        var obfs = ""
        for (mask in stream.obj("finalmask").objects("udp")) {
            when (mask.text("type").lowercase()) {
                "salamander" -> obfs = mask.obj("settings").text("password")
                "noise" -> Unit
                else -> if (protocol == "hysteria2") return null
            }
        }
        // A fragment is cut by the client alone; any other mask the server has to know.
        if (stream.obj("finalmask").objects("tcp").any { it.text("type").lowercase() != "fragment" }) return null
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
                )
            }
            else -> return null
        }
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
            flow = user.text("flow"),
            alterId = user.text("alterId"),
            obfs = obfs,
            tls = tls,
            transport = if (protocol == "hysteria2") Transport("tcp") else xrayTransport(stream) ?: return null,
        ).takeIf { it.canBeSaid() }
    }

    private fun xrayTls(tls: JsonObject) = Tls(
        sni = tls.text("serverName"),
        fingerprint = tls.text("fingerprint"),
        alpn = tls.texts("alpn"),
        insecure = tls.flag("allowInsecure"),
        pin = tls.texts("pinnedPeerCertSha256").firstOrNull().orEmpty(),
    )

    private fun xrayTransport(stream: JsonObject): Transport? {
        fun settings(vararg names: String) = names.map { stream.obj("${it}Settings") }.firstOrNull { it.isNotEmpty() } ?: NOTHING
        return when (stream.text("network").lowercase()) {
            "", "tcp", "raw" -> Transport("tcp").takeIf {
                settings("tcp", "raw").obj("header").text("type").lowercase() in setOf("", "none")
            }
            "ws", "websocket" -> settings("ws").let { Transport("ws", it.hostHeader(), it.text("path")) }
            "httpupgrade" -> settings("httpupgrade").let { Transport("httpupgrade", it.hostHeader(), it.text("path")) }
            "http", "h2" -> settings("http").let { Transport("http", it.texts("host").joinToString(","), it.text("path")) }
            "xhttp", "splithttp" -> settings("xhttp", "splithttp").let {
                Transport("xhttp", it.hostHeader(), it.text("path"), mode = it.text("mode"))
            }
            "grpc", "gun" -> Transport("grpc", serviceName = settings("grpc").text("serviceName"))
            else -> null
        }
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
        if (obfs.text("type").lowercase() !in setOf("", "salamander")) return null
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
            tls = tls,
            transport = transport,
        ).takeIf { it.canBeSaid() }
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
    )

    private class Transport(
        val type: String,
        val host: String = "",
        val path: String = "",
        val mode: String = "",
        val serviceName: String = "",
    )

    private class Server(
        val protocol: String,
        val name: String,
        val host: String,
        val port: Int,
        val credential: String,
        val method: String,
        val flow: String,
        val alterId: String,
        val obfs: String,
        val tls: Tls?,
        val transport: Transport,
    ) {
        /** A Shadowsocks link says neither a transport nor TLS, a VMess link no Reality. */
        fun canBeSaid(): Boolean = host.isNotEmpty() && when (protocol) {
            "ss" -> method.isNotEmpty() && tls == null && transport.type == "tcp"
            "vmess" -> tls?.publicKey.isNullOrEmpty()
            else -> true
        }

        @OptIn(ExperimentalEncodingApi::class)
        fun link(name: String): String {
            if (protocol == "vmess") return vmessLink(name)
            val user = if (protocol == "ss") {
                Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode("$method:$credential".encodeToByteArray())
            } else {
                percentEncode(credential)
            }
            val at = if (':' in host && !host.startsWith("[")) "[$host]" else host
            val query = when (protocol) {
                "ss" -> emptyList()
                "hysteria2" -> listOf(
                    "sni" to tls?.sni,
                    "obfs" to if (obfs.isEmpty()) "" else "salamander",
                    "obfs-password" to obfs,
                    "insecure" to if (tls?.insecure == true) "1" else "",
                    "pinSHA256" to tls?.pin,
                )
                else -> streamQuery()
            }.filter { !it.second.isNullOrEmpty() }
                .joinToString("&") { (key, value) -> "$key=${percentEncode(value.orEmpty())}" }
            return "$protocol://$user@$at:$port" +
                (if (query.isEmpty()) "" else "?$query") +
                (if (name.isEmpty()) "" else "#${percentEncode(name)}")
        }

        private fun streamQuery(): List<Pair<String, String?>> {
            val reality = !tls?.publicKey.isNullOrEmpty()
            return listOf(
                "encryption" to if (protocol == "vless") "none" else "",
                "security" to if (tls == null) "none" else if (reality) "reality" else "tls",
                "sni" to tls?.sni,
                "fp" to tls?.fingerprint,
                "alpn" to tls?.alpn?.joinToString(","),
                "allowInsecure" to if (tls?.insecure == true) "1" else "",
                "pbk" to tls?.publicKey,
                "sid" to tls?.shortId,
                "spx" to tls?.spiderX,
                "flow" to if (protocol == "vless") flow else "",
                "type" to transport.type,
                "host" to transport.host,
                "path" to transport.path,
                "mode" to transport.mode,
                "serviceName" to transport.serviceName,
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
                "type" to "none",
                "host" to transport.host,
                "path" to transport.path.ifEmpty { transport.serviceName },
                "tls" to if (tls == null) "" else "tls",
                "sni" to tls?.sni.orEmpty(),
                "alpn" to tls?.alpn.orEmpty().joinToString(","),
                "fp" to tls?.fingerprint.orEmpty(),
            )
            val json = fields.joinToString(",", "{", "}") { (key, value) -> "\"$key\":${JsonPrimitive(value)}" }
            return "vmess://" + Base64.Default.encode(json.encodeToByteArray())
        }
    }

    // JSON, read leniently: a value of another kind than asked for is no value

    private val NOTHING = JsonObject(emptyMap())

    private fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: NOTHING

    private fun JsonObject.objects(key: String): List<JsonObject> =
        (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

    private fun scalar(value: JsonElement?): String =
        if (value is JsonPrimitive && value !is JsonNull) value.content.trim() else ""

    private fun JsonObject.text(key: String): String = scalar(this[key])

    private fun JsonObject.flag(key: String): Boolean = text(key) == "true"

    /** A list, or one text with commas in it. */
    private fun JsonObject.texts(key: String): List<String> = when (val value = this[key]) {
        is JsonArray -> value.map(::scalar)
        else -> scalar(value).split(',').map { it.trim() }
    }.filter { it.isNotEmpty() }

    /** A port, or the first one of a range of them (`20000:30000`, `20000-30000`). */
    private fun JsonObject.port(key: String): Int? =
        texts(key).firstOrNull()?.takeWhile { it != ':' && it != '-' }?.toIntOrNull()?.takeIf { it in 1..65535 }

    /** The Host a transport asks for, in a field of its own or among its headers. */
    private fun JsonObject.hostHeader(): String = texts("host").firstOrNull()
        ?: obj("headers").let { headers ->
            headers.keys.firstOrNull { it.equals("host", ignoreCase = true) }?.let { headers.texts(it).firstOrNull() }
        }.orEmpty()
}
