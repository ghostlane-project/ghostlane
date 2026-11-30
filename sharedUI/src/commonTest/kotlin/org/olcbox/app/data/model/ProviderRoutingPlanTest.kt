package org.olcbox.app.data.model

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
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

    @Test fun aPlanRoundTripsInTheListsMetadata() {
        val plan = ProviderRoutingPlan(mode = RoutingMode.BypassRussia, direct = listOf("a.example"), tunnel = listOf("203.0.113.0/24"), dropped = 3)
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
