package org.olcbox.app.vpn.desktop.engine.host

import org.olcbox.app.vpn.desktop.FollowedFile
import org.olcbox.app.vpn.desktop.HelperLine
import org.olcbox.app.vpn.desktop.engine.LineRunner
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * The Mac's tunnel helper as the app meets it when it asks for a line's
 * program: it starts the program with everything it prints appended to the
 * file the app names, and holds the program's stdin itself.
 */
internal class StandInHelper(override var blockStands: Boolean = true) : LineRunner {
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
        return HelperLine(process.pid(), FollowedFile(said, alive = { process.isAlive }), process.toHandle())
    }
}
