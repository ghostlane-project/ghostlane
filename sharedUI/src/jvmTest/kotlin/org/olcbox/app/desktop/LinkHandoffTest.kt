package org.olcbox.app.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The first program of [LinkHandoffTest.aSecondProgramReachesTheFirst]. */
object LinkHandoffHolder {
    @JvmStatic fun main(args: Array<String>) {
        val handoff = LinkHandoff(Path.of(args[0]))
        check(handoff.enter(null) && handoff.holdsLock)
        println("held")
        while (!handoff.takeShowRequest()) Thread.sleep(50)
        println("show")
    }
}

class LinkHandoffTest {

    private val link = "ghostlane://add/https://example.org/list/abc"

    private fun inboxFiles(dir: Path): List<Path> {
        val inbox = dir.resolve(LinkHandoff.INBOX)
        if (!Files.isDirectory(inbox)) return emptyList()
        return Files.list(inbox).use { it.toList() }
    }

    @Test fun theFirstStartHoldsTheLockAndRunsWithItsOwnLink() {
        withTempDir { dir ->
            val first = LinkHandoff(dir)
            try {
                assertTrue(first.enter(link))
                assertTrue(first.holdsLock)
                assertTrue(inboxFiles(dir).isEmpty())
            } finally {
                first.release()
            }
        }
    }

    @Test fun aSecondStartWithALinkLeavesItInTheFolderAndIsToldToExit() {
        withTempDir { dir ->
            val first = LinkHandoff(dir)
            val second = LinkHandoff(dir)
            try {
                assertTrue(first.enter(null))
                assertFalse(second.enter(link))
                assertFalse(second.holdsLock)
                assertEquals(1, inboxFiles(dir).size)
                assertEquals(listOf(link), first.take())
                assertTrue(inboxFiles(dir).isEmpty())
            } finally {
                first.release()
            }
        }
    }

    /** Runs [holder]'s side of the poll until it has seen one request to show itself. */
    private fun answerOneShowRequest(holder: LinkHandoff): Thread = thread {
        val until = System.nanoTime() + 10_000_000_000L
        while (!holder.takeShowRequest() && System.nanoTime() < until) Thread.sleep(20)
    }

    @Test fun aSecondStartWithoutALinkAsksTheFirstToShowItselfAndExits() {
        withTempDir { dir ->
            val first = LinkHandoff(dir)
            var allowed = false
            val second = LinkHandoff(dir, showWaitMillis = 10_000, beforeShow = { allowed = true })
            try {
                assertTrue(first.enter(null))
                val poll = answerOneShowRequest(first)
                assertFalse(second.enter(null))
                poll.join()
                assertTrue(allowed)
                assertTrue(inboxFiles(dir).isEmpty())
                // A request is no link.
                assertTrue(first.take().isEmpty())
            } finally {
                first.release()
            }
        }
    }

    @Test fun aHungCopyCannotLockThePersonOut() {
        withTempDir { dir ->
            val first = LinkHandoff(dir)
            val second = LinkHandoff(dir, showWaitMillis = 200)
            try {
                assertTrue(first.enter(null))
                assertTrue(second.enter(null))
                assertFalse(second.holdsLock)
                // It runs beside the first, whose traces in the system are not a crash's.
                assertTrue(second.anotherCopyRuns)
                assertTrue(inboxFiles(dir).isEmpty())
            } finally {
                first.release()
            }
        }
    }

    @Test fun aCopyThatRanBesideAHungOneTakesItsPlaceOnceItIsGone() {
        withTempDir { dir ->
            val first = LinkHandoff(dir)
            val second = LinkHandoff(dir, showWaitMillis = 200)
            val third = LinkHandoff(dir)
            try {
                assertTrue(first.enter(null))
                assertTrue(second.enter(null))
                assertFalse(second.takeOver())
                first.release()
                assertTrue(second.takeOver())
                assertTrue(second.holdsLock)
                // The next pressed link reaches it instead of opening a third app.
                assertFalse(third.enter(link))
                assertEquals(listOf(link), second.take())
            } finally {
                first.release()
                second.release()
            }
        }
    }

    @Test fun aStartWhileTheFirstIsLeavingTakesItsPlace() {
        withTempDir { dir ->
            val first = LinkHandoff(dir)
            val second = LinkHandoff(dir, showWaitMillis = 10_000)
            try {
                assertTrue(first.enter(null))
                val leaving = thread { Thread.sleep(200); first.release() }
                assertTrue(second.enter(null))
                leaving.join()
                assertTrue(second.holdsLock)
                assertFalse(second.anotherCopyRuns)
                assertTrue(inboxFiles(dir).isEmpty())
            } finally {
                second.release()
            }
        }
    }

    @Test fun theCopyStartedAsAdministratorWaitsForTheOldOneToGo() {
        withTempDir { dir ->
            val first = LinkHandoff(dir)
            val second = LinkHandoff(dir, elevatedWaitMillis = 10_000)
            try {
                assertTrue(first.enter(null))
                val leaving = thread { Thread.sleep(300); first.release() }
                assertTrue(second.enter(null, restartedElevated = true))
                leaving.join()
                assertTrue(second.holdsLock)
                assertFalse(second.anotherCopyRuns)
                assertTrue(inboxFiles(dir).isEmpty())
            } finally {
                second.release()
            }
        }
    }

    /** Two programs, as they really are: a lock and a folder are all they share. */
    @Test fun aSecondProgramReachesTheFirst() {
        withTempDir { dir ->
            val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
            val holder = ProcessBuilder(
                java, "-cp", System.getProperty("java.class.path"),
                "org.olcbox.app.desktop.LinkHandoffHolder", dir.toString()
            ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
            try {
                val output = holder.inputStream.bufferedReader()
                assertEquals("held", output.readLine())
                val second = LinkHandoff(dir, showWaitMillis = 10_000)
                assertFalse(second.enter(null))
                assertEquals("show", output.readLine())
            } finally {
                holder.destroyForcibly()
                holder.waitFor(10, TimeUnit.SECONDS)
            }
        }
    }

    @Test fun theLockIsFreeAgainWhenTheHolderLetsGo() {
        withTempDir { dir ->
            val first = LinkHandoff(dir)
            assertTrue(first.enter(null))
            first.release()
            val next = LinkHandoff(dir)
            try {
                assertTrue(next.enter(link))
                assertTrue(next.holdsLock)
            } finally {
                next.release()
            }
        }
    }

    @Test fun twoLinksBothArriveWithoutOneReplacingTheOther() {
        withTempDir { dir ->
            val first = LinkHandoff(dir)
            val second = LinkHandoff(dir)
            try {
                first.enter(null)
                second.enter(link)
                second.enter("proofkit://add?url=https%3A%2F%2Fexample.org%2Fb")
                assertEquals(2, first.take().toSet().size)
            } finally {
                first.release()
            }
        }
    }

    private fun drop(dir: Path, name: String, bytes: ByteArray) {
        val inbox = dir.resolve(LinkHandoff.INBOX)
        Files.createDirectories(inbox)
        Files.write(inbox.resolve(name), bytes)
    }

    @Test fun aFileOverTheLimitIsDeletedAndIgnored() {
        withTempDir { dir ->
            val handoff = LinkHandoff(dir)
            val big = (link + "a".repeat(LinkHandoff.MAX_BYTES)).toByteArray()
            drop(dir, "big.link", big)
            assertTrue(handoff.take().isEmpty())
            assertTrue(inboxFiles(dir).isEmpty())
        }
    }

    @Test fun aFileOfExactlyTheLimitIsRead() {
        withTempDir { dir ->
            val handoff = LinkHandoff(dir)
            val text = link + "a".repeat(LinkHandoff.MAX_BYTES - link.length)
            drop(dir, "edge.link", text.toByteArray())
            assertEquals(listOf(text), handoff.take())
        }
    }

    @Test fun aFileWithTwoLinesIsDeletedAndIgnored() {
        withTempDir { dir ->
            val handoff = LinkHandoff(dir)
            drop(dir, "two.link", "$link\n$link".toByteArray())
            drop(dir, "cr.link", "$link\r--olcbox-start-vpn-after-elevation".toByteArray())
            assertTrue(handoff.take().isEmpty())
            assertTrue(inboxFiles(dir).isEmpty())
        }
    }

    @Test fun aTrailingLineEndIsAllowed() {
        withTempDir { dir ->
            val handoff = LinkHandoff(dir)
            drop(dir, "one.link", "$link\n".toByteArray())
            assertEquals(listOf(link), handoff.take())
        }
    }

    @Test fun aFileThatIsNoLinkIsDeletedAndIgnored() {
        withTempDir { dir ->
            val handoff = LinkHandoff(dir)
            drop(dir, "a.link", "https://example.org/".toByteArray())
            drop(dir, "b.link", "--olcbox-start-vpn-after-elevation".toByteArray())
            drop(dir, "c.link", ByteArray(0))
            assertTrue(handoff.take().isEmpty())
            assertTrue(inboxFiles(dir).isEmpty())
        }
    }

    @Test fun aFileThatIsNotUtf8IsDeletedAndIgnored() {
        withTempDir { dir ->
            val handoff = LinkHandoff(dir)
            drop(dir, "bad.link", byteArrayOf(0x67, 0x68, 0xC3.toByte(), 0x28))
            assertTrue(handoff.take().isEmpty())
            assertTrue(inboxFiles(dir).isEmpty())
        }
    }

    @Test fun anOldShowRequestIsDeletedAndNotObeyed() {
        withTempDir { dir ->
            val handoff = LinkHandoff(dir) { 1_060_001L }
            dropAt(dir, "a.show", "", 1_000_000L)
            assertFalse(handoff.takeShowRequest())
            assertTrue(inboxFiles(dir).isEmpty())
        }
    }

    @Test fun aHalfWrittenTemporaryFileIsNotRead() {
        withTempDir { dir ->
            val handoff = LinkHandoff(dir)
            drop(dir, ".tmp-123", link.toByteArray())
            assertTrue(handoff.take().isEmpty())
            assertEquals(1, inboxFiles(dir).size)
        }
    }

    @Test fun anOversizedLinkIsNotHandedOver() {
        withTempDir { dir ->
            val first = LinkHandoff(dir)
            val second = LinkHandoff(dir)
            try {
                first.enter(null)
                val huge = link + "a".repeat(LinkHandoff.MAX_BYTES)
                // Not delivered, so the caller runs by itself with it rather than losing it.
                assertTrue(second.enter(huge))
                assertTrue(inboxFiles(dir).isEmpty())
            } finally {
                first.release()
            }
        }
    }

    @Test fun theFolderIsMadeForTheUserOnlyWhereThePlatformHasModes() {
        withTempDir { dir ->
            val handoff = LinkHandoff(dir)
            try {
                handoff.enter(null)
                handoff.take()
                val inbox = dir.resolve(LinkHandoff.INBOX)
                if (Files.getFileStore(inbox).supportsFileAttributeView("posix")) {
                    val modes = Files.getPosixFilePermissions(inbox).map { it.name }.toSet()
                    assertEquals(setOf("OWNER_READ", "OWNER_WRITE", "OWNER_EXECUTE"), modes)
                }
            } finally {
                handoff.release()
            }
        }
    }

    private fun dropAt(dir: Path, name: String, text: String, modified: Long) {
        drop(dir, name, text.toByteArray())
        Files.setLastModifiedTime(dir.resolve(LinkHandoff.INBOX).resolve(name), java.nio.file.attribute.FileTime.fromMillis(modified))
    }

    @Test fun aFileLeftForSixtySecondsIsStillTaken() {
        withTempDir { dir ->
            val handoff = LinkHandoff(dir) { 1_060_000L }
            dropAt(dir, "a.link", link, 1_000_000L)
            assertEquals(listOf(link), handoff.take())
        }
    }

    @Test fun aFileLeftForLongerThanThatWasLeftForAnAppThatIsGoneAndIsDeletedUnread() {
        withTempDir { dir ->
            val handoff = LinkHandoff(dir) { 1_060_001L }
            dropAt(dir, "a.link", link, 1_000_000L)
            assertTrue(handoff.take().isEmpty())
            assertTrue(inboxFiles(dir).isEmpty())
        }
    }

    @Test fun aMalformedLinkStartWhileAnotherProcessHoldsTheLockExitsAndLeavesNothing() {
        withTempDir { dir ->
            val first = LinkHandoff(dir)
            val second = LinkHandoff(dir)
            try {
                assertTrue(first.enter(null, isLinkStart = false))
                assertFalse(second.enter(null, isLinkStart = true))
                assertTrue(inboxFiles(dir).isEmpty())
            } finally {
                first.release()
            }
        }
    }

    @Test fun aMalformedLinkStartWithTheLockFreeGoesOn() {
        withTempDir { dir ->
            val only = LinkHandoff(dir)
            try {
                assertTrue(only.enter(null, isLinkStart = true))
                assertTrue(only.holdsLock)
            } finally {
                only.release()
            }
        }
    }

    @Test fun aMalformedLinkStartWhereTheLockCannotBeToldGoesOn() {
        withTempDir { dir ->
            val notADirectory = dir.resolve("file")
            Files.writeString(notADirectory, "x")
            val handoff = LinkHandoff(notADirectory)
            assertTrue(handoff.enter(null, isLinkStart = true))
            assertFalse(handoff.holdsLock)
            assertTrue(handoff.enter(link))
        }
    }
}
