package org.olcbox.app.net

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.shownName
import org.olcbox.app.net.core.CoreDns
import org.olcbox.app.ui.components.routerEntries
import org.olcbox.app.ui.features.locations.LocationItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A Hysteria2 line that goes through a relay (`relay=`): a kind of its own,
 * never taken for a plain Hysteria2 line, and nothing that leaves the app
 * without the relay. What the link, the configs and the core's config say is
 * in the vectors.
 */
class RelayLineTest {
    private val sub = "https://example.com/sub/aaa"

    private fun entry(id: String, name: String, kind: LocationKind, link: String) = LocationEntry.from(
        storageId = id,
        location = LocationConfig(name = name, id = id, kind = kind, rawLink = link),
        subscriptionUrl = sub
    )

    private val relayLink = "hysteria2://pw@203.0.113.9:443?sni=s.example&relay=dion:room-abc#DE"
    private val plainLink = "hysteria2://pw@203.0.113.9:443?sni=s.example#DE"

    private val reality = entry(
        "reality", "DE 1", LocationKind.Vless,
        "vless://d67b1637-4fee-4e0d-bc96-000000000000@203.0.113.9:443?security=reality&pbk=abc&sid=01&sni=a.example.com"
    )
    private val relay = entry("relay", "DE 1 · Hysteria2", LocationKind.Hysteria2, relayLink)
    private val plain = entry("plain", "DE 1 · Hysteria2", LocationKind.Hysteria2, plainLink)
    private val other = entry(
        "other", "DE 2", LocationKind.Vless,
        "vless://d67b1637-4fee-4e0d-bc96-000000000000@203.0.113.10:443?security=none"
    )
    private val room = LocationEntry.from(
        storageId = "room",
        location = LocationConfig(name = "DE · olcRTC", id = "room-1", key = "k".repeat(64)),
        subscriptionUrl = sub
    )

    @Test fun aListsNameForARelayLineIsOneExitWithItsOtherLines() {
        val names = listOf("DE Direct", "DE Direct · Hysteria2", "DE Direct · Relay")
        assertEquals(listOf("DE Direct"), names.map { TransportGroup.baseName(it) }.distinct())
    }

    /** The list's name joins the line to its exit; the person is not told that a relayed line is direct. */
    @Test fun aRelayLineIsShownWithoutTheWordDirect() {
        val direct = entry("direct", "DE Direct", LocationKind.Vless, reality.location.rawLink!!)
        val line = entry("line", "DE Direct · Relay", LocationKind.Hysteria2, relayLink)
        assertEquals(listOf("direct", "line"), TransportGroup.siblings(direct, listOf(direct, line)).map { it.storageId })
        assertEquals("DE · Relay", line.shownName())
        assertEquals("DE 2 · Relay", entry("second", "DE 2 Direct · Relay", LocationKind.Hysteria2, relayLink).shownName())
        assertEquals("My server · Relay", entry("own", "My server · Relay", LocationKind.Hysteria2, relayLink).shownName())
        assertEquals("DE Direct · Relay", entry("plain", "DE Direct · Relay", LocationKind.Hysteria2, plainLink).shownName())
        assertEquals("DE Direct", direct.shownName())
    }

    /** The iPhone's extension fills the placeholders in once it knows the network's resolvers. */
    @Test fun aRelayLinesStartOnTheIPhoneNamesWhoIsAskedForItsNames() {
        val start = IosCore.start(relay.location) as IosStart.Core
        assertEquals(
            listOf(CoreDns.DIRECT_DNS_PLACEHOLDER, RoutingDefaults.DIRECT_DNS_SECOND_PLACEHOLDER) + RoutingDefaults.PUBLIC_DNS,
            (start.spec as OutboundSpec.Hysteria2).relay?.resolvers
        )
        // A probe is asked before the tunnel is, and nothing fills a placeholder in for it.
        val probe = IosCore.probeConfig(relay.location, SocksLogin("u", "p"), 1080)
        assertNotNull(probe)
        assertFalse("resolvers" in probe)
    }

    @Test fun aRelayLineIsAKindOfItsOwn() {
        assertEquals(TransportKind.Relay, relay.location.transportKind())
        assertEquals(TransportKind.Hysteria2, plain.location.transportKind())
        assertEquals("Relay", TransportKind.Relay.label())
        assertEquals(listOf("Hysteria2", "Relay"), relay.location.protocolLabels())
    }

    @Test fun aRelayLineIsTriedAfterEveryDirectLine() {
        val shadowsocks = entry(
            "ss", "DE 1", LocationKind.Shadowsocks, "ss://aes-128-gcm:pw@203.0.113.9:8388#DE"
        )
        assertEquals(
            listOf("reality", "plain", "ss", "relay"),
            TransportSelector.orderCandidates(listOf(relay, shadowsocks, plain, reality)).map { it.storageId }
        )
        val plan = SmartConnect.plan(reality, listOf(relay, reality, room))
        assertEquals(listOf("reality", "relay", "room"), plan.map { it.entry.storageId })
    }

    @Test fun aSessionMovesToARelayLineAfterTheDirectOnesAndBeforeARoom() {
        assertEquals(
            listOf("other", "relay", "room"),
            SessionFailover.candidates(reality, listOf(reality, relay, other, room)).map { it.entry.storageId }
        )
    }

    @Test fun aRelayLineIsNoTcpAlternativeToAnUnansweredHysteria2Line() {
        assertNull(UdpBlockedFailover.tcpAlternative(plain, listOf(plain, relay)))
    }

    /** A ping straight to the server would go past the relay, and say nothing of the line. */
    @Test fun aRelayLineIsNotPinged() {
        assertNull(relay.location.pingEndpoint())
        assertEquals("203.0.113.9" to 443, plain.location.pingEndpoint())
    }

    @Test fun noRouterFormAndNoRouterRow() {
        val spec = assertNotNull(LinkParser.parse(relayLink))
        assertNull(RouterExport.singBoxOutbound(spec))
        assertNull(RouterExport.xrayOutbound(spec))
        val rows = listOf(relay, plain).map { LocationItem(it.storageId, it.name, it.location, sub) }
        assertEquals(listOf(plainLink), routerEntries(rows, sub).map { it.link })
    }

    @Test fun theLinkOfAConfigsRelayReadsBack() {
        val links = assertNotNull(
            ServerConfigs.linksOf(
                """{"outbounds":[{"protocol":"hysteria","settings":{"address":"203.0.113.9","port":443,"version":2},
                "streamSettings":{"hysteriaSettings":{"auth":"pw"},"finalmask":{"udp":[
                {"type":"relay","settings":{"service":"dion","room":"https://example.com/event/a&b"}}]}}}]}"""
            )
        )
        val spec = LinkParser.parse(links.single()) as OutboundSpec.Hysteria2
        assertEquals(Relay("dion", "https://example.com/event/a&b"), spec.relay)
    }
}
