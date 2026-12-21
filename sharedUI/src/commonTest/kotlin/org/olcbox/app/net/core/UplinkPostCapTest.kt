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
 * No XHTTP config carries `scMaxEachPostBytes`: the transport sizes its own
 * upload pipe (from the process's byte budget where memory is limited), so the
 * size of an upload POST is its own on every platform.
 */
class UplinkPostCapTest {
    private val id = "44444444-4444-4444-4444-444444444444"
    private val xhttp = "vless://$id@127.0.0.1:443?security=tls&encryption=none&sni=vless.example.com&fp=chrome&type=xhttp&path=%2Fx"

    private fun spec(link: String): OutboundSpec = requireNotNull(LinkParser.parse(link)) { link }

    private fun xhttpSettings(config: String): JsonObject =
        Json.parseToJsonElement(config).jsonObject.getValue("outbounds").jsonArray.first().jsonObject
            .getValue("streamSettings").jsonObject.getValue("xhttpSettings").jsonObject

    @Test fun theCoreConfigWritesNoCapAndKeepsTheWindow() {
        val settings = xhttpSettings(CoreConfig.build(spec(xhttp), CoreFixtures.login))
        assertNull(settings["scMaxEachPostBytes"])
        assertEquals(CoreStream.XHTTP_H2_STREAM_RECEIVE_WINDOW, settings.getValue("h2StreamReceiveWindow").jsonPrimitive.int)
    }

    @Test fun theInboundPlansConfigWritesNone() {
        val plan = CoreInbound.Plan(CoreInbound.Tunnel(1081, CoreFixtures.login))
        assertNull(xhttpSettings(CoreInbound.build(spec(xhttp), plan))["scMaxEachPostBytes"])
    }

    @Test fun theIphonesConfigWritesNone() {
        val config = XrayConfig.buildIosCore(IosCoreFixtures.spec(IosCoreLine.XhttpReality), CoreFixtures.login)
        assertNull(xhttpSettings(config)["scMaxEachPostBytes"])
    }
}
