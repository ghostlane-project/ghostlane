package org.olcbox.app.net.services

import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.Road
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.XrayGeodata
import org.olcbox.app.net.core.CoreConfig
import org.olcbox.app.net.core.GroupsInput
import org.olcbox.app.net.core.ProgramSupport
import org.olcbox.app.net.SocksLogin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Where a person's services go over the servers of every list ([ServicesPlan]). */
class ServicesPlanTest {
    private fun entry(id: String, name: String, link: String, kind: LocationKind = LocationKind.Vless) = LocationEntry.from(
        storageId = id,
        location = LocationConfig(name = name, id = "x", kind = kind, key = "k".repeat(64), rawLink = link.takeIf { kind != LocationKind.Olcrtc }),
        subscriptionUrl = "https://lists.example.org/abc"
    )

    private fun trojan(host: String) = "trojan://made-up@$host:443#x"
    private fun hysteria(host: String) = "hysteria2://made-up@$host:443?sni=a.example.com#x"
    private fun reality(host: String) =
        "vless://27848739-7e62-4138-9fd3-098a63964b6b@$host:443?security=reality&pbk=${"A".repeat(43)}&sni=a.example.com&fp=chrome&flow=xtls-rprx-vision#x"

    private val entries = listOf(
        entry("fi-h", "FI Helsinki · Hysteria2", hysteria("fi1.example.com"), LocationKind.Hysteria2),
        entry("fi-r", "FI Helsinki", reality("fi1.example.com")),
        entry("fi2", "🇫🇮 Espoo", trojan("fi2.example.com")),
        entry("nl", "Нидерланды", trojan("nl.example.com")),
        entry("nl-h", "NL Amsterdam", hysteria("nl2.example.com"), LocationKind.Hysteria2),
        entry("none", "Fast one", trojan("none.example.com")),
        entry("room", "DE Berlin", "", LocationKind.Olcrtc),
        entry("socks", "DE Proxy", "socks5://user:made-up@de.example.com:1080#x", LocationKind.Socks),
    )

    private fun lines(active: String? = "nl") = ServiceLines(entries, entries.firstOrNull { it.storageId == active })
    private fun plan(routes: ServiceRoutes = ServiceRoutes(on = true), active: String? = "nl", limit: Int = 400) =
        ServicesPlan(lines(active), routes, limit)

    private fun routes(vararg of: Pair<Routed, ServiceWay>, rest: ServiceWay = ServiceWay.Picked) =
        of.fold(ServiceRoutes(on = true, rest = rest.key)) { all, (what, way) -> all.with(what, way) }

    private fun service(id: String) = Routed.Service(id)
    private fun country(code: String, kind: TransportKind? = null, road: Road? = null) = ServiceWay.Country(code, kind, road)

    /** Every server a group can lead to, by its name. */
    private fun ServicesPlan.reach(target: GroupTarget): Set<String> = when (target) {
        is GroupTarget.Server -> setOf(target.name)
        is GroupTarget.Group -> groups().group(target.name)!!.members.flatMapTo(mutableSetOf()) { reach(it) }
        else -> setOf(target.name)
    }

    @Test fun theServersOfEveryListAreFoundByTheirCountry() {
        val lines = lines()
        assertEquals(listOf("FI", "NL"), lines.countries.keys.toList())
        assertEquals(listOf("FI Helsinki · Hysteria2", "FI Helsinki", "🇫🇮 Espoo"), lines.countries.getValue("FI").map { it.name })
        assertEquals(listOf("Нидерланды", "NL Amsterdam"), lines.countries.getValue("NL").map { it.name })
        // A room and a plain proxy are nothing the app sends anybody to.
        assertFalse(lines.all.any { it.storageId in setOf("room", "socks") })
        assertTrue(lines.carries(country("NL", TransportKind.Hysteria2)))
        assertTrue(lines.carries(country("FI", TransportKind.Hysteria2)))
        assertFalse(lines.carries(country("FI", TransportKind.Xhttp)))
        assertFalse(lines.carries(country("DE")))
    }

    @Test fun aRouteStandsUnderTheCountryItsArrowLeadsTo() {
        val names = listOf(
            "🇷🇺 Санкт-Петербург · XHTTP → 🇩🇪" to "DE", "🇷🇺 Москва · Hy2 → 🇫🇮" to "FI", "🇷🇺→🇩🇪 #2" to "DE",
            "RU → DE" to "DE", "RU -> UK" to "GB", "🇷🇺 ➡️ NL Amsterdam" to "NL", "Россия => Германия" to "DE",
            "🇷🇺 → 🇫🇮 → 🇸🇪" to "SE", "DE via RU" to "DE", "➡️ Германия" to "DE", "🇩🇪 Берлин →" to "DE",
            // Where it leads is not said, or two are: nobody may guess.
            "🇷🇺 Москва → быстрый" to null, "🇷🇺 → 🇩🇪🇫🇮" to null, "🇷🇺 🇩🇪" to null
        )
        for ((name, code) in names) assertEquals(code, ServiceLines.countryOf(name), name)

        val list = ServiceLines(names.take(2).mapIndexed { at, (name, _) -> entry("$at", name, trojan("ru$at.example.com")) }, null)
        assertEquals(setOf("DE", "FI"), list.countries.keys)
    }

    @Test fun aRouteBehindAProvidersNameStandsUnderItsExit() {
        val names = listOf(
            "Мой VPN FI via RU" to "FI", "Мой VPN 🚀 NL Direct" to "NL", "E2E FI 2 via RU 3" to "FI", "MY VPN SE via RU" to "SE", "IT Shop UK Direct" to "GB",
            // No two letters before the word, or none that are a country's: nothing is made up.
            "Мой VPN Direct" to null, "Fast via RU" to null, "My QX Direct" to null, "AB via CD DE" to null
        )
        for ((name, code) in names) assertEquals(code, ServiceLines.countryOf(name), name)
    }

    @Test fun aNameSaysByWhichRoadItsServerIsReached() {
        val russia = Road.Via("RU")
        val names = listOf(
            "🇷🇺 Санкт-Петербург · XHTTP → 🇩🇪" to russia, "RU -> UK" to russia, "Россия => Германия" to russia, "🇷🇺 ➡️ NL Amsterdam" to russia,
            "Мой VPN FI 2 via RU 3" to russia, "DE via RU" to russia, "Германия через Россию" to russia, "Finland via Turkey" to Road.Via("TR"),
            // What follows the country on the way is of something else, and so is what stands around it.
            "Германия через Россию 🇩🇪" to russia, "Через Россию | Германия" to russia, "🇩🇪 Germany (via Russia)" to russia, "🇫🇮 Finland |via RU" to russia,
            "🇰🇷 через Южную Корею 2" to Road.Via("KR"), "🇩🇪 via the Netherlands" to Road.Via("NL"), "🇩🇪 via 🇹🇷 🇩🇪" to Road.Via("TR"), "FI via UK" to Road.Via("GB"),
            "🇩🇪 آلمان از طریق روسیه" to russia, "🇩🇪 德国 经俄罗斯中转" to russia, "德国 经济型" to Road.Straight,
            // Not every `via` is of a country, and an arrow beside it still is.
            "🇩🇪 Germany via Reality" to Road.Straight, "🇷🇺 → 🇩🇪 via Hysteria2" to russia, "DE via WARP" to Road.Straight, "Bolivia 🇧🇴" to Road.Straight,
            // It begins where its first stop is.
            "🇷🇺 → 🇫🇮 → 🇸🇪" to russia,
            "Мой VPN NL Direct" to Road.Straight, "🇫🇮 Helsinki" to Road.Straight, "➡️ Германия" to Road.Straight, "🇩🇪 Берлин →" to Road.Straight,
            // There is a server on the way, and nobody says where.
            "LTE → 🇩🇪" to null
        )
        for ((name, road) in names) assertEquals(road, ServiceLines.roadOf(name), name)
    }

    private val twoRoads = listOf(
        entry("1", "FI Direct", trojan("fi.example.com")), entry("2", "FI Direct · Hysteria2", hysteria("fi.example.com"), LocationKind.Hysteria2),
        entry("3", "FI via RU", trojan("ru.example.com")), entry("4", "FI via RU · Hysteria2", hysteria("ru.example.com"), LocationKind.Hysteria2),
        entry("5", "FI 2 via RU", trojan("ru2.example.com")), entry("6", "NL via RU", trojan("ru3.example.com"))
    )

    @Test fun aServiceKeepsToTheRoadItWasGivenAndThenToItsCountry() {
        val plan = ServicesPlan(ServiceLines(twoRoads, null), routes(service("youtube") to country("FI", road = Road.Via("RU"))))
        val groups = plan.groups()
        val through = groups.group(groups.rules.single().to.name)!!
        assertEquals(GroupKind.FIRST_ALIVE, through.kind)
        assertEquals("country:FI", through.members.last().name)
        // The fastest of those it leads through, before anything else of the country.
        val fastest = groups.group(through.members.first().name)!!
        assertEquals(GroupKind.FASTEST, fastest.kind)
        assertEquals(setOf("FI via RU", "FI via RU · Hysteria2", "FI 2 via RU"), plan.reach(GroupTarget.Group(fastest.name)))
        // By a kind too: that kind by that road, then the road, and by it the country.
        val both = groups.group(plan.target(country("FI", TransportKind.Hysteria2, Road.Via("RU"))).name)!!
        assertEquals(listOf("FI via RU · Hysteria2", through.name), both.members.map { it.name })
        // One exit is its own group.
        val straight = groups.group(plan.target(country("FI", road = Road.Straight)).name)!!
        assertEquals(setOf("FI Direct", "FI Direct · Hysteria2"), plan.reach(straight.members.first()))
    }

    @Test fun aCountryWithOneRoadGoesByIt() {
        val plan = ServicesPlan(ServiceLines(twoRoads, null), routes(service("youtube") to country("NL", road = Road.Via("RU"))))
        for (road in listOf(Road.Via("RU"), Road.Straight, Road.Via("TR"), null)) {
            assertEquals(GroupTarget.Group("country:NL"), plan.target(country("NL", road = road)))
        }
        assertTrue(plan.groups().groups.none { it.name.startsWith("road:NL") || it.name.startsWith("country:NL::") })
    }

    @Test fun anotherRoadChangesRulesAndNothingElse() {
        fun by(road: Road?) = ServicesPlan(ServiceLines(twoRoads, null), routes(service("youtube") to country("FI", road = road))).groups()
        assertEquals(by(null).groups, by(Road.Via("RU")).groups)
        assertEquals(by(Road.Straight).groups, by(Road.Via("RU")).groups)
        assertEquals(3, listOf(null, Road.Straight, Road.Via("RU")).map { by(it).rules.single().to }.distinct().size)
    }

    @Test fun twoServersWithOneNameAreTwo() {
        val twins = ServiceLines(listOf(entry("a", "FI", trojan("a.example.com")), entry("b", "FI", trojan("b.example.com"))), null)
        assertEquals(listOf("FI", "FI (2)"), twins.all.map { it.name })
    }

    @Test fun aServiceOfACountryNeverLeavesItNorTheTunnel() {
        val plan = plan(routes(service("youtube") to country("FI"), service("claude") to country("NL", TransportKind.Hysteria2)))
        assertEquals(setOf("FI Helsinki · Hysteria2", "FI Helsinki", "🇫🇮 Espoo"), plan.reach(plan.target(country("FI"))))
        // Of a kind first; the country's others when it is silent, and nothing else.
        val byKind = plan.groups().group(plan.target(country("NL", TransportKind.Hysteria2)).name)!!
        assertEquals(GroupTarget.Server("NL Amsterdam"), byKind.members.first())
        assertEquals(setOf("Нидерланды", "NL Amsterdam"), plan.reach(GroupTarget.Group(byKind.name)))
    }

    @Test fun aCountryWithNoServerLeftIsNotLetThrough() {
        val plan = plan(routes(service("youtube") to country("SE")))
        assertEquals(GroupTarget.Block(), plan.groups().rules.single().to)
        // A kind that is gone is the country's own choice again.
        assertEquals(GroupTarget.Group("country:FI"), plan.target(country("FI", TransportKind.Xhttp)))
    }

    @Test fun anExitIsAskedByItsBestLineAndACountryByItsFastestExit() {
        val groups = plan().groups()
        val finland = groups.group("country:FI")!!
        assertEquals(GroupKind.FASTEST, finland.kind)
        assertEquals(2, finland.members.size)
        val helsinki = groups.group(finland.members.first().name)!!
        assertEquals(GroupKind.FIRST_ALIVE, helsinki.kind)
        assertEquals(listOf("FI Helsinki", "FI Helsinki · Hysteria2"), helsinki.members.map { it.name })
        assertTrue(groups.groups.all { it.hidden })
    }

    @Test fun whatNoServiceTakesGoesByThePickedServerAndThenItsCountry() {
        val plan = plan(active = "fi-h")
        val picked = plan.groups().group(plan.restMember(ServiceWay.Picked))!!
        assertEquals(listOf("FI Helsinki · Hysteria2", "FI Helsinki", "country:FI"), picked.members.map { it.name })
        assertEquals("DIRECT", plan.restMember(ServiceWay.Direct))
        assertEquals("country:NL", plan.restMember(country("NL")))
        // Everything stopped is no way for the rest.
        assertEquals("picked", plan.restMember(ServiceWay.Block))
        assertEquals("picked", plan.restMember(country("SE")))
    }

    @Test fun withARoomPickedItsCountryIsTaken() {
        // None of its country here: the fastest of all.
        assertEquals("fastest", plan(active = "room").restMember(ServiceWay.Picked))
        assertEquals("fastest", plan(active = null).restMember(ServiceWay.Picked))
    }

    @Test fun aPickedProxyCarriesWhatIsSentByItAndNothingElse() {
        val plan = plan(active = "socks")
        assertEquals(listOf("DE Proxy"), plan.groups().group("picked")!!.members.map { it.name })
        val others = plan.groups().groups.filter { it.name != "picked" && it.name != "rest" }
        assertTrue(others.none { group -> group.members.any { it.name == "DE Proxy" } })
    }

    @Test fun theNarrowerServiceStandsFirst() {
        val plan = plan(routes(service("google") to country("FI"), service("gemini") to country("NL"), service("telegram") to ServiceWay.Direct))
        val (gemini, google, telegram) = plan.groups().rules
        assertTrue("domain:gemini.google.com" in gemini.names)
        assertEquals(GroupTarget.Group("country:NL"), gemini.to)
        assertTrue("domain:google.com" in google.names)
        // By its addresses too, and no name is looked up to meet them.
        assertTrue("149.154.160.0/20" in telegram.addresses)
        assertFalse(telegram.resolve)
        assertEquals(GroupTarget.Direct(), telegram.to)
    }

    @Test fun aCountrysOwnSitesAndAPersonsSites() {
        val routes = routes(Routed.Region("ru") to country("FI"), Routed.Site("bank.example") to ServiceWay.Direct)
        val rules = plan(routes).groups(mapOf("ru" to XrayGeodata.Lists(listOf("domain:ru"), listOf("192.0.2.0/24")))).rules
        assertEquals(listOf("domain:ru"), rules.single().names)
        assertEquals(listOf("192.0.2.0/24"), rules.single().addresses)
        assertEquals("bank.example" to GroupTarget.Direct(), plan(routes).sites().single().let { it.site to it.to })
    }

    @Test fun whatIsKeptSurvivesABuildThatDoesNotKnowIt() {
        val kept = ServiceRoutes(on = true).with(service("youtube"), country("FI", TransportKind.Hysteria2))
        assertEquals(country("FI", TransportKind.Hysteria2), kept.wayOf(service("youtube")))
        val later = ServiceRoutes(routes = kept.routes.map { it.copy(way = "country:FI:SomethingNew") } + kept.routes.map { it.copy(what = "program:x") }, rest = "somehow")
        assertEquals(listOf<Pair<Routed, ServiceWay>>(service("youtube") to country("FI")), later.known)
        assertEquals(ServiceWay.Picked, later.restWay)
    }

    @Test fun aRoadIsKeptSoThatABuildThatKnowsNoneReadsTheCountry() {
        val ways = mapOf(
            country("FI", road = Road.Via("RU")) to "country:FI::RU", country("FI", TransportKind.Tuic, Road.Straight) to "country:FI:Tuic:straight",
            country("FI", TransportKind.Tuic) to "country:FI:Tuic", country("FI") to "country:FI"
        )
        for ((way, key) in ways) {
            assertEquals(key, way.key)
            assertEquals(way, ServiceWay.of(key))
        }
        assertEquals(country("FI"), ServiceWay.of("country:FI::by-sea"))
    }

    @Test fun aChangedRouteChangesRulesAndNothingElse() {
        val one = plan(routes(service("youtube") to country("FI")))
        val other = plan(routes(service("youtube") to country("NL", TransportKind.Hysteria2), service("claude") to ServiceWay.Fastest, rest = ServiceWay.Direct))
        assertEquals(one.groups().groups, other.groups().groups)
        assertEquals(one.servers.keys, other.servers.keys)
    }

    @Test fun aHugeListStaysWithinWhatTheCoreHolds() {
        val codes = listOf("FI", "NL", "DE", "SE", "PL", "FR", "GB", "ES", "CA", "US", "IT", "CH", "AT", "BE", "DK", "NO", "CZ", "EE", "LV", "LT")
        val many = (0 until 900).map { at ->
            val host = "s${at / 3}.example.com"
            val code = codes[(at / 3) % codes.size]
            when (at % 3) {
                0 -> entry("$at", "$code ${at / 3} ${if (at % 2 == 0) "via RU" else "Direct"} · Relay", trojan(host))
                1 -> entry("$at", "$code ${at / 3} ${if (at % 2 == 0) "via RU" else "Direct"}", reality(host))
                else -> entry("$at", "$code ${at / 3} ${if (at % 2 == 0) "via RU" else "Direct"} · Hysteria2", hysteria(host), LocationKind.Hysteria2)
            }
        }
        val lines = ServiceLines(many, many[500])
        for (limit in listOf(200, 400)) {
            val plan = ServicesPlan(lines, routes(service("youtube") to country("LT", TransportKind.Hysteria2)), limit)
            assertEquals(limit, plan.lines.size)
            assertTrue(plan.groups().groups.size + 1 <= 255, "${plan.groups().groups.size}")
            assertTrue(plan.lines.any { it.storageId == "500" })
            // Every country has a server, and the one in use most of its own.
            assertEquals(codes.toSet(), plan.lines.mapTo(mutableSetOf()) { it.country!! })
            val kind = plan.groups().group("country:LT:Hysteria2")!!
            assertTrue(kind.members.size > 2)
        }
    }

    @Test fun theWriterTakesEveryServerAndRuleOfAPlan() {
        val plan = plan(routes(service("youtube") to country("FI"), service("claude") to country("SE"), rest = ServiceWay.Direct), active = "socks")
        val session = CoreConfig.groups(
            GroupsInput(plan.groups(), plan.servers, listOf("192.0.2.53"), ProgramSupport.NONE, 400, plan.choices(), sites = plan.sites()),
            SocksLogin("tunnel", "made-up")
        )
        assertEquals(emptyMap(), session.leftOut)
        assertEquals(plan.lines.size, session.servers)
    }
}
