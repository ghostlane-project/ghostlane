package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.model.LocationBundleV4
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a seller's headers leave with a list, for every case of
 * `vectors/seller-controls.json` (which the command-line client reads too),
 * asked of the app's real reader: the earlier answer if the case has one, then
 * this one, then what the list keeps.
 *
 * A list is stored under the address it was added at, so an answer over plain
 * http cannot follow one over https for the same list in a test (a redirect
 * from https to http is refused by the client). Such a case is held in two
 * parts: the plain-http answer reads as nothing, and what the earlier answer
 * left is what the case expects.
 */
class SellerControlsAnswersTest {
    private val file = File("src/commonTest/resources/vectors/seller-controls.json")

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

    private fun JsonObject.text(key: String): String = get(key)?.jsonPrimitive?.contentOrNull ?: ""

    private fun JsonObject.sub(key: String): JsonObject = (get(key) as? JsonObject) ?: JsonObject(emptyMap())

    @Test
    fun everySellerCaseIsWhatTheVectorSays() = runTest {
        val vector = Json.parseToJsonElement(file.readText()).jsonObject
        val body = vector.getValue("body").jsonPrimitive.content
        val cases = vector.getValue("cases").jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 60, "the vector file was read: ${cases.size}")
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
                    val read = sellerControls({ key -> case.getValue("headers").jsonObject[key]?.jsonPrimitive?.contentOrNull?.trim() }, secure = false)
                    if (!read.isEmpty()) failures += "$name: a plain http answer said something: $read"
                }
            }
            val kept = source.stored!!.locations.firstOrNull()?.metadata?.subscription
            val want = case.getValue("expect").jsonObject
            val info = want.sub("info")
            val expire = want.sub("expire")
            val got = listOf(
                "info.text" to (kept?.infoText ?: ""),
                "info.color" to (kept?.infoColor ?: ""),
                "info.button_text" to (kept?.infoButtonText ?: ""),
                "info.button_link" to (kept?.infoButtonLink ?: ""),
                "expire.on" to (kept?.expireNotice == true).toString(),
                "expire.button_link" to (kept?.expireButtonLink ?: ""),
                "expire_notifications" to (kept?.expireNotification == true).toString(),
                "hide_settings" to (kept?.hideSettings == true).toString()
            )
            val wanted = listOf(
                info.text("text"),
                info.text("color"),
                info.text("button_text"),
                info.text("button_link"),
                (expire["on"]?.jsonPrimitive?.boolean == true).toString(),
                expire.text("button_link"),
                (want["expire_notifications"]?.jsonPrimitive?.boolean == true).toString(),
                (want["hide_settings"]?.jsonPrimitive?.boolean == true).toString()
            )
            got.zip(wanted).forEach { (g, w) ->
                if (g.second != w) failures += "$name: ${g.first} is '${g.second}', want '$w'"
            }
        }
        assertEquals(emptyList(), failures)
    }
}
