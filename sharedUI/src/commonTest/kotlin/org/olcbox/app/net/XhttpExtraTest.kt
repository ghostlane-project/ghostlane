package org.olcbox.app.net

import io.ktor.http.encodeURLParameter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** `extra` against what the core's parser takes; what is read of it is in `vectors/links.json`. */
class XhttpExtraTest {
    private fun extraOf(written: String): String? {
        val link = "vless://u@203.0.113.9:443?security=tls&sni=s.example&type=xhttp&extra=${written.encodeURLParameter()}#x"
        val spec = assertIs<OutboundSpec.Vless>(LinkParser.parse(link))
        assertNull(spec.unsupported, written)
        return assertIs<TransportSpec.Xhttp>(spec.transport).extra
    }

    /** The core refuses a config for one key more than these, and a key it does read must not be lost. */
    @Test fun everySettingTheCoreReadsIsHandedToItAndNoOther() {
        // Said by the link itself, or by nobody any more: Xray has dropped it too.
        val elsewhere = setOf("host", "path", "mode", "extra", "scMaxConcurrentPosts", "h2Params", "h2StreamReceiveWindow")
        val objects = mapOf("headers" to """{"X-A":"1"}""", "xmux" to """{"maxConcurrency":"1"}""")
        for (key in XrayRustSurface.XHTTP - "downloadSettings" + "later") {
            val written = """{"$key":${objects[key] ?: "1"}}"""
            assertEquals(written.takeIf { key in XrayRustSurface.XHTTP - elsewhere }, extraOf(written), key)
        }
    }

    /** So is the second server's TLS: what the core lists, but the two waivers it refuses there. */
    @Test fun theSecondServersTlsHoldsWhatTheCoreReads() {
        for (key in XrayRustSurface.TLS + "show") {
            val held = extraOf("""{"downloadSettings":{"address":"d.example","port":443,"security":"tls","tlsSettings":{"$key":"chrome"}}}""")
            val settings = if (key in XrayRustSurface.TLS - setOf("allowInsecure", "enableSessionResumption")) """"$key":"chrome"""" else ""
            assertEquals(
                """{"downloadSettings":{"address":"d.example","network":"xhttp","port":443,"security":"tls","tlsSettings":{$settings},"xhttpSettings":{}}}""",
                held, key,
            )
        }
    }
}
