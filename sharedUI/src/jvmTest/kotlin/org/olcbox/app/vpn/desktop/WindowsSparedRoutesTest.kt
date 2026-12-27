package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What the sweep takes away is what the journal names: never a route another program laid. */
class WindowsSparedRoutesTest {
    private val journal = WindowsTunJournal(Files.createTempDirectory("routes").resolve("windows-tun.json")) { null }
    private val ours = WindowsRouteRecord("203.0.113.77/32", 12, "10.1.0.1")
    private val others = WindowsRouteRecord("203.0.113.78/32", 12, "10.1.0.1")
    private val both = listOf(ours, others)
    private val found = "found the route 203.0.113.78/32"

    private fun kept() = assertNotNull(journal.read()).routes

    private fun routes(run: suspend (String) -> String): WindowsSparedRoutes {
        journal.write(WindowsTunRecord(adapter = "Ghostlane-Tun"))
        return WindowsSparedRoutes(journal, addLog = {}, run = run)
    }

    @Test fun aRouteIsInTheJournalBeforeItIsMade() = runTest {
        var during: List<WindowsRouteRecord>? = null
        routes { during = kept(); "" }.lay("script", before = { both }, after = { listOf(ours) })
        assertEquals(both, during)
        assertEquals(listOf(ours), kept())
    }

    @Test fun aRouteThatWasThereIsNotKept() = runTest {
        routes { "$found\n" }.lay("script", before = { both }, after = { both })
        assertEquals(listOf(ours), kept())
    }

    @Test fun aScriptThatFailsPartWayHasSaidWhatItFound() = runTest {
        val routes = routes { error("$found\nNew-NetRoute : Access is denied.") }
        assertFailsWith<IllegalStateException> { routes.lay("script", before = { both }, after = { both }) }
        assertEquals(listOf(ours), kept())
    }

    /** The script waits for the system, and is ended when that takes too long: what it had said by then counts. */
    @Test fun aScriptThatIsEndedHasSaidWhatItFound() = runTest {
        if (System.getProperty("os.name").startsWith("Windows")) return@runTest
        val routes = routes {
            outcome(ProcessBuilder("sh", "-c", "echo '$found'; exec sleep 60").redirectErrorStream(true).start(), "sh", timeoutSeconds = 1)
        }
        val failure = assertFailsWith<IllegalStateException> { routes.lay("script", before = { both }, after = { both }) }
        assertTrue(failure.message.orEmpty().startsWith("sh timed out after 1 s"), failure.message)
        assertEquals(listOf(ours), kept())
    }

    @Test fun whatAProgramPrintedIsTheAnswerOrTheReason() {
        if (System.getProperty("os.name").startsWith("Windows")) return
        fun ran(script: String) = outcome(ProcessBuilder("sh", "-c", script).redirectErrorStream(true).start(), "sh", timeoutSeconds = 10)
        assertEquals("one\ntwo", ran("echo one; echo two"))
        assertEquals("no", assertFailsWith<IllegalStateException> { ran("echo no; exit 3") }.message)
        assertEquals("sh failed with code 3", assertFailsWith<IllegalStateException> { ran("exit 3") }.message)
    }
}
