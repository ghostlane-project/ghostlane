package org.olcbox.app.data

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.net.LocationKind
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.RefusedList
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.settingsHidden
import org.olcbox.app.data.model.shownName
import org.olcbox.app.data.share.ConfigShareService
import org.olcbox.app.log.LogScrubber
import org.olcbox.app.ui.components.kit.pkSubscriptionIsSecret
import org.olcbox.app.ui.components.kit.pkSubscriptionSourceLine
import org.olcbox.app.ui.features.home.components.ListWords
import org.olcbox.app.ui.features.home.components.subscriptionTitle
import org.olcbox.app.ui.components.offersRouterExport
import org.olcbox.app.ui.features.locations.LocationItem
import org.olcbox.app.ui.features.locations.hiddenBySeller
import org.olcbox.app.ui.features.locations.offersServerDetail
import org.olcbox.app.ui.features.locations.settingsHidden
import org.olcbox.app.ui.features.locations.subscriptionShareItems
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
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

    /** A line with no name of its own is called by its address, which is what a hidden list hides. */
    @Test fun aHiddenListsServerIsNeverCalledByItsAddress() {
        val link = "vless://11111111-1111-1111-1111-111111111111@hidden.example.test:443?security=reality&sni=a.test&pbk=k&type=tcp"
        val line = LocationConfig("hidden.example.test", "hidden.example.test:443", "", kind = LocationKind.Vless, rawLink = link)
        fun of(config: LocationConfig, hide: Boolean, origin: String? = null) = LocationEntry.from(
            "s", config, subscriptionUrl = url, subscriptionOriginLink = origin,
            metadata = LocationMetadata(subscription = SubscriptionMetadata(name = "Lab", hideSettings = hide))
        ).shownName()

        for (name in listOf(of(line, hide = true), of(line, hide = false, origin = "olcrtc://crypt1/blob"))) {
            assertFalse("hidden.example" in name, name)
            assertTrue(name.startsWith("VLESS"), name)
        }
        // The same for a room, whose address is its id, also after the list moved it to another room.
        val room = LocationConfig("room-a", "room-a", "a".repeat(64), LocationConfig.PROVIDER_WB_STREAM)
        assertFalse("room-a" in of(room, hide = true))
        assertFalse("room-a" in of(room.copy(id = "room-b", failoverRoomIds = listOf("room-a")), hide = true))
        // A name is a name, and a list that hides nothing keeps the address.
        assertEquals("Alpha", of(config, hide = true))
        assertEquals("hidden.example.test", of(line, hide = false))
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

    // ── the screens that did not ask yet ──

    @Test fun aHiddenListHandsOnNothingAndAPlainOneItsAddress() {
        val hidden = ConfigShareService.subscriptionShareItems(listOf(entry(hide = true))).single()
        assertNull(hidden.sharePayload())
        val shown = ConfigShareService.subscriptionShareItems(listOf(entry(hide = null))).single()
        assertEquals(url, shown.sharePayload())
        val encrypted = ConfigShareService.subscriptionShareItems(listOf(entry(hide = null, origin = "olcrtc://crypt1/blob"))).single()
        assertEquals("olcrtc://crypt1/blob", encrypted.sharePayload())
    }

    @Test fun aHiddenListsAddressIsNeverPrintedNorRevealed() {
        val said = "Details hidden by the provider"
        assertEquals(said, pkSubscriptionSourceLine(url, hidden = true))
        assertEquals(said, pkSubscriptionSourceLine(url, hidden = true, revealed = true))
        assertEquals(said, pkSubscriptionSourceLine(url, hidden = true, hiddenText = said))
        assertEquals("Лишнее", pkSubscriptionSourceLine(url, hidden = true, hiddenText = "Лишнее"))
        // Plain, encrypted and admin-revealed lists read as they did.
        assertEquals("example.test", pkSubscriptionSourceLine(url))
        assertEquals("Encrypted link", pkSubscriptionSourceLine(url, originLink = "olcrtc://crypt1/blob"))
        assertEquals("Encrypted link", pkSubscriptionSourceLine(url, originLink = "olcrtc://crypt1/blob", hidden = true, revealed = true))
        assertTrue("example.test" in pkSubscriptionSourceLine(url, revealed = true))
    }

    @Test fun anUnnamedHiddenListIsNotCalledEncryptedNorNamedByItsHost() {
        val words = ListWords()
        fun title(sub: SubscriptionMetadata?, origin: String? = null, listUrl: String = url) =
            RefusedList(subscriptionUrl = listUrl, subscriptionOriginLink = origin, subscription = sub).subscriptionTitle(words)
        // A plain "Server list": its host stays unsaid, and it is not "encrypted".
        assertEquals("Server list", title(SubscriptionMetadata(hideSettings = true)))
        assertEquals("Encrypted list", title(SubscriptionMetadata(hideSettings = true), origin = "olcrtc://crypt1/blob"))
        assertEquals("Encrypted list", title(null, origin = "olcrtc://crypt1/blob"))
        assertEquals("example.test", title(null))
        // A name the host gave is its own, hidden or not.
        assertEquals("Lab", title(SubscriptionMetadata(name = "Lab", hideSettings = true)))
    }

    @Test fun aServerWhoseListsHostSentHideSettingsOffersNoDetailEvenToAnAdmin() {
        fun item(hide: Boolean?, origin: String? = null, listUrl: String? = url) = LocationItem(
            storageId = "a",
            fullName = "Alpha",
            config = config,
            subscriptionUrl = listUrl,
            subscriptionOriginLink = origin,
            metadata = LocationMetadata(subscription = SubscriptionMetadata(hideSettings = hide))
        )
        assertTrue(item(hide = null).offersServerDetail(admin = true))
        assertFalse(item(hide = null).offersServerDetail(admin = false))
        assertFalse(item(hide = true).offersServerDetail(admin = true))
        assertTrue(item(hide = true).hiddenBySeller())
        assertFalse(item(hide = null).hiddenBySeller())
        // An encrypted list's server opens for the admin gate as it did; with
        // `hide-settings` on top it does not.
        assertTrue(item(hide = null, origin = "olcrtc://crypt1/blob").offersServerDetail(admin = true))
        assertFalse(item(hide = true, origin = "olcrtc://crypt1/blob").offersServerDetail(admin = true))
        // A server added by hand belongs to no list.
        assertTrue(item(hide = null, listUrl = null).offersServerDetail(admin = true))
        // A server that is not there offers none (the editor's route asks this too).
        assertFalse((null as LocationItem?).offersServerDetail(admin = true))
    }
}
