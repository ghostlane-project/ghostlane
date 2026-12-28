package org.olcbox.app.vpn

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AdoptedServerTest {
    private val known = setOf("a", "b")

    @Test
    fun theServerTheTunnelWasStartedForTakesThePlaceOfALaterChoice() {
        assertEquals("a", adoptedServerId(startedId = "a", selectedId = "b", knownIds = known))
        assertEquals("a", adoptedServerId(startedId = "a", selectedId = null, knownIds = known))
    }

    @Test
    fun theSelectionStaysWhenThereIsNothingToSetRight() {
        assertNull(adoptedServerId(startedId = "a", selectedId = "a", knownIds = known))
        // A build from before this wrote no record.
        assertNull(adoptedServerId(startedId = null, selectedId = "b", knownIds = known))
        // Its list is gone: selecting it would select nothing.
        assertNull(adoptedServerId(startedId = "gone", selectedId = "b", knownIds = known))
    }
}
