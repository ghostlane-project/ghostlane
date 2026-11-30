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
