package org.olcbox.app.data.sets

import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.data.datasource.classicalRules
import org.olcbox.app.data.model.GroupRule
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.RuleSet
import org.olcbox.app.data.model.SetBehavior
import org.olcbox.app.data.model.SetFormat
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.data.sets.GeoFixtures.Name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is kept for a list that goes by its rules: its sets and its country lists. */
class ListSetsKeeperTest {
    private class Store : ProviderSetsStore {
        val files = mutableMapOf<String, ByteArray>()
        val core = mutableMapOf<String, ByteArray>()
        override fun names(): List<String> = files.keys.toList()
        override fun size(name: String): Long? = files[name]?.size?.toLong()
        override fun read(name: String): ByteArray? = files[name]
        override fun write(name: String, bytes: ByteArray): Boolean = true.also { files[name] = bytes }
        override fun delete(name: String) {
            files.remove(name)
        }
        override fun sink(name: String, append: Boolean): RawSink {
            if (!append || name !in files) files[name] = ByteArray(0)
            return object : RawSink {
                override fun write(source: Buffer, byteCount: Long) {
                    files[name] = files.getValue(name) + source.readByteArray(byteCount.toInt())
                }
                override fun flush() = Unit
                override fun close() = Unit
            }
        }
        override fun source(name: String): RawSource? = files[name]?.let { bytes -> Buffer().apply { write(bytes) } }
        override fun move(from: String, to: String): Boolean {
            files[to] = files.remove(from) ?: return false
            return true
        }
        override fun handToCore(name: String, target: String): String? {
            core[target] = files[name] ?: return null
            return "/core"
        }
        override fun path(name: String): String = "/kept/$name"
    }

    private val url = "https://list.example.com/sub"
    private val store = Store()
    private var now = 1_000_000_000L

    /** What the set servers have: the text of each address, which is also its tag. */
    private val served = mutableMapOf<String, String>()
    private val asked = mutableListOf<Pair<String, String?>>()
    private val limits = mutableListOf<Long>()
    private val fetch = SetFetch { from, tag, _, limit, into ->
        asked += from to tag
        limits += limit
        val text = served[from] ?: throw GeoFileException("not there")
        if (tag == text) return@SetFetch FetchedSet(changed = false)
        into().let { sink ->
            val bytes = Buffer().apply { write(text.encodeToByteArray()) }
            sink.write(bytes, bytes.size)
            sink.close()
        }
        FetchedSet(true, text, text.length.toLong())
    }

    /** A converter that says of each set what its file says: `names ranges` and then the lines no entry holds. */
    private val requests = mutableListOf<JsonObject>()
    private val converter = SetsConverter { request ->
        val body = Json.parseToJsonElement(request).jsonObject.also { requests += it }
        fun JsonObject.word(key: String) = getValue(key).jsonPrimitive.content
        val report = body.getValue("sets").jsonArray.map { it.jsonObject }.joinToString(",") { set ->
            val lines = store.files.getValue(set.word("file").removePrefix("/kept/")).decodeToString().lines()
            val (names, ranges) = lines.first().split(' ').map { it.toInt() }
            val rest = lines.drop(1).joinToString(",") { "\"$it\"" }
            """{"code":"${set.word("code")}","names":$names,"ranges":$ranges,"rest":[$rest],"resolve":true,"error":null}"""
        }
        store.files[body.word("report").removePrefix("/kept/")] = """{"sets":[$report]}""".encodeToByteArray()
        store.files[body.word("out").removePrefix("/kept/")] = byteArrayOf(1)
        true
    }

    private var geoVersion = "v1"
    private val geoAsked = mutableListOf<Triple<String, Set<String>, String?>>()
    private val geo = object : GeoFiles {
        override suspend fun entries(
            url: String,
            codes: Set<String>,
            tag: String?,
            proxy: SubscriptionFetchProxy?,
            into: GeoRecordSink
        ): GeoAnswer {
            geoAsked += Triple(url, codes, tag)
            if (tag == geoVersion) return GeoAnswer.Unchanged
            for (code in codes) {
                val record = when {
                    code == "GONE" -> continue
                    "site" in url -> GeoFixtures.name(Name(2, "example.com"))
                    else -> GeoFixtures.range("203.0.113.0", 24)
                }
                into.record(code, record, 0, record.size)
            }
            return GeoAnswer.Entries(geoVersion)
        }
    }

    private val keeper = ListSetsKeeper(store, converter, geo, fetch, nowEpochMs = { now })

    private fun set(name: String, behavior: SetBehavior, interval: Int = 0) =
        RuleSet(name, behavior, SetFormat.TEXT, "https://sets.example.com/$name", interval)

    private val groups = ListGroups(
        rules = listOf(
            GroupRule(GroupTarget.Direct(), names = listOf("geosite:video", "geosite:gone"), addresses = listOf("geoip:private", "geoip:zz"))
        ),
        sets = listOf(set("names", SetBehavior.DOMAIN), set("mixed", SetBehavior.CLASSICAL, interval = 60), set("gone", SetBehavior.DOMAIN)),
        namesUrl = "https://geo.example.com/site.dat",
        addressesUrl = "https://geo.example.com/ip.dat"
    )

    private fun serve() {
        served["https://sets.example.com/names"] = "3 0"
        served["https://sets.example.com/mixed"] = "1 2\nDST-PORT,443\nGEOSITE,ads\nPROCESS-NAME,x"
    }

    @Test fun nothingIsThereUntilItWasDownloadedAndThenAllOfItIsNamed() = runTest {
        assertTrue(keeper.ready(url, groups).let { it.sets.isEmpty() && it.geo.isEmpty() && it.geodataDir == null })
        assertTrue(asked.isEmpty(), "a start asks for nothing")
        serve()
        keeper.keep(url, groups)
        val ready = keeper.ready(url, groups)
        assertEquals("/core", ready.geodataDir)
        assertEquals(setOf("names", "mixed"), ready.sets.keys)
        assertEquals("list-sets.dat:SET0", ready.sets.getValue("names").names)
        assertNull(ready.sets.getValue("names").addresses)
        val mixed = ready.sets.getValue("mixed")
        assertEquals("list-sets.dat:SET1-ip", mixed.addresses)
        assertEquals(classicalRules(listOf("DST-PORT,443", "GEOSITE,ads", "PROCESS-NAME,x")).rules, mixed.rest)
        assertEquals(0, mixed.leftOut)
        // The entries of the rules and of the classical set's lines; the one no file has is not named.
        assertEquals(setOf("geosite:video", "geosite:ads", "geoip:zz"), ready.geo.keys)
        assertTrue(ready.geo.values.all { it.startsWith("list-geo.dat:C") })
        assertEquals(setOf("list-sets.dat", "list-geo.dat"), store.core.keys)
        val written = GeoFixtures.read(store.core.getValue("list-geo.dat"))
        assertEquals(ready.geo.values.map { it.substringAfter(':') }.toSet(), written.keys)
    }

    @Test fun theConverterIsGivenHalfTheRoomForOneSet() = runTest {
        serve()
        keeper.keep(url, groups)
        val request = requests.single()
        fun names(room: String) = request.getValue(room).jsonObject.getValue("names").jsonPrimitive.content.toInt()
        assertEquals(SetsRoom().names, names("fileRoom"))
        assertEquals(SetsRoom().names / 2, names("setRoom"))
        assertEquals(ListSetsKeeper.MAX_SOURCE, limits.first())
    }

    @Test fun aSetIsAskedForAgainOnlyAfterItsIntervalAndNotMoreThanHourly() = runTest {
        serve()
        keeper.keep(url, groups)
        asked.clear()
        now += 30 * 60 * 1000
        keeper.keep(url, groups)
        // Only the one that is not there, whose wait of ten minutes has passed.
        assertEquals(listOf("https://sets.example.com/gone"), asked.map { it.first })
        asked.clear()
        now += 45 * 60 * 1000
        keeper.keep(url, groups)
        // A minute asked for, an hour given; the one of no interval waits a day.
        assertTrue("https://sets.example.com/mixed" to served["https://sets.example.com/mixed"] in asked, "$asked")
        assertTrue(asked.none { it.first.endsWith("/names") }, "$asked")
        assertEquals(1, requests.size, "nothing changed, nothing is converted again")
    }

    @Test fun aChangedCountryFileIsCutAnewWithBoth() = runTest {
        serve()
        keeper.keep(url, groups)
        geoAsked.clear()
        now += 8L * 24 * 60 * 60 * 1000
        geoVersion = "v2"
        keeper.keep(url, groups)
        assertEquals(listOf("v1", "v1"), geoAsked.map { it.third })
        assertEquals(3, keeper.ready(url, groups).geo.size)
    }

    @Test fun noMoreSetsThanTheMostAreTaken() = runTest {
        val many = List(ListSetsKeeper.MAX_SETS + 5) { set("s$it", SetBehavior.DOMAIN) }
        for (set in many) served[set.url] = "1 0"
        keeper.keep(url, ListGroups(sets = many))
        assertEquals(ListSetsKeeper.MAX_SETS, asked.size)
    }

    @Test fun theProvidersKeeperLeavesTheseFilesAndThoseOfAListThatWentAreRemoved() = runTest {
        serve()
        keeper.keep(url, groups)
        val mine = store.files.keys.toSet()
        ProviderSetsKeeper(store, geo).keep(LocationBundleV4())
        assertEquals(mine, store.files.keys)
        keeper.retain(listOf(url))
        assertEquals(mine, store.files.keys)
        keeper.retain(emptyList())
        assertTrue(store.files.isEmpty(), "${store.files.keys}")
    }

    @Test fun theLinesOfAClassicalSetAreReadAsRules() {
        val read = classicalRules(listOf("DST-PORT,443", "NETWORK,udp", "MATCH,DIRECT", "NONSENSE,x"))
        assertEquals(2, read.leftOut)
        val rules = read.rules
        assertEquals(listOf(listOf("443"), emptyList()), rules.map { it.ports })
        assertEquals(listOf(null, "udp"), rules.map { it.network })
    }
}
