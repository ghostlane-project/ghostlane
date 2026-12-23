package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.model.DeviceRefusal
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.repository.SubscriptionRefreshError
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The answers of provider panels to a list request, as captured in a lab
 * (`vectors/panel-answers.json`, which the command-line client reads too): each
 * one asked of the app's reader, which has to make of it what the vector says.
 * A refusal in any of the three forms, the status whatever it is, is one request
 * and no more; its servers go and its reason is kept. A list is read for its
 * servers; a non-2xx answer without the refusal flags is rejected.
 */
class PanelAnswersTest {
    private val file = File("src/commonTest/resources/vectors/panel-answers.json")
    private val url = "https://panel.example/sub/token"

    private class Source(var stored: LocationBundleV4? = null) : LocationsDataSource {
        override suspend fun loadLocationBundle(): LocationBundleV4? = stored
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) {
            stored = bundle
        }
        override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
        override suspend fun loadLegacyActiveLocationId(): String? = null
    }

    private class Identity : DeviceIdentityProvider {
        override suspend fun hwid(): String = "hwid-test"
    }

    private fun kind(word: String): DeviceRefusal = when (word) {
        "limit" -> DeviceRefusal.LimitReached
        "no-device" -> DeviceRefusal.NotSupported
        "blocked" -> DeviceRefusal.Blocked
        "ended" -> DeviceRefusal.Ended
        "traffic" -> DeviceRefusal.TrafficUsed
        "paused" -> DeviceRefusal.Paused
        "suspended" -> DeviceRefusal.Suspended
        else -> error("no kind $word")
    }

    private fun engineFor(case: JsonObject, requests: IntArray) = MockEngine {
        requests[0]++
        val headers = case.getValue("headers").jsonObject
        respond(
            content = case.getValue("body").jsonPrimitive.content,
            status = HttpStatusCode.fromValue(case.getValue("status").jsonPrimitive.int),
            headers = headersOf(*headers.entries.map { it.key to listOf(it.value.jsonPrimitive.content) }.toTypedArray())
        )
    }

    private fun repo(source: Source, engine: MockEngine) = LocationsRepositoryImpl(
        dataSource = source,
        httpClient = HttpClient(engine),
        deviceIdentityProvider = Identity()
    )

    private fun servedBefore() = Source(
        LocationBundleV4(
            activeLocationId = "alpha",
            locations = listOf(
                LocationEntry.from(
                    "alpha",
                    LocationConfig("Alpha", "room-alpha", "a".repeat(64), LocationConfig.PROVIDER_WB_STREAM),
                    subscriptionUrl = url
                )
            )
        )
    )

    @Test
    fun everyPanelAnswerIsWhatTheVectorSays() = runTest {
        val cases = Json.parseToJsonElement(file.readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 20, "the vector file was read: ${cases.size}")
        val failures = mutableListOf<String>()
        for (case in cases) {
            val name = case.getValue("name").jsonPrimitive.content
            val expect = case.getValue("expect").jsonObject
            val requests = IntArray(1)
            when {
                "refusal" in expect -> {
                    val want = expect.getValue("refusal").jsonObject
                    val source = servedBefore()
                    val report = repo(source, engineFor(case, requests)).refreshSubscription(url)
                    val reason = want.getValue("reason").jsonPrimitive.content
                    val error = report.failures.singleOrNull()?.error
                    if (requests[0] != 1) failures += "$name: ${requests[0]} requests, a refusal is one"
                    // The day a paused list is back is the app's to say, and not in the vector.
                    val said = (error as? SubscriptionRefreshError.DeviceRefused)?.copy(untilEpochMs = null)
                    if (said != SubscriptionRefreshError.DeviceRefused(reason, kind(want.getValue("kind").jsonPrimitive.content))) {
                        failures += "$name: $error"
                    }
                    if (source.stored!!.locations.isNotEmpty()) failures += "$name: a refused list kept its servers"
                    if (source.stored!!.refusedLists.size != 1) failures += "$name: the refusal is not kept"
                }
                "rejected" in expect -> {
                    val source = servedBefore()
                    val report = repo(source, engineFor(case, requests)).refreshSubscription(url)
                    val failure = report.failures.singleOrNull()
                    if (failure?.error != SubscriptionRefreshError.Rejected || failure.statusCode != expect.getValue("rejected").jsonPrimitive.int) {
                        failures += "$name: $failure"
                    }
                    if (source.stored!!.locations.size != 1) failures += "$name: a rejected answer changed the list"
                }
                else -> {
                    val want = expect.getValue("servers").jsonArray.map { it.jsonObject }
                    val source = Source()
                    repo(source, engineFor(case, requests)).importText(url)
                    val got = source.stored?.locations.orEmpty()
                    if (got.map { it.name } != want.map { it.getValue("label").jsonPrimitive.contentOrNull }) {
                        failures += "$name: servers ${got.map { it.name }}, want ${want.map { it.getValue("label") }}"
                    }
                    if (source.stored?.refusedLists.orEmpty().isNotEmpty()) failures += "$name: taken for a refusal"
                }
            }
        }
        assertEquals(emptyList(), failures)
    }
}
