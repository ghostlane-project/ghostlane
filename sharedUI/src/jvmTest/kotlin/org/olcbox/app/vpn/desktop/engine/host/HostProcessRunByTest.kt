package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.put
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The commands of a run that somebody else started, whose stdin that one holds. */
class HostProcessRunByTest {
    private val unix = File.separatorChar == '/'

    /** Answers every line it reads with a reply of the same id. */
    private fun answering(): java.nio.file.Path {
        val file = Files.createTempFile("answering", ".sh")
        Files.writeString(
            file,
            "#!/bin/sh\n" +
                "while read -r line; do\n" +
                "  id=$(printf '%s' \"\$line\" | sed 's/.*\"id\":\\([0-9]*\\).*/\\1/')\n" +
                "  echo \"{\\\"event\\\":\\\"reply\\\",\\\"id\\\":\$id,\\\"ok\\\":true,\\\"error\\\":null,\\\"result\\\":{}}\"\n" +
                "done\n",
        )
        file.toFile().setExecutable(true)
        return file
    }

    @Test fun aCommandGoesThroughTheRunnerToTheProgramItStarted() = runBlocking {
        if (!unix) return@runBlocking
        val helper = StandInHelper(takesLines = true)
        val run = HostProcess.runBy(helper, answering(), "{}", {}, {})
        try {
            assertNotNull(run.command("select", { put("group", "a") }))
            val (pid, line) = helper.saidTo.single()
            assertEquals(run.child.pid(), pid)
            assertEquals("{\"id\":1,\"command\":\"select\",\"group\":\"a\"}", line)
        } finally {
            run.stop()
        }
    }

    @Test fun aRunnerThatCannotWriteTakesNoCommands() = runBlocking {
        if (!unix) return@runBlocking
        val helper = StandInHelper()
        val run = HostProcess.runBy(helper, answering(), "{}", {}, {})
        try {
            assertEquals(false, run.takesCommands)
            assertNull(run.command("groups"))
            assertEquals(0, helper.saidTo.size)
        } finally {
            run.stop()
        }
    }
}
