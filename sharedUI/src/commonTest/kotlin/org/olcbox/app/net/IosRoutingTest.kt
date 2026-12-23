package org.olcbox.app.net

import kotlinx.coroutines.test.runTest
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.ProviderRoutingPlan
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosRoutingTest {
    /** What a room's rules open with. */
    private val local = XrayConfig.PRIVATE_RANGES.joinToString("") { "$it\n" }

    private val url = "https://provider.example/list"
    private fun server(plan: ProviderRoutingPlan? = null) = LocationEntry(
        storageId = "selected",
        subscriptionUrl = url,
        metadata = LocationMetadata(subscription = SubscriptionMetadata(routing = plan))
    )

    @Test fun theProviderAndPersonalRulesReachBothEngines() = runTest {
        val own = RoutingSettings(tunnelRules = listOf("private.example"), killSwitch = true)
        val bundle = LocationBundleV4(routing = own)
        val entry = server(ProviderRoutingPlan(
            direct = listOf("direct.example", "private.example", "192.0.2.0/24"),
            tunnel = listOf("via.example")
        ))
        val routing = IosRouting(bundle, entry)
        assertNull(routing.geodata())
        assertTrue(routing.settings.killSwitch)
        assertEquals(listOf("private.example", "via.example"), routing.settings.tunnelRules)
        assertEquals(listOf("direct.example", "192.0.2.0/24"), routing.settings.directRules)
        val config = XrayConfig.buildIosCore(
            IosCoreFixtures.spec(IosCoreLine.RealityVision), IosCoreFixtures.login, routing.rules
        )
        assertTrue(RoutingDefaults.DIRECT_DNS_PLACEHOLDER in config)
        assertTrue("domain:direct.example" in config && "domain:via.example" in config)
        // What rides the line is asked first: a name of it may stand under one that goes straight out.
        assertEquals(
            local + "[proxy]\ndomain:private.example\ndomain:via.example\n[direct]\ndomain:direct.example\n192.0.2.0/24\n",
            OlcrtcDirectRules.forRouting(routing.rules)
        )

        val off = bundle.copy(settings = bundle.settings.withProviderRouting(url, on = false))
        val disabled = IosRouting(off, entry)
        assertEquals(own, disabled.settings)
        assertEquals(Routing.Global, IosCore.effective(disabled.rules))
        assertEquals(OlcrtcDirectRules.NONE, OlcrtcDirectRules.forRouting(disabled.rules))
    }

    @Test fun eachBypassLoadsItsOwnInlineLists() = runTest {
        for (mode in listOf(RoutingMode.BypassRussia, RoutingMode.BypassIran, RoutingMode.BypassChina)) {
            val routing = IosRouting(LocationBundleV4(), server(ProviderRoutingPlan(mode = mode)))
            val region = requireNotNull(mode.region)
            assertEquals(Routing.Policy.Bypass(region), routing.rules.policy)
            val lists = requireNotNull(routing.geodata())
            assertTrue("domain:$region" in lists.domains)
            assertTrue(lists.cidrs.isNotEmpty())
            assertTrue("domain:$region" in OlcrtcDirectRules.forRouting(routing.rules).lines())
        }
    }

    /** The extension reads the sets from the folder it is told of; a room takes the plain rules alone, in their order. */
    @Test fun aListsSetsReachTheCoreOfTheExtension() = runTest {
        val sets = ProviderSets(block = listOf("geosite:ads"), tunnel = listOf("geosite:video"))
        val entry = server(ProviderRoutingPlan(direct = listOf("direct.example"), block = listOf("bad.example"), sets = sets, onlyListed = true))
        val ready = ReadySets("key", names = setOf(RouteStep.Block, RouteStep.Tunnel), addresses = emptySet())
        val routing = IosRouting(LocationBundleV4(), entry) { asked -> ready.takeIf { asked == sets } }
        assertEquals("key", (routing.rules as Routing.RuleBased).listed?.fileKey)
        val config = XrayConfig.buildIosCore(IosCoreFixtures.spec(IosCoreLine.RealityVision), IosCoreFixtures.login, routing.rules)
        for (named in listOf("ext:listed.dat:block", "ext:listed.dat:tunnel", "domain:bad.example")) assertTrue(named in config, named)
        assertEquals(local + "[block]\ndomain:bad.example\n[direct]\ndomain:direct.example\n", OlcrtcDirectRules.forRouting(routing.rules))
        val before = XrayConfig.buildIosCore(
            IosCoreFixtures.spec(IosCoreLine.RealityVision), IosCoreFixtures.login, IosRouting(LocationBundleV4(), entry).rules
        )
        assertFalse("listed.dat" in before)
    }

    /** The mode a provider asks for and the user's own, on a server and in a room. */
    @Test fun onlyBlockedSitesIsAModeOfTheIPhone() = runTest {
        val entry = server(ProviderRoutingPlan(mode = RoutingMode.BlockedOnly, direct = listOf("direct.example")))
        val routing = IosRouting(LocationBundleV4(routing = RoutingSettings(mode = RoutingMode.BypassIran)), entry)
        assertEquals(RoutingMode.BlockedOnly, routing.settings.mode)
        assertEquals(listOf("direct.example"), routing.settings.directRules)
        assertEquals(null, routing.geodata())
        val config = XrayConfig.buildIosCore(
            IosCoreFixtures.spec(IosCoreLine.RealityVision), IosCoreFixtures.login, routing.rules, refilterDat = true
        )
        for (named in listOf("ext:refilter.dat:domains", "ext:refilter.dat:ips", "domain:direct.example")) assertTrue(named in config, named)
        // The extension puts the network's resolver in the placeholder's place.
        assertTrue(RoutingDefaults.DIRECT_DNS_PLACEHOLDER in config)
        // A room has no core to read the list: it carries what no rule claims.
        assertEquals(local + "domain:direct.example\n", OlcrtcDirectRules.forRouting(routing.rules))
        val own = IosRouting(LocationBundleV4(routing = RoutingSettings(mode = RoutingMode.BlockedOnly)), server())
        assertEquals(Routing.Policy.BlockedOnly, (own.rules as Routing.RuleBased).policy)
    }
}
