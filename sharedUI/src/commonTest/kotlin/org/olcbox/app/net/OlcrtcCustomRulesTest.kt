package org.olcbox.app.net

import kotlinx.coroutines.test.runTest
import org.olcbox.app.data.model.RouteStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The user's own rules and those of the list in use, as the olcRTC engine takes
 * them: groups of direct, proxied and blocked, the first that matches winning, in
 * the order a server's core asks them in (CoreListedSetsTest holds that one).
 */
class OlcrtcCustomRulesTest {
    private val dns = DirectDns.Servers(emptyList())
    private fun rules(
        policy: Routing.Policy,
        direct: List<String> = emptyList(),
        tunnel: List<String> = emptyList(),
        listed: ListedSets? = null
    ) = Routing.Rules("/data/rules", dns, policy, CustomRules.of(direct, tunnel), listed = listed)

    private val region = XrayGeodata.Lists(domains = listOf("domain:ru", "full:vk.com"), cidrs = listOf("87.240.128.0/18"))

    /** Every list opens with the local network, as the core's rules do. */
    private val local = XrayConfig.PRIVATE_RANGES.joinToString("") { "$it\n" }

    /**
     * What the engine does with [name]: `Rules::parse` and `domain_action` of
     * olc-client's direct.rs, in as many lines.
     */
    private fun action(text: String, name: String): String {
        var action = "[direct]"
        for (line in text.lines()) {
            if (line.startsWith("[")) action = line
            val rule = line.substringAfter(':')
            if (line.startsWith("full:") && name == rule) return action
            if (line.startsWith("domain:") && (name == rule || name.endsWith(".$rule"))) return action
        }
        return "[proxy]"
    }

    @Test fun blockedOnlyRoomsCarryEverythingButTheUsersDirectRules() = runTest {
        assertEquals(OlcrtcDirectRules.NONE, OlcrtcDirectRules.forRouting(rules(Routing.Policy.BlockedOnly)))
        assertEquals(
            local + "domain:bank.example\n10.8.0.0/16\n",
            OlcrtcDirectRules.forRouting(
                rules(Routing.Policy.BlockedOnly, direct = listOf("bank.example", "10.8.0.0/16"), tunnel = listOf("x.com"))
            )
        )
    }

    @Test fun globalWithDirectRulesHandsThoseAndTheLocalNetwork() = runTest {
        assertEquals(
            local + "domain:xn--e1afmkfd.xn--p1ai\n",
            OlcrtcDirectRules.forRouting(rules(Routing.Policy.Tunnel, direct = listOf("пример.рф")))
        )
    }

    /** #323: `domain:ru` used to win, and the site went direct whatever the user had asked for. */
    @Test fun aTunnelRuleTakesASiteOutOfAWholeCountrysDomain() {
        val custom = CustomRules.of(direct = listOf("bank.example"), tunnel = listOf("news.ru", "203.0.113.0/24"))
        val text = OlcrtcDirectRules.text(custom, null, region)
        assertEquals(
            XrayConfig.PRIVATE_RANGES + listOf(
                "domain:bank.example", "[proxy]", "domain:news.ru", "203.0.113.0/24",
                "[direct]", "domain:ru", "full:vk.com", "87.240.128.0/18"
            ),
            text.lines().dropLast(1)
        )
        assertEquals("[proxy]", action(text, "www.news.ru"))
        assertEquals("[direct]", action(text, "other.ru"))
        assertEquals("[direct]", action(text, "bank.example"))
        assertEquals("[proxy]", action(text, "example.org"))
    }

    @Test fun whatAListBlocksIsBlockedInARoomUnlessTheUserSaysOtherwise() = runTest {
        val listed = ListedSets(block = listOf("ads.example", "192.0.2.0/24"), ownRules = setOf("mine.ads.example"))
        val routing = rules(Routing.Policy.Tunnel, direct = listOf("mine.ads.example", "shop.example"), listed = listed)
        val text = OlcrtcDirectRules.forRouting(routing)
        assertEquals(
            local + "domain:mine.ads.example\n[block]\ndomain:ads.example\n192.0.2.0/24\n[direct]\ndomain:shop.example\n",
            text
        )
        assertEquals("[block]", action(text, "x.ads.example"))
        assertEquals("[direct]", action(text, "mine.ads.example"))
    }

    @Test fun theStepsAreAskedInTheProfilesOrder() {
        val custom = CustomRules.of(direct = listOf("example.org"), tunnel = listOf("pay.example.org"))
        fun with(vararg order: RouteStep) = OlcrtcDirectRules.text(
            custom, ListedSets(order = order.toList(), block = listOf("ads.example.org")), null
        )
        val usual = with(RouteStep.Block, RouteStep.Tunnel, RouteStep.Direct)
        assertEquals("[block]", action(usual, "ads.example.org"))
        assertEquals("[proxy]", action(usual, "pay.example.org"))
        assertEquals("[direct]", action(usual, "www.example.org"))
        val directFirst = with(RouteStep.Direct, RouteStep.Tunnel, RouteStep.Block)
        for (name in listOf("ads.example.org", "pay.example.org")) assertEquals("[direct]", action(directFirst, name))
    }

    /** With nothing after them, tunnel rules say what a room does anyway. */
    @Test fun tunnelRulesAloneAreNoRules() = runTest {
        assertEquals(OlcrtcDirectRules.NONE, OlcrtcDirectRules.forRouting(rules(Routing.Policy.Tunnel, tunnel = listOf("a.example"))))
    }

    /** On a server a printer is reached directly whatever the rules are; in a room it used to be only under a region. */
    @Test fun theLocalNetworkIsDirectUnderRulesOfAnyKind() = runTest {
        for (routing in listOf(
            rules(Routing.Policy.Tunnel, direct = listOf("a.example")),
            rules(Routing.Policy.Tunnel, listed = ListedSets(block = listOf("ads.example")))
        )) assertTrue(OlcrtcDirectRules.forRouting(routing).startsWith(local))
    }

    /** A Jitsi room has no lane for datagrams, and a relay there is worth having only for what goes past the room. */
    @Test fun blockedSitesAloneSendNothingPastTheRoom() = runTest {
        suspend fun leave(routing: Routing) = OlcrtcDirectRules.leaveTheRoom(OlcrtcDirectRules.forRouting(routing))
        val listed = ListedSets(block = listOf("ads.example"))
        assertFalse(leave(Routing.Global))
        assertFalse(leave(rules(Routing.Policy.Tunnel, listed = listed)))
        assertFalse(leave(rules(Routing.Policy.Tunnel, tunnel = listOf("a.example"), listed = listed)))
        assertTrue(leave(rules(Routing.Policy.Tunnel, direct = listOf("shop.example"), listed = listed)))
        assertTrue(leave(Routing.Rules("/data/rules", dns, "ru")))
    }

    @Test fun noRulesOfTheUsersOwnLeaveARegionAsItWas() = runTest {
        val routing = Routing.Rules("/data/rules", dns, "ru")
        assertEquals(OlcrtcDirectRules.text("ru"), OlcrtcDirectRules.forRouting(routing))
        assertTrue(OlcrtcDirectRules.text("ru").startsWith(XrayConfig.PRIVATE_RANGES.first()))
        assertTrue("[" !in OlcrtcDirectRules.text("ru"), "one group, and no header for it")
    }
}
