package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.net.core.CoreConfig
import org.olcbox.app.net.core.CoreFixtures
import org.olcbox.app.net.core.CoreLines
import org.olcbox.app.net.core.CoreRefusal
import org.olcbox.app.net.core.CoreSupport
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The links of TUIC, AnyTLS, WireGuard with AmneziaWG and MASQUE: each form
 * the contract names, what the core is given for it, what is kept and refused
 * with words, and what a stranger's text cannot do to the reader. The keys are
 * bytes of 1, 2 and 3, and every name and password is made up.
 */
class NativeLinksTest {
    private val uuid = "00010203-0405-0607-0809-0a0b0c0d0e0f"
    private val private = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="
    private val public = "AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI="
    private val preShared = "AwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM="

    private fun spec(link: String): OutboundSpec = assertNotNull(LinkParser.parse(link), link)

    private inline fun <reified T : OutboundSpec> read(link: String): T = assertIs<T>(spec(link), link)

    /** Why the core would refuse the link once its server's name is resolved, as the platforms do before a start. */
    private fun refusal(spec: OutboundSpec): String? =
        CoreRefusal.of(CoreLines.of(spec)?.pinHost(spec, "198.51.100.9") ?: spec)

    /** The outbound a start writes: the server's name is resolved to 198.51.100.9 first. */
    private fun outbound(link: String): JsonObject {
        val spec = spec(link)
        assertNull(refusal(spec), link)
        val json = CoreConfig.build(CoreLines.of(spec)!!.pinHost(spec, "198.51.100.9"), CoreFixtures.login)
        assertEquals(emptyList<String>(), XrayRustSurface.violations(json), link)
        return Json.parseToJsonElement(json).jsonObject.getValue("outbounds").jsonArray.map { it.jsonObject }
            .single { it["tag"]?.jsonPrimitive?.content == "out" }
    }

    /** The outbound of [link] is [expected] beside its tag. */
    private fun assertOutbound(expected: String, link: String) {
        val written = JsonObject(outbound(link).filterKeys { it != "tag" })
        assertEquals(Json.parseToJsonElement(expected), written, link)
    }

    @Test fun aTuicLinkIsTheCoresTuicOutbound() {
        assertOutbound(
            """{"protocol":"tuic","settings":{"address":"198.51.100.9","port":443,"uuid":"$uuid",
                "password":"secret"},
                "streamSettings":{"network":"tuic","security":"tls","tlsSettings":{"serverName":"server.example"}}}""",
            "tuic://$uuid:secret@server.example:443?sni=server.example#home",
        )
        assertEquals("home", spec("tuic://$uuid:secret@server.example:443#home").tag)
        assertEquals("server.example", spec("tuic://$uuid:secret@server.example:443").tag)
    }

    @Test fun everyParameterOfATuicLinkIsReadInEverySpelling() {
        val read = read<OutboundSpec.Tuic>(
            "tuic://$uuid%3Ap%40ss+word@[2001:db8::1]:8443?Congestion-Control=NEW_RENO&udp_relay_mode=quic" +
                "&zero_rtt_handshake=1&allow_insecure=1&alpn=h3,h3-29&peer=s.example&pcs=ab&vcn=v.example#%F0%9F%8C%90",
        )
        assertEquals(uuid, read.uuid)
        assertEquals("p@ss+word", read.password)
        assertEquals("2001:db8::1", read.host)
        assertEquals(8443, read.port)
        assertEquals("newreno", read.congestion)
        assertEquals("quic", read.udpRelayMode)
        assertTrue(read.zeroRtt)
        assertEquals(TlsSpec("s.example", true, null, listOf("h3", "h3-29"), "ab", "v.example"), read.tls)
        for (name in listOf("congestion_controller", "congestion", "congestionControl")) {
            assertEquals("cubic", read<OutboundSpec.Tuic>("tuic://$uuid:p@a.example:1?$name=cubic").congestion, name)
        }
        for (name in listOf("insecure", "allowInsecure", "skip_cert_verify", "skip-cert-verify", "ALLOW-INSECURE")) {
            assertTrue(read<OutboundSpec.Tuic>("tuic://$uuid:p@a.example:1?$name=true").tls.insecure, name)
        }
        assertTrue(read<OutboundSpec.Tuic>("tuic://$uuid:p@a.example:1?reduce-rtt=1").zeroRtt)
        // Options the core has no place for, and words it does not know, change nothing.
        val plain = read<OutboundSpec.Tuic>("tuic://$uuid:p@a.example:1?disable_sni=1&security=tls&congestion=vegas&udp_relay_mode=x&other=1")
        assertNull(plain.congestion)
        assertNull(plain.udpRelayMode)
        assertNull(plain.unsupported)
    }

    @Test fun aUuidWithoutHyphensIsOne() {
        val read = read<OutboundSpec.Tuic>("tuic://000102030405060708090a0b0c0d0e0f:p@a.example:1")
        assertEquals(uuid, read.uuid)
        assertNull(read.unsupported)
    }

    @Test fun aTuicServerTheCoreCannotCarryIsKeptAndSaysWhy() {
        val cases = mapOf(
            "tuic://a-token@a.example:443#v4" to ProxyLinks.TUIC_VERSION_4,
            "tuic://$uuid:p@a.example:443?version=4" to ProxyLinks.TUIC_VERSION_4,
            "tuic://someone:p@a.example:443" to ProxyLinks.BROKEN_UUID,
            "tuic://$uuid:p@a.example:443?security=reality" to ProxyLinks.TUIC_NOT_TLS,
            "tuic://$uuid:p@a.example:443?security=none" to ProxyLinks.TUIC_NOT_TLS,
        )
        for ((link, why) in cases) assertEquals(why, refusal(spec(link)), link)
        val pin = spec("tuic://$uuid:p@a.example:443?pcs=nothex")
        assertEquals(CoreSupport.BROKEN_PIN, refusal(pin))
    }

    @Test fun anAnyTlsLinkIsTheCoresAnyTlsOutbound() {
        assertOutbound(
            """{"protocol":"anytls","settings":{"address":"198.51.100.9","port":443,"password":"secret"},
                "streamSettings":{"network":"raw","security":"tls",
                "tlsSettings":{"serverName":"server.example","fingerprint":"chrome"}}}""",
            "anytls://secret@server.example/?sni=server.example#a",
        )
    }

    @Test fun anAnyTlsRealityLinkHasTheKeysOfOne() {
        val key = CoreFixtures.PUBLIC_KEY
        assertOutbound(
            """{"protocol":"anytls","settings":{"address":"198.51.100.9","port":8443,"password":"p@ss"},
                "streamSettings":{"network":"raw","security":"reality","realitySettings":{"serverName":"s.example",
                "fingerprint":"firefox","publicKey":"$key","shortId":"ab","spiderX":"/x"}}}""",
            "anytls://p%40ss@server.example:8443?security=reality&sni=s.example&fp=firefox&pbk=$key&sid=ab&spx=%2Fx",
        )
        // A key alone asks for Reality, as a VLESS link's does.
        assertNotNull(read<OutboundSpec.AnyTls>("anytls://p@a.example?pbk=$key").reality)
        assertNull(read<OutboundSpec.AnyTls>("anytls://p@a.example?pbk=$key&security=tls").reality)
        assertNull(read<OutboundSpec.AnyTls>("anytls://p@a.example?security=reality&pbk=$key&spx=relative").reality?.spiderX)
    }

    @Test fun anAnyTlsServerTheCoreCannotCarryIsKeptAndSaysWhy() {
        assertEquals(ProxyLinks.ANYTLS_NOT_TLS, refusal(spec("anytls://p@a.example:443?security=none")))
        assertNotNull(refusal(spec("anytls://p@a.example:443?security=reality&sni=s.example")))
        assertNotNull(refusal(spec("anytls://p@a.example:443?security=reality&pbk=k&insecure=1&sni=s.example")))
        assertNotNull(refusal(spec("anytls://${"p".repeat(5000)}@a.example:443")))
    }

    private fun wireGuard(query: String, user: String = percentEncode(private), scheme: String = "wireguard"): String =
        "$scheme://$user@server.example:51820?publickey=${percentEncode(public)}$query"

    @Test fun aWireGuardLinkIsTheCoresWireGuardOutbound() {
        assertOutbound(
            """{"protocol":"wireguard","settings":{"secretKey":"$private","address":["10.0.0.2/32","fd00::2/128"],
                "peers":[{"publicKey":"$public","preSharedKey":"$preShared","endpoint":"198.51.100.9:51820",
                "keepAlive":25,"allowedIPs":["0.0.0.0/0","::/0"]}],"mtu":1420,"reserved":[1,2,3],
                "remoteDNS":["1.1.1.1"]}}""",
            wireGuard(
                "&presharedkey=${percentEncode(preShared)}&address=10.0.0.2%2F32,fd00::2/128&dns=1.1.1.1&mtu=1420" +
                    "&keepalive=25&reserved=1,2,3&allowedips=0.0.0.0/0,::/0#home",
            ),
        )
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test fun everySpellingOfAWireGuardLinkIsOneServer() {
        val expected = read<OutboundSpec.WireGuard>(wireGuard("&address=10.0.0.2"))
        assertEquals(listOf("10.0.0.2"), expected.address)
        val hex = Base64.decode(private).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
        val spellings = listOf(
            wireGuard("&address=10.0.0.2", scheme = "wg"),
            wireGuard("&address=10.0.0.2", scheme = "awg"),
            wireGuard("&address=10.0.0.2", scheme = "amneziawg"),
            wireGuard("&ip=10.0.0.2"),
            wireGuard("&local_address=10.0.0.2"),
            // A key percent-encoded or as it stands, and in hex.
            wireGuard("&address=10.0.0.2", user = private),
            wireGuard("&address=10.0.0.2", user = hex),
            "wireguard://$private@server.example:51820?public_key=$public&address=10.0.0.2",
            "wireguard://$private@server.example:51820?PeerPublicKey=$public&address=10.0.0.2",
        )
        for (link in spellings) assertEquals(expected, read<OutboundSpec.WireGuard>(link).copy(tag = expected.tag), link)
        for (name in listOf("presharedkey", "pre_shared_key", "psk", "PreSharedKey")) {
            assertEquals(preShared, read<OutboundSpec.WireGuard>(wireGuard("&$name=$preShared")).preSharedKey, name)
        }
        for (name in listOf("keepalive", "persistentkeepalive", "persistent_keepalive")) {
            assertEquals(15..15, read<OutboundSpec.WireGuard>(wireGuard("&$name=15")).keepAlive, name)
            assertEquals(22..30, read<OutboundSpec.WireGuard>(wireGuard("&$name=22-30")).keepAlive, name)
            for (none in listOf("0", "30-22", "1-2-3", "0-5", "-5", "soon")) {
                assertNull(read<OutboundSpec.WireGuard>(wireGuard("&$name=$none")).keepAlive, "$name $none")
            }
        }
        assertEquals(listOf(1, 2, 3), read<OutboundSpec.WireGuard>(wireGuard("&reserved=AQID")).reserved)
    }

    /** A base64 key may hold `+` and `/`, and some writers leave them as they stand. */
    @Test fun aKeyWrittenBareKeepsItsPlusAndItsSlash() {
        val key = "+/v7".repeat(10) + "+/s="
        val read = read<OutboundSpec.WireGuard>("wireguard://$key@a.example:1?publickey=$key&presharedkey=$key")
        assertEquals(listOf(key, key, key), listOf(read.secretKey, read.publicKey, read.preSharedKey))
        assertNull(read.unsupported)
    }

    @Test fun whatTheTunnelTakesIsKeptWithinIt() {
        val read = read<OutboundSpec.WireGuard>(
            wireGuard("&address=10.0.0.2,10.0.0.3,fd00::2,fd00::3&dns=lan,1.1.1.1,0.0.0.0&mtu=9000&keepalive=0&reserved=0,0,0"),
        )
        assertEquals(listOf("10.0.0.2", "fd00::2"), read.address)
        assertEquals(listOf("1.1.1.1"), read.dns)
        assertEquals(1420, read.mtu)
        assertNull(read.keepAlive)
        assertEquals(emptyList(), read.reserved)
        assertEquals(1280, read<OutboundSpec.WireGuard>(wireGuard("&mtu=576")).mtu)
        assertNull(read.unsupported)
    }

    @Test fun aWireGuardServerTheCoreCannotCarryIsKeptAndSaysWhy() {
        val zero = percentEncode("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=")
        val cases = mapOf(
            "wireguard://short@a.example:1?publickey=$public" to BROKEN_PRIVATE_KEY,
            "wireguard://$zero@a.example:1?publickey=$public" to BROKEN_PRIVATE_KEY,
            "wireguard://$private@a.example:1" to BROKEN_PUBLIC_KEY,
            "wireguard://$private@a.example:1?publickey=abc" to BROKEN_PUBLIC_KEY,
            wireGuard("&presharedkey=abc") to BROKEN_PRESHARED_KEY,
            wireGuard("&address=ten") to BROKEN_TUNNEL_ADDRESS,
            wireGuard("&address=10.0.0.2/40") to BROKEN_TUNNEL_ADDRESS,
            wireGuard("&address=224.0.0.1") to BROKEN_TUNNEL_ADDRESS,
            wireGuard("&allowedips=everything") to BROKEN_ALLOWED_IPS,
            wireGuard("&allowedips=" + List(257) { "10.0.0.0/8" }.joinToString(",")) to BROKEN_ALLOWED_IPS,
            wireGuard("&reserved=1,2") to BROKEN_RESERVED,
            wireGuard("&reserved=1,2,300") to BROKEN_RESERVED,
            wireGuard("&jc=many") to "the link's AmneziaWG value jc is not a number",
            wireGuard("&h1=9-3") to "the link's AmneziaWG value h1 is not a number",
            wireGuard("&h2=4294967296") to "the link's AmneziaWG value h2 is not a number",
            wireGuard("&i1=a%00b") to "the link's AmneziaWG signature packet is too long or not text",
            wireGuard("&i2=" + "a".repeat(17000)) to "the link's AmneziaWG signature packet is too long or not text",
            wireGuard("&rekeytimeout=7-3") to "the link's AmneziaWG value rekeytimeout is not a number",
            wireGuard("&randomtrailers=perhaps") to "the link's AmneziaWG value randomtrailers is not on or off",
            wireGuard("&headerprotectionkey=abc") to "the link's AmneziaWG header protection key is not one",
            wireGuard("$PADDED&s4=11&headerprotectionkey=$HEAD_KEY") to
                "the link's AmneziaWG header protection needs s1, s2, s3 and s4 of 12 or more",
        )
        for ((link, why) in cases) assertEquals(why, refusal(spec(link)), link)
    }

    @Test fun anAmneziaLinkCarriesItsValuesInAnObjectOfTheirOwn() {
        val link = wireGuard(
            "&jc=4&jmin=40&jmax=70&s1=15&s2=20&s3=0&s4=0&h1=100000-200000&h2=300000&h3=400000&h4=500000" +
                "&i1=%3Cb%200xc700000001%3E%3Cr%2016%3E&i2=%3Cr+4%3E",
        )
        val settings = outbound(link).getValue("settings").jsonObject
        assertEquals(
            Json.parseToJsonElement(
                """{"jc":4,"jmin":40,"jmax":70,"s1":15,"s2":20,"s3":0,"s4":0,"h1":"100000-200000",
                    "h2":"300000","h3":"400000","h4":"500000","i1":"<b 0xc700000001><r 16>","i2":"<r 4>"}""",
            ),
            settings.getValue("amnezia"),
        )
        assertTrue(read<OutboundSpec.WireGuard>(link).obfuscated)
    }

    @Test fun theThirdVersionsValuesAreCarriedAsTheyAreWritten() {
        val link = wireGuard(
            "$PADDED&s4=12&headerprotectionkey=$HEAD_KEY&contentpaddingaddition=10-100&rekeyaftertime=120-120" +
                "&rekeytimeout=0&rejectaftertime=(off)&randomtrailers=on&disablecookies=false",
        )
        assertEquals(
            Json.parseToJsonElement(
                """{"s1":12,"s2":12,"s3":12,"s4":12,"headerProtectionKey":"BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ=",
                    "contentPaddingAddition":"10-100","rekeyAfterTime":"120","randomTrailers":true}""",
            ),
            outbound(link).getValue("settings").jsonObject.getValue("amnezia"),
        )
        for (value in listOf("1", "true", "On", "yes")) {
            assertTrue(assertNotNull(read<OutboundSpec.WireGuard>(wireGuard("&disablecookies=$value")).amnezia).disableCookies, value)
        }
        // A key of zeroes is none, and needs no padding.
        assertNull(read<OutboundSpec.WireGuard>(wireGuard("&headerprotectionkey=" + "A".repeat(43) + "%3D")).amnezia)
        assertNull(read<OutboundSpec.WireGuard>(wireGuard("&headerprotectionkey=" + "A".repeat(43) + "%3D")).unsupported)
    }

    @Test fun valuesThatChangeNothingArePlainWireGuard() {
        for (query in listOf("&jc=0&s1=0&s2=0&s3=0&s4=0&h1=1&h2=2&h3=3&h4=4", "&jmin=40&jmax=70", "&i1=", "")) {
            val link = wireGuard(query)
            assertFalse(read<OutboundSpec.WireGuard>(link).obfuscated, link)
            assertNull(outbound(link).getValue("settings").jsonObject["amnezia"], link)
        }
        for (query in listOf("&jc=1", "&s4=1", "&h1=5", "&h1=1-2", "&i5=%3Cr%204%3E")) {
            assertTrue(read<OutboundSpec.WireGuard>(wireGuard(query)).obfuscated, query)
        }
    }

    private companion object {
        const val PADDED = "&s1=12&s2=12&s3=12"
        const val HEAD_KEY = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ%3D"
    }

    private val conf = """
        [Interface]
        PrivateKey = $private
        Address = 10.0.0.2/32
        Jc = 4
        [Peer]
        PublicKey = $public
        Endpoint = 198.51.100.7:51820
    """.trimIndent()

    @OptIn(ExperimentalEncodingApi::class)
    private fun vpn(text: String): String =
        "vpn://" + Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(text.encodeToByteArray())

    @Test fun aVpnKeyOfAConfFileIsItsFirstServer() {
        val read = read<OutboundSpec.WireGuard>(vpn(conf) + "#from%20a%20panel")
        assertEquals("198.51.100.7", read.host)
        assertEquals("from a panel", read.tag)
        assertTrue(read.obfuscated)
        // AmneziaVPN's own (`AmneziaKeyTest`) with nothing in it that is a server.
        assertNull(LinkParser.parse("vpn://AAAAv3jaq1ZKzs8rLlGyUkpKLFLSUUpUsqpWKkktLlGyMjUw0FFKzFGyMjQwMAAAGBIK4g"))
        assertNull(LinkParser.parse(vpn("no conf in here")))
        assertNull(LinkParser.parse("vpn://%%%"))
    }

    @Test fun aMasqueLinkIsTheCoresMasqueOutbound() {
        assertOutbound(
            """{"protocol":"masque","settings":{"address":"198.51.100.9","port":443},
                "streamSettings":{"network":"masque","security":"tls","tlsSettings":{"serverName":"s.example"}}}""",
            "masque://server.example:443?security=tls&sni=s.example",
        )
        assertOutbound(
            """{"protocol":"masque","settings":{"address":"198.51.100.9","port":443},
                "streamSettings":{"network":"masque","security":"tls",
                "tlsSettings":{"serverName":"s.example","alpn":["h2"]},
                "masqueSettings":{"path":"/m/{target}/{ipproto}","host":"h.example","user":"al@ice","pass":"se:cret",
                "headers":{"X-Key":"a+b c"}}}}""",
            "masque://al%40ice:se%3Acret@server.example:443?alpn=h2,http/1.1&sni=s.example" +
                "&path=%2Fm%2F%7Btarget%7D%2F%7Bipproto%7D&host=h.example&headers=%7B%22X-Key%22%3A%22a%2Bb%20c%22%7D",
        )
        assertTrue(read<OutboundSpec.Masque>("masque://a.example:1?alpn=h2").overTcp)
        assertFalse(read<OutboundSpec.Masque>("masque://a.example:1?alpn=h3,h2").overTcp)
        assertFalse(read<OutboundSpec.Masque>("masque://a.example:1").overTcp)
    }

    @Test fun aMasqueServerTheCoreCannotCarryIsKeptAndSaysWhy() {
        val server = "masque://a.example:443?security=tls"
        val words = mapOf(
            "masque://a.example:443?security=warp" to ProxyLinks.MASQUE_WARP,
            "masque://a.example:443?security=none" to ProxyLinks.MASQUE_NOT_TLS,
            "$server&headers=nonsense" to ProxyLinks.BROKEN_HEADERS,
            "$server&headers=%7B%22a%22%3A%7B%7D%7D" to ProxyLinks.BROKEN_HEADERS,
            "$server&headers=" + "%5B".repeat(2000) to ProxyLinks.BROKEN_HEADERS,
        )
        for ((link, why) in words) assertEquals(why, refusal(spec(link)), link)
        for (link in listOf(
            "masque://us%3Aer:p@a.example:443",
            "$server&path=relative",
            "$server&path=%2F%7Bother%7D",
            "$server&host=a%2Fb",
            "$server&headers=%7B%22Host%22%3A%22x%22%7D",
            "$server&headers=%7B%22X%22%3A%22a%0Ab%22%7D",
            "masque://u:p@a.example:443?headers=%7B%22Authorization%22%3A%22x%22%7D",
            "$server&alpn=h2&headers=%7B%22TE%22%3A%22gzip%22%7D",
        )) {
            assertNotNull(refusal(spec(link)), link)
        }
    }

    @Test fun aLineWithoutItsPartsIsNoServer() {
        for (link in listOf(
            "tuic://", "tuic://a.example:443", "tuic://$uuid:p@a.example", "tuic://$uuid:p@:443",
            "tuic://$uuid:p@a.example:0", "tuic://$uuid:p@a.example:65536", "tuic://$uuid:p@a.example:+1",
            "tuic://$uuid:p@2001:db8::1:443", "tuic://$uuid:p@[2001:db8::1:443", "tuic://$uuid:p@a b:443",
            "anytls://a.example:443", "anytls://@a.example:443", "anytls://p@[]:443",
            "wireguard://a.example:51820", "wireguard://$private@a.example",
            "masque://a.example", "masque://:443",
        )) {
            assertNull(LinkParser.parse(link), link)
        }
        for (scheme in listOf("tuic", "anytls", "wireguard", "wg", "awg", "amneziawg", "masque", "vpn")) {
            assertTrue(LinkParser.supports("$scheme://x"), scheme)
            assertNull(LinkParser.parse("$scheme://" + "a".repeat(600_000) + "@a.example:1"), scheme)
        }
    }

    @Test fun anyTextAfterASchemeIsReadOrRefusedWithoutAThrow() {
        val pieces = listOf(
            "tuic://", "anytls://", "wireguard://", "masque://", "vpn://", uuid, private, "@", ":", "?", "&", "=", "#",
            "%", "%ff", "%2", "[", "]", "/", ",", "-", "a.example", "443", "publickey", "address", "headers", "{", "}",
            "\"", " ", "\u0000", "jc", "h1", "i1", "reserved", "allowedips", "😀",
        )
        val random = Random(1)
        repeat(4000) {
            val text = pieces.random(random).let { first -> first + List(random.nextInt(20)) { pieces.random(random) }.joinToString("") }
            val spec = LinkParser.parse(text) ?: return@repeat
            CoreRefusal.of(spec)
        }
    }
}
