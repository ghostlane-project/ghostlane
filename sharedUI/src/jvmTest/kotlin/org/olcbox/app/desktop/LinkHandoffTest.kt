package org.olcbox.app.desktop

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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

    @Test fun aSecondStartWithoutALinkRunsAsItDoesToday() {
        withTempDir { dir ->
            val first = LinkHandoff(dir)
            val second = LinkHandoff(dir)
            try {
                assertTrue(first.enter(null))
                assertTrue(second.enter(null))
                assertFalse(second.holdsLock)
                assertTrue(inboxFiles(dir).isEmpty())
            } finally {
                first.release()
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
}
