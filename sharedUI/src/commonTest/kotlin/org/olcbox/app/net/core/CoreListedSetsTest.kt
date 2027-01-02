package org.olcbox.app.net.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.data.model.ProviderRoutingPlan
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.net.CustomRules
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.IosCoreFixtures
import org.olcbox.app.net.IosCoreLine
import org.olcbox.app.net.ListedSets
import org.olcbox.app.net.ReadySets
import org.olcbox.app.net.Routing
import org.olcbox.app.net.XrayGeodata
import org.olcbox.app.net.XrayRustSurface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What a server list's profile adds to the core's rules: the sets of its file,
 * what it blocks, its own order, and "only what it names". The user's own rules
 * are ahead of all of it.
 */
class CoreListedSetsTest {
    private val dns = DirectDns.Servers(listOf("10.20.30.40"))
    private val spec = IosCoreFixtures.spec(IosCoreLine.RealityVision)
    private val every = RouteStep.entries.toSet()
    private val ready = ReadySets("key", names = every, addresses = setOf(RouteStep.Tunnel))

    private fun text(
        listed: ListedSets?,
        policy: Routing.Policy = Routing.Policy.Tunnel,
        direct: List<String> = emptyList(),
        tunnel: List<String> = emptyList(),
        lists: XrayGeodata.Lists? = null
    ) = CoreConfig.build(
        spec, CoreFixtures.login, Routing.Rules("/unused", dns, policy, CustomRules.of(direct, tunnel), listed = listed),
        geodata = lists, refilterDat = policy == Routing.Policy.BlockedOnly
    )

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun JsonObject.tags() = getValue("outbounds").jsonArray.map { it.jsonObject.getValue("tag").jsonPrimitive.content }
    private fun JsonObject.strategy() = getValue("routing").jsonObject.getValue("domainStrategy").jsonPrimitive.content

    /** Every rule behind the queries' and the local network's: `outbound: what it matches`. */
    private fun JsonObject.steps(): List<String> = getValue("routing").jsonObject.getValue("rules").jsonArray.drop(3).map { rule ->
        fun values(key: String): List<JsonElement> = rule.jsonObject[key]?.jsonArray?.toList().orEmpty()
        rule.jsonObject.getValue("outboundTag").jsonPrimitive.content + ": " +
            (values("domain") + values("ip")).joinToString(" ") { it.jsonPrimitive.content }
    }

    @Test fun theStepsStandInTheOrderBlockTunnelDirect() {
        val config = json(text(ListedSets(block = listOf("bad.example", "203.0.113.0/24"), ready = ready), direct = listOf("a.example"), tunnel = listOf("b.example")))
        assertEquals(
            listOf(
                "block: domain:bad.example", "block: 203.0.113.0/24", "block: ext:listed.dat:block",
                "out: domain:b.example", "out: ext:listed.dat:tunnel", "out: ext:listed.dat:tunnel-ip",
                "direct: domain:a.example", "direct: ext:listed.dat:direct"
            ),
            config.steps()
        )
        assertEquals(listOf("out", "direct", "block", "dns-out"), config.tags())
        // Everything else rides the line, and no name is resolved to try an address rule.
        assertEquals("AsIs", config.strategy())
        assertEquals(emptyList<String>(), XrayRustSurface.violations(config))
    }

    /** Plain rules of two steps too: a name of one may stand under a name of the other. */
    @Test fun aPlansPlainRulesAreAskedInItsOrder() {
        fun steps(plan: ProviderRoutingPlan) = json(text(plan.listed(null), direct = plan.direct, tunnel = plan.tunnel)).steps()
        val tunnelled = ProviderRoutingPlan(direct = listOf("a.example"), tunnel = listOf("x.a.example"))
        assertEquals(listOf("out: domain:x.a.example", "direct: domain:a.example"), steps(tunnelled))
        val kept = ProviderRoutingPlan(
            direct = listOf("bank.a.example"), tunnel = listOf("a.example"), order = listOf(RouteStep.Block, RouteStep.Direct, RouteStep.Tunnel)
        )
        assertEquals(listOf("direct: domain:bank.a.example", "out: domain:a.example"), steps(kept))
        // One of them alone stands behind the person's own, whichever way those go.
        val own = ListedSets(ownRules = setOf("bank.a.example"))
        assertEquals(
            listOf("out: domain:bank.a.example", "direct: domain:a.example"),
            json(text(own, direct = listOf("a.example"), tunnel = listOf("bank.a.example"))).steps()
        )
        // Through the line goes what goes there anyway: with nothing else said the session is as with no rule.
        val tunnel = Routing.Rules("/unused", dns, Routing.Policy.Tunnel, CustomRules.of(emptyList(), listOf("a.example")), listed = ListedSets())
        assertEquals(Routing.Global, CoreRouting.effective(tunnel))
    }

    @Test fun theUsersOwnRulesAreAheadOfWhatAListBlocks() {
        val listed = ListedSets(block = listOf("bad.example"), ready = ready, ownRules = setOf("mine.example", "192.0.2.0/24"))
        val config = json(text(listed, direct = listOf("mine.example", "a.example"), tunnel = listOf("192.0.2.0/24", "b.example")))
        assertEquals(
            listOf("direct: domain:mine.example", "out: 192.0.2.0/24", "block: domain:bad.example"),
            config.steps().take(3)
        )
        assertEquals(1, config.steps().count { "mine.example" in it })
        assertTrue("direct: domain:a.example" in config.steps() && "out: domain:b.example" in config.steps())
    }

    @Test fun theProfilesOwnOrderIsFollowed() {
        val order = listOf(RouteStep.Direct, RouteStep.Tunnel, RouteStep.Block)
        val config = json(text(ListedSets(order = order, ready = ready)))
        assertEquals(
            listOf("direct: ext:listed.dat:direct", "out: ext:listed.dat:tunnel", "out: ext:listed.dat:tunnel-ip", "block: ext:listed.dat:block"),
            config.steps()
        )
    }

    /** What the app asks its server, by the server ([CoreBlockedOnly.ASKED_NAMES]). */
    private val asked = listOf("out: full:cloudflare.com full:www.gstatic.com", "out: 1.1.1.1/32")

    /** What no rule names is resolved on the network and its address held to the rules; the last rule takes them all. */
    @Test fun onlyWhatTheListNamesRidesTheLine() {
        val config = json(text(ListedSets(ready = ready, onlyListed = true)))
        assertEquals(asked + "direct: 0.0.0.0/0 ::/0", config.steps().takeLast(3))
        assertEquals("IPIfNonMatch", config.strategy())
        assertEquals(emptyList<String>(), XrayRustSurface.violations(config))
    }

    @Test fun aRegionsListsStandInTheDirectStep() {
        val lists = XrayGeodata.Lists(domains = listOf("domain:ru"), cidrs = listOf("198.51.100.0/24"))
        val order = listOf(RouteStep.Direct, RouteStep.Block, RouteStep.Tunnel)
        val config = json(text(ListedSets(order = order, ready = ready), Routing.Policy.Bypass("ru"), lists = lists))
        assertEquals(
            listOf("direct: ext:listed.dat:direct", "direct: domain:ru", "direct: 198.51.100.0/24", "block: ext:listed.dat:block"),
            config.steps().take(4)
        )
    }

    @Test fun onlyBlockedSitesKeepsItsListInTheTunnelStep() {
        val config = json(text(ListedSets(ready = ready), Routing.Policy.BlockedOnly))
        assertEquals(
            listOf(
                "block: ext:listed.dat:block", "out: ext:listed.dat:tunnel", "out: ext:listed.dat:tunnel-ip",
                "out: ${CoreBlockedOnly.NAMES}", "out: ${CoreBlockedOnly.ADDRESSES}", "direct: ext:listed.dat:direct"
            ) + asked + "direct: 0.0.0.0/0 ::/0",
            config.steps()
        )
    }

    @Test fun setsThatAreNotHereAreNotNamed() {
        val config = json(text(ListedSets(block = listOf("bad.example"))))
        assertEquals(listOf("block: domain:bad.example"), config.steps())
        val names = json(text(ListedSets(ready = ReadySets("key", names = setOf(RouteStep.Direct), addresses = emptySet()))))
        assertEquals(listOf("direct: ext:listed.dat:direct"), names.steps())
        // Nothing is blocked, so there is nowhere to send it.
        assertFalse("block" in names.tags())
    }

    @Test fun aListsRulesMakeAGlobalRoutingOneWithRules() {
        val plain = Routing.Rules("/unused", dns, Routing.Policy.Tunnel)
        assertEquals(Routing.Global, CoreRouting.effective(plain))
        val listed = plain.copy(listed = ListedSets(block = listOf("bad.example")))
        assertEquals(listed, CoreRouting.effective(listed))
    }

    /** A config with no list's rules is the one it always was. */
    @Test fun withoutAListNothingOfThisIsWritten() {
        for (policy in listOf(Routing.Policy.Tunnel, Routing.Policy.BlockedOnly)) {
            val config = text(null, policy, direct = listOf("a.example"))
            assertFalse("listed.dat" in config || "blackhole" in config, config)
        }
    }

    @Test fun everyKindOfLineTakesTheRules() {
        val listed = ListedSets(block = listOf("bad.example"), ready = ready, onlyListed = true)
        for (case in CoreFixtures.cases) {
            val config = json(CoreConfig.build(case.spec(), CoreFixtures.login, Routing.Rules("/unused", dns, Routing.Policy.Tunnel, listed = listed)))
            assertEquals(emptyList<String>(), XrayRustSurface.violations(config), case.name)
            assertEquals("direct: 0.0.0.0/0 ::/0", config.steps().last(), case.name)
        }
    }
}
