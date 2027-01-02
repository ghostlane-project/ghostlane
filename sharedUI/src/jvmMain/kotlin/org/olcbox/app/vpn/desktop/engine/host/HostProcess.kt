package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.olcbox.app.vpn.desktop.engine.LineRunner
import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

/**
 * ghostlane-engine as a child process.
 *
 * [run] is `run --session <file>`: the session is written into a directory
 * of its own that only the user reads, as a file of mode 0600 (on Unix the
 * engine refuses any other), and nothing secret is ever an argument. The
 * child's stdin is held open as a pipe: the engine ends when it closes, so
 * closing it is the stop that is asked for, and an app that dies takes its
 * engine with it. What is written to it are the commands of [command], one JSON
 * object a line, each answered by a `reply` event. Its stdout is read line by line
 * as [HostEvent]s, its stderr as lines for people.
 *
 * [runBy] is the same run started by somebody else ([LineRunner]), whose the
 * stdin is then: that engine outlives an app that dies, and is ended when the
 * app is started again ([org.olcbox.app.vpn.desktop.MacOsTunController.findLeftover]).
 *
 * [ask] is a one-shot (`version`, and later the probes): it runs, prints its
 * one line and ends.
 */
internal class HostProcess private constructor(
    private val process: Process,
    private val directory: Path,
    /** Its stdin is this app's to close, which is the stop it is asked for. Not so for a run of [runBy]. */
    private val stdinIsOurs: Boolean = true,
    /** Where a run of [runBy] has its commands written: its runner, who holds the stdin. Null where it cannot. */
    private val runner: LineRunner? = null,
) {
    /** Whether [command] reaches this run. */
    val takesCommands: Boolean get() = stdinIsOurs || runner != null
    /** What a run came to before it served. */
    sealed interface Start {
        /** It printed `ready`: every listener is bound. */
        data class Ready(val inbounds: List<HostEvent.Inbound>) : Start

        /** It ended first: its last line ([ended], null when it printed none) and its exit status. */
        data class Ended(val ended: HostEvent.Ended?, val exitCode: Int?) : Start

        /** Neither within the wait. */
        data object Waiting : Start
    }

    private val start = CompletableFuture<Start>()

    /** The commands written and not yet answered, by their ids. */
    private val asked = ConcurrentHashMap<Long, CompletableDeferred<HostEvent.Reply?>>()
    private val lastId = AtomicLong()

    /** Held while one line is written, so that two commands never mix. */
    private val writing = Mutex()

    @Volatile private var lastEnded: HostEvent.Ended? = null

    @Volatile private var stopping = false

    /** The thread that reads stdout; a stop waits for it, so that the last line is read before it returns. */
    @Volatile private var reader: Thread? = null

    /** The process, for a tun that lets the line's own processes out. */
    val child: Process get() = process

    /** The session file while the run lasts; gone once it is stopped or ended. */
    val sessionFile: Path get() = directory.resolve(SESSION_FILE)

    fun isAlive(): Boolean = process.isAlive

    /** The exit status once the engine is gone, null while it runs. */
    fun exitCode(): Int? = if (process.isAlive) null else process.exitValue()

    /** The `ended` line the engine printed last, if any. */
    val ended: HostEvent.Ended? get() = lastEnded

    /** Whether the end, when it comes, was asked for by [stop]. */
    val stopAsked: Boolean get() = stopping

    /**
     * Writes the command [name] with what [fields] add and waits for its reply, which is the answer
     * when the engine took it. Null when it did not, when nothing came within [timeoutMs], when the
     * run has ended, and for a run of [runBy] whose runner cannot write to it.
     */
    suspend fun command(
        name: String,
        fields: JsonObjectBuilder.() -> Unit = {},
        timeoutMs: Long = COMMAND_WAIT_MS,
    ): HostEvent.Reply? {
        if (!takesCommands || stopping || !process.isAlive) return null
        val id = lastId.incrementAndGet()
        val reply = CompletableDeferred<HostEvent.Reply?>()
        asked[id] = reply
        return try {
            val line = buildJsonObject {
                put("id", id)
                put("command", name)
                fields()
            }.toString()
            if (!write(line)) return null
            // The run may have ended between the question and here: then nobody will complete it.
            if (!process.isAlive) null else withTimeoutOrNull(timeoutMs) { reply.await() }
        } catch (_: IOException) {
            null
        } finally {
            asked.remove(id)
        }
    }

    /**
     * [command] with [text] as its `file`, which is there beside the session until the engine has
     * answered: what is too long for a line.
     */
    suspend fun commandWithFile(name: String, text: String, timeoutMs: Long = COMMAND_WAIT_MS): HostEvent.Reply? {
        if (!takesCommands || stopping || !process.isAlive) return null
        return withContext(Dispatchers.IO) {
            val file = try {
                write(directory.resolve("$name-${lastId.incrementAndGet()}.json"), text)
            } catch (_: IOException) {
                // The directory goes with the run.
                return@withContext null
            }
            try {
                command(name, { put("file", file.toString()) }, timeoutMs)
            } finally {
                runCatching { Files.deleteIfExists(file) }
            }
        }
    }

    private suspend fun write(line: String): Boolean = writing.withLock {
        runner?.let { return it.say(process.pid(), line) }
        withContext(Dispatchers.IO) {
            process.outputStream.write((line + "\n").toByteArray(Charsets.UTF_8))
            process.outputStream.flush()
        }
        true
    }

    private fun answer(reply: HostEvent.Reply) {
        asked[reply.id ?: return]?.complete(reply.takeIf { it.ok })
    }

    /**
     * Waits up to [timeoutMs] for the run to say whether it serves. Blocking:
     * called off the main thread.
     */
    fun awaitStart(timeoutMs: Long): Start = try {
        start.get(timeoutMs, TimeUnit.MILLISECONDS)
    } catch (_: TimeoutException) {
        Start.Waiting
    }

    /**
     * Ends the run and returns when it is gone: stdin is closed (the engine
     * prints `ended` and leaves within two seconds by its contract), then the
     * process is terminated, which is the same to the engine and where a run
     * of [runBy] begins, then killed. The session's directory is removed.
     * May be called more than once and from any thread.
     */
    fun stop() {
        stopping = true
        runCatching { process.outputStream.close() }
        if (!stdinIsOurs || !waitFor(STOP_GRACE_MS)) {
            process.destroy()
            if (!waitFor(TERMINATE_GRACE_MS)) {
                process.destroyForcibly()
                waitFor(KILL_GRACE_MS)
            }
        }
        reader?.takeIf { it !== Thread.currentThread() }?.join(KILL_GRACE_MS)
        removeDirectory()
    }

    private fun waitFor(ms: Long): Boolean = runCatching { process.waitFor(ms, TimeUnit.MILLISECONDS) }.getOrDefault(false)

    private fun removeDirectory() = remove(directory)

    /** [onOther] is given what is no event where both come on one stream ([runBy]); null where each has its own. */
    private fun readEvents(onEvent: (HostEvent) -> Unit, onOther: ((String) -> Unit)? = null) {
        try {
            process.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.forEach { line ->
                    val event = HostEvents.parse(line)
                    if (onOther != null && event is HostEvent.Unreadable) {
                        runCatching { onOther(line.trim()) }
                        return@forEach
                    }
                    // Answers to commands are whoever asked's, not news of the run.
                    if (event is HostEvent.Reply) {
                        answer(event)
                        return@forEach
                    }
                    when (event) {
                        is HostEvent.Ready -> start.complete(Start.Ready(event.inbounds))
                        is HostEvent.Ended -> lastEnded = event
                        else -> Unit
                    }
                    runCatching { onEvent(event) }
                }
            }
        } catch (_: IOException) {
            // The stream closed under us: the process is being torn down.
        }
        asked.values.forEach { it.complete(null) }
        // stdout is closed: the engine has ended, or is about to.
        waitFor(KILL_GRACE_MS)
        start.complete(Start.Ended(lastEnded, exitCode()))
        if (!process.isAlive) removeDirectory()
    }

    companion object {
        const val SESSION_FILE = "session.json"

        /** What a run of [runBy] prints, beside its session. */
        private const val SAID_FILE = "said"

        /** The engine's contract: gone within two seconds of being told. Some room is given for a loaded machine. */
        private const val STOP_GRACE_MS = 3_000L
        private const val TERMINATE_GRACE_MS = 2_000L
        private const val KILL_GRACE_MS = 2_000L
        private const val COMMAND_WAIT_MS = 5_000L

        /**
         * Starts `run` over [session] (the session file's text). [onEvent]
         * and [onStderr] are called on threads of their own, in the order the
         * engine printed. [parent] is where the session's directory goes
         * (the system's temporary directory when null). [command] is another
         * that reads a file and is stopped the same way (`interface`).
         */
        fun run(
            binary: Path,
            session: String,
            onEvent: (HostEvent) -> Unit,
            onStderr: (String) -> Unit,
            parent: Path? = null,
            command: String = "run",
        ): HostProcess {
            val directory = privateDirectory(parent)
            val file = writeSession(directory, session)
            val process = try {
                ProcessBuilder(binary.toString(), command, "--session", file.toString())
                    .directory(directory.toFile())
                    .start()
            } catch (e: IOException) {
                runCatching { Files.deleteIfExists(file); Files.deleteIfExists(directory) }
                throw IllegalStateException("ghostlane-engine could not be started: ${e.message}", e)
            }
            val run = HostProcess(process, directory)
            run.reader = daemon("ghostlane-engine-events") { run.readEvents(onEvent) }
            daemon("ghostlane-engine-stderr") { readLines(process, onStderr) }
            return run
        }

        /**
         * [run], started by [runner] and not by this app. The events and the
         * lines for people come in one file there, and are told apart here.
         */
        suspend fun runBy(
            runner: LineRunner,
            binary: Path,
            session: String,
            onEvent: (HostEvent) -> Unit,
            onStderr: (String) -> Unit,
            parent: Path? = null,
        ): HostProcess {
            val directory = privateDirectory(parent)
            val process = try {
                val file = writeSession(directory, session)
                val said = Files.createFile(directory.resolve(SAID_FILE))
                runner.startLine(binary, listOf("run", "--session", file.toString()), said)
            } catch (e: Throwable) {
                remove(directory)
                throw e
            }
            val run = HostProcess(process, directory, stdinIsOurs = false, runner = runner.takeIf { it.takesLines })
            run.reader = daemon("ghostlane-engine-events") { run.readEvents(onEvent, onOther = onStderr) }
            return run
        }

        /**
         * A one-shot: [args] after the program, its events once it ended, or
         * an empty list when it did not end within [timeoutMs] (it is then
         * killed). Nothing is written to its stdin, which is closed at once.
         */
        fun ask(binary: Path, args: List<String>, timeoutMs: Long = 10_000L): List<HostEvent> {
            val process = ProcessBuilder(listOf(binary.toString()) + args)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            runCatching { process.outputStream.close() }
            val out = CompletableFuture.supplyAsync {
                process.inputStream.bufferedReader(Charsets.UTF_8).readLines()
            }
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                return emptyList()
            }
            val lines = runCatching { out.get(KILL_GRACE_MS, TimeUnit.MILLISECONDS) }.getOrDefault(emptyList())
            return lines.filter { it.isNotBlank() }.map { HostEvents.parse(it) }
        }

        /**
         * A new directory under [parent] that only the user may enter
         * (0700 on a file system that has POSIX permissions; elsewhere the
         * user's own profile is its protection).
         */
        fun privateDirectory(parent: Path?): Path {
            val prefix = "ghostlane-engine-"
            return if (posix()) {
                val mode = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
                if (parent != null) {
                    Files.createDirectories(parent)
                    Files.createTempDirectory(parent, prefix, mode)
                } else {
                    Files.createTempDirectory(prefix, mode)
                }
            } else {
                if (parent != null) {
                    Files.createDirectories(parent)
                    Files.createTempDirectory(parent, prefix)
                } else {
                    Files.createTempDirectory(prefix)
                }
            }
        }

        /** [text] as `session.json` in [directory], created 0600 where the system has the bits. */
        fun writeSession(directory: Path, text: String): Path = write(directory.resolve(SESSION_FILE), text)

        private fun write(file: Path, text: String): Path {
            if (posix()) {
                Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
            } else {
                Files.createFile(file)
            }
            Files.writeString(file, text)
            return file
        }

        private fun remove(directory: Path) {
            runCatching {
                Files.walk(directory).use { paths ->
                    paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
                }
            }
        }

        private fun posix(): Boolean = "posix" in FileSystems.getDefault().supportedFileAttributeViews()

        private fun readLines(process: Process, onLine: (String) -> Unit) {
            try {
                process.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.map { it.trim() }.filter { it.isNotEmpty() }.forEach { runCatching { onLine(it) } }
                }
            } catch (_: IOException) {
                // Closed with the process.
            }
        }

        private fun daemon(name: String, body: () -> Unit): Thread =
            Thread(body, name).apply { isDaemon = true; start() }
    }
}
