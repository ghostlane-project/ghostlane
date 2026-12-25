package org.olcbox.app.desktop

import com.sun.jna.Native
import com.sun.jna.win32.StdCallLibrary
import org.olcbox.app.net.ImportLink
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

/**
 * Keeps the app one program: hands a link, or the wish to see the window, to the
 * copy that is already running.
 *
 * Windows and Linux start a second process for a click on a link, with the link
 * as its argument. The first instance holds an exclusive lock on a file in the
 * app's own data directory for its whole life and watches a folder beside it. A
 * start that carries a link and finds the lock held leaves the link in that
 * folder and exits; a link that is no list leaves nothing and exits too, so a
 * click never opens a second app. A start without a link leaves a request to
 * show the window and exits once it is taken; taken by nobody for
 * [showWaitMillis], it opens a window of its own, so that a hung copy cannot
 * lock the person out. The copy started again as administrator waits for the
 * one that started it to be gone. A lock that cannot be told either way ends no
 * start.
 *
 * What the running app reads from the folder came from another process, so it is
 * bounded: at most [MAX_BYTES], strict UTF-8, one line, taken within
 * [MAX_AGE_MILLIS], and only a valid import link is passed on; anything else is
 * deleted.
 */
class LinkHandoff(
    private val dir: Path,
    private val showWaitMillis: Long = SHOW_WAIT_MILLIS,
    private val elevatedWaitMillis: Long = ELEVATED_WAIT_MILLIS,
    /** Run before the running copy is asked to show itself. */
    private val beforeShow: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis
) {

    private val lockFile = dir.resolve(LOCK)
    private val inbox = dir.resolve(INBOX)
    private var channel: FileChannel? = null
    private var lock: FileLock? = null

    val holdsLock: Boolean get() = lock?.isValid == true

    /**
     * Whether another copy was found running and this one goes on beside it.
     * What a run leaves in the system is then the other one's, not a trace of a
     * crash to clear away.
     */
    var anotherCopyRuns = false
        private set

    private enum class Claim { Held, OtherHolds, Unknown }

    /**
     * Whether this process should go on and open a window: false when another
     * process holds the lock and has been given what this one came with: the
     * link (a link that is no list, [link] null, leaves nothing and still opens
     * no second app) or the request to show itself. A link that could not be
     * left is not lost: this process opens a window of its own and takes it.
     * [restartedElevated] is the copy started again as administrator, which
     * waits for the lock instead of leaving. When the lock cannot be told either
     * way, the start goes on as it always did.
     */
    fun enter(link: String?, isLinkStart: Boolean = link != null, restartedElevated: Boolean = false): Boolean {
        anotherCopyRuns = false
        if (claim() != Claim.OtherHolds) return true
        val goesOn = when {
            restartedElevated -> {
                waitForLock()
                true
            }
            !isLinkStart -> !askToShow()
            link == null -> false
            else -> !deliver(link)
        }
        anotherCopyRuns = goesOn && !holdsLock
        return goesOn
    }

    /** For a copy that runs beside another one: takes the lock once it is free. True while this one holds it. */
    fun takeOver(): Boolean = claim() == Claim.Held

    private fun waitForLock() {
        val until = System.nanoTime() + elevatedWaitMillis * NANOS_PER_MILLI
        while (System.nanoTime() < until) {
            Thread.sleep(POLL_MILLIS)
            if (claim() != Claim.OtherHolds) return
        }
    }

    /** True when the running copy took the request. */
    private fun askToShow(): Boolean {
        runCatching(beforeShow)
        val request = leave(ByteArray(0), SHOW_SUFFIX) ?: return false
        val until = System.nanoTime() + showWaitMillis * NANOS_PER_MILLI
        while (System.nanoTime() < until) {
            Thread.sleep(POLL_MILLIS)
            if (!Files.exists(request, LinkOption.NOFOLLOW_LINKS)) return true
            // The other copy was on its way out: this one takes its place.
            if (claim() == Claim.Held) {
                runCatching { Files.deleteIfExists(request) }
                return false
            }
        }
        // Nothing to delete means it was taken in the last moment.
        return !runCatching { Files.deleteIfExists(request) }.getOrDefault(true)
    }

    /** Takes the lock for the life of the process. */
    private fun claim(): Claim {
        if (holdsLock) return Claim.Held
        return try {
            ensureFolders()
            val opened = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            val taken = try {
                opened.tryLock()
            } catch (_: OverlappingFileLockException) {
                // Held by this same JVM through another handle.
                null
            }
            if (taken == null) {
                opened.close()
                Claim.OtherHolds
            } else {
                channel = opened
                lock = taken
                Claim.Held
            }
        } catch (_: Exception) {
            Claim.Unknown
        }
    }

    private fun ensureFolders() {
        if (!Files.isDirectory(inbox)) {
            val posix = runCatching { dir.fileSystem.supportedFileAttributeViews().contains("posix") }.getOrDefault(false)
            if (posix) {
                Files.createDirectories(inbox, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
            } else {
                Files.createDirectories(inbox)
            }
        }
        // A folder that existed already, made with wider rights, is narrowed.
        runCatching {
            if (dir.fileSystem.supportedFileAttributeViews().contains("posix")) {
                Files.setPosixFilePermissions(inbox, PosixFilePermissions.fromString("rwx------"))
            }
        }
    }

    private fun deliver(link: String): Boolean {
        val bytes = link.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES || '\n' in link || '\r' in link) return false
        return leave(bytes, SUFFIX) != null
    }

    /** Leaves a file in the folder: a temporary name first, then one atomic move. */
    private fun leave(bytes: ByteArray, suffix: String): Path? = try {
        ensureFolders()
        val name = UUID.randomUUID().toString()
        val temporary = inbox.resolve("$TEMPORARY_PREFIX$name")
        Files.write(temporary, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
        Files.move(temporary, inbox.resolve("$name$suffix"), StandardCopyOption.ATOMIC_MOVE)
    } catch (_: Exception) {
        null
    }

    private fun waiting(suffix: String): List<Path> = try {
        if (!Files.isDirectory(inbox, LinkOption.NOFOLLOW_LINKS)) {
            emptyList()
        } else {
            Files.list(inbox).use { stream -> stream.filter { it.fileName.toString().endsWith(suffix) }.sorted().toList() }
        }
    } catch (_: Exception) {
        emptyList()
    }

    // A live app takes a file within half a second: an older one was left for an instance that died.
    private fun isStale(file: Path): Boolean =
        clock() - Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toMillis() > MAX_AGE_MILLIS

    /** Whether another start asked for the window; every request is deleted as it is read. */
    fun takeShowRequest(): Boolean {
        var asked = false
        for (file in waiting(SHOW_SUFFIX)) {
            if (runCatching { !isStale(file) }.getOrDefault(false)) asked = true
            runCatching { Files.deleteIfExists(file) }
        }
        return asked
    }

    /** The links waiting in the folder, each file deleted as it is read. */
    fun take(): List<String> {
        return waiting(SUFFIX).mapNotNull { file ->
            try {
                when {
                    !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) -> null
                    isStale(file) -> null
                    else -> readLink(file)
                }
            } catch (_: Exception) {
                null
            } finally {
                runCatching { Files.deleteIfExists(file) }
            }
        }
    }

    private fun readLink(file: Path): String? {
        // One byte more than the limit tells an oversized file from one of exactly the limit.
        val bytes = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(MAX_BYTES + 1) }
        if (bytes.size > MAX_BYTES) return null
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            return null
        }
        val line = text.removeSuffix("\r\n").removeSuffix("\n")
        if ('\n' in line || '\r' in line) return null
        return line.trim().takeIf { ImportLink.payloadOf(it) != null }
    }

    fun release() {
        runCatching { lock?.release() }
        runCatching { channel?.close() }
        lock = null
        channel = null
    }

    companion object {
        /** The hand-off in the app's own data directory, which only this user can write. */
        fun forThisUser(): LinkHandoff =
            LinkHandoff(DesktopPaths.appDataDir(), beforeShow = WindowsForeground::allow)

        const val MAX_BYTES = 8192
        const val MAX_AGE_MILLIS = 60_000L
        const val SHOW_WAIT_MILLIS = 2_000L
        const val ELEVATED_WAIT_MILLIS = 10_000L
        private const val POLL_MILLIS = 50L
        private const val NANOS_PER_MILLI = 1_000_000L
        private const val SHOW_SUFFIX = ".show"
        const val LOCK = "instance.lock"
        const val INBOX = "link-inbox"
        private const val SUFFIX = ".link"
        private const val TEMPORARY_PREFIX = ".tmp-"
    }
}

/**
 * Windows lets only the program the person just started bring a window to the
 * front. This start has that right and hands it to the copy it is about to ask;
 * without it the other window only flashes in the taskbar.
 */
private object WindowsForeground {
    @Suppress("FunctionName")
    private interface User32 : StdCallLibrary {
        fun AllowSetForegroundWindow(processId: Int): Boolean
    }

    /** `ASFW_ANY`. */
    private const val ANY_PROCESS = -1

    fun allow() {
        if (DesktopPaths.os != DesktopOs.Windows) return
        runCatching { Native.load("user32", User32::class.java).AllowSetForegroundWindow(ANY_PROCESS) }
    }
}
