package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.Headers
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.providerRoutingPlan
import org.olcbox.app.data.model.tunnelRouting
import java.io.File
import java.util.Base64
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Two things a seller's routing profile must never do, asked of the app's real
 * reader: a refresh does not turn back on what the person switched off, and a
 * profile that names geo files of its own makes the app ask for nothing but the
 * list. The profile is a case of `vectors/seller-routing.json`, so it is the
 * one the other tests read.
 */
class SellerRoutingRefreshTest {
    private val file = File("src/commonTest/resources/vectors/seller-routing.json")
    private val address = "https://example.test/list"
    private val russia = "a-russia-profile-with-a-file-of-its-own-picks-the-russia-mode-and-adds-the-files-set"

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

    /** The vectors' list body, and the `routing` header of the case called [name]. */
    private fun vector(name: String): Pair<String, String> {
        val vector = Json.parseToJsonElement(file.readText()).jsonObject
        val case = vector.getValue("cases").jsonArray.map { it.jsonObject }
            .first { it.getValue("name").jsonPrimitive.content == name }
        val routing = case.getValue("headers").jsonObject.getValue("routing").jsonPrimitive.content
        return vector.getValue("body").jsonPrimitive.content to routing
    }

    /** A list that is a Clash config brings its rules in its body: believed from https, under the headers, and gone with the rules. */
    @Test
    fun aClashConfigsRulesAreTheListsPlan() = runTest {
        fun body(rules: String) = "proxies:\n  - {name: nl, type: trojan, server: nl.example.com, port: 443, password: made-up}\nrules:\n$rules"
        var answer = body("  - DOMAIN-SUFFIX,bank.example,DIRECT\n  - MATCH,nl\n")
        var headers: Headers = headersOf()
        val source = Source()
        val repo = LocationsRepositoryImpl(
            dataSource = source,
            httpClient = HttpClient(MockEngine { respond(answer, headers = headers) }),
            deviceIdentityProvider = Identity()
        )
        fun plan() = source.stored!!.locations.single().providerRoutingPlan()
        assertTrue(repo.importText(address), "the list loads")
        assertEquals(listOf("bank.example"), plan()?.direct)

        headers = headersOf("routing", vector(russia).second)
        repo.refreshSubscription(address)
        assertEquals(RoutingMode.BypassRussia, plan()?.mode, "the headers have the last word")

        headers = headersOf()
        answer = body("  - MATCH,nl\n")
        repo.refreshSubscription(address)
        assertEquals(null, plan())

        val plain = Source()
        answer = body("  - DOMAIN-SUFFIX,bank.example,DIRECT\n  - MATCH,nl\n")
        assertTrue(
            LocationsRepositoryImpl(
                dataSource = plain,
                httpClient = HttpClient(MockEngine { respond(answer) }),
                deviceIdentityProvider = Identity()
            ).importText("http://example.test/list")
        )
        assertEquals(null, plain.stored!!.locations.single().providerRoutingPlan(), "a plain http answer has no say")
    }

    @Test
    fun aRefreshLeavesTheUsersSwitchAndTheListsPlanAsTheyWere() = runTest {
        val (body, profile) = vector(russia)
        var headers: Headers = headersOf("routing", profile)
        val source = Source()
        val repo = LocationsRepositoryImpl(
            dataSource = source,
            httpClient = HttpClient(MockEngine { respond(body, headers = headers) }),
            deviceIdentityProvider = Identity()
        )
        assertTrue(repo.importText(address), "the list loads")
        val first = source.stored!!
        assertEquals(address, first.locations.first().subscriptionUrl, "the list is kept under the address it was added at")
        val plan = assertNotNull(first.locations.first().providerRoutingPlan(), "the plan is kept with the list")
        // On, as it is until the person says otherwise: a tunnel would start with the list's mode.
        assertEquals(RoutingMode.BypassRussia, first.tunnelRouting(first.locations.first()).mode)

        repo.saveSubscriptionSettings(repo.getSubscriptionSettings().withProviderRouting(address, on = false))
        // The same profile once more, then an answer that says nothing of routing.
        repo.refreshSubscription(address)
        headers = headersOf()
        repo.refreshSubscription(address)

        val stored = source.stored!!
        val server = stored.locations.first()
        assertFalse(stored.settings.providerRoutingOn(address), "the switch stays off")
        assertEquals(plan, server.providerRoutingPlan(), "the plan stays with the list")
        assertEquals(stored.routing, stored.tunnelRouting(server), "a tunnel starts with the user's routing alone")
    }

    @Test
    fun aProfileThatNamesGeoFilesMakesTheAppAskForNothingButTheList() = runTest {
        val (body, profile) = vector(russia)
        val decoded = String(Base64.getDecoder().decode(profile.removePrefix("happ://routing/onadd/")))
        assertTrue("Geoipurl" in decoded && "Geositeurl" in decoded, "the case's profile names geo files")

        val asked = Collections.synchronizedList(mutableListOf<String>())
        val source = Source()
        val repo = LocationsRepositoryImpl(
            dataSource = source,
            httpClient = HttpClient(
                MockEngine { request ->
                    asked += request.url.toString()
                    respond(body, headers = headersOf("routing", profile))
                }
            ),
            deviceIdentityProvider = Identity()
        )
        assertTrue(repo.importText(address), "the list loads")
        repo.refreshSubscription(address)

        assertNotNull(source.stored!!.locations.first().providerRoutingPlan(), "the profile was read")
        assertTrue(asked.isNotEmpty(), "the list was asked for")
        assertEquals(emptyList(), asked.filterNot { it.startsWith(address) }, "every request is the list's own")
    }
}
