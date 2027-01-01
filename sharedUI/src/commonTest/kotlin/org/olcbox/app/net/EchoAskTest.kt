package org.olcbox.app.net

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class EchoAskTest {
    private val clock = TestTimeSource()
    private val asked = mutableListOf<Pair<String, Long>>()

    /** Answers in this order, whoever is asked. */
    private fun answering(vararg figures: Long): EchoAsk {
        val left = figures.toMutableList()
        return EchoAsk(clock) { host, timeoutMs ->
            asked += host to timeoutMs
            left.removeAt(0)
        }
    }

    @Test
    fun aServerWhoseEchoWasLostIsAskedAgain() = runTest {
        assertEquals(199, answering(EchoAsk.SILENT, 199).measure("a"))
        assertEquals(listOf("a" to 1_000L, "a" to 2_000L), asked)
    }

    @Test
    fun aServerSilentTwiceIsSilentAndHadTheWholeTime() = runTest {
        assertEquals(EchoAsk.SILENT, answering(EchoAsk.SILENT, EchoAsk.SILENT).measure("a"))
        assertEquals(EchoAsk.LIMIT_MS, asked.sumOf { it.second })
    }

    @Test
    fun theFigureThatHasTheNetworkWakingUpInItIsTakenAgain() = runTest {
        val echoes = answering(533, 199, 232, 540, 201)
        assertEquals(199, echoes.measure("a"))
        // The network is up now: one echo is enough, until it has rested.
        clock += 3.seconds
        assertEquals(232, echoes.measure("b"))
        clock += 11.seconds
        assertEquals(201, echoes.measure("a"))
        assertEquals(listOf("a", "a", "b", "a", "a"), asked.map { it.first })
    }

    @Test
    fun aSecondFigureThatIsWorseOrMissingLeavesTheFirst() = runTest {
        assertEquals(180, answering(180, 420).measure("a"))
        assertEquals(180, answering(180, EchoAsk.SILENT).measure("a"))
    }

    @Test
    fun whatTheDeviceItselfRefusedIsNotAskedAgain() = runTest {
        assertEquals(-3, answering(-3).measure("a"))
        assertEquals(1, asked.size)
    }
}
