package org.olcbox.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AppInfoTest {
    @Test
    fun theUserAgentNamesGhostlaneFirstAndKeepsTheFormerNameInItsComment() {
        assertEquals("Ghostlane/1.0.508 (olcbox)", userAgentOf("olcbox", "1.0.508"))
        assertEquals("Ghostlane (olcbox)", userAgentOf("olcbox", " "))
    }

    @Test
    fun aHostThatReadsTheFirstProductTokenReadsGhostlane() {
        // A panel's list of devices and a server's rules read the first
        // product: the text before the first slash or space.
        val first = CurrentAppInfo.userAgent.substringBefore(' ').substringBefore('/')
        assertEquals("Ghostlane", first)
        assertTrue(CurrentAppInfo.userAgent.endsWith(" (${CurrentAppInfo.value.name})"), CurrentAppInfo.userAgent)
    }
}
