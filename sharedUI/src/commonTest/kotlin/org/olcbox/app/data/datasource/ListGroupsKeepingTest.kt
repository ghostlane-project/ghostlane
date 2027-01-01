package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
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
import org.olcbox.app.data.sets.ListGroupsKeeper
import org.olcbox.app.data.sets.ProviderSetsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is kept of a list's groups, when it is replaced and when it goes. */
class ListGroupsKeepingTest {
    private class Disk : ProviderSetsStore {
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
        httpClient = HttpClient(MockEngine { respond(answer, headers = headers) }),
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

    @Test fun aListThatStopsHavingGroupsLosesItsFile() = runTest {
        repo.importText(address)
        answer = "trojan://made-up@nl.example.com:443#nl"
        repo.refreshSubscription(address)
        assertEquals(emptyMap(), disk.files)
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
}
