package org.olcbox.app.data.model

import kotlinx.serialization.json.Json
import org.olcbox.app.net.ListedSets
import org.olcbox.app.net.ReadySets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** How a provider's routing plan is combined with the user's own, and how it is kept with the list. */
class ProviderRoutingPlanTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun theModeIsReplacedOnlyWhenThePlanNamesOne() {
        val own = RoutingSettings(mode = RoutingMode.BypassChina)
        assertEquals(RoutingMode.BypassRussia, own.withProviderPlan(ProviderRoutingPlan(mode = RoutingMode.BypassRussia), on = true).mode)
        assertEquals(RoutingMode.BypassChina, own.withProviderPlan(ProviderRoutingPlan(direct = listOf("a.example")), on = true).mode)
    }

    @Test fun theUsersOwnRulesStayFirstAndWinInBothLists() {
        val own = RoutingSettings(directRules = listOf("mine.example", "both.example"), tunnelRules = listOf("tunnel.example"))
        val plan = ProviderRoutingPlan(
            direct = listOf("tunnel.example", "new-direct.example", "mine.example"),
            tunnel = listOf("both.example", "new-tunnel.example", "new-tunnel.example")
        )
        val got = own.withProviderPlan(plan, on = true)
        assertEquals(listOf("mine.example", "both.example", "new-direct.example"), got.directRules)
        assertEquals(listOf("tunnel.example", "new-tunnel.example"), got.tunnelRules)
    }

    @Test fun nothingElseOfTheSettingsChanges() {
        val own = RoutingSettings(verboseDebugLogs = true, olcrtcChromeDtls = true, killSwitch = true)
        val got = own.withProviderPlan(ProviderRoutingPlan(mode = RoutingMode.BlockedOnly, direct = listOf("a.example")), on = true)
        assertTrue(got.verboseDebugLogs && got.olcrtcChromeDtls && got.killSwitch)
    }

    @Test fun aPlanTheUserSwitchedOffChangesNothing() {
        val own = RoutingSettings(directRules = listOf("mine.example"))
        val plan = ProviderRoutingPlan(mode = RoutingMode.BypassIran, direct = listOf("a.example"), tunnel = listOf("b.example"))
        assertEquals(own, own.withProviderPlan(plan, on = false))
    }

    @Test fun noPlanChangesNothing() {
        val own = RoutingSettings(mode = RoutingMode.BypassIran, tunnelRules = listOf("a.example"))
        assertEquals(own, own.withProviderPlan(null, on = true))
    }

    @Test fun aModeThePlatformDoesNotOfferIsNotTakenAndTheRulesStillAre() {
        val own = RoutingSettings(mode = RoutingMode.BypassRussia)
        val plan = ProviderRoutingPlan(mode = RoutingMode.BlockedOnly, direct = listOf("a.example"))
        val got = own.withProviderPlan(plan, on = true, offered = RoutingMode.entries - RoutingMode.BlockedOnly)
        assertEquals(RoutingMode.BypassRussia, got.mode)
        assertEquals(listOf("a.example"), got.directRules)
    }

    private val listUrl = "https://provider.example/list"

    private fun server(plan: ProviderRoutingPlan?) = LocationEntry(
        storageId = "s1",
        subscriptionUrl = listUrl,
        metadata = LocationMetadata(subscription = SubscriptionMetadata(name = "Lab", routing = plan))
    )

    @Test fun aTunnelStartsWithTheUsersRoutingAndThePlanOfTheServersList() {
        val plan = ProviderRoutingPlan(mode = RoutingMode.BypassIran, direct = listOf("a.example"))
        val bundle = LocationBundleV4(routing = RoutingSettings(tunnelRules = listOf("mine.example")))
        val got = bundle.tunnelRouting(server(plan))
        assertEquals(RoutingMode.BypassIran, got.mode)
        assertEquals(listOf("a.example"), got.directRules)
        assertEquals(listOf("mine.example"), got.tunnelRules)
        // What is shown and saved stays the user's own.
        assertEquals(RoutingMode.Global, bundle.routing.mode)
    }

    @Test fun aListTheUserSwitchedOffStartsWithTheUsersRoutingAlone() {
        val plan = ProviderRoutingPlan(mode = RoutingMode.BypassIran, direct = listOf("a.example"))
        val bundle = LocationBundleV4(settings = SubscriptionSettings().withProviderRouting(listUrl, on = false))
        assertEquals(bundle.routing, bundle.tunnelRouting(server(plan)))
    }

    @Test fun aServerWithNoListOrNoPlanStartsWithTheUsersRoutingAlone() {
        val bundle = LocationBundleV4(routing = RoutingSettings(mode = RoutingMode.BypassChina))
        assertEquals(bundle.routing, bundle.tunnelRouting(null))
        assertEquals(bundle.routing, bundle.tunnelRouting(server(null)))
        assertEquals(bundle.routing, bundle.tunnelRouting(server(ProviderRoutingPlan())))
        assertNull(server(ProviderRoutingPlan()).providerRoutingPlan())
    }

    @Test fun theLogSaysWhatThePlanDidToTheStart() {
        val plan = ProviderRoutingPlan(mode = RoutingMode.BypassIran, direct = listOf("a.example", "mine.example"), tunnel = listOf("b.example"), dropped = 4)
        val bundle = LocationBundleV4(routing = RoutingSettings(directRules = listOf("mine.example")))
        val started = bundle.tunnelRouting(server(plan))
        assertEquals(
            "The list's routing plan: Iran and local network direct; 1 direct and 1 tunnel rules added; 4 of its items are not carried",
            bundle.providerRoutingLogLine(server(plan), started)
        )
    }

    @Test fun theLogSaysAModeThisPlatformDoesNotOfferStayed() {
        val plan = ProviderRoutingPlan(mode = RoutingMode.BlockedOnly)
        val bundle = LocationBundleV4()
        val started = bundle.tunnelRouting(server(plan), offered = RoutingMode.entries - RoutingMode.BlockedOnly)
        assertEquals(
            "The list's routing plan: Only blocked sites through the tunnel (not offered here, the mode stays); 0 direct and 0 tunnel rules added",
            bundle.providerRoutingLogLine(server(plan), started)
        )
    }

    @Test fun theLogSaysASwitchedOffPlanAndNothingOfAListWithNone() {
        val plan = ProviderRoutingPlan(direct = listOf("a.example"))
        val off = LocationBundleV4(settings = SubscriptionSettings().withProviderRouting(listUrl, on = false))
        assertEquals("The list's routing plan is switched off for this list", off.providerRoutingLogLine(server(plan), off.tunnelRouting(server(plan))))
        val bundle = LocationBundleV4()
        assertNull(bundle.providerRoutingLogLine(server(null), bundle.routing))
        assertNull(bundle.providerRoutingLogLine(null, bundle.routing))
        assertEquals(
            "The list's routing plan: no mode of its own; 1 direct and 0 tunnel rules added",
            bundle.providerRoutingLogLine(server(plan), bundle.tunnelRouting(server(plan)))
        )
    }

    private val sets = ProviderSets(block = listOf("geosite:ads"), tunnel = listOf("geosite:video"), direct = listOf("geoip:home"))
    private val every = RouteStep.entries.toSet()
    private val ready = ReadySets("key", names = every, addresses = every, carried = 3)

    /** Until its sets are here a start takes the rest of the plan, and "only what it names" waits for them. */
    @Test fun thePlansSetsAndBlocksReachTheStart() {
        val plan = ProviderRoutingPlan(direct = listOf("a.example"), block = listOf("bad.example"), sets = sets, onlyListed = true)
        val own = RoutingSettings(mode = RoutingMode.BypassRussia, directRules = listOf("mine.example"), tunnelRules = listOf("192.0.2.1"))
        val before = own.withProviderPlan(plan, on = true)
        assertEquals(RoutingMode.BypassRussia, before.mode)
        assertEquals(ListedSets(block = listOf("bad.example"), ownRules = setOf("mine.example", "192.0.2.1/32")), before.listed)
        val with = own.withProviderPlan(plan, on = true, ready = ready)
        // The mode sends what nobody names through the tunnel, which is what such a profile does not want.
        assertEquals(RoutingMode.Global, with.mode)
        assertTrue(with.needsRules)
        assertEquals(true, with.listed?.onlyListed)
        assertEquals(ready, with.listed?.ready)
        assertNull(own.withProviderPlan(plan, on = false, ready = ready).listed)
    }

    @Test fun onlyWhatAPlanNamesNeedsNoSetsWhenItNamesPlainRulesAlone() {
        val plain = ProviderRoutingPlan(tunnel = listOf("video.example"), onlyListed = true)
        assertEquals(true, plain.listed(null)?.onlyListed)
        // The sets are here, and nothing of what was to be tunnelled is among them.
        val direct = ReadySets("key", names = setOf(RouteStep.Direct), addresses = emptySet(), wholeTunnel = false)
        assertEquals(false, ProviderRoutingPlan(sets = sets, onlyListed = true).listed(direct)?.onlyListed)
        // One of several is not among them: what it names must not go straight out.
        assertEquals(false, ProviderRoutingPlan(sets = sets, onlyListed = true).listed(ready.copy(wholeTunnel = false))?.onlyListed)
        assertNull(ProviderRoutingPlan(mode = RoutingMode.BypassRussia).listed(null))
    }

    /** The user's own rules win over a list's of one kind alone too: it is said whose each is. */
    @Test fun aPlansRulesOfOneKindAreTheListsToo() {
        val own = RoutingSettings(tunnelRules = listOf("mail.a.example"))
        val started = own.withProviderPlan(ProviderRoutingPlan(direct = listOf("a.example")), on = true)
        assertEquals(setOf("mail.a.example"), started.listed?.ownRules)
        assertEquals(true, started.listed?.addsNothing)
    }

    @Test fun whatAStartTakesFromAPlansSetsIsNeverStored() {
        val started = RoutingSettings().withProviderPlan(ProviderRoutingPlan(sets = sets), on = true, ready = ready)
        assertNotNull(started.listed)
        val stored = json.encodeToString(RoutingSettings.serializer(), started)
        assertNull(json.decodeFromString(RoutingSettings.serializer(), stored).listed)
        assertTrue("listed" !in stored, stored)
    }

    @Test fun theStartIsAskedForTheSetsOfTheServersOwnList() {
        val asked = mutableListOf<ProviderSets?>()
        val bundle = LocationBundleV4()
        val got = bundle.tunnelRouting(server(ProviderRoutingPlan(sets = sets)), ready = { asked += it; ready })
        assertEquals(listOf<ProviderSets?>(sets), asked)
        assertEquals("key", got.listed?.fileKey)
    }

    /** Counts alone: a list that hides its settings hides which sets it names and where they come from. */
    @Test fun theLogCountsThePlansSetsAndNamesNone() {
        val named = ProviderRoutingPlan(
            block = listOf("bad.example"), sets = sets.copy(namesUrl = "https://files.example/geosite.dat"), onlyListed = true
        )
        val bundle = LocationBundleV4()
        assertEquals(
            "The list's routing plan: no mode of its own; 0 direct and 0 tunnel rules added; 1 rules block; " +
                "its 3 sets are not downloaded yet and are left out of this start",
            bundle.providerRoutingLogLine(server(named), bundle.tunnelRouting(server(named)))
        )
        val started = bundle.tunnelRouting(server(named), ready = { ready })
        assertEquals(
            "The list's routing plan: only what it names through the tunnel; 0 direct and 0 tunnel rules added; 1 rules block; 3 of its 3 sets in use",
            bundle.providerRoutingLogLine(server(named), started)
        )
        for (line in listOf(bundle.providerRoutingLogLine(server(named), started), started.logSummary())) {
            for (secret in listOf("ads", "video", "home", "files.example", "bad.example", "geosite")) assertTrue(secret !in line.orEmpty(), "$secret in $line")
        }
    }

    @Test fun whatIsStoredOfThePlansSetsIsReadBackBounded() {
        val plan = ProviderRoutingPlan(
            sets = ProviderSets(
                namesUrl = "http://files.example/geosite.dat", updated = -1,
                block = List(150) { "geosite:s$it" }, tunnel = listOf("GeoSite:Video", "geosite:video", "nonsense", "domain:two.labels")
            ),
            order = listOf(RouteStep.Direct, RouteStep.Direct, RouteStep.Block),
            block = List(150) { "d$it.example" }
        ).normalized()
        assertEquals(ProviderSets.DEFAULT_NAMES_URL, plan.sets?.namesUrl)
        assertNull(plan.sets?.updated)
        assertEquals(ProviderSets.MAX_ITEMS, plan.sets?.block?.size)
        assertEquals(listOf("geosite:video"), plan.sets?.tunnel)
        assertNull(plan.order)
        assertEquals(ProviderRoutingPlan.MAX_RULES, plan.block.size)
        assertNull(ProviderRoutingPlan(sets = ProviderSets(), dropped = 1).normalized().sets)
        assertEquals(listOf(RouteStep.Direct, RouteStep.Tunnel, RouteStep.Block), plan.copy(order = RouteStep.entries.reversed()).normalized().order)
    }

    @Test fun aPlanRoundTripsInTheListsMetadata() {
        val plan = ProviderRoutingPlan(
            mode = RoutingMode.BypassRussia, direct = listOf("a.example"), tunnel = listOf("203.0.113.0/24"), dropped = 3,
            block = listOf("bad.example"), sets = sets.copy(updated = 7), order = RouteStep.entries.reversed(), onlyListed = true
        )
        val metadata = SubscriptionMetadata(name = "Lab", routing = plan)
        val read = json.decodeFromString(SubscriptionMetadata.serializer(), json.encodeToString(SubscriptionMetadata.serializer(), metadata))
        assertEquals(plan, read.routing)
        assertEquals(plan, read.normalized().routing)
        assertTrue(!read.isEmpty())
    }

    @Test fun metadataStoredBeforeTheFieldExistedStillReads() {
        val read = json.decodeFromString(SubscriptionMetadata.serializer(), """{"name":"Lab","hide_settings":true}""")
        assertNull(read.routing)
        assertEquals("Lab", read.name)
    }

    @Test fun aPlanThatAsksForNothingIsNotKept() {
        val metadata = SubscriptionMetadata(routing = ProviderRoutingPlan()).normalized()
        assertNull(metadata.routing)
        assertTrue(metadata.isEmpty())
    }

    @Test fun aPlanAloneKeepsTheMetadataFromBeingEmpty() {
        assertTrue(!SubscriptionMetadata(routing = ProviderRoutingPlan(dropped = 1)).isEmpty())
    }

    @Test fun aPlanStoredWithMoreRulesThanTheCapIsCutToIt() {
        val many = List(150) { "d$it.example" }
        val plan = ProviderRoutingPlan(direct = many, dropped = -4).normalized()
        assertEquals(ProviderRoutingPlan.MAX_RULES, plan.direct.size)
        assertEquals(0, plan.dropped)
    }
}
