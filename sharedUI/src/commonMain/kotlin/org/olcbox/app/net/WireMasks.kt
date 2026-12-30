package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/*
 * The two disguises a client puts on by itself, which the server need not
 * know: a TCP line's first bytes cut into pieces (`fragment`), and datagrams
 * of noise before a QUIC line's own. Each is kept as the `settings` of the
 * core's `finalmask` mask, compact JSON with its keys in one order, so that
 * the app and the CLI write the same bytes. What the core would refuse is
 * dropped here, and the line is dialled without it: both are the client's own
 * business. The CLI's rules are the same (`cli/crates/gl-links`, `masks.rs`).
 */

/** A UDP noise mask; [beforeSalamander] keeps its place among the masks of a line under Salamander. */
data class UdpNoise(val settings: String, val beforeSalamander: Boolean = false)

/** Longer than this, a value of a link is not read. */
private const val MAX_TEXT = 16_384

/** `n` or `a-b`, the lower bound first; null for anything else. Nine digits fit the core's numbers. */
private fun range(text: String): Pair<Long, Long>? {
    if (text.length > 32) return null
    val ends = text.trim().split('-')
    if (ends.size > 2 || ends.any { it.length !in 1..9 || it.any { c -> c !in '0'..'9' } }) return null
    return ends.first().toLong() to ends.last().toLong()
}

/** A range as a mask's settings give one: a number, a text, or nothing for 0. In order, both ends. */
private fun rangeOf(value: JsonElement?): Pair<Long, Long>? {
    if (value == null || value is JsonNull) return 0L to 0L
    if (value !is JsonPrimitive) return null
    if (value.isString && value.content.isEmpty()) return 0L to 0L
    val (a, b) = range(value.content) ?: return null
    return minOf(a, b) to maxOf(a, b)
}

private fun written(range: Pair<Long, Long>): String =
    if (range.first == range.second) "${range.first}" else "${range.first}-${range.second}"

/** A value that is a text, or empty for none; null for a value of another kind. */
private fun textOf(value: JsonElement?): String? = when {
    value == null || value is JsonNull -> ""
    value is JsonPrimitive && value.isString -> value.content
    else -> null
}

object Fragment {
    private const val TLS_HELLO = "tlshello"
    private val LENGTHS = 1L..16_384L
    private val DELAYS = 0L..1000L
    private val SPLITS = 0L..4096L
    private const val MAX_SEQUENCE = 16

    /** Happ's `length,interval,packets[,maxSplit]`. */
    fun ofLink(text: String): String? {
        if (text.length > 128) return null
        val parts = text.split(',').map { it.trim() }
        if (parts.size !in 3..4) return null
        val (length, delay, packets) = parts
        val split = parts.getOrElse(3) { "" }
        return ofMask(
            buildJsonObject {
                put("packets", packets)
                // An empty length or interval here is a value left out, not the mask's 0.
                put("length", length.ifEmpty { "?" })
                put("delay", delay.ifEmpty { "?" })
                put("maxSplit", split)
            },
        )
    }

    /** The settings of a `finalmask` fragment, checked as the core checks them. */
    fun ofMask(settings: JsonObject): String? {
        val packets = packetsOf(settings["packets"]) ?: return null
        val lengths = sequence(settings["lengths"], LENGTHS) ?: return null
        val delays = sequence(settings["delays"], DELAYS) ?: return null
        val length = if (lengths.isEmpty()) within(settings["length"], LENGTHS) ?: return null else null
        val delay = if (delays.isEmpty()) within(settings["delay"], DELAYS) ?: return null else null
        val split = within(settings["maxSplit"], SPLITS) ?: return null
        return buildJsonObject {
            if (packets.isNotEmpty()) put("packets", packets)
            if (length != null) put("length", length)
            if (delay != null) put("delay", delay)
            if (split != "0") put("maxSplit", split)
            if (lengths.isNotEmpty()) putJsonArray("lengths") { lengths.forEach { add(it) } }
            if (delays.isNotEmpty()) putJsonArray("delays") { delays.forEach { add(it) } }
        }.toString()
    }

    /** The `fragment` of a freedom outbound, the older spelling: the delay is `interval`. */
    fun ofFreedom(settings: JsonObject): String? = ofMask(
        JsonObject(
            settings.filterKeys { it == "packets" || it == "length" || it == "maxSplit" } +
                listOfNotNull(settings["interval"]?.let { "delay" to it }),
        ),
    )

    /** [fragment] as a link's `fragment=` says it, or null for one that only `fm=` can. */
    fun linkValue(fragment: String): String? {
        val mask = Json.parseToJsonElement(fragment) as JsonObject
        if ("lengths" in mask || "delays" in mask) return null
        fun of(key: String) = (mask[key] as? JsonPrimitive)?.content.orEmpty()
        val split = of("maxSplit").let { if (it.isEmpty()) "" else ",$it" }
        return "${of("length")},${of("delay")},${of("packets")}$split"
    }

    /** Whether [fragment] cuts the TLS hello, which a line without TLS has none of. */
    fun cutsTlsHello(fragment: String): Boolean =
        ((Json.parseToJsonElement(fragment) as JsonObject)["packets"] as? JsonPrimitive)?.content == TLS_HELLO

    /** `tlshello`, empty for every write, or a write's number or range counted from 1, as it was written. */
    private fun packetsOf(value: JsonElement?): String? {
        val text = textOf(value) ?: return null
        if (text.lowercase() == TLS_HELLO) return TLS_HELLO
        if (text.isEmpty()) return ""
        val (from, to) = range(text) ?: return null
        return written(from to to).takeIf { from >= 1 && to >= from }
    }

    private fun within(value: JsonElement?, bounds: LongRange): String? {
        val pair = rangeOf(value) ?: return null
        return written(pair).takeIf { pair.first in bounds && pair.second in bounds }
    }

    private fun sequence(value: JsonElement?, bounds: LongRange): List<String>? {
        if (value == null || value is JsonNull) return emptyList()
        if (value !is JsonArray || value.size > MAX_SEQUENCE) return null
        return value.map { within(it, bounds) ?: return null }
    }
}

object Noise {
    private const val MAX_ITEMS = 16
    private const val MAX_BYTES = 4096L
    private const val MAX_DELAY = 1000L
    private const val MAX_TOTAL_DELAY = 10_000L
    private val FAMILIES = setOf("", "ip", "all", "ipv4", "ipv6")

    /**
     * A link's `noises=type,packet,delay[,applyTo]`, the noise of a freedom
     * outbound written as the core's mask. The mask knows no address family, so
     * `applyTo` is only checked.
     */
    fun ofLink(text: String): UdpNoise? {
        if (text.length > MAX_TEXT) return null
        val parts = text.split(',').map { it.trim() }
        if (parts.size !in 3..4 || parts.getOrElse(3) { "" }.lowercase() !in FAMILIES) return null
        val (type, packet, delay) = parts
        val item = buildJsonObject {
            when (val kind = type.lowercase()) {
                "rand" -> put("rand", packet.ifEmpty { "?" })
                "str", "hex" -> {
                    put("type", kind)
                    put("packet", packet)
                }
                "base64" -> {
                    put("type", kind)
                    put("packet", standardBase64(packet))
                }
                else -> return null
            }
            put("delay", delay)
        }
        return ofMask(JsonObject(mapOf("noise" to JsonArray(listOf(item)))))
    }

    /** The settings of a `finalmask` noise, checked as the core checks them. */
    fun ofMask(settings: JsonObject): UdpNoise? {
        // A script is Lua, which the core does not run.
        if (textOf(settings["script"]) != "") return null
        val reset = rangeOf(settings["reset"]) ?: return null
        val written = settings["noise"] as? JsonArray ?: return null
        if (written.size !in 1..MAX_ITEMS) return null
        var total = 0L
        val items = written.map { element ->
            val item = element as? JsonObject ?: return null
            val delay = rangeOf(item["delay"])?.takeIf { it.second <= MAX_DELAY } ?: return null
            total += delay.second
            itemOf(item, delay) ?: return null
        }
        if (total > MAX_TOTAL_DELAY) return null
        val kept = buildJsonObject {
            if (reset.second > 0) put("reset", written(reset))
            put("noise", JsonArray(items))
        }
        return UdpNoise(kept.toString())
    }

    private fun itemOf(item: JsonObject, delay: Pair<Long, Long>): JsonObject? {
        val length = rangeOf(item["rand"])?.takeIf { it.second <= MAX_BYTES } ?: return null
        val bytes = item["randRange"]?.takeIf { it !is JsonNull }?.let { value ->
            rangeOf(value)?.takeIf { it.second <= 255 } ?: return null
        }
        if (length.second > 0 && "packet" in item) return null
        val type = textOf(item["type"])?.lowercase() ?: return null
        val packet = item["packet"]?.takeIf { it !is JsonNull }
        if (!reads(type, packet)) return null
        return buildJsonObject {
            if (length.second > 0) put("rand", written(length))
            if (bytes != null) put("randRange", written(bytes))
            if (type.isNotEmpty() && type != "array") put("type", type)
            if (packet != null) put("packet", packet)
            if (delay.second > 0) put("delay", written(delay))
        }
    }

    /** Whether the core reads [packet] as a packet of [type]. An `exp` packet is not read here, and is dropped. */
    private fun reads(type: String, packet: JsonElement?): Boolean {
        val text = (packet as? JsonPrimitive)?.takeIf { it.isString }?.content
        return when (type) {
            "", "array" -> when (packet) {
                null -> true
                is JsonArray -> packet.size <= MAX_BYTES && packet.all { isByte(it) }
                else -> text != null && isBase64(text)
            }
            "str" -> text != null && text.encodeToByteArray().size <= MAX_BYTES
            "hex" -> text != null && text.length % 2 == 0 && text.length <= 2 * MAX_BYTES &&
                text.all { it.digitToIntOrNull(16) != null && it.code < 128 }
            "base64" -> text != null && isBase64(text)
            else -> false
        }
    }

    private fun isByte(value: JsonElement): Boolean {
        val number = (value as? JsonPrimitive)?.takeIf { !it.isString }?.content ?: return false
        return number.length in 1..3 && number.all { it in '0'..'9' } && number.toInt() <= 255
    }

    /** Standard base64 with its padding, as the core's mask takes it. */
    @OptIn(ExperimentalEncodingApi::class)
    private fun isBase64(text: String): Boolean {
        if (text.length > MAX_TEXT || text.length % 4 != 0) return false
        val bytes = runCatching { Base64.Default.decode(text) }.getOrNull() ?: return false
        // Written back, so that both readers refuse the same stray bits and paddings.
        return bytes.size <= MAX_BYTES && Base64.Default.encode(bytes) == text
    }

    /** Either alphabet, padded or not, as freedom's own noise takes it, written the mask's way. */
    private fun standardBase64(text: String): String {
        val body = text.replace('-', '+').replace('_', '/').trimEnd('=')
        return body + "=".repeat((4 - body.length % 4) % 4)
    }
}

/** The masks of one `finalmask` list, as the compact JSON a link's `fm=` takes. */
internal fun maskList(name: String, masks: List<Pair<String, String>>): String = buildJsonObject {
    putJsonArray(name) {
        for ((type, settings) in masks) {
            addJsonObject {
                put("type", type)
                put("settings", Json.parseToJsonElement(settings))
            }
        }
    }
}.toString()
