package org.olcbox.app.vpn.olc

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.data.model.LocationConfig
import java.security.SecureRandom
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The external line's start, the parts that need no library: when the line is
 * the module's, the config of the start, the login and the protect answers.
 *
 * ai-generated: the whole file.
 */
class ExternalLineTest {

    @AfterTest
    fun takeTheModuleAway() {
        ExternalModule.install(null)
    }

    @Test
    fun aLineIsTheModulesOnlyWithAProbeThatAcceptsItsProvider() {
        val room = LocationConfig("Example", "room-1", "a".repeat(64), "example").normalized()
        assertFalse(OlcSession.external(room))
        ExternalModule.install(ExternalModuleProbe { false })
        assertFalse(OlcSession.external(room))
        assertTrue(OlcSession.refusal(room) != null)
        ExternalModule.install(ExternalModuleProbe { it == "example" })
        assertTrue(OlcSession.external(room))
        assertEquals(null, OlcSession.refusal(room))
        val other = LocationConfig("Other", "room-1", "a".repeat(64), "other").normalized()
        assertFalse(OlcSession.external(other))
    }

    @Test
    fun theConfigCarriesTheLinePortLoginDirectoryAndDns() {
        val json = ExternalLine.configJson(
            provider = "example", transport = "t", room = "r", key = "k",
            socksPort = 1080, socksUser = "u", socksPass = "p", stateDir = "/data/ext-module",
            dns = listOf("192.0.2.1", "2001:db8::1")
        )
        val root = Json.parseToJsonElement(json).jsonObject
        assertEquals(
            setOf("dns", "line", "socks_pass", "socks_port", "socks_user", "state_dir"),
            root.keys
        )
        val line = root.getValue("line").jsonObject
        assertEquals(mapOf("provider" to "example", "transport" to "t", "room" to "r", "key" to "k"),
            line.mapValues { it.value.jsonPrimitive.content })
        assertEquals(1080, root.getValue("socks_port").jsonPrimitive.content.toInt())
        assertEquals("u", root.getValue("socks_user").jsonPrimitive.content)
        assertEquals("p", root.getValue("socks_pass").jsonPrimitive.content)
        assertEquals("/data/ext-module", root.getValue("state_dir").jsonPrimitive.content)
        assertEquals(listOf("192.0.2.1", "2001:db8::1"), root.getValue("dns").jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun theConfigLeavesDnsOutWhenNoneIsKnown() {
        val none = ExternalLine.configJson("example", "t", "r", "k", 1, "u", "p", "/d")
        assertFalse("dns" in Json.parseToJsonElement(none).jsonObject)
        val names = ExternalLine.configJson("example", "t", "r", "k", 1, "u", "p", "/d", listOf("resolver.example", ""))
        assertFalse("dns" in Json.parseToJsonElement(names).jsonObject)
    }

    @Test
    fun onlyAddressLiteralsArePassedAsDns() {
        assertEquals(
            listOf("192.0.2.1", "fe80::1", "2001:db8::53", "::1", "::ffff:192.0.2.9"),
            ExternalLine.dnsServers(
                listOf(" 192.0.2.1 ", "192.0.2.1", "fe80::1%wlan0", "2001:db8::53", "::1", "::ffff:192.0.2.9",
                    "256.1.1.1", "1.2.3", "host", "1:2:3:4:5:6:7:8:9", "12345::1", ":::")
            )
        )
        assertEquals(listOf("1:2:3:4:5:6:7:8"), ExternalLine.dnsServers(listOf("1:2:3:4:5:6:7:8")))
    }

    @Test
    fun theProtectCallbackAnswersZeroToUseTheSocketAndAnythingElseToRefuseIt() {
        assertEquals(0, ExternalLine.protectAnswer(true))
        assertNotEquals(0, ExternalLine.protectAnswer(false))
    }

    @Test
    fun aFreshLoginIsHexInsideTheSlotsLength() {
        val random = SecureRandom()
        val (user, pass) = ExternalLine.freshLogin { random.nextInt(256) }
        for (part in listOf(user, pass)) {
            assertEquals(32, part.length)
            assertTrue(part.all { it in "0123456789abcdef" })
        }
        assertNotEquals(user, pass)
        assertEquals("000f10ff".repeat(4), ExternalLine.freshLogin(sequenceOf(0, 15, 16, 255).repeating()).first)
    }

    private fun Sequence<Int>.repeating(): () -> Int {
        val values = toList()
        var i = 0
        return { values[i++ % values.size] }
    }
}
