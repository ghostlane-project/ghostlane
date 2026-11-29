package org.olcbox.app.net.core.lines

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.olcbox.app.net.IosCoreFixtures
import org.olcbox.app.net.IosCoreLine
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.core.CoreConfig
import org.olcbox.app.net.core.CoreFixtures
import org.olcbox.app.net.core.CoreRefusal
import org.olcbox.app.net.core.CoreSupport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A link that waives certificate checks on ordinary TLS (VLESS over every
 * transport, WebTunnel, Trojan, VMess) is carried, written with
 * `allowInsecure` and told to the log by [CoreSupport.waiverNote]; a link
 * that does not say so is written without the key and says nothing. A
 * Reality line never carries it. (Hysteria2's own rule:
 * [Hysteria2WaivedTest].)
 */
class WaivedChecksTest {
    private val tls = "vless://44444444-4444-4444-4444-444444444444@127.0.0.1:443?security=tls&encryption=none&sni=v.example.com&fp=chrome"
    private val reality = IosCoreFixtures.links.getValue(IosCoreLine.RealityVision)
    private val trojan = "trojan://pw@127.0.0.1:443?security=tls&sni=t.example.com"

    private fun spec(link: String): OutboundSpec = requireNotNull(LinkParser.parse(link)) { link }

    private fun tlsSettings(spec: OutboundSpec): JsonObject {
        val config = Json.parseToJsonElement(CoreConfig.build(spec, CoreFixtures.login)).jsonObject
        val out = config.getValue("outbounds").jsonArray.first().jsonObject
        return out.getValue("streamSettings").jsonObject.getValue("tlsSettings").jsonObject
    }

    /** Every transport an ordinary-TLS VLESS link has, WebTunnel's two among them. */
    private val transports = listOf(
        "&type=tcp", "&type=ws&path=%2Fv&host=v.example.com", "&type=httpupgrade&path=%2Fu",
        "&type=grpc&serviceName=g", "&type=xhttp&path=%2Fx", "&type=http&path=%2Fh&host=v.example.com",
    )

    @Test fun aVlessLinkOnOrdinaryTlsThatWaivesTheChecksIsCarriedAndTold() {
        for (transport in transports) for (flag in listOf("allowInsecure=1", "allowInsecure=true", "insecure=1", "insecure=true")) {
            val link = "$tls&$flag$transport#t"
            assertNull(CoreRefusal.of(spec(link)), link)
            assertEquals(JsonPrimitive(true), tlsSettings(spec(link))["allowInsecure"], link)
            assertEquals(CoreSupport.WAIVER_NOTE, CoreSupport.waiverNote(spec(link)), link)
        }
    }

    @Test fun aLinkThatWaivesNothingIsWrittenWithoutTheKeyAndSaysNothing() {
        for (transport in transports) for (flag in listOf("", "&allowInsecure=0", "&allowInsecure=false", "&insecure=0")) {
            val link = "$tls$flag$transport#t"
            assertNull(CoreRefusal.of(spec(link)), link)
            assertNull(tlsSettings(spec(link))["allowInsecure"], link)
            assertNull(CoreSupport.waiverNote(spec(link)), link)
        }
    }

    @Test fun webTunnelCarriesTheWaiverLikeEveryOtherTlsLine() {
        for (line in listOf(IosCoreLine.WebTunnelWs, IosCoreLine.WebTunnelHttpUpgrade)) {
            val own = IosCoreFixtures.links.getValue(line)
            assertNull(tlsSettings(spec(own))["allowInsecure"], "$line as shipped")
            assertNull(CoreSupport.waiverNote(spec(own)), "$line as shipped")
            val waived = spec(own.substringBefore('#') + "&allowInsecure=1#w")
            assertNull(CoreRefusal.of(waived), "$line")
            assertEquals(JsonPrimitive(true), tlsSettings(waived)["allowInsecure"], "$line")
            assertEquals(CoreSupport.WAIVER_NOTE, CoreSupport.waiverNote(waived), "$line")
            // The server name and the hello offered are what they were.
            assertEquals(tlsSettings(spec(own)).filterKeys { it != "allowInsecure" }, tlsSettings(waived).filterKeys { it != "allowInsecure" }, "$line")
        }
    }

    @Test fun trojanAndVmessCarryTheWaiverToo() {
        val waivedTrojan = spec("$trojan&allowInsecure=1#t")
        assertNull(CoreRefusal.of(waivedTrojan))
        assertEquals(JsonPrimitive(true), tlsSettings(waivedTrojan)["allowInsecure"])
        assertEquals(CoreSupport.WAIVER_NOTE, CoreSupport.waiverNote(waivedTrojan))
        assertNull(CoreSupport.waiverNote(spec("$trojan#t")))

        val verified = CoreFixtures.case("vmess-ws-tls").spec() as OutboundSpec.Vmess
        val waived = verified.copy(tls = assertNotNull(verified.tls).copy(insecure = true))
        assertNull(CoreRefusal.of(waived))
        assertEquals(JsonPrimitive(true), tlsSettings(waived)["allowInsecure"])
        assertEquals(CoreSupport.WAIVER_NOTE, CoreSupport.waiverNote(waived))
        assertNull(CoreSupport.waiverNote(verified))
        // A VMess line with no TLS has nothing to waive, whatever the spec says.
        val plain = CoreFixtures.case("vmess-ws").spec() as OutboundSpec.Vmess
        assertNull(CoreSupport.waiverNote(plain.copy(tls = null)))
    }

    @Test fun aRealityLineNeverCarriesItAndTheNoteIsNeverForIt() {
        val said = spec(reality.substringBefore('#') + "&allowInsecure=1#r")
        assertNull(CoreSupport.waiverNote(said))
        assertTrue("allowInsecure" !in CoreConfig.build(said, CoreFixtures.login))
        // A spec made by hand with the flag set is refused, as it was.
        val byHand = (spec(reality) as OutboundSpec.Vless).copy(insecure = true)
        assertEquals(CoreRefusal.WAIVED_CHECKS, CoreRefusal.of(byHand))
        assertNull(CoreSupport.waiverNote(byHand))
    }

    @Test fun noTlsMeansNothingToWaiveAndHysteria2IsTheCoresToSay() {
        val none = spec("vless://55555555-5555-5555-5555-555555555555@127.0.0.1:80?security=none&encryption=none&allowInsecure=1#n")
        assertNull(CoreSupport.waiverNote(none))
        val hysteria = spec("hysteria2://PASSWORD123@127.0.0.1:443?sni=www.microsoft.com&insecure=1#h")
        assertNull(CoreSupport.waiverNote(hysteria))
    }

    @Test fun theNoteNamesNoAddressAndNoSecret() {
        val note = CoreSupport.WAIVER_NOTE
        assertTrue(note.contains("allowInsecure"))
        assertTrue(Regex("""\d+\.\d+\.\d+\.\d+""").find(note) == null)
        assertTrue(!note.contains("://"))
    }
}
