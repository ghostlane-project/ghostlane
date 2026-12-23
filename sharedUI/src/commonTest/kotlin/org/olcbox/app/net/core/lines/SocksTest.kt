package org.olcbox.app.net.core.lines

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.core.CoreConfig
import org.olcbox.app.net.core.CoreFixtures
import org.olcbox.app.net.core.CoreLines
import org.olcbox.app.net.core.CoreRefusal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SocksTest {
    private fun socks(login: SocksLogin?, host: String = "192.0.2.1", port: Int = 1080) = OutboundSpec.Socks(login, host, port, "t")

    private fun settings(spec: OutboundSpec): String =
        Json.parseToJsonElement(CoreConfig.build(spec, CoreFixtures.login)).jsonObject
            .getValue("outbounds").jsonArray.first().jsonObject.let {
                assertEquals(setOf("tag", "protocol", "settings"), it.keys, "no stream settings: raw TCP and no TLS")
                it.getValue("settings").toString()
            }

    @Test fun theLoginIsWrittenOnlyWhenThereIsOne() {
        assertEquals("""{"address":"192.0.2.1","port":1080}""", settings(socks(null)))
        assertEquals("""{"address":"192.0.2.1","port":1080,"user":"u","pass":"p"}""", settings(socks(SocksLogin("u", "p"))))
    }

    @Test fun aLoginTheProtocolCannotSayAndAPortThatIsNoneAreRefused() {
        assertNull(CoreRefusal.of(socks(null)))
        assertNull(CoreRefusal.of(socks(SocksLogin("я".repeat(127), "p".repeat(255)))))
        assertEquals(Socks.LONG_LOGIN, CoreRefusal.of(socks(SocksLogin("я".repeat(128), "p"))), "bytes, not characters")
        assertEquals(Socks.LONG_LOGIN, CoreRefusal.of(socks(SocksLogin("u", "p".repeat(256)))))
        assertEquals(Socks.LONG_LOGIN, CoreRefusal.of(socks(SocksLogin("u", ""))))
        for (port in listOf(0, -1, 65536)) assertEquals(Socks.PORT, CoreRefusal.of(socks(null, port = port)), "$port")
    }

    @Test fun aNamedServerIsPinnedToItsAddress() {
        val named = LinkParser.parse("socks5://u:p@so.example.com:1080#t")!!
        assertEquals(socks(SocksLogin("u", "p"), "192.0.2.10"), CoreLines.pinHost(named, "192.0.2.10"))
    }
}
