package org.olcbox.app.data.sets

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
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
        override fun names(): List<String> = files.keys.toList()
        override fun size(name: String): Long? = files[name]?.size?.toLong()
        override fun read(name: String): ByteArray? = files[name]
        override fun write(name: String, bytes: ByteArray): Boolean = !full.also { if (!it) files[name] = bytes }
        override fun delete(name: String) {
            files.remove(name)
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
        val asked = mutableListOf<String>()
        val proxies = mutableListOf<SubscriptionFetchProxy?>()

        override suspend fun entries(url: String, codes: Set<String>, tag: String?, proxy: SubscriptionFetchProxy?): GeoAnswer {
            asked += "$url ${codes.sorted()} $tag"
            proxies += proxy
            broken?.let { throw it }
            if (tag == this.tag) return GeoAnswer.Unchanged
            val cutter = GeoCutter(codes)
            cutter.read(GeoFixtures.Bytes(if (url.endsWith("sites")) names else addresses, 4_096), canJump = false)
            return GeoAnswer.Entries(cutter.found, this.tag)
        }
    }

    private val store = Store()
    private val files = Files(
        names = GeoFixtures.sites("ads", Name(GeoFixtures.DOMAIN, "ads.example"), Name(GeoFixtures.DOMAIN, "ads2.example")) +
            GeoFixtures.sites("video", Name(GeoFixtures.DOMAIN, "video.example", "cn"), Name(GeoFixtures.DOMAIN, "tube.example")),
        addresses = GeoFixtures.addresses("home", "198.51.100.0" to 24L)
    )
    private var now = 1_000_000_000L
    private fun keeper(maxNames: Int = 1000, maxAddresses: Int = 1000) = ProviderSetsKeeper(store, files, { now }, maxNames, maxAddresses)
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
