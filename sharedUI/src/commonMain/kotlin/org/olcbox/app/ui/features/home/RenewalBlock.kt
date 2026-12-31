package org.olcbox.app.ui.features.home

import org.olcbox.app.data.datasource.sellerLink
import org.olcbox.app.data.model.SubscriptionMetadata

private const val RENEWAL_DAY_MILLIS = 24 * 60 * 60 * 1000L

/** The last day count the expiry line speaks of: today, then 1, 2 and 3 days. */
internal const val RENEWAL_NOTICE_DAYS = 3

/** What a seller's block under its list says. */
internal sealed interface RenewalKind {
    /** The list ends in [days] whole days (0 is today), 0..[RENEWAL_NOTICE_DAYS]. */
    data class Expiring(val days: Int) : RenewalKind

    /** The date the seller gave is behind us. */
    data object Expired : RenewalKind

    /** The seller's own words, as the reader kept them. Drawn as plain text. */
    data class SellerText(val text: String) : RenewalKind
}

/** How the block is coloured; the screen maps each to a tone of its palette. */
internal enum class SellerTone { Blue, Green, Red, Warning }

/**
 * The block's one button. [text] is the seller's; null means the app's own
 * fixed word. [link] has passed `sellerLink`: it opens in the system browser.
 */
internal data class RenewalButton(val text: String?, val link: String)

internal data class RenewalBlock(
    val kind: RenewalKind,
    val tone: SellerTone,
    val button: RenewalButton? = null
)

/**
 * What to draw under a list from what its seller said, or null for nothing.
 *
 * The expiry line (`sub-expire`, with a known date, expired or within
 * [RENEWAL_NOTICE_DAYS] days, counted in whole days as `planDaysLeft` counts them)
 * takes the place of the seller's own block. It is the app's own sentence, so it
 * stands on every platform. Stored links are checked again: what was stored is
 * not trusted twice.
 *
 * [providerTextShown] is the platform's answer (`providerTextShown()`): where it
 * is false (the iPhone) the seller's own words are not drawn, and no button of
 * the seller's, beside the expiry line either.
 *
 * [sellerButtons] is the build's answer ([LocalSellerButtons]): where it is
 * false the words stay and the block has no button, whatever the seller sent.
 */
internal fun renewalBlock(
    subscription: SubscriptionMetadata?,
    nowEpochMs: Long,
    providerTextShown: Boolean,
    sellerButtons: Boolean = true
): RenewalBlock? {
    if (subscription == null) return null
    val buttons = sellerButtons && providerTextShown

    val expiresAt = subscription.expiresAtEpochMs
    if (subscription.expireNotice == true && expiresAt != null) {
        val renew = subscription.expireButtonLink
            ?.takeIf { buttons }
            ?.let { sellerLink(it) }
            ?.let { RenewalButton(text = null, link = it) }
        if (expiresAt < nowEpochMs) {
            return RenewalBlock(RenewalKind.Expired, SellerTone.Red, renew)
        }
        val days = (expiresAt - nowEpochMs) / RENEWAL_DAY_MILLIS
        if (days <= RENEWAL_NOTICE_DAYS) {
            return RenewalBlock(RenewalKind.Expiring(days.toInt()), SellerTone.Warning, renew)
        }
    }

    val text = subscription.infoText?.takeIf { it.isNotBlank() && providerTextShown } ?: return null
    val tone = when (subscription.infoColor) {
        "red" -> SellerTone.Red
        "green" -> SellerTone.Green
        else -> SellerTone.Blue
    }
    val buttonText = subscription.infoButtonText?.takeIf { it.isNotBlank() }
    val buttonLink = subscription.infoButtonLink?.let { sellerLink(it) }
    val button = if (buttons && buttonText != null && buttonLink != null) {
        RenewalButton(buttonText, buttonLink)
    } else {
        null
    }
    return RenewalBlock(RenewalKind.SellerText(text), tone, button)
}
