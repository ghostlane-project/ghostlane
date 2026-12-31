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

    /** The bytes of a key as they were before they were packed. */
    fun unpacked(bytes: ByteArray, most: Int): ByteArray = Inflate.zlib(bytes, 4, most) ?: bytes

    /**
     * The links of the servers in [key], the way its person uses first; null
     * when it is no such JSON. [name] is used where it has none of its own.
     */
    fun links(key: String, name: String): List<String>? {
        val server = objectOf(key)?.takeIf { it["containers"] != null } ?: return null
        val said = server.text("description").ifEmpty { name }.ifEmpty { server.text("hostName") }
        val used = server.text("defaultContainer")
        return server.objects("containers").take(MAX_LIST_SERVERS)
            .sortedByDescending { it.text("container") == used }
            .flatMap { container ->
                container.config(CONF)?.let { confLinks(it, server, said) }
                    ?: container.config(XRAY)?.let { xrayLinks(it, said) }
                    ?: emptyList()
            }
            .take(MAX_LIST_SERVERS)
    }

    private fun JsonObject.config(names: List<String>): String? =
        names.firstNotNullOfOrNull { (this[it] as? JsonObject)?.text("last_config")?.ifEmpty { null } }

    private fun confLinks(config: String, server: JsonObject, name: String): List<String>? {
        val conf = objectOf(config)?.text("config") ?: config
        // The resolvers are the app's own choice, which a `.conf` inside a key leaves open.
        return WgQuick.links(
            conf.replace("\$PRIMARY_DNS", server.text("dns1")).replace("\$SECONDARY_DNS", server.text("dns2")),
            name,
        )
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
