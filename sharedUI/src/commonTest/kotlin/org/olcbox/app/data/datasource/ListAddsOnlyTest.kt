package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.ProviderRoutingPlan
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.plainText
import org.olcbox.app.net.ImportPreview
import org.olcbox.app.net.ServerAddress
import org.olcbox.app.net.ServerNote
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.ui.components.ProviderRoutingCard
import org.olcbox.app.ui.components.providerRoutingCardFor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What a list, a link or a QR code can do: add servers, and no more. */
class ListAddsOnlyTest {

    private val key = "a".repeat(64)

    private fun line(host: String, name: String = "s", port: Int = 443) =
        "vless://55555555-5555-5555-5555-555555555555@$host:$port?security=tls&type=tcp&encryption=none#$name"

    /** A bundle as a stranger would write one to be pasted: the same shape as a backup. */
    private fun bundleText() = """
        {"version":5,"active_location_id":"mine","routing":{"preset":"global"},"locations":[
          {"storage_id":"mine","subscription_url":"https://elsewhere.example.test/list",
           "subscription_origin_link":"olcrtc://crypt1/abc","name":"Other",
           "endpoint":{"room_id":"room-other","key":"$key"},"carrier":"telemost","transport":{"type":"vp8channel"},
           "metadata":{"subscription":{"name":"Other list","support_url":"https://help.example.test"}}}
        ]}
    """.trimIndent()

    private fun mine() = LocationBundleV4(
        activeLocationId = "mine",
        locations = listOf(
            LocationEntry.from("mine", LocationConfig("Mine", "room-mine", key, LocationConfig.PROVIDER_TELEMOST))
        )
    )

    @Test
    fun pastedTextOnlyAddsAndTheChosenServerStaysChosen() = runTest {
        val source = Store(mine())

        assertTrue(LocationsRepositoryImpl(source).importText(bundleText()))

        val stored = source.stored!!
        assertEquals("mine", stored.activeLocationId)
        assertEquals(2, stored.locations.size)
        assertEquals("Mine", stored.locations.first().location.name)
        val added = stored.locations.last()
        assertTrue(added.storageId != "mine")
        assertNull(added.subscriptionUrl)
        assertNull(added.subscriptionOriginLink)
        assertNull(added.metadata?.subscription)
    }

    @Test
    fun aRestoreThatWasAskedForKeepsItAll() = runTest {
        val source = Store(mine())

        assertTrue(LocationsRepositoryImpl(source).importReport(bundleText(), restore = true).imported)

        val restored = source.stored!!.locations.single()
        assertEquals("mine", restored.storageId)
        assertEquals("https://elsewhere.example.test/list", restored.subscriptionUrl)
    }

    @Test
    fun aListsLineMayNotNameThisDevice() = runTest {
        val source = Store()
        val body = listOf("127.0.0.1", "localhost", "[::1]", "127.1", "0x7f000001", "0.0.0.0", "198.51.100.7")
            .joinToString("\n") { line(it, "at-$it") }

        assertTrue(listed(source, body).imported)

        assertEquals(listOf("at-198.51.100.7"), source.stored!!.locations.map { it.location.name })
    }

    @Test
    fun aServerTypedByHandMayNameThisDevice() = runTest {
        val source = Store()

        assertTrue(LocationsRepositoryImpl(source).importText(line("127.0.0.1")))

        assertEquals(1, source.stored!!.locations.size)
    }

    @Test
    fun theAddressesOfThisDeviceAndOfItsNetworkAreTold() {
        for (host in listOf("localhost", "a.localhost", "127.0.0.1", "127.9", "2130706433", "::1", "[::]", "::ffff:127.0.0.1")) {
            assertTrue(ServerAddress.isThisDevice(host), host)
        }
        for (host in listOf("198.51.100.7", "example.test", "1.1.1.1", "2001:db8::1", "128.0.0.1")) {
            assertFalse(ServerAddress.isThisDevice(host), host)
        }
        for (host in listOf("10.0.0.2", "172.16.1.1", "192.168.1.1", "nas.local", "router", "fd00::1", "fe80::1")) {
            assertTrue(ServerAddress.isLocalNetwork(host), host)
        }
        assertFalse(ServerAddress.isLocalNetwork("lists.example.test"))
    }

    @Test
    fun aListWhoseVersionIsNoNumberIsStillRead() {
        for (version in listOf("{}", "[4]", "null", "\"x\"")) {
            val text = bundleText().replace("\"version\":5", "\"version\":$version")

            assertEquals(1, ListReader.read(text)?.bundle?.locations?.size, version)
        }
    }

    @Test
    fun aServerOnTheNetworkHereAndOneWithNoEncryptionCarryANote() {
        val plain = "vless://55555555-5555-5555-5555-555555555555@192.168.1.5:80?security=none&type=tcp&encryption=none#p"
        val location = ListReader.read(plain)!!.bundle.locations.single().location

        assertEquals(listOf(ServerNote.LocalNetwork, ServerNote.NotEncrypted), ServerAddress.notes(location))
    }

    @Test
    fun namesAndNoticesCarryNoControlOrDirectionCharacters() {
        assertEquals("a b c", plainText("a\u202E b\nc\u2066"))
        val entry = LocationEntry.from(
            "x",
            LocationConfig("Ber\u202Elin\u0007", "room", key, LocationConfig.PROVIDER_TELEMOST)
        )
        assertEquals("Berlin", entry.location.name.trim())
    }

    @Test
    fun aButtonOfAListOpensAWebAddressOnly() {
        val kept = SubscriptionMetadata(supportUrl = "shortcuts://run", webPageUrl = "https://site.example.test")
            .normalized()

        assertNull(kept?.supportUrl)
        assertEquals("https://site.example.test", kept?.webPageUrl)
    }

    @Test
    fun aPlanIsHeldToTheSameRulesWhereverItCameFrom() {
        val plan = ProviderRoutingPlan(direct = listOf("0.0.0.0/1", "example.test", "nonsense rule ::"))
            .normalized()

        assertEquals(listOf("example.test"), plan?.direct)
    }

    @Test
    fun theQuestionNamesTheServersThatWouldBeTaken() {
        val preview = ImportPreview.of("# x://bank.example.test\n" + line("real.example.test"))

        assertEquals(listOf("real.example.test:443"), preview.hosts)
        assertEquals(1, preview.count)
    }

    @Test
    fun aListAddressInTheClearIsSaidToBeUnprotected() {
        assertTrue(ImportPreview.of("http://lists.example.test/a").unprotected)
        assertFalse(ImportPreview.of("https://lists.example.test/a").unprotected)
        assertFalse(ImportPreview.of("http://192.168.1.1/a").unprotected)
    }

    @Test
    fun nothingThatNamesTheDeviceGoesOverPlainHttp() = runTest {
        var sent: List<String> = emptyList()
        val engine = MockEngine { request ->
            sent = request.headers.names().filter { it.startsWith("x-") }
            respond(line("198.51.100.7"))
        }
        LocationsRepositoryImpl(Store(), httpClient = HttpClient(engine), deviceIdentityProvider = Hwid)
            .importText("http://lists.example.test/a")

        assertEquals(emptyList(), sent)
    }

    @Test
    fun aRedirectFromHttpsToHttpIsNotFollowed() = runTest {
        val asked = mutableListOf<String>()
        val engine = MockEngine { request ->
            asked += request.url.protocol.name
            if (request.url.protocol.name == "https") {
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://lists.example.test/a"))
            } else {
                respond(line("198.51.100.7"))
            }
        }
        val source = Store()

        assertFalse(LocationsRepositoryImpl(source, httpClient = HttpClient(engine)).importText("https://lists.example.test/a"))

        assertTrue("http" !in asked)
        assertTrue(source.stored?.locations.orEmpty().isEmpty())
    }

    @Test
    fun aListKeepsAtMostTwoThousandServersAndSaysSo() = runTest {
        val source = Store()
        val body = List(100_000) { "vless://a@b.example.test:1#same" }.joinToString("\n")
        val start = TimeSource.Monotonic.markNow()

        val report = listed(source, body)

        assertTrue(report.leftOut)
        assertEquals(MAX_LIST_SERVERS, source.stored!!.locations.size)
        assertEquals(MAX_LIST_SERVERS, source.stored!!.locations.map { it.storageId }.toSet().size)
        assertTrue(start.elapsedNow() < 30.seconds, "took ${start.elapsedNow()}")
    }

    @Test
    fun aSmallClashListIsReadInTime() {
        val merges = List(1_000_000) { "*e" }.joinToString(",")
        val aliases = List(100_000) { "*m" }.joinToString(",")
        val text = "e: &e {}\nm: &m {<<: [$merges]}\nproxies: [$aliases]\n"
        val start = TimeSource.Monotonic.markNow()

        ListReader.read(text)

        assertTrue(start.elapsedNow() < 30.seconds, "took ${start.elapsedNow()}")
    }

    @Test
    fun aRuleWithANameNoDomainHasIsNotWalked() {
        val name = "a.".repeat(1_000_000)
        val text = "proxies:\n- {name: A, type: trojan, server: de.example.test, port: 443, password: p}\n" +
            "rules:\n- DOMAIN-SUFFIX,$name,DIRECT\n- MATCH,PROXY\n"
        val start = TimeSource.Monotonic.markNow()

        ListReader.read(text)

        assertTrue(start.elapsedNow() < 30.seconds, "took ${start.elapsedNow()}")
    }

    @Test
    fun theHomeScreenIsToldWhenAListSendsTrafficPastTheTunnel() {
        val own = RoutingSettings()
        fun past(plan: ProviderRoutingPlan, on: Boolean = true) = providerRoutingCardFor(
            subscription = SubscriptionMetadata(name = "l", routing = plan),
            subscriptionUrl = "https://lists.example.test/a",
            originLink = null,
            routing = own,
            settings = SubscriptionSettings().withProviderRouting("https://lists.example.test/a", on),
            offered = RoutingMode.entries
        )?.past

        assertEquals(ProviderRoutingCard.Past.Part, past(ProviderRoutingPlan(direct = listOf("example.test"))))
        assertEquals(ProviderRoutingCard.Past.Part, past(ProviderRoutingPlan(mode = RoutingMode.BypassIran)))
        assertEquals(
            ProviderRoutingCard.Past.AllButListed,
            past(ProviderRoutingPlan(tunnel = listOf("example.test"), onlyListed = true))
        )
        assertNull(past(ProviderRoutingPlan(tunnel = listOf("example.test"))))
        assertNull(past(ProviderRoutingPlan(direct = listOf("example.test")), on = false))
    }

    private suspend fun listed(source: Store, body: String) =
        LocationsRepositoryImpl(source, httpClient = HttpClient(MockEngine { respond(body) }))
            .importReport("https://lists.example.test/a")

    private object Hwid : DeviceIdentityProvider {
        override suspend fun hwid(): String = "hwid-test"
    }

    private class Store(var stored: LocationBundleV4? = null) : LocationsDataSource {
        override suspend fun loadLocationBundle(): LocationBundleV4? = stored
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) {
            stored = bundle
        }
        override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
        override suspend fun loadLegacyActiveLocationId(): String? = null
    }
}
