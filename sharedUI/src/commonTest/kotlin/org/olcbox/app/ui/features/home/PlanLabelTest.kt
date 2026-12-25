package org.olcbox.app.ui.features.home

import kotlin.test.Test
import kotlin.test.assertEquals
import org.olcbox.app.ui.features.home.components.ListWords
import org.olcbox.app.ui.features.home.components.planLabel

class PlanLabelTest {
    private val now = 1_790_000_000_000L
    private val words = ListWords()
    private fun label(days: Long?) = planLabel(days?.let { now + it * 86_400_000L }, now, words)

    @Test
    fun anAllowanceCountsDownToItsReset() {
        assertEquals("Traffic · resets in 12d", label(12))
        assertEquals("Traffic · resets in 366d", label(366))
        assertEquals(words.trafficResetsToday, label(0))
    }

    /** A list that never ends says so with a date years away: "resets in 2862d" was read as a mistake. */
    @Test
    fun aDateYearsAwayIsNoReset() {
        for (days in listOf(null, -1L, 367L, 2862L)) assertEquals(words.traffic, label(days))
    }
}
