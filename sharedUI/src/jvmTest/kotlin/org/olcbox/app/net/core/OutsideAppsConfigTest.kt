package org.olcbox.app.net.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.net.CustomRules
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.IosCoreFixtures
import org.olcbox.app.net.IosCoreLine
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.XrayRustSurface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "Apps outside the VPN" in the config the core is given: one routing rule (`process`, to
 * `direct`) in front of the rules that send traffic to the line, and the own listener told to
 * read the program from the login. With nothing listed, every config is the one written before.
 */
class OutsideAppsConfigTest {
    private val dns = DirectDns.Servers(listOf("10.20.30.40"))
    private val login = CoreFixtures.login
    private val reality = IosCoreFixtures.spec(IosCoreLine.RealityVision)
    private val listed = listOf("C:\\Apps\\a.exe", "D:\\Games\\Foo\\")

    private fun rules(
        policy: Routing.Policy = Routing.Policy.Tunnel,
        outside: List<String> = emptyList(),
        custom: CustomRules = CustomRules.NONE
    ) = Routing.Rules("/unused", dns, policy, custom, outside)

    private fun parse(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
    private fun JsonObject.rules() = getValue("routing").jsonObject.getValue("rules").jsonArray.map { it.jsonObject }
    private fun JsonObject.socks() = getValue("inbounds").jsonArray.map { it.jsonObject }.first { it.getValue("protocol").jsonPrimitive.content == "socks" }
    private fun JsonObject.processRules() = rules().filter { "process" in it }

    /** The config as the version before this feature wrote it, for the same input: fixed text, not this code compared with itself. */
    private val globalAsBefore = """{"log":{"loglevel":"warning","access":"none"},"dns":{"queryStrategy":"UseIPv4","fakeIp":{"enabled":true,"ipv4Pool":"198.18.0.0/15"}},"inbounds":[{"tag":"in","protocol":"socks","listen":"127.0.0.1","port":10810,"settings":{"auth":"password","accounts":[{"user":"ios-tun-user","pass":"ios-tun-password"}],"udp":true},"sniffing":{"enabled":true,"destOverride":["http","tls","quic"],"routeOnly":true}}],"outbounds":[{"tag":"out","protocol":"vless","settings":{"vnext":[{"address":"127.0.0.1","port":443,"users":[{"id":"11111111-1111-1111-1111-111111111111","encryption":"none","flow":"xtls-rprx-vision-udp443"}]}]},"streamSettings":{"network":"raw","security":"reality","realitySettings":{"serverName":"www.microsoft.com","fingerprint":"chrome","publicKey":"jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0","shortId":"ab12cd34"}}},{"tag":"dns-out","protocol":"dns","settings":{"rules":[{"action":"return","qType":65,"rCode":5},{"action":"forward","qType":"2-27,29-64,66-65535","address":"1.1.1.1","port":53,"outboundTag":"out"}]}}],"routing":{"domainStrategy":"AsIs","rules":[{"type":"field","inboundTag":["in"],"network":"tcp,udp","port":53,"outboundTag":"dns-out"}]}}"""

    private val tunnelRulesAsBefore = """{"log":{"loglevel":"warning","access":"none"},"dns":{"queryStrategy":"UseIPv4","fakeIp":{"enabled":true,"ipv4Pool":"198.18.0.0/15"},"servers":[{"tag":"dns-direct","address":"10.20.30.40","port":53}]},"inbounds":[{"tag":"in","protocol":"socks","listen":"127.0.0.1","port":10810,"settings":{"auth":"password","accounts":[{"user":"ios-tun-user","pass":"ios-tun-password"}],"udp":true},"sniffing":{"enabled":true,"destOverride":["http","tls","quic"],"routeOnly":true}}],"outbounds":[{"tag":"out","protocol":"vless","settings":{"vnext":[{"address":"127.0.0.1","port":443,"users":[{"id":"11111111-1111-1111-1111-111111111111","encryption":"none","flow":"xtls-rprx-vision-udp443"}]}]},"streamSettings":{"network":"raw","security":"reality","realitySettings":{"serverName":"www.microsoft.com","fingerprint":"chrome","publicKey":"jNXHt1yRo0vDuchQlIP6Z0ZvjT3KtzVI-T4E7RoLJS0","shortId":"ab12cd34"}}},{"tag":"direct","protocol":"freedom"},{"tag":"dns-out","protocol":"dns","settings":{"rewriteAddress":"10.20.30.40","rewritePort":53,"rewriteFallbacks":["77.88.8.8","9.9.9.9","1.1.1.1","2a02:6b8::feed:0ff","2620:fe::fe","2606:4700:4700::1111"],"rules":[{"action":"direct","domain":["domain:direct.example"]},{"action":"return","qType":65,"rCode":5},{"action":"forward","qType":"2-27,29-64,66-65535","address":"1.1.1.1","port":53,"outboundTag":"out"}]}}],"routing":{"domainStrategy":"AsIs","rules":[{"type":"field","inboundTag":["in"],"network":"tcp,udp","port":53,"outboundTag":"dns-out"},{"type":"field","inboundTag":["dns-direct"],"outboundTag":"dns-out"},{"type":"field","ip":["0.0.0.0/8","10.0.0.0/8","100.64.0.0/10","127.0.0.0/8","169.254.0.0/16","172.16.0.0/12","192.168.0.0/16","224.0.0.0/4","240.0.0.0/4","::1/128","fc00::/7","fe80::/10","ff00::/8"],"outboundTag":"direct"},{"type":"field","domain":["domain:direct.example"],"outboundTag":"direct"},{"type":"field","domain":["domain:tunnel.example"],"outboundTag":"out"}]}}"""

    @Test fun nothingListedWritesTheConfigAsBefore() {
        assertEquals(globalAsBefore, CoreConfig.build(reality, login, Routing.Global))
        assertEquals(globalAsBefore, CoreConfig.build(reality, login, rules()), "the tunnel policy with no list is Global's config")
        // The person's own entries and no program: the config the rules wrote before.
        val own = CustomRules.of(listOf("direct.example"), listOf("tunnel.example"))
        assertEquals(tunnelRulesAsBefore, CoreConfig.build(reality, login, rules(custom = own)))
        for (case in CoreFixtures.cases) {
            val spec = case.spec()
            assertEquals(CoreConfig.build(spec, login, Routing.Global), CoreConfig.build(spec, login, rules()), case.name)
        }
    }

    @Test fun aListPutsOneProcessRuleToDirectAndTellsTheListenerToReadTheSource() {
        val config = parse(CoreConfig.build(reality, login, rules(outside = listed)))
        val rule = config.processRules().single()
        assertEquals("field", rule.getValue("type").jsonPrimitive.content)
        assertEquals("direct", rule.getValue("outboundTag").jsonPrimitive.content)
        assertEquals(listed, rule.getValue("process").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(setOf("type", "process", "outboundTag"), rule.keys, "the process is the rule's only condition")
        assertEquals(JsonPrimitive(true), config.socks().getValue("settings").jsonObject["userCarriesSource"])
        // The login stays the plain one the app made.
        val account = config.socks().getValue("settings").jsonObject.getValue("accounts").jsonArray.single().jsonObject
        assertEquals(login.username, account.getValue("user").jsonPrimitive.content)
        assertEquals(login.password, account.getValue("pass").jsonPrimitive.content)
    }

    @Test fun theProcessRuleComesBeforeEveryRuleThatSendsTrafficToTheLine() {
        for (policy in listOf(Routing.Policy.Tunnel, Routing.Policy.BlockedOnly, Routing.Policy.Bypass("ru"))) {
            val routing = rules(policy, listed, CustomRules.of(listOf("direct.example"), listOf("tunnel.example")))
            val rules = parse(CoreConfig.build(reality, login, routing, geodata = CoreFixtures.lists, refilterDat = true)).rules()
            val at = rules.indexOfFirst { "process" in it }
            assertTrue(at >= 0, "$policy")
            val toLine = rules.indexOfFirst { it["outboundTag"]?.jsonPrimitive?.content == "out" }
            if (toLine >= 0) assertTrue(at < toLine, "$policy: the rule is before the first rule to the line")
            // Behind the two rules that keep the core's own name lookups working.
            assertTrue(rules.take(at).all { it["outboundTag"]?.jsonPrimitive?.content in setOf("dns-out", "direct") }, "$policy")
        }
    }

    /**
     * What a list changes in the config, by name, and that it changes nothing else: `dns.servers`
     * (dns-direct, the resolver the listed programs' names go to), the `direct` outbound, dns-out's
     * `rewriteAddress`, `rewritePort` and `rewriteFallbacks`, the dns-direct routing rule and the process rule. Every other
     * key of the config and every other rule is what Global writes.
     */
    @Test fun aListAloneAddsTheDirectDnsAndTheProcessRuleAndNothingElse() {
        val plain = parse(CoreConfig.build(reality, login, Routing.Global))
        val withList = parse(CoreConfig.build(reality, login, rules(outside = listed)))

        val servers = withList.getValue("dns").jsonObject.getValue("servers").jsonArray.single().jsonObject
        assertEquals("dns-direct", servers.getValue("tag").jsonPrimitive.content)
        assertEquals("10.20.30.40", servers.getValue("address").jsonPrimitive.content)
        val dnsOut = withList.getValue("outbounds").jsonArray.map { it.jsonObject }.first { it["tag"]?.jsonPrimitive?.content == "dns-out" }
        val dnsOutSettings = dnsOut.getValue("settings").jsonObject
        assertEquals("10.20.30.40", dnsOutSettings.getValue("rewriteAddress").jsonPrimitive.content)
        assertEquals(53, dnsOutSettings.getValue("rewritePort").jsonPrimitive.content.toInt())
        assertTrue(withList.getValue("outbounds").jsonArray.any { it.jsonObject["tag"]?.jsonPrimitive?.content == "direct" })

        // Take those named differences away and the config is Global's, rule for rule.
        fun JsonObject.without(): JsonObject = JsonObject(
            toMutableMap().apply {
                put("dns", JsonObject(getValue("dns").jsonObject - "servers"))
                put("outbounds", JsonArray(getValue("outbounds").jsonArray.map { it.jsonObject }
                    .filterNot { it["tag"]?.jsonPrimitive?.content == "direct" }
                    .map { o ->
                        if (o["tag"]?.jsonPrimitive?.content == "dns-out") {
                            JsonObject(o + ("settings" to JsonObject(o.getValue("settings").jsonObject - "rewriteAddress" - "rewritePort" - "rewriteFallbacks")))
                        } else o
                    }))
                put("routing", JsonObject(getValue("routing").jsonObject + ("rules" to JsonArray(rules()
                    .filterNot { "process" in it || it["inboundTag"]?.toString() == "[\"dns-direct\"]" }))))
                put("inbounds", JsonArray(getValue("inbounds").jsonArray.map { i ->
                    val o = i.jsonObject
                    if (o["protocol"]?.jsonPrimitive?.content == "socks")
                        JsonObject(o + ("settings" to JsonObject(o.getValue("settings").jsonObject - "userCarriesSource"))) else o
                }))
            }
        )
        assertEquals(plain, withList.without())
    }

    @Test fun oldThroughTunnelEntriesDoNotChangeWhatAListWrites() {
        // Under the tunnel policy those entries send nothing anywhere the line does not already go.
        val old = CustomRules.of(emptyList(), listOf("tunnel.example", "10.8.0.0/16"))
        assertEquals(
            CoreConfig.build(reality, login, rules(outside = listOf("C:\\Apps\\a.exe"))),
            CoreConfig.build(reality, login, rules(outside = listOf("C:\\Apps\\a.exe"), custom = old))
        )
        // Nothing but the dns rules and the process rule: the local ranges are not sent outside the VPN.
        val written = parse(CoreConfig.build(reality, login, rules(outside = listed, custom = old))).rules()
        assertTrue(written.none { "ip" in it || "domain" in it }, "no address or name rule: $written")
    }

    @Test fun theEngineLineAndTheRoomFrontWriteItToo() {
        val own = CoreInbound.Tunnel(10810, login)
        val line = parse(CoreInbound.build(reality, CoreInbound.Plan(own), routing = rules(outside = listed)))
        assertEquals(listed, line.processRules().single().getValue("process").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(JsonPrimitive(true), line.socks().getValue("settings").jsonObject["userCarriesSource"])
        val bare = CoreInbound.build(reality, CoreInbound.Plan(own), routing = rules())
        assertEquals(CoreInbound.build(reality, CoreInbound.Plan(own)), bare)

        val front = parse(CoreRoomFront.build(CoreInbound.Plan(own), SocksLogin("room", "pass"), rules(outside = listed)))
        assertEquals(listed, front.processRules().single().getValue("process").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(JsonPrimitive(true), front.socks().getValue("settings").jsonObject["userCarriesSource"])
        assertEquals(
            CoreRoomFront.build(CoreInbound.Plan(own), SocksLogin("room", "pass")),
            CoreRoomFront.build(CoreInbound.Plan(own), SocksLogin("room", "pass"), rules())
        )
    }

    @Test fun onlyTheOwnListenerReadsTheSourceNotTheLanOne() {
        val plan = CoreInbound.Plan(CoreInbound.Tunnel(10810, login), CoreInbound.Lan("192.168.50.10", 10818, SocksLogin("guest", "pw")))
        val config = parse(CoreInbound.build(reality, plan, routing = rules(outside = listed)))
        val socks = config.getValue("inbounds").jsonArray.map { it.jsonObject }.filter { it.getValue("protocol").jsonPrimitive.content == "socks" }
        assertEquals(2, socks.size)
        assertEquals(1, socks.count { it.getValue("settings").jsonObject.containsKey("userCarriesSource") })
        assertTrue(socks.first { it["port"]?.jsonPrimitive?.content == "10810" }.getValue("settings").jsonObject.containsKey("userCarriesSource"))
    }

    @Test fun theKeysAreOnesTheCoreAccepts() {
        val text = CoreConfig.build(reality, login, rules(outside = listed))
        assertEquals(emptyList(), XrayRustSurface.violations(text))
    }

    @Test fun aFolderEntryKeepsItsSeparator() {
        val rule = parse(CoreConfig.build(reality, login, rules(outside = listed))).processRules().single()
        assertTrue(rule.getValue("process").jsonArray.map { it.jsonPrimitive.content }.last().endsWith("\\"))
    }
}
