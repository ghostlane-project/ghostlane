package org.olcbox.app.ui.components

import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.ProviderRoutingPlan
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.model.tunnelRouting
import org.olcbox.app.net.IosRouting
import org.olcbox.app.net.ReadySets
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

    @Test fun theIphoneCardShowsTheModeTheTunnelWillUse() {
        val bundle = LocationBundleV4(routing = RoutingSettings(mode = RoutingMode.BypassRussia))
        for (mode in RoutingMode.entries) {
            val entry = server(plan.copy(mode = mode))
            val card = assertNotNull(bundle.providerRoutingCard(entry, IosRouting.modes))
            assertEquals(mode == RoutingMode.BlockedOnly, card.modeNotOffered)
            assertEquals(IosRouting(bundle, entry).settings.mode, card.modeInForce(bundle.routing.mode))
        }
    }

    @Test fun aServerWithNoListGivesNoCard() {
        val bundle = LocationBundleV4()
        assertNull(bundle.providerRoutingCard(null, all))
        assertNull(bundle.providerRoutingCard(server(plan, url = null), all))
        assertNull(bundle.providerRoutingCard(server(plan, url = "  "), all))
    }

    @Test fun aListThatKeptNoPlanGivesNoCard() {
        val bundle = LocationBundleV4()
        assertNull(bundle.providerRoutingCard(server(null), all))
        assertNull(bundle.providerRoutingCard(server(ProviderRoutingPlan()), all))
    }

    @Test fun theCountsAreWhatAStartAddsToTheUsersOwnRules() {
        val bundle = LocationBundleV4(routing = RoutingSettings(directRules = listOf("mine.example")))
        val card = assertNotNull(bundle.providerRoutingCard(server(plan), all))
        val started = bundle.tunnelRouting(server(plan))
        assertEquals(started.directRules.size - bundle.routing.directRules.size, card.direct)
        assertEquals(started.tunnelRules.size - bundle.routing.tunnelRules.size, card.tunnel)
        assertEquals(2, card.direct)
        assertEquals(1, card.tunnel)
        assertEquals(2, card.dropped)
    }

    @Test fun aRuleTheUserSendsTheOtherWayIsNotCounted() {
        val bundle = LocationBundleV4(routing = RoutingSettings(tunnelRules = listOf("a.example"), directRules = listOf("c.example")))
        val card = assertNotNull(bundle.providerRoutingCard(server(plan), all))
        assertEquals(1, card.direct)
        assertEquals(0, card.tunnel)
        val started = bundle.tunnelRouting(server(plan))
        assertEquals(started.directRules.size - 1, card.direct)
    }

    @Test fun theModeIsShownOnlyWhereThePlatformOffersIt() {
        val bundle = LocationBundleV4()
        val offered = bundle.providerRoutingCard(server(plan), all)
        assertEquals(RoutingMode.BypassIran, offered?.mode)
        assertFalse(offered?.modeNotOffered == true)
        val notOffered = bundle.providerRoutingCard(server(plan), all - RoutingMode.BypassIran)
        assertNull(notOffered?.mode)
        assertTrue(notOffered?.modeNotOffered == true)
    }

    @Test fun aPlanThatNamesNoModeNeitherShowsOneNorSaysItIsNotOffered() {
        val card = assertNotNull(LocationBundleV4().providerRoutingCard(server(ProviderRoutingPlan(direct = listOf("a.example"))), all))
        assertNull(card.mode)
        assertFalse(card.modeNotOffered)
    }

    @Test fun theModeInForceIsTheListsOnlyWhileItsCardIsOnAndNamesOne() {
        val on = assertNotNull(LocationBundleV4().providerRoutingCard(server(plan), all))
        assertEquals(RoutingMode.BypassIran, on.modeInForce(RoutingMode.Global))
        assertEquals(RoutingMode.Global, on.copy(on = false).modeInForce(RoutingMode.Global))
        assertEquals(RoutingMode.BypassChina, on.copy(mode = null).modeInForce(RoutingMode.BypassChina))
        val none: ProviderRoutingCard? = null
        assertEquals(RoutingMode.BypassRussia, none.modeInForce(RoutingMode.BypassRussia))
    }

    @Test fun theSwitchIsTheUsersOwnForThisList() {
        assertTrue(assertNotNull(LocationBundleV4().providerRoutingCard(server(plan), all)).on)
        val off = LocationBundleV4(settings = SubscriptionSettings().withProviderRouting(listUrl, on = false))
        assertFalse(assertNotNull(off.providerRoutingCard(server(plan), all)).on)
        val other = LocationBundleV4(settings = SubscriptionSettings().withProviderRouting("https://other.example/x", on = false))
        assertTrue(assertNotNull(other.providerRoutingCard(server(plan), all)).on)
    }

    @Test fun theCardNamesTheListAsTheAppShowsItElsewhere() {
        val card = assertNotNull(LocationBundleV4().providerRoutingCard(server(plan, name = "Lab"), all))
        assertEquals("Lab", card.listName)
        val unnamed = assertNotNull(LocationBundleV4().providerRoutingCard(server(plan, name = null), all))
        assertEquals("provider.example", unnamed.listName)
    }

    @Test fun aListWithHiddenSettingsNeverShowsItsAddress() {
        val bundle = LocationBundleV4()
        val hidden = assertNotNull(bundle.providerRoutingCard(server(plan, name = null, hide = true), all))
        assertEquals("Server list", hidden.listName)
        val encrypted = assertNotNull(bundle.providerRoutingCard(server(plan, name = null, originLink = "happ://crypt5/x"), all))
        assertEquals("Encrypted list", encrypted.listName)
        val crypt = assertNotNull(bundle.providerRoutingCard(server(plan, name = null, url = "https://provider.example/x?crypt=1"), all))
        assertEquals("Encrypted list", crypt.listName)
        listOf(hidden, encrypted, crypt).forEach { assertFalse("provider.example" in it.listName) }
    }

    /** In numbers alone, whether the list hides its settings or not: the card has no place for a set's name. */
    @Test fun theCardSaysHowFarTheSetsAreHere() {
        val sets = ProviderSets(block = listOf("geosite:ads"), tunnel = listOf("geosite:video"), direct = listOf("geoip:home"))
        val named = ProviderRoutingPlan(sets = sets, block = listOf("bad.example"), onlyListed = true)
        val bundle = LocationBundleV4(routing = RoutingSettings(mode = RoutingMode.BypassRussia))
        val waiting = assertNotNull(bundle.providerRoutingCard(server(named), all))
        assertEquals(ProviderRoutingCard.Sets.Waiting(3), waiting.sets)
        assertEquals(1, waiting.blocked)
        assertFalse(waiting.onlyListed || waiting.tunnelsOnlyListed())
        val ready = ReadySets("key", names = setOf(RouteStep.Tunnel), addresses = emptySet(), carried = 2, missing = 1)
        val here = assertNotNull(bundle.providerRoutingCard(server(named), all, ready = { ready }))
        assertEquals(ProviderRoutingCard.Sets.Ready(carried = 2, missing = 1), here.sets)
        assertTrue(here.onlyListed && here.tunnelsOnlyListed())
        assertFalse(here.copy(on = false).tunnelsOnlyListed())
        assertNull(assertNotNull(bundle.providerRoutingCard(server(plan), all)).sets)
    }

    /** Closed, the card says one thing: what is wrong or still on its way before what it adds. */
    @Test fun theClosedCardSaysTheOneThingThatMatters() {
        val card = ProviderRoutingCard(
            listName = "Lab", mode = null, modeNotOffered = false, direct = 2, tunnel = 1, dropped = 3, on = true, blocked = 4,
            sets = ProviderRoutingCard.Sets.Ready(carried = 5, missing = 1)
        )
        assertEquals(ProviderRoutingCard.Headline.Adds(12), card.headline)
        assertEquals(ProviderRoutingCard.Headline.OnlyListed, card.copy(onlyListed = true).headline)
        val waiting = card.copy(sets = ProviderRoutingCard.Sets.Waiting(6), onlyListed = true)
        assertEquals(ProviderRoutingCard.Headline.Waiting(6), waiting.headline)
        assertEquals(ProviderRoutingCard.Headline.ModeNotOffered, waiting.copy(modeNotOffered = true).headline)
        val modeAlone = card.copy(mode = RoutingMode.BypassIran, direct = 0, tunnel = 0, blocked = 0, dropped = 0, sets = null)
        assertEquals(ProviderRoutingCard.Headline.ModeAlone, modeAlone.headline)
        assertTrue(modeAlone.counts().isEmpty(), "nothing to open")
    }

    @Test fun theNumbersBehindItLeaveOutWhatIsNothing() {
        val card = ProviderRoutingCard(
            listName = "Lab", mode = null, modeNotOffered = false, direct = 2, tunnel = 0, dropped = 3, on = true,
            sets = ProviderRoutingCard.Sets.Ready(carried = 5, missing = 1)
        )
        assertEquals(
            listOf(
                ProviderRoutingCard.Count.Direct to 2, ProviderRoutingCard.Count.Sets to 5,
                ProviderRoutingCard.Count.SetsMissing to 1, ProviderRoutingCard.Count.Dropped to 3
            ),
            card.counts()
        )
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
            bundle.providerRoutingCard(entry, all),
            item.providerRoutingCard(bundle.routing, bundle.settings, all)
        )
        val none: LocationItem? = null
        assertNull(none.providerRoutingCard(bundle.routing, bundle.settings, all))
    }
}
