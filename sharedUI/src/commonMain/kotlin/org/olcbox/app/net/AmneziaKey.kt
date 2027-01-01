package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.olcbox.app.data.datasource.MAX_LIST_SERVERS
import org.olcbox.app.net.ServerConfigs.objects
import org.olcbox.app.net.ServerConfigs.text

/**
 * What a `vpn://` key of AmneziaVPN's own holds: the JSON its app keeps of a
 * server, packed the way Qt packs (four bytes of length, then a zlib stream) or
 * as it is. Its `containers` are the ways to the server, and each that another
 * app can take has the client's whole config in it: a `.conf` for WireGuard and
 * AmneziaWG, a config of Xray's for the rest. A key of Amnezia's own service
 * has none, for only its app is let in there.
 */
internal object AmneziaKey {
    /** The names the containers keep a client's config under: Xray's own, or JSON with a `.conf` in it. */
    private val CONF = listOf("awg", "wireguard")
    private val XRAY = listOf("xray", "ssxray")

    /** The longest resolver a key names: an address, with room to spare. */
    private const val MAX_RESOLVER = 64
    /** The longest name of a server: each way to it is listed under it. */
    private const val MAX_NAME = 200

    /** The bytes of a key as they were before they were packed; [spent] is told how many were unpacked. */
    fun unpacked(bytes: ByteArray, most: Int, spent: (Int) -> Unit): ByteArray =
        Inflate.zlib(bytes, 4, most, spent) ?: bytes

    /**
     * The links of the servers in [key], the way its person uses first; null
     * when it is no such JSON. [name] is used where it has none of its own.
     */
    fun links(key: String, name: String): List<String>? {
        val server = objectOf(key)?.takeIf { it["containers"] != null } ?: return null
        val said = listOf(server.text("description"), name, server.text("hostName"))
            .firstOrNull { it.isNotEmpty() && it.length <= MAX_NAME }.orEmpty()
        // The resolvers are the app's own choice, which a `.conf` inside a key leaves open, as often as it likes.
        val (dns1, dns2) = listOf("dns1", "dns2").map { field -> server.text(field).takeIf { it.length <= MAX_RESOLVER }.orEmpty() }
        val used = server.text("defaultContainer")
        var length = 0
        return server.objects("containers").take(MAX_LIST_SERVERS)
            .sortedByDescending { it.text("container") == used }
            .asSequence()
            .flatMap { container ->
                container.config(CONF)?.let { confLinks(it, dns1, dns2, said) }
                    ?: container.config(XRAY)?.let { xrayLinks(it, said) }
                    ?: emptyList()
            }
            .take(MAX_LIST_SERVERS)
            .takeWhile { link ->
                length += link.length
                length <= WgQuick.MAX_MADE_LINKS
            }
            .toList()
    }

    private fun JsonObject.config(names: List<String>): String? =
        names.firstNotNullOfOrNull { (this[it] as? JsonObject)?.text("last_config")?.ifEmpty { null } }

    private fun confLinks(config: String, dns1: String, dns2: String, name: String): List<String>? {
        val conf = objectOf(config)?.text("config") ?: config
        return WgQuick.links(conf.replace("\$PRIMARY_DNS", dns1).replace("\$SECONDARY_DNS", dns2), name)
    }

    private fun xrayLinks(config: String, name: String): List<String>? {
        val written = objectOf(config) ?: return null
        val own = if ("outbounds" in written) written else objectOf(written.text("config")) ?: return null
        return ServerConfigs.linksOf(JsonObject(own + ("remarks" to JsonPrimitive(name))).toString())
    }

    private fun objectOf(text: String): JsonObject? {
        if (!text.trimStart().startsWith("{")) return null
        return runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
    }
}
