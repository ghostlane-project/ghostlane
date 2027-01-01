package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.coroutines.delay
import org.olcbox.app.vpn.desktop.FollowedFile
import org.olcbox.app.vpn.desktop.HelperLine
import org.olcbox.app.vpn.desktop.engine.LineRunner
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * The Mac's tunnel helper as the app meets it when it asks for a line's
 * program: it starts the program with everything it prints appended to the
 * file the app names, and holds the program's stdin itself. It looks a moment
 * later whether the program still runs, and answers then.
 */
internal class StandInHelper(
    override var blockStands: Boolean = true,
    override val takesLines: Boolean = false,
) : LineRunner {
    /** What was handed to a program's stdin, with the process it was meant for. */
    val saidTo = ConcurrentLinkedQueue<Pair<Long, String>>()

    override suspend fun say(pid: Long, text: String): Boolean {
        val process = ran.lastOrNull { it.pid() == pid && it.isAlive } ?: return false
        saidTo += pid to text
        process.outputStream.write((text + "\n").toByteArray())
        process.outputStream.flush()
        return true
    }

    val ran = ConcurrentLinkedQueue<Process>()

    /** How many of the programs before it still ran when each was started: the helper has room for one. */
    val stillThere = ConcurrentLinkedQueue<Int>()

    override suspend fun startLine(binary: Path, arguments: List<String>, said: Path): Process {
        stillThere += ran.count { it.isAlive }
        val process = ProcessBuilder(listOf(binary.toString()) + arguments)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.appendTo(said.toFile()))
            .start()
        ran += process
        delay(LOOKS_AFTER_MS)
        if (!process.isAlive) return HelperLine.gone(said)
        return HelperLine(process.pid(), FollowedFile(said, alive = { process.isAlive }), process.toHandle())
    }

    private companion object {
        /** As `startLine` in Daemon.swift. */
        const val LOOKS_AFTER_MS = 300L
    }
}
