package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.data.model.RoutingMode
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a seller's routing profile leaves with a list, for every case of
 * `vectors/seller-routing.json`, asked of the app's real reader: the earlier
 * answer if the case has one, then this one, then what the list keeps.
 *
 * A plain-http answer is held in two parts, as in [SellerControlsAnswersTest]:
 * the list is stored under the address it was added at, so the plain-http answer
 * reads as nothing, and what the earlier answer left is what the case expects.
 */
class SellerRoutingAnswersTest {
    private val file = File("src/commonTest/resources/vectors/seller-routing.json")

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

    private fun answerHeaders(answer: JsonObject): Headers =
        headersOf(*answer.getValue("headers").jsonObject.entries.map { it.key to listOf(it.value.jsonPrimitive.content) }.toTypedArray())

    private fun JsonObject.https(): Boolean = getValue("https").jsonPrimitive.boolean

    private fun JsonObject.texts(key: String): List<String> =
        (get(key) as? JsonArray)?.map { it.jsonPrimitive.content } ?: emptyList()

    @Test
    fun everySellerRoutingCaseIsWhatTheVectorSays() = runTest {
        val vector = Json.parseToJsonElement(file.readText()).jsonObject
        val body = vector.getValue("body").jsonPrimitive.content
        val cases = vector.getValue("cases").jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 50, "the vector file was read: ${cases.size}")
        val failures = mutableListOf<String>()
        for (case in cases) {
            val name = case.getValue("name").jsonPrimitive.content
            val earlier = case["before"] as? JsonObject
            val source = Source()
            var answer: JsonObject = earlier ?: case
            val repo = LocationsRepositoryImpl(
                dataSource = source,
                httpClient = HttpClient(MockEngine {
                    respond(answer["body"]?.jsonPrimitive?.content ?: body, headers = answerHeaders(answer))
                }),
                deviceIdentityProvider = Identity()
            )
            val address = (if (answer.https()) "https" else "http") + "://example.test/list"
            if (!repo.importText(address)) {
                failures += "$name: the list did not load"
                continue
            }
            if (earlier != null) {
                answer = case
                if (case.https()) {
                    repo.refreshSubscription(address)
                } else {
                    val read = sellerRouting({ key -> case.getValue("headers").jsonObject[key]?.jsonPrimitive?.contentOrNull?.trim() }, secure = false)
                    if (read != SellerRouting.Silent) failures += "$name: a plain http answer said something: $read"
                }
            }
            val kept = source.stored!!.locations.firstOrNull()?.metadata?.subscription?.routing
            val want = case.getValue("expect").jsonObject["routing"] as? JsonObject
            if ((kept != null) != (want != null)) {
                failures += "$name: kept ${kept?.let { "a plan" } ?: "nothing"}, want ${want?.let { "a plan" } ?: "nothing"}"
                continue
            }
            if (kept == null || want == null) continue
            val gotMode = kept.mode?.let { Json.encodeToString(RoutingMode.serializer(), it).trim('"') } ?: ""
            val wantMode = want["mode"]?.jsonPrimitive?.contentOrNull ?: ""
            if (gotMode != wantMode) failures += "$name: mode is '$gotMode', want '$wantMode'"
            if (kept.direct != want.texts("direct")) failures += "$name: direct is ${kept.direct}, want ${want.texts("direct")}"
            if (kept.tunnel != want.texts("tunnel")) failures += "$name: tunnel is ${kept.tunnel}, want ${want.texts("tunnel")}"
            if (kept.block != want.texts("block")) failures += "$name: block is ${kept.block}, want ${want.texts("block")}"
            val gotOrder = kept.order.orEmpty().map { Json.encodeToString(RouteStep.serializer(), it).trim('"') }
            if (gotOrder != want.texts("order")) failures += "$name: order is $gotOrder, want ${want.texts("order")}"
            val wantOnly = want["only_listed"]?.jsonPrimitive?.boolean ?: false
            if (kept.onlyListed != wantOnly) failures += "$name: only listed is ${kept.onlyListed}, want $wantOnly"
            val wantSets = (want["sets"] as? JsonObject)?.let { sets ->
                ProviderSets(
                    namesUrl = sets["names_url"]?.jsonPrimitive?.content ?: ProviderSets.DEFAULT_NAMES_URL,
                    addressesUrl = sets["addresses_url"]?.jsonPrimitive?.content ?: ProviderSets.DEFAULT_ADDRESSES_URL,
                    updated = sets["updated"]?.jsonPrimitive?.long,
                    block = sets.texts("block"),
                    tunnel = sets.texts("tunnel"),
                    direct = sets.texts("direct")
                )
            }
            if (kept.sets != wantSets) failures += "$name: sets are ${kept.sets}, want $wantSets"
            val wantDropped = want["dropped"]?.jsonPrimitive?.int ?: 0
            if (kept.dropped != wantDropped) failures += "$name: dropped is ${kept.dropped}, want $wantDropped"
        }
        assertEquals(emptyList(), failures)
    }
}
