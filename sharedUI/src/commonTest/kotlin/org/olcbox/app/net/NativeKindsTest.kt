package org.olcbox.app.net

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the app says of TUIC, AnyTLS, WireGuard, AmneziaWG and MASQUE wherever it asks a line's kind. */
class NativeKindsTest {
    private val uuid = "00010203-0405-0607-0809-0a0b0c0d0e0f"
    private val keys = "wireguard://AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE%3D@exit.example.test:51820" +
        "?publickey=AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI%3D"

    private class Case(
        val link: String,
        val kind: LocationKind,
        val transport: TransportKind,
        val label: String,
        val overUdp: Boolean,
    )

    private val cases = listOf(
        Case("tuic://$uuid:p@exit.example.test:443", LocationKind.Tuic, TransportKind.Tuic, "TUIC", true),
        Case("anytls://p@exit.example.test:443", LocationKind.AnyTls, TransportKind.AnyTls, "AnyTLS", false),
        Case(keys, LocationKind.WireGuard, TransportKind.WireGuard, "WireGuard", true),
        Case("$keys&jc=4", LocationKind.WireGuard, TransportKind.AmneziaWG, "AmneziaWG", true),
        Case("masque://exit.example.test:443", LocationKind.Masque, TransportKind.Masque, "MASQUE", true),
        Case("masque://exit.example.test:443?alpn=h2", LocationKind.Masque, TransportKind.Masque, "MASQUE", false),
    )

    private fun location(case: Case, name: String = "Riga") =
        LocationConfig(name = name, kind = case.kind, rawLink = case.link)

    private fun entry(id: String, name: String, link: String, kind: LocationKind) = LocationEntry(
        storageId = id, name = name, subscriptionUrl = "https://example.test/sub", rawLink = link, kind = kind,
    )

    @Test fun eachIsNamedAsItIs() {
        for (case in cases) {
            val location = location(case)
            assertTrue(location.isComplete(), case.link)
            assertEquals(case.transport, location.transportKind(), case.link)
            assertEquals(case.label, case.transport.label(), case.link)
            assertEquals(listOf(case.label), location.protocolLabels(), case.link)
            assertEquals("Riga", TransportGroup.baseName("Riga · ${case.label}"), case.link)
        }
    }

    @Test fun aNetworkWithoutUdpCarriesTheOnesOverTcpAlone() {
        for (case in cases) assertEquals(case.overUdp, UdpBlockedFailover.needsUdp(location(case)), case.link)
        val failed = entry("tuic", "Riga · TUIC", cases[0].link, LocationKind.Tuic)
        for (case in cases) {
            val other = entry("other", "Riga · ${case.label}", case.link, case.kind)
            val expected = if (case.overUdp) null else "other"
            assertEquals(expected, UdpBlockedFailover.tcpAlternative(failed, listOf(failed, other))?.storageId, case.link)
        }
    }

    @Test fun theyStandInTheOrderOfTheAppsPreference() {
        val group = cases.filter { it.overUdp || it.kind == LocationKind.AnyTls }.distinctBy { it.transport }
            .map { entry(it.label, "Riga · ${it.label}", it.link, it.kind) }.reversed()
        assertEquals(
            listOf("TUIC", "AnyTLS", "AmneziaWG", "MASQUE", "WireGuard"),
            TransportSelector.orderCandidates(group).map { it.storageId },
        )
    }

    @Test fun aRouterTakesTheirLinkAlone() {
        for (case in cases) {
            val spec = LinkParser.parse(case.link)!!
            assertNull(RouterExport.singBoxOutbound(spec), case.link)
            assertNull(RouterExport.xrayOutbound(spec), case.link)
            assertFalse(RouterExport.needsRelay(spec), case.link)
        }
    }
}
