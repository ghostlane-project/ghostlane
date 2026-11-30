package org.olcbox.app.net

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Whether one address range lies inside another, for ranges in [RoutingRule.parse]'s spelling. */
class RoutingRuleWithinTest {
    private fun cidr(text: String): RoutingRule.Cidr = RoutingRule.parse(text) as RoutingRule.Cidr

    private fun within(inner: String, outer: String) = cidr(inner).isWithin(cidr(outer))

    @Test fun aRangeIsWithinItselfAndWithinAWiderOneThatHoldsIt() {
        assertTrue(within("10.0.0.0/8", "10.0.0.0/8"))
        assertTrue(within("10.1.2.0/24", "10.0.0.0/8"))
        assertTrue(within("172.20.0.0/16", "172.16.0.0/12"))
        assertTrue(within("100.127.255.255", "100.64.0.0/10"))
    }

    @Test fun aWiderOrAnotherRangeIsNotWithin() {
        assertFalse(within("10.0.0.0/7", "10.0.0.0/8"))
        assertFalse(within("11.0.0.0/8", "10.0.0.0/8"))
        assertFalse(within("172.32.0.0/16", "172.16.0.0/12"))
        assertFalse(within("240.0.0.0/3", "240.0.0.0/4"))
    }

    @Test fun theOddLengthsAreComparedBitByBit() {
        assertTrue(within("224.0.0.1", "224.0.0.0/4"))
        assertTrue(within("239.255.255.255", "224.0.0.0/4"))
        assertFalse(within("240.0.0.0", "224.0.0.0/4"))
        assertTrue(within("255.255.255.255", "240.0.0.0/4"))
    }

    @Test fun everythingIsWithinTheWholeSpaceAndNothingWiderThanItIsNot() {
        assertTrue(within("203.0.113.7", "0.0.0.0/0"))
        assertFalse(within("0.0.0.0/0", "0.0.0.0/8"))
    }

    @Test fun anIpv6RangeIsComparedInItsOwnFamily() {
        assertTrue(within("::1", "::1/128"))
        assertTrue(within("fd00::/8", "fc00::/7"))
        assertTrue(within("fe80::1", "fe80::/10"))
        assertTrue(within("ff02::1", "ff00::/8"))
        assertFalse(within("fec0::/10", "fe80::/10"))
        assertFalse(within("2001:db8::/32", "fc00::/7"))
        assertFalse(within("fc00::/6", "fc00::/7"))
    }

    @Test fun theFamiliesNeverMix() {
        assertFalse(within("10.0.0.0/8", "fc00::/7"))
        assertFalse(within("fc00::/7", "10.0.0.0/8"))
        assertFalse(within("::/0", "0.0.0.0/0"))
    }

    @Test fun theLengthIsTheNumberAfterTheSlash() {
        assertEquals(24, cidr("198.51.100.77/24").prefixLength)
        assertEquals(32, cidr("203.0.113.7").prefixLength)
        assertEquals(128, cidr("fe80::1").prefixLength)
    }
}
