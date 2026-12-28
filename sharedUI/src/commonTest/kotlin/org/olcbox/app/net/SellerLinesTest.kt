package org.olcbox.app.net

import org.olcbox.app.net.core.CoreConfig
import org.olcbox.app.net.core.CoreRefusal
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalEncodingApi::class)
/** What sellers' panels write for Hysteria 2 and VLESS: port hopping, `fm=`, and transports the app has not. */
class SellerLinesTest {
    private val plain = "hysteria2://pw@203.0.113.9:443?sni=s.example.com"
    private val obfs = "$plain&obfs=salamander&obfs-password=obfspw"

    private fun spec(link: String): OutboundSpec = assertNotNull(LinkParser.parse(link), link)

    private fun written(link: String): String = CoreConfig.outbound(spec(link)).toString()

    private fun hop(ports: String, interval: String? = null) =
        """{"type":"udphop","settings":{"mode":"intervalRemote","remotePorts":"$ports"""" +
            (interval?.let { ""","interval":"$it"""" } ?: "") + "}}"

    private val salamander = """{"type":"salamander","settings":{"password":"obfspw"}}"""

    private fun encode(json: String) = percentEncode(json)

    // Lines that worked before are written as they were

    @Test fun linesWithoutTheNewFieldsAreWrittenAsBefore() {
        val before = """{"tag":"out","protocol":"hysteria","settings":{"version":2,"address":"203.0.113.9","port":443},""" +
            """"streamSettings":{"network":"hysteria","security":"tls","tlsSettings":{"serverName":"s.example.com"},""" +
            """"hysteriaSettings":{"version":2,"auth":"pw"}"""
        assertEquals("$before}}", written(plain))
        assertEquals(
            """$before,"finalmask":{"udp":[$salamander],"quicParams":{"disableChromeParrot":true}}}}""",
            written(obfs),
        )
    }

    // Port hopping

    @Test fun mportIsTheUdpHopMask() {
        for (ports in listOf("20000-30000", "443,8443-8445")) {
            val out = written("$plain&mport=$ports")
            assertTrue(""""finalmask":{"udp":[${hop(ports)}]}}""" in out, out)
            assertTrue("disableChromeParrot" !in out, out)
        }
        assertTrue(""""port":443""" in written("$plain&mport=20000-30000"))
    }

    @Test fun theUdpHopMaskComesAfterSalamander() {
        val out = written("$obfs&mport=20000-30000")
        assertTrue("""{"udp":[$salamander,${hop("20000-30000")}],"quicParams":{"disableChromeParrot":true}}""" in out, out)
    }

    @Test fun aPortListInTheAuthorityHops() {
        val out = written("hysteria2://pw@203.0.113.9:443,20000-30000/?sni=s.example.com")
        assertTrue(hop("443,20000-30000") in out, out)
        assertTrue(""""port":443""" in out, out)
    }

    @Test fun aPortListThatIsNoneIsNoHop() {
        for (ports in listOf("30000-20000", "0-5", "abc", "1-70000", "")) {
            val out = written("$plain&mport=$ports")
            assertTrue("udphop" !in out, "$ports: $out")
        }
    }

    @Test fun aHopSurvivesPinningAHostname() {
        val pinned = IosCore.pinHost(spec("hysteria2://pw@hy.example.com:443?mport=20000-30000"), "203.0.113.9")
        assertTrue(hop("20000-30000") in CoreConfig.outbound(pinned).toString())
        assertNull(CoreRefusal.of(pinned))
    }

    private fun hysteriaJson(udp: String) = """{"outbounds":[{"tag":"proxy","protocol":"hysteria",
        "settings":{"version":2,"address":"203.0.113.9","port":443},
        "streamSettings":{"network":"hysteria","security":"tls","hysteriaSettings":{"version":2,"auth":"pw"},
        "tlsSettings":{"serverName":"s.example.com"},"finalmask":{"udp":[$udp]}}}]}"""

    private fun only(text: String): String = assertNotNull(ServerConfigs.linksOf(text)).single()

    private fun udphop(mode: String, ports: String, interval: String) =
        """{"type":"udphop","settings":{"mode":"$mode","remotePorts":"$ports","interval":$interval}}"""

    @Test fun anXrayUdpHopMaskIsReadAndKeptInTheLink() {
        val link = only(hysteriaJson("$salamander," + udphop("intervalLocal,intervalRemote", "443,8443-8445", "\"10-30\"")))
        val out = written(link)
        assertTrue("$salamander,${hop("443,8443-8445", "10-30")}" in out, out)
        assertTrue("mport=443%2C8443-8445" in link, link)
    }

    @Test fun anIntervalUnderFiveSecondsIsLeftOut() {
        val out = written(only(hysteriaJson(udphop("intervalRemote", "20000-30000", "\"3-10\""))))
        assertTrue(hop("20000-30000") in out, out)
    }

    @Test fun anXrayUdpHopThatKeepsThePortIsNoPortHop() {
        val link = only(hysteriaJson(udphop("intervalLocal", "", "30")))
        assertTrue("udphop" !in written(link), link)
    }

    @Test fun clashPortsAndHopInterval() {
        val link = only("proxies:\n  - {name: A, type: hysteria2, server: 203.0.113.9, port: 443, ports: 20000-30000, password: pw, hop-interval: 15}\n")
        val out = written(link)
        assertTrue(hop("20000-30000", "15") in out, out)
        assertTrue(""""port":443""" in out, out)
        val slashed = only("proxies:\n  - {name: A, type: hysteria2, server: 203.0.113.9, ports: '443/8443-8445', password: pw}\n")
        assertTrue(hop("443,8443-8445") in written(slashed), slashed)
    }

    @Test fun singBoxServerPortsAndHopInterval() {
        val text = """{"outbounds":[{"type":"hysteria2","tag":"A","server":"203.0.113.9",
            "server_ports":["20000:30000","40000:40000"],"hop_interval":"1m","password":"pw","tls":{"enabled":true}}]}"""
        val out = written(only(text))
        assertTrue(hop("20000-30000,40000-40000", "60") in out, out)
    }

    // fm=

    private fun fm(udp: String = "", tcp: String = "") =
        encode("""{"tcp":[$tcp],"udp":[$udp],"quicParams":{"congestion":"bbr"}}""")

    @Test fun fmGivesTheMasksOfAHysteriaLink() {
        val out = written("$plain&fm=" + fm(udp = "$salamander," + udphop("intervalremote", "20000-30000", "\"5-10\"")))
        assertTrue("""{"udp":[$salamander,${hop("20000-30000", "5-10")}],"quicParams":{"disableChromeParrot":true}}""" in out, out)
    }

    @Test fun theLinksOwnObfsGoesBeforeFmsAndFmsHopBeforeMport() {
        val other = """{"type":"salamander","settings":{"password":"other"}}"""
        val out = written("$obfs&mport=1000-2000&fm=" + fm(udp = "$other," + udphop("intervalRemote", "20000-30000", "30")))
        assertTrue("$salamander,${hop("20000-30000", "30")}" in out, out)
    }

    @Test fun aMaskTheAppCannotCarryIsSaid() {
        val mask = """{"type":"sudoku","settings":{}}"""
        for (link in listOf(
            "$plain&fm=" + fm(udp = mask),
            "vless://11111111-1111-1111-1111-111111111111@203.0.113.9:443?security=tls&sni=s.example.com&fm=" + fm(tcp = mask),
            "trojan://pw@203.0.113.9:443?sni=s.example.com&fm=" + fm(tcp = mask),
        )) {
            assertEquals(OutboundSpec.UNCARRIED_MASK, CoreRefusal.of(spec(link)), link)
            assertNull(RouterExport.singBoxOutbound(spec(link)), link)
            assertNull(RouterExport.xrayOutbound(spec(link)), link)
        }
    }

    @Test fun masksTheClientCutsAloneAndAnFmThatIsNoJsonChangeNothing() {
        val vless = "vless://11111111-1111-1111-1111-111111111111@203.0.113.9:443?security=tls&sni=s.example.com"
        for (link in listOf(
            "$vless&fm=" + fm(tcp = """{"type":"fragment","settings":{}}""", udp = """{"type":"sudoku"}"""),
            "$vless&fm=nonsense",
        )) {
            assertEquals(written(vless), written(link))
            assertNull(CoreRefusal.of(spec(link)))
        }
        assertEquals(written(plain), written("$plain&fm=" + fm(udp = """{"type":"noise","settings":{}}""")))
    }

    // VLESS transports

    @Test fun aVlessTransportTheAppHasNotIsSaidAndNeverDialledAsTcp() {
        val base = "vless://11111111-1111-1111-1111-111111111111@203.0.113.9:443?security=tls&sni=s.example.com"
        for (type in listOf("kcp", "quic", "nonsense")) {
            val line = spec("$base&type=$type")
            assertTrue("type=$type" in assertNotNull(CoreRefusal.of(line)), type)
            assertNull(RouterExport.singBoxOutbound(line))
            assertNull(RouterExport.xrayOutbound(line))
        }
        for (type in listOf("", "&type=", "&type=raw", "&type=tcp", "&type=TCP")) {
            assertNull(CoreRefusal.of(spec(base + type)), type)
        }
        assertEquals(written(base), written("$base&type=raw"))
    }

    @Test fun aTransportsSecondNameIsTheTransport() {
        val base = "vless://11111111-1111-1111-1111-111111111111@203.0.113.9:443" +
            "?security=tls&sni=s.example.com&path=%2Fp&serviceName=svc&host=h.example.com"
        for ((second, name) in listOf("websocket" to "ws", "splithttp" to "xhttp", "gun" to "grpc", "WebSocket" to "ws")) {
            assertEquals(spec("$base&type=$name"), spec("$base&type=$second"), second)
            assertNull(CoreRefusal.of(spec("$base&type=$second")), second)
        }
        val trojan = "trojan://secret@203.0.113.9:443?sni=s.example.com&path=%2Fp&serviceName=svc"
        assertEquals(spec("$trojan&type=ws"), spec("$trojan&type=websocket"))
        assertEquals(spec("$trojan&type=grpc"), spec("$trojan&type=gun"))
    }

    // What no panel means

    @Test fun anIntervalWithNoEndIsNoInterval() {
        assertEquals(null, PortHop.of("20000-30000", "1s".repeat(50_000))?.interval)
        assertEquals(null, PortHop.of("20000-30000", "1m".repeat(20) + "-30")?.interval)
        for (past in listOf("2147483648", "4294967295", "9999999999999999999h", "2562047788015h2562047788015h")) {
            assertEquals(null, PortHop.of("20000-30000", past)?.interval, past)
        }
        assertEquals("2147483647", PortHop.of("20000-30000", "2147483647")?.interval)
    }

    @Test fun aVmessTransportGoesByItsSecondNameToo() {
        fun vmess(net: String) = "vmess://" + Base64.Default.encode(
            """{"v":"2","add":"203.0.113.9","port":"443","id":"11111111-1111-1111-1111-111111111111","net":"$net","path":"/p","host":"h.example.com"}"""
                .encodeToByteArray()
        )
        for ((second, name) in listOf("websocket" to "ws", "gun" to "grpc")) {
            assertEquals(spec(vmess(name)), spec(vmess(second)), second)
        }
    }

    // Router export

    @Test fun aRouterIsGivenTheHopToo() {
        val line = spec("$obfs&mport=443,20000-30000&fm=" + fm(udp = udphop("intervalRemote", "443,20000-30000", "30")))
        val xray = assertNotNull(RouterExport.xrayOutbound(line))
        assertTrue("udphop" in xray && "443,20000-30000" in xray, xray)
        assertEquals("26.9.9", RouterExport.xrayMinimumVersion(line))
        val singBox = assertNotNull(RouterExport.singBoxOutbound(line))
        assertTrue("\"server_ports\"" in singBox && "\"443:443\"" in singBox && "\"20000:30000\"" in singBox, singBox)
        assertTrue("\"30s\"" in singBox && "\"server_port\"" !in singBox, singBox)
        assertEquals("1.11", RouterExport.singBoxMinimumVersion(line))
    }
}
