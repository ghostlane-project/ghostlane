package org.olcbox.app.vpn.desktop

import com.sun.jna.Memory
import com.sun.jna.Pointer
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The tunnel's program ends with the app; the calls against a system that is a list, and once against Windows. */
class WindowsJobTest {
    private class FakeJobs(val limited: Boolean = true, val taken: Boolean = true) : JobCalls {
        val calls = mutableListOf<String>()
        private val job = Memory(8)
        private val process = Memory(8)
        override fun create(): Pointer { calls += "create"; return job }
        override fun limit(job: Pointer, limits: Memory): Boolean { calls += "limit"; return limited }
        override fun open(pid: Long): Pointer { calls += "open $pid"; return process }
        override fun assign(job: Pointer, process: Pointer): Boolean { calls += "assign"; return taken }
        override fun close(handle: Pointer) { calls += if (handle === job) "close job" else "close process" }
    }

    @Test fun oneJobTakesEachTunnelsProgramAndStaysOpen() {
        val jobs = FakeJobs()
        val log = mutableListOf<String>()
        val job = WindowsJob({ log += it }) { jobs }
        job.endWithApp(41)
        job.endWithApp(42)
        assertEquals(
            listOf("create", "limit", "open 41", "assign", "close process", "open 42", "assign", "close process"),
            jobs.calls,
        )
        assertEquals(emptyList(), log)
    }

    @Test fun aRefusalIsSaidAndStopsNothing() {
        for (jobs in listOf(FakeJobs(limited = false), FakeJobs(taken = false))) {
            val log = mutableListOf<String>()
            WindowsJob({ log += it }) { jobs }.endWithApp(41)
            assertTrue(log.single().startsWith("Windows TUN: "), "$log")
            assertTrue(jobs.calls.last().startsWith("close"), "${jobs.calls}")
        }
    }

    // LimitFlags stands after two eight byte times; 0x2000 ends what is in the job with its last handle.
    @Test fun theLimitIsWhereSixtyFourBitWindowsReadsIt() {
        val limits = WindowsJob.limits()
        assertEquals(144, limits.size())
        assertEquals(0x2000, limits.getInt(16))
    }

    // Another process holds the job and is killed: what it put there has to go with it.
    @Test fun onWindowsTheProgramGoesWhenItsStarterIsKilled() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        val java = ProcessHandle.current().info().command().get()
        val starter = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), WindowsJobStarter::class.java.name)
            .redirectErrorStream(true).start()
        val said = starter.inputStream.bufferedReader().lineSequence().first { it.startsWith("in the job: ") || it.startsWith("no: ") }
        val program = ProcessHandle.of(said.removePrefix("in the job: ").toLong()).get()
        assertTrue(program.isAlive)
        starter.destroyForcibly().waitFor()
        program.onExit().get(10, TimeUnit.SECONDS)
    }
}

/** What [WindowsJobTest] kills: it puts a program into the job and waits. */
internal object WindowsJobStarter {
    @JvmStatic fun main(args: Array<String>) {
        val program = ProcessBuilder("${WindowsSystem.system32}\\ping.exe", "-n", "120", "127.0.0.1")
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        var refused: String? = null
        WindowsJob({ refused = it }).endWithApp(program.pid())
        println(refused?.let { "no: $it" } ?: "in the job: ${program.pid()}")
        Thread.sleep(120_000)
    }
}
