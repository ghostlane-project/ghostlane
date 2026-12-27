package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.ui.components.routerLabel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * What a router is handed, for every protocol a link can carry: each Xray outbound
 * and each sing-box outbound is wrapped in the smallest config that uses it and
 * written where CI's `xray run -test` and `sing-box check` read (check-xray-configs.sh,
 * check-singbox-configs.sh), so the pinned binaries are the judge of the schema.
 */
class RouterExportDumpTest {
    private val links = mapOf(
        "vless-reality" to "vless://11111111-1111-1111-1111-111111111111@127.0.0.1:443?security=reality&encryption=none" +
            "&pbk=jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0&sid=ab12cd34&fp=chrome&sni=www.microsoft.com&flow=xtls-rprx-vision&type=tcp#R",
        "vless-xhttp" to "vless://11111111-1111-1111-1111-111111111111@127.0.0.1:443?security=reality&encryption=none" +
            "&pbk=jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0&sid=ab12cd34&fp=chrome&sni=www.microsoft.com&type=xhttp&path=%2Fx&mode=packet-up#X",
        "vless-grpc" to "vless://11111111-1111-1111-1111-111111111111@127.0.0.1:443?security=reality&encryption=none" +
            "&pbk=jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0&sid=ab12cd34&fp=chrome&sni=www.microsoft.com&type=grpc&serviceName=svc#G",
        "vless-encryption" to "vless://11111111-1111-1111-1111-111111111111@192.0.2.1:443?security=none" +
            "&encryption=mlkem768x25519plus.native.0rtt.QJSw0V3u70mgqRGsIpGLfre2psc4D7dLYtWY94D3SVI&flow=xtls-rprx-vision&type=xhttp&path=%2Fx#E",
        "vless-ws-tls" to "vless://11111111-1111-1111-1111-111111111111@127.0.0.1:443?security=tls&sni=cdn.example.com&type=ws&path=%2Fv&host=cdn.example.com#W",
        "hysteria2" to "hysteria2://PASSWORD123@127.0.0.1:443?sni=www.microsoft.com&obfs=salamander&obfs-password=OBFSPW&insecure=0" +
            "&pinSHA256=AB12CD34AB12CD34AB12CD34AB12CD34AB12CD34AB12CD34AB12CD34AB12CD34#H",
        "hysteria2-gecko" to "hysteria2://PASSWORD123@127.0.0.1:443?sni=www.microsoft.com&obfs=gecko&obfs-password=OBFSPW#HG",
        "trojan-ws" to "trojan://secret@127.0.0.1:443?security=tls&sni=example.com&type=ws&path=%2Fws&host=cdn.example.com&fp=chrome#T",
        "shadowsocks-2022" to "ss://2022-blake3-aes-256-gcm:AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8%3D@127.0.0.1:8388#S",
        "socks5" to "socks5://socks-user:socks-pass@127.0.0.1:1080#S5",
        "vmess-ws-tls" to "vmess://" + java.util.Base64.getEncoder().encodeToString(
            """{"add":"127.0.0.1","port":"443","id":"11111111-1111-1111-1111-111111111111","aid":"0","scy":"auto","net":"ws","path":"/vm","host":"cdn.example.com","tls":"tls","sni":"cdn.example.com","ps":"V"}""".toByteArray()
        ),
    )

    private fun write(dir: String, name: String, config: JsonElement) {
        File(dir).mkdirs()
        File(dir, "$name.json").writeText(config.toString())
    }

    // Xray dropped its HTTP transport for XHTTP, so a router's Xray would refuse the
    // outbound: the sheet offers the link and the sing-box form, and no Xray one.
    @Test fun theHttpTransportHasASingBoxFormAndNoXrayForm() {
        val spec = LinkParser.parse(
            "vless://11111111-1111-1111-1111-111111111111@127.0.0.1:443?type=http&path=%2Fh2&security=reality" +
                "&pbk=jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0&sid=ab12&sni=www.example.com#H"
        )
        assertNotNull(spec)
        assertEquals(null, RouterExport.xrayOutbound(spec))
        assertNotNull(RouterExport.singBoxOutbound(spec))
    }

    @Test fun everyProtocolBecomesAnXrayAndASingBoxOutboundTheBinariesAccept() {
        for ((name, link) in links) {
            val spec = LinkParser.parse(link)
            assertNotNull(spec, name)

            val xrayText = RouterExport.xrayOutbound(spec)
            assertNotNull(xrayText, name)
            val xray = Json.parseToJsonElement(xrayText).jsonObject
            assertEquals(RouterExport.TAG, xray["tag"]!!.jsonPrimitive.content, name)
            // A router export that needs Xray's native Hysteria2 (26.3) goes to its own
            // directory. CI checks both with the Xray the app ships (release.yml's
            // XRAY_VERSION, 26.7.11 since 2026-11; 25.3.6 before, which could not read
            // it, so it was checked by hand with 26.4.25).
            val xrayDir = if (RouterExport.xrayMinimumVersion(spec) != null) "build/xray-configs-26" else "build/xray-configs"
            write(xrayDir, "router-$name", buildJsonObject {
                putJsonObject("log") { put("loglevel", "warning") }
                putJsonArray("inbounds") {
                    addJsonObject {
                        put("listen", "127.0.0.1"); put("port", 10999); put("protocol", "socks")
                        putJsonObject("settings") { put("udp", true) }
                    }
                }
                putJsonArray("outbounds") { add(xray) }
            })

            val singBoxText = RouterExport.singBoxOutbound(spec)
            if (name == "vless-xhttp" || name == "vless-encryption") {
                assertEquals(null, singBoxText, "sing-box has no XHTTP and no VLESS encryption")
                continue
            }
            assertNotNull(singBoxText, name)
            val singBox = Json.parseToJsonElement(singBoxText).jsonObject
            assertEquals(RouterExport.TAG, singBox["tag"]!!.jsonPrimitive.content, name)
            // Gecko came with sing-box 1.14; CI's pinned release (1.13.20) would refuse it.
            val singBoxDir = if (RouterExport.singBoxMinimumVersion(spec) != null) "build/singbox-configs-1.14" else "build/singbox-configs"
            write(singBoxDir, "router-$name", buildJsonObject {
                putJsonObject("log") { put("level", "warn") }
                putJsonArray("inbounds") {
                    addJsonObject { put("type", "socks"); put("tag", "in"); put("listen", "127.0.0.1"); put("listen_port", 10998) }
                }
                putJsonArray("outbounds") { add(singBox) }
            })
        }
    }

    /** Both refuse a cipher word they do not know, and an `alter_id` above 0 turns sing-box's old handshake on. */
    @Test fun anOldVmessLinkReachesARouterAsAeadWithACipherItKnows() {
        for ((scy, written) in listOf("none" to "auto", "aes-128-cfb" to "auto", "AES-128-GCM" to "aes-128-gcm")) {
            val link = "vmess://" + java.util.Base64.getEncoder().encodeToString(
                """{"add":"127.0.0.1","port":"443","id":"11111111-1111-1111-1111-111111111111","aid":"64","scy":"$scy","net":"tcp"}""".toByteArray()
            )
            val spec = assertNotNull(LinkParser.parse(link))
            val user = RouterExport.xray(spec)["settings"]!!.jsonObject["vnext"]!!.let { it as kotlinx.serialization.json.JsonArray }[0]
                .jsonObject["users"]!!.let { it as kotlinx.serialization.json.JsonArray }[0].jsonObject
            assertEquals(written, user["security"]!!.jsonPrimitive.content, scy)
            val text = assertNotNull(RouterExport.singBoxOutbound(spec), scy)
            val outbound = Json.parseToJsonElement(text).jsonObject
            assertEquals(null, outbound["alter_id"], scy)
            assertEquals(written, outbound["security"]!!.jsonPrimitive.content, scy)
        }
    }

    @Test fun visionStaysOffAnythingButTcp() {
        val xhttp = RouterExport.xray(LinkParser.parse(links.getValue("vless-xhttp"))!!)
        val user = xhttp["settings"]!!.jsonObject["vnext"]!!.let { it as kotlinx.serialization.json.JsonArray }[0]
            .jsonObject["users"]!!.let { it as kotlinx.serialization.json.JsonArray }[0].jsonObject
        assertEquals(null, user["flow"])
        val tcp = RouterExport.xray(LinkParser.parse(links.getValue("vless-reality"))!!)
        val tcpUser = (tcp["settings"]!!.jsonObject["vnext"] as kotlinx.serialization.json.JsonArray)[0]
            .jsonObject["users"]!!.let { it as kotlinx.serialization.json.JsonArray }[0].jsonObject
        assertEquals("xtls-rprx-vision", tcpUser["flow"]!!.jsonPrimitive.content)
    }

    /** Encryption goes to Xray as the link writes it, with Vision on the transport it names; sing-box has none. */
    @Test fun anEncryptedLineReachesAnXrayRouterAndNoSingBoxOne() {
        val spec = assertNotNull(LinkParser.parse(links.getValue("vless-encryption")))
        val user = RouterExport.xray(spec)["settings"]!!.jsonObject["vnext"]!!.let { it as kotlinx.serialization.json.JsonArray }[0]
            .jsonObject["users"]!!.let { it as kotlinx.serialization.json.JsonArray }[0].jsonObject
        assertEquals(
            "mlkem768x25519plus.native.0rtt.QJSw0V3u70mgqRGsIpGLfre2psc4D7dLYtWY94D3SVI",
            user["encryption"]!!.jsonPrimitive.content,
        )
        assertEquals("xtls-rprx-vision", user["flow"]!!.jsonPrimitive.content)
        val tcp = assertNotNull(
            LinkParser.parse(
                "vless://11111111-1111-1111-1111-111111111111@192.0.2.1:443?security=none" +
                    "&encryption=mlkem768x25519plus.native.0rtt.QJSw0V3u70mgqRGsIpGLfre2psc4D7dLYtWY94D3SVI&type=tcp#T"
            )
        )
        assertEquals(null, RouterExport.singBoxOutbound(tcp))
        assertNotNull(RouterExport.xrayOutbound(tcp))
        // What a router's own form is filled in with: this line has no TLS.
        assertEquals("VLESS · No TLS · TCP", tcp.routerLabel())
    }

    @Test fun hysteria2CarriesItsAuthPinAndSalamanderWhereXrayReadsThem() {
        val stream = RouterExport.xray(LinkParser.parse(links.getValue("hysteria2"))!!)["streamSettings"]!!.jsonObject
        assertEquals("PASSWORD123", stream["hysteriaSettings"]!!.jsonObject["auth"]!!.jsonPrimitive.content)
        assertEquals("ab12cd34".repeat(8), stream["tlsSettings"]!!.jsonObject["pinnedPeerCertSha256"]!!.jsonPrimitive.content)
        val mask = (stream["finalmask"]!!.jsonObject["udp"] as kotlinx.serialization.json.JsonArray)[0].jsonObject
        assertEquals("salamander", mask["type"]!!.jsonPrimitive.content)
        assertEquals("OBFSPW", mask["settings"]!!.jsonObject["password"]!!.jsonPrimitive.content)
        assertEquals(null, mask["settings"]!!.jsonObject["packetSize"], "sizes make it Gecko")
    }

    /** Gecko is Salamander's mask with sizes to Xray, and an obfuscation of its own to sing-box. */
    @Test fun geckoReachesARouterAsGecko() {
        val spec = assertNotNull(LinkParser.parse(links.getValue("hysteria2-gecko")))
        val stream = RouterExport.xray(spec)["streamSettings"]!!.jsonObject
        val mask = (stream["finalmask"]!!.jsonObject["udp"] as kotlinx.serialization.json.JsonArray)[0].jsonObject
        assertEquals("salamander", mask["type"]!!.jsonPrimitive.content)
        assertEquals("OBFSPW", mask["settings"]!!.jsonObject["password"]!!.jsonPrimitive.content)
        assertEquals("512-1200", mask["settings"]!!.jsonObject["packetSize"]!!.jsonPrimitive.content)
        val obfs = Json.parseToJsonElement(assertNotNull(RouterExport.singBoxOutbound(spec))).jsonObject["obfs"]!!.jsonObject
        assertEquals("gecko", obfs["type"]!!.jsonPrimitive.content)
        assertEquals("OBFSPW", obfs["password"]!!.jsonPrimitive.content)
    }

    @Test fun onlyHysteria2NeedsANewerXray() {
        for ((name, link) in links) {
            val expected = mapOf("hysteria2" to "26.3", "hysteria2-gecko" to "26.6")[name]
            assertEquals(expected, RouterExport.xrayMinimumVersion(LinkParser.parse(link)!!), name)
            assertEquals("1.14".takeIf { name == "hysteria2-gecko" }, RouterExport.singBoxMinimumVersion(LinkParser.parse(link)!!), name)
        }
    }

    /** Since June 2026 an Xray does not start over `allowInsecure`: a pin says as much, and without one there is no outbound. */
    @Test fun aHysteria2ServerNobodyVouchesForHasNoXrayOutbound() {
        val pin = "ab12cd34".repeat(8)
        val base = "hysteria2://PASSWORD123@127.0.0.1:443?sni=www.microsoft.com&insecure=1"
        val open = assertNotNull(LinkParser.parse("$base#open"))
        assertNull(RouterExport.xrayOutbound(open))
        assertNotNull(RouterExport.singBoxOutbound(open))
        val pinned = assertNotNull(LinkParser.parse("$base&pinSHA256=$pin#pinned"))
        assertNotNull(RouterExport.xrayOutbound(pinned))
        val tls = RouterExport.xray(pinned)["streamSettings"]!!.jsonObject["tlsSettings"]!!.jsonObject
        assertEquals(pin, tls["pinnedPeerCertSha256"]!!.jsonPrimitive.content)
        assertNull(tls["allowInsecure"])
    }
}
