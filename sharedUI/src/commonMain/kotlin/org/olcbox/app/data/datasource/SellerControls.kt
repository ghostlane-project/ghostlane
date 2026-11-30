package org.olcbox.app.data.datasource

import org.olcbox.app.data.model.SubscriptionMetadata
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * The block a seller puts above its list (`sub-info-*`, Happ's spelling). No
 * [text] is a block taken down: the colour and the button go with it.
 */
internal data class SellerInfoBlock(
    val text: String,
    /** `red`, `blue` or `green`; null for any other word or none. */
    val color: String? = null,
    val buttonText: String? = null,
    /** An `https://` address with a host and no credentials, or null: no link, no button. */
    val buttonLink: String? = null
) {
    companion object {
        val TakenDown = SellerInfoBlock(text = "")
    }
}

/** `sub-expire`: on for `true` or `1`, off for any other word; [buttonLink] is read only when on. */
internal data class SellerExpire(val on: Boolean, val buttonLink: String? = null)

/**
 * What an answer's headers say a seller controls. A null part is "this answer
 * said nothing": what the list kept stays. Nothing is read from an answer that
 * did not come over https (decision 2 of the change), the list loads all the same.
 */
internal data class SellerControls(
    val info: SellerInfoBlock? = null,
    val expire: SellerExpire? = null,
    val expireNotifications: Boolean? = null,
    val hideSettings: Boolean? = null,
    /** The routing profile: [SellerRouting.Silent] is "said nothing", [SellerRouting.TakenDown] a profile taken down. */
    val routing: SellerRouting = SellerRouting.Silent
) {
    fun isEmpty(): Boolean = info == null && expire == null && expireNotifications == null && hideSettings == null &&
        routing == SellerRouting.Silent
}

/**
 * These controls over what the list kept: what the answer said replaces, what
 * it did not say is what [kept] holds (a refresh parses fresh entries, which
 * remember nothing).
 */
internal fun SellerControls.over(kept: SubscriptionMetadata?): SellerControls = SellerControls(
    info = info ?: kept?.let { k -> k.infoText?.let { text -> SellerInfoBlock(text, k.infoColor, k.infoButtonText, k.infoButtonLink) } },
    expire = expire ?: kept?.let { k -> k.expireNotice?.let { on -> SellerExpire(on, k.expireButtonLink) } },
    expireNotifications = expireNotifications ?: kept?.expireNotification,
    hideSettings = hideSettings ?: kept?.hideSettings,
    routing = if (routing != SellerRouting.Silent) routing else kept?.routing?.let { SellerRouting.Plan(it) } ?: SellerRouting.Silent
)

internal const val SELLER_INFO_TEXT_MAX = 200
internal const val SELLER_BUTTON_TEXT_MAX = 25
internal const val SELLER_LINK_MAX = 2048
private val SELLER_COLORS = setOf("red", "blue", "green")

/**
 * The controls in an answer's headers. [header] gives a header's value by its
 * name, trimmed, or null when the answer has none.
 *
 * `sub-info-*` is one block: when `sub-info-text` is there the block is that
 * answer's whole, and `0`, an empty value or a text with nothing left takes it
 * down; a text whose base64 does not decode is no answer. `sub-expire`, `hide-settings` and
 * `notification-subs-expire` are on for `true` or `1`, off for any other
 * value and no answer when empty; `sub-expire-button-link` is read only beside
 * `sub-expire`.
 */
internal fun sellerControls(header: (String) -> String?, secure: Boolean): SellerControls {
    if (!secure) return SellerControls()
    fun truth(name: String): Boolean? {
        val value = header(name)?.trim() ?: return null
        if (value.isEmpty()) return null
        return value == "1" || value.equals("true", ignoreCase = true)
    }
    val expire = truth("sub-expire")?.let { on ->
        SellerExpire(on = on, buttonLink = if (on) header("sub-expire-button-link")?.let(::sellerLink) else null)
    }
    return SellerControls(
        info = sellerInfoBlock(header),
        expire = expire,
        expireNotifications = truth("notification-subs-expire"),
        hideSettings = truth("hide-settings"),
        routing = sellerRouting(header, secure)
    )
}

private fun sellerInfoBlock(header: (String) -> String?): SellerInfoBlock? {
    val raw = header("sub-info-text")?.trim() ?: return null
    if (raw.isEmpty() || raw == "0") return SellerInfoBlock.TakenDown
    val text = sellerText(raw, SELLER_INFO_TEXT_MAX) ?: return null
    if (text.isEmpty()) return SellerInfoBlock.TakenDown
    return SellerInfoBlock(
        text = text,
        color = header("sub-info-color")?.trim()?.takeIf { it in SELLER_COLORS },
        buttonText = header("sub-info-button-text")?.trim()
            ?.let { sellerText(it, SELLER_BUTTON_TEXT_MAX) }
            ?.takeIf { it.isNotEmpty() },
        buttonLink = header("sub-info-button-link")?.let(::sellerLink)
    )
}

/**
 * A seller's words, plain or behind `base64:`, on one line and cut to [limit]
 * characters; null for a base64 that does not decode. Runs of white space and
 * control characters are one space, the characters that turn a text round
 * (U+202A..202E, U+2066..2069, U+200E, U+200F, U+061C, U+FEFF) are dropped, and
 * the cut counts characters, never half of one.
 */
internal fun sellerText(raw: String, limit: Int): String? {
    val text = if (raw.startsWith("base64:", ignoreCase = true)) decodeBase64Text(raw.substring(7).trim()) ?: return null else raw
    val pieces = ArrayList<String>()
    var gap = false
    var i = 0
    while (i < text.length) {
        val c = text[i]
        val width = if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) 2 else 1
        val piece = text.substring(i, i + width)
        i += width
        val code = c.code
        if (width == 1 && (code in 0x202A..0x202E || code in 0x2066..0x2069 || code == 0x200E || code == 0x200F || code == 0x061C || code == 0xFEFF)) continue
        if (width == 1 && (c.isWhitespace() || c.isISOControl())) {
            gap = pieces.isNotEmpty()
            continue
        }
        if (gap) {
            pieces.add(" ")
            gap = false
        }
        pieces.add(piece)
    }
    return pieces.take(limit).joinToString("").trimEnd(' ')
}

@OptIn(ExperimentalEncodingApi::class)
private fun decodeBase64Text(encoded: String): String? = runCatching {
    Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(encoded).decodeToString()
}.getOrNull()

/**
 * A link a seller's button may open: `https://` (any case), a host, no
 * credentials, ASCII only with no space or control character, at most
 * [SELLER_LINK_MAX] characters. Kept as it was sent; null when it is not such
 * a link. Plain string rules, so that the command-line client says the same.
 */
internal fun sellerLink(raw: String): String? {
    val link = raw.trim()
    if (link.length > SELLER_LINK_MAX || link.any { it.code <= 0x20 || it.code >= 0x7f }) return null
    if (!link.startsWith("https://", ignoreCase = true)) return null
    val authority = link.substring(8).takeWhile { it != '/' && it != '?' && it != '#' }
    val host = authority.substringBeforeLast(':')
    if ('@' in authority || host.isEmpty()) return null
    return link
}
