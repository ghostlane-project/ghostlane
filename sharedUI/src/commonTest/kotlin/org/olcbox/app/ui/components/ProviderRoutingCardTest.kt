package org.olcbox.app.ui.components

import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.ProviderRoutingPlan
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.model.tunnelRouting
import org.olcbox.app.ui.features.locations.LocationItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the routing screen's provider card says: nothing where it should say nothing, and what a start takes where it speaks. */
class ProviderRoutingCardTest {
    private val listUrl = "https://provider.example/secret-token"
    private val all = RoutingMode.entries

    private fun server(
        plan: ProviderRoutingPlan?,
        name: String? = "Lab",
        url: String? = listUrl,
        hide: Boolean? = null,
        originLink: String? = null
    ) = LocationEntry(
        storageId = "s1",
        subscriptionUrl = url,
        subscriptionOriginLink = originLink,
        metadata = LocationMetadata(subscription = SubscriptionMetadata(name = name, routing = plan, hideSettings = hide))
    )

    private val plan = ProviderRoutingPlan(
        mode = RoutingMode.BypassIran,
        direct = listOf("a.example", "b.example"),
        tunnel = listOf("c.example"),
        dropped = 2
    )

    @Test fun theIphoneAnswerGivesNoCard() {
        assertNull(LocationBundleV4().providerRoutingCard(server(plan), all, followed = false))
    }

    @Test fun aServerWithNoListGivesNoCard() {
        val bundle = LocationBundleV4()
        assertNull(bundle.providerRoutingCard(null, all, followed = true))
        assertNull(bundle.providerRoutingCard(server(plan, url = null), all, followed = true))
        assertNull(bundle.providerRoutingCard(server(plan, url = "  "), all, followed = true))
    }

    @Test fun aListThatKeptNoPlanGivesNoCard() {
        val bundle = LocationBundleV4()
        assertNull(bundle.providerRoutingCard(server(null), all, followed = true))
        assertNull(bundle.providerRoutingCard(server(ProviderRoutingPlan()), all, followed = true))
    }

    @Test fun theCountsAreWhatAStartAddsToTheUsersOwnRules() {
        val bundle = LocationBundleV4(routing = RoutingSettings(directRules = listOf("mine.example")))
        val card = assertNotNull(bundle.providerRoutingCard(server(plan), all, followed = true))
        val started = bundle.tunnelRouting(server(plan))
        assertEquals(started.directRules.size - bundle.routing.directRules.size, card.direct)
        assertEquals(started.tunnelRules.size - bundle.routing.tunnelRules.size, card.tunnel)
        assertEquals(2, card.direct)
        assertEquals(1, card.tunnel)
        assertEquals(2, card.dropped)
    }

    @Test fun aRuleTheUserSendsTheOtherWayIsNotCounted() {
        val bundle = LocationBundleV4(routing = RoutingSettings(tunnelRules = listOf("a.example"), directRules = listOf("c.example")))
        val card = assertNotNull(bundle.providerRoutingCard(server(plan), all, followed = true))
        assertEquals(1, card.direct)
        assertEquals(0, card.tunnel)
        val started = bundle.tunnelRouting(server(plan))
        assertEquals(started.directRules.size - 1, card.direct)
    }

    @Test fun theModeIsShownOnlyWhereThePlatformOffersIt() {
        val bundle = LocationBundleV4()
        val offered = bundle.providerRoutingCard(server(plan), all, followed = true)
        assertEquals(RoutingMode.BypassIran, offered?.mode)
        assertFalse(offered?.modeNotOffered == true)
        val notOffered = bundle.providerRoutingCard(server(plan), all - RoutingMode.BypassIran, followed = true)
        assertNull(notOffered?.mode)
        assertTrue(notOffered?.modeNotOffered == true)
    }

    @Test fun aPlanThatNamesNoModeNeitherShowsOneNorSaysItIsNotOffered() {
        val card = assertNotNull(LocationBundleV4().providerRoutingCard(server(ProviderRoutingPlan(direct = listOf("a.example"))), all, followed = true))
        assertNull(card.mode)
        assertFalse(card.modeNotOffered)
    }

    @Test fun theModeInForceIsTheListsOnlyWhileItsCardIsOnAndNamesOne() {
        val on = assertNotNull(LocationBundleV4().providerRoutingCard(server(plan), all, followed = true))
        assertEquals(RoutingMode.BypassIran, on.modeInForce(RoutingMode.Global))
        assertEquals(RoutingMode.Global, on.copy(on = false).modeInForce(RoutingMode.Global))
        assertEquals(RoutingMode.BypassChina, on.copy(mode = null).modeInForce(RoutingMode.BypassChina))
        val none: ProviderRoutingCard? = null
        assertEquals(RoutingMode.BypassRussia, none.modeInForce(RoutingMode.BypassRussia))
    }

    @Test fun theSwitchIsTheUsersOwnForThisList() {
        assertTrue(assertNotNull(LocationBundleV4().providerRoutingCard(server(plan), all, followed = true)).on)
        val off = LocationBundleV4(settings = SubscriptionSettings().withProviderRouting(listUrl, on = false))
        assertFalse(assertNotNull(off.providerRoutingCard(server(plan), all, followed = true)).on)
        val other = LocationBundleV4(settings = SubscriptionSettings().withProviderRouting("https://other.example/x", on = false))
        assertTrue(assertNotNull(other.providerRoutingCard(server(plan), all, followed = true)).on)
    }

    @Test fun theCardNamesTheListAsTheAppShowsItElsewhere() {
        val card = assertNotNull(LocationBundleV4().providerRoutingCard(server(plan, name = "Lab"), all, followed = true))
        assertEquals("Lab", card.listName)
        val unnamed = assertNotNull(LocationBundleV4().providerRoutingCard(server(plan, name = null), all, followed = true))
        assertEquals("provider.example", unnamed.listName)
    }

    @Test fun aListWithHiddenSettingsNeverShowsItsAddress() {
        val bundle = LocationBundleV4()
        val hidden = assertNotNull(bundle.providerRoutingCard(server(plan, name = null, hide = true), all, followed = true))
        assertEquals("Server list", hidden.listName)
        val encrypted = assertNotNull(bundle.providerRoutingCard(server(plan, name = null, originLink = "happ://crypt5/x"), all, followed = true))
        assertEquals("Encrypted list", encrypted.listName)
        val crypt = assertNotNull(bundle.providerRoutingCard(server(plan, name = null, url = "https://provider.example/x?crypt=1"), all, followed = true))
        assertEquals("Encrypted list", crypt.listName)
        listOf(hidden, encrypted, crypt).forEach { assertFalse("provider.example" in it.listName) }
    }

    @Test fun theRowFormGivesTheSameCardAsTheEntryForm() {
        val entry = server(plan)
        val bundle = LocationBundleV4(routing = RoutingSettings(directRules = listOf("a.example")))
        val item = LocationItem(
            storageId = entry.storageId,
            fullName = "x",
            subscriptionUrl = entry.subscriptionUrl,
            metadata = entry.metadata
        )
        assertEquals(
            bundle.providerRoutingCard(entry, all, followed = true),
            item.providerRoutingCard(bundle.routing, bundle.settings, all, followed = true)
        )
        val none: LocationItem? = null
        assertNull(none.providerRoutingCard(bundle.routing, bundle.settings, all, followed = true))
    }
}
