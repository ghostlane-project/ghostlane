package org.olcbox.app.ui.features.home

import kotlin.test.Test
import kotlin.test.assertEquals
import org.olcbox.app.ui.features.home.components.planDaysLeft

class PlanLabelTest {
    private val now = 1_790_000_000_000L
    private fun left(days: Long?) = planDaysLeft(days?.let { now + it * 86_400_000L }, now)

    @Test
    fun aListWithAnEndCountsDownToIt() {
        assertEquals(12, left(12))
        assertEquals(366, left(366))
        assertEquals(0, left(0))
    }

    /** A list that never ends says so with a date years away: "2862 days" was read as a mistake. */
    @Test
    fun aDateYearsAwayOrBehindIsNotCounted() {
        for (days in listOf(null, -1L, 367L, 2862L)) assertEquals(null, left(days))
    }
}
