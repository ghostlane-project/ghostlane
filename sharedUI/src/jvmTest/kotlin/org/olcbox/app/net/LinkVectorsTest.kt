package org.olcbox.app.net

import org.olcbox.app.crypt.CryptCodec
import org.olcbox.app.data.datasource.ListReader
import org.olcbox.app.data.device.asciiHeader
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.net.ImportLink.payloadOf
import org.olcbox.app.vpn.rooms.Crypt1RoomVector
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.boolean
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The vectors the CLI's link, list and crypt1 port is held to (`cli/crates/
 * gl-links`, Rust, run by rust-cli.yml), held here to the app's own code.
 *
 * `links.json` writes every case of the CLI's Go link tests: VLESS over TCP
 * and XHTTP, Reality keys and fingerprints, Hysteria2, olcRTC rooms and their
 * refusals, import links, the two normalizers and the country from a label.
 * `crypt1.json` writes blobs made from a fixed key, both accepted and refused,
 * that this codec and the Rust port both open. `lists.json` writes the body,
 * header, entry, selection and refusal cases of the Go list tests, with the
 * three subscription fixtures the entries are counted from.
 *
 * A vector file that no longer matches the app's parsers fails here. A stale
 * file also fails here and in Rust: `cli/crates/gl-links/vectors.sha256` lists
 * every file the vectors are, with its digest. The CLI's tests do not run on
 * a Kotlin change, so both sides hold the list to the files.
 */
class LinkVectorsTest {
    private val dir = File("src/commonTest/resources/vectors")
    private val digests = File("../cli/crates/gl-links/vectors.sha256")

    private fun read(name: String): JsonObject {
        val file = File(dir, name)
        assertTrue(file.isFile, "no ${file.path}")
        return Json.parseToJsonElement(file.readText()).jsonObject
    }

    private val links by lazy { read("links.json") }
    private val crypt1 by lazy { read("crypt1.json") }
    private val lists by lazy { read("lists.json") }

    private fun JsonObject.list(key: String): List<JsonObject> = getValue(key).jsonArray.map { it.jsonObject }
    private fun JsonObject.str(key: String): String = getValue(key).let {
        (it as? kotlinx.serialization.json.JsonPrimitive)?.content
            ?: error("$key is not text in $this")
    }
    private fun JsonObject.flag(key: String): Boolean = getValue(key).jsonPrimitive.boolean

    @Test fun everyGoLinkCaseHasAVector() {
        val names = links.list("cases").map { it.str("name") }.toSet()
        val expected = setOf(
            "reality-tcp-full", "reality-tcp-defaults", "xhttp-packet-up", "xhttp-tls-cdn",
            "xhttp-defaults", "label-plus-is-space", "security-none-plain",
            "allow-insecure-ordinary-tls", "keys-ignore-security-options", "security-silent-defaults",
            "refuse-grpc", "refuse-ws", "refuse-httpupgrade", "refuse-http", "refuse-h2",
            "refuse-no-userinfo", "refuse-no-port", "refuse-no-host", "refuse-bad-port", "refuse-not-vless",
            "slash-after-port", "refuse-path", "refuse-slash-no-port",
            "hy2-full", "hy2-pin-as-xray-writes-it", "hy2-insecure-no-obfs", "hy2-password-escaped", "hy2-refuse-no-password", "hy2-refuse-not-hy2",
            "hy2-slash-after-port", "hy2-no-port", "hy2-port-list", "hy2-ipv6-no-port",
            "hy2-refuse-path", "hy2-refuse-path-no-port", "hy2-refuse-bad-port-list",
            "hy2-gecko", "hy2-gecko-any-case", "hy2-gecko-no-password",
            "hy2-mport", "hy2-fm-hop", "hy2-fm-gecko-password-said-twice", "hy2-fm-older-hop", "hy2-fm-tcp-mask",
            "hy2-interval-without-end", "hy2-interval-past-the-core", "hy2-refuse-fm-mask", "refuse-fm-mask",
            "hy2-relay", "hy2-relay-salamander", "hy2-relay-percent", "hy2-relay-mport", "hy2-fm-relay",
            "hy2-fm-relay-and-hop", "hy2-refuse-relay-unknown", "hy2-refuse-relay-no-room",
            "hy2-refuse-relay-no-colon", "hy2-refuse-relay-empty", "hy2-refuse-relay-space",
            "hy2-refuse-relay-control", "hy2-refuse-relay-long", "hy2-refuse-fm-relay-turn",
            "xhttp-second-name", "refuse-websocket",
            "partner-telemost", "partner-wbstream", "partner-salutejazz", "partner-vkcalls",
            "partner-mtslink", "partner-dion", "partner-dion-slug", "partner-ktalk", "partner-vkteams",
            "partner-bitrix24", "proofkit-label", "no-label", "client-segment",
            "vp8-options", "vp8-prefixed-options", "refuse-not-olcrtc", "refuse-crypt1",
            "refuse-no-transport", "refuse-no-room", "refuse-no-key", "refuse-short-key",
            "refuse-unknown-carrier", "refuse-unknown-transport",
            "query-url", "add-path", "import-path", "plain-url", "olcrtc-unchanged",
            "providers", "transports", "labels",
        )
        assertEquals(emptySet<String>(), expected - names, "a Go link case is missing from links.json")
        assertEquals(192, names.count { !it.startsWith("envelope-") }, "the number of exported link cases")
    }

    /** A WireGuard link that is a `.conf` file in base64: null links are a line left as it is. */
    @Test fun everyWireGuardFileLinkIsReadAsTheVectorSays() {
        val cases = links.list("cases").filter { it.str("group") == "wg-file" }
        assertEquals(16, cases.size)
        for (vector in cases) {
            val repeated = (vector["repeat"] as? JsonPrimitive)?.content.orEmpty()
            val times = (vector["times"] as? JsonPrimitive)?.content?.toInt() ?: 0
            val line = vector.str("line") + repeated.repeat(times)
            assertEquals(vector.wantedLinks(), WgQuick.linksOfKey(line), vector.str("name"))
        }
    }

    /** A server a list writes twice is one row; two that differ on the wire are two. */
    @Test fun everyWireGuardListIsReadAsTheVectorSays() {
        val cases = links.list("cases").filter { it.str("group") == "wg-list" }
        assertEquals(15, cases.size)
        for (vector in cases) {
            val read = ListReader.read(vector.str("body"), subscriptionUrl = "https://list.example/s")
            assertEquals(vector.wantedLinks(), read?.bundle?.locations?.map { it.rawLink }, vector.str("name"))
        }
    }

    private fun JsonObject.wantedLinks(): List<String>? =
        (getValue("expect").jsonObject["links"] as? JsonArray)?.map { it.jsonPrimitive.content }

    @Test fun theAppsParserOpensEveryParsedShareLink() {
        for (vector in links.list("cases")) {
            val group = vector.str("group")
            if (group != "vless" && group != "hy2") continue
            if ("refusal" in vector.getValue("expect").jsonObject) continue
            assertNotNull(LinkParser.parse(vector.str("line")), vector.str("name"))
        }
    }

    /** The CLI's port reads a link's ports, disguise and masks as the app does: the vectors say both. */
    @Test fun theAppReadsHopsAndMasksAsTheVectorsSay() {
        for (vector in links.list("cases")) {
            val name = vector.str("name")
            val expect = (vector["expect"] as? JsonObject) ?: continue
            val refusal = (expect["refusal"] as? JsonPrimitive)?.content
            if (refusal != null && refusal.startsWith("the link")) {
                assertEquals(refusal, LinkParser.parse(vector.str("line"))?.unsupported, name)
            }
            if (vector.str("group") != "hy2" || "refusal" in expect) continue
            val spec = LinkParser.parse(vector.str("line")) as OutboundSpec.Hysteria2
            assertNull(spec.unsupported, name)
            assertEquals(expect.getValue("port").jsonPrimitive.content.toInt(), spec.port, name)
            assertEquals(expect.str("obfsPassword"), spec.obfsPassword.orEmpty(), name)
            assertEquals("gecko" in expect && expect.flag("gecko"), spec.gecko, name)
            val hop = (expect["hop"] as? JsonObject)?.let {
                PortHop(it.str("ports"), if ("interval" in it) it.str("interval") else null)
            }
            assertEquals(hop, spec.hop, name)
            val relay = (expect["relay"] as? JsonObject)?.let { Relay(it.str("service"), it.str("room")) }
            assertEquals(relay, spec.relay, name)
            val noise = (expect["noise"] as? JsonObject)?.let {
                UdpNoise(it.str("settings"), "beforeSalamander" in it && it.flag("beforeSalamander"))
            }
            assertEquals(noise, spec.noise, name)
            assertEquals((expect["verifyName"] as? JsonPrimitive)?.content, spec.verifyName, name)
        }
    }

    /** Nor are a VLESS link's further parameters the port's alone: the app reads what the vectors say. */
    @Test fun theAppReadsFurtherParametersAsTheVectorsSay() {
        for (vector in links.list("cases").filter { it.str("group") == "vless" }) {
            val name = vector.str("name")
            val expect = vector.getValue("expect").jsonObject
            if ("refusal" in expect) continue
            val spec = LinkParser.parse(vector.str("line")) as OutboundSpec.Vless
            fun said(key: String) = (expect[key] as? JsonPrimitive)?.content
            assertEquals(said("spiderX"), spec.spiderX, name)
            assertEquals(said("mldsa65Verify"), spec.mldsa65Verify, name)
            assertEquals(said("pin"), spec.pin, name)
            assertEquals(said("verifyName"), spec.verifyName, name)
            assertEquals(said("fragment"), spec.fragment, name)
            (expect["alpn"] as? JsonArray)?.let { alpn -> assertEquals(alpn.map { it.jsonPrimitive.content }, spec.alpn, name) }
            val disguise = (expect["disguise"] as? JsonObject)?.let { header ->
                HttpDisguise(
                    header.getValue("hosts").jsonArray.map { it.jsonPrimitive.content },
                    header.getValue("paths").jsonArray.map { it.jsonPrimitive.content },
                )
            }
            assertEquals(disguise, spec.disguise, name)
            val extra = ((expect["transport"] as? JsonObject)?.get("extra") as? JsonPrimitive)?.content
            assertEquals(extra, (spec.transport as? TransportSpec.Xhttp)?.extra, name)
        }
    }

    @Test fun importPayloadsAreTheApps() {
        for (vector in links.list("cases").filter { it.str("group") == "import" }) {
            val line = vector.str("line")
            val want = vector.getValue("expect").jsonObject.str("payload")
            if (want == line && !want.startsWith("ghostlane://")) {
                assertNull(payloadOf(line), vector.str("name"))
            } else {
                assertEquals(want, payloadOf(line), vector.str("name"))
            }
        }
    }

    /**
     * Lists that are whole configs of another client: the servers, names and
     * links the CLI makes of them too, and every link one the app's parser opens
     * under the name it was given.
     */
    @Test fun everyConfigIsReadAsTheLinksTheVectorSays() {
        val cases = read("configs.json").list("cases")
        assertEquals(65, cases.size)
        for (vector in cases) {
            val name = vector.str("name")
            val body = if ("text" in vector) vector.str("text") else vector.getValue("config").toString()
            val want = (vector.getValue("links") as? JsonArray)?.map { it.jsonPrimitive.content }
            assertEquals(want, ServerConfigs.linksOf(body), name)
            want.orEmpty().forEach { assertNotNull(LinkParser.parse(it), "$name: $it") }
        }
    }

    /** What went in comes out: the parser reads from a made link what the config said. */
    @Test fun aPasswordAndAPinSurviveTheLinkTheyAreWrittenIn() {
        fun of(case: String) = read("configs.json").list("cases").first { it.str("name") == case }
            .getValue("links").jsonArray.map { LinkParser.parse(it.jsonPrimitive.content) }
        val hysteria = of("xray-hysteria2").single() as OutboundSpec.Hysteria2
        assertEquals("user:p+w/d", hysteria.password)
        assertEquals("ob fs", hysteria.obfsPassword)
        assertEquals("AB:".repeat(31) + "AB", hysteria.certPinSha256)
        val (trojan, _, modern) = of("xray-trojan-and-shadowsocks")
        assertEquals("p@ss+w%rd", (trojan as OutboundSpec.Trojan).password)
        assertEquals("AAAA+/==:BBBB==", (modern as OutboundSpec.Shadowsocks).password)
        assertEquals("V \"one\"", of("xray-vmess").first()?.tag)
    }

    /**
     * The buttons other apps' pages carry, each around a list's address: the app
     * and the CLI take the address out alike, and leave alone what holds none.
     */
    @Test fun theAddressComesOutOfAnotherAppsLink() {
        val cases = links.list("cases").filter { it.str("group") == "envelope" }
        assertEquals(29, cases.size)
        for (vector in cases) {
            val want = vector.getValue("expect").jsonObject.str("payload")
            assertEquals(want, ImportLink.unwrap(vector.str("line")), vector.str("name"))
        }
    }

    @Test fun normalizersAndCountriesAreReadable() {
        for (vector in links.list("cases").filter { it.str("group") == "normalizers" }) {
            val expected = vector.getValue("expect").jsonObject
            assertTrue(expected.getValue("cases").jsonArray.isNotEmpty(), vector.str("name"))
            if (expected.str("function") == "normalizeProvider") {
                assertEquals("telemost", LocationConfig.normalizeProvider("yandex_telemost"))
                assertEquals("wbstream", LocationConfig.normalizeProvider("wildberries"))
                assertEquals("mtslink", LocationConfig.normalizeProvider("MTSLink"))
                assertEquals("dion", LocationConfig.normalizeProvider("DION"))
                assertEquals("ktalk", LocationConfig.normalizeProvider("KTALK"))
                assertEquals("vkteams", LocationConfig.normalizeProvider("MyTeam"))
                assertEquals("bitrix24", LocationConfig.normalizeProvider("Bitrix24"))
            }
        }
        val countries = links.list("cases").single { it.str("group") == "country" }
            .getValue("expect").jsonObject.getValue("cases").jsonArray
        assertEquals(9, countries.size)
    }

    @Test fun crypt1BlobsAreReadableByTheAppsCodec() {
        val cases = crypt1.list("cases")
        assertEquals(14, cases.size)
        val master = CryptCodec.decodeMaster(cases.first().str("master"))
        assertNotNull(master)
        val codec = CryptCodec(master)
        assertEquals("https://proofkit.org/sub/tok/unified", codec.decryptBody(cases.first().str("blob")))
        val link = cases.first { it.str("name") == "link-payload" }.str("blob")
        assertTrue(CryptCodec.isCryptLink("olcrtc://crypt1/$link"))
        for (case in cases.filter { it.flag("accept").not() }) {
            val caseMaster = CryptCodec.decodeMaster(case.str("master"))
            assertNotNull(caseMaster, case.str("name"))
            assertNull(CryptCodec(caseMaster).decryptBody(case.str("blob")), case.str("name"))
        }
    }

    @Test fun theRoomRefreshsEncryptedListIsTheVectorsTwoLinesCase() {
        val cases = crypt1.list("cases").associateBy { it.str("name") }
        val twoLines = cases.getValue("two-lines")
        assertEquals(twoLines.str("master"), Crypt1RoomVector.MASTER)
        assertEquals(twoLines.str("blob"), Crypt1RoomVector.BLOB)
        assertEquals(twoLines.str("plain"), Crypt1RoomVector.PLAIN)
        assertEquals(cases.getValue("wrong-key").str("master"), Crypt1RoomVector.OTHER_MASTER)
    }

    @Test fun everyFixtureEntryIsParsedByTheAppsLinkParser() {
        for (fixture in lists.list("fixtures")) {
            val path = File("../cli/testdata/links/" + fixture.str("name"))
            assertTrue(path.isFile, "no ${path.path}")
            val lines = path.readLines().filter { it.isNotBlank() }
            assertEquals(fixture.list("entries").size, lines.size, fixture.str("name"))
            for ((index, entry) in fixture.list("entries").withIndex()) {
                assertEquals(entry.str("raw"), lines[index], "${fixture.str("name")} line $index")
                if (entry.str("kind") == "vless" || entry.str("kind") == "hysteria2") {
                    assertNotNull(LinkParser.parse(lines[index]), "${fixture.str("name")} line $index")
                }
            }
        }
    }

    @Test fun asciiHeaderCasesAreTheApps() {
        for (vector in lists.list("cases").filter { it.str("group") == "ascii" }) {
            val expect = vector.getValue("expect").jsonObject
            assertEquals(expect.str("want"), asciiHeader(expect.str("input")), vector.str("name"))
        }
    }

    @Test fun headerRefusalCasesAreTheAppsFlagRule() {
        for (vector in lists.list("cases").filter { it.str("group") == "headers" && "refusal" in it.getValue("expect").jsonObject }) {
            val headers = vector.getValue("headers").jsonObject
            val max = headers.entries.firstOrNull { it.key.equals("x-hwid-max-devices-reached", true) }
                ?.value?.toString()?.trim('"')?.trim()
            val notSupported = headers.entries.firstOrNull { it.key.equals("x-hwid-not-supported", true) }
                ?.value?.toString()?.trim('"')?.trim()
            val got = when {
                max?.equals("true", true) == true -> "limit"
                notSupported?.equals("true", true) == true -> "no-device"
                else -> ""
            }
            assertEquals(vector.getValue("expect").jsonObject.str("refusal"), got, vector.str("name"))
        }
    }

    @Test fun aServersNameAndItsCaptionAreReadApart() {
        for (case in read("server-names.json").list("cases")) {
            val said = serverName(case.str("label"))
            val about = case.str("about")
            assertEquals(case.str("name"), said.name, about)
            assertEquals(case["caption"]?.jsonPrimitive?.content, said.caption, about)
        }
    }

    /**
     * What `vectors.sha256` beside the port has to read: the vector
     * files, by their path from the repository's root, in sha256sum's format,
     * sorted. Line ends are read as LF.
     */
    private fun listing(): String = listOf("configs.json", "links.json", "crypt1.json", "lists.json", "panel-answers.json", "seller-controls.json", "server-names.json")
        .map { "src/commonTest/resources/vectors/$it" }
        .sorted()
        .joinToString("") { path ->
            val bytes = File(path).readText().replace("\r\n", "\n").encodeToByteArray()
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            "$digest  sharedUI/$path\n"
        }

    @Test fun thePortsListOfDigestsIsTheVectorsAsTheyAre() {
        assertTrue(digests.isFile, "no ${digests.path}")
        val wanted = listing()
        assertEquals(wanted, digests.readText().replace("\r\n", "\n"), "write ${digests.path} anew; it should read:\n$wanted")
    }
}
