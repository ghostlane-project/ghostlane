package org.olcbox.app.net

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.olcbox.app.net.ServerConfigs.flag
import org.olcbox.app.net.ServerConfigs.obj
import org.olcbox.app.net.ServerConfigs.objects
import org.olcbox.app.net.ServerConfigs.port
import org.olcbox.app.net.ServerConfigs.sorted
import org.olcbox.app.net.ServerConfigs.text
import org.olcbox.app.net.ServerConfigs.texts
import org.olcbox.app.net.ServerConfigs.tooDeep

/**
 * The servers of TUIC, AnyTLS, WireGuard and MASQUE in the three forms of
 * config, each as the parts of its link. A server that lacks what the link
 * needs is left out; one the app cannot dial is kept, and says why when its
 * link is read. The console writes the same links (`cli/crates/gl-links`,
 * `configs/native.rs`), and `vectors/configs.json` holds both.
 */
internal object NativeConfigs {
    /** The peers of one outbound that are listed: as many as the core takes. */
    private const val MAX_PEERS = 8

    private class Native(
        private val scheme: String,
        /** As it is written before the `@`. */
        private val user: String,
        override val name: String,
        private val host: String,
        private val port: Int,
        private val params: List<Pair<String, String>>,
    ) : ServerConfigs.Listed {
        override fun link(name: String): String = ProxyLinks.write(scheme, user, host, port, params, name)
    }

    private class Params {
        val said = mutableListOf<Pair<String, String>>()
        fun say(key: String, value: String) {
            said += key to value
        }
        fun say(key: String, set: Boolean) {
            if (set) say(key, "1")
        }
    }

    /** A server, or none without a host or a port; [params] may give up with null. */
    private fun native(
        scheme: String,
        user: String,
        name: String,
        host: String,
        port: Int?,
        params: Params.() -> Unit?,
    ): ServerConfigs.Listed? {
        if (host.isEmpty() || port == null) return null
        val written = Params()
        written.params() ?: return null
        return Native(scheme, user, name, host, port, written.said)
    }

    private fun JsonObject.joined(key: String): String = texts(key).joinToString(",")

    private fun JsonObject.either(key: String, other: String): String = text(key).ifEmpty { text(other) }

    /** `a` and `b` as a link's user part writes them. */
    private fun pair(a: String, b: String): String = "${percentEncode(a)}:${percentEncode(b)}"

    /** AmneziaWG's own, whichever way a client writes their names: `headerProtectionKey`, `header-protection-key`. */
    private fun Params.sayAmnezia(values: JsonObject) {
        val written = values.keys.associateBy { key -> key.lowercase().filter { it != '-' && it != '_' } }
        Amnezia.NAMES.forEach { name -> written[name]?.let { say(name, values.text(it)) } }
    }

    private val KINDS = setOf("tuic", "anytls", "wireguard", "masque")

    // Xray's, and the core's own shapes

    fun isXray(outbound: JsonObject): Boolean = outbound.text("protocol").lowercase() in KINDS

    fun ofXray(outbound: JsonObject): List<ServerConfigs.Listed> {
        val protocol = outbound.text("protocol").lowercase()
        val settings = outbound.obj("settings")
        val stream = outbound.obj("streamSettings")
        // A mask the server has to share is one no link of these kinds can say.
        if (protocol != "anytls" && ServerConfigs.masksOf(stream.obj("finalmask"), hysteria = false, quic = true) == null) {
            return emptyList()
        }
        val name = ServerConfigs.nameOf(outbound.text("tag"))
        return when (protocol) {
            "tuic" -> listOfNotNull(xrayTuic(name, settings, stream))
            "anytls" -> listOfNotNull(xrayAnyTls(name, settings, stream))
            "wireguard" -> xrayWireGuard(name, settings)
            else -> listOfNotNull(xrayMasque(name, settings, stream))
        }
    }

    private fun xrayTuic(name: String, settings: JsonObject, stream: JsonObject): ServerConfigs.Listed? {
        if (stream.text("security").lowercase() !in setOf("", "tls")) return null
        val tls = stream.obj("tlsSettings")
        val uuid = settings.text("uuid").ifEmpty { return null }
        return native("tuic", pair(uuid, settings.text("password")), name, settings.text("address"), settings.port("port")) {
            say("congestion_control", settings.text("congestion"))
            say("alpn", tls.joined("alpn"))
            say("sni", tls.text("serverName"))
            say("udp_relay_mode", settings.text("udpRelayMode"))
            say("allow_insecure", tls.flag("allowInsecure"))
            say("zero_rtt_handshake", settings.flag("zeroRtt"))
            say("pcs", tls.joined("pinnedPeerCertSha256"))
            say("vcn", tls.joined("verifyPeerCertByName"))
        }
    }

    private fun xrayAnyTls(name: String, settings: JsonObject, stream: JsonObject): ServerConfigs.Listed? {
        if (stream.text("network").lowercase() !in setOf("", "tcp", "raw")) return null
        val password = settings.text("password").ifEmpty { return null }
        return native("anytls", percentEncode(password), name, settings.text("address"), settings.port("port")) {
            when (stream.text("security").lowercase()) {
                "tls" -> {
                    val tls = stream.obj("tlsSettings")
                    say("sni", tls.text("serverName"))
                    say("insecure", tls.flag("allowInsecure"))
                    say("fp", tls.text("fingerprint"))
                    say("alpn", tls.joined("alpn"))
                    say("pcs", tls.joined("pinnedPeerCertSha256"))
                }
                "reality" -> {
                    val keys = stream.obj("realitySettings")
                    say("sni", keys.text("serverName"))
                    say("fp", keys.text("fingerprint"))
                    say("security", "reality")
                    say("pbk", keys.either("publicKey", "password").ifEmpty { return@native null })
                    say("sid", keys.text("shortId"))
                    say("spx", keys.text("spiderX"))
                    say("pqv", keys.text("mldsa65Verify"))
                }
                else -> return@native null
            }
        }
    }

    private fun xrayWireGuard(name: String, settings: JsonObject): List<ServerConfigs.Listed> {
        val private = settings.text("secretKey").ifEmpty { return emptyList() }
        return settings.objects("peers").take(MAX_PEERS).mapNotNull { peer ->
            val (host, port) = ProxyLinks.authority(peer.text("endpoint")) ?: return@mapNotNull null
            native("wireguard", percentEncode(private), name, host, port) {
                say("publickey", peer.text("publicKey"))
                say("presharedkey", peer.text("preSharedKey"))
                say("address", settings.joined("address"))
                say("dns", settings.joined("remoteDNS"))
                say("mtu", settings.text("mtu"))
                say("keepalive", peer.text("keepAlive"))
                say("reserved", settings.joined("reserved"))
                say("allowedips", peer.joined("allowedIPs"))
                sayAmnezia(settings.obj("amnezia"))
            }
        }
    }

    private fun xrayMasque(name: String, settings: JsonObject, stream: JsonObject): ServerConfigs.Listed? {
        if (stream.text("security").lowercase() !in setOf("", "tls")) return null
        val tls = stream.obj("tlsSettings")
        val masque = stream.obj("masqueSettings")
        val user = masque.text("user")
        val pass = masque.text("pass")
        val login = if (user.isEmpty() && pass.isEmpty()) "" else pair(user, pass)
        return native("masque", login, name, settings.text("address"), settings.port("port")) {
            val warp = masque["warp"].let { it != null && it !is JsonNull && it != JsonPrimitive(false) }
            say("security", if (warp) "warp" else "tls")
            say("alpn", tls.joined("alpn"))
            say("sni", tls.text("serverName"))
            say("path", masque.text("path"))
            say("host", masque.text("host"))
            val headers = masque.obj("headers")
            // Headers are texts: an object among them is nothing a link says.
            if (headers.isNotEmpty() && !tooDeep(headers, 2)) say("headers", sorted(headers).toString())
            say("pcs", tls.joined("pinnedPeerCertSha256"))
            say("allowInsecure", tls.flag("allowInsecure"))
        }
    }

    // sing-box: its outbounds, and the WireGuard of its endpoints

    /** MASQUE is not among sing-box's. */
    fun isSingBox(outbound: JsonObject): Boolean = outbound.text("type").lowercase().let { it in KINDS && it != "masque" }

    fun ofSingBox(outbound: JsonObject): List<ServerConfigs.Listed> {
        val name = ServerConfigs.nameOf(outbound.text("tag"))
        return when (outbound.text("type").lowercase()) {
            "tuic" -> listOfNotNull(singBoxTuic(name, outbound))
            "anytls" -> listOfNotNull(singBoxAnyTls(name, outbound))
            else -> singBoxWireGuard(name, outbound)
        }
    }

    private fun singBoxTuic(name: String, outbound: JsonObject): ServerConfigs.Listed? {
        val tls = outbound.obj("tls")
        val uuid = outbound.text("uuid").takeIf { it.isNotEmpty() && tls.flag("enabled") } ?: return null
        val user = pair(uuid, outbound.text("password"))
        return native("tuic", user, name, outbound.text("server"), outbound.port("server_port")) {
            say("congestion_control", outbound.text("congestion_control"))
            say("alpn", tls.joined("alpn"))
            say("sni", tls.text("server_name"))
            say("udp_relay_mode", outbound.text("udp_relay_mode"))
            say("allow_insecure", tls.flag("insecure"))
            say("zero_rtt_handshake", outbound.flag("zero_rtt_handshake"))
        }
    }

    private fun singBoxAnyTls(name: String, outbound: JsonObject): ServerConfigs.Listed? {
        val tls = outbound.obj("tls")
        val password = outbound.text("password").takeIf { it.isNotEmpty() && tls.flag("enabled") } ?: return null
        return native("anytls", percentEncode(password), name, outbound.text("server"), outbound.port("server_port")) {
            val utls = tls.obj("utls")
            val keys = tls.obj("reality")
            val reality = keys.flag("enabled")
            say("sni", tls.text("server_name"))
            say("insecure", !reality && tls.flag("insecure"))
            if (utls.flag("enabled")) say("fp", utls.text("fingerprint"))
            if (reality) {
                say("security", "reality")
                say("pbk", keys.text("public_key").ifEmpty { return@native null })
                say("sid", keys.text("short_id"))
            } else {
                say("alpn", tls.joined("alpn"))
            }
        }
    }

    /** The older outbound names one peer in itself, or several in `peers`; an endpoint always has `peers`. */
    private fun singBoxWireGuard(name: String, outbound: JsonObject): List<ServerConfigs.Listed> {
        val private = outbound.text("private_key").ifEmpty { return emptyList() }
        val address = outbound.joined("local_address").ifEmpty { outbound.joined("address") }
        val written = outbound.objects("peers")
        val alone = written.isEmpty()
        return written.ifEmpty { listOf(outbound) }.take(MAX_PEERS).mapNotNull { peer ->
            val host = if (alone) peer.text("server") else peer.either("address", "server")
            val port = peer.port("port") ?: peer.port("server_port")
            native("wireguard", percentEncode(private), name, host, port) {
                say("publickey", peer.text(if (alone) "peer_public_key" else "public_key"))
                say("presharedkey", peer.text("pre_shared_key"))
                say("address", address)
                say("mtu", outbound.text("mtu"))
                say("keepalive", peer.text("persistent_keepalive_interval"))
                say("reserved", peer.joined("reserved").ifEmpty { outbound.joined("reserved") })
                say("allowedips", peer.joined("allowed_ips"))
            }
        }
    }

    // Clash, as Mihomo reads it

    fun isClash(proxy: JsonObject): Boolean = proxy.text("type").lowercase() in KINDS

    fun ofClash(proxy: JsonObject): List<ServerConfigs.Listed> {
        val name = proxy.text("name")
        return when (proxy.text("type").lowercase()) {
            "tuic" -> listOfNotNull(clashTuic(name, proxy))
            "anytls" -> listOfNotNull(clashAnyTls(name, proxy))
            "wireguard" -> clashWireGuard(name, proxy)
            else -> listOfNotNull(clashMasque(name, proxy))
        }
    }

    private fun clashTuic(name: String, proxy: JsonObject): ServerConfigs.Listed? {
        // A token is version 4's, which the link's reader refuses in words.
        val token = proxy.text("token")
        val user = if (token.isEmpty()) {
            pair(proxy.text("uuid").ifEmpty { return null }, proxy.text("password"))
        } else {
            percentEncode(token)
        }
        return native("tuic", user, name, proxy.text("server"), proxy.port("port")) {
            if (token.isNotEmpty()) say("version", "4")
            say("congestion_control", proxy.text("congestion-controller"))
            say("alpn", proxy.joined("alpn"))
            say("sni", proxy.text("sni"))
            say("udp_relay_mode", proxy.text("udp-relay-mode"))
            say("allow_insecure", proxy.flag("skip-cert-verify"))
            say("zero_rtt_handshake", proxy.flag("reduce-rtt"))
            say("pcs", proxy.text("fingerprint"))
        }
    }

    private fun clashAnyTls(name: String, proxy: JsonObject): ServerConfigs.Listed? {
        val password = proxy.text("password").ifEmpty { return null }
        return native("anytls", percentEncode(password), name, proxy.text("server"), proxy.port("port")) {
            val keys = proxy.obj("reality-opts")
            say("sni", proxy.either("sni", "servername"))
            say("fp", proxy.text("client-fingerprint"))
            if (keys.isEmpty()) {
                say("insecure", proxy.flag("skip-cert-verify"))
                say("alpn", proxy.joined("alpn"))
                say("pcs", proxy.text("fingerprint"))
            } else {
                say("security", "reality")
                say("pbk", keys.text("public-key").ifEmpty { return@native null })
                say("sid", keys.text("short-id"))
            }
        }
    }

    private fun clashWireGuard(name: String, proxy: JsonObject): List<ServerConfigs.Listed> {
        val private = proxy.text("private-key").ifEmpty { return emptyList() }
        val address = listOf(proxy.text("ip"), proxy.text("ipv6")).filter { it.isNotEmpty() }.joinToString(",")
        return proxy.objects("peers").ifEmpty { listOf(proxy) }.take(MAX_PEERS).mapNotNull { peer ->
            native("wireguard", percentEncode(private), name, peer.text("server"), peer.port("port")) {
                say("publickey", peer.text("public-key"))
                say("presharedkey", peer.either("pre-shared-key", "preshared-key"))
                say("address", address)
                say("dns", proxy.joined("dns"))
                say("mtu", proxy.text("mtu"))
                say("keepalive", proxy.text("persistent-keepalive"))
                say("reserved", peer.joined("reserved").ifEmpty { proxy.joined("reserved") })
                say("allowedips", peer.joined("allowed-ips"))
                sayAmnezia(proxy.obj("amnezia-wg-option"))
            }
        }
    }

    /** Mihomo's MASQUE with a key of its own is Cloudflare WARP's. */
    private fun clashMasque(name: String, proxy: JsonObject): ServerConfigs.Listed? {
        val user = proxy.text("username")
        val pass = proxy.text("password")
        val login = if (user.isEmpty() && pass.isEmpty()) "" else pair(user, pass)
        return native("masque", login, name, proxy.text("server"), proxy.port("port")) {
            say("security", if (proxy.text("private-key").isEmpty()) "tls" else "warp")
            say("alpn", proxy.joined("alpn").ifEmpty { proxy.text("network").lowercase().takeIf { it == "h2" }.orEmpty() })
            say("sni", proxy.either("sni", "servername"))
            say("path", proxy.text("path"))
            say("pcs", proxy.text("fingerprint"))
            say("allowInsecure", proxy.flag("skip-cert-verify"))
        }
    }
}
