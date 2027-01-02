package org.olcbox.app.ui.features.home

import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.data.model.ServicesChoice
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.core.GroupState
import org.olcbox.app.net.core.MemberState
import org.olcbox.app.net.services.ServiceLines
import org.olcbox.app.ui.features.home.services.ServicesView
import org.olcbox.app.ui.features.home.services.WayNow
import org.olcbox.app.ui.features.home.services.WayState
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
        assertEquals(true, view.countries(null).first { it.code == "DE" }.silent)
    }

    @Test fun theCountriesSayTheirBestServerOfTheKindAskedFor() {
        val view = ServicesView(choice, lines, live)
        val all = view.countries(null).associateBy { it.code }
        assertEquals(41, all.getValue("FI").delayMs)
        assertEquals(TransportKind.Hysteria2, all.getValue("FI").kind)
        // Nobody has asked it: that is no silence.
        assertEquals(false, all.getValue("NL").silent)
        assertNull(all.getValue("NL").delayMs)
        val trojans = view.countries(TransportKind.Trojan).associateBy { it.code }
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
        val all = view.countries(null).associateBy { it.code }
        assertEquals(true, all.getValue("DE").silent)
        assertEquals(64, all.getValue("FI").delayMs)
        assertEquals(setOf("fi2", "de", "nl"), view.toMeasure().toSet())
    }
}
