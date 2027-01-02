package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.olcbox.app.CurrentAppInfo
import org.olcbox.app.data.device.DeviceDescription
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.model.DeviceRefusal
import org.olcbox.app.data.model.GroupCheck
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.data.repository.SubscriptionRefreshError
import org.olcbox.app.data.sets.ListGroupsKeeper
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.OutboundSpec
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/** The lists a Clash config names for its servers (`proxy-providers`): asked, read, named apart, kept. */
class NestedListsTest {
    private class Source(var stored: LocationBundleV4? = null) : LocationsDataSource {
        override suspend fun loadLocationBundle(): LocationBundleV4? = stored
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) {
            // As a store does: what is not written is gone.
            stored = JSON.decodeFromString(LocationBundleV4.serializer(), JSON.encodeToString(LocationBundleV4.serializer(), bundle))
        }
        override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
        override suspend fun loadLegacyActiveLocationId(): String? = null
    }

    private class Identity : DeviceIdentityProvider {
        override suspend fun hwid(): String = HWID
    }

    private class Answer(val body: String, val status: HttpStatusCode, val headers: Map<String, String>)

    private val address = "https://lists.example.org/config/0a1b2c3d4e"
    private val one = "https://one.example.com/sub/first-secret-key"
    private val two = "https://two.example.net/sub/second-secret-key"

    private val web = mutableMapOf<String, Answer>()
    private val asked = mutableListOf<HttpRequestData>()
    private val log = mutableListOf<String>()
    private val disk = ListGroupsKeepingTest.Disk()
    private val source = Source()
    private var meanwhile: suspend (String) -> Unit = {}
    /** The proxy of each request that went through one. */
    private val through = mutableListOf<SubscriptionFetchProxy>()
    private val repo = LocationsRepositoryImpl(
        dataSource = source,
        httpClient = client(),
        deviceIdentityProvider = Identity(),
        describeDevice = { DeviceDescription(os = "Lab OS", osVersion = "7", model = "Lab phone") },
        listGroups = ListGroupsKeeper(disk, Dispatchers.Unconfined),
        log = { log += it },
        clientThrough = { proxy, _ -> client(proxy) }
    )

    private fun client(proxy: SubscriptionFetchProxy? = null) = HttpClient(
        MockEngine { request ->
            asked += request
            proxy?.let { through += it }
            val url = request.url.toString()
            meanwhile(url)
            val answer = web[url] ?: Answer("", HttpStatusCode.BadGateway, emptyMap())
            respond(answer.body, answer.status, headersOf(*answer.headers.map { it.key to listOf(it.value) }.toTypedArray()))
        }
    )

    private fun says(url: String, body: String, status: HttpStatusCode = HttpStatusCode.OK, headers: Map<String, String> = emptyMap()) {
        web[url] = Answer(body, status, headers)
    }

    private fun servers(vararg names: String, host: String = "a.example.com", more: String = "") = names.withIndex().joinToString("\n", "proxies:\n") { (at, name) ->
        "  - {name: \"$name\", type: trojan, server: s$at.$host, port: 443, password: made-up$more}"
    }

    private fun link(name: String, host: String, kind: String = "trojan") = "$kind://made-up@$host:443#${name.encoded()}"

    private fun String.encoded() = encodeToByteArray().joinToString("") { "%" + (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /** A config of the two lists, whose groups take a list each and both. */
    private fun config(
        providers: String = "  first: {type: http, url: \"$one\"}\n  second: {type: http, url: \"$two\"}",
        groups: String = """
            |  - {name: Main, type: select, use: [first, second]}
            |  - {name: First, type: select, use: [first]}
            |  - {name: Second, type: url-test, use: [second]}
        """.trimMargin(),
        proxies: String = "",
        rules: List<String> = listOf("DOMAIN,a.example.com,First", "DOMAIN,b.example.com,Second", "MATCH,Main"),
        more: String = ""
    ) = listOf(proxies, "proxy-providers:\n$providers", "proxy-groups:\n$groups", "rules:", rules.joinToString("\n") { "  - $it" }, more)
        .filter { it.isNotEmpty() }.joinToString("\n")

    private fun entries() = source.stored!!.locations
    private fun names() = entries().map { it.location.name }
    private suspend fun groups(): ListGroups = assertNotNull(repo.getListGroups(address))
    private suspend fun members(group: String) = groups().group(group)?.members?.map { it.name }

    /** Who was asked, the list first. Those inside it are asked side by side, in no order. */
    private fun paths() = asked.map { it.url.toString() }.let { all -> all.take(1) + all.drop(1).sorted() }

    private fun bothAnswer() {
        says(address, config())
        says(one, servers("DE", "NL"))
        says(two, listOf(link("FI", "fi.example.net"), link("SE", "se.example.net")).joinToString("\n"))
    }

    @Test fun theServersOfTheListsInsideStandInTheListThatNamesThem() = runTest {
        bothAnswer()
        val report = repo.importReport(address)
        assertTrue(report.imported)
        assertEquals(4, report.added)
        assertEquals(0, report.refusedLines.total)
        assertEquals(listOf("DE", "NL", "FI", "SE"), names())
        assertEquals(setOf<String?>(address), entries().map { it.subscriptionUrl }.toSet())
        assertEquals(listOf("DE", "NL", "FI", "SE"), members("Main"))
        assertEquals(listOf("DE", "NL"), members("First"))
        assertEquals(listOf("FI", "SE"), members("Second"))
        assertEquals(listOf(address, one, two), paths())
        assertEquals(emptyList(), log)
        assertSound(groups(), entries().mapNotNull { it.listName }.toSet())

        repo.deleteSubscription(address)
        assertEquals(emptyList(), entries())
        assertEquals(emptyMap(), disk.files)
    }

    @Test fun base64AndOtherConfigsAreReadAsAnyListIs() = runTest {
        says(address, config())
        says(one, Base64.Default.encode(listOf(link("DE", "de.example.com"), link("DE", "de2.example.com"), "ss://broken").joinToString("\n").encodeToByteArray()))
        says(two, """{"outbounds":[{"type":"trojan","tag":"FI","server":"fi.example.net","server_port":443,"password":"made-up","tls":{"enabled":true}}]}""")
        val report = repo.importReport(address)
        // Two links with one name are numbered, as Clash numbers them.
        assertEquals(listOf("DE", "DE-01", "FI"), names())
        assertEquals(listOf("DE", "DE-01"), members("First"))
        assertEquals(1, report.refusedLines.damaged)
    }

    @Test fun ofANestedConfigOnlyItsServersAreTaken() = runTest {
        says(address, config(more = "mode: rule"))
        says(
            one,
            servers("DE") + "\nproxy-providers:\n  deeper: {type: http, url: \"$two/deeper\"}\n" +
                "proxy-groups:\n  - {name: Foreign, type: select, proxies: [DE, DIRECT]}\nrules:\n  - MATCH,DIRECT",
            headers = mapOf("profile-title" to "Somebody", "new-url" to "https://moved.example.com/x", "announce" to "Buy more")
        )
        says(two, servers("FI"))
        repo.importText(address)
        assertEquals(listOf("DE", "FI"), names())
        assertEquals(listOf("Main", "First", "Second"), groups().groups.map { it.name })
        assertEquals(GroupTarget.Group("Main"), groups().rest)
        assertEquals(listOf(address, one, two), paths())
        val subscription = entries().first().metadata?.subscription
        assertNull(subscription?.name)
        assertNull(subscription?.announce)
        assertEquals(address, entries().first().subscriptionUrl)
    }

    @Test fun whatIsSentIsWhatClashSendsAndNothingOfThisDevice() = runTest {
        says(
            address,
            config(
                providers = """
                    |  first: {type: http, url: "$one"}
                    |  second:
                    |    type: http
                    |    url: "$two"
                    |    header:
                    |      User-Agent: ["mihomo/1.18.3", "other"]
                    |      Authorization: ["token made-up"]
                    |      X-Plan: [home]
                    |      Cookie: [a=b]
                    |      Host: [other.example.com]
                    |      X-Bad: ["line\nbreak", "кириллица"]
                    |  third: {type: http, url: "https://user:p%40ss@three.example.com/sub", header: {User-Agent: plain}}
                """.trimMargin(),
                more = "global-ua: clash.meta"
            )
        )
        repo.importText(address)
        fun sent(url: String) = asked.single { it.url.toString() == url }
            .headers.entries().associate { it.key.lowercase() to it.value } - "accept-charset"
        assertEquals(listOf(HWID), sent(address)["x-hwid"])
        assertEquals(listOf(CurrentAppInfo.userAgent), sent(address)["user-agent"])
        assertEquals(mapOf("user-agent" to listOf("clash.meta"), "accept" to listOf("*/*")), sent(one))
        assertEquals(
            mapOf(
                "user-agent" to listOf("mihomo/1.18.3"), "authorization" to listOf("token made-up"),
                "x-plan" to listOf("home"), "accept" to listOf("*/*")
            ),
            sent(two)
        )
        assertTrue(setOf("User-Agent", "Authorization", "X-Plan").all { it in asked.single { it.url.toString() == two }.headers.names() })
        val three = sent("https://three.example.com/sub")
        assertEquals(listOf("plain"), three["user-agent"])
        assertEquals(listOf("Basic " + Base64.Default.encode("user:p@ss".encodeToByteArray())), three["authorization"])
        // Where the config says no name for it, Clash's own.
        asked.clear()
        says(address, config())
        repo.importText(address)
        assertTrue(sent(one).getValue("user-agent").single().startsWith("clash.meta/"))
    }

    @Test fun throughTheTunnelOrNotAtAll() = runTest {
        bothAnswer()
        val tunnel = SubscriptionFetchProxy("127.0.0.1", 1080, "made-up", "login")
        repo.importText(address, tunnel)
        assertEquals(listOf("DE", "NL", "FI", "SE"), names())
        assertEquals(listOf(address, one, two), paths())
        assertEquals(List(3) { tunnel }, through)

        // What does not answer through it is not asked beside it.
        web.remove(two)
        asked.clear()
        through.clear()
        repo.refreshSubscription(address, tunnel)
        assertEquals(listOf(address, one, two), paths())
        assertEquals(List(3) { tunnel }, through)
        assertEquals(listOf("DE", "NL", "FI", "SE"), names())
    }

    @Test fun aHostMaySendTheRequestOnButNeitherWithTheKeyNorInTheClear() = runTest {
        val login = one.replace("https://", "https://user:made-up@")
        says(address, config("  first: {type: http, url: \"$login\", header: {X-Plan: home}}\n  second: {type: http, url: \"$two\"}"))
        says(one, "", HttpStatusCode.Found, mapOf("Location" to "https://files.example.com/a"))
        says("https://files.example.com/a", servers("DE"))
        says(two, "", HttpStatusCode.Found, mapOf("Location" to "http://files.example.com/b"))
        says("http://files.example.com/b", servers("FI"))
        repo.importText(address)
        assertEquals(listOf("DE"), names())
        assertEquals(setOf(address, one, two, "https://files.example.com/a"), paths().toSet())
        val (first, sentOn) = listOf("one.example.com", "files.example.com").map { host -> asked.single { it.url.host == host } }
        assertTrue(first.headers[HttpHeaders.Authorization] != null)
        assertNull(sentOn.headers[HttpHeaders.Authorization])
        assertEquals(listOf("Nested list \"second\": its host answered 302, nothing of it is here yet"), log)
    }

    @Test fun aListThatIsSilentKeepsWhatItBrought() = runTest {
        bothAnswer()
        repo.importText(address)
        repo.changeSubscriptionSettings { it.withGroupChoice(address, "Main", "SE") }
        val before = entries().map { it.storageId to it.listName }

        says(one, servers("DE", "NL", "AT"))
        says(two, "", HttpStatusCode.BadGateway)
        val report = repo.refreshSubscription(address)
        assertEquals(1, report.updatedCount)
        assertFalse(report.hasFailures)
        assertEquals(listOf("DE", "NL", "AT", "FI", "SE"), names())
        assertEquals(before, entries().filter { it.listName != "AT" }.map { it.storageId to it.listName })
        assertEquals(listOf("DE", "NL", "AT", "FI", "SE"), members("Main"))
        assertEquals(listOf("Nested list \"second\": its host answered 502, its servers stay as they were (2)"), log)

        // An answer with no server in it is no answer either, nor is one the reader makes nothing of.
        for (body in listOf("", "<html>Login</html>", "proxies: []")) {
            log.clear()
            says(two, body)
            repo.refreshSubscription(address)
            assertEquals(listOf("FI", "SE"), members("Second"), body)
            assertEquals(1, log.size, body)
        }
        // The same by a link that is pasted again, and by the spare address.
        says(two, "", HttpStatusCode.BadGateway)
        repo.importText(address)
        assertEquals(listOf("DE", "NL", "AT", "FI", "SE"), names())
        assertEquals("SE", groups().group("Main")!!.chosen(source.stored!!.settings.groupChoicesOf(address)["Main"])?.name)

        says(two, link("FI", "fi.example.net"))
        repo.refreshSubscription(address)
        assertEquals(listOf("FI"), members("Second"))
    }

    @Test fun aSilentListStaysWhenTheListMovesOrItsSpareAnswers() = runTest {
        bothAnswer()
        val spare = "https://spare.example.org/config/0a1b2c3d4e"
        says(address, config(), headers = mapOf("fallback-url" to spare))
        repo.importText(address)
        says(two, "", HttpStatusCode.NotFound)
        says(spare, config())
        web.remove(address)
        repo.refreshSubscription(address)
        assertEquals(listOf("DE", "NL", "FI", "SE"), names())

        val moved = "https://moved.example.org/config/0a1b2c3d4e"
        says(address, config(), headers = mapOf("new-url" to moved))
        repo.refreshSubscription(address)
        assertEquals(listOf("DE", "NL", "FI", "SE"), names())
        assertEquals(setOf<String?>(moved), entries().map { it.subscriptionUrl }.toSet())
        says(moved, config())
        repo.refreshSubscription(moved)
        assertEquals(listOf("DE", "NL", "FI", "SE"), names())
    }

    @Test fun aListHeldTwiceIsNotKeptTwice() = runTest {
        bothAnswer()
        repo.changeSubscriptionSettings { it.copy(preventDuplicates = false) }
        repo.importText(address)
        repo.importText(address)
        assertEquals(8, entries().size)
        web.remove(two)
        repo.refreshSubscription(address)
        assertEquals(listOf("DE", "NL", "FI", "SE"), names())
    }

    @Test fun aListItsProviderClosedLosesItsServersAndOneThatCountsDevicesDoesNot() = runTest {
        bothAnswer()
        repo.importText(address)
        says(two, "anything", headers = mapOf("x-hwid-not-supported" to "true"))
        repo.refreshSubscription(address)
        assertEquals(listOf("FI", "SE"), members("Second"))
        assertEquals(
            "Nested list \"second\": its provider gives it only to a device that names itself, its servers stay as they were (2)",
            log.single()
        )
        log.clear()
        says(two, link("FI", "fi.example.net"), headers = mapOf("sub-closed" to "ended"))
        repo.refreshSubscription(address)
        assertEquals(listOf("DE", "NL"), names())
        assertEquals("Nested list \"second\" is closed by its provider (ended): its servers are gone", log.single())
        // What went by them goes nowhere, and not by another list's server.
        assertEquals(listOf<GroupTarget>(GroupTarget.Block()), groups().group("Second")!!.members)

        // With every one of them closed there is no server in the list: it fails, for their reason, and
        // nobody is asked twice.
        asked.clear()
        says(one, "", headers = mapOf("sub-closed" to "paused"))
        val report = repo.refreshSubscription(address)
        assertEquals(SubscriptionRefreshError.DeviceRefused("", DeviceRefusal.Ended), report.failures.single().error)
        assertEquals(listOf(address, one, two), paths())
        assertEquals(listOf("DE", "NL"), names())
    }

    @Test fun aListUnderAnotherAddressOrNameIsTheSameList() = runTest {
        bothAnswer()
        says(two, servers("DE", "SE", host = "b.example.com"))
        repo.importText(address)
        val before = entries().map { it.storageId to it.listName }
        assertEquals(listOf("DE", "NL", "DE (second)", "SE"), names())

        // Its key was changed, and the new address is silent at first.
        val rotated = "$two-changed"
        says(address, config("  first: {type: http, url: \"$one\"}\n  second: {type: http, url: \"$rotated\"}"))
        repo.refreshSubscription(address)
        assertEquals(before, entries().map { it.storageId to it.listName })
        // Then it answers, the other one has lost its own DE, and each name is still whose it was.
        says(one, servers("NL"))
        says(rotated, servers("DE", "SE", host = "b.example.com"))
        repo.refreshSubscription(address)
        assertEquals(listOf("NL", "DE (second)", "SE"), names())

        // Both change their names: each is known by its address, and the later one's silence loses nothing.
        says(
            address,
            config(
                "  second: {type: http, url: \"$one\"}\n  third: {type: http, url: \"$rotated\"}",
                groups = "  - {name: Main, type: select, use: [second, third]}\n  - {name: First, type: select, use: [third]}"
            )
        )
        web.remove(rotated)
        repo.refreshSubscription(address)
        assertEquals(listOf("NL", "DE (second)", "SE"), names())
        assertEquals(listOf("DE (second)", "SE"), members("First"))
    }

    @Test fun whatWaitsForItsServersIsHeldAndNotSentAnotherWay() = runTest {
        val groups = """
            |  - {name: Main, type: select, proxies: [Auto 2, Auto 1, DIRECT]}
            |  - {name: Auto 1, type: url-test, use: [first]}
            |  - {name: Auto 2, type: url-test, use: [second]}
            |  - {name: Mail, type: select, proxies: [DIRECT], use: [second]}
            |  - {name: Bank, type: select, use: [second], empty-fallback: DIRECT}
            |  - {name: Spread, type: load-balance, proxies: [DIRECT], use: [second]}
            |  - {name: Far, type: select, proxies: [Auto 2, DIRECT]}
            |  - {name: Next, type: fallback, proxies: [Auto 2, DIRECT]}
            |  - {name: Near, type: fallback, proxies: [Auto 2, Auto 1, DIRECT]}
        """.trimMargin()
        val rules = listOf("Auto 2", "Mail", "Bank", "Spread", "Far", "Next", "Near").mapIndexed { at, name -> "DOMAIN,s$at.example.com,$name" }
        says(address, config(groups = groups, rules = rules + "MATCH,DIRECT"))
        says(one, servers("DE"))
        repo.importText(address)
        assertEquals("Nested list \"second\": its host answered 502, nothing of it is here yet", log.single())

        val held = groups()
        fun group(name: String) = held.group(name)!!
        val block = GroupTarget.Block()
        val direct = GroupTarget.Direct()
        assertEquals(7, held.rules.size)
        assertEquals(listOf<GroupTarget>(block), group("Auto 2").members)
        // It starts on the one that has servers, and keeps the other for who chose it.
        assertEquals("Auto 1", group("Main").first)
        assertEquals(listOf("Auto 2", "Auto 1", "DIRECT"), group("Main").members.map { it.name })
        // DIRECT only where the author starts on it, or the person says so; not for a choice that is gone.
        assertEquals("DIRECT", group("Mail").first)
        assertEquals(direct, group("Mail").chosen(null))
        assertEquals(direct, group("Mail").chosen("DIRECT"))
        assertEquals(block, group("Mail").chosen("FI"))
        // The author's own word for a group without servers.
        assertEquals(listOf<GroupTarget>(direct), group("Bank").members)
        // One that chooses by itself would choose DIRECT.
        assertEquals(listOf<GroupTarget>(block), group("Spread").members)
        assertEquals("Auto 2", group("Far").first)
        // So does one over it, unless another that has servers stands between.
        assertEquals(listOf<GroupTarget>(block), group("Next").members)
        assertEquals(listOf("Auto 2", "Auto 1", "DIRECT"), group("Near").members.map { it.name })
        assertSound(held, setOf("DE"))

        says(two, link("FI", "fi.example.net"))
        repo.refreshSubscription(address)
        assertEquals(listOf("FI"), members("Auto 2"))
        assertEquals("Auto 2", groups().group("Main")!!.first)
        assertEquals(listOf("DIRECT", "FI"), members("Mail"))
    }

    @Test fun twoServersWithOneNameAreTwo() = runTest {
        says(address, config(proxies = servers("Home")))
        says(one, servers("DE", "DE · Hysteria2", "Home", "Main"))
        says(two, servers("DE", "DE · XHTTP", "FR", "DIRECT", host = "b.example.com"))
        repo.importText(address)
        assertEquals(
            listOf(
                "Home", "DE", "DE · Hysteria2", "Home (first)", "Main (first)",
                "DE (second)", "DE (second) · XHTTP", "FR", "DIRECT (second)"
            ),
            names()
        )
        assertEquals(names(), entries().map { it.listName })
        assertEquals(listOf("DE", "DE · Hysteria2", "Home (first)", "Main (first)"), members("First"))
        assertTrue(groups().group("Second")!!.members.all { it is GroupTarget.Server })
    }

    /** The name of a list stands behind a server's, and a caption in it would be the server's. */
    @Test fun aListWhoseNameHasACaptionInItTellsItsServersApart() = runTest {
        says(
            address,
            config(
                proxies = servers("DE", "DE (a", host = "c.example.com"),
                providers = "  \"a?serverDescription=x\": {type: http, url: \"$one\"}\n  \"a?serverDescription=y\": {type: http, url: \"$two\"}",
                groups = "  - {name: Main, type: select, include-all: true}", rules = listOf("MATCH,Main")
            )
        )
        says(one, servers("DE"))
        says(two, servers("DE", host = "b.example.com"))
        repo.importText(address)
        assertEquals(listOf("DE", "DE (a", "DE (a)", "DE (a 2)"), names())
    }

    /** One that names a server as another would be numbered: each keeps the name it came by, at every refresh. */
    @Test fun aNumberThatIsANameAlreadyIsPassedOver() = runTest {
        says(address, config())
        says(one, listOf(link("DE", "a1.example.net"), link("DE", "a2.example.net"), link("DE-01", "a3.example.net")).joinToString("\n"))
        says(two, servers("FI"))
        repeat(3) {
            repo.importText(address)
            assertEquals(listOf("DE", "DE-02", "DE-01", "FI"), names())
            assertEquals(listOf("a1", "a2", "a3"), entries().take(3).map { it.rawLink!!.substringAfter('@').substringBefore('.') })
        }
    }

    @Test fun aChoiceNeverGoesOverToAnotherListsServer() = runTest {
        says(address, config())
        says(one, servers("DE", "NL"))
        says(two, servers("DE", "FI", host = "b.example.com"))
        repo.importText(address)
        assertEquals(listOf("DE", "NL", "DE (second)", "FI"), names())
        suspend fun chosen(name: String) = groups().group("Main")!!.chosen(name)?.name

        // The first list's goes: the second's keeps the name it has, and does not take the choice of the other.
        says(one, servers("NL"))
        repo.refreshSubscription(address)
        assertEquals(listOf("NL", "DE (second)", "FI"), names())
        assertEquals("DE (second)", chosen("DE (second)"))
        assertEquals("NL", chosen("DE"))

        // One of a name the second list has already comes to the first: it is the newer that is told apart.
        says(one, servers("FI", "NL"))
        repo.refreshSubscription(address)
        assertEquals(listOf("FI (first)", "NL", "DE (second)", "FI"), names())
        // Also while the second is silent.
        says(two, "", HttpStatusCode.BadGateway)
        repo.refreshSubscription(address)
        assertEquals(listOf("FI (first)", "NL", "DE (second)", "FI"), names())
        // And what the config itself calls so is the config's.
        says(address, config(proxies = servers("FI", host = "c.example.com")))
        repo.refreshSubscription(address)
        assertEquals(listOf("FI", "FI (first)", "NL", "DE (second)", "FI (second)"), names())
    }

    @Test fun aRoomAndALineThroughARelayStandInNoGroup() = runTest {
        says(address, config())
        says(
            one,
            listOf(
                link("DE", "de.example.com"),
                "hysteria2://made-up@relay.example.com:443?sni=s.example.com&relay=dion:made-up#Call",
                "olcrtc://telemost?vp8channel@room-made-up#${"ab".repeat(32)}${'$'}Room"
            ).joinToString("\n")
        )
        says(two, servers("FI"))
        repo.importText(address)
        assertEquals(setOf("DE", "Call", "Room", "FI"), entries().map { it.listName }.toSet())
        assertEquals(listOf("DE"), members("First"))
        assertEquals(listOf("DE", "FI"), members("Main"))
        // They are the list's all the same, and stay with it.
        web.remove(one)
        repo.refreshSubscription(address)
        assertEquals(setOf("DE", "Call", "Room", "FI"), entries().map { it.listName }.toSet())
        assertEquals(listOf("DE", "FI"), members("Main"))
    }

    @Test fun aListsFiltersLookAtItsNamesAndTheGroupsAtTheChangedOnes() = runTest {
        says(
            address,
            config(
                providers = """
                    |  first:
                    |    type: http
                    |    url: "$one"
                    |    filter: "NL`DE"
                    |    exclude-filter: "(?i)trial"
                    |    exclude-type: "SS|http"
                    |    override:
                    |      additional-prefix: "A "
                    |      additional-suffix: " +"
                    |      skip-cert-verify: true
                    |      proxy-name:
                    |        - {pattern: "IPLC-(.*?)倍", target: "x${'$'}1"}
                    |        - {pattern: "(?<land>DE|NL)", target: "<${'$'}{land}>"}
                    |  second: {type: http, url: "$two", override: {skip-cert-verify: false}}
                """.trimMargin(),
                groups = """
                    |  - {name: Main, type: select, use: [first, second], filter: "FI`<DE>", default-selected: "A <DE> 1 +"}
                    |  - {name: First, type: select, use: [first], exclude-filter: "x2"}
                    |  - {name: Second, type: select, include-all-providers: true, exclude-type: "VLESS"}
                """.trimMargin()
            )
        )
        says(
            one,
            """
                |proxies:
                |  - {name: DE 1, type: trojan, server: a.example.com, port: 443, password: made-up}
                |  - {name: DE ss, type: ss, server: a.example.com, port: 1, cipher: aes-128-gcm, password: made-up}
                |  - {name: NL IPLC-2倍, type: vless, server: b.example.com, port: 443, uuid: $UUID, tls: true}
                |  - {name: NL Trial, type: trojan, server: c.example.com, port: 443, password: made-up}
                |  - {name: FR, type: trojan, server: d.example.com, port: 443, password: made-up}
            """.trimMargin()
        )
        says(two, link("FI", "fi.example.net").replace("#", "?allowInsecure=1&sni=fi.example.org#"))
        repo.importText(address)
        assertEquals(listOf("A <NL> x2 +", "A <DE> 1 +", "FI"), names())
        assertEquals(listOf("FI", "A <DE> 1 +"), members("Main"))
        assertEquals("A <DE> 1 +", groups().group("Main")!!.first)
        assertEquals(listOf("A <DE> 1 +"), members("First"))
        assertEquals(listOf("A <DE> 1 +", "FI"), members("Second"))
        val specs = entries().map { LinkParser.parse(it.rawLink!!) }
        assertTrue((specs[0] as OutboundSpec.Vless).insecure)
        assertTrue((specs[1] as OutboundSpec.Trojan).tls.insecure)
        assertFalse((specs[2] as OutboundSpec.Trojan).tls.insecure)
        assertEquals("fi.example.org", (specs[2] as OutboundSpec.Trojan).tls.sni)
    }

    @Test fun includeAllTakesTheListsByTheirNamesAndSeveralPatternsAreAnOrder() = runTest {
        says(
            address,
            config(
                proxies = servers("Home", "US own", host = "c.example.com"),
                providers = "  zeta: {type: http, url: \"$one\"}\n  alpha: {type: http, url: \"$two\"}",
                groups = """
                    |  - {name: All, type: select, include-all: true}
                    |  - {name: Ordered, type: select, proxies: [Home], use: [zeta, alpha], filter: "US`DE"}
                    |  - {name: Only, type: select, use: [zeta], filter: "US`DE"}
                    |  - {name: Mixed, type: select, include-all-providers: true, proxies: [DIRECT]}
                """.trimMargin(),
                rules = listOf("DOMAIN,a.example.com,Only", "MATCH,All")
            )
        )
        says(one, servers("DE z", "US z"))
        says(two, servers("DE a", "US a", "FR a", host = "b.example.com"))
        repo.importText(address)
        // The section has them as the config names its lists, a group as Clash does.
        assertEquals(listOf("Home", "US own", "DE z", "US z", "DE a", "US a", "FR a"), names())
        assertEquals(listOf("Home", "US own", "DE a", "US a", "FR a", "DE z", "US z"), members("All"))
        assertEquals(listOf("US z", "US a", "DE z", "DE a", "Home"), members("Ordered"))
        assertEquals(listOf("US z", "DE z"), members("Only"))
        assertEquals(listOf("DIRECT", "DE a", "US a", "FR a", "DE z", "US z"), members("Mixed"))
    }

    @Test fun aGroupAsksWhatItsListAsks() = runTest {
        says(
            address,
            config(
                providers = """
                    |  first: {type: http, url: "$one", health-check: {enable: true, url: "https://check.example.com/one", interval: 120, timeout: 900}}
                    |  second: {type: http, url: "$two", health-check: {enable: false, url: "https://check.example.com/two", interval: 60}}
                """.trimMargin(),
                groups = """
                    |  - {name: Main, type: url-test, use: [first, second]}
                    |  - {name: First, type: url-test, use: [first], url: "https://check.example.com/own", interval: 30}
                    |  - {name: Second, type: url-test, use: [second]}
                """.trimMargin()
            )
        )
        says(one, servers("DE"))
        says(two, servers("FI"))
        repo.importText(address)
        suspend fun check(name: String): GroupCheck = groups().group(name)!!.check
        assertEquals(GroupCheck(url = "https://check.example.com/one", interval = 120, timeout = 900), check("Main"))
        assertEquals(GroupCheck(url = "https://check.example.com/own", interval = 30, timeout = 900), check("First"))
        assertEquals(GroupCheck(url = "https://check.example.com/two"), check("Second"))
    }

    @Test fun whatIsNotTakenIsCountedAndNotAsked() = runTest {
        val not = listOf(
            "{type: file, path: ./mine.yaml}",
            "{type: http, url: \"http://plain.example.com/sub\"}",
            "{type: http}",
            "{type: http, url: \"$two/a\", dialer-proxy: Home}",
            "{type: http, url: \"$two/b\", override: {dialer-proxy: Home}}",
            "{type: http, url: \"$two/c\", override: {override-expr: ['.name = \"x\"']}}",
            "{type: http, url: \"$two/d\", filter: \"^(a+)+b\"}",
            "{type: http, url: \"$two/f\", override: {proxy-name: [{pattern: \"(a+)+b\", target: x}]}}",
            "{type: http, url: \"$two/g\", override: {additional-prefix: \"${"long ".repeat(50)}\"}}",
            "{type: inline, payload: []}",
            "{type: rss, url: \"$two/e\"}",
            "text"
        )
        says(
            address,
            config(
                proxies = servers("Home"),
                providers = not.withIndex().joinToString("\n") { (at, body) -> "  no$at: $body" } + "\n  first: {type: http, url: \"$one\"}",
                groups = """
                    |  - {name: Main, type: select, proxies: [Home], use: [first]}
                    |  - {name: First, type: select, use: [first]}
                    |  - {name: File, type: select, use: [no0]}
                """.trimMargin(),
                rules = listOf("DOMAIN,f.example.com,File", "DOMAIN,m.example.com,First", "MATCH,Main")
            )
        )
        says(one, servers("DE"))
        val report = repo.importReport(address)
        assertEquals(listOf("Home", "DE"), names())
        assertEquals(listOf(address, one), paths())
        assertEquals(not.size, report.refusedLines.notSupported)
        assertTrue("Nested lists left out: 1 (a file, which is not on this device)" in log, "$log")
        // Of a list that will not come nothing is waited for: its group goes, and its rules go on.
        assertNull(groups().group("File"))
        assertEquals(listOf(listOf("full:m.example.com")), groups().rules.map { it.names })
    }

    @Test fun sixteenListsAndTwoThousandServersAreTheMost() = runTest {
        val urls = (1..18).map { "https://many.example.com/sub/key-$it" }
        urls.forEachIndexed { at, url -> says(url, (0 until 150).joinToString("\n") { link("$at-$it", "s$it.n$at.example.net") }) }
        says(
            address,
            config(
                proxies = servers("Home"),
                providers = urls.withIndex().joinToString("\n") { (at, url) -> "  n$at: {type: http, url: \"$url\"}" },
                groups = "  - {name: Main, type: select, include-all: true}\n  - {name: First, type: select, use: [n0]}",
                rules = listOf("DOMAIN,f.example.com,First", "MATCH,Main")
            )
        )
        val report = repo.importReport(address)
        assertEquals((listOf(address) + urls.take(16)).toSet(), paths().toSet())
        assertEquals(17, paths().size)
        assertEquals(MAX_LIST_SERVERS, entries().size)
        assertEquals("Home", names().first())
        assertTrue(report.leftOut)
        assertEquals(2, report.refusedLines.notSupported)
        assertEquals(
            listOf(
                "Nested lists left out: 2 (more than 16)",
                "Nested lists: 401 servers left out, a list brings in 2000 at most"
            ),
            log
        )
    }

    /** A free list fills the room by itself; the small one beside it is there all the same. */
    @Test fun noListIsLeftOutForBeingTheLast() = runTest {
        says(address, config())
        says(one, (0 until MAX_LIST_SERVERS).joinToString("\n") { link("A$it", "a$it.example.net") })
        says(two, (0 until 50).joinToString("\n") { link("B$it", "b$it.example.net") })
        repo.importText(address)
        assertEquals(MAX_LIST_SERVERS, entries().size)
        assertEquals(50, members("Second")!!.size)
        assertEquals(MAX_LIST_SERVERS - 50, members("First")!!.size)
        assertEquals("Nested lists: 50 servers left out, a list brings in 2000 at most", log.single())
    }

    @Test fun theFiltersOfALargeConfigAreAllRun() {
        val lands = listOf(
            "🇩🇪|DE|Germany|Frankfurt|德国", "🇳🇱|NL|Netherlands|Amsterdam|荷兰",
            "🇫🇷|FR|France|Paris|Marseille|法国", "🇯🇵|JP|Japan|Tokyo|Osaka|日本"
        )
        val config = clashConfigOf(
            config(
                groups = (0 until 40).joinToString("\n") { at ->
                    "  - {name: G$at, type: url-test, include-all: true, filter: \"(?i)${lands[at % 4]}\", " +
                        "exclude-filter: \"(?i)traffic|expire|reset|website|channel|剩余|到期|官网|群组\"}"
                },
                rules = listOf("DOMAIN,a.example.com,G1", "MATCH,G0")
            )
        )!!
        val names = (0 until MAX_LIST_SERVERS).map { "${listOf("🇩🇪 Germany", "🇳🇱 Netherlands", "🇫🇷 France", "🇯🇵 Japan")[it % 4]} premium ${it / 4}" }
        val lists = listOf("first", "second").mapIndexed { at, list ->
            NestedServers(list, names.filterIndexed { place, _ -> place % 2 == at }.map { NestedServer(it, it, "vless") })
        }
        val started = TimeSource.Monotonic.markNow()
        val read = assertNotNull(clashGroups(config, names.toSet(), lists))
        assertNull(read.leftOut["filter"])
        assertEquals(List(40) { MAX_LIST_SERVERS / 4 }, read.groups.map { it.members.size })
        assertTrue(started.elapsedNow().inWholeMilliseconds < 10_000, "${started.elapsedNow()}")
    }

    @Test fun theyAreAskedSideBySideAndOneAddressOnce() = runTest {
        says(
            address,
            config(
                providers = """
                    |  first: {type: http, url: "$one", filter: DE}
                    |  again: {type: http, url: "$one", filter: NL}
                    |  second: {type: http, url: "$two"}
                """.trimMargin(),
                groups = "  - {name: Main, type: select, include-all: true}\n  - {name: First, type: select, use: [again]}"
            )
        )
        says(one, servers("DE", "NL"))
        says(two, servers("FI"))
        val arrived = mapOf(one to CompletableDeferred<Unit>(), two to CompletableDeferred())
        // Each is answered only once the other has been asked.
        meanwhile = { url ->
            arrived[url]?.complete(Unit)
            arrived.forEach { (other, came) -> if (url in arrived && other != url) came.await() }
        }
        repo.importText(address)
        assertEquals(listOf("DE", "NL", "FI"), names())
        assertEquals(setOf(address, one, two), paths().toSet())
        assertEquals(3, asked.size)
        assertEquals(listOf("NL"), members("First"))
    }

    @Test fun aListThatNamesNoServerOfItsOwnIsAListAllTheSame() = runTest {
        for (proxies in listOf("", "proxies:", "proxies: []")) {
            asked.clear()
            says(address, config(proxies = proxies))
            says(one, servers("DE"))
            says(two, servers("FI"))
            assertTrue(repo.importText(address), proxies)
            assertEquals(listOf("DE", "FI"), names())
            assertEquals(listOf("DE", "FI"), members("Main"))
        }
        // Its rules are read for a session by one server too, as those of any Clash config.
        says(address, config(rules = listOf("DOMAIN-SUFFIX,bank.example,DIRECT", "MATCH,Main")))
        repo.refreshSubscription(address)
        assertEquals(listOf("bank.example"), entries().first().metadata?.subscription?.routing?.direct)
    }

    @Test fun whenNoneAnswersTheReasonIsTheirsUnderTheListsOwnAddress() = runTest {
        says(address, config())
        says(two, "", HttpStatusCode.Forbidden)
        val report = repo.importReport(address)
        assertFalse(report.imported)
        assertEquals(address, report.failure?.url)
        assertEquals(SubscriptionRefreshError.Rejected, report.failure?.error)
        assertEquals(403, report.failure?.statusCode)
        // The host gave its list: it is not asked again as a browser.
        assertEquals(listOf(address, one, two), paths())
        assertEquals(2, log.size)
    }

    @Test fun onlyAListFetchedOverHttpsIsFollowed() = runTest {
        val plain = "http://lists.example.org/config/0a1b2c3d4e"
        says(plain, config(proxies = servers("Home")))
        says(one, servers("DE"))
        repo.importText(plain)
        assertEquals(listOf("Home"), names())
        assertEquals(listOf(plain), paths())
        // And no text that is pasted or opened as a file.
        asked.clear()
        repo.importText(config(proxies = servers("Other")))
        assertEquals(listOf("Home", "Other"), names())
        assertFalse(repo.importText(config()))
        assertEquals(emptyList(), asked)
    }

    @Test fun serversWrittenInTheConfigNeedNoAddress() = runTest {
        val payload = "payload: [{name: Kept, type: trojan, server: k.example.com, port: 443, password: made-up}]"
        says(
            address,
            config(
                providers = """
                    |  first: {type: inline, override: {additional-prefix: "in "}, $payload}
                    |  second: {type: http, url: "$two", $payload}
                """.trimMargin()
            )
        )
        repo.importText(address)
        // What a list that is asked has in the config stands in until it has answered.
        assertEquals(listOf("in Kept", "Kept"), names())
        assertEquals(listOf("in Kept"), members("First"))
        says(two, servers("FI", "SE"))
        repo.refreshSubscription(address)
        assertEquals(listOf("in Kept", "FI", "SE"), names())
        web.remove(two)
        repo.refreshSubscription(address)
        assertEquals(listOf("in Kept", "FI", "SE"), names())
    }

    @Test fun theListIsAskedAsOftenAsTheOneInsideThatWantsItMost() = runTest {
        suspend fun hours(first: String, second: String, header: String? = null): Int? {
            says(
                address,
                config("  first: {type: http, url: \"$one\"$first}\n  second: {type: http, url: \"$two\"$second}"),
                headers = listOfNotNull(header?.let { "profile-update-interval" to it }).toMap()
            )
            repo.refreshSubscription(address)
            return entries().map { it.metadata?.subscription?.updateIntervalHours }.distinct().single()
        }
        bothAnswer()
        repo.importText(address)
        assertEquals(24, hours("", ", interval: 0"))
        assertEquals(1, hours(", interval: 600", ", interval: 86400"))
        assertEquals(2, hours(", interval: 3601", ""))
        assertEquals(24, hours(", interval: 604800", ""))
        assertEquals(6, hours(", interval: 43200", "", header = "6"))
        assertEquals(12, hours(", interval: 43200", "", header = "48"))
    }

    @Test fun theChosenServerStaysItsOwnListsWhereTwoHoldOne() = runTest {
        fun account(name: String, password: String) = "trojan://$password@same.example.com:443#$name"
        says(address, config())
        says(one, account("A", "first-account"))
        says(two, account("B", "second-account"))
        repo.importText(address)
        repo.setActiveLocationId(entries().last().storageId)
        // The first list loses the server, the second keeps it.
        says(one, link("C", "c.example.com"))
        val report = repo.refreshSubscription(address)
        assertEquals(listOf("C", "B"), names())
        assertEquals("B", repo.getActiveLocation()?.name)
        assertFalse(report.selectionChanged)
        assertTrue("second-account" in repo.getActiveLocation()!!.rawLink!!)
    }

    @Test fun noAddressOfAListInsideIsWrittenAnywhere() = runTest {
        // Named by its address, as some do.
        says(
            address,
            config(
                providers = "  \"$one\": {type: http, url: \"$one\"}\n  \"two second-secret-key\": {type: http, url: \"$two\"}",
                groups = "  - {name: Main, type: select, include-all: true}\n  - {name: First, type: select, use: [\"$one\"]}"
            )
        )
        says(one, servers("DE"))
        says(two, servers("DE", host = "b.example.com"))
        repo.importText(address)
        // Told apart by its place in the config then.
        assertEquals(listOf("DE", "DE (2)"), names())
        web.remove(two)
        web.remove(one)
        repo.refreshSubscription(address)
        says(one, "", headers = mapOf("sub-closed" to "ended"))
        repo.refreshSubscription(address)
        assertEquals(4, log.size)
        val written = log + repo.exportBundle() + JSON.encodeToString(LocationBundleV4.serializer(), source.stored!!) +
            disk.files.map { it.key + it.value.decodeToString() }
        for (text in written) {
            for (secret in listOf("one.example.com", "two.example.net", "first-secret-key", "second-secret-key")) {
                assertFalse(secret in text, "$secret in $text")
            }
        }
        assertEquals("NestedRequest", NestedRequest(one, listOf("authorization" to "token")).toString())
    }

    @Test fun aNestedListThatHasItsAddressEncryptedOrTooLargeIsToldApart() = runTest {
        val sealed = "$one?crypt=1"
        says(address, config(providers = "  first: {type: http, url: \"$sealed\"}\n  second: {type: http, url: \"$two\"}"))
        says(sealed, servers("DE"))
        says(two, servers("FI") + "\n#" + "x".repeat(MAX_LIST_BODY_BYTES))
        assertFalse(repo.importReport(address).imported)
        assertEquals(
            listOf(
                "Nested list \"first\": it does not come encrypted as it should, nothing of it is here yet",
                "Nested list \"second\": too large, nothing of it is here yet"
            ),
            log
        )
    }

    private companion object {
        const val HWID = "0123456789abcdef"
        const val UUID = "55555555-5555-5555-5555-555555555555"
        val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }
    }
}
