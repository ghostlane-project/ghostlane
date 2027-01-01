package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.sets.EngineSetsConverter
import org.olcbox.app.data.sets.FileProviderSetsStore
import org.olcbox.app.data.sets.ListGroupsKeeper
import org.olcbox.app.data.sets.ListSetsKeeper
import org.olcbox.app.data.sets.SetsConverter
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.Routing
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.core.CoreLines
import org.olcbox.app.net.core.CoreRegistry
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.groupsLaunch
import org.olcbox.app.vpn.desktop.engine.LineRequest
import org.olcbox.app.vpn.desktop.engine.host.HostSession
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * JVM-only: the app's half of the run that holds this commit against real
 * panels (`scripts/panels/lab.py`, the workflow `panels.yml`).
 *
 * The driver starts the panels and writes `build/panels/lab.json`: the address
 * of each list, and the device it is asked for from. This test adds each one as
 * a person does ([LocationsRepositoryImpl.importReport], over the app's own HTTP
 * client), and writes down what the app made of it into `build/panels/seen.json`,
 * with the config the core would be started from for every server beside it,
 * `<n>.core.json`. For a list that goes by its rules it writes the groups too,
 * what was left out, and the one config of the whole session in `g<n>/`, where
 * the list's sets are put: downloaded by the app's keeper, and made into a file
 * by the program `GHOSTLANE_SETS_ENGINE` names (without it their rules are
 * missing from the session). Whether that is what the panel was told, and whether a page
 * comes through each server, is the driver's to say.
 *
 * Where no driver wrote a lab (every other Gradle run) only the writer is
 * tested, on an answer of its own. No link, address or word of a list is ever
 * printed: one of the lists is a working subscription.
 */
class LivePanelsTest {
    private class Source(var stored: LocationBundleV4? = null) : LocationsDataSource {
        override suspend fun loadLocationBundle(): LocationBundleV4? = stored
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) {
            stored = bundle
        }
        override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
        override suspend fun loadLegacyActiveLocationId(): String? = null
    }

    private class Identity(private val id: String) : DeviceIdentityProvider {
        override suspend fun hwid(): String = id
    }

    private val login = SocksLogin("panels-lab", "0123456789abcdef0123456789abcdef")

    /** Adds the list at [address] from [device] and tells what came of it; the configs go to [out], numbered from [first]. */
    private suspend fun read(address: String, device: String, client: HttpClient, out: File, first: Int): JsonObject =
        read(address, device, client, out, first) { runCatching { InetAddress.getByName(it).hostAddress }.getOrNull() }

    private suspend fun read(
        address: String,
        device: String,
        client: HttpClient,
        out: File,
        first: Int,
        lookup: (String) -> String?,
    ): JsonObject {
        val source = Source()
        val folder = File(out, "g$first")
        val store = FileProviderSetsStore(File(folder, "kept"), folder)
        val repository = LocationsRepositoryImpl(source, client, Identity(device), listGroups = ListGroupsKeeper(store))
        val report = repository.importReport(address)
        val bundle = source.stored
        val refused = bundle?.refusedLists.orEmpty().firstOrNull()
        val servers = bundle?.locations.orEmpty().mapIndexed { index, server -> read(server, out, first + index) }
        val said = bundle?.locations.orEmpty().firstNotNullOfOrNull { it.metadata?.subscription } ?: refused?.subscription
        val launch = bundle?.let { repository.groupsLaunch(it) }
        val session = launch?.let { session(it, store, out, first, first + servers.size, lookup) }
        return buildJsonObject {
            put("imported", report.imported)
            put("failure", report.failure?.let { "${it.error::class.simpleName} ${it.statusCode ?: ""}".trim() })
            put("refused", report.refused?.refusal?.name)
            putJsonObject("leftOut") {
                put("notSupported", report.refusedLines.notSupported)
                put("damaged", report.refusedLines.damaged)
                put("thisDevice", report.refusedLines.thisDevice)
            }
            putJsonObject("says") {
                put("name", said?.name)
                put("used", said?.used)
                put("available", said?.available)
                put("expires", said?.expiresAtEpochMs?.div(1000))
                put("interval", said?.updateIntervalHours)
                put("support", said?.supportUrl)
                put("page", said?.webPageUrl)
                put("announce", said?.announce)
            }
            put("servers", JsonArray(servers))
            if (launch != null) {
                put("groups", groups(launch))
                put("groupsLeftOut", counts(launch.groups.leftOut))
                session?.let { put("session", it) }
            }
        }
    }

    private fun groups(launch: GroupsLaunch) = buildJsonArray {
        for (group in launch.groups.groups) {
            addJsonObject {
                put("name", group.name)
                put("kind", group.kind.name)
                put("members", buildJsonArray {
                    for (member in group.members) {
                        addJsonObject {
                            put("to", when (member) {
                                is GroupTarget.Server -> "server"
                                is GroupTarget.Group -> "group"
                                is GroupTarget.Direct -> "direct"
                                is GroupTarget.Block -> "block"
                            })
                            put("name", member.name)
                        }
                    }
                })
            }
        }
    }

    private fun counts(of: Map<String, Int>) = JsonObject(of.mapValues { JsonPrimitive(it.value) })

    /**
     * The config the desktop app starts its engine with for the whole list, written to `g<first>/<number>.core.json`.
     * The core asks for its servers' names itself and the lab's are known to this machine alone, so they are
     * written into the config's `dns.hosts`.
     */
    private suspend fun session(
        launch: GroupsLaunch,
        store: FileProviderSetsStore,
        out: File,
        first: Int,
        number: Int,
        lookup: (String) -> String?,
    ): JsonObject {
        val engine = System.getenv("GHOSTLANE_SETS_ENGINE")?.takeIf { File(it).canExecute() }
        val converter = engine?.let { path -> EngineSetsConverter { Path.of(path) } } ?: SetsConverter { false }
        val keeper = ListSetsKeeper(store, converter)
        keeper.keep(launch.url, launch.groups)
        val ready = keeper.ready(launch.url, launch.groups)
        val port = FIRST_PORT + number
        return runCatching {
            val spec = launch.servers.values.first()
            val request = LineRequest(
                spec = spec, kind = "", port = port, routing = Routing.Global, verboseLogs = false, login = login,
                serverResolver = null, autoDetectInterface = false, bindInterface = null, anotherPort = { it + 1 },
                groups = launch.with(ready),
            )
            val line = HostSession.line(request, { host, _, _ -> InetAddress.getByName(host).hostAddress }) { null }
            val hosts = launch.servers.values.map { it.host }.distinct().mapNotNull { host ->
                lookup(host)?.takeIf { it != host }?.let { host to JsonPrimitive(it) }
            }.toMap()
            val config = Json.parseToJsonElement(line.core).jsonObject
            val dns = JsonObject(config.getValue("dns").jsonObject + ("hosts" to JsonObject(hosts)))
            File(out, "g$first").mkdirs()
            File(out, "g$first/$number.core.json").writeText(JsonObject(config + ("dns" to dns)).toString())
            buildJsonObject {
                put("config", "g$first/$number.core.json")
                put("port", port)
                put("converter", engine != null)
                put("sets", ready.sets.size)
                put("leftOut", counts(requireNotNull(line.groups).leftOut))
            }
        }.getOrElse { buildJsonObject { put("refusal", it.message) } }
    }

    /** What the desktop app starts its engine with for [server], a name of the server's resolved as the app resolves it. */
    private suspend fun read(server: LocationEntry, out: File, number: Int): JsonObject = buildJsonObject {
        put("name", server.name)
        val link = server.rawLink
        if (link == null) {
            put("scheme", "olcrtc")
            return@buildJsonObject
        }
        put("scheme", link.substringBefore("://"))
        val spec = LinkParser.parse(link)
        if (spec == null) {
            put("refusal", "the app reads no link in it")
            return@buildJsonObject
        }
        CoreLines.of(spec)?.let { kind ->
            put("kind", CoreRegistry.name(kind))
            put("shape", kind.shape(spec))
        }
        val request = LineRequest(
            spec = spec, kind = "", port = FIRST_PORT + number, routing = Routing.Global, verboseLogs = false, login = login,
            serverResolver = null, autoDetectInterface = false, bindInterface = null, anotherPort = { it + 1 },
        )
        runCatching { HostSession.line(request, { host, _, _ -> InetAddress.getByName(host).hostAddress }) { null } }
            .onFailure { put("refusal", it.message) }
            .onSuccess { line ->
                File(out, "$number.core.json").writeText(line.core)
                put("config", "$number.core.json")
                put("port", request.port)
            }
    }

    private fun JsonElement.text(key: String): String = jsonObject.getValue(key).jsonPrimitive.content

    @Test
    fun everyListOfTheLabIsReadAndWrittenDown() = runBlocking {
        val lab = File(LAB, "lab.json")
        if (!lab.exists()) return@runBlocking
        val client = createProxyHttpClient()
        var number = 0
        val seen = buildJsonArray {
            for (panel in Json.parseToJsonElement(lab.readText()).jsonObject.getValue("panels").jsonArray) {
                for (list in panel.jsonObject.getValue("lists").jsonArray) {
                    val read = read(list.text("add"), list.text("device"), client, LAB, number)
                    number += read.getValue("servers").jsonArray.size + if ("session" in read) 1 else 0
                    addJsonObject {
                        put("panel", panel.text("panel"))
                        put("list", list.text("id"))
                        read.forEach { (key, value) -> put(key, value) }
                    }
                }
            }
        }
        File(LAB, "seen.json").writeText(seen.toString())
        assertTrue(seen.isNotEmpty(), "the lab names no list")
    }

    @Test
    fun whatTheAppReadIsWrittenDownServerByServer() = runBlocking {
        val lines = listOf(
            "vless://00000000-0000-4000-8000-000000000001@203.0.113.9:443?type=tcp&security=reality&pbk=N12nYnvs5b-VDrVPTmeRlr1mY7RCMH2spYZZ5ZBlYnc&sni=b.example&fp=chrome&flow=xtls-rprx-vision#One",
            "juicity://00000000-0000-4000-8000-000000000001:secret@a.example:443#Two",
        )
        val engine = MockEngine {
            respond(
                lines.joinToString("\n"), HttpStatusCode.OK,
                headersOf(
                    "profile-title" to listOf("Lab"),
                    "subscription-userinfo" to listOf("upload=0; download=0; total=107374182400; expire=1830297600"),
                )
            )
        }
        val out = Files.createTempDirectory("live-panels").toFile().also { it.deleteOnExit() }
        val read = read("https://panel.example/sub/lab", "phone", HttpClient(engine), out, 7)
        val server = read.getValue("servers").jsonArray.single()
        assertEquals(null, server.jsonObject["refusal"])
        assertEquals("One", server.text("name"))
        assertEquals("vless", server.text("scheme"))
        assertEquals("7.core.json", server.text("config"))
        assertEquals(FIRST_PORT + 7, server.jsonObject.getValue("port").jsonPrimitive.int)
        assertTrue("outbounds" in Json.parseToJsonElement(File(out, "7.core.json").readText()).jsonObject)
        assertEquals("1", read.getValue("leftOut").text("notSupported"))
        assertEquals("Lab", read.getValue("says").text("name"))
        assertEquals("1830297600", read.getValue("says").text("expires"))
        assertTrue(out.deleteRecursively())
    }

    @Test
    fun aListThatGoesByItsRulesIsWrittenWithItsGroupsAndItsSession() = runBlocking {
        val list = """
            proxies:
              - {name: "One", type: trojan, server: 203.0.113.9, port: 443, password: made-up}
              - {name: "Two", type: trojan, server: 203.0.113.10, port: 443, password: made-up, sni: b.example}
            proxy-groups:
              - {name: Main, type: select, proxies: [Fast, DIRECT]}
              - {name: Fast, type: url-test, proxies: [One, Two]}
            rules:
              - DOMAIN-SUFFIX,video.example.com,Fast
              - MATCH,Main
        """.trimIndent()
        val out = Files.createTempDirectory("live-panels").toFile().also { it.deleteOnExit() }
        val engine = MockEngine { respond(list, HttpStatusCode.OK) }
        // A made-up address for each, so the names the config is to know are known.
        val read = read("https://panel.example/sub/lab?format=clash", "phone", HttpClient(engine), out, 3) { "198.51.100.1" }
        val groups = read.getValue("groups").jsonArray
        assertEquals(listOf("Main", "Fast"), groups.map { it.text("name") })
        assertEquals("FASTEST", groups[1].text("kind"))
        val session = read.getValue("session").jsonObject
        assertEquals(null, session["refusal"])
        assertEquals("g3/5.core.json", session.text("config"))
        assertEquals(FIRST_PORT + 5, session.getValue("port").jsonPrimitive.int)
        val config = Json.parseToJsonElement(File(out, "g3/5.core.json").readText()).jsonObject
        assertEquals(setOf("203.0.113.9", "203.0.113.10"), config.getValue("dns").jsonObject.getValue("hosts").jsonObject.keys)
        assertTrue(out.deleteRecursively())
    }

    private companion object {
        /** Where the driver writes the lab and reads what the app made of it, from the module's directory. */
        val LAB = File("build/panels")
        const val FIRST_PORT = 31000
    }
}
