package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupRule
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.RuleSet
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.data.model.SetBehavior
import org.olcbox.app.data.model.SetFormat
import org.olcbox.app.data.sets.ListSetsReady
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.SetEntry
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** core.json of a session with groups on the iPhone, held to its fixture. */
class IosGroupsTest {
    private val login = SocksLogin("tunnel", "made-up")

    private fun spec(link: String) = requireNotNull(LinkParser.parse(link))

    private val group = ServerGroup(
        "Main", GroupKind.SELECT, listOf(GroupTarget.Server("Berlin"), GroupTarget.Server("Amsterdam")), "Berlin",
    )

    private val launch = GroupsLaunch(
        url = "https://list.example.com/sub",
        label = "Example",
        groups = ListGroups(
            groups = listOf(group),
            rules = listOf(
                GroupRule(GroupTarget.Group("Main"), sets = listOf("video")),
                GroupRule(GroupTarget.Group("Main"), names = listOf("geosite:search")),
                GroupRule(GroupTarget.Direct(), names = listOf("domain:bank.example.com")),
                GroupRule(GroupTarget.Direct(), programs = listOf("game")),
            ),
            sets = listOf(RuleSet("video", SetBehavior.DOMAIN, SetFormat.MRS, "https://sets.example.com/v")),
            rest = GroupTarget.Group("Main"),
        ),
        servers = mapOf(
            "Berlin" to spec("trojan://made-up@203.0.113.1:443?sni=b.example.com#b"),
            "Amsterdam" to spec("trojan://made-up@ams.example.com:443#a"),
        ),
        choices = emptyMap(),
        sets = ListSetsReady(
            sets = mapOf("video" to SetEntry(names = "list-sets.dat:c0", addresses = null, rest = emptyList(), resolve = false, leftOut = 0)),
            geo = mapOf("geosite:search" to "list-geo.dat:c1"),
        ),
    )

    private fun session() = IosGroups.session(launch, Routing.Global, login, verboseLogs = false)

    @Test fun theTextIsTheFixtures() {
        val written = session().config
        val fixture = File("src/jvmTest/resources/groups/ios-session.json")
        assertTrue(fixture.isFile, written)
        assertEquals(fixture.readText().trim(), written)
    }

    @Test fun theCoreServesTheTunAndAsksThePlaceholders() {
        val session = session()
        val text = session.config
        // No program is the phone's to name, and it is counted as left out.
        assertFalse("\"process\"" in text)
        assertTrue(session.leftOut.isNotEmpty(), session.leftOut.toString())
        // The extension fills the network's resolvers in; no server is pinned and none looked up here.
        assertTrue(DirectDns.Placeholder.let { "198.51.100.53" in text && "198.51.100.55" in text })
        assertFalse(IosCore.HOST_PIN_PLACEHOLDER in text)
        assertTrue("ams.example.com" in text)
        assertTrue("ext:list-sets.dat:c0" in text)
        assertTrue("ext:list-geo.dat:c1" in text)
        assertTrue("domain:bank.example.com" in text)
        val inbounds = (Json.parseToJsonElement(text).jsonObject.getValue("inbounds") as JsonArray).map { it as JsonObject }
        assertEquals(listOf("socks", "tun"), inbounds.map { it.word("protocol") })
        assertEquals(XrayConfig.XRAY_SOCKS_PORT.toString(), inbounds.first().word("port"))
    }

    private fun JsonObject.word(name: String) = (this[name] as JsonElement? as? JsonPrimitive)?.content
}
