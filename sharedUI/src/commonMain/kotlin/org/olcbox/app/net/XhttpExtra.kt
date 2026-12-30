package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.olcbox.app.net.core.lines.Reality

/**
 * XHTTP's `extra`: the settings of the transport beside host, path and mode,
 * and under `downloadSettings` a second server that the answers come from.
 *
 * Xray passes over a key it does not know. The core refuses the whole config
 * for one, so it is handed the keys it reads and no others ([held]): a key that
 * Xray has dropped, or never had, would cost a line that works without it. The
 * command-line client holds its lines to the same (gl-links' `xhttp.rs`), and
 * the examples in `vectors/links.json` hold them to each other.
 */
internal object XhttpExtra {
    /** [json] is the object to write, its keys in order, or null for none; [refusal] why the line is not dialled. */
    class Held(val json: String? = null, val refusal: String? = null)

    /** What a refusal of the second server begins with, and the reasons behind it. */
    const val UNUSABLE_DOWNLOAD = "the link's second server, the one for downloads (downloadSettings), cannot be used: "
    const val NO_ADDRESS = "it has no address and port"
    const val OTHER_TRANSPORT = "it is not reached over XHTTP"
    const val UNPROTECTED = "it has neither TLS nor Reality, as the line itself has"
    const val HIDDEN_NAME = "it asks for ECH, which the app does not do"

    /** What the core reads of XHTTP's settings, but host, path, mode, a further `extra` and the second server. */
    private val SETTINGS = setOf(
        "headers", "xmux", "noGRPCHeader", "noSSEHeader",
        "xPaddingBytes", "xPaddingObfsMode", "xPaddingKey", "xPaddingHeader", "xPaddingPlacement", "xPaddingMethod",
        "sessionIDPlacement", "sessionIDKey", "sessionIDTable", "sessionIDLength", "seqPlacement", "seqKey",
        "uplinkHTTPMethod", "uplinkDataPlacement", "uplinkDataKey", "uplinkChunkSize",
        "scMaxEachPostBytes", "scMinPostsIntervalMs", "scMaxBufferedPosts", "scStreamUpServerSecs", "serverMaxHeaderBytes",
    )
    private val XMUX = setOf(
        "maxConcurrency", "maxConnections", "cMaxReuseTimes", "hMaxRequestTimes", "hMaxReusableSecs", "hKeepAlivePeriod",
    )
    private val TLS = setOf("serverName", "fingerprint", "alpn", "pinnedPeerCertSha256", "verifyPeerCertByName")
    private val REALITY = setOf("serverName", "fingerprint", "publicKey", "password", "shortId", "spiderX", "mldsa65Verify")

    /** The browsers whose TLS hello the core sends by these names; it refuses a name it does not know. */
    private val BROWSERS = setOf("chrome", "firefox", "safari", "ios", "android", "edge", "360", "qq", "random", "randomized")

    /** Those of them it has a Reality hello of, the ones a line's own server is asked with too. */
    private val REALITY_BROWSERS = BROWSERS.filterTo(mutableSetOf()) { Reality.hello(it) == it }

    /** The names two settings had in Xray before the ones it has now. */
    private val OLDER_NAMES = mapOf("sessionPlacement" to "sessionIDPlacement", "sessionKey" to "sessionIDKey")

    private const val DOWNLOAD = "downloadSettings"

    /**
     * [extra] as the core takes it, for a line in [mode]; [plain] when the line
     * itself has neither TLS nor Reality.
     *
     * One request carries both directions in `stream-one`, where Xray too takes
     * no second server: such a line is dialled at its own.
     */
    fun held(extra: JsonObject, mode: String, plain: Boolean): Held {
        val fields = settings(extra).toMutableMap()
        val second = extra[DOWNLOAD]
        if (second != null && second !is JsonNull && mode != "stream-one") {
            val half = download(second as? JsonObject ?: NOTHING, plain)
            fields[DOWNLOAD] = half.json ?: return Held(refusal = half.refusal)
        }
        return Held(sorted(JsonObject(fields)).toString().takeIf { it != "{}" })
    }

    /** The address of the second server in [extra], or null where the answers come from the line's own. */
    fun downloadServer(extra: String?): String? =
        read(extra).obj(DOWNLOAD).text("address").ifEmpty { null }

    /** The port of that second server. */
    fun downloadPort(extra: String?): Int? = read(extra).obj(DOWNLOAD).text("port").toIntOrNull()

    /**
     * [extra] with [address] for its second server. The name it had is the
     * server's on the wire where nothing else was given: as the TLS server
     * name, and as the Host where there is none of those either. A Host that is
     * not said is the server name, as Xray has it: the site behind a CDN's name.
     */
    fun pinDownload(extra: String, address: String): String {
        val whole = read(extra)
        val second = whole.obj(DOWNLOAD)
        fun named(key: String, field: String, name: String): JsonObject? {
            val settings = second[key] as? JsonObject ?: return null
            return if (settings.text(field).isEmpty()) JsonObject(settings + (field to JsonPrimitive(name))) else settings
        }
        val hostname = second.text("address")
        val guards = listOf("tlsSettings", "realitySettings")
            .mapNotNull { key -> named(key, "serverName", hostname)?.let { key to it } }
        val site = guards.firstOrNull()?.second?.text("serverName") ?: hostname
        val transport = named("xhttpSettings", "host", site)?.let { mapOf("xhttpSettings" to it) }.orEmpty()
        val pinned = JsonObject(second + guards + transport + ("address" to JsonPrimitive(address)))
        return sorted(JsonObject(whole + (DOWNLOAD to pinned))).toString()
    }

    /** [extra] without its second server, so that the line's own answers too; null when nothing is left. */
    fun withoutDownload(extra: String): String? =
        JsonObject(read(extra) - DOWNLOAD).toString().takeIf { it != "{}" }

    private class Half(val json: JsonObject? = null, val refusal: String? = null)

    /** The second server as the core takes it: an outbound's stream, with the address and the port in it. */
    private fun download(said: JsonObject, plain: Boolean): Half {
        fun refused(why: String) = Half(refusal = UNUSABLE_DOWNLOAD + why)
        val address = said.text("address").removeSurrounding("[", "]")
        val port = said.text("port").toIntOrNull()?.takeIf { it in 1..65535 }
        if (address.isEmpty() || port == null || address.any { it.isWhitespace() || it.isISOControl() }) return refused(NO_ADDRESS)
        val network = said.text("method").ifEmpty { said.text("network") }.lowercase()
        if (network !in setOf("", "xhttp", "splithttp")) return refused(OTHER_TRANSPORT)

        val out = mutableMapOf<String, JsonElement>(
            "address" to JsonPrimitive(address),
            "port" to JsonPrimitive(port),
            "network" to JsonPrimitive("xhttp"),
        )
        val tls = said.obj("tlsSettings")
        when (val security = said.text("security").lowercase()) {
            // Its certificate is always checked: the core waives nothing here.
            "tls" -> {
                if (tls.text("echConfigList").isNotEmpty()) return refused(HIDDEN_NAME)
                out["security"] = JsonPrimitive(security)
                out["tlsSettings"] = guard(tls, TLS, BROWSERS)
            }
            "reality" -> {
                out["security"] = JsonPrimitive(security)
                out["realitySettings"] = guard(said.obj("realitySettings"), REALITY, REALITY_BROWSERS)
            }
            else -> if (!plain) return refused(UNPROTECTED)
        }
        // Its masks are read as a line's own are: what only the client does is left out.
        val overQuic = "tlsSettings" in out && tls.texts("alpn") == listOf("h3")
        if (ServerConfigs.masksOf(said.obj("finalmask"), hysteria = false, quic = overQuic) == null) {
            return Half(refusal = OutboundSpec.UNCARRIED_MASK)
        }

        val given = said["xhttpSettings"] as? JsonObject ?: said.obj("splithttpSettings")
        val transport = settings(given) + given.only(setOf("host", "path", "mode"))
        val further = (given["extra"] as? JsonObject)?.let { mapOf("extra" to JsonObject(settings(it))) }.orEmpty()
        out["xhttpSettings"] = JsonObject(transport + further)
        return Half(JsonObject(out))
    }

    /** TLS's or Reality's settings: of [said] what [keys] name, a browser that is none of [browsers] read as Chrome. */
    private fun guard(said: JsonObject, keys: Set<String>, browsers: Set<String>): JsonObject {
        val kept = said.only(keys)
        val browser = kept.text("fingerprint").lowercase()
        if (browser.isEmpty()) return JsonObject(kept - "fingerprint")
        return JsonObject(kept + ("fingerprint" to JsonPrimitive(browser.takeIf { it in browsers } ?: "chrome")))
    }

    /** XHTTP's settings in [said] under the names the core reads. The Host header is the link's `host`: here it is refused. */
    private fun settings(said: JsonObject): Map<String, JsonElement> {
        val renamed = OLDER_NAMES.entries
            .filter { (old, new) -> old in said && new !in said }
            .associate { (old, new) -> new to said.getValue(old) }
        val fields = (said + renamed).filterKeys { it in SETTINGS }.toMutableMap()
        fields["headers"]?.let { headers ->
            val kept = (headers as? JsonObject ?: NOTHING).filterKeys { !it.equals("host", ignoreCase = true) }
            if (kept.isEmpty()) fields.remove("headers") else fields["headers"] = JsonObject(kept)
        }
        fields["xmux"]?.let { xmux ->
            val kept = (xmux as? JsonObject ?: NOTHING).only(XMUX)
            if (kept.isEmpty()) fields.remove("xmux") else fields["xmux"] = kept
        }
        return fields
    }

    private val NOTHING = JsonObject(emptyMap())

    private fun read(extra: String?): JsonObject =
        extra?.let { Json.parseToJsonElement(it) as? JsonObject } ?: NOTHING

    private fun JsonObject.obj(key: String): JsonObject = this[key] as? JsonObject ?: NOTHING

    private fun JsonObject.text(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim().orEmpty()

    /** A list, or one text with commas in it. */
    private fun JsonObject.texts(key: String): List<String> = when (val value = this[key]) {
        is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }
        else -> text(key).split(',').map { it.trim() }
    }.filter { it.isNotEmpty() }

    private fun JsonObject.only(keys: Set<String>) = JsonObject(filterKeys { it in keys })

    private fun sorted(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.entries.sortedBy { it.key }.associate { it.key to sorted(it.value) })
        is JsonArray -> JsonArray(element.map(::sorted))
        else -> element
    }
}
