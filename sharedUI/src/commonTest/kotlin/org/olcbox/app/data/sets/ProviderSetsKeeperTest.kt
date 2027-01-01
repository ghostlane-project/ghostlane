package org.olcbox.app.data.sets

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.readByteArray
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.ProviderRoutingPlan
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.data.sets.GeoFixtures.Name
import org.olcbox.app.net.ListedSets
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is kept of the sets lists name: when it is downloaded, what is in it, and when it goes. */
class ProviderSetsKeeperTest {
    private class Store : ProviderSetsStore {
        val files = mutableMapOf<String, ByteArray>()
        var core: ByteArray? = null
        var full = false
        /** How many more bytes the disk has room for; null when it has room for all. */
        var room: Int? = null
        /** Another program has the files open. */
        var held = false
        /** The most the scratch files held together. */
        var mostScratch = 0
        override fun names(): List<String> = files.keys.toList()
        override fun size(name: String): Long? = files[name]?.size?.toLong()
        override fun read(name: String): ByteArray? = files[name]
        override fun write(name: String, bytes: ByteArray): Boolean = !full.also { if (!it) files[name] = bytes }
        override fun delete(name: String) {
            files.remove(name)
        }
        override fun sink(name: String, append: Boolean): RawSink? {
            if (full) return null
            if (!append || name !in files) files[name] = ByteArray(0)
            return object : RawSink {
                override fun write(source: Buffer, byteCount: Long) {
                    val fits = minOf(byteCount.toInt(), room ?: Int.MAX_VALUE)
                    files[name] = files.getValue(name) + source.readByteArray(fits)
                    room = room?.minus(fits)
                    if (fits < byteCount) throw IOException("No space left on device")
                    mostScratch = maxOf(mostScratch, files.filterKeys { it.endsWith(".part") }.values.sumOf { it.size })
                }
                override fun flush() = Unit
                override fun close() = Unit
            }
        }
        override fun source(name: String): RawSource? = files[name]?.let { bytes -> Buffer().apply { write(bytes) } }
        override fun move(from: String, to: String): Boolean {
            if (held) return false
            files[to] = files.remove(from) ?: return false
            return true
        }
        override fun handToCore(name: String, target: String): String? {
            assertEquals("listed.dat", target)
            core = files[name] ?: return null
            return "/core"
        }
    }

    /** Serves [names] and [addresses] under [tag], and remembers what it was asked. */
    private class Files(var names: ByteArray, var addresses: ByteArray) : GeoFiles {
        var tag = "\"1\""
        var broken: Exception? = null
        /** What the download ends with after every record has come. */
        var brokenAfter: Exception? = null
        val asked = mutableListOf<String>()
        val proxies = mutableListOf<SubscriptionFetchProxy?>()

        override suspend fun entries(
            url: String,
            codes: Set<String>,
            tag: String?,
            proxy: SubscriptionFetchProxy?,
            into: GeoRecordSink
        ): GeoAnswer {
            asked += "$url ${codes.sorted()} $tag"
            proxies += proxy
            broken?.let { throw it }
            if (tag == this.tag) return GeoAnswer.Unchanged
            val cutter = GeoCutter(codes, into)
            cutter.read(GeoFixtures.Bytes(if (url.endsWith("sites")) names else addresses, 4_096), canJump = false)
            brokenAfter?.let { throw it }
            return GeoAnswer.Entries(this.tag)
        }
    }

    private val store = Store()
    private val files = Files(
        names = GeoFixtures.sites("ads", Name(GeoFixtures.DOMAIN, "ads.example"), Name(GeoFixtures.DOMAIN, "ads2.example")) +
            GeoFixtures.sites("video", Name(GeoFixtures.DOMAIN, "video.example", "cn"), Name(GeoFixtures.DOMAIN, "tube.example")),
        addresses = GeoFixtures.addresses("home", "198.51.100.0" to 24L)
    )
    private var now = 1_000_000_000L
    private fun keeper(maxNames: Int = 1000, maxAddresses: Int = 1000, bytes: Long = Long.MAX_VALUE) =
        ProviderSetsKeeper(store, files, { now }, SetsRoom(maxNames, maxAddresses, bytes))
    private val keeper = keeper()

    private val sets = ProviderSets(
        namesUrl = "https://files.example/sites",
        addressesUrl = "https://files.example/ips",
        updated = 100,
        block = listOf("geosite:ads"),
        tunnel = listOf("geosite:video@cn", "geosite:no-such-set"),
        direct = listOf("geoip:home", "full:exact.example")
    )

    private fun bundle(vararg named: ProviderSets?) = LocationBundleV4(
        locations = named.mapIndexed { i, sets ->
            LocationEntry(
                storageId = "s$i",
                subscriptionUrl = "https://provider.example/$i",
                metadata = LocationMetadata(subscription = SubscriptionMetadata(routing = ProviderRoutingPlan(sets = sets, direct = listOf("a.example"))))
            )
        }
    )

    private val day = 24L * 60 * 60 * 1000

    @Test fun theGroupsOfListsAreLeftWhereTheyStand() = runTest {
        val store = Store()
        store.files["0123.groups"] = ByteArray(1)
        store.files["0123.groups.partial"] = ByteArray(1)
        store.files["4567.dat"] = ByteArray(1)
        ProviderSetsKeeper(store, HttpGeoFiles(), { 0L }).keep(LocationBundleV4())
        assertEquals(setOf("0123.groups", "0123.groups.partial"), store.files.keys)
    }

    @Test fun theSetsAreDownloadedOnceAndKeptUnderNamesOfTheAppsOwn() = runTest {
        assertNull(keeper.ready(sets))
        keeper.keep(bundle(sets, sets, null))
        val ready = assertNotNull(keeper.ready(sets))
        assertEquals(setOf(RouteStep.Block, RouteStep.Tunnel, RouteStep.Direct), ready.names)
        assertEquals(setOf(RouteStep.Direct), ready.addresses)
        assertEquals(4, ready.carried)
        assertEquals(1, ready.missing)
        assertFalse(ready.wholeTunnel, "a set of the tunnel's is missing")
        assertEquals(1L, keeper.version.value)

        assertEquals("/core", keeper.handToCore(ready.key))
        assertEquals(
            mapOf(
                "BLOCK" to listOf("domain:ads.example", "domain:ads2.example"),
                "BLOCK-IP" to listOf("255.255.255.255/32"),
                "TUNNEL" to listOf("domain:video.example"),
                "TUNNEL-IP" to listOf("255.255.255.255/32"),
                "DIRECT" to listOf("full:exact.example"),
                "DIRECT-IP" to listOf("198.51.100.0/24")
            ),
            GeoFixtures.read(assertNotNull(store.core))
        )

        // Two files, each asked once for the sets of its kind, however many servers the list has.
        assertEquals(
            listOf("https://files.example/sites [ADS, NO-SUCH-SET, VIDEO] null", "https://files.example/ips [HOME] null"),
            files.asked
        )
        keeper.keep(bundle(sets))
        assertEquals(2, files.asked.size)
    }

    /** Whoever sees the folder learns neither the sets nor where they come from. */
    @Test fun nothingKeptNamesASetOrAnAddress() = runTest {
        keeper.keep(bundle(sets))
        assertEquals(2, store.files.size)
        for ((name, bytes) in store.files) {
            val text = name + bytes.decodeToString()
            for (word in listOf("geosite", "geoip", "files.example", "no-such-set", "home", "provider")) assertTrue(word !in text.lowercase(), "$word in $name")
        }
    }

    @Test fun whatNoListNamesAnyMoreIsDeleted() = runTest {
        keeper.keep(bundle(sets))
        val other = sets.copy(block = emptyList())
        keeper.keep(bundle(other))
        assertNull(keeper.ready(sets))
        assertNotNull(keeper.ready(other))
        assertEquals(2, store.files.size)
        keeper.keep(LocationBundleV4())
        assertTrue(store.files.isEmpty())
    }

    /** The user's switch turns all of a list's routing off, and the requests it makes. */
    @Test fun aListWhoseRoutingIsSwitchedOffAsksForNothing() = runTest {
        val off = SubscriptionSettings().withProviderRouting("https://provider.example/0", on = false)
        keeper.keep(bundle(sets).copy(settings = off))
        assertTrue(files.asked.isEmpty())
        keeper.keep(bundle(sets))
        assertNotNull(keeper.ready(sets))
        keeper.keep(bundle(sets).copy(settings = off))
        assertTrue(store.files.isEmpty())
        // Another list that names the same sets still has them.
        keeper.keep(bundle(sets, sets).copy(settings = off))
        assertNotNull(keeper.ready(sets))
    }

    @Test fun afterAWeekTheFilesAreAskedWhetherTheyChanged() = runTest {
        keeper.keep(bundle(sets))
        val kept = store.files.filterKeys { it.endsWith(".dat") }.values.single()
        now += 7 * day - 1
        keeper.keep(bundle(sets))
        assertEquals(2, files.asked.size)
        now += 1
        // Not while the caller says this is no time for it.
        keeper.keep(bundle(sets), renew = false)
        assertEquals(2, files.asked.size)
        keeper.keep(bundle(sets))
        assertEquals(listOf("\"1\"", "\"1\""), files.asked.drop(2).map { it.substringAfterLast(' ') })
        assertTrue(kept === store.files.filterKeys { it.endsWith(".dat") }.values.single(), "written anew for nothing")
        // Asked, and good for another week.
        now += 7 * day - 1
        keeper.keep(bundle(sets))
        assertEquals(4, files.asked.size)
    }

    @Test fun aChangedFileIsCutAnew() = runTest {
        keeper.keep(bundle(sets))
        files.tag = "\"2\""
        files.addresses = GeoFixtures.addresses("home", "192.0.2.0" to 24L, "198.51.100.0" to 24L)
        now += 7 * day
        keeper.keep(bundle(sets))
        keeper.handToCore(sets.key())
        assertEquals(listOf("192.0.2.0/24", "198.51.100.0/24"), GeoFixtures.read(assertNotNull(store.core))["DIRECT-IP"])
        assertEquals(2L, keeper.version.value)
    }

    @Test fun aLaterLastUpdatedAsksAtOnceAndAnEarlierOneDoesNot() = runTest {
        keeper.keep(bundle(sets))
        // The same sets under the same key: only the time is another.
        val later = sets.copy(updated = 200)
        assertEquals(sets.key(), later.key())
        keeper.keep(bundle(later), renew = false)
        assertEquals(4, files.asked.size)
        keeper.keep(bundle(sets))
        keeper.keep(bundle(later))
        assertEquals(4, files.asked.size)
    }

    @Test fun aFailureLeavesWhatIsKeptAndIsTriedAgainTenMinutesLater() = runTest {
        files.broken = GeoFileException("no")
        keeper.keep(bundle(sets))
        assertNull(keeper.ready(sets))
        assertEquals(1, files.asked.size)
        files.broken = null
        keeper.keep(bundle(sets))
        assertEquals(1, files.asked.size)
        now += 10 * 60 * 1000
        keeper.keep(bundle(sets))
        assertNotNull(keeper.ready(sets))

        files.broken = GeoFileException("no")
        now += 8 * day
        keeper.keep(bundle(sets))
        assertNotNull(keeper.ready(sets), "a file that cannot be renewed is still good")
    }

    /** A server that has nothing the app can use would be read for megabytes again and again. */
    @Test fun eachFailureWaitsLongerThanTheOneBefore() = runTest {
        val minute = 60L * 1000
        suspend fun triedAfter(minutes: Long, proxy: SubscriptionFetchProxy? = null, by: ProviderSetsKeeper = keeper): Boolean {
            now += minutes * minute
            val before = files.asked.size
            by.keep(bundle(sets), proxy)
            return files.asked.size > before
        }
        files.broken = GeoFileException("too large")
        assertTrue(triedAfter(0))
        assertTrue(!triedAfter(9) && triedAfter(1))
        assertTrue(!triedAfter(19) && triedAfter(1))
        // A restart of the app forgets nothing, and a tunnel does not make the file another one.
        assertTrue(!triedAfter(39, SubscriptionFetchProxy("127.0.0.1", 1080), keeper()) && triedAfter(1, by = keeper()))
        repeat(10) { triedAfter(24 * 60) }
        assertTrue(!triedAfter(24 * 60 - 1) && triedAfter(1))
        // The profile says its files are newer: what was wrong with the old ones says nothing of them.
        val before = files.asked.size
        keeper.keep(bundle(sets.copy(updated = (sets.updated ?: 0) + 1)))
        assertTrue(files.asked.size > before)
    }

    @Test fun aServerThatIsBusyIsAskedAgainWithinTheHour() = runTest {
        files.broken = GeoFileException("answered with 503", lasting = false)
        repeat(10) {
            keeper.keep(bundle(sets))
            now += 60L * 60 * 1000
        }
        assertEquals(10, files.asked.size)
    }

    @Test fun aServerNotReachedIsTriedWhenATunnelComesUpAndAtLeastEveryHour() = runTest {
        val proxy = SubscriptionFetchProxy("127.0.0.1", 1080)
        files.broken = IllegalStateException("no route")
        repeat(10) {
            keeper.keep(bundle(sets))
            now += 60L * 60 * 1000
        }
        assertEquals(10, files.asked.size)
        keeper.keep(bundle(sets))
        assertEquals(11, files.asked.size)
        keeper.keep(bundle(sets), proxy)
        assertEquals(12, files.asked.size)
        files.broken = null
        now += 60L * 60 * 1000
        keeper.keep(bundle(sets), proxy)
        assertNotNull(keeper.ready(sets))
        assertEquals(2, store.files.size, "the note of the failure is left behind")
    }

    @Test fun aCancelledDownloadIsNoFailure() = runTest {
        files.broken = CancellationException("the app closed")
        assertFailsWith<CancellationException> { keeper.keep(bundle(sets)) }
        files.broken = null
        keeper.keep(bundle(sets))
        assertNotNull(keeper.ready(sets))
    }

    @Test fun aFullDiskKeepsNothingHalfWritten() = runTest {
        store.full = true
        keeper.keep(bundle(sets))
        assertNull(keeper.ready(sets))
        assertNull(keeper.handToCore(sets.key()))
    }

    /** The disk ends in a scratch file, or in the file made of them: what was kept before is as good as it was. */
    @Test fun aDiskThatEndsHalfWayTakesNothingAway() = runTest {
        keeper.keep(bundle(sets))
        val before = store.files.toMap()
        val scratch = before.getValue(sets.key() + ".dat").size
        files.tag = "\"2\""
        for (room in listOf(10, scratch)) {
            now += 8 * day
            store.room = room
            val asked = files.asked.size
            keeper.keep(bundle(sets))
            assertTrue(files.asked.size > asked)
            assertNoScratch()
            assertEquals(before.keys, store.files.keys.filterNotTo(mutableSetOf()) { it.endsWith(".wait") }, "$room")
            assertNotNull(keeper.ready(sets))
            // The way to the files was fine: a tunnel that comes up makes no other disk.
            val again = files.asked.size
            now += 60_000
            keeper.keep(bundle(sets), SubscriptionFetchProxy("127.0.0.1", 1080))
            assertEquals(again, files.asked.size)
        }
        store.room = null
        now += 8 * day
        keeper.keep(bundle(sets))
        assertEquals(2, store.files.size)
    }

    /** On Windows a file that is open is not replaced; the one of before is still there, and is not asked for anew. */
    @Test fun aFileThatCannotBeReplacedStays() = runTest {
        keeper.keep(bundle(sets))
        files.tag = "\"2\""
        store.held = true
        now += 8 * day
        keeper.keep(bundle(sets))
        assertNotNull(keeper.ready(sets))
        assertNoScratch()
        store.held = false
        now += day
        keeper.keep(bundle(sets))
        assertTrue(files.asked.last().endsWith("\"1\""), files.asked.last())
        assertNotNull(keeper.ready(sets))
    }

    /** An app of before had less room: what it left out is asked for once more, though the file is the same. */
    @Test fun whatFoundNoRoomInAnEarlierAppIsAskedForAgain() = runTest {
        keeper.keep(bundle(sets))
        assertEquals(1, keeper.ready(sets)?.missing)
        val info = sets.key() + ".json"
        fun byAnEarlierApp(missing: Int) {
            val now = store.files.getValue(info).decodeToString()
            assertTrue("\"room\":2" in now, now)
            store.files[info] = now.replace("\"room\":2", "\"room\":1").replace("\"missing\":1", "\"missing\":$missing").encodeToByteArray()
        }
        byAnEarlierApp(missing = 1)
        files.asked.clear()
        keeper.keep(bundle(sets), renew = false)
        assertTrue(files.asked.isEmpty(), "the user renews by hand")
        keeper.keep(bundle(sets))
        assertTrue(files.asked.isNotEmpty() && files.asked.all { it.endsWith(" null") }, "${files.asked}")
        files.asked.clear()
        keeper.keep(bundle(sets))
        assertTrue(files.asked.isEmpty(), "once")
        byAnEarlierApp(missing = 0)
        keeper.keep(bundle(sets))
        assertTrue(files.asked.isEmpty(), "nothing was left out")
    }

    /** "Only what is listed" would send straight out what stood behind the break. */
    @Test fun aSetThatBreaksOffIsNoWholeSet() = runTest {
        val name = GeoFixtures.name(Name(GeoFixtures.DOMAIN, "video.example"))
        files.names = GeoFixtures.entry("video", List(3_000) { name }, GeoFixtures.BREAK)
        files.addresses = GeoFixtures.entry("home", listOf(GeoFixtures.range("192.0.2.0", 24)), GeoFixtures.BREAK)
        val asked = ProviderSets(sets.namesUrl, sets.addressesUrl, tunnel = listOf("geosite:video"), direct = listOf("geoip:home"))
        val roomy = keeper(maxNames = 5_000)
        roomy.keep(bundle(asked))
        val ready = assertNotNull(roomy.ready(asked))
        assertEquals(2, ready.missing)
        assertFalse(ready.wholeTunnel)
        assertNoScratch()
    }

    /** The two files are written one after the other: one without the other, or of another size, is none. */
    @Test fun aFileThatIsNotTheOneDescribedIsNotUsed() = runTest {
        keeper.keep(bundle(sets))
        store.files[sets.key() + ".dat"] = ByteArray(3)
        assertNull(keeper.ready(sets))
        store.files[sets.key() + ".json"] = "not json".encodeToByteArray()
        assertNull(keeper.ready(sets))
        keeper.keep(bundle(sets))
        assertNotNull(keeper.ready(sets))
    }

    /** What decides where traffic goes is given room first; a set that does not fit is left out whole and counted. */
    @Test fun theRoomGoesToTheTunnelsSetsFirst() = runTest {
        val small = keeper(maxNames = 2)
        small.keep(bundle(sets))
        val ready = assertNotNull(small.ready(sets))
        assertEquals(setOf(RouteStep.Tunnel, RouteStep.Direct), ready.names)
        assertEquals(3, ready.carried)
        assertEquals(2, ready.missing)
        // Something of the tunnel's list that does not fit is told apart from something blocked that does not.
        val whole = sets.copy(tunnel = listOf("geosite:video@cn"))
        small.keep(bundle(whole))
        assertEquals(true, small.ready(whole)?.wholeTunnel)
        assertEquals(1, small.ready(whole)?.missing)
    }

    @Test fun oneEntryServesEveryItemThatNamesIt() = runTest {
        val twice = ProviderSets(
            namesUrl = sets.namesUrl,
            block = listOf("geosite:video"),
            tunnel = listOf("geosite:video@cn"),
            direct = listOf("geosite:video")
        )
        keeper.keep(bundle(twice))
        keeper.handToCore(twice.key())
        val file = GeoFixtures.read(assertNotNull(store.core))
        assertEquals(listOf("domain:video.example"), file["TUNNEL"])
        assertEquals(listOf("domain:video.example", "domain:tube.example"), file["DIRECT"])
        assertEquals(file["DIRECT"], file["BLOCK"])
        assertEquals(3, keeper.ready(twice)?.carried)
    }

    /** More than the scratch file is written in at once, and in the order the items are named. */
    @Test fun aLargeSetAndTheOneBehindItStandOneAfterTheOther() = runTest {
        files.names = GeoFixtures.sites("many", *Array(3_000) { Name(GeoFixtures.DOMAIN, "n$it.example") }) +
            GeoFixtures.sites("ads", Name(GeoFixtures.DOMAIN, "ads.example"))
        val large = ProviderSets(namesUrl = sets.namesUrl, tunnel = listOf("geosite:many", "keyword:between", "geosite:ads"))
        val roomy = keeper(maxNames = 5_000)
        roomy.keep(bundle(large))
        roomy.handToCore(large.key())
        assertEquals(
            List(3_000) { "domain:n$it.example" } + "keyword:between" + "domain:ads.example",
            GeoFixtures.read(assertNotNull(store.core))["TUNNEL"]
        )
    }

    /** `reverse_match` may stand after the ranges, which by then are written: the item is void all the same. */
    @Test fun aSetThatMeansEveryOtherAddressIsLeftOutWhereverItSaysSo() = runTest {
        val not = ProtoWriter(8).apply { varintField(3, 1) }.bytes()
        files.addresses = GeoFixtures.entry("home", List(3_000) { GeoFixtures.range("192.0.2.0", 24) }, after = not)
        val only = ProviderSets(addressesUrl = sets.addressesUrl, tunnel = listOf("geoip:home"))
        val roomy = keeper(maxAddresses = 5_000)
        roomy.keep(bundle(only))
        roomy.handToCore(only.key())
        assertEquals(listOf("255.255.255.255/32"), GeoFixtures.read(assertNotNull(store.core))["TUNNEL-IP"])
        assertEquals(0, roomy.ready(only)?.carried)
        assertEquals(1, roomy.ready(only)?.missing)
        assertNoScratch()
    }

    @Test fun rangesPastTheRoomAreLeftOutWhole() = runTest {
        files.addresses = GeoFixtures.addresses("home", "198.51.100.0" to 24L, "192.0.2.0" to 24L)
        val only = ProviderSets(addressesUrl = sets.addressesUrl, direct = listOf("geoip:home"))
        val small = keeper(maxAddresses = 1)
        small.keep(bundle(only))
        assertEquals(1, small.ready(only)?.missing)
        assertEquals(emptySet(), small.ready(only)?.addresses)
        assertNoScratch()
    }

    /** An iPhone's room is in bytes too: the largest public site list leaves room for some 35,000 ranges. */
    @Test fun theIphonesRoomIsSharedByNamesAndRanges() {
        val room = SetsRoom.IPHONE
        assertEquals(SetsRoom(1_800_000, 120_000, 18_000_000), room)
        fun fits(ranges: Int): Boolean {
            val both = ProviderSets(tunnel = listOf("geosite:all", "geoip:all"))
            val pieces = SetItems(both, store, "k", room)
            val name = GeoFixtures.name(Name(GeoFixtures.DOMAIN, "a.example"))
            val range = GeoFixtures.range("192.0.2.0", 24)
            repeat(1_774_040) { pieces.names.record("ALL", name, 0, name.size) }
            repeat(ranges) { pieces.addresses.record("ALL", range, 0, range.size) }
            val cut = pieces.write("k.new")
            pieces.discard()
            assertEquals(1_774_040, cut.names[RouteStep.Tunnel])
            return cut.addresses[RouteStep.Tunnel] == ranges
        }
        assertTrue(fits(35_677))
        assertFalse(fits(35_678))
    }

    /** The core makes a program of every pattern: some three thousand would take all an iPhone gives a tunnel. */
    @Test fun aPatternIsCountedAsWhatTheCoreMakesOfIt() {
        fun fits(room: SetsRoom, patterns: Int, keywords: Int = 0): Boolean {
            val pieces = SetItems(ProviderSets(tunnel = listOf("geosite:all")), Store(), "k", room)
            val pattern = GeoFixtures.name(Name(GeoFixtures.PATTERN, "^ad\\d"))
            val keyword = GeoFixtures.name(Name(GeoFixtures.KEYWORD, "ads"))
            repeat(patterns) { pieces.names.record("ALL", pattern, 0, pattern.size) }
            repeat(keywords) { pieces.names.record("ALL", keyword, 0, keyword.size) }
            return pieces.write("k.new").carried == 1
        }
        assertTrue(fits(SetsRoom.IPHONE, patterns = 1_098))
        assertFalse(fits(SetsRoom.IPHONE, patterns = 1_099))
        assertTrue(fits(SetsRoom.IPHONE, patterns = 100, keywords = 79_900))
        assertFalse(fits(SetsRoom.IPHONE, patterns = 200, keywords = 79_800))
        assertTrue(fits(SetsRoom(), patterns = 2_000))
        assertFalse(fits(SetsRoom(), patterns = 2_001))
    }

    /**
     * Three sets of 63 to 69 kB where the disk has room for two: the blocked
     * one gives way, though it is the first the file holds and is written before
     * the others come.
     */
    @Test fun whatIsGivenRoomLastGivesWayWhereTheDiskEnds() = runTest {
        fun many(code: String) = GeoFixtures.sites(code, *Array(3_000) { Name(GeoFixtures.DOMAIN, "$code$it.example") })
        files.names = many("ads") + many("home") + many("video")
        val three = ProviderSets(
            namesUrl = sets.namesUrl,
            block = listOf("geosite:ads"),
            tunnel = listOf("geosite:video"),
            direct = listOf("geosite:home")
        )
        val roomy = ProviderSetsKeeper(store, files, { now }, SetsRoom(disk = 140_000))
        roomy.keep(bundle(three))
        val ready = assertNotNull(roomy.ready(three))
        assertEquals(setOf(RouteStep.Tunnel, RouteStep.Direct), ready.names)
        assertEquals(1, ready.missing)
        assertTrue(ready.wholeTunnel)
        roomy.handToCore(three.key())
        val file = GeoFixtures.read(assertNotNull(store.core))
        assertEquals(List(3_000) { "domain:video$it.example" }, file["TUNNEL"])
        assertEquals(List(3_000) { "domain:home$it.example" }, file["DIRECT"])
        assertTrue(store.mostScratch in 130_000..140_000, "${store.mostScratch}")
        assertNoScratch()

        // One that is too large by itself takes nobody's place.
        val alone = ProviderSetsKeeper(store, files, { now }, SetsRoom(disk = 50_000))
        val one = ProviderSets(namesUrl = sets.namesUrl, tunnel = listOf("geosite:video", "full:exact.example"))
        alone.keep(bundle(one))
        assertEquals(1, alone.ready(one)?.carried)
        assertEquals(1, alone.ready(one)?.missing)
        assertNoScratch()
    }

    /** The core keeps keywords and patterns as text, and only so many of them. */
    @Test fun keywordsAndPatternsHaveARoomOfTheirOwn() = runTest {
        val two = arrayOf(Name(GeoFixtures.KEYWORD, "ads"), Name(GeoFixtures.PATTERN, "^ad\\d"), Name(GeoFixtures.DOMAIN, "ads.example"))
        files.names = GeoFixtures.sites("two", *two) + GeoFixtures.sites("other", *two) +
            GeoFixtures.sites("four", *two, *two) + GeoFixtures.sites("plain", *Array(4) { Name(GeoFixtures.FULL, "n$it.example") })
        suspend fun carried(vararg items: String): Pair<Int?, Int?> {
            val asked = ProviderSets(namesUrl = sets.namesUrl, tunnel = items.toList())
            val keeper = ProviderSetsKeeper(store, files, { now }, SetsRoom(texts = 3))
            keeper.keep(bundle(asked))
            assertNoScratch()
            return keeper.ready(asked)?.carried to keeper.ready(asked)?.missing
        }
        assertEquals(2 to 0, carried("geosite:two", "geosite:plain"))
        assertEquals(1 to 1, carried("geosite:two", "geosite:other"))
        assertEquals(1 to 1, carried("geosite:four", "geosite:plain"))
        // With every other kind just under what the core packs, a configuration stays below its 500,000.
        assertTrue(3 * 2 * 65_535 + SetsRoom().texts < 500_000 - 3 * ProviderRoutingPlan.MAX_RULES)
        assertTrue(SetsRoom().disk < 128L * 1024 * 1024)
    }

    private fun assertNoScratch() =
        assertEquals(emptyList(), store.files.keys.filterNot { it.endsWith(".dat") || it.endsWith(".json") || it.endsWith(".wait") })

    @Test fun nothingOfACutIsLeftBehind() = runTest {
        files.names = GeoFixtures.sites("video", *Array(3_000) { Name(GeoFixtures.DOMAIN, "n$it.example", "cn") })
        val large = bundle(sets)
        val roomy = keeper(maxNames = 5_000)
        // The download ends in the middle: after records have gone to their files.
        files.brokenAfter = GeoFileException("cut short")
        roomy.keep(large)
        assertNull(roomy.ready(sets))
        assertNoScratch()
        files.brokenAfter = CancellationException("the app closed")
        now += day
        assertFailsWith<CancellationException> { roomy.keep(large) }
        assertNoScratch()
        files.brokenAfter = null
        now += day
        roomy.keep(large)
        assertNotNull(roomy.ready(sets))
        assertNoScratch()
    }

    @Test fun whatAKilledAppLeftIsDeletedByTheNextKeep() = runTest {
        keeper.keep(bundle(sets))
        val key = sets.key()
        for (name in listOf("$key.0.part", "$key.12.part", "$key.dat.new", "$key.json.partial")) store.files[name] = ByteArray(1)
        keeper.keep(bundle(sets))
        assertNoScratch()
        assertNotNull(keeper.ready(sets))
    }

    @Test fun aRunningTunnelsPortIsUsedForTheDownload() = runTest {
        val proxy = SubscriptionFetchProxy("127.0.0.1", 1080)
        keeper.keep(bundle(sets), proxy)
        assertEquals(listOf<SubscriptionFetchProxy?>(proxy, proxy), files.proxies)
    }

    @Test fun setsThatNeedNoFileAskForNone() = runTest {
        val spelled = ProviderSets(block = listOf("keyword:ads", "regexp:^ad\\d"))
        keeper.keep(bundle(spelled))
        assertTrue(files.asked.isEmpty())
        assertEquals(2, keeper.ready(spelled)?.carried)
    }

    @Test fun theKeyIsOfTheFilesAndTheSetsAndTheirPlaces() {
        val keys = listOf(
            sets, sets.copy(namesUrl = "https://other.example/sites"), sets.copy(addressesUrl = "https://other.example/ips"),
            sets.copy(block = sets.tunnel, tunnel = sets.block), sets.copy(direct = sets.direct.reversed())
        ).map { it.key() }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(keys.all { Regex("[0-9a-f]{32}").matches(it) })
        assertEquals("listed.dat", ListedSets.FILE)
    }
}
