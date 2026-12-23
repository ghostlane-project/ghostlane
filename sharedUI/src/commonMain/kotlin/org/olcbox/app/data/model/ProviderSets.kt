package org.olcbox.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.olcbox.app.crypt.PlatformCrypto

/** What a routing profile does with what one of its lists names. */
@Serializable
enum class RouteStep {
    /** The connection is not made at all. */
    @SerialName("block")
    Block,

    /** It rides the tunnel. */
    @SerialName("tunnel")
    Tunnel,

    /** It goes straight out. */
    @SerialName("direct")
    Direct;

    companion object {
        /** The order lists are asked in when a profile names none. */
        val DEFAULT_ORDER: List<RouteStep> = listOf(Block, Tunnel, Direct)
    }
}

/**
 * The sets a provider's routing profile names and the app has no list for:
 * what is asked of the profile's geo files, for each of its three lists.
 *
 * An item is one of
 *  - `geosite:<set>` or `geosite:<set>@<attribute>`: names of the names file;
 *  - `geoip:<set>`: ranges of the addresses file;
 *  - `full:<name>`, `keyword:<text>`, `regexp:<pattern>` and `domain:<top
 *    level name>`: what the app's own rules have no form for. It needs no file,
 *    and is kept here because it is carried where the sets are.
 *
 * The files are downloaded by `ProviderSetsKeeper`, which keeps only what is
 * named here. None of this is shown or logged: a list that hides its settings
 * hides these too.
 */
@Serializable
data class ProviderSets(
    /** The file of names, `https://` only. */
    @SerialName("names_url")
    val namesUrl: String = DEFAULT_NAMES_URL,
    /** The file of addresses, `https://` only. */
    @SerialName("addresses_url")
    val addressesUrl: String = DEFAULT_ADDRESSES_URL,
    /** The profile's `LastUpdated`: a later one asks for the files again. */
    @SerialName("updated")
    val updated: Long? = null,
    @SerialName("block")
    val block: List<String> = emptyList(),
    @SerialName("tunnel")
    val tunnel: List<String> = emptyList(),
    @SerialName("direct")
    val direct: List<String> = emptyList()
) {
    fun of(step: RouteStep): List<String> = when (step) {
        RouteStep.Block -> block
        RouteStep.Tunnel -> tunnel
        RouteStep.Direct -> direct
    }

    fun isEmpty(): Boolean = block.isEmpty() && tunnel.isEmpty() && direct.isEmpty()

    /** Bounded and spelled as the reader leaves it, whatever was stored. */
    fun normalized(): ProviderSets {
        fun List<String>.kept() = mapNotNull(::itemOf).distinct().take(MAX_ITEMS)
        return copy(
            namesUrl = fileUrl(namesUrl) ?: DEFAULT_NAMES_URL,
            addressesUrl = fileUrl(addressesUrl) ?: DEFAULT_ADDRESSES_URL,
            updated = updated?.takeIf { it > 0 },
            block = block.kept(),
            tunnel = tunnel.kept(),
            direct = direct.kept()
        )
    }

    /**
     * The name what these sets were cut into is kept under: it says which files
     * and which sets, and nothing of either can be read back from a listing.
     */
    fun key(): String {
        val asked = buildString {
            append(CUT_VERSION).append('\n').append(namesUrl).append('\n').append(addressesUrl)
            for (step in RouteStep.entries) {
                append('\n').append(step.name)
                of(step).forEach { append('\n').append(it) }
            }
        }
        return PlatformCrypto.sha256(asked.encodeToByteArray()).take(16)
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    companion object {
        /** Where a profile that names no files means its sets to come from, as Happ reads it. */
        const val DEFAULT_NAMES_URL = "https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/geosite.dat"
        const val DEFAULT_ADDRESSES_URL = "https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/geoip.dat"

        /** The most items of each list a plan carries. */
        const val MAX_ITEMS = 100

        private const val MAX_URL = 2048

        /** Counts the shapes the cut file has had: another one asks for the sets anew. */
        private const val CUT_VERSION = 1

        private val SITE_SET = Regex("[a-z0-9][a-z0-9._!-]{0,99}(@[a-z0-9._!-]{1,50}){0,3}")
        private val ADDRESS_SET = Regex("[a-z0-9][a-z0-9._-]{0,99}")
        private val TOP_LEVEL = Regex("[a-z][a-z0-9-]{0,62}")
        private val NAME = Regex("[a-z0-9._-]{1,253}")

        /** [raw] when a file may be asked for there: `https://` with a host, and no login. */
        fun fileUrl(raw: String): String? {
            val url = raw.trim()
            if (url.length > MAX_URL || !url.startsWith("https://", ignoreCase = true)) return null
            if (url.any { it.isWhitespace() || it.code < 0x20 }) return null
            val authority = url.substring("https://".length).substringBefore('/').substringBefore('?').substringBefore('#')
            return url.takeIf { authority.isNotEmpty() && '@' !in authority }
        }

        /** [raw] in the spelling a plan keeps it in, or null when it is nothing the sets can carry. */
        fun itemOf(raw: String): String? {
            val item = raw.trim()
            val kind = item.substringBefore(':', "").lowercase()
            val value = item.substringAfter(':', "")
            return when (kind) {
                "geosite" -> value.lowercase().takeIf { SITE_SET.matches(it) }?.let { "geosite:$it" }
                "geoip" -> value.lowercase().takeIf { ADDRESS_SET.matches(it) }?.let { "geoip:$it" }
                "full", "keyword" -> value.lowercase().takeIf { NAME.matches(it) }?.let { "$kind:$it" }
                // A longer name is a plain rule of the plan's own; a last label of digits is an address.
                "domain" -> value.lowercase().removePrefix(".").takeIf { TOP_LEVEL.matches(it) }?.let { "domain:$it" }
                "regexp" -> value.takeIf { NamePattern.carried(it) != null }?.let { "regexp:$it" }
                else -> null
            }
        }
    }
}
