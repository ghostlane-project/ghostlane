package org.olcbox.app.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.SubscriptionSettings
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The servers the iPhone's tunnel may go on with (lines.json), and that each of
 * them put in the place of the active line in core.json gives the core.json the
 * app would have written for it. The putting is SpareLines.swift's, held to the
 * same shapes by LineMoveTests.swift.
 */
class IosSpareLinesTest {
    private val login = IosCoreFixtures.login
    private val ask = SocksLogin("asks", "the-line")
    private val url = "https://lists.example/sub/aaa"

    private fun entry(id: String, name: String, link: String, list: String? = url): LocationEntry {
        val kind = when (LinkParser.parse(link)) {
            is OutboundSpec.Hysteria2 -> LocationKind.Hysteria2
            is OutboundSpec.Trojan -> LocationKind.Trojan
            is OutboundSpec.Shadowsocks -> LocationKind.Shadowsocks
            is OutboundSpec.Vmess -> LocationKind.Vmess
            is OutboundSpec.Socks -> LocationKind.Socks
            else -> LocationKind.Vless
        }
        return LocationEntry.from(id, LocationConfig(name = name, id = "x", kind = kind, rawLink = link), list)
    }

    private fun reality(host: String) = "vless://11111111-1111-1111-1111-111111111111@$host:443?security=reality&encryption=none" +
        "&pbk=${IosCoreFixtures.PUBLIC_KEY}&sid=ab12cd34&fp=chrome&sni=www.microsoft.com&flow=xtls-rprx-vision&type=tcp"

    private val hysteria = "hysteria2://PASSWORD123@hy.example.com:443?pinSHA256=${IosCoreFixtures.PIN}"

    private val active = entry("de-1", "DE via RU | 1", reality("203.0.113.1"))
    private val sibling = entry("de-1-hy", "DE via RU | 1 · Hysteria2", hysteria)
    private val otherExit = entry("de-2", "DE Direct | 1", reality("de.example.com"))
    private val otherCountry = entry("us-1", "US Direct | 1", reality("203.0.113.9"))
    private val otherList = entry("de-9", "DE Direct | 1", reality("203.0.113.8"), list = "https://lists.example/sub/bbb")
    private val room = LocationEntry.from("room", LocationConfig(name = "DE · olcRTC", id = "room", key = "k".repeat(64)), url)
    private val all = listOf(active, sibling, otherExit, otherCountry, otherList, room)

    private fun started(entry: LocationEntry) = assertIs<IosStart.Core>(IosCore.start(entry.location.normalized()), entry.storageId)

    private fun lines(active: LocationEntry, all: List<LocationEntry> = this.all, smart: Boolean = true): IosSpareLines? =
        IosSpareLines.of(active, started(active), LocationBundleV4(locations = all, settings = SubscriptionSettings(smartConnect = smart)), ask)
            ?.let { Json.decodeFromString<IosSpareLines>(it) }

    @Test fun theyAreTheListsOtherServersOfTheCountry() {
        val written = assertNotNull(lines(active))
        assertEquals("de-1", written.active.id)
        assertEquals(listOf("de-1-hy", "de-2"), written.others.map { it.id })
    }

    @Test fun aSessionThatStaysOnItsServerHasNone() {
        assertNull(lines(active, smart = false), "smart connect is off")
        assertNull(lines(otherCountry), "the only server of its country")
        assertNull(lines(entry("own", "DE", reality("203.0.113.1"), list = null)), "a server the user added")
        assertNull(lines(entry("so", "DE Proxy | 1", "socks5://user:pass@203.0.113.3:1080")), "a SOCKS5 proxy the user picked")
    }

    @Test fun oneTheCoreDoesNotTakeIsLeftOut() {
        val old = entry("de-3", "DE Old | 1", reality("203.0.113.4").replace("xtls-rprx-vision", "xtls-rprx-direct"))
        assertEquals(listOf("de-1-hy", "de-2"), lines(active, all + old)?.others?.map { it.id })
    }

    @Test fun aLongListIsCutToWhatALookHasTimeFor() {
        val many = (1..40).map { entry("many-$it", "DE Direct $it | 1", reality("203.0.113.$it")) }
        assertEquals(IosSpareLines.MAX_OTHERS, lines(active, listOf(active) + many)?.others?.size)
    }

    /**
     * The question goes by the line under every routing: under one that sends
     * the asked site straight out, the answer would come over a server that is
     * gone, and the session would stay on it.
     */
    @Test fun theServerIsAskedByTheLineWhateverTheRoutingSays() {
        val written = assertNotNull(lines(active))
        assertEquals(IosSpareLines.Ask("asks", "the-line"), written.ask)
        for (policy in listOf(Routing.Policy.Tunnel, Routing.Policy.Bypass("ru"), Routing.Policy.BlockedOnly)) {
            val routing = Routing.Rules("/unused", DirectDns.Placeholder, policy, CustomRules.of(listOf("gstatic.com"), emptyList()))
            fun core(lineLogin: SocksLogin?) = Json.parseToJsonElement(
                XrayConfig.buildIosCore(started(active).spec, login, routing, IosCoreFixtures.lists, refilterDat = true, lineLogin = lineLogin)
            ).jsonObject
            fun JsonObject.rules() = getValue("routing").jsonObject.getValue("rules").jsonArray
            fun JsonObject.accounts() = getValue("inbounds").jsonArray.single().jsonObject
                .getValue("settings").jsonObject.getValue("accounts").jsonArray.map { it.jsonObject.getValue("user").jsonPrimitive.content }
            val with = core(ask)
            val without = core(null)
            assertEquals(Json.parseToJsonElement("""{"type":"field","user":["asks"],"outboundTag":"out"}"""), with.rules().first(), "$policy")
            assertEquals(without.rules(), JsonArray(with.rules().drop(1)), "$policy")
            // hev's own login stays the first, which is the one the extension reads back.
            assertEquals(listOf(login.username, "asks"), with.accounts())
            assertEquals(listOf(login.username), without.accounts())
        }
    }

    /** What SpareLines.swift does with the texts. */
    private fun put(written: String, active: IosSpareLines.Line, line: IosSpareLines.Line, case: String): String {
        assertTrue(written.startsWith(active.head), case)
        assertEquals(2, written.split(active.outbound).size, "$case: the active line's outbound stands in core.json once")
        return line.head + written.removePrefix(active.head).replace(active.outbound, line.outbound)
    }

    /** [link] dialling an address of the documentation range, however its scheme writes it. */
    @OptIn(ExperimentalEncodingApi::class)
    private fun awayFromLoopback(link: String): String {
        fun moved(text: String) = text.replace("127.0.0.1", "203.0.113.20")
        if ('@' in link) return moved(link)
        val scheme = link.substringBefore("://")
        val body = link.substringAfter("://").substringBefore('#').substringBefore('?')
        val base64 = Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
        val written = base64.encode(moved(base64.decode(body).decodeToString()).encodeToByteArray())
        return "$scheme://$written" + link.substringAfter(body)
    }

    @Test fun everyLineInThePlaceOfEveryOtherGivesItsOwnCoreJson() {
        val routing = Routing.Rules(
            "/unused", DirectDns.Placeholder, Routing.Policy.Bypass("ru"),
            CustomRules.of(listOf("bank.example"), listOf("news.example"))
        )
        fun core(entry: LocationEntry) = started(entry).let {
            IosCore.handOver(it, XrayConfig.buildIosCore(it.spec, login, routing, IosCoreFixtures.lists, lineLogin = ask))
        }
        val kinds = IosCoreLine.entries.mapNotNull { line ->
            // The fixtures dial loopback, and a session is moved to no such line.
            entry("line-${line.slug}", "DE ${line.slug} | 1", awayFromLoopback(IosCoreFixtures.link(line)))
                .takeIf { it.location.kind != LocationKind.Socks && IosCore.start(it.location.normalized()) is IosStart.Core }
        } + listOf(sibling, otherExit)
        assertTrue(kinds.size > 10, "only ${kinds.size} lines")
        for (from in kinds) {
            for (to in kinds.filter { it != from }) {
                val case = "${from.storageId} to ${to.storageId}"
                val written = assertNotNull(lines(from, listOf(from, to)), case)
                assertEquals(core(to), put(core(from), written.active, written.others.single(), case), case)
            }
        }
    }
}
