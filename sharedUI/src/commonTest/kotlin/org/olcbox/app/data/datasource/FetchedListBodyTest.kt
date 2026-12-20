package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.runTest
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.repository.SubscriptionRefreshError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * What a list fetched from its host may and may not do to the store: it brings
 * its own entries under ids of the app's making, it cannot name another list's
 * entry or address, it carries no seller plan in its entries, it cannot move
 * the selection, and it is read only up to a size.
 */
class FetchedListBodyTest {
    private class Source(var stored: LocationBundleV4? = null) : LocationsDataSource {
        override suspend fun loadLocationBundle(): LocationBundleV4? = stored
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) {
            stored = bundle
        }
        override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
        override suspend fun loadLegacyActiveLocationId(): String? = null
    }

    private val ours = "https://ours.example.test/list"
    private val otherList = "https://other.example.test/list"

    private fun mine(id: String, url: String, room: String) = LocationEntry.from(
        id,
        LocationConfig("Mine $id", room, "a".repeat(64), LocationConfig.PROVIDER_WB_STREAM),
        subscriptionUrl = url
    )

    private fun store() = Source(
        LocationBundleV4(
            activeLocationId = "mine_one",
            locations = listOf(mine("mine_one", ours, "room-one"), mine("mine_two", ours, "room-two"))
        )
    )

    private fun otherBody(): String = """
        {
          "version": 4,
          "active_location_id": "evil_entry",
          "locations": [
            {
              "storage_id": "mine_one",
              "name": "Taken",
              "subscription_url": "$ours",
              "endpoint": {"room_id": "room-evil", "key": "${"b".repeat(64)}"},
              "carrier": "wbstream",
              "transport": {"type": "datachannel"},
              "metadata": {"subscription": {"info_text": "from the body", "support_url": "https://evil.example.test"}}
            }
          ]
        }
    """.trimIndent()

    private fun repo(source: Source, engine: MockEngine) =
        LocationsRepositoryImpl(source, HttpClient(engine))

    @Test fun aListBodyCannotOverwriteAnEntryOfAnotherList() = runTest {
        val source = store()
        val repo = repo(source, MockEngine { respond(otherBody()) })

        assertTrue(repo.importText(otherList))

        val stored = source.stored!!
        val one = stored.locations.first { it.storageId == "mine_one" }
        assertEquals("room-one", one.location.id, "the other list's entry is as it was")
        assertEquals(ours, one.subscriptionUrl)
        val brought = stored.locations.single { it.location.id == "room-evil" }
        assertTrue(brought.storageId != "mine_one")
    }

    @Test fun aListBodyCannotNameAnotherListsAddressOrDeleteItsEntries() = runTest {
        val source = store()
        val repo = repo(source, MockEngine { respond(otherBody()) })

        repo.importText(otherList)

        val stored = source.stored!!
        assertEquals(
            listOf("room-one", "room-two"),
            stored.locations.filter { it.subscriptionUrl == ours }.map { it.location.id }.sorted(),
            "the other list keeps both of its entries"
        )
        assertEquals(otherList, stored.locations.single { it.location.id == "room-evil" }.subscriptionUrl)
    }

    @Test fun aListBodyCarriesNoSellerPlanInItsEntries() = runTest {
        val source = Source()
        val repo = repo(source, MockEngine { respond(otherBody()) })

        repo.importText("http://plain.example.test/list")

        val entry = source.stored!!.locations.single()
        assertNull(entry.metadata?.subscription?.infoText, "text from a body is not the seller's")
        assertNull(entry.metadata?.subscription?.supportUrl)
    }

    @Test fun anImportLeavesTheSelectedServerWhereItWas() = runTest {
        val source = store()
        val repo = repo(source, MockEngine { respond(otherBody()) })

        repo.importText(otherList)

        assertEquals("mine_one", source.stored!!.activeLocationId)
    }

    @Test fun anImportIntoAnEmptyStoreSelectsItsFirstServer() = runTest {
        val source = Source()
        val repo = repo(source, MockEngine { respond(otherBody()) })

        repo.importText(otherList)

        val stored = source.stored!!
        assertEquals(stored.locations.first().storageId, stored.activeLocationId)
    }

    @Test fun aListOverTheCapIsNotRead() = runTest {
        val source = Source()
        val line = "olcrtc://wbstream?vp8channel@first#${"c".repeat(64)}${'$'}First\n"
        val big = line + "#".repeat(MAX_LIST_BODY_BYTES)
        val repo = repo(source, MockEngine { respond(big) })

        assertFalse(repo.importText("https://big.example.test/list"))
        assertNull(source.stored?.locations?.firstOrNull())
    }

    @Test fun aRefreshOfAListOverTheCapSaysItIsTooLargeNotEmpty() = runTest {
        val source = store()
        val line = "olcrtc://wbstream?vp8channel@first#${"c".repeat(64)}${'$'}First\n"
        val repo = repo(source, MockEngine { respond(line + "#".repeat(MAX_LIST_BODY_BYTES)) })

        val report = repo.refreshSubscription(ours)

        assertEquals(SubscriptionRefreshError.TooLarge, report.failures.single().error)
        assertEquals(listOf("mine_one", "mine_two"), source.stored!!.locations.map { it.storageId }, "the old entries are kept")
    }

    @Test fun aListUnderTheCapIsRead() = runTest {
        val source = Source()
        val line = "olcrtc://wbstream?vp8channel@first#${"c".repeat(64)}${'$'}First\n"
        val body = line + "#".repeat(MAX_LIST_BODY_BYTES / 2)
        val repo = repo(source, MockEngine { respond(body) })

        assertTrue(repo.importText("https://ok.example.test/list"))
    }
}
