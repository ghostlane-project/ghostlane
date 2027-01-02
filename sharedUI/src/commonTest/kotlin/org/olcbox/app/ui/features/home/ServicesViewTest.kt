package org.olcbox.app.ui.features.home

import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.Road
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.data.model.ServicesChoice
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.core.GroupState
import org.olcbox.app.net.core.MemberState
import org.olcbox.app.net.services.LineFilter
import org.olcbox.app.net.services.ServiceLines
import org.olcbox.app.ui.features.home.services.ServiceRow
import org.olcbox.app.ui.features.home.services.ServicesView
import org.olcbox.app.ui.features.home.services.WayNow
import org.olcbox.app.ui.features.home.services.WayState
import org.olcbox.app.ui.features.home.services.calledService
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ServicesViewTest {
    private val youtube = Routed.Service("youtube")
    private val claude = Routed.Service("claude")

    private fun trojan(id: String, name: String) = entry(id, name, "trojan://made-up@$id.example.com:443#x")
    private fun hysteria(id: String, name: String) = entry(id, name, "hysteria2://made-up@$id.example.com:443?sni=a.example.com#x")
    private fun entry(id: String, name: String, link: String) = LocationEntry.from(
        storageId = id,
        location = LocationConfig(name = name, id = "x", kind = if (link.startsWith("hysteria2")) LocationKind.Hysteria2 else LocationKind.Trojan, key = "k".repeat(64), rawLink = link),
        subscriptionUrl = "https://lists.example.org/abc"
    )

    private val entries = listOf(trojan("fi1", "FI Helsinki"), hysteria("fi2", "FI Espoo"), hysteria("de", "DE Berlin"), trojan("nl", "NL Amsterdam"))
    private val lines = ServiceLines(entries, entries.last())
    private val choice = ServicesChoice(
        ServiceRoutes(on = true).with(youtube, ServiceWay.Country("FI", TransportKind.Hysteria2)).with(claude, ServiceWay.Country("SE")),
        RoutingMode.BypassRussia
    )

    private fun group(name: String, server: String, vararg members: MemberState) =
        GroupState(name, GroupKind.FASTEST, true, null, members.first().name, server, members.toList())

    private val live = listOf(
        group("exit:0", "FI Helsinki", MemberState("FI Helsinki", 90, false)),
        group("country:FI", "FI Helsinki", MemberState("exit:0", 90, false), MemberState("FI Espoo", 41, false)),
        group("country:FI:Hysteria2", "FI Espoo", MemberState("FI Espoo", 41, false), MemberState("country:FI", 90, false)),
        group("country:DE", "DE Berlin", MemberState("DE Berlin", null, true)),
        group("country:NL", "NL Amsterdam", MemberState("NL Amsterdam", null, false)),
        group("picked", "NL Amsterdam", MemberState("NL Amsterdam", null, false)),
    )

    @Test fun aRowSaysTheServerItStandsOnAndACountryThatIsGoneSaysSo() {
        val view = ServicesView(choice, lines, live)
        assertEquals(WayNow("FI", "FI Espoo", TransportKind.Hysteria2, 41), view.rows[0].now)
        assertEquals(WayNow("SE", state = WayState.GONE), view.rows[1].now)
        // The mode of the settings is a row too.
        assertEquals(Routed.Region("ru") to ServiceWay.Direct, view.rows[2].let { it.what to it.way })
        assertEquals("NL Amsterdam", view.rest.now.server)
        assertEquals(2, view.serversAtWork)
    }

    @Test fun aCountryWhoseServersAreSilentWaitsAndSaysIt() {
        val view = ServicesView(ServicesChoice(ServiceRoutes(on = true).with(youtube, ServiceWay.Country("DE")), RoutingMode.Global), lines, live)
        assertEquals(WayState.SILENT, view.rows.single().now.state)
        assertEquals(1, view.serversAtWork)
        assertEquals(true, view.countries().first { it.code == "DE" }.silent)
    }

    /** Nobody answers a phone that has no network, and that is no silence of the servers. */
    @Test fun withNoNetworkEveryServiceSaysThatAndNoServerIsBlamed() {
        val of = ServicesChoice(ServiceRoutes(on = true).with(youtube, ServiceWay.Country("DE")).with(claude, ServiceWay.Direct), RoutingMode.Global)
        val view = ServicesView(of, lines, live, hasNetwork = false)
        assertEquals(listOf(WayState.NO_NETWORK, WayState.GOES), view.rows.map { it.now.state })
        assertEquals(WayState.NO_NETWORK, view.rest.now.state)
        assertEquals(0, view.serversAtWork)
    }

    @Test fun theCountriesSayTheirBestServerOfTheKindAskedFor() {
        val view = ServicesView(choice, lines, live)
        val all = view.countries().associateBy { it.code }
        assertEquals(41, all.getValue("FI").delayMs)
        assertEquals(TransportKind.Hysteria2, all.getValue("FI").kind)
        // Nobody has asked it: that is no silence.
        assertEquals(false, all.getValue("NL").silent)
        assertNull(all.getValue("NL").delayMs)
        val trojans = view.countries(LineFilter(TransportKind.Trojan)).associateBy { it.code }
        assertEquals(90, trojans.getValue("FI").delayMs)
        // It has no such line, and says what it has.
        assertEquals(false, trojans.getValue("DE").offered)
        assertEquals(true, trojans.getValue("DE").silent)
        assertEquals(listOf(TransportKind.Hysteria2, TransportKind.Trojan), view.kinds.sortedBy { it.name })
    }

    @Test fun withNoSessionTheListsOwnMeasurementIsShown() {
        val view = ServicesView(choice, lines, null, mapOf("fi1" to 120, "fi2" to 64, "de" to null))
        assertEquals(WayNow("FI", kind = TransportKind.Hysteria2, delayMs = 64), view.rows[0].now)
        assertEquals(0, view.serversAtWork)
        val all = view.countries().associateBy { it.code }
        assertEquals(true, all.getValue("DE").silent)
        assertEquals(64, all.getValue("FI").delayMs)
        assertEquals(setOf("fi2", "de", "nl"), view.toMeasure().toSet())
        // By a kind only those that have it are asked, and by it.
        assertEquals(setOf("fi1", "nl"), view.toMeasure(LineFilter(TransportKind.Trojan)).toSet())
    }

    @Test fun aMeasureAsksTheLinesOfTheKindThatIsChosen() {
        val view = ServicesView(choice, lines, live)
        assertEquals(listOf("fastest"), view.groupsToMeasure())
        assertEquals(listOf("country:FI:Hysteria2"), view.groupsToMeasure(LineFilter(TransportKind.Hysteria2)))
    }

    @Test fun whereTheListsHaveTwoRoadsARowSaysByWhichItGoes() {
        val russia = Road.Via("RU")
        val servers = listOf(trojan("fi1", "FI Direct"), trojan("fi2", "FI via RU"), hysteria("fi3", "FI via RU · Hysteria2"), hysteria("de", "DE Direct"))
        val two = ServiceLines(servers, null)
        val way = ServiceWay.Country("FI", road = russia)
        val through = listOf(
            group("country:FI", "FI Direct", MemberState("FI Direct", 40, false), MemberState("FI via RU", 70, false)),
            group("country:FI::RU", "FI via RU", MemberState("FI via RU", 70, false), MemberState("country:FI", 40, false)),
            group("country:FI:Hysteria2", "FI via RU · Hysteria2", MemberState("FI via RU · Hysteria2", 66, false)),
            group("country:DE", "DE Direct", MemberState("DE Direct", 55, false)),
        )
        val view = ServicesView(ServicesChoice(ServiceRoutes(on = true).with(youtube, way), RoutingMode.Global), two, through)
        assertEquals(WayNow("FI", "FI via RU", TransportKind.Trojan, 70, road = russia), view.rows.single().now)
        assertEquals(listOf(Road.Straight, russia), view.roads)
        val all = view.countries(LineFilter(road = russia)).associateBy { it.code }
        assertEquals(66, all.getValue("FI").delayMs)
        // Nothing leads there through Russia: it says what it has, and is chosen with that.
        assertEquals(false to Road.Straight, all.getValue("DE").let { it.offered to it.road })
        assertEquals(LineFilter(), view.has("DE", LineFilter(road = russia)))
        assertEquals(LineFilter(road = russia), view.has("FI", LineFilter(TransportKind.Tuic, russia)))
        assertEquals(listOf("country:FI::RU"), view.groupsToMeasure(LineFilter(road = russia)))
        // With one road there is nothing to choose and nothing to say.
        val one = ServicesView(ServicesChoice(ServiceRoutes(on = true).with(youtube, way), RoutingMode.Global), ServiceLines(servers.drop(1).take(2), null), null)
        assertEquals(emptyList(), one.roads)
        assertNull(one.rows.single().now.road)
    }

    /** Everything else is never stopped, so its row does not say that it is: it says by whom it goes, and that its country is gone. */
    @Test fun everythingElseWhoseCountryIsGoneGoesByThePickedServerAndSaysSo() {
        val rest = ServicesView(ServicesChoice(ServiceRoutes(on = true).withRest(ServiceWay.Country("SE")), RoutingMode.Global), lines, live).rest
        assertEquals("SE", rest.gone)
        assertEquals(ServiceWay.Picked, rest.way)
        assertEquals(WayNow("NL", "NL Amsterdam", TransportKind.Trojan), rest.now)
        assertNull(ServicesView(choice, lines, live).rest.gone)
    }

    /** A room carries no service: what is said of it is the server that stands in for it. */
    @Test fun withARoomPickedTheRestSaysWhoCarriesIt() {
        fun rest(room: String, groups: List<GroupState>?): ServiceRow {
            val picked = LocationEntry.from("room", LocationConfig(name = room, id = "x", kind = LocationKind.Olcrtc, key = "k".repeat(64)))
            return ServicesView(ServicesChoice(ServiceRoutes(on = true), RoutingMode.Global), ServiceLines(entries + picked, picked), groups).rest
        }
        val fastest = group("fastest", "FI Espoo", MemberState("FI Espoo", 41, false))
        assertEquals("FI Helsinki", rest("FI Room", live).now.server)
        // No server of its country: the fastest of all, and no word of the country of the room.
        assertEquals(ServiceWay.Fastest to "FI Espoo", rest("JP Room", live + fastest).let { it.way to it.now.server })
        assertNull(rest("JP Room", null).now.country)
        assertEquals("FI", rest("FI Room", null).now.country)
    }

    @Test fun aServiceIsFoundByItsNameBeforeThoseThatHaveItInTheirs() {
        for ((typed, id) in listOf("Google" to "google", "X" to "x", "MAX" to "max", "ok" to "ok", "youtube" to "youtube", "netfl" to "netflix")) {
            assertEquals(id, calledService(typed)?.id, typed)
        }
        assertNull(calledService("no such thing at all"))
    }
}
