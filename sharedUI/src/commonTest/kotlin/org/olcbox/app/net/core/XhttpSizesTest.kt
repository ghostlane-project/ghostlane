package org.olcbox.app.net.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.olcbox.app.net.IosCoreFixtures
import org.olcbox.app.net.IosCoreLine
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.XrayConfig
import kotlin.test.Test
import kotlin.test.assertNull

/**
 * An XHTTP config carries no size of ours on any platform. Without
 * `scMaxEachPostBytes` the transport sizes its own upload pipe (from the
 * process's byte budget where memory is limited). Without
 * `h2StreamReceiveWindow` it opens the window its host can hold: a written one
 * is the most a download moves in one round trip, and 512 KiB held a download
 * to 35 Mbit/s at 113 ms. On a phone the core grows the window of a download
 * whose reader keeps up and takes it back from one whose reader stops.
 */
class XhttpSizesTest {
    private val id = "44444444-4444-4444-4444-444444444444"
    private val xhttp = "vless://$id@127.0.0.1:443?security=tls&encryption=none&sni=vless.example.com&fp=chrome&type=xhttp&path=%2Fx"

    private fun spec(link: String): OutboundSpec = requireNotNull(LinkParser.parse(link)) { link }

    private fun xhttpSettings(config: String): JsonObject =
        Json.parseToJsonElement(config).jsonObject.getValue("outbounds").jsonArray.first().jsonObject
            .getValue("streamSettings").jsonObject.getValue("xhttpSettings").jsonObject

    private fun assertNoSizes(config: String) {
        val settings = xhttpSettings(config)
        assertNull(settings["scMaxEachPostBytes"])
        assertNull(settings["h2StreamReceiveWindow"])
    }

    @Test fun theCoreConfigWritesNone() {
        assertNoSizes(CoreConfig.build(spec(xhttp), CoreFixtures.login))
    }

    @Test fun theInboundPlansConfigWritesNone() {
        val plan = CoreInbound.Plan(CoreInbound.Tunnel(1081, CoreFixtures.login))
        assertNoSizes(CoreInbound.build(spec(xhttp), plan))
    }

    @Test fun theIphonesConfigWritesNone() {
        assertNoSizes(XrayConfig.buildIosCore(IosCoreFixtures.spec(IosCoreLine.XhttpReality), CoreFixtures.login))
    }
}
