package org.olcbox.app.net.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.net.IosCoreFixtures
import org.olcbox.app.net.IosCoreLine
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.XrayConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The cap on each XHTTP upload POST (`scMaxEachPostBytes`): written by default,
 * for the platforms that limit the tunnel's memory (iOS, Android), and left
 * out where the caller says so (a desktop), so that the transport's own
 * default applies.
 */
class UplinkPostCapTest {
    private val id = "44444444-4444-4444-4444-444444444444"
    private val xhttp = "vless://$id@127.0.0.1:443?security=tls&encryption=none&sni=vless.example.com&fp=chrome&type=xhttp&path=%2Fx"
    private val tcp = "vless://$id@127.0.0.1:443?security=tls&encryption=none&sni=vless.example.com&fp=chrome&type=tcp"

    private fun spec(link: String): OutboundSpec = requireNotNull(LinkParser.parse(link)) { link }

    private fun xhttpSettings(config: String): JsonObject =
        Json.parseToJsonElement(config).jsonObject.getValue("outbounds").jsonArray.first().jsonObject
            .getValue("streamSettings").jsonObject.getValue("xhttpSettings").jsonObject

    @Test fun aCallerThatSaysNothingKeepsTheCap() {
        val settings = xhttpSettings(CoreConfig.build(spec(xhttp), CoreFixtures.login))
        assertEquals(200_000, settings.getValue("scMaxEachPostBytes").jsonPrimitive.int)
        assertEquals(XrayConfig.XHTTP_MAX_EACH_POST_BYTES, 200_000)
    }

    @Test fun aDesktopWritesNoCapAndKeepsTheRest() {
        val capped = xhttpSettings(CoreConfig.build(spec(xhttp), CoreFixtures.login))
        val desktop = xhttpSettings(CoreConfig.build(spec(xhttp), CoreFixtures.login, uplinkPostCap = null))
        assertNull(desktop["scMaxEachPostBytes"])
        assertEquals(CoreStream.XHTTP_H2_STREAM_RECEIVE_WINDOW, desktop.getValue("h2StreamReceiveWindow").jsonPrimitive.int)
        assertEquals(JsonObject(capped - "scMaxEachPostBytes"), desktop, "only the cap is left out")
    }

    @Test fun theWholeConfigDiffersByThatKeyAlone() {
        val capped = CoreConfig.build(spec(xhttp), CoreFixtures.login)
        val desktop = CoreConfig.build(spec(xhttp), CoreFixtures.login, uplinkPostCap = null)
        assertEquals(capped.replace("\"scMaxEachPostBytes\":200000,", ""), desktop)
    }

    @Test fun anotherCapIsWrittenInTheKeysPlace() {
        val capped = CoreConfig.build(spec(xhttp), CoreFixtures.login)
        val other = CoreConfig.build(spec(xhttp), CoreFixtures.login, uplinkPostCap = 500_000)
        assertEquals(capped.replace("\"scMaxEachPostBytes\":200000", "\"scMaxEachPostBytes\":500000"), other)
    }

    @Test fun aLineWithNoXhttpIsTheSameWithOrWithoutTheCap() {
        assertEquals(
            CoreConfig.build(spec(tcp), CoreFixtures.login),
            CoreConfig.build(spec(tcp), CoreFixtures.login, uplinkPostCap = null),
        )
    }

    @Test fun theInboundPlansConfigFollowsTheSameRule() {
        val plan = CoreInbound.Plan(CoreInbound.Tunnel(1081, CoreFixtures.login))
        val spec = spec(xhttp)
        assertEquals(200_000, xhttpSettings(CoreInbound.build(spec, plan)).getValue("scMaxEachPostBytes").jsonPrimitive.int)
        assertNull(xhttpSettings(CoreInbound.build(spec, plan, uplinkPostCap = null))["scMaxEachPostBytes"])
    }

    @Test fun theIphoneKeepsTheCap() {
        val config = XrayConfig.buildIosCore(IosCoreFixtures.spec(IosCoreLine.XhttpReality), CoreFixtures.login)
        assertEquals(200_000, xhttpSettings(config).getValue("scMaxEachPostBytes").jsonPrimitive.int)
    }
}
