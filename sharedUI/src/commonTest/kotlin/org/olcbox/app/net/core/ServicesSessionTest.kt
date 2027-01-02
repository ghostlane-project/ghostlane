package org.olcbox.app.net.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.ProviderRoutingPlan
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.model.withProviderPlan
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.ListedSets
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.ready
import org.olcbox.app.net.services.ServicesPlan
import org.olcbox.app.net.toRules

/** A session by the person's services, from the stored settings to the core's rules. */
class ServicesSessionTest {
    private fun entry(id: String, name: String, kind: LocationKind = LocationKind.Trojan) = LocationEntry.from(
        storageId = id,
        location = LocationConfig(
            name = name, id = "x", kind = kind, key = "k".repeat(64),
            rawLink = "trojan://made-up@$id.example.com:443#$id".takeIf { kind != LocationKind.Olcrtc }
        ),
        subscriptionUrl = "https://lists.example.org/abc"
    )

    private val youtube = Routed.Service("youtube")
    private val finland = ServiceWay.Country("FI")
    private val routes = ServiceRoutes(on = true).with(youtube, finland)
    private val resolvers = DirectDns.Servers(listOf("192.0.2.53"))

    private fun bundle(routes: ServiceRoutes = this.routes, active: String = "nl") = LocationBundleV4(
        activeLocationId = active,
        locations = listOf(entry("fi", "FI Helsinki"), entry("nl", "NL Amsterdam"), entry("room", "FI Room", LocationKind.Olcrtc)),
        settings = SubscriptionSettings(services = routes)
    )

    private suspend fun launch(bundle: LocationBundleV4 = bundle()) = servicesLaunch(bundle, "Services")

    private suspend fun written(
        routes: ServiceRoutes = this.routes, settings: RoutingSettings = RoutingSettings(), active: String = "nl"
    ): GroupsSession {
        val launch = assertNotNull(launch(bundle(routes, active)))
        val mode = settings.toRules("/sets", resolvers).ready({ null }, { "/geo" })
        val input = launch.input(mode.routing, resolvers, ProgramSupport.NONE, lists = mode.lists)
        val own = CoreInbound.System(1080, SocksLogin("tunnel", "made-up"))
        return CoreInbound.groups(input, CoreInbound.Plan(own))
    }

    private class Rule(val fields: JsonObject, val to: String)

    /** The rules after the session's own, each with the name of what it sends to. */
    private fun GroupsSession.after(): List<Rule> {
        val rules = Json.parseToJsonElement(config).jsonObject.getValue("routing").jsonObject.getValue("rules").jsonArray
        val all = rules.map { it.jsonObject }.map { rule ->
            val tag = (rule["balancerTag"] ?: rule.getValue("outboundTag")).text()
            Rule(rule, tags[tag] ?: tag)
        }
        return all.drop(all.indexOfFirst { "192.168.0.0/16" in it.fields["ip"].texts() } + 1)
    }

    private fun Any?.text() = (this as JsonPrimitive).content
    private fun Any?.texts() = (this as? JsonArray).orEmpty().map { it.text() }

    @Test fun withServicesOffOrWithNoServerThereIsNone() = runTest {
        assertNull(launch(bundle(routes.copy(on = false))))
        assertNull(launch(LocationBundleV4(activeLocationId = null, settings = SubscriptionSettings(services = routes))))
        assertEquals(ServicesPlan.ADDRESS, assertNotNull(launch()).url)
    }

    /** A room is no member of a group: everything else then goes by a server of its country, or by the fastest. */
    @Test fun aPickedRoomLeavesTheRestToTheServers() = runTest {
        val session = written(active = "room")
        val rest = session.groups.single { it.name == ServicesPlan.REST }
        assertTrue(session.groups.none { it.name == ServicesPlan.PICKED })
        assertEquals("country:FI", session.tags[rest.author])
    }

    @Test fun aServiceGoesByItsCountryAndTheRestByThePickedServer() = runTest {
        val rules = written().after()
        assertEquals("country:FI", rules.first().to)
        assertTrue("domain:youtube.com" in rules.first().fields["domain"].texts())
        assertEquals(listOf("country:FI", ServicesPlan.REST), rules.map { it.to })
        val rest = written().groups.single { it.name == ServicesPlan.REST }
        assertEquals(ServicesPlan.PICKED, written().tags[rest.author])
    }

    @Test fun theModeOfTheSettingsStandsBehindTheServices() = runTest {
        val rules = written(settings = RoutingSettings(mode = RoutingMode.BypassRussia)).after()
        assertEquals(listOf("country:FI", "DIRECT", "DIRECT", ServicesPlan.REST), rules.map { it.to })
        assertTrue(rules[1].fields["domain"].texts().size > 100)
        // A name is not looked up to meet the region's addresses, as by one server.
        assertEquals("false", rules[2].fields["resolve"].text())
    }

    @Test fun inOnlyBlockedTheListGoesWhereTheRestGoesAndEverythingElseDirectly() = runTest {
        val session = written(settings = RoutingSettings(mode = RoutingMode.BlockedOnly))
        val rules = session.after()
        assertEquals(listOf("country:FI", "rest", "rest", "rest", "rest", "DIRECT", "rest"), rules.map { it.to })
        assertEquals(listOf(CoreBlockedOnly.NAMES), rules[1].fields["domain"].texts())
        assertEquals(CoreBlockedOnly.EVERY_ADDRESS, rules[5].fields["ip"].texts())
        // A name nobody named is looked up on the network, where it goes, and not through a server.
        assertNull(rules[2].fields["resolve"])
        val routing = Json.parseToJsonElement(session.config).jsonObject.getValue("routing").jsonObject
        val asks = routing.getValue("rules").jsonArray.map { it.jsonObject }.single { "dns-rules" in it["inboundTag"].texts() }
        assertEquals("dns-out", asks["outboundTag"].text())
    }

    @Test fun thePersonsOwnRulesStandBeforeTheirServicesAndTheirSitesBeforeThose() = runTest {
        val rules = written(
            routes.with(Routed.Site("video.example"), ServiceWay.Direct),
            RoutingSettings(directRules = listOf("bank.example"), tunnelRules = listOf("news.example"))
        ).after()
        assertEquals(listOf("domain:video.example", "domain:bank.example", "domain:news.example"), rules.take(3).map { it.fields["domain"].texts().single() })
        // What is to go through the tunnel does, whatever the rest does.
        assertEquals(listOf("DIRECT", "DIRECT", ServicesPlan.REST, "country:FI"), rules.take(4).map { it.to })
    }

    @Test fun whatTheListInUseAddsStandsBehindTheServicesInItsSteps() = runTest {
        val settings = RoutingSettings(directRules = listOf("bank.example", "shop.example"), tunnelRules = listOf("far.example"))
            .copy(listed = ListedSets(block = listOf("ads.example"), ownRules = setOf("bank.example")))
        val rules = written(settings = settings).after()
        // A service has many sites; each of the others here has the one written above.
        assertEquals(
            listOf("bank.example", "youtube.com", "ads.example", "far.example", "shop.example"),
            rules.mapNotNull { rule ->
                val names = rule.fields["domain"].texts().map { it.removePrefix("domain:") }
                names.firstOrNull { it == "youtube.com" } ?: names.firstOrNull()
            }
        )
        assertEquals(listOf("DIRECT", "country:FI", "block", "rest", "DIRECT", "rest"), rules.map { it.to })
    }

    /** A profile of nothing but sites to send directly is the list's word too, and not the person's. */
    @Test fun aListsPlainRulesDoNotStandBeforeThePersonsServices() = runTest {
        val own = RoutingSettings(directRules = listOf("bank.example"))
        for (plan in listOf(ProviderRoutingPlan(direct = listOf("youtube.com")), ProviderRoutingPlan(tunnel = listOf("youtube.com")))) {
            val rules = written(settings = own.withProviderPlan(plan, on = true)).after()
            assertEquals(listOf("domain:bank.example"), rules[0].fields["domain"].texts())
            assertEquals("country:FI", rules[1].to)
            assertEquals(listOf("domain:youtube.com"), rules[2].fields["domain"].texts())
            assertEquals(if (plan.direct.isEmpty()) "rest" else "DIRECT", rules[2].to)
        }
    }

    /** With nothing for the settings to add a platform hands over no rules, and the services are told apart all the same. */
    @Test fun everyRuleSaysWhatItIsOfInEveryMode() = runTest {
        val launch = assertNotNull(launch())
        for (routing in listOf(Routing.Global, RoutingSettings(mode = RoutingMode.BypassRussia).toRules("/sets", resolvers))) {
            val session = CoreInbound.groups(
                launch.input(routing, resolvers, ProgramSupport.NONE), CoreInbound.Plan(CoreInbound.System(1080, SocksLogin("tunnel", "made-up")))
            )
            assertEquals(session.rules.size, session.said.size)
            assertTrue(youtube.key in session.said)
        }
    }

    /** What has to go through a server goes by the picked one, whose name may say no country, and not by the first of the lists. */
    /** On a computer a session of the settings as they come has no rule at all, and is by the services none the less. */
    @Test fun withNoServiceChosenItIsASessionByTheServicesToo() = runTest {
        val launch = assertNotNull(launch(bundle(ServiceRoutes(on = true))))
        val session = CoreInbound.groups(
            launch.input(Routing.Global, DirectDns.Servers(emptyList()), ProgramSupport.NONE),
            CoreInbound.Plan(CoreInbound.System(1080, SocksLogin("tunnel", "made-up")))
        )
        assertTrue(session.byServices)
        assertEquals(session.rules.size, session.said.size)
        val kept = GroupsRecords.read(GroupsRecords.with(null, GroupsRecord("list", "config", session))).single().session
        assertTrue(kept.byServices)
        assertEquals(session.said, kept.said)
    }

    @Test fun withTheRestDirectlyTheLineIsThePickedServer() = runTest {
        val odd = bundle(routes.withRest(ServiceWay.Direct), active = "odd").let { it.copy(locations = it.locations + entry("odd", "My server")) }
        val session = assertNotNull(launch(odd)).let { launch ->
            CoreInbound.groups(
                launch.input(Routing.Global, resolvers, ProgramSupport.NONE), CoreInbound.Plan(CoreInbound.System(1080, SocksLogin("tunnel", "made-up")))
            )
        }
        val twin = assertNotNull(session.groups.single { it.name == ServicesPlan.REST }.twin)
        val balancers = Json.parseToJsonElement(session.config).jsonObject.getValue("routing").jsonObject.getValue("balancers").jsonArray
        val settings = balancers.map { it.jsonObject }.single { it["tag"].text() == twin.tag }.getValue("strategy").jsonObject.getValue("settings").jsonObject
        assertEquals(ServicesPlan.PICKED, session.tags[settings["first"].text()])
    }

    /** A room carries nothing of a session by groups: what is asked of the line is asked of a server's. */
    @Test fun aServerStandsInForAPickedRoom() = runTest {
        val bundle = bundle(active = "room")
        fun picked(id: String) = bundle.locations.single { it.storageId == id }.location
        val launch = assertNotNull(launch(bundle))
        assertEquals(picked("fi").rawLink, bundle.lineOf(picked("room"), launch).rawLink)
        assertEquals(picked("nl"), bundle.lineOf(picked("nl"), launch))
        assertEquals(picked("room"), bundle.lineOf(picked("room"), null))
        val elsewhere = bundle.copy(locations = bundle.locations.map { if (it.storageId == "room") entry("room", "JP Room", LocationKind.Olcrtc) else it })
        assertEquals(LocationKind.Trojan, elsewhere.lineOf(picked("room"), assertNotNull(launch(elsewhere))).kind)
    }

    @Test fun aChangedServiceOrModeLeavesTheFrame() = runTest {
        val first = written()
        assertTrue(first.frame.isNotEmpty())
        val moved = written(routes.with(youtube, ServiceWay.Country("NL")).with(Routed.Service("claude"), ServiceWay.Block))
        assertNotEquals(first.config, moved.config)
        assertEquals(first.frame, moved.frame)
        assertEquals(first.frame, written(settings = RoutingSettings(mode = RoutingMode.BypassRussia)).frame)
        // Detailed logs are not a rule.
        assertNotEquals(first.frame, written(routes.withRest(ServiceWay.Direct)).frame)
    }

    @Test fun aRunningSessionIsPlannedAgainFromTheSettingsOfNow() = runTest {
        val launch = assertNotNull(launch())
        val later = launch.withChoicesOf(SubscriptionSettings(services = routes.with(youtube, ServiceWay.Country("NL")).withRest(finland)))
        assertEquals("country:NL", later.groups.rules.single().to.name)
        assertEquals(mapOf(ServicesPlan.REST to "country:FI"), later.choices)
        assertEquals(launch.servers, later.servers)
        assertEquals(launch.groups.groups, later.groups.groups)
    }
}
