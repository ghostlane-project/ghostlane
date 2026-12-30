package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.RoutingMode
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a list says of itself in its own lines, what a fragment for the whole
 * list does to its links and what a spare address in the list's address is:
 * the groups `lines`, `fragmentation` and `address` of `vectors/lists.json`
 * (which the command-line client reads too), asked of the app's real reader.
 */
class ListLinesTest {
    private val file = File("src/commonTest/resources/vectors/lists.json")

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

    private fun repo(source: Source, handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        LocationsRepositoryImpl(dataSource = source, httpClient = HttpClient(MockEngine(handler)), deviceIdentityProvider = Identity())

    private fun cases(group: String): List<JsonObject> =
        Json.parseToJsonElement(file.readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
            .filter { it.getValue("group").jsonPrimitive.content == group }
            .also { assertTrue(it.isNotEmpty(), "the vector file has $group cases") }

    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

    private fun headersOfCase(case: JsonObject) = headersOf(
        *case.getValue("headers").jsonObject.entries.map { it.key to listOf(it.value.jsonPrimitive.content) }.toTypedArray()
    )

    /** The case's body, with the line `repeat` asks to be written before it so many times. */
    private fun bodyOf(case: JsonObject): String {
        val body = case.text("body")
        val repeat = case["repeat"]?.jsonObject ?: return body
        return (repeat.text("line") + "\n").repeat(repeat.getValue("times").jsonPrimitive.int) + body
    }

    @Test
    fun everyLinesCaseIsWhatTheVectorSays() = runTest {
        val failures = mutableListOf<String>()
        for (case in cases("lines")) {
            val name = case.text("name")
            val source = Source()
            val scheme = if (case.getValue("https").jsonPrimitive.boolean) "https" else "http"
            val report = repo(source) { respond(bodyOf(case), headers = headersOfCase(case)) }
                .importReport("$scheme://example.test/list")
            val entries = source.stored?.locations.orEmpty()
            val kept = entries.firstOrNull()?.metadata?.subscription
            for ((key, value) in case.getValue("expect").jsonObject) {
                val want = value.jsonPrimitive.content
                val got = when (key) {
                    "servers" -> entries.size.toString()
                    "refused" -> report.refusedLines.total.toString()
                    "url" -> entries.firstOrNull()?.subscriptionUrl.orEmpty()
                    "title" -> kept?.name.orEmpty()
                    "updateIntervalHours" -> kept?.updateIntervalHours.toString()
                    "expire" -> ((kept?.expiresAtEpochMs ?: 0L) / 1000).toString()
                    "supportURL" -> kept?.supportUrl.orEmpty()
                    "webPageURL" -> kept?.webPageUrl.orEmpty()
                    "announce" -> kept?.announce.orEmpty()
                    "fallbackURL" -> kept?.fallbackUrl.orEmpty()
                    "infoText" -> kept?.infoText.orEmpty()
                    "routing" -> kept?.routing?.mode?.let { Json.encodeToString(RoutingMode.serializer(), it).trim('"') }.orEmpty()
                    else -> error("no key $key")
                }
                if (got != want) failures += "$name: $key is '$got', want '$want'"
            }
        }
        assertEquals(emptyList(), failures)
    }

    @Test
    fun everyFragmentationCaseIsWhatTheVectorSays() = runTest {
        val failures = mutableListOf<String>()
        for (case in cases("fragmentation")) {
            val source = Source()
            repo(source) { respond(case.text("body"), headers = headersOfCase(case)) }.importText("https://example.test/list")
            val got = source.stored?.locations.orEmpty().map { it.location.rawLink.orEmpty() }
            val want = case.getValue("expect").jsonObject.getValue("links").jsonArray.map { it.jsonPrimitive.content }
            if (got != want) failures += "${case.text("name")}: $got, want $want"
        }
        assertEquals(emptyList(), failures)
    }

    @Test
    fun everyAddressCaseIsWhatTheVectorSays() = runTest {
        val failures = mutableListOf<String>()
        for (case in cases("address")) {
            val asked = mutableListOf<String>()
            val source = Source()
            repo(source) {
                asked += it.url.toString()
                respond(LINK)
            }.importText(case.text("line"))
            val entry = source.stored?.locations?.firstOrNull()
            val want = case.getValue("expect").jsonObject
            val address = want.text("address")
            // The mock sees a name behind #, which no client sends; a spare is not even asked with it.
            if (asked.map { it.substringBefore('#') } != listOf(address.substringBefore('#')) || asked.any { "fallback" in it.lowercase() }) {
                failures += "${case.text("name")}: asked $asked"
            }
            if (entry?.subscriptionUrl != address) failures += "${case.text("name")}: stored ${entry?.subscriptionUrl}"
            val spare = entry?.metadata?.subscription?.fallbackUrl.orEmpty()
            if (spare != want.text("spare")) failures += "${case.text("name")}: spare '$spare'"
        }
        assertEquals(emptyList(), failures)
    }

    @Test
    fun theNextAnswerWithoutTheFragmentTakesItAway() = runTest {
        var headers = headersOf(
            "fragmentation-enable" to listOf("1"), "fragmentation-length" to listOf("3"),
            "fragmentation-interval" to listOf("1"), "fragmentation-packets" to listOf("tlshello")
        )
        val source = Source()
        val repo = repo(source) { respond(LINK, headers = headers) }
        repo.importText(MAIN)
        assertTrue("fragment=" in source.stored!!.locations.single().location.rawLink.orEmpty())
        headers = headersOf()
        repo.refreshSubscription(MAIN)
        assertEquals(LINK, source.stored!!.locations.single().location.rawLink)
    }

    /** The main address fails as [main] says, the spare one serves; what was asked, in order. */
    private suspend fun importWithSpare(source: Source, main: suspend MockRequestHandleScope.() -> HttpResponseData): Pair<Boolean, List<String>> {
        val asked = mutableListOf<String>()
        val imported = repo(source) {
            asked += it.url.toString()
            if (it.url.toString() == MAIN) main() else respond(LINK)
        }.importText(WITH_SPARE)
        return imported to asked.distinct()
    }

    @Test
    fun theSpareIsAskedWhenTheMainAddressFails() = runTest {
        val answers: List<suspend MockRequestHandleScope.() -> HttpResponseData> = listOf(
            { respond("", HttpStatusCode.BadGateway) },
            { throw RuntimeException("not reached") }
        )
        for (main in answers) {
            val source = Source()
            val (imported, asked) = importWithSpare(source, main)
            assertTrue(imported)
            assertEquals(listOf(MAIN, SPARE), asked)
            val entry = source.stored!!.locations.single()
            assertEquals(MAIN, entry.subscriptionUrl, "the list stays filed under its own address")
            assertEquals(SPARE, entry.metadata?.subscription?.fallbackUrl)
        }
    }

    @Test
    fun theSpareIsNotAskedWhenTheMainAddressSaysNo() = runTest {
        val source = Source()
        val (imported, asked) = importWithSpare(source) { respond("", HttpStatusCode.NotFound) }
        assertTrue(!imported)
        assertEquals(listOf(MAIN), asked)
    }

    @Test
    fun aFailureNamesNoPartBehindTheHash() = runTest {
        val report = repo(Source()) { respond("", HttpStatusCode.BadGateway) }.importReport(WITH_SPARE)
        assertEquals(MAIN, report.failure?.url)
    }

    private companion object {
        const val LINK = "vless://11111111-1111-1111-1111-111111111111@one.example:443?type=tcp#One"
        const val MAIN = "https://sub.example.test/abc"
        const val SPARE = "https://spare.example.test/abc"
        const val WITH_SPARE = "$MAIN#Name?fallback-url=https%3A%2F%2Fspare.example.test%2Fabc"
    }
}
