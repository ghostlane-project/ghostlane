package org.olcbox.app.net

import org.olcbox.app.data.model.RoutingSettings
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What the field of "Your rules" does with what is typed or pasted: one entry or a
 * whole list, a link, an address, a line that is neither; and what each press
 * says happened.
 */
class RulesInputTest {
    private fun add(settings: RoutingSettings, side: RuleSide, text: String) = RulesInput.add(settings, side, text)

    @Test fun aListIsSplitAtLinesCommasSemicolonsAndSpaces() {
        assertEquals(
            listOf("a.com", "b.com", "c.com", "d.com", "e.com"),
            RulesInput.pieces("a.com, b.com;c.com\nd.com\r\n  e.com  ")
        )
        assertEquals(emptyList(), RulesInput.pieces("  \n , ; "))
        assertEquals(listOf("a.com", "b.com"), RulesInput.pieces("a.com a.com b.com"))
    }

    @Test fun aPastedListGoesInWhole() {
        val result = add(RoutingSettings(), RuleSide.Direct, "https://Example.com/page\n203.0.113.0/24, sub.other.net")
        assertEquals(listOf("example.com", "203.0.113.0/24", "sub.other.net"), result.settings.directRules)
        assertEquals(3, result.added)
        assertEquals(0, result.moved + result.already)
        assertEquals(emptyList(), result.unclear)
    }

    @Test fun whatIsNotUnderstoodIsNamedAndLeftToBeCorrected() {
        val result = add(RoutingSettings(), RuleSide.Tunnel, "good.com, nonsense, 300.1.1.1;also bad")
        assertEquals(listOf("good.com"), result.settings.tunnelRules)
        assertEquals(1, result.added)
        assertEquals(listOf("nonsense", "300.1.1.1", "also", "bad"), result.unclear)
        assertEquals("nonsense\n300.1.1.1\nalso\nbad", result.remainder)
    }

    @Test fun anEntryInTheOtherListMovesAndOneAlreadyThereIsOnlyCounted() {
        val start = RoutingSettings(directRules = listOf("a.com"), tunnelRules = listOf("b.com"))
        val result = add(start, RuleSide.Tunnel, "a.com b.com c.com")
        assertEquals(listOf("b.com", "a.com", "c.com"), result.settings.tunnelRules)
        assertEquals(emptyList(), result.settings.directRules)
        assertEquals(1, result.added)
        assertEquals(1, result.moved)
        assertEquals(1, result.already)
        assertEquals(3, result.understood)
    }

    @Test fun twoSpellingsOfOneEntryAreOneEntry() {
        val result = add(RoutingSettings(), RuleSide.Direct, "Example.com https://example.com/ *.example.com")
        assertEquals(listOf("example.com"), result.settings.directRules)
        assertEquals(1, result.added)
    }

    @Test fun theTunnelListStillWinsAnEntryBothClaim() {
        val both = RoutingSettings(directRules = listOf("a.com"), tunnelRules = listOf("a.com"))
        assertEquals(emptyList(), CustomRules.of(both.directRules, both.tunnelRules).direct)
        val result = add(RoutingSettings(directRules = listOf("a.com")), RuleSide.Tunnel, "a.com")
        assertEquals(emptyList(), result.settings.directRules)
        assertEquals(listOf("a.com"), result.settings.tunnelRules)
    }

    @Test fun anEntryMovesToTheOtherListAndBack() {
        val start = RoutingSettings(directRules = listOf("a.com", "10.0.0.0/8"), tunnelRules = listOf("b.com"))
        val toTunnel = RulesInput.move(start, "10.0.0.0/8")
        assertEquals(listOf("a.com"), toTunnel.directRules)
        assertEquals(listOf("b.com", "10.0.0.0/8"), toTunnel.tunnelRules)
        val back = RulesInput.move(toTunnel, "b.com")
        assertEquals(listOf("a.com", "b.com"), back.directRules)
        assertEquals(listOf("10.0.0.0/8"), back.tunnelRules)
        assertEquals(start, RulesInput.move(start, "not-there.com"))
    }

    @Test fun aListIsEmptiedWithoutTouchingTheOther() {
        val start = RoutingSettings(directRules = listOf("a.com"), tunnelRules = listOf("b.com"))
        assertEquals(RoutingSettings(tunnelRules = listOf("b.com")), RulesInput.clear(start, RuleSide.Direct))
        assertEquals(RoutingSettings(directRules = listOf("a.com")), RulesInput.clear(start, RuleSide.Tunnel))
    }

    @Test fun anEntryIsASiteOrAnAddress() {
        assertEquals(RuleKind.Site, RulesInput.kindOf("example.com"))
        assertEquals(RuleKind.Address, RulesInput.kindOf("203.0.113.7/32"))
        assertEquals(RuleKind.Address, RulesInput.kindOf("2001:db8::/32"))
    }

    @Test fun theFilterMatchesAnyPartWithoutRegardToCase() {
        val all = listOf("example.com", "News.Example.org", "203.0.113.0/24")
        assertEquals(all, RulesInput.filter(all, "  "))
        assertEquals(listOf("example.com", "News.Example.org"), RulesInput.filter(all, "EXAMPLE"))
        assertEquals(listOf("203.0.113.0/24"), RulesInput.filter(all, "113"))
        assertEquals(emptyList(), RulesInput.filter(all, "nothing"))
    }
}
