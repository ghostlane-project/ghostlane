package org.olcbox.app.data.sets

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The folder the sets are kept in, and the one the core reads. */
class FileProviderSetsStoreTest {
    private val scratch: File = Files.createTempDirectory("provider-sets").toFile()
    private val dir = File(scratch, "sets")
    private val core = File(scratch, "geodata")
    private val store = FileProviderSetsStore(dir, core)

    @AfterTest
    fun clean() {
        scratch.deleteRecursively()
    }

    @Test
    fun aFileIsWrittenReplacedReadAndDeleted() {
        assertEquals(emptyList(), store.names())
        assertNull(store.size("a.dat"))
        assertNull(store.read("a.dat"))
        assertTrue(store.write("a.dat", byteArrayOf(1, 2, 3)))
        assertEquals(3L, store.size("a.dat"))
        assertContentEquals(byteArrayOf(1, 2, 3), store.read("a.dat"))
        assertEquals(listOf("a.dat"), store.names())
        store.delete("a.dat")
        store.delete("a.dat")
        assertEquals(emptyList(), store.names())
    }

    @Test
    fun theCoreIsHandedACopyBesideItsOtherLists() {
        core.mkdirs()
        File(core, "refilter.dat").writeText("the app's own")
        assertNull(store.handToCore("a.dat", "listed.dat"))
        store.write("a.dat", byteArrayOf(1))
        assertEquals(core.absolutePath, store.handToCore("a.dat", "listed.dat"))
        assertContentEquals(byteArrayOf(1), File(core, "listed.dat").readBytes())
        assertContentEquals(byteArrayOf(1), store.read("a.dat"))
        assertEquals(setOf("refilter.dat", "listed.dat"), core.list()?.toSet())
    }

    /** The core keeps the list it compiled while the file is the same one, so the same bytes are not put again. */
    @Test
    fun theCoresFileStaysWhereItAlreadyHoldsTheSameBytes() {
        var placed = 0
        val counted = FileProviderSetsStore(dir, core) { from, to -> placed++; DesktopProviderSets.replace(from, to) }
        val bytes = ByteArray(200_000) { it.toByte() }
        assertTrue(counted.write("a.dat", bytes))
        repeat(2) { assertEquals(core.absolutePath, counted.handToCore("a.dat", "listed.dat")) }
        assertEquals(2, placed, "the file itself, and the core's copy once")
        // Another byte near the end, at the same length.
        assertTrue(counted.write("a.dat", bytes.copyOf().also { it[199_999] = 0 }))
        assertEquals(core.absolutePath, counted.handToCore("a.dat", "listed.dat"))
        assertEquals(4, placed)
        assertContentEquals(counted.read("a.dat"), File(core, "listed.dat").readBytes())
    }

    /** With the replacing move the desktop uses, on every system. */
    @Test
    fun aFileInPlaceIsReplaced() {
        val desktop = FileProviderSetsStore(dir, core, DesktopProviderSets::replace)
        for (value in byteArrayOf(1, 2)) {
            assertTrue(desktop.write("a.dat", byteArrayOf(value)))
            assertEquals(core.absolutePath, desktop.handToCore("a.dat", "listed.dat"))
            assertContentEquals(byteArrayOf(value), File(core, "listed.dat").readBytes())
        }
        assertEquals(listOf("a.dat"), desktop.names())
    }

    /** A folder that cannot be made, and a file that cannot be put in place: false, and nothing half written. */
    @Test
    fun aFailureIsAnAnswerAndLeavesNothingBehind() {
        dir.writeText("a file where the folder should be")
        assertFalse(store.write("a.dat", byteArrayOf(1)))
        assertTrue(dir.delete())
        val stuck = FileProviderSetsStore(dir, core) { _, _ -> false }
        assertFalse(stuck.write("a.dat", byteArrayOf(1)))
        assertEquals(emptyList(), stuck.names())
    }
}
