package org.olcbox.app.data

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.RefusedList
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.settingsHidden
import org.olcbox.app.data.share.ConfigShareService
import org.olcbox.app.log.LogScrubber
import org.olcbox.app.ui.components.kit.pkSubscriptionIsSecret
import org.olcbox.app.ui.components.offersRouterExport
import org.olcbox.app.ui.features.locations.LocationItem
import org.olcbox.app.ui.features.locations.settingsHidden
import org.olcbox.app.ui.features.locations.subscriptionShareItems
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A list whose host sends `hide-settings` is hidden as an encrypted one is: one
 * switch (`pkSubscriptionIsSecret`, `settingsHidden`), read from what the list
 * keeps. It offers no share or QR and no router export, and its servers reach
 * the log as tags. The screens that draw a server's detail read the same switch.
 */
class HiddenListTest {
    private val url = "https://example.test/list"
    private val config = LocationConfig("Alpha", "room-a", "a".repeat(64), LocationConfig.PROVIDER_WB_STREAM)

    private fun entry(hide: Boolean?, origin: String? = null, listUrl: String = url) = LocationEntry.from(
        "alpha",
        config,
        subscriptionUrl = listUrl,
        subscriptionOriginLink = origin,
        metadata = LocationMetadata(subscription = SubscriptionMetadata(name = "Lab", hideSettings = hide))
    )

    @Test fun aListWithHideSettingsIsHiddenAndAPlainOneIsNot() {
        assertTrue(entry(hide = true).settingsHidden())
        assertFalse(entry(hide = null).settingsHidden())
        assertFalse(entry(hide = false).settingsHidden())
    }

    @Test fun anEncryptedListIsHiddenAsItWasBefore() {
        assertTrue(entry(hide = null, origin = "olcrtc://crypt1/blob").settingsHidden())
        assertTrue(entry(hide = null, listUrl = "https://x.test/sub?crypt=1").settingsHidden())
    }

    @Test fun theOneSwitchTheScreensAskTakesTheSellersFlagToo() {
        assertTrue(pkSubscriptionIsSecret(url, null, hidden = true))
        assertFalse(pkSubscriptionIsSecret(url, null, hidden = false))
        assertFalse(pkSubscriptionIsSecret(url, null))
        assertTrue(pkSubscriptionIsSecret(url, "olcrtc://crypt1/blob"))
    }

    @Test fun aListWhoseHostRefusedThisDeviceIsHiddenToo() {
        val refused = RefusedList(
            subscriptionUrl = url,
            subscription = SubscriptionMetadata(hideSettings = true)
        )
        assertTrue(refused.settingsHidden())
        assertFalse(RefusedList(subscriptionUrl = url).settingsHidden())
    }

    @Test fun aHiddenListOffersNoShareAndNoRouterExport() {
        val hidden = ConfigShareService.subscriptionShareItems(listOf(entry(hide = true))).single()
        assertFalse(hidden.offersShare)
        assertFalse(offersRouterExport(hidden))
        val shown = ConfigShareService.subscriptionShareItems(listOf(entry(hide = null))).single()
        assertTrue(shown.offersShare)
        assertTrue(offersRouterExport(shown))
    }

    @Test fun theScreensRowsSayTheSameAsTheDataOnes() {
        fun item(hide: Boolean?) = entry(hide).let {
            LocationItem(
                storageId = it.storageId,
                fullName = "Alpha",
                config = it.location,
                subscriptionUrl = it.subscriptionUrl,
                subscriptionOriginLink = it.subscriptionOriginLink,
                metadata = it.metadata
            )
        }
        assertTrue(item(hide = true).settingsHidden())
        assertFalse(item(hide = null).settingsHidden())
        assertFalse(subscriptionShareItems(listOf(item(hide = true))).single().offersShare)
        assertTrue(subscriptionShareItems(listOf(item(hide = null))).single().offersShare)
    }

    @Test fun aHiddenListsServersReachTheLogAsTags() {
        val scrubbed = LogScrubber(salt = 12345L).scrub("dial vpn.hidden-seller.example:443 for Alpha")
        assertFalse("hidden-seller" in scrubbed, scrubbed)
        assertTrue("node#" in scrubbed, scrubbed)
        assertEquals(scrubbed, LogScrubber(salt = 12345L).scrub("dial vpn.hidden-seller.example:443 for Alpha"))
    }
}
