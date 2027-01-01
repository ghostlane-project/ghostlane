package org.olcbox.app.net

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UdpBlockedFailoverTest {

    private fun entry(id: String, name: String, link: String, subscription: String? = "https://example.test/sub") =
        LocationEntry(storageId = id, name = name, subscriptionUrl = subscription, rawLink = link, kind = LocationKind.Vless)

    private fun hysteria2(id: String, name: String, subscription: String? = "https://example.test/sub") =
        LocationEntry(
            storageId = id,
            name = name,
            subscriptionUrl = subscription,
            rawLink = "hy2://pass@exit.example.test:443?sni=exit.example.test#$name",
            kind = LocationKind.Hysteria2
        )

    private val reality =
        "vless://11111111-2222-3333-4444-555555555555@exit.example.test:443" +
            "?type=tcp&security=reality&pbk=abc&sid=01&sni=www.microsoft.com&fp=chrome"

    private val xhttp =
        "vless://11111111-2222-3333-4444-555555555555@exit.example.test:443" +
            "?type=xhttp&security=reality&pbk=abc&sid=01&sni=www.microsoft.com&path=/x"

    @Test
    fun theSameExitOverTcpIsPreferredInTheAppsOwnOrder() {
        val failed = hysteria2("hy2", "Amsterdam · Hysteria2")
        val all = listOf(
            failed,
            entry("xhttp", "Amsterdam · XHTTP", xhttp),
            entry("reality", "Amsterdam", reality)
        )

        assertEquals("reality", UdpBlockedFailover.tcpAlternative(failed, all)?.storageId)
    }

    @Test
    fun xhttpIsTakenWhenItIsTheOnlyTcpSibling() {
        val failed = hysteria2("hy2", "Amsterdam · Hysteria2")
        val all = listOf(failed, entry("xhttp", "Amsterdam · XHTTP", xhttp))

        assertEquals("xhttp", UdpBlockedFailover.tcpAlternative(failed, all)?.storageId)
    }

    @Test
    fun aWebTunnelLineRidesTcpToo() {
        val failed = hysteria2("hy2", "Amsterdam · Hysteria2")
        val webTunnel = "vless://11111111-2222-3333-4444-555555555555@exit.example.test:443" +
            "?type=httpupgrade&security=tls&sni=a.example.test&host=a.example.test&path=/u"
        val all = listOf(failed, entry("webtunnel", "Amsterdam · WebTunnel", webTunnel))

        assertEquals("webtunnel", UdpBlockedFailover.tcpAlternative(failed, all)?.storageId)
    }

    @Test
    fun anotherExitIsNotAnAlternative() {
        val failed = hysteria2("hy2", "Amsterdam · Hysteria2")
        val all = listOf(failed, entry("other", "Frankfurt", reality))

        assertNull(UdpBlockedFailover.tcpAlternative(failed, all))
    }

    @Test
    fun anotherSubscriptionIsNotAnAlternative() {
        val failed = hysteria2("hy2", "Amsterdam · Hysteria2")
        val all = listOf(
            failed,
            entry("elsewhere", "Amsterdam", reality, subscription = "https://other.test/sub")
        )

        assertNull(UdpBlockedFailover.tcpAlternative(failed, all))
    }

    // A list whose names carry the transport in the middle, not at the end.

    private fun at(host: String) = xhttp.replace("exit.example.test", host)

    @Test
    fun theSameServerOverTcpIsFoundWhateverTheListCallsIt() {
        val failed = hysteria2("hy2", "Riga · Hy2 → 🇩🇪")
        val all = listOf(
            entry("elsewhere", "Vilnius · XHTTP → 🇩🇪", at("other.example.test")),
            failed,
            entry("finland", "Riga · XHTTP → 🇫🇮", xhttp),
            entry("same", "Riga · XHTTP → 🇩🇪", xhttp)
        )

        assertEquals("same", UdpBlockedFailover.tcpAlternative(failed, all)?.storageId)
    }

    @Test
    fun withNoTcpOnTheSameServerAnotherOneOfTheCountryIsTaken() {
        val failed = hysteria2("hy2", "Riga · Hy2 → 🇩🇪")
        val all = listOf(
            failed,
            entry("finland", "Riga · XHTTP → 🇫🇮", xhttp),
            entry("elsewhere", "Vilnius · XHTTP → 🇩🇪", at("other.example.test"))
        )

        assertEquals("elsewhere", UdpBlockedFailover.tcpAlternative(failed, all)?.storageId)
    }

    @Test
    fun theCountryIsNeverLeft() {
        val failed = hysteria2("hy2", "Riga · Hy2 → 🇩🇪")
        val all = listOf(failed, entry("finland", "Riga · XHTTP → 🇫🇮", xhttp), hysteria2("again", "Vilnius · Hy2 → 🇩🇪"))

        assertNull(UdpBlockedFailover.tcpAlternative(failed, all))
    }

    @Test
    fun aLoneHysteria2LocationHasNowhereToGo() {
        val failed = hysteria2("hy2", "Amsterdam · Hysteria2")

        assertNull(UdpBlockedFailover.tcpAlternative(failed, listOf(failed)))
    }

    @Test fun aSessionByAListsRulesIsNotAsked() {
        val location = LocationConfig(
            name = "h", id = "x", kind = LocationKind.Hysteria2, key = "k".repeat(64),
            rawLink = "hysteria2://made-up@h.example.com:443#h"
        )
        assertTrue(UdpBlockedFailover.asks(location, byRules = false))
        assertFalse(UdpBlockedFailover.asks(location, byRules = true))
    }
}
