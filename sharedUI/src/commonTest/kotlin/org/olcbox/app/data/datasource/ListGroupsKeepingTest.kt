package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.Headers
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.model.GroupChoice
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.model.activeListUrl
import org.olcbox.app.data.model.goesByRules
import org.olcbox.app.data.sets.ListGroupsKeeper
import org.olcbox.app.data.sets.ProviderSetsStore
import org.olcbox.app.net.core.GroupsRecord
import org.olcbox.app.net.core.GroupsRecords
import org.olcbox.app.net.core.GroupsSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is kept of a list's groups, when it is replaced and when it goes. */
class ListGroupsKeepingTest {
    internal class Disk : ProviderSetsStore {
        val files = mutableMapOf<String, ByteArray>()
        override fun names(): List<String> = files.keys.toList()
        override fun size(name: String): Long? = files[name]?.size?.toLong()
        override fun read(name: String): ByteArray? = files[name]
        override fun write(name: String, bytes: ByteArray): Boolean {
            files[name] = bytes
            return true
        }
        override fun delete(name: String) {
            files.remove(name)
        }
        override fun sink(name: String, append: Boolean): RawSink? = null
        override fun source(name: String): RawSource? = files[name]?.let { bytes -> Buffer().apply { write(bytes) } }
        override fun move(from: String, to: String): Boolean = false
        override fun handToCore(name: String, target: String): String? = null
    }

    private class Source : LocationsDataSource {
        var stored: LocationBundleV4? = null
        override suspend fun loadLocationBundle(): LocationBundleV4? = stored
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) { stored = bundle }
        override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
        override suspend fun loadLegacyActiveLocationId(): String? = null
        private var record: String? = null
        override suspend fun loadSessionRecord(): String? = record
        override suspend fun saveSessionRecord(text: String?) { record = text }
    }

    private class Identity : DeviceIdentityProvider {
        override suspend fun hwid(): String = "0123456789abcdef"
    }

    private val address = "https://lists.example.org/abc"

    private fun list(member: String) = """
        proxies:
          - {name: nl, type: trojan, server: nl.example.com, port: 443, password: made-up}
          - {name: de, type: trojan, server: de.example.com, port: 443, password: made-up}
        proxy-groups:
          - {name: Auto, type: url-test, proxies: [nl, $member]}
        rules:
          - DOMAIN,direct.example.com,DIRECT
          - MATCH,Auto
    """.trimIndent()

    private var answer = list("de")
    private var headers: Headers = headersOf()
    private val disk = Disk()
    private val source = Source()
    private val repo = LocationsRepositoryImpl(
        dataSource = source,
        httpClient = HttpClient(
            MockEngine { request ->
                if (request.url.encodedPath == "/p") respondError(HttpStatusCode.NotFound) else respond(answer, headers = headers)
            }
        ),
        deviceIdentityProvider = Identity(),
        listGroups = ListGroupsKeeper(disk, Dispatchers.Unconfined)
    )

    private suspend fun members(url: String = address) = repo.getListGroups(url)?.groups?.single()?.members?.map { it.name }

    @Test fun aListsGroupsAreKeptReplacedAndGoWithIt() = runTest {
        assertTrue(repo.importText(address))
        assertEquals(listOf("nl", "de"), members())
        assertEquals(listOf("nl", "de"), source.stored!!.locations.map { it.listName })
        assertEquals(1, disk.files.size)

        repo.changeSubscriptionSettings { it.withGroupChoice(address, "Auto", "de") }
        answer = list("DIRECT")
        repo.refreshSubscription(address)
        assertEquals(listOf("nl", "DIRECT"), members())
        // The choice stays: the member may come back.
        val choices = source.stored!!.settings.groupChoicesOf(address)
        assertEquals(mapOf("Auto" to "de"), choices)
        assertEquals(GroupTarget.Server("nl"), repo.getListGroups(address)!!.groups.single().chosen(choices["Auto"]))

        repo.deleteSubscription(address)
        assertNull(repo.getListGroups(address))
        assertEquals(emptyMap(), disk.files)
        assertEquals(emptyList(), source.stored!!.settings.groupChoices)
    }

    @Test fun whatIsKeptOfASessionGoesWithItsList() = runTest {
        repo.importText(address)
        val session = GroupsSession("", emptyMap(), emptyMap(), 0)
        repo.keepSessionRecord(GroupsRecords.with(null, GroupsRecord(GroupsRecord.listOf(address), "c", session)))
        repo.deleteSubscription(address)
        assertNull(repo.sessionRecord())
    }

    @Test fun aListThatStopsHavingGroupsLosesItsFile() = runTest {
        repo.importText(address)
        answer = "trojan://made-up@nl.example.com:443#nl"
        repo.refreshSubscription(address)
        assertEquals(emptyMap(), disk.files)
    }

    // Every group gets its servers from a list inside the list, and that one does not answer.
    private val providersOnly = """
        proxies:
          - {name: nl, type: trojan, server: nl.example.com, port: 443, password: made-up}
          - {name: de, type: trojan, server: de.example.com, port: 443, password: made-up}
        proxy-providers:
          one: {type: http, url: 'https://lists.example.org/p', interval: 3600}
        proxy-groups:
          - {name: PROXY, type: select, proxies: [auto, DIRECT]}
          - {name: auto, type: url-test, use: [one]}
          - {name: Ads, type: select, proxies: [REJECT, DIRECT]}
        rules:
          - DOMAIN,ads.example.com,Ads
          - MATCH,PROXY
    """.trimIndent()

    @Test fun aListWhoseGroupsLeadToNoServerIsAnOrdinaryList() = runTest {
        answer = providersOnly
        repo.importText(address)
        assertEquals(2, source.stored!!.locations.size)
        assertNull(repo.getListGroups(address))
        assertFalse(byRules())
    }

    @Test fun aListRefreshedIntoThatStateGoesByItsFirstServer() = runTest {
        repo.importText(address)
        assertTrue(byRules())
        repo.setActiveLocationId(source.stored!!.locations.last().storageId)
        answer = providersOnly
        repo.refreshSubscription(address)
        assertEquals(emptyMap(), disk.files)
        assertFalse(byRules())
        assertEquals("nl", repo.getActiveLocation()!!.listName)
    }

    @Test fun aListThatMovedTakesItsGroupsAndChoices() = runTest {
        repo.importText(address)
        repo.changeSubscriptionSettings { it.withGroupChoice(address, "Auto", "de") }
        headers = headersOf("new-url", "https://moved.example.org/abc")
        repo.refreshSubscription(address)
        assertNotNull(repo.getListGroups("https://moved.example.org/abc"))
        assertNull(repo.getListGroups(address))
        assertEquals(mapOf("Auto" to "de"), source.stored!!.settings.groupChoicesOf("https://moved.example.org/abc"))
    }

    @Test fun plainHttpHasNoSay() = runTest {
        assertTrue(repo.importText("http://example.test/list"))
        assertEquals(emptyMap(), disk.files)
    }

    @Test fun aRefreshThatFailsKeepsWhatWasThere() = runTest {
        repo.importText(address)
        answer = ""
        repo.refreshSubscription(address)
        assertEquals(listOf("nl", "de"), members())
    }

    @Test fun aFileThatCannotBeReadIsNoGroups() = runTest {
        repo.importText(address)
        val name = disk.files.keys.single()
        disk.files[name] = "{".encodeToByteArray()
        assertNull(repo.getListGroups(address))
    }

    @Test fun choicesAreBoundedAndOnePerGroup() {
        var settings = SubscriptionSettings()
        repeat(SubscriptionSettings.MAX_GROUP_CHOICES + 5) { settings = settings.withGroupChoice(address, "g$it", "m") }
        assertEquals(SubscriptionSettings.MAX_GROUP_CHOICES, settings.groupChoices.size)
        settings = settings.withGroupChoice(address, "g10", "other")
        assertEquals("other", settings.groupChoicesOf(address)["g10"])
        assertEquals(1, settings.groupChoices.count { it.group == "g10" })
        assertNull(settings.withGroupChoice(address, "g10", null).groupChoicesOf(address)["g10"])
        val twice = SubscriptionSettings(groupChoices = listOf(GroupChoice(address, "g", "a"), GroupChoice(address, "g", "b")))
        assertEquals(mapOf("g" to "b"), twice.normalized().groupChoicesOf(address))
        assertEquals(emptyList(), twice.withoutSubscription(address).groupChoices)
    }

    private suspend fun byRules(): Boolean {
        val bundle = repo.getBundle()
        return goesByRules(bundle, bundle.activeListUrl()?.let { repo.getListGroups(it) })
    }

    @Test fun aNewListWithGroupsGoesByThemUntilAServerIsPicked() = runTest {
        repo.importText(address)
        assertTrue(byRules())
        val (nl, de) = source.stored!!.locations.map { it.storageId }

        // A session that moves by itself is not a pick.
        repo.setActiveLocationId(de)
        assertTrue(byRules())
        repo.chooseServer(de)
        assertFalse(byRules())

        // Neither a refresh nor the same link pasted again changes the way it goes.
        repo.refreshSubscription(address)
        assertFalse(byRules())
        repo.importText(address)
        assertFalse(byRules())

        val active = source.stored!!.activeLocationId
        repo.chooseRules(address)
        assertTrue(byRules())
        assertEquals(active, source.stored!!.activeLocationId)
        assertNotNull(nl)
    }

    @Test fun choosingTheRulesOfAnotherListTakesItsFirstEntry() = runTest {
        repo.importText("trojan://made-up@alone.example.com:443#alone")
        repo.importText(address)
        assertFalse(byRules())
        repo.chooseRules(address)
        assertTrue(byRules())
        assertEquals("nl", repo.getActiveLocation()!!.listName)
        repo.chooseRules("https://nobody.example.org/x")
        assertEquals("nl", repo.getActiveLocation()!!.listName)
    }

    @Test fun aListThatWasHereBeforeItHadGroupsDoesNotChange() = runTest {
        answer = "trojan://made-up@nl.example.com:443#nl"
        repo.importText(address)
        answer = list("de")
        repo.refreshSubscription(address)
        assertNotNull(repo.getListGroups(address))
        assertFalse(byRules())
    }

    @Test fun theWayAListGoesMovesAndLeavesWithIt() = runTest {
        repo.importText(address)
        headers = headersOf("new-url", "https://moved.example.org/abc")
        repo.refreshSubscription(address)
        assertEquals(setOf("https://moved.example.org/abc"), source.stored!!.settings.listsByRules)
        assertTrue(byRules())
        repo.deleteSubscription("https://moved.example.org/abc")
        assertEquals(emptySet(), source.stored!!.settings.listsByRules)
    }

    @Test fun aListGoesByItsRulesOnlyWithGroupsKeptAndItsEntryActive() = runTest {
        repo.importText(address)
        val bundle = repo.getBundle()
        val groups = repo.getListGroups(address)!!
        assertTrue(goesByRules(bundle, groups))
        assertFalse(goesByRules(bundle, null))
        assertFalse(goesByRules(bundle.copy(activeLocationId = null), groups))
        assertFalse(goesByRules(bundle.copy(settings = SubscriptionSettings()), groups))
    }
}
