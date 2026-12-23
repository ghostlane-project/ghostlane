package org.olcbox.app.data.sets

import kotlinx.coroutines.test.runTest
import org.olcbox.app.data.sets.GeoFixtures.Name
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Entries taken out of a geodata file as it comes, and what is made of their records. */
class GeoFileTest {
    private fun many(code: String, count: Int) =
        GeoFixtures.sites(code, *Array(count) { Name(GeoFixtures.DOMAIN, "name-$it.$code.example") })

    private val small = GeoFixtures.sites("SMALL", Name(GeoFixtures.DOMAIN, "a.example"), Name(GeoFixtures.FULL, "b.example"))
    private val large = many("large", 60_000)
    private val last = GeoFixtures.sites("Last", Name(GeoFixtures.KEYWORD, "ads"))
    private val file = many("first", 300) + small + large + last + many("after", 100)

    private fun records(entry: ByteArray?) = GeoFixtures.read(GeoRecords.file(listOf("x" to listOf(GeoRecords.names(assertNotNull(entry), emptyList(), 1000)!!))))

    @Test fun anEntryIsFoundWhateverPortionsTheFileComesIn() = runTest {
        for (portion in listOf(1, 7, 4_096, 65_536, Int.MAX_VALUE)) {
            val cutter = GeoCutter(setOf("small", "LAST", "missing"))
            assertTrue(cutter.read(GeoFixtures.Bytes(file, portion), canJump = false))
            assertEquals(setOf("SMALL", "LAST"), cutter.found.keys, "$portion")
            assertEquals(listOf("domain:a.example", "full:b.example"), records(cutter.found["SMALL"])["X"])
            assertEquals(listOf("keyword:ads"), records(cutter.found["LAST"])["X"])
        }
    }

    @Test fun nothingIsReadBehindTheLastEntryAskedFor() = runTest {
        val bytes = GeoFixtures.Bytes(file, 512)
        assertTrue(GeoCutter(setOf("small")).read(bytes, canJump = false))
        val upTo = file.size - large.size - last.size - many("after", 100).size
        assertTrue(bytes.served <= upTo + 512, "${bytes.served} of $upTo")
    }

    /** Over an entry worth a request of its own the reading stops, and goes on from where the next begins. */
    @Test fun aLargeEntryNobodyAskedForIsJumpedOver() = runTest {
        assertTrue(large.size > 1_500_000)
        val cutter = GeoCutter(setOf("small", "last"))
        val first = GeoFixtures.Bytes(file, 16_384)
        assertFalse(cutter.read(first, canJump = true))
        val end = file.size - last.size - many("after", 100).size
        assertEquals(end.toLong(), cutter.position)
        assertTrue(first.served < file.size / 4, "${first.served}")
        val second = GeoFixtures.Bytes(file, 16_384, at = end)
        assertTrue(cutter.read(second, canJump = true))
        assertEquals(setOf("SMALL", "LAST"), cutter.found.keys)
    }

    @Test fun anEntryLargerThanTheAppKeepsIsLeftOutAndTheRestIsNot() = runTest {
        val cutter = GeoCutter(setOf("large", "last"), GeoCutter.Limits(entry = 1024 * 1024))
        assertTrue(cutter.read(GeoFixtures.Bytes(file, 65_536), canJump = false))
        assertEquals(setOf("LAST"), cutter.found.keys)
        val together = GeoCutter(setOf("first", "small"), GeoCutter.Limits(kept = small.size))
        together.read(GeoFixtures.Bytes(file, 65_536), canJump = false)
        assertEquals(setOf("SMALL"), together.found.keys)
    }

    @Test fun aFileThatIsNoneIsRefused() = runTest {
        suspend fun refused(bytes: ByteArray, limits: GeoCutter.Limits = GeoCutter.Limits()) = assertFailsWith<GeoFileException> {
            GeoCutter(setOf("nothing"), limits).read(GeoFixtures.Bytes(bytes, 4_096), canJump = false)
        }
        refused("<!doctype html><title>Not found</title>".encodeToByteArray())
        // Cut short in an entry, and with a length that never ends.
        refused(file.copyOf(file.size - 5))
        refused(byteArrayOf(0x0a) + ByteArray(12) { -1 })
        // Larger than the app reads, whatever is in it.
        refused(file, GeoCutter.Limits(read = 100_000))
    }

    @Test fun anEmptyFileHasNothingInIt() = runTest {
        val cutter = GeoCutter(setOf("small"))
        assertTrue(cutter.read(GeoFixtures.Bytes(ByteArray(0), 16), canJump = true))
        assertTrue(cutter.found.isEmpty())
    }

    private suspend fun taken(entry: ByteArray, code: String): ByteArray =
        GeoCutter(setOf(code)).also { it.read(GeoFixtures.Bytes(entry, 4_096), canJump = false) }.found.getValue(code.uppercase())

    /** The core refuses a whole file over one such record, and the tunnel with it. */
    @Test fun recordsTheCoreWouldRefuseAreLeftOut() = runTest {
        val entry = GeoFixtures.sites(
            "odd",
            Name(GeoFixtures.DOMAIN, "good.example"),
            Name(GeoFixtures.DOMAIN, ""),
            Name(GeoFixtures.DOMAIN, "пример.рф"),
            Name(GeoFixtures.FULL, "with space.example"),
            Name(GeoFixtures.DOMAIN, "x".repeat(254)),
            Name(9, "unknown.kind"),
            Name(GeoFixtures.PATTERN, "(?i)ads"),
            Name(GeoFixtures.PATTERN, "^ads\\d+\\."),
            Name(GeoFixtures.KEYWORD, "ads")
        )
        val names = assertNotNull(GeoRecords.names(taken(entry, "odd"), emptyList(), 100))
        assertEquals(3, names.count)
        assertEquals(
            listOf("domain:good.example", "regexp:^ads[0-9]+\\.", "keyword:ads"),
            GeoFixtures.read(GeoRecords.file(listOf("odd" to listOf(names))))["ODD"]
        )
    }

    @Test fun onlyNamesWithEveryAttributeAskedForAreTaken() = runTest {
        val entry = GeoFixtures.sites(
            "google",
            Name(GeoFixtures.DOMAIN, "both.example", "cn", "ads"),
            Name(GeoFixtures.DOMAIN, "cn.example", "cn"),
            Name(GeoFixtures.DOMAIN, "neither.example")
        )
        val taken = taken(entry, "google")
        assertEquals(3, GeoRecords.names(taken, emptyList(), 100)?.count)
        assertEquals(2, GeoRecords.names(taken, listOf("cn"), 100)?.count)
        assertEquals(1, GeoRecords.names(taken, listOf("cn", "ads"), 100)?.count)
        assertEquals(0, GeoRecords.names(taken, listOf("!cn"), 100)?.count)
    }

    @Test fun rangesAreCopiedAndImpossibleOnesLeftOut() = runTest {
        val entry = GeoFixtures.entry(
            "some",
            listOf(
                GeoFixtures.range("192.0.2.0", 24),
                GeoFixtures.range("192.0.2.0", 33),
                GeoFixtures.range(ByteArray(16) { 1 }, 128),
                GeoFixtures.range(ByteArray(16) { 1 }, 129),
                GeoFixtures.range(ByteArray(5), 8)
            )
        )
        val ranges = assertNotNull(GeoRecords.addresses(taken(entry, "some"), 100))
        assertEquals(2, ranges.count)
        assertEquals("192.0.2.0/24", GeoFixtures.read(GeoRecords.file(listOf("some-ip" to listOf(ranges)))).getValue("SOME-IP").first())
        assertNull(GeoRecords.addresses(taken(entry, "some"), 1), "more than there is room for")
    }

    /** A file that says "everything" would send everything straight out, or nowhere. */
    @Test fun aGoodPartOfTheNetworkIsNoRangeOfASet() = runTest {
        val entry = GeoFixtures.entry(
            "all",
            listOf(
                GeoFixtures.range("0.0.0.0", 0), GeoFixtures.range("128.0.0.0", 1), GeoFixtures.range(ByteArray(16), 0),
                GeoFixtures.range("16.0.0.0", 4), GeoFixtures.range(ByteArray(16) { 0x20 }, 8)
            )
        )
        val taken = taken(entry, "all")
        assertEquals(2, GeoRecords.addresses(taken, 100, narrow = true)?.count)
        assertEquals(5, GeoRecords.addresses(taken, 100)?.count)
    }

    /** `reverse_match`: every address but these. Read as a list it would say the opposite. */
    @Test fun anEntryOfEveryAddressButItsOwnIsNotCarried() = runTest {
        val not = ProtoWriter(8).apply { varintField(3, 1) }.bytes()
        val entry = GeoFixtures.entry("not", listOf(GeoFixtures.range("192.0.2.0", 24)), after = not)
        assertNull(GeoRecords.addresses(taken(entry, "not"), 100))
    }

    @Test fun anItemThatNamesItselfNeedsNoFile() {
        val named = listOf("full:exact.example", "keyword:bank", "regexp:^ads\\d", "domain:ir").map { assertNotNull(GeoRecords.name(it), it) }
        assertEquals(
            mapOf("BLOCK" to listOf("full:exact.example", "keyword:bank", "regexp:^ads[0-9]", "domain:ir"), "DIRECT" to emptyList()),
            GeoFixtures.read(GeoRecords.file(listOf("block" to named, "direct" to emptyList())))
        )
        assertNull(GeoRecords.name("geosite:cn"))
    }

    @Test fun aMessageIsReadBackAsItWasWritten() {
        val written = ProtoWriter(1).apply { varintField(1, Long.MAX_VALUE); field(2, ByteArray(300) { it.toByte() }, 0, 300); varintField(3, 0) }.bytes()
        val read = ProtoReader(written)
        assertTrue(read.next() && read.value == Long.MAX_VALUE)
        assertTrue(read.next() && read.isBytes)
        assertContentEquals(ByteArray(300) { it.toByte() }, written.copyOfRange(read.start, read.end))
        assertTrue(read.next() && read.field == 3 && read.value == 0L)
        assertFalse(read.next())
        // One that claims more bytes than there are ends there.
        assertFalse(ProtoReader(byteArrayOf(0x12, 0x7f, 1)).next())
    }
}
