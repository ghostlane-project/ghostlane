package org.olcbox.app.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopStartArgumentsTest {

    private val switch = "--olcbox-start-vpn-after-elevation"
    private val link = "ghostlane://add/https://example.org/list/abc"

    @Test fun theSwitchAloneIsReadAsItAlwaysWas() {
        val start = DesktopStartArguments(arrayOf(switch))
        assertTrue(start.has(switch))
        assertFalse(start.isLinkStart)
        assertNull(start.link)
    }

    @Test fun noArgumentsStartNothingSpecial() {
        val start = DesktopStartArguments(emptyArray())
        assertFalse(start.has(switch))
        assertFalse(start.isLinkStart)
    }

    @Test fun aLinkFollowedByTheSwitchStartsNothingElevated() {
        val start = DesktopStartArguments(arrayOf(link, switch))
        assertTrue(start.isLinkStart)
        assertEquals(link, start.link)
        assertFalse(start.has(switch))
    }

    @Test fun theSwitchFollowedByALinkStartsNothingElevatedEither() {
        val start = DesktopStartArguments(arrayOf(switch, link))
        assertFalse(start.has(switch))
        assertEquals(link, start.link)
    }

    @Test fun aSchemeWithNoValidListIsStillALinkStartAndReadsNoSwitch() {
        for (text in listOf("ghostlane:", "GhostLane://nothing", "PROOFKIT:x", "  proofkit://add")) {
            val start = DesktopStartArguments(arrayOf(text, switch))
            assertTrue(start.isLinkStart, text)
            assertFalse(start.has(switch), text)
        }
    }

    @Test fun theSchemeInAnyLetterCaseCarriesTheLink() {
        val start = DesktopStartArguments(arrayOf("GHOSTLANE://ADD/https://example.org/x", switch))
        assertEquals("GHOSTLANE://ADD/https://example.org/x", start.link)
        assertFalse(start.has(switch))
    }

    @Test fun aSwitchThatLooksLikeASchemeLaterInTheTextIsNotALinkStart() {
        val start = DesktopStartArguments(arrayOf("--note=ghostlane:", switch))
        assertFalse(start.isLinkStart)
        assertTrue(start.has(switch))
    }

    @Test fun aLinkStartHandsNoArgumentToARestart() {
        assertEquals(emptyList(), DesktopStartArguments.forRestart(listOf(link, "--x")))
        assertEquals(emptyList(), DesktopStartArguments.forRestart(listOf("--x", link)))
        assertEquals(emptyList(), DesktopStartArguments.forRestart(listOf("GHOSTLANE://add/https://example.org/x")))
        assertEquals(emptyList(), DesktopStartArguments.forRestart(listOf("Proofkit:", switch)))
    }

    @Test fun aStartWithoutALinkHandsItsArgumentsToARestartAsTheyWere() {
        assertEquals(listOf("--x"), DesktopStartArguments.forRestart(listOf("--x")))
        assertEquals(emptyList(), DesktopStartArguments.forRestart(emptyList()))
    }
}
