package org.olcbox.app.ui

import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.ui.features.home.RenewalBlock
import org.olcbox.app.ui.features.home.RenewalButton
import org.olcbox.app.ui.features.home.RenewalKind
import org.olcbox.app.ui.features.home.SellerTone
import org.olcbox.app.ui.features.home.renewalBlock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * What a seller's block under its list says: its expiry line, which takes the
 * place of its own text, and its button. Where a provider's text is not shown
 * (the iPhone) the expiry line alone, which is the app's sentence, and no button;
 * no button either in the build Google Play distributes.
 */
class RenewalBlockTest {
    private val now = 1_775_000_000_000L
    private val day = 24 * 60 * 60 * 1000L
    private val link = "https://seller.example/renew"

    private fun meta(
        expiresIn: Long? = null,
        notice: Boolean? = true,
        expireLink: String? = link,
        text: String? = null,
        color: String? = null,
        buttonText: String? = null,
        buttonLink: String? = null
    ) = SubscriptionMetadata(
        expiresAtEpochMs = expiresIn?.let { now + it },
        expireNotice = notice,
        expireButtonLink = expireLink,
        infoText = text,
        infoColor = color,
        infoButtonText = buttonText,
        infoButtonLink = buttonLink
    )

    private fun block(m: SubscriptionMetadata?, shown: Boolean = true) = renewalBlock(m, now, shown)

    @Test fun whereAProvidersTextIsNotShownTheExpiryLineStandsAloneWithNoButton() {
        val full = meta(expiresIn = day, text = "Pay here", buttonText = "Pay", buttonLink = link)
        assertEquals(RenewalBlock(RenewalKind.Expiring(1), SellerTone.Warning, null), block(full, shown = false))
        assertEquals(RenewalBlock(RenewalKind.Expired, SellerTone.Red, null), block(meta(expiresIn = -day), shown = false))
        // The build's own switch does not bring the button back.
        assertNull(renewalBlock(full, now, providerTextShown = false, sellerButtons = true)?.button)
        // The same list where the text is shown.
        assertEquals(RenewalButton(text = null, link = link), block(full)?.button)
    }

    @Test fun whereAProvidersTextIsNotShownItsWordsNeverStand() {
        val words = meta(notice = null, text = "Hello", buttonText = "Go", buttonLink = link)
        assertNull(block(words, shown = false))
        // Nor when the end is near and the provider did not ask for the line, or is far away.
        assertNull(block(meta(expiresIn = day, notice = false, text = "Hello"), shown = false))
        assertNull(block(meta(expiresIn = 30 * day, text = "Hello"), shown = false))
        assertEquals(RenewalKind.SellerText("Hello"), block(words)?.kind)
    }

    @Test fun whereSellerButtonsAreOffTheBlockKeepsItsWordsAndHasNoButton() {
        fun quiet(m: SubscriptionMetadata) = renewalBlock(m, now, true, sellerButtons = false)
        val sellers = meta(notice = null, text = "Hello", buttonText = "Pay", buttonLink = link)
        assertEquals(RenewalBlock(RenewalKind.Expired, SellerTone.Red, null), quiet(meta(expiresIn = -day)))
        assertEquals(RenewalBlock(RenewalKind.Expiring(1), SellerTone.Warning, null), quiet(meta(expiresIn = day)))
        assertEquals(RenewalBlock(RenewalKind.SellerText("Hello"), SellerTone.Blue, null), quiet(sellers))
        // The same lists where the buttons are on.
        assertEquals(RenewalButton(text = null, link = link), block(meta(expiresIn = day))?.button)
        assertEquals(RenewalButton("Pay", link), block(sellers)?.button)
    }

    @Test fun aListWithNothingSaidHasNoBlock() {
        assertNull(block(null))
        assertNull(block(SubscriptionMetadata()))
        assertNull(block(meta(expiresIn = null, notice = null)))
    }

    @Test fun anExpiredListSaysSoInRedWithTheRenewWord() {
        assertEquals(
            RenewalBlock(RenewalKind.Expired, SellerTone.Red, RenewalButton(text = null, link = link)),
            block(meta(expiresIn = -1L))
        )
    }

    @Test fun theLastThreeDaysAndTodayAreCountedInWholeDays() {
        fun days(ms: Long) = (block(meta(expiresIn = ms))?.kind as? RenewalKind.Expiring)?.days
        assertEquals(0, days(0))
        assertEquals(0, days(day - 1))
        assertEquals(1, days(day))
        assertEquals(1, days(2 * day - 1))
        assertEquals(2, days(2 * day))
        assertEquals(3, days(3 * day))
        assertEquals(3, days(4 * day - 1))
        assertEquals(SellerTone.Warning, block(meta(expiresIn = 2 * day))?.tone)
    }

    @Test fun moreThanThreeDaysLeftSaysNothingOfTheExpiry() {
        assertNull(block(meta(expiresIn = 4 * day)))
        assertNull(block(meta(expiresIn = 90 * day)))
    }

    @Test fun anExpiryNeedsTheSwitchAndAKnownDate() {
        assertNull(block(meta(expiresIn = day, notice = null)))
        assertNull(block(meta(expiresIn = day, notice = false)))
        assertNull(block(meta(expiresIn = null, notice = true)))
    }

    @Test fun theExpiryLineTakesThePlaceOfTheSellersOwnText() {
        val shown = block(meta(expiresIn = day, text = "Thanks for staying", color = "green", buttonText = "Open", buttonLink = link))
        assertEquals(RenewalKind.Expiring(1), shown?.kind)
        assertEquals(RenewalButton(text = null, link = link), shown?.button)
        // Far from the end the seller's text is back.
        assertEquals(RenewalKind.SellerText("Thanks for staying"), block(meta(expiresIn = 30 * day, text = "Thanks for staying"))?.kind)
    }

    @Test fun theExpiryButtonNeedsALinkThatPassesTheLinkRuleAgain() {
        assertNull(block(meta(expiresIn = day, expireLink = null))?.button)
        assertNull(block(meta(expiresIn = day, expireLink = "http://seller.example/renew"))?.button)
        assertNull(block(meta(expiresIn = day, expireLink = "javascript:alert(1)"))?.button)
        assertNull(block(meta(expiresIn = day, expireLink = "https://user:pw@seller.example/"))?.button)
        assertEquals(RenewalKind.Expiring(1), block(meta(expiresIn = day, expireLink = null))?.kind)
    }

    @Test fun theSellersTextHasItsToneAndPlainBlueForAnythingElse() {
        fun tone(color: String?) = block(meta(notice = null, text = "Hi", color = color))?.tone
        assertEquals(SellerTone.Red, tone("red"))
        assertEquals(SellerTone.Green, tone("green"))
        assertEquals(SellerTone.Blue, tone("blue"))
        assertEquals(SellerTone.Blue, tone(null))
        assertEquals(SellerTone.Blue, tone("purple"))
    }

    @Test fun aBlankTextIsNoBlock() {
        assertNull(block(meta(notice = null, text = "")))
        assertNull(block(meta(notice = null, text = "   ")))
    }

    @Test fun theSellersButtonNeedsItsOwnTextAndALinkThatPasses() {
        fun button(text: String?, buttonLink: String?) =
            block(meta(notice = null, text = "Hi", buttonText = text, buttonLink = buttonLink))?.button
        assertEquals(RenewalButton("Open", link), button("Open", link))
        assertNull(button(null, link))
        assertNull(button("  ", link))
        assertNull(button("Open", null))
        assertNull(button("Open", "http://seller.example/"))
        assertNull(button("Open", "https://seller.example/ a"))
        assertEquals(RenewalKind.SellerText("Hi"), block(meta(notice = null, text = "Hi", buttonText = "Open"))?.kind)
    }
}
