package org.olcbox.app.net.core

import org.junit.Assume
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.olcbox.app.data.datasource.readClashGroups
import org.olcbox.app.data.model.GroupCheck
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupRule
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.data.model.Road
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.RuleSet
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.data.model.SetBehavior
import org.olcbox.app.data.model.SetFormat
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import kotlinx.io.Buffer
import kotlinx.io.buffered
import org.olcbox.app.data.sets.EngineSetsConverter
import org.olcbox.app.data.sets.FetchedSet
import org.olcbox.app.data.sets.FileProviderSetsStore
import org.olcbox.app.data.sets.GeoAnswer
import org.olcbox.app.data.sets.GeoFiles
import org.olcbox.app.data.sets.GeoFixtures
import org.olcbox.app.data.sets.GeoRecordSink
import org.olcbox.app.data.sets.ListSetsKeeper
import org.olcbox.app.net.CustomRules
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.ListedSets
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.ready
import org.olcbox.app.net.toRules
import org.olcbox.app.net.services.ServicesPlan
import org.olcbox.app.vpn.desktop.engine.host.HostGroupsCore
import org.olcbox.app.vpn.desktop.engine.host.HostProcess
import org.olcbox.app.vpn.desktop.engine.host.HostSession
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The configs [CoreGroups] writes, given to the real engine: the program
 * `GHOSTLANE_GROUPS_ENGINE` names (skipped without it). The servers are three
 * SOCKS5 servers of the test that note what they are asked and answer by
 * themselves, and the resolver of direct names is the test's too, so nothing
 * leaves this machine.
 */
class CoreGroupsEngineTest {
    private lateinit var program: File
    private lateinit var folder: File
    private val closing = mutableListOf<AutoCloseable>()

    @BeforeTest
    fun onlyWithAnEngine() {
        val path = System.getenv("GHOSTLANE_GROUPS_ENGINE")
        Assume.assumeTrue("set GHOSTLANE_GROUPS_ENGINE", !path.isNullOrBlank() && File(path).canExecute())
        program = File(path!!)
        folder = Files.createTempDirectory("groups-engine").toFile()
    }

    @AfterTest
    fun clean() {
        closing.asReversed().forEach { runCatching { it.close() } }
        if (::folder.isInitialized) folder.deleteRecursively()
    }

    private val login = SocksLogin("tunnel", "made-up")
    private val lineLogin = SocksLogin("line", "made-up")

    // Every form the app writes, asked about at once.

    private fun session(core: String, geodata: File?): File {
        val file = Files.createTempFile(
            folder.toPath(), "session", ".json", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
        ).toFile()
        val dir = geodata?.let { ""","geodata_dir":"${it.absolutePath}"""" }.orEmpty()
        file.writeText("""{"version":1,"core":$core$dir}""")
        return file
    }

    private fun accepted(core: String, geodata: File? = null) {
        val process = ProcessBuilder(program.absolutePath, "check-config", "--session", session(core, geodata).absolutePath)
            .redirectErrorStream(true).start()
        val said = process.inputStream.bufferedReader().readText()
        assertTrue(process.waitFor(30, TimeUnit.SECONDS), "check-config did not end")
        assertEquals(0, process.exitValue(), "$said\n$core")
    }

    private fun geodata(): File {
        val bytes = GeoFixtures.sites("C0", GeoFixtures.Name(2, "example.com")) + GeoFixtures.addresses("C1", "203.0.113.0" to 24L)
        return folder.resolve("geo").apply { mkdirs(); resolve(ListedSets.FILE).writeBytes(bytes) }
    }

    @Test
    fun everyKindOfRuleAndGroupIsAccepted() {
        val proxy = "{name: A, type: trojan, server: a.example.com, port: 443, password: made-up}"
        val patterns = listOf(
            "^a\\.b$", "\\d{1,3}", "^(\\d{1,3}\\.){3}\\d{1,3}$", "[a-z0-9_-]+\\.x", "(?i)a(?:b|c)*?", "(?<n>a)", "a\\/b", "[^.]+$",
            "\\bx\\B", "\\Aa\\z", "[\\w.-]", "[\\w-]+", "\\w{90}", "[^a-z]{1,40}", "a{2,}", "(?s).", "(?-i)A", "[:alpha]", "x}", "\\ \\#\\~",
            "\\W\\S\\D\\s\\n\\r\\t\\f", "^.*\\.(xn--p1ai|ru)$", "a|", "()", "[$.|?*+(){}]", "(?i)^ads?[0-9]*\\."
        )
        val rules = listOf(
            "DOMAIN,a.example.com,F", "DOMAIN-SUFFIX,пример.example,G", "DOMAIN-KEYWORD,tube,H", "DOMAIN-WILDCARD,a?.*.example.com,I",
            "IP-CIDR,203.0.113.0/24,DIRECT,no-resolve", "IP-CIDR6,2001:db8::/32,REJECT", "GEOIP,LAN,DIRECT", "GEOIP,zz,DIRECT",
            "GEOSITE,video,F", "DST-PORT,80/443/1000-2000,G", "SRC-PORT,5000,H", "NETWORK,udp,I",
            "PROCESS-NAME,app.exe,F", "PROCESS-PATH,C:\\a (x86)\\b.exe,F", "PROCESS-NAME-REGEX,(?i).*chat.*,F",
            "PROCESS-PATH-REGEX,^/opt/[a-z]{1,3}/,F", "PROCESS-NAME-WILDCARD,*gram?,F", "PROCESS-PATH-WILDCARD,/usr/*/x,F",
            "AND,((NETWORK,udp),(DST-PORT,443)),REJECT-DROP", "OR,((DOMAIN,o.example.com),(DST-PORT,5223)),G",
            "RULE-SET,names,F", "RULE-SET,nets,G,no-resolve", "AND,((RULE-SET,nets),(NETWORK,udp)),H", "RULE-SET,inline,I"
        ) + patterns.map { "DOMAIN-REGEX,$it,F" } + "MATCH,F"
        val yaml = "proxies:\n  - $proxy\nproxy-groups:\n" +
            "  - {name: F, type: url-test, proxies: [A, DIRECT], expected-status: '200/204/300-399', tolerance: 20}\n" +
            "  - {name: G, type: fallback, proxies: [F, REJECT], url: 'http://c.example.com:8080/x?y=1', interval: 1, timeout: 999999}\n" +
            "  - {name: H, type: load-balance, proxies: [A, G]}\n  - {name: I, type: load-balance, strategy: round-robin, proxies: [H]}\n" +
            "rule-providers:\n  names: {type: http, behavior: domain, url: 'https://s.example.com/n'}\n" +
            "  nets: {type: http, behavior: ipcidr, url: 'https://s.example.com/a'}\n" +
            "  inline: {type: inline, behavior: domain, payload: ['+.x.example.com', '.y.example.com', '*.z.example.com', '+.a.*.b', 'w']}\n" +
            "rules:\n" + rules.joinToString("\n") { "  - '${it.replace("'", "''")}'" }
        val groups = requireNotNull(readClashGroups(yaml, setOf("A")))
        assertEquals(emptyMap(), groups.leftOut)
        val geo = geodata()
        for (programs in ProgramSupport.entries) {
            val input = GroupsInput(
                groups, mapOf("A" to spec("trojan://made-up@a.example.com:443#a")), CoreDns.directResolvers(
                    org.olcbox.app.net.DirectDns.Placeholder
                ), programs, 100,
                custom = CustomRules.of(listOf("d.example.com", "10.1.0.0/16"), listOf("t.example.com", "2001:db8:1::/48")),
                outsideApps = listOf("C:\\a\\b.exe"), sets = mapOf("names" to SetEntry(names = "listed.dat:c0"), "nets" to SetEntry(addresses = "listed.dat:c1")),
                geo = mapOf("geosite:video" to "listed.dat:c0", "geoip:zz" to "listed.dat:c1")
            )
            accepted(CoreConfig.groups(input, login, lineLogin = lineLogin, servesTunnel = true).config, geo)
            accepted(CoreConfig.groups(input, login).config, geo)
        }
    }

    @Test
    fun everyKindOfServerByNameIsAccepted() {
        val literal = CoreFixtures.cases.associate { it.name to it.spec() }
        // The same lines with a hostname for a server, which only a groups session writes.
        val named = CoreFixtures.cases.withIndex().associate { (at, case) ->
            case.name to requireNotNull(CoreLines.of(case.spec())).pinHost(case.spec(), "s$at.groups.test")
        }
        for (all in listOf(literal, named)) {
            val group = ServerGroup("All", GroupKind.SELECT, all.keys.map { GroupTarget.Server(it) }, all.keys.first())
            val rules = listOf(GroupRule(GroupTarget.Group("All"), names = listOf("full:a.example.com")))
            val input = GroupsInput(
                ListGroups(listOf(group), rules, rest = GroupTarget.Group("All")), all, listOf("192.0.2.53"), ProgramSupport.NONE, 500
            )
            val written = CoreConfig.groups(input, login)
            assertEquals(emptyMap(), written.leftOut.filterKeys { it != "server" })
            accepted(written.config)
        }
    }

    private fun spec(link: String): OutboundSpec = requireNotNull(LinkParser.parse(link)) { link }

    @Test
    fun aRestThatIsBlockedOrDirectIsAccepted() {
        val group = ServerGroup("G", GroupKind.SELECT, listOf(GroupTarget.Server("A")), "A")
        val rules = listOf(GroupRule(GroupTarget.Group("G"), names = listOf("full:a.example.com")))
        val servers = mapOf("A" to spec("trojan://made-up@203.0.113.1:443?sni=a.example.com#a"))
        for (rest in listOf(GroupTarget.Block(), GroupTarget.Direct(), GroupTarget.Server("A"))) {
            val input = GroupsInput(ListGroups(listOf(group), rules, rest = rest), servers, listOf("192.0.2.53"), ProgramSupport.NONE, 10)
            accepted(CoreConfig.groups(input, login, lineLogin = lineLogin, servesTunnel = true).config)
        }
    }

    // What a running session does.

    /** Names asked, of the direct resolver and through each server. */
    private val asked = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
    private val connected = Collections.synchronizedList(mutableListOf<Pair<String, String>>())

    private fun askedBy(who: String) = synchronized(asked) { asked.filter { it.first == who }.map { it.second }.toSet() }
    private fun askedAtAll(name: String) = synchronized(asked) { asked.any { it.second == name } }

    @Test
    fun aRunningSessionDoesWhatTheListSays() {
        val ports = listOf("a", "b", "c").associateWith(::socksServer)
        val page = httpServer("direct")
        val dns = dnsServer()
        val hosts = mapOf("a" to "a.groups.test", "b" to "127.0.0.1", "c" to "127.0.0.1")
        val servers = ports.mapValues { (name, port) -> spec("socks://${hosts.getValue(name)}:$port#$name") }
        fun select(name: String, vararg members: GroupTarget) = ServerGroup(name, GroupKind.SELECT, members.toList(), members.first().name)
        val a = GroupTarget.Server("a")
        val b = GroupTarget.Server("b")
        val c = GroupTarget.Server("c")
        val groups = listOf(
            select("Main", a, c), select("Video", b, a), select("Outer", GroupTarget.Group("Inner"), a), select("Inner", c)
        )
        val rules = listOf(
            GroupRule(GroupTarget.Group("Video"), names = listOf("full:video.example.com")),
            GroupRule(GroupTarget.Group("Outer"), names = listOf("full:nest.example.com")),
            GroupRule(GroupTarget.Block(), names = listOf("full:blocked.example.com")),
            GroupRule(GroupTarget.Direct(), names = listOf("full:direct.example.com")),
            GroupRule(GroupTarget.Block(), addresses = listOf("203.0.113.0/24"), resolve = false),
        )
        fun input(list: List<GroupRule>, choices: Map<String, String> = emptyMap()) = GroupsInput(
            ListGroups(groups, list, rest = GroupTarget.Group("Main")), servers, listOf("127.0.0.1"), ProgramSupport.NONE, 10,
            choices = choices, resolverPort = dns, rulesResolver = "tcp://10.53.53.53"
        )

        running(input(rules)) { port ->
            assertEquals("b", get(port, "video.example.com"), "a rule by name goes to its group's member")
            assertEquals("a", get(port, "other.example.com"), "the rest goes to the rest")
            assertEquals("c", get(port, "nest.example.com"), "a group in a group")
            assertTrue("a.groups.test" in askedBy("direct"), "a server's name is asked straight out: $asked")

            assertTrue(!askedAtAll("noask.example.com"))
            assertEquals("a", get(port, "noask.example.com"))
            assertTrue(!askedAtAll("noask.example.com"), "no name is asked for a rule that does not resolve: $asked")

            assertEquals("direct", get(port, "direct.example.com", page))
            assertTrue("direct.example.com" in askedBy("direct"), "$asked")
            assertTrue(synchronized(asked) { asked.none { it.second == "direct.example.com" && it.first != "direct" } }, "$asked")
            assertTrue(synchronized(connected) { connected.none { it.second.startsWith("direct.example.com") } }, "$connected")

            assertTrue(runCatching { get(port, "blocked.example.com") }.isFailure, "a blocked name is refused")
            assertTrue(synchronized(connected) { connected.none { it.second.startsWith("blocked.example.com") } }, "$connected")

            assertEquals("a", get(port, "video.example.com", login = lineLogin), "the line login goes by the rest")

            val address = dnsOverTunnel(port, "video.example.com")
            assertTrue(address.startsWith("198.18.") || address.startsWith("198.19."), "an address of the core's own range: $address")
        }

        // A list whose rest goes directly: the line login and "through the tunnel" still have a server.
        val past = GroupsInput(
            ListGroups(groups, rules, rest = GroupTarget.Direct()), servers, listOf("127.0.0.1"), ProgramSupport.NONE, 10,
            custom = CustomRules.of(emptyList(), listOf("via.example.com")), resolverPort = dns, rulesResolver = "tcp://10.53.53.53"
        )
        running(past) { port ->
            assertEquals("a", get(port, "video.example.com", login = lineLogin), "the line login goes by the first group")
            assertEquals("a", get(port, "via.example.com"), "and so does what the person sends through the tunnel")
            assertEquals("direct", get(port, "direct-rest.example.com", page), "the rest goes where the list says")
        }

        running(input(rules, choices = mapOf("Main" to "c", "Video" to "a"))) { port ->
            assertEquals("c", get(port, "other.example.com"), "a choice changes the member")
            assertEquals("a", get(port, "video.example.com"))
        }

        running(input(listOf(GroupRule(GroupTarget.Group("Video"), addresses = listOf("198.51.100.0/24"))))) { port ->
            assertEquals("b", get(port, "byaddr.example.com"), "a rule by address has the name looked up")
            assertTrue("byaddr.example.com" in askedBy("a"), "through the rest's member: $asked")
            assertTrue("byaddr.example.com" !in askedBy("direct"), "$asked")
        }
    }

    @Test
    fun aSiteOfTheirOwnGoesWhereThePersonSaidAndBackOnceRemoved() {
        val ports = listOf("a", "b", "c").associateWith(::socksServer)
        val page = httpServer("direct")
        val dns = dnsServer()
        val servers = ports.mapValues { (name, port) -> spec("socks://127.0.0.1:$port#$name") }
        fun select(name: String, member: String) =
            ServerGroup(name, GroupKind.SELECT, listOf(GroupTarget.Server(member)), member)
        val list = ListGroups(
            listOf(select("Main", "a"), select("Video", "b")),
            listOf(GroupRule(GroupTarget.Group("Video"), names = listOf("domain:video.example.com"))),
            rest = GroupTarget.Group("Main")
        )
        // "c" is a member of no group: a server that only a site of the person's own names.
        fun own(vararg sites: Pair<String, GroupTarget>) = GroupsInput(
            list, servers, listOf("127.0.0.1"), ProgramSupport.NONE, 10, resolverPort = dns,
            rulesResolver = "tcp://10.53.53.53", sites = sites.map { OwnSite("x", it.first, it.second) }
        )
        val c = GroupTarget.Server("c")

        running(
            own(
                "video.example.com" to c,
                "example.org" to c,
                "direct.example.org" to GroupTarget.Direct(),
                "not.example.org" to GroupTarget.Block(),
                "198.51.100.0/24" to GroupTarget.Group("Video"),
            )
        ) { port ->
            assertEquals("c", get(port, "video.example.com"), "before the list's rule")
            assertEquals("c", get(port, "one.video.example.com"), "and everything under it")
            assertEquals("c", get(port, "example.org"))
            assertEquals("direct", get(port, "direct.example.org", page), "the narrower of their own wins")
            assertTrue(runCatching { get(port, "not.example.org") }.isFailure, "not let through")
            assertEquals("b", get(port, "198.51.100.7"), "a range of addresses, to a group")
            assertEquals("a", get(port, "other.example.com"), "the rest is as it was")
        }

        running(own()) { port ->
            assertEquals("b", get(port, "video.example.com"), "removed, it goes back")
        }
    }

    @Test
    fun aRunningSessionIsSeenAndSteered() = runBlocking {
        val ports = listOf("a", "b", "c").associateWith(::socksServer)
        val servers = ports.mapValues { (name, port) -> spec("socks://127.0.0.1:$port#$name") }
        val a = GroupTarget.Server("a")
        val b = GroupTarget.Server("b")
        val c = GroupTarget.Server("c")
        val check = GroupCheck(url = "http://check.example.com/", interval = 3600, timeout = 5000)
        val list = ListGroups(
            listOf(
                ServerGroup("Main", GroupKind.SELECT, listOf(a, c), "a"),
                ServerGroup("Auto", GroupKind.FASTEST, listOf(b, c), "b", check),
            ),
            listOf(GroupRule(GroupTarget.Group("Auto"), names = listOf("full:auto.example.com"))),
            rest = GroupTarget.Group("Main")
        )
        val input = GroupsInput(
            list, servers, listOf("127.0.0.1"), ProgramSupport.NONE, 10, resolverPort = dnsServer(), rulesResolver = "tcp://10.53.53.53"
        )
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val written = CoreConfig.groups(input, login, socksPort = port, lineLogin = lineLogin)
        val said = Collections.synchronizedList(mutableListOf<String>())
        val run = HostProcess.run(program.toPath(), HostSession.text(written.config), { said += it.toString() }, { said += it }, folder.toPath())
        try {
            assertTrue(run.awaitStart(20_000) is HostProcess.Start.Ready, "$said")
            val kept = mutableListOf<Pair<String, String?>>()
            val control = SessionGroupsControl(written, HostGroupsCore(run), { group, member -> kept += group to member }, 100)
            suspend fun group(name: String) = control.groups().first().single { it.name == name }

            assertEquals("a", group("Main").server)
            val held = held(port, "held.example.com")
            val open = withTimeout(10_000) { control.connections().first { all -> all.any { it.site == "held.example.com" && !it.ended } } }
                .single { it.site == "held.example.com" }
            assertEquals("Main", open.group)
            assertEquals("a", open.server)

            control.choose("Main", "c")
            assertEquals(listOf<Pair<String, String?>>("Main" to "c"), kept)
            assertEquals(-1, runCatching { held.getInputStream().read() }.getOrDefault(-1), "what went by the group is closed")
            assertEquals("c", get(port, "next.example.com"), "the next connection goes by the choice")
            assertEquals("c", group("Main").member)

            control.test("Auto")
            val auto = group("Auto")
            assertTrue(auto.members.all { it.delayMs != null && !it.silent }, "$auto")
            assertTrue(auto.server == "b" || auto.server == "c", "$auto")
            val byRule = held(port, "auto.example.com")
            val ruled = withTimeout(10_000) { control.connections().first { all -> all.any { it.site == "auto.example.com" && !it.ended } } }
                .single { it.site == "auto.example.com" && !it.ended }
            assertEquals("Auto", ruled.group)
            assertEquals(0, ruled.rule)
            control.close(ruled.id)
            assertEquals(-1, runCatching { byRule.getInputStream().read() }.getOrDefault(-1), "the closed connection ends")
            withTimeout(10_000) { control.connections().first { all -> all.any { it.id == ruled.id && it.ended } } }
            Unit
        } finally {
            run.stop()
        }
    }

    /** A person's services change while the session runs: what goes the same way stays open, and nothing starts again. */
    @Test
    fun aRunningSessionGoesOnByOtherServices() = runBlocking {
        val ports = listOf("FI Helsinki", "NL Amsterdam", "DE Berlin").associateWith(::socksServer)
        val page = httpServer("direct")
        val entries = ports.keys.map { name ->
            val id = name.take(2)
            LocationEntry.from(
                storageId = id, subscriptionUrl = "https://lists.example.org/abc",
                location = LocationConfig(
                    name = name, id = "x", kind = LocationKind.Trojan, key = "k".repeat(64), rawLink = "trojan://made-up@$id.example.com:443#$id"
                )
            )
        }
        val video = Routed.Site("video.example.com")
        val first = ServiceRoutes(on = true).with(video, ServiceWay.Country("FI")).with(Routed.Service("youtube"), ServiceWay.Country("FI"))
        suspend fun launch(routes: ServiceRoutes) = requireNotNull(
            servicesLaunch(LocationBundleV4(activeLocationId = "NL", locations = entries, settings = SubscriptionSettings(services = routes)), "Services")
        )
        val dns = dnsServer()
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        var mode = RoutingMode.Global
        val resolvers = DirectDns.Servers(listOf("127.0.0.1"))
        // As the app writes it, with the servers of this test in the places of those of the list.
        val write: suspend (GroupsLaunch) -> GroupsSession = { launch ->
            val rules = RoutingSettings(mode = mode).toRules("/sets", resolvers).ready({ null }, { "/geo" })
            val input = launch.input(rules.routing, resolvers, ProgramSupport.NONE, lists = rules.lists).copy(
                servers = launch.servers.mapValues { (name, _) -> spec("socks://127.0.0.1:${ports.getValue(name)}#server") },
                resolvers = listOf("127.0.0.1"), resolverPort = dns, rulesResolver = "tcp://10.53.53.53"
            )
            CoreInbound.groups(input, CoreInbound.Plan(CoreInbound.Tunnel(port, login)))
        }
        val started = write(launch(first))
        val said = Collections.synchronizedList(mutableListOf<String>())
        val run = HostProcess.run(program.toPath(), HostSession.text(started.config), { said += it.toString() }, { said += it }, folder.toPath())
        fun Socket.isOpen(): Boolean {
            soTimeout = 500
            return runCatching { getInputStream().read() }.exceptionOrNull() is SocketTimeoutException
        }
        try {
            assertTrue(run.awaitStart(20_000) is HostProcess.Start.Ready, "$said")
            val control = SessionGroupsControl(started, HostGroupsCore(run), { _, _ -> }, 100, write)
            assertEquals("FI Helsinki", get(port, "www.youtube.com"), "a service with all its sites")
            assertEquals("FI Helsinki", get(port, "direct.video.example.com"), "a typed site with what is under it")
            assertEquals("NL Amsterdam", get(port, "other.example.com"), "the rest by the picked server")
            val film = held(port, "direct.video.example.com")
            val clip = held(port, "www.youtube.com")
            val other = held(port, "other.example.com")
            // The core looks at what a connection says first, and then sends it on.
            withTimeout(10_000) { control.connections().first { all -> all.count { !it.ended } >= 3 } }

            assertTrue(control.take(launch(first.with(video, ServiceWay.Country("DE")))), "another country: $said")
            assertTrue(!film.isOpen(), "what went to the country before is closed")
            assertTrue(clip.isOpen() && other.isOpen(), "and nothing else is")
            assertEquals("DE Berlin", get(port, "direct.video.example.com"))
            assertEquals("FI Helsinki", get(port, "www.youtube.com"))
            val seen = withTimeout(10_000) { control.connections().first { all -> all.any { it.server == "DE Berlin" } } }
            assertEquals(video.key, seen.first { it.server == "DE Berlin" }.said, "its rule by the rules of now")
            assertEquals(setOf(video.key), seen.filter { it.site == "direct.video.example.com" }.map { it.said }.toSet(), "and by those of then")

            val address = Routed.Site("192.0.2.1")
            assertEquals("NL Amsterdam", get(port, "192.0.2.1"), "an address nobody gave a way")
            assertTrue(control.take(launch(first.with(address, ServiceWay.Country("DE")))), "$said")
            assertEquals("DE Berlin", get(port, "192.0.2.1"), "an address has a way like a name")

            assertTrue(control.take(launch(first.with(video, ServiceWay.Direct))), "$said")
            assertEquals("direct", get(port, "direct.video.example.com", page))
            assertTrue(control.take(launch(first.with(video, ServiceWay.Block))), "$said")
            assertTrue(runCatching { get(port, "direct.video.example.com") }.isFailure, "not let through")
            assertTrue(control.take(launch(first.with(video, null))), "$said")
            assertEquals("NL Amsterdam", get(port, "direct.video.example.com"), "taken from the list, it goes where the rest goes")
            // That moved the rules of what stays open up by one. The film was closed by rules with its own in them.
            val now = control.connections().first()
            assertEquals(Routed.Service("youtube").key, now.first { it.site == "www.youtube.com" && !it.ended }.said, "${now.map { it.site to it.said }}")
            assertTrue(now.any { it.site == "direct.video.example.com" && it.said == video.key }, "${now.map { it.site to it.said }}")

            mode = RoutingMode.BypassRussia
            assertTrue(control.take(launch(first)), "the mode of the settings: $said")
            assertEquals("direct", get(port, "direct-shop.example.ru", page), "a site of the region")
            assertEquals("FI Helsinki", get(port, "www.youtube.com"), "the services stand before the mode")
            assertTrue(clip.isOpen() && other.isOpen())

            assertTrue(control.take(launch(first.withRest(ServiceWay.Country("DE")))), "$said")
            assertTrue(!other.isOpen(), "everything else went by another server")
            assertEquals("DE Berlin", get(port, "other.example.com"))
            assertTrue(clip.isOpen())
        } finally {
            run.stop()
        }
    }

    /** One country by two roads: a service keeps to the one it was given, and is moved between them while the session runs. */
    @Test
    fun aServiceGoesByTheRoadItWasGiven() = runBlocking {
        val ports = listOf("FI Direct", "FI via RU", "FI 2 via RU", "NL Direct").associateWith(::socksServer)
        val entries = ports.keys.mapIndexed { at, name ->
            LocationEntry.from(
                storageId = "$at", subscriptionUrl = "https://lists.example.org/abc",
                location = LocationConfig(
                    name = name, id = "x", kind = LocationKind.Trojan, key = "k".repeat(64), rawLink = "trojan://made-up@s$at.example.com:443#$at"
                )
            )
        }
        val video = Routed.Site("video.example.com")
        val film = Routed.Site("film.example.com")
        suspend fun launch(routes: ServiceRoutes) = requireNotNull(
            servicesLaunch(LocationBundleV4(activeLocationId = "3", locations = entries, settings = SubscriptionSettings(services = routes)), "Services")
        )
        val dns = dnsServer()
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val resolvers = DirectDns.Servers(listOf("127.0.0.1"))
        val write: suspend (GroupsLaunch) -> GroupsSession = { launch ->
            val rules = RoutingSettings(mode = RoutingMode.Global).toRules("/sets", resolvers).ready({ null }, { "/geo" })
            // Asked over plain HTTP, which the stand-in servers speak.
            val groups = launch.groups.copy(groups = launch.groups.groups.map { it.copy(check = it.check.copy(url = "http://check.example.com/")) })
            val input = launch.input(rules.routing, resolvers, ProgramSupport.NONE, lists = rules.lists).copy(
                groups = groups,
                servers = launch.servers.mapValues { (name, _) -> spec("socks://127.0.0.1:${ports.getValue(name)}#server") },
                resolvers = listOf("127.0.0.1"), resolverPort = dns, rulesResolver = "tcp://10.53.53.53"
            )
            CoreInbound.groups(input, CoreInbound.Plan(CoreInbound.Tunnel(port, login)))
        }
        val through = ServiceWay.Country("FI", road = Road.Via("RU"))
        val first = ServiceRoutes(on = true).with(video, through).with(film, ServiceWay.Country("FI", road = Road.Straight))
        val started = write(launch(first))
        val said = Collections.synchronizedList(mutableListOf<String>())
        val run = HostProcess.run(program.toPath(), HostSession.text(started.config), { said += it.toString() }, { said += it }, folder.toPath())
        try {
            assertTrue(run.awaitStart(20_000) is HostProcess.Start.Ready, "$said")
            val control = SessionGroupsControl(started, HostGroupsCore(run), { _, _ -> }, 100, write)
            assertTrue(get(port, "video.example.com") in setOf("FI via RU", "FI 2 via RU"))
            assertEquals("FI Direct", get(port, "film.example.com"))
            // The servers of a road are asked as those of a country are, and the group says which it stands on.
            suspend fun asked(): GroupState {
                control.test(through.key)
                return control.groups().first().first { it.name == through.key }
            }
            val group = asked()
            assertTrue(group.server in setOf("FI via RU", "FI 2 via RU") && group.members.first().delayMs != null, "$group")
            assertTrue(control.take(launch(first.with(video, ServiceWay.Country("FI", road = Road.Straight)))), "another road: $said")
            assertEquals("FI Direct", get(port, "video.example.com"))
            assertTrue(control.take(launch(first.withRest(through))), "$said")
            assertTrue(get(port, "other.example.com") in setOf("FI via RU", "FI 2 via RU"), "everything else by a road")

            // Nobody answers by that road any more: another of the same country takes over, and none of another.
            assertTrue(control.take(launch(first)), "$said")
            dead += listOf("FI via RU", "FI 2 via RU")
            // One server of the road after the other is found silent.
            withTimeout(10_000) { while (asked().server != "FI Direct") delay(100) }
            assertEquals("FI Direct", get(port, "video.example.com"))
        } finally {
            run.stop()
        }
    }

    /**
     * `Final: select [DIRECT, PROXY]`: the list sends what no rule takes straight out, and what must
     * go through a server still does.
     */
    @Test
    fun whatMustGoThroughAServerNeverStandsOnDirect() = runBlocking {
        val ports = listOf("a", "b").associateWith(::socksServer)
        val page = httpServer("direct")
        val servers = ports.mapValues { (name, port) -> spec("socks://127.0.0.1:$port#$name") }
        val a = GroupTarget.Server("a")
        val b = GroupTarget.Server("b")
        val list = ListGroups(
            listOf(
                ServerGroup("Final", GroupKind.SELECT, listOf(GroupTarget.Direct(), GroupTarget.Group("PROXY")), "DIRECT"),
                ServerGroup("PROXY", GroupKind.SELECT, listOf(a, b), "a"),
            ),
            listOf(GroupRule(GroupTarget.Block(), addresses = listOf("192.0.2.0/24"))),
            rest = GroupTarget.Group("Final")
        )
        val input = GroupsInput(
            list, servers, listOf("127.0.0.1"), ProgramSupport.NONE, 10, custom = CustomRules.of(emptyList(), listOf("via.example.com")),
            resolverPort = dnsServer(), rulesResolver = "tcp://10.53.53.53"
        )
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val written = CoreConfig.groups(input, login, socksPort = port, lineLogin = lineLogin)
        val said = Collections.synchronizedList(mutableListOf<String>())
        val run = HostProcess.run(program.toPath(), HostSession.text(written.config), { said += it.toString() }, { said += it }, folder.toPath())
        try {
            assertTrue(run.awaitStart(20_000) is HostProcess.Start.Ready, "$said")
            val control = SessionGroupsControl(written, HostGroupsCore(run), { _, _ -> }, 100)
            assertEquals("a", get(port, "via.example.com"), "through the tunnel")
            assertEquals("a", get(port, "line.example.com", login = lineLogin), "the line login")
            assertEquals("direct", get(port, "direct-unnamed.example.com", page), "an unnamed site")
            assertTrue("direct-unnamed.example.com" in askedBy("a"), "a name asked for a rule by address: $asked")
            assertTrue(control.choose("PROXY", "b"))
            assertEquals("b", get(port, "line.example.com", login = lineLogin), "the line follows the other server")
            assertTrue(control.choose("Final", "PROXY"))
            assertEquals("b", get(port, "one.example.com"))
            assertTrue(control.choose("Final", "DIRECT"))
            assertEquals("direct", get(port, "direct-two.example.com", page))
            assertEquals("b", get(port, "via.example.com"), "and the line stays at a server")
        } finally {
            run.stop()
        }
    }

    /** A request whose head has not ended: the connection is routed and stays. */
    private fun held(port: Int, host: String): Socket = connect(port, host, 80, login).also {
        closing += it
        it.getOutputStream().write("GET / HTTP/1.1\r\nHost: $host\r\n".toByteArray())
    }

    private val countryFiles = object : GeoFiles {
        override suspend fun entries(
            url: String,
            codes: Set<String>,
            tag: String?,
            proxy: SubscriptionFetchProxy?,
            into: GeoRecordSink
        ): GeoAnswer {
            for (code in codes) {
                val record = if (code == "VIDEO") GeoFixtures.name(GeoFixtures.Name(2, "geo.example.com"))
                else GeoFixtures.range("192.0.2.0", 24)
                into.record(code, record, 0, record.size)
            }
            return GeoAnswer.Entries(null)
        }
    }

    /** The app's keeper and the engine's converter over sets the test serves, and the session they make. */
    @Test
    fun aListsSetsSendWhatTheyNameWhereItsRulesSay() = runBlocking {
        val ports = listOf("a", "b", "c").associateWith(::socksServer)
        val servers = ports.mapValues { (name, port) -> spec("socks://127.0.0.1:$port#$name") }
        fun only(name: String, member: String) = ServerGroup(name, GroupKind.SELECT, listOf(GroupTarget.Server(member)), member)
        fun set(name: String, behavior: SetBehavior) = RuleSet(name, behavior, SetFormat.TEXT, "https://sets.example.com/$name")
        val served = mapOf(
            "https://sets.example.com/names" to "+.video.example.com\n",
            "https://sets.example.com/nets" to "198.51.100.0/24\n",
            "https://sets.example.com/mixed" to "DOMAIN,mixed.example.com\nDST-PORT,8123\n",
        )
        val list = ListGroups(
            listOf(only("Main", "a"), only("Video", "b"), only("Nets", "c")),
            listOf(
                GroupRule(GroupTarget.Group("Video"), sets = listOf("names")),
                GroupRule(GroupTarget.Group("Video"), sets = listOf("mixed")),
                GroupRule(GroupTarget.Block(), sets = listOf("gone")),
                GroupRule(GroupTarget.Group("Nets"), sets = listOf("nets")),
                GroupRule(GroupTarget.Group("Nets"), names = listOf("geosite:video")),
                GroupRule(GroupTarget.Block(), addresses = listOf("geoip:zz"), resolve = false),
            ),
            sets = listOf(
                set("names", SetBehavior.DOMAIN), set("nets", SetBehavior.IPCIDR),
                set("mixed", SetBehavior.CLASSICAL), set("gone", SetBehavior.DOMAIN)
            ),
            rest = GroupTarget.Group("Main")
        )
        val store = FileProviderSetsStore(folder.resolve("kept"), folder.resolve("core"))
        val keeper = ListSetsKeeper(
            store, EngineSetsConverter { program.toPath() }, countryFiles,
            fetch = { url, _, _, _, into ->
                val bytes = Buffer().apply { write((served[url] ?: throw IOException("no such set")).encodeToByteArray()) }
                val size = bytes.size
                into().buffered().use { it.write(bytes, size) }
                FetchedSet(true, null, size)
            }
        )
        keeper.keep("https://list.example.com/sub", list)
        val ready = keeper.ready("https://list.example.com/sub", list)
        assertEquals(setOf("names", "nets", "mixed"), ready.sets.keys)
        val input = GroupsInput(
            list, servers, listOf("127.0.0.1"), ProgramSupport.NONE, 10, resolverPort = dnsServer(),
            rulesResolver = "tcp://10.53.53.53", sets = ready.sets, geo = ready.geo
        )
        assertEquals(setOf("geosite:video", "geoip:zz"), ready.geo.keys)
        accepted(CoreConfig.groups(input, login).config, File(requireNotNull(ready.geodataDir)))

        running(input, File(ready.geodataDir!!)) { port ->
            assertEquals("b", get(port, "one.video.example.com"), "a set of names")
            assertEquals("b", get(port, "mixed.example.com"), "a classical set's name")
            assertEquals("b", get(port, "other.example.com", 8123), "and its port, which no entry holds")
            assertEquals("c", get(port, "byaddr.example.com"), "a set of addresses, for the name's address")
            assertEquals("a", get(port, "203.0.113.9"), "what no set names, and the missing set blocks nothing")
            assertEquals("c", get(port, "one.geo.example.com"), "an entry cut of the names file")
            assertTrue(runCatching { get(port, "192.0.2.9") }.isFailure, "and of the addresses file")
        }
    }

    private fun running(input: GroupsInput, geodata: File? = null, body: (port: Int) -> Unit) {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val written = CoreConfig.groups(input, login, socksPort = port, lineLogin = lineLogin)
        val process = ProcessBuilder(program.absolutePath, "run", "--session", session(written.config, geodata).absolutePath)
            .redirectErrorStream(true).start()
        val said = Collections.synchronizedList(mutableListOf<String>())
        val ready = CountDownLatch(1)
        val reader = thread(isDaemon = true) {
            process.inputStream.bufferedReader().forEachLine { line ->
                said += line
                if ("\"event\":\"ready\"" in line) ready.countDown()
            }
        }
        try {
            if (!ready.await(20, TimeUnit.SECONDS)) fail("the engine was not ready:\n${said.joinToString("\n")}\n${written.config}")
            try {
                body(port)
            } catch (e: Throwable) {
                throw AssertionError("${e.message}\nasked $asked\nconnected $connected\n${synchronized(said) { said.takeLast(30).joinToString("\n") }}", e)
            }
        } finally {
            process.outputStream.close()
            if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroyForcibly()
            reader.join(2_000)
        }
    }

    // The client.

    private fun connect(port: Int, target: String, targetPort: Int, login: SocksLogin): Socket {
        val socket = Socket()
        socket.connect(InetSocketAddress("127.0.0.1", port), 5_000)
        socket.soTimeout = 10_000
        val out = socket.getOutputStream()
        val input = DataInputStream(socket.getInputStream())
        out.write(byteArrayOf(5, 1, 2))
        input.readFully(ByteArray(2))
        out.write(byteArrayOf(1, login.username.length.toByte()) + login.username.toByteArray())
        out.write(byteArrayOf(login.password.length.toByte()) + login.password.toByteArray())
        input.readFully(ByteArray(2))
        out.write(
            byteArrayOf(5, 1, 0, 3, target.length.toByte()) + target.toByteArray() +
                byteArrayOf((targetPort shr 8).toByte(), targetPort.toByte())
        )
        val reply = ByteArray(4)
        input.readFully(reply)
        if (reply[1].toInt() != 0) throw IOException("CONNECT answered ${reply[1]}")
        when (reply[3].toInt()) {
            1 -> input.readFully(ByteArray(6))
            4 -> input.readFully(ByteArray(18))
            else -> input.readFully(ByteArray(input.readUnsignedByte() + 2))
        }
        return socket
    }

    /** The body a GET through the engine's port is answered with. */
    private fun get(port: Int, target: String, targetPort: Int = 80, login: SocksLogin = this.login): String =
        connect(port, target, targetPort, login).use { socket ->
            socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: $target\r\nConnection: close\r\n\r\n".toByteArray())
            val text = String(socket.getInputStream().readBytes())
            if (!text.startsWith("HTTP/1.")) throw IOException("no HTTP answer: ${text.take(40)}")
            text.substringAfter("\r\n\r\n")
        }

    /** The address a question at port 53 of the tunnel is answered with. */
    private fun dnsOverTunnel(port: Int, name: String): String = connect(port, "10.0.0.1", 53, login).use { socket ->
        val query = query(name)
        socket.getOutputStream().write(byteArrayOf((query.size shr 8).toByte(), query.size.toByte()) + query)
        val input = DataInputStream(socket.getInputStream())
        val answer = ByteArray(input.readUnsignedShort()).also(input::readFully)
        InetAddress.getByAddress(answer.copyOfRange(answer.size - 4, answer.size)).hostAddress
    }

    private fun query(name: String): ByteArray {
        val labels = name.split('.').fold(ByteArray(0)) { all, label -> all + label.length.toByte() + label.toByteArray() }
        return byteArrayOf(0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0) + labels + byteArrayOf(0, 0, 1, 0, 1)
    }

    // The test's own servers.

    /** An A answer for [query]; no record for any other type. */
    private fun answer(query: ByteArray, who: String): ByteArray {
        var at = 12
        val labels = mutableListOf<String>()
        while (query[at].toInt() != 0) {
            labels += String(query, at + 1, query[at].toInt())
            at += query[at] + 1
        }
        val name = labels.joinToString(".")
        val type = query[at + 2].toInt()
        asked += who to name
        val question = query.copyOfRange(12, at + 5)
        // The test's names are this machine; what the rules look up is an address no rule but theirs holds.
        val address = if (name.endsWith(".test") || name.startsWith("direct")) byteArrayOf(127, 0, 0, 1) else byteArrayOf(198.toByte(), 51, 100, 7)
        val found = if (type == 1) 1 else 0
        val header = byteArrayOf(query[0], query[1], 0x81.toByte(), 0x80.toByte(), 0, 1, 0, found.toByte(), 0, 0, 0, 0)
        val record = byteArrayOf(0xc0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4) + address
        return header + question + if (found == 1) record else ByteArray(0)
    }

    private fun dnsServer(): Int {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        closing += AutoCloseable { socket.close() }
        thread(isDaemon = true) {
            val buffer = ByteArray(1500)
            while (!socket.isClosed) {
                runCatching {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val reply = answer(packet.data.copyOf(packet.length), "direct")
                    socket.send(DatagramPacket(reply, reply.size, packet.socketAddress))
                }
            }
        }
        return socket.localPort
    }

    private fun serve(body: (Socket) -> Unit): Int {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        closing += server
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: continue
                thread(isDaemon = true) { runCatching { socket.use(body) } }
            }
        }
        return server.localPort
    }

    private fun page(socket: Socket, input: InputStream, body: String) {
        // The request's head; there is no body to it.
        var last = 0
        while (true) {
            val byte = input.read()
            if (byte < 0) return
            last = (last shl 8) or byte
            if (last == 0x0d0a0d0a) break
        }
        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
    }

    private fun httpServer(body: String): Int = serve { page(it, it.getInputStream(), body) }

    /** The servers of [socksServer] that close whatever comes to them. */
    private val dead: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /** A SOCKS5 server that answers what is asked of it itself: names at port 53, a page naming it at any other. */
    private fun socksServer(name: String): Int = serve { socket ->
        if (name in dead) return@serve
        val input = DataInputStream(socket.getInputStream())
        val out = socket.getOutputStream()
        input.readUnsignedByte()
        input.readFully(ByteArray(input.readUnsignedByte()))
        out.write(byteArrayOf(5, 0))
        val head = ByteArray(4).also(input::readFully)
        val host = when (head[3].toInt()) {
            1 -> InetAddress.getByAddress(ByteArray(4).also(input::readFully)).hostAddress
            4 -> InetAddress.getByAddress(ByteArray(16).also(input::readFully)).hostAddress
            else -> String(ByteArray(input.readUnsignedByte()).also(input::readFully))
        }
        val port = input.readUnsignedShort()
        connected += name to "$host:$port"
        out.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 0))
        if (port == 53) {
            while (true) {
                val query = ByteArray(input.readUnsignedShort()).also(input::readFully)
                val reply = answer(query, name)
                out.write(byteArrayOf((reply.size shr 8).toByte(), reply.size.toByte()) + reply)
            }
        } else {
            page(socket, input, name)
        }
    }
}
