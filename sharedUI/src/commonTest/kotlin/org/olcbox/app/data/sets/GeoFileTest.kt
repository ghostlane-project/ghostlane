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

    private fun records(entry: ByteArray?) = GeoFixtures.read(GeoFixtures.file(listOf("x" to listOf(GeoFixtures.names(assertNotNull(entry))))))

    @Test fun anEntryIsFoundWhateverPortionsTheFileComesIn() = runTest {
        for (portion in listOf(1, 7, 4_096, 65_536, Int.MAX_VALUE)) {
            val taken = GeoFixtures.Taken()
            val cutter = GeoCutter(setOf("small", "LAST", "missing"), taken)
            assertTrue(cutter.read(GeoFixtures.Bytes(file, portion), canJump = false))
            assertEquals(setOf("SMALL", "LAST"), taken.found.keys, "$portion")
            assertEquals(listOf("domain:a.example", "full:b.example"), records(taken.found["SMALL"])["X"])
            assertEquals(listOf("keyword:ads"), records(taken.found["LAST"])["X"])
        }
    }

    @Test fun nothingIsReadBehindTheLastEntryAskedFor() = runTest {
        val bytes = GeoFixtures.Bytes(file, 512)
        assertTrue(GeoCutter(setOf("small"), GeoFixtures.Taken()).read(bytes, canJump = false))
        val upTo = file.size - large.size - last.size - many("after", 100).size
        assertTrue(bytes.served <= upTo + 512, "${bytes.served} of $upTo")
    }

    /** Over an entry worth a request of its own the reading stops, and goes on from where the next begins. */
    @Test fun aLargeEntryNobodyAskedForIsJumpedOver() = runTest {
        assertTrue(large.size > 1_500_000)
        val taken = GeoFixtures.Taken()
        val cutter = GeoCutter(setOf("small", "last"), taken)
        val first = GeoFixtures.Bytes(file, 16_384)
        assertFalse(cutter.read(first, canJump = true))
        val end = file.size - last.size - many("after", 100).size
        assertEquals(end.toLong(), cutter.position)
        assertTrue(first.served < file.size / 4, "${first.served}")
        val second = GeoFixtures.Bytes(file, 16_384, at = end)
        assertTrue(cutter.read(second, canJump = true))
        assertEquals(setOf("SMALL", "LAST"), taken.found.keys)
    }

    @Test fun anEntryLargerThanTheAppKeepsIsLeftOutAndTheRestIsNot() = runTest {
        val taken = GeoFixtures.Taken()
        val cutter = GeoCutter(setOf("large", "last"), taken, GeoCutter.Limits(entry = 1024 * 1024))
        assertTrue(cutter.read(GeoFixtures.Bytes(file, 65_536), canJump = false))
        assertEquals(setOf("LAST"), taken.found.keys)
        // It is not downloaded where it can be jumped over, nor when nothing behind it is wanted.
        val jumping = GeoCutter(setOf("large", "last"), GeoFixtures.Taken(), GeoCutter.Limits(entry = 1024 * 1024))
        assertFalse(jumping.read(GeoFixtures.Bytes(file, 65_536), canJump = true))
        val all = GeoFixtures.Bytes(file, 65_536)
        assertTrue(GeoCutter(setOf("large"), GeoFixtures.Taken(), GeoCutter.Limits(entry = 1024 * 1024)).read(all, canJump = false))
        assertTrue(all.served < 300_000, "${all.served}")
        val together = GeoFixtures.Taken()
        GeoCutter(setOf("first", "small"), together, GeoCutter.Limits(kept = small.size))
            .read(GeoFixtures.Bytes(file, 65_536), canJump = false)
        assertEquals(setOf("SMALL"), together.found.keys)
    }

    @Test fun aFileThatIsNoneIsRefused() = runTest {
        suspend fun refused(bytes: ByteArray, limits: GeoCutter.Limits = GeoCutter.Limits()) = assertFailsWith<GeoFileException> {
            GeoCutter(setOf("nothing"), GeoFixtures.Taken(), limits).read(GeoFixtures.Bytes(bytes, 4_096), canJump = false)
        }
        refused("<!doctype html><title>Not found</title>".encodeToByteArray())
        // Cut short in an entry, and with a length that never ends.
        refused(file.copyOf(file.size - 5))
        refused(byteArrayOf(0x0a) + ByteArray(12) { -1 })
        // Larger than the app reads, whatever is in it.
        refused(file, GeoCutter.Limits(read = 100_000))
    }

    @Test fun anEmptyFileHasNothingInIt() = runTest {
        val taken = GeoFixtures.Taken()
        assertTrue(GeoCutter(setOf("small"), taken).read(GeoFixtures.Bytes(ByteArray(0), 16), canJump = true))
        assertTrue(taken.found.isEmpty())
    }

    private suspend fun taken(entry: ByteArray, code: String, portion: Int = 4_096): ByteArray =
        GeoFixtures.Taken().also { GeoCutter(setOf(code), it).read(GeoFixtures.Bytes(entry, portion), canJump = false) }
            .found.getValue(code.uppercase())

    /** The stream may be cut anywhere, also between two numbers of a record's head and inside its name. */
    @Test fun recordsCutAtEveryPlaceComeOutWhole() = runTest {
        val entry = GeoFixtures.sites("cut", *Array(40) { Name(GeoFixtures.DOMAIN, "n$it.example", "cn") })
        val whole = taken(entry, "cut", Int.MAX_VALUE)
        assertEquals(40, GeoFixtures.names(whole).count)
        for (at in 1 until entry.size) {
            val parts = GeoFixtures.Taken()
            var from = 0
            GeoCutter(setOf("cut"), parts).read({ into, offset, length ->
                if (from == entry.size) return@read -1
                val count = minOf(length, (if (from < at) at else entry.size) - from)
                entry.copyInto(into, offset, from, from + count)
                from += count
                count
            }, canJump = false)
            assertContentEquals(whole, parts.found.getValue("CUT"), "cut at $at")
        }
        for (portion in listOf(1, 2, 3, 5, 19, 20, 21)) assertContentEquals(whole, taken(entry, "cut", portion), "$portion")
    }

    /** The core would refuse such a record, and nothing that long is ever held. */
    @Test fun aRecordLongerThanSixtyFourKilobytesIsLeftOut() = runTest {
        val entry = GeoFixtures.sites(
            "long",
            Name(GeoFixtures.DOMAIN, "before.example"),
            Name(GeoFixtures.DOMAIN, "x".repeat(70_000)),
            Name(GeoFixtures.PATTERN, "y".repeat(200_000)),
            Name(GeoFixtures.DOMAIN, "after.example")
        )
        for (portion in listOf(4_096, Int.MAX_VALUE)) {
            assertEquals(
                listOf("domain:before.example", "domain:after.example"),
                records(taken(entry, "long", portion))["X"]
            )
        }
    }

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
        val names = GeoFixtures.names(taken(entry, "odd"))
        assertEquals(3, names.count)
        assertEquals(
            listOf("domain:good.example", "regexp:^ads[0-9]+\\.", "keyword:ads"),
            GeoFixtures.read(GeoFixtures.file(listOf("odd" to listOf(names))))["ODD"]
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
        assertEquals(3, GeoFixtures.names(taken).count)
        assertEquals(2, GeoFixtures.names(taken, listOf("cn")).count)
        assertEquals(1, GeoFixtures.names(taken, listOf("cn", "ads")).count)
        assertEquals(1, GeoFixtures.names(taken, listOf("ads", "cn", "ads")).count)
        assertEquals(0, GeoFixtures.names(taken, listOf("!cn")).count)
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
        val ranges = GeoFixtures.addresses(taken(entry, "some"))
        assertEquals(2, ranges.count)
        assertEquals("192.0.2.0/24", GeoFixtures.read(GeoFixtures.file(listOf("some-ip" to listOf(ranges)))).getValue("SOME-IP").first())
    }

    /** The core refuses a whole configuration over a record with anything in it but an address and a prefix. */
    @Test fun aRangeIsWrittenAnew() = runTest {
        val plain = GeoFixtures.range("192.0.2.0", 24)
        val more = ProtoWriter(256).apply { raw(plain, 0, plain.size); field(9, ByteArray(200), 0, 200) }.bytes()
        val torn = plain + byteArrayOf(0x1a, 0x7f)
        val narrowest = GeoFixtures.range(ByteArray(16) { 1 }, 128)
        val entry = GeoFixtures.entry("some", listOf(more, torn, plain, narrowest))
        val written = ProtoWriter(64).apply { repeat(3) { field(2, plain, 0, plain.size) }; field(2, narrowest, 0, narrowest.size) }.bytes()
        assertContentEquals(written, GeoFixtures.addresses(taken(entry, "some")).bytes)
    }

    /** What stops being an entry half way may have lost anything: it says so, and the one behind it is read. */
    @Test fun anEntryThatBreaksOffSaysSo() = runTest {
        val whole = GeoFixtures.name(Name(GeoFixtures.DOMAIN, "a.example"))
        // A field past the entry's end, a group (which nobody writes any more), a number that does not end.
        for (after in listOf(GeoFixtures.BREAK, byteArrayOf(0x0b), ByteArray(3) { -1 }, byteArrayOf(0x09, 1))) {
            val taken = GeoFixtures.Taken()
            val both = GeoFixtures.entry("torn", listOf(whole), after) + GeoFixtures.entry("next", listOf(whole))
            GeoCutter(setOf("torn", "next"), taken).read(GeoFixtures.Bytes(both, 7), canJump = false)
            assertEquals(setOf("TORN", "NEXT"), taken.found.keys)
            assertEquals(setOf("TORN"), taken.broken)
        }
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
        assertEquals(2, GeoFixtures.addresses(taken, narrow = true).count)
        assertEquals(5, GeoFixtures.addresses(taken).count)
    }

    /** `reverse_match`: every address but these. Read as a list it would say the opposite. */
    @Test fun anEntryOfEveryAddressButItsOwnSaysSo() = runTest {
        val not = ProtoWriter(8).apply { varintField(3, 1) }.bytes()
        val entry = GeoFixtures.entry("not", listOf(GeoFixtures.range("192.0.2.0", 24)), after = not)
        val taken = GeoFixtures.Taken()
        GeoCutter(setOf("not"), taken).read(GeoFixtures.Bytes(entry, 3), canJump = false)
        assertEquals(setOf("NOT"), taken.reversed)
    }

    @Test fun anItemThatNamesItselfNeedsNoFile() {
        val named = listOf("full:exact.example", "keyword:bank", "regexp:^ads\\d", "domain:ir").map { assertNotNull(GeoRecords.name(it), it) }
        assertEquals(
            mapOf("BLOCK" to listOf("full:exact.example", "keyword:bank", "regexp:^ads[0-9]", "domain:ir"), "DIRECT" to emptyList()),
            GeoFixtures.read(GeoFixtures.file(listOf("block" to named, "direct" to emptyList())))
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
