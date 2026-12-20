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

    @Test fun nothingListedWritesTheConfigAsBefore() {
        for (case in CoreFixtures.cases) {
            val spec = case.spec()
            assertEquals(
                CoreConfig.build(spec, login, Routing.Global),
                CoreConfig.build(spec, login, rules()),
                case.name
            )
            assertFalse("process" in CoreConfig.build(spec, login, rules()), case.name)
            assertFalse("userCarriesSource" in CoreConfig.build(spec, login, rules()), case.name)
        }
        val bypass = Routing.Rules("/unused", dns, Routing.Policy.Bypass("ru"))
        assertEquals(
            CoreConfig.build(reality, login, bypass, geodata = CoreFixtures.lists),
            CoreConfig.build(reality, login, bypass.copy(outsideApps = emptyList()), geodata = CoreFixtures.lists)
        )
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

    @Test fun aListAloneDoesNotMakeEverythingElseDirectOrChangeItsRoute() {
        val plain = parse(CoreConfig.build(reality, login, Routing.Global)).rules()
        val withList = parse(CoreConfig.build(reality, login, rules(outside = listed))).rules()
        // The list brings the direct DNS the rule's programs resolve with, one rule for it; nothing else is added.
        val dnsDirect = withList.filter { it["inboundTag"]?.toString() == "[\"dns-direct\"]" }
        assertEquals(1, dnsDirect.size)
        assertEquals(plain, withList.filterNot { "process" in it || it in dnsDirect }, "all other rules are what Global writes")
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
