package org.olcbox.app.desktop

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
 * Hands a link to the app that is already running.
 *
 * Windows and Linux start a second process for a click on a link, with the link
 * as its argument. The first instance holds an exclusive lock on a file in the
 * app's own data directory for its whole life and watches a folder beside it. A
 * start that carries a link and finds the lock held leaves the link in that
 * folder and exits; a link that is no list leaves nothing and exits too, so a
 * click never opens a second app. A start without a link is not touched by any
 * of this, and a lock that cannot be told either way ends no start.
 *
 * What the running app reads from the folder came from another process, so it is
 * bounded: at most [MAX_BYTES], strict UTF-8, one line, taken within
 * [MAX_AGE_MILLIS], and only a valid import link is passed on; anything else is
 * deleted.
 */
class LinkHandoff(
    private val dir: Path,
    private val clock: () -> Long = System::currentTimeMillis
) {

    private val lockFile = dir.resolve(LOCK)
    private val inbox = dir.resolve(INBOX)
    private var channel: FileChannel? = null
    private var lock: FileLock? = null

    val holdsLock: Boolean get() = lock?.isValid == true

    private enum class Claim { Held, OtherHolds, Unknown }

    /**
     * Whether this process should go on and open a window: false only when
     * another process holds the lock and this is a link start, after leaving
     * [link] with it (a link that is no list, [link] null, leaves nothing and
     * still opens no second app). A link that could not be left is not lost:
     * this process opens a window of its own and takes it. When the lock cannot
     * be told either way, the start goes on as it always did.
     */
    fun enter(link: String?, isLinkStart: Boolean = link != null): Boolean {
        if (claim() != Claim.OtherHolds || !isLinkStart) return true
        if (link == null) return false
        return !deliver(link)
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

    /** Leaves [link] in the folder: a temporary name first, then one atomic move. */
    private fun deliver(link: String): Boolean {
        val bytes = link.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES || '\n' in link || '\r' in link) return false
        return try {
            ensureFolders()
            val name = UUID.randomUUID().toString()
            val temporary = inbox.resolve("$TEMPORARY_PREFIX$name")
            Files.write(temporary, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            Files.move(temporary, inbox.resolve("$name$SUFFIX"), StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** The links waiting in the folder, each file deleted as it is read. */
    fun take(): List<String> {
        val files = try {
            if (!Files.isDirectory(inbox, LinkOption.NOFOLLOW_LINKS)) return emptyList()
            Files.list(inbox).use { stream -> stream.filter { it.fileName.toString().endsWith(SUFFIX) }.sorted().toList() }
        } catch (_: Exception) {
            return emptyList()
        }
        return files.mapNotNull { file ->
            try {
                when {
                    !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) -> null
                    // A live app takes a file within half a second: an older one was left for an instance that died.
                    clock() - Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toMillis() > MAX_AGE_MILLIS -> null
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
        fun forThisUser(): LinkHandoff = LinkHandoff(DesktopPaths.appDataDir())

        const val MAX_BYTES = 8192
        const val MAX_AGE_MILLIS = 60_000L
        const val LOCK = "instance.lock"
        const val INBOX = "link-inbox"
        private const val SUFFIX = ".link"
        private const val TEMPORARY_PREFIX = ".tmp-"
    }
}
