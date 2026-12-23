package org.olcbox.app.net

import kotlinx.coroutines.test.runTest
import org.olcbox.app.vpn.TrafficCounters
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The cases are the iPhone's (iosApp/Tests/LineMoveTests.swift) with what each interval sent and got back. */
class SilentLineTest {
    private class Run(val asked: List<Int>, val outages: Map<Int, SessionFailover.Outage>)

    private suspend fun run(
        intervals: List<Pair<Long, Long>>,
        step: Long = SilentLine.INTERVAL_MS,
        // What the two checks of one question come to when nobody answers.
        takes: Long = 15_000,
        answers: (Int) -> Boolean = { false }
    ): Run {
        var at = 1_000_000L
        var index = -1
        val asked = mutableListOf<Int>()
        val silent = SilentLine {
            asked += index
            answers(index).also { if (!it) at += takes }
        }
        var counters = TrafficCounters(bytesIn = 0, bytesOut = 0)
        assertEquals(null, silent.read(counters) { at })
        val outages = buildMap {
            intervals.forEachIndexed { i, (out, back) ->
                index = i
                at += step
                counters = TrafficCounters(counters.bytesIn + back, counters.bytesOut + out)
                silent.read(counters) { at }?.let { put(i, it) }
            }
        }
        return Run(asked, outages)
    }

    private fun times(count: Int, out: Long, back: Long) = List(count) { out to back }

    @Test fun aServerThatCarriesIsNotAsked() = runTest {
        assertEquals(emptyList(), run(times(30, 20_000, 900_000)).asked, "a download")
        assertEquals(emptyList(), run(times(30, 5_000, 9_000)).asked, "a chat")
    }

    @Test fun anIdleMachineAsksNothing() = runTest {
        assertEquals(emptyList(), run(times(60, 0, 0)).asked, "nothing sent")
        assertEquals(emptyList(), run(times(60, 200, 160)).asked, "keepalives")
    }

    /** A page opened on a dead server: connections the bridge took itself, and an app that waits without a word. */
    @Test fun aSilentServerIsAskedAfterOneBurst() = runTest {
        assertEquals(listOf(2), run(listOf(20_000L to 900_000L, 4_200L to 900L, 0L to 0L)).asked)
        assertEquals(emptyList(), run(listOf(4_200L to 900L, 4_000L to 60_000L, 0L to 0L)).asked, "content came back")
    }

    @Test fun twoQuestionsWithoutAnAnswerAreAnOutageFromTheFirst() = runTest {
        val run = run(listOf(4_200L to 900L, 300L to 60L, 300L to 60L))
        assertEquals(listOf(1, 2), run.asked)
        assertEquals(mapOf(2 to SessionFailover.Outage(startedAtMs = 1_000_000L + 2 * SilentLine.INTERVAL_MS, failedAttempts = 1)), run.outages)
    }

    /** A page that waits on a dead server sends nothing more, and one opened late in a stretch is asked about as well. */
    @Test fun theSecondQuestionWaitsForNoMoreTraffic() = runTest {
        for (step in listOf(SilentLine.INTERVAL_MS, 15_000L)) {
            assertEquals(setOf(2), run(listOf(4_200L to 900L, 0L to 0L, 0L to 0L), step).outages.keys)
            assertEquals(setOf(3), run(listOf(200L to 160L, 200L to 160L, 4_200L to 900L, 0L to 0L), step).outages.keys)
        }
    }

    /** Unanswered as the lid closed, and again as it opened, with the network not there yet. */
    @Test fun aQuestionFromBeforeASleepIsForgotten() = runTest {
        var at = 0L
        var sent = 0L
        val silent = SilentLine { false }
        suspend fun after(ms: Long, out: Long): SessionFailover.Outage? {
            at += ms
            sent += out
            return silent.read(TrafficCounters(bytesIn = 0, bytesOut = sent)) { at }
        }
        val outages = listOf(after(0, 0), after(10_000, 4_200), after(10_000, 0), after(3_600_000, 0), after(10_000, 4_200))
        assertEquals(listOf<SessionFailover.Outage?>(null, null, null, null, null), outages)
    }

    @Test fun oneUnansweredQuestionIsNoVerdict() = runTest {
        val answered = run(times(4, 4_200, 900)) { it == 2 }
        assertEquals(listOf(1, 2), answered.asked)
        assertTrue(answered.outages.isEmpty())
        val carried = run(listOf(4_200L to 900L, 4_200L to 900L, 4_000L to 60_000L, 4_200L to 900L, 4_200L to 900L))
        assertEquals(listOf(1, 4), carried.asked)
        assertTrue(carried.outages.isEmpty(), "content between the two")
    }

    @Test fun anUploadAsksOnceAMinuteAtMost() = runTest {
        val asked = run(times(30, 1_200_000, 40_000)) { true }.asked
        assertTrue(asked.size >= 2 && asked.zipWithNext().all { (a, b) -> b - a >= 6 }, "asked at $asked")
    }

    /** Android looks every fifteen seconds. */
    @Test fun aSlowerClockSeesTheSame() = runTest {
        val run = run(listOf(4_200L to 900L, 300L to 60L, 300L to 60L), step = 15_000)
        assertEquals(setOf(2), run.outages.keys)
    }

    @Test fun anotherTunCountsFromNothing() = runTest {
        var at = 0L
        val silent = SilentLine { error("nothing to ask") }
        for (reading in listOf(9_000L to 90_000L, 100L to 50L, 200L to 90L)) {
            assertEquals(null, silent.read(TrafficCounters(bytesIn = reading.second, bytesOut = reading.first)) { at })
            at += SilentLine.INTERVAL_MS
        }
        assertEquals(null, silent.read(null) { at }, "no reading says nothing")
    }
}
