package org.olcbox.app.ui.features.home

import org.olcbox.app.ui.features.home.components.LogIdentity
import kotlin.test.Test
import kotlin.test.assertEquals

class LogIdentityTest {
    private fun full(cap: Int, from: Int = 0) = List(cap) { "line ${from + it}" }

    @Test
    fun aFullListKeepsEachSurvivingLinesIdWhenTheOldestIsDropped() {
        val identity = LogIdentity()
        val before = full(500)
        val idsBefore = identity.idsFor(before)
        val after = before.drop(1) + "line 500"
        val idsAfter = identity.idsFor(after)

        // The old key was "index:text": every row's key changed at once here.
        assertEquals(idsBefore.drop(1), idsAfter.take(499))
        assertEquals(500, idsAfter.toSet().size)
        // The list scrolls to the newest line when the last id changes; the size no longer does.
        assertEquals(idsBefore.last() + 1, idsAfter.last())
    }

    @Test
    fun idsStayUniqueAndStableThroughManyAppendsPastTheCap() {
        val identity = LogIdentity()
        var logs = full(500)
        val seen = HashMap<String, Long>()
        identity.idsFor(logs).forEachIndexed { i, id -> seen[logs[i]] = id }
        for (n in 500 until 1_300) {
            logs = logs.drop(1) + "line $n"
            val ids = identity.idsFor(logs)
            assertEquals(logs.size, ids.toSet().size)
            logs.forEachIndexed { i, line ->
                assertEquals(seen.getOrPut(line) { ids[i] }, ids[i], line)
            }
        }
    }

    @Test
    fun twoLinesWithTheSameTextGetTwoIds() {
        val identity = LogIdentity()
        val ids = identity.idsFor(listOf("retry", "retry", "retry"))
        assertEquals(3, ids.toSet().size)

        val next = identity.idsFor(listOf("retry", "retry", "retry", "retry"))
        assertEquals(4, next.toSet().size)
        assertEquals(ids, next.take(3))
    }

    @Test
    fun aReplacedListGetsIdsNoEarlierLineHad() {
        val identity = LogIdentity()
        val first = identity.idsFor(listOf("a", "b"))
        val second = identity.idsFor(listOf("x", "y", "z"))
        assertEquals(0, first.intersect(second.toSet()).size)
        assertEquals(emptyList(), identity.idsFor(emptyList()))
    }

    @Test
    fun anUnchangedListKeepsEveryId() {
        val identity = LogIdentity()
        val logs = full(10)
        assertEquals(identity.idsFor(logs), identity.idsFor(logs.toList()))
    }
}
