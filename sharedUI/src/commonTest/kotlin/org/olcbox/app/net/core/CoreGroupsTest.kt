package org.olcbox.app.net.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.data.model.GroupCheck
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupRule
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.data.model.RuleSet
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.data.model.SetBehavior
import org.olcbox.app.data.model.SetFormat
import org.olcbox.app.net.CustomRules
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.SocksLogin
import org.olcbox.app.net.XrayConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The part of `core.json` a list's groups write ([CoreGroups]). */
class CoreGroupsTest {
    private fun spec(link: String): OutboundSpec = requireNotNull(LinkParser.parse(link)) { link }

    private val servers = mapOf(
        "Berlin" to spec("trojan://made-up@203.0.113.1:443?sni=b.example.com#b"),
        "Amsterdam" to spec("trojan://made-up@ams.example.com:443#a"),
        "Twin" to spec("trojan://made-up@203.0.113.1:443?sni=b.example.com#other"),
        "Unused" to spec("trojan://made-up@203.0.113.9:443?sni=u.example.com#u"),
    )

    private val login = SocksLogin("tunnel", "made-up")
    private val lineLogin = SocksLogin("line", "made-up")

    private fun server(name: String) = GroupTarget.Server(name)
    private fun group(name: String) = GroupTarget.Group(name)

    private fun choose(name: String, vararg members: GroupTarget, kind: GroupKind = GroupKind.SELECT, check: GroupCheck = GroupCheck()) =
        ServerGroup(name, kind, members.toList(), members.first().name, check)

    private val main = choose("Main 🌍", group("Fast"), server("Berlin"), GroupTarget.Direct("No VPN"))
    private val fast = choose(
        "Fast", server("Berlin"), server("Amsterdam"), server("Twin"), kind = GroupKind.FASTEST,
        check = GroupCheck(url = "https://check.example.com/g", interval = 60, timeout = 2000, tolerance = 50, status = "200/204/700")
    )

    private fun list(
        rules: List<GroupRule> = emptyList(),
        groups: List<ServerGroup> = listOf(main, fast),
        rest: GroupTarget = group("Main 🌍"),
        sets: List<RuleSet> = emptyList()
    ) = ListGroups(groups, rules, sets, rest)

    private fun input(
        groups: ListGroups,
        programs: ProgramSupport = ProgramSupport.BY_PATH,
        limit: Int = 100,
        choices: Map<String, String> = emptyMap(),
        custom: CustomRules = CustomRules.NONE,
        sets: Map<String, SetEntry> = emptyMap(),
        geo: Map<String, String> = emptyMap(),
        of: Map<String, OutboundSpec> = servers
    ) = GroupsInput(groups, of, listOf("192.0.2.53", "9.9.9.9"), programs, limit, choices, custom, emptyList(), sets, geo)

    private fun build(input: GroupsInput) = CoreConfig.groups(input, login, lineLogin = lineLogin, servesTunnel = true)

    private fun GroupsSession.json(): JsonObject = Json.parseToJsonElement(config).jsonObject
    private fun JsonObject.list(vararg path: String): List<JsonObject> {
        var at: JsonElement = this
        for (key in path) at = at.jsonObject.getValue(key)
        return at.jsonArray.map { it.jsonObject }
    }
    private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.content
    private fun JsonElement?.texts(): List<String> = (this as? JsonArray).orEmpty().map { it.jsonPrimitive.content }

    /** The list's rules and the rest: what stands after the session's own. */
    private fun GroupsSession.listRules(): List<JsonObject> {
        val rules = json().list("routing", "rules")
        return rules.drop(rules.indexOfFirst { it["ip"].texts() == XrayConfig.PRIVATE_RANGES } + 1)
    }

    private fun GroupsSession.balancer(name: String): JsonObject =
        json().list("routing", "balancers")
            .single { tags[it["tag"].text()] == name && !it["tag"].text()!!.endsWith("-line") }

    private fun GroupsSession.target(rule: JsonObject): String? = tags[rule["outboundTag"].text() ?: rule["balancerTag"].text()]

    @Test fun serversThatCanBeReachedAndNoOthers() {
        val session = build(input(list()))
        val outbounds = session.json().list("outbounds")
        assertEquals(listOf("s0", "s1", "direct", "block", "dns-out"), outbounds.map { it["tag"].text() })
        assertEquals(2, session.servers)
        // Two members with one link are one outbound.
        assertEquals(listOf("s0", "s1"), session.balancer("Fast")["members"].texts())
        assertEquals(mapOf("s0" to "Berlin", "s1" to "Amsterdam", "g0" to "Main 🌍", "g1" to "Fast", "g0-line" to "Main 🌍", "direct" to "No VPN"), session.tags)
        assertTrue("Berlin" !in session.json().list("routing", "balancers").toString())
        // A hostname stays a hostname, and is the name asked of the certificate.
        val named = outbounds[1].toString()
        assertTrue("\"ams.example.com\"" in named, named)
        assertTrue("192.0.2.2" !in session.config, session.config)
    }

    @Test fun groupsAreBalancersWithTheirWays() {
        val session = build(input(list()))
        assertEquals(
            """{"type":"select","settings":{"first":"g1"}}""",
            session.balancer("Main 🌍")["strategy"].toString()
        )
        assertEquals(listOf("g1", "s0", "direct"), session.balancer("Main 🌍")["members"].texts())
        assertEquals(
            """{"type":"fastest","settings":{"url":"https://check.example.com/g","interval":"60s","timeout":"2000ms","status":"200,204","lazy":true,"tolerance":"50ms"}}""",
            session.balancer("Fast")["strategy"].toString()
        )
        val others = listOf(GroupKind.FIRST_ALIVE to "firstAlive", GroupKind.BY_SITE to "bySite", GroupKind.IN_TURN to "inTurn")
        for ((kind, word) in others) {
            val one = build(input(list(groups = listOf(choose("G", server("Berlin"), kind = kind)), rest = group("G"))))
            val strategy = one.balancer("G").getValue("strategy").jsonObject
            assertEquals(word, strategy["type"].text())
            assertNull(strategy.getValue("settings").jsonObject["tolerance"])
        }
    }

    @Test fun theChoiceIsTheFirstWhileItIsAMember() {
        fun first(choice: String) = build(input(list(), choices = mapOf("Main 🌍" to choice))).let { session ->
            session.tags[session.balancer("Main 🌍").getValue("strategy").jsonObject.getValue("settings").jsonObject["first"].text()]
        }
        assertEquals("Berlin", first("Berlin"))
        assertEquals("No VPN", first("No VPN"))
        assertEquals("Fast", first("gone"))
    }

    @Test fun aChoiceInAGroupThatChoosesByItselfIsLeftForTheCoreToBeTold() {
        fun of(choices: Map<String, String>) = build(input(list(), choices = choices))
        val session = of(mapOf("Fast" to "Amsterdam", "Main 🌍" to "Berlin"))
        val fast = session.groups.single { it.name == "Fast" }
        // The select group's is in the config, and only there.
        assertEquals(mapOf(fast.tag to fast.members.getValue("Amsterdam")), session.choices)
        assertEquals(emptyMap(), of(mapOf("Fast" to "gone")).choices)
    }

    @Test fun aSelectGroupKnowsWhereItsAuthorStartsIt() {
        val main = build(input(list(), choices = mapOf("Main 🌍" to "Berlin"))).groups.single { it.name == "Main 🌍" }
        assertEquals(main.members.getValue("Fast"), main.author)
        assertNull(build(input(list())).groups.single { it.name == "Fast" }.author)
    }

    @Test fun aGroupDoesNotStartOnDirectForWantOfItsStart() {
        val written = arrayOf(server("Left the list"), GroupTarget.Direct(), server("Amsterdam"))
        for (kind in listOf(GroupKind.SELECT, GroupKind.FIRST_ALIVE)) {
            val one = choose("G", *written, kind = kind)
            val session = build(input(list(groups = listOf(one), rest = group("G"))))
            val first = session.balancer("G").getValue("strategy").jsonObject.getValue("settings").jsonObject["first"].text()
            assertEquals("Amsterdam", session.tags[first], "$kind")
        }
        val all = choose("G", server("Berlin"), GroupTarget.Direct(), server("Amsterdam"))
        fun first(choice: String?) = build(
            input(list(groups = listOf(all), rest = group("G")), choices = choice?.let { mapOf("G" to it) }.orEmpty())
        ).let { session ->
            session.tags[session.balancer("G").getValue("strategy").jsonObject.getValue("settings").jsonObject["first"].text()]
        }
        // The person's own DIRECT holds, and a choice that is gone gives way to the author's start.
        assertEquals("DIRECT", first("DIRECT"))
        assertEquals("Berlin", first("gone"))
    }

    @Test fun whatMustGoThroughAServerGoesByATwinThatCannotStandOnDirect() {
        val proxy = choose("PROXY", server("Berlin"), server("Amsterdam"))
        val final = choose("Final", GroupTarget.Direct(), group("PROXY"), GroupTarget.Block())
        val custom = CustomRules.of(emptyList(), listOf("via.example.com"))
        val input = input(list(groups = listOf(final, proxy), rest = group("Final")), custom = custom)
        val session = build(input)
        val written = session.json().list("routing", "rules")
        val main = session.groups.single { it.name == "Final" }
        val twin = requireNotNull(main.twin)
        assertEquals("${main.tag}-line", twin.tag)
        // The line login, the rules' resolver, "through the tunnel" and the names' other questions.
        assertEquals(twin.tag, written[0]["balancerTag"].text())
        assertEquals(twin.tag, written[2]["balancerTag"].text())
        assertEquals(twin.tag, session.listRules().first()["balancerTag"].text())
        val dns = session.json().list("outbounds").last().getValue("settings").jsonObject.list("rules").last()
        assertEquals(twin.tag, dns["balancerTag"].text())
        // The rest itself goes where the list says.
        assertEquals(main.tag, session.listRules().last()["balancerTag"].text())
        val balancer = session.json().list("routing", "balancers").single { it["tag"].text() == twin.tag }
        val proxyTag = session.groups.single { it.name == "PROXY" }.tag
        assertEquals(listOf(proxyTag), balancer["members"].texts())
        assertEquals(mapOf("PROXY" to proxyTag), twin.members)
        assertEquals(proxyTag, twin.author)
        assertEquals("Final", session.tags[twin.tag])
        assertNull(session.groups.single { it.name == "PROXY" }.twin)
        // A rest that reaches no DIRECT has no twin and not a byte more.
        val plain = build(this.input(list(groups = listOf(proxy), rest = group("PROXY"))))
        assertTrue("-line" !in plain.config)
    }

    @Test fun aTwinOfAGroupThatChoosesByItselfIsToldTheChoiceToo() {
        val auto = choose("Auto", GroupTarget.Direct(), server("Berlin"), server("Amsterdam"), kind = GroupKind.FASTEST)
        val session = build(input(list(groups = listOf(auto), rest = group("Auto")), choices = mapOf("Auto" to "Amsterdam")))
        val one = session.groups.single()
        val twin = requireNotNull(one.twin)
        assertEquals(mapOf(one.tag to one.members.getValue("Amsterdam"), twin.tag to twin.members.getValue("Amsterdam")), session.choices)
    }

    @Test fun aCheckAsksNothingOfTheDeviceOrItsNetwork() {
        val own = listOf(
            "http://192.168.1.1/x", "http://127.1/", "http://[::1]/", "http://[::ffff:10.0.0.1]:80/", "http://[fd00::1]/",
            "http://localhost:8080/", "http://router/", "http://nas.local/", "http://a.lan/", "http://b.home.arpa./", "http://c.internal/",
            "http://224.0.0.1/"
        )
        fun asked(url: String): String? {
            val one = choose("G", server("Berlin"), kind = GroupKind.FASTEST, check = GroupCheck(url = url))
            val strategy = build(input(list(groups = listOf(one), rest = group("G")))).balancer("G").getValue("strategy")
            return strategy.jsonObject.getValue("settings").jsonObject["url"].text()
        }
        for (url in own) assertEquals(GroupCheck.DEFAULT_URL, asked(url), url)
        for (url in listOf("http://check.example.com/", "https://198.51.100.7:444/")) assertEquals(url, asked(url))
    }

    @Test fun theOrderOfRules() {
        val rules = listOf(
            GroupRule(group("Fast"), names = listOf("domain:video.example.com")),
            GroupRule(GroupTarget.Block(), addresses = listOf("198.51.100.0/24"), resolve = false),
            GroupRule(server("Amsterdam"), network = "udp", ports = listOf("443", "1000-2000"), allOf = true),
        )
        val session = build(
            input(list(rules), custom = CustomRules.of(listOf("mine.example.com"), listOf("via.example.com", "203.0.113.128/25")))
        )
        val written = session.json().list("routing", "rules")
        fun brief(rule: JsonObject) = JsonObject(rule.filterKeys { it != "type" }).toString()
        assertEquals("""{"user":["line"],"balancerTag":"g0-line"}""", brief(written[0]))
        assertEquals("""{"inboundTag":["in","tun"],"network":"tcp,udp","port":53,"outboundTag":"dns-out"}""", brief(written[1]))
        assertEquals("""{"inboundTag":["dns-rules"],"balancerTag":"g0-line"}""", brief(written[2]))
        assertEquals("direct", written[3]["outboundTag"].text())
        assertEquals("false", written[3]["resolve"].text())
        assertEquals(
            listOf(
                """{"domain":["domain:mine.example.com"],"outboundTag":"direct"}""",
                """{"domain":["domain:via.example.com"],"balancerTag":"g0-line"}""",
                """{"ip":["203.0.113.128/25"],"resolve":false,"balancerTag":"g0-line"}""",
                """{"domain":["domain:video.example.com"],"balancerTag":"g1"}""",
                """{"ip":["198.51.100.0/24"],"resolve":false,"outboundTag":"block"}""",
                """{"port":"443,1000-2000","network":"udp","outboundTag":"s1"}""",
                """{"network":"tcp,udp","balancerTag":"g0"}""",
            ),
            session.listRules().map(::brief)
        )
        assertEquals("IPOnDemand", session.json().getValue("routing").jsonObject["domainStrategy"].text())
    }

    @Test fun everyNameIsAnAddressOfTheCoresOwnAndIsLookedUpByWhoDialsIt() {
        val session = build(input(list()))
        val dns = session.json().getValue("dns").toString()
        assertEquals(
            """{"queryStrategy":"UseIPv4","fakeIp":{"enabled":true,"ipv4Pool":"198.18.0.0/15"},"servers":[{"tag":"dns-rules","address":"1.1.1.1","port":53}],"dialTag":"dns-out"}""",
            dns
        )
        val out = session.json().list("outbounds").last().getValue("settings").jsonObject
        assertEquals("192.0.2.53", out["rewriteAddress"].text())
        assertEquals(listOf("9.9.9.9"), out["rewriteFallbacks"].texts())
        assertEquals("g0-line", out.list("rules").last()["balancerTag"].text())
        val blocked = build(input(list(listOf(GroupRule(group("Fast"), names = listOf("full:a.example.com"))), rest = GroupTarget.Block())))
        // Whatever the rest is, the names' other questions go through a server.
        val asked = blocked.json().list("outbounds").last().getValue("settings").jsonObject.list("rules").last()
        assertEquals("forward", asked["action"].text())
        assertEquals("g0-line", asked["balancerTag"].text())
    }

    @Test fun aRestPastTheServersSendsTheTunnelsOwnThroughTheFirstGroupWithOne() {
        val unused = choose("Hidden", server("Unused")).copy(hidden = true)
        val none = choose("No VPN", GroupTarget.Direct(), GroupTarget.Block())
        val video = choose("Video", server("Amsterdam"))
        val groups = listOf(unused, none, video)
        val rules = listOf(GroupRule(group("No VPN"), names = listOf("full:a.example.com")))
        val custom = CustomRules.of(emptyList(), listOf("via.example.com", "203.0.113.128/25"))
        for (rest in listOf(GroupTarget.Direct(), GroupTarget.Block(), group("No VPN"))) {
            val session = build(input(list(rules, groups = groups, rest = rest), custom = custom))
            val written = session.json().list("routing", "rules")
            assertEquals("Video", session.target(written[0]), "the line login, rest $rest")
            assertEquals("Video", session.target(written[2]), "the rules' resolver")
            val own = session.listRules()
            assertEquals(listOf("Video", "Video"), own.take(2).map { session.target(it) }, "through the tunnel")
            assertEquals(rest.name, session.target(own.last()), "the rest goes where the list says")
            assertEquals(1, session.servers)
        }
        // Only where no other group has a server is a hidden one taken.
        val last = build(input(list(rules, groups = listOf(unused, none), rest = GroupTarget.Direct())))
        assertEquals("Hidden", last.target(last.json().list("routing", "rules")[0]))
        // A rest with a server is the line itself.
        val through = build(input(list(groups = groups, rest = group("Video"))))
        assertEquals("Video", through.target(through.json().list("routing", "rules")[0]))
    }

    /** What a config's reader makes of groups whose servers are in a list inside it that has not come yet. */
    @Test fun aGroupThatWaitsForItsServersLetsNothingThrough() {
        val office = choose("Office", GroupTarget.Block(), kind = GroupKind.FASTEST)
        val mail = choose("Mail", GroupTarget.Block(), GroupTarget.Direct())
        val video = choose("Video", server("Amsterdam"))
        val rules = listOf(office, mail).map { GroupRule(group(it.name), names = listOf("full:${it.name.lowercase()}.example.com")) }
        for (rest in listOf(video, office)) {
            val session = build(input(list(rules, groups = listOf(office, mail, video), rest = group(rest.name))))
            val (toOffice, toMail, toRest) = session.listRules()
            assertEquals(listOf("Office", "Mail", rest.name), listOf(toOffice, toMail, toRest).map { session.target(it) })
            assertEquals(listOf("block"), session.balancer("Office")["members"].texts())
            assertEquals(listOf("block", "direct"), session.balancer("Mail")["members"].texts())
            // The session's own questions have a server to go by all the same.
            assertEquals("Video", session.target(session.json().list("routing", "rules")[0]))
        }
    }

    @Test fun aListThatIsNotHereYetSendsNothingPastTheTunnelForWantOfIt() {
        val video = choose("Video", server("Amsterdam"))
        val open = choose("Open", GroupTarget.Direct(), server("Amsterdam"))
        val set = RuleSet("blocked", SetBehavior.DOMAIN, SetFormat.MRS, "https://sets.example.org/b")
        val wanted = GroupRule(group("Video"), sets = listOf("blocked"))
        val country = GroupRule(server("Amsterdam"), names = listOf("geosite:youtube"))
        for (rule in listOf(wanted, country, wanted.copy(to = group("Open")))) {
            for (rest in listOf(GroupTarget.Direct(), group("Open"))) {
                val session = build(input(list(listOf(rule), groups = listOf(video, open), rest = rest, sets = listOf(set))))
                val written = session.json().list("routing", "rules")
                assertEquals(session.target(written[0]), session.target(written.last()), "$rule, rest $rest")
                assertEquals(listOf(CoreGroups.REST_BY_THE_LINE), session.notes)
            }
        }
        // Here, or a rule that never led to a server: the rest goes where the list says.
        val here = build(input(list(listOf(wanted), groups = listOf(video), rest = GroupTarget.Direct(), sets = listOf(set)),
            sets = mapOf("blocked" to SetEntry(names = "sets.dat:a"))))
        val harmless = build(input(list(
            listOf(GroupRule(GroupTarget.Direct(), sets = listOf("blocked")), GroupRule(GroupTarget.Block(), names = listOf("geosite:ads"))),
            groups = listOf(video), rest = GroupTarget.Direct(), sets = listOf(set)
        )))
        for (session in listOf(here, harmless)) {
            assertEquals("DIRECT", session.target(session.json().list("routing", "rules").last()))
            assertEquals(emptyList(), session.notes)
        }
    }

    @Test fun whatAPlatformCannotTellIsLeftOut() {
        val rules = listOf(
            GroupRule(group("Fast"), programs = listOf("name:app", "path-regexp:^/opt/x$")),
            GroupRule(group("Fast"), programs = listOf("path-regexp:^/opt/y$"), network = "udp", allOf = true),
        )
        fun programs(support: ProgramSupport) = build(input(list(rules), programs = support))
        val phone = programs(ProgramSupport.NONE)
        assertEquals(1, phone.listRules().size)
        assertEquals(mapOf("PROCESS" to 3), phone.leftOut)
        assertTrue(!phone.namesPrograms)
        val android = programs(ProgramSupport.BY_NAME)
        assertEquals(listOf(listOf("name:app"), emptyList()), android.listRules().map { it["process"].texts() })
        assertEquals(mapOf("PROCESS" to 2), android.leftOut)
        val computer = programs(ProgramSupport.BY_PATH)
        assertEquals(3, computer.listRules().size)
        assertTrue(computer.namesPrograms)
        // A port the tunnel comes in by reads the program's side from the login.
        val port = CoreConfig.groups(input(list(rules)), login)
        assertTrue("userCarriesSource" in port.config)
        assertTrue("userCarriesSource" !in CoreConfig.groups(input(list()), login).config)
    }

    @Test fun setsAndCountryListsAreNamedWhereTheyAreThere() {
        val sets = listOf(
            RuleSet("names", SetBehavior.DOMAIN, SetFormat.MRS, "https://sets.example.com/n"),
            RuleSet("nets", SetBehavior.IPCIDR, SetFormat.MRS, "https://sets.example.com/a"),
            RuleSet("rules", SetBehavior.CLASSICAL, SetFormat.YAML, "https://sets.example.com/c"),
        )
        val rules = listOf(
            GroupRule(group("Fast"), sets = listOf("nets", "names", "rules")),
            GroupRule(group("Fast"), sets = listOf("names", "nets"), network = "udp", allOf = true),
            GroupRule(group("Fast"), sets = listOf("rules"), network = "udp", allOf = true),
            GroupRule(group("Fast"), sets = listOf("names", "gone"), network = "udp", allOf = true),
            GroupRule(group("Fast"), names = listOf("geosite:video", "geosite:gone", "full:a.example.com")),
            GroupRule(group("Fast"), addresses = listOf("geoip:private", "geoip:zz"), resolve = false),
        )
        val classical = SetEntry(
            names = "s.dat:c2",
            addresses = "s.dat:c2-ip",
            rest = listOf(GroupRule(GroupTarget.Direct(), ports = listOf("443")), GroupRule(GroupTarget.Direct(), network = "tcp")),
            leftOut = 3,
        )
        val session = build(
            input(
                list(rules, sets = sets),
                sets = mapOf("names" to SetEntry(names = "s.dat:c0"), "nets" to SetEntry(addresses = "s.dat:c1"), "rules" to classical),
                geo = mapOf("geosite:video" to "g.dat:c3")
            )
        )
        val written = session.listRules().dropLast(1)
        val none = emptyList<String>()
        assertEquals(
            listOf(
                listOf("ext:s.dat:c0", "ext:s.dat:c2") to none,
                none to listOf("ext:s.dat:c1", "ext:s.dat:c2-ip"),
                // The classical set's lines that no entry holds, with the same target.
                none to none,
                none to none,
                listOf("ext:s.dat:c0") to listOf("ext:s.dat:c1"),
                // Names or addresses of a classical set, each with the rest of the `AND`.
                listOf("ext:s.dat:c2") to none,
                none to listOf("ext:s.dat:c2-ip"),
                none to none,
                listOf("ext:g.dat:c3", "full:a.example.com") to none,
                none to XrayConfig.PRIVATE_RANGES,
            ),
            written.map { it["domain"].texts() to it["ip"].texts() }
        )
        assertEquals(listOf(0, 0, 0, 0, 1, 2, 2, 2, 4, 5), session.rules.filterNotNull())
        // A set that is not there, the line that says TCP inside an `AND` with UDP, and the three lines
        // of the classical set no rule is made of, for each of the two rules that name it.
        assertEquals(mapOf("RULE-SET" to 8, "GEOSITE" to 1, "GEOIP" to 1), session.leftOut)
    }

    @Test fun aServerTheCoreRefusesIsTakenOutOfItsGroups() {
        val refused = spec("ss://${"aes-192-gcm:made-up"}@203.0.113.7:8388#r")
        val groups = list(
            listOf(GroupRule(group("Only"), names = listOf("full:a.example.com")), GroupRule(server("Refused"), names = listOf("full:b.example.com"))),
            groups = listOf(choose("Only", server("Refused")), choose("Main 🌍", group("Only"), server("Refused"), server("Berlin"))),
        )
        val session = build(input(groups, of = servers + ("Refused" to refused)))
        assertEquals(listOf("s0"), session.balancer("Main 🌍")["members"].texts())
        assertEquals(1, session.listRules().size)
        assertEquals(mapOf("server" to 1, "group" to 1, "rule" to 2), session.leftOut)
        // A rest that is gone goes through the first group that is left.
        val moved = build(input(groups.copy(rest = group("Only")), of = servers + ("Refused" to refused)))
        assertEquals("Main 🌍", moved.target(moved.listRules().single()))
    }

    @Test fun overTheLimitTheChosenServerStays() {
        val session = build(input(list(), limit = 1, choices = mapOf("Main 🌍" to "Berlin")))
        assertEquals(1, session.servers)
        assertEquals("Berlin", session.tags["s0"])
        assertEquals(1, session.leftOut["limit"])
        val many = List(CoreGroups.MAX_LIST_RULES + 10) { GroupRule(group("Fast"), names = listOf("full:r$it.example.com")) }
        val long = build(input(list(many)))
        assertEquals(CoreGroups.MAX_LIST_RULES + 1, long.listRules().size)
        assertEquals(10, long.leftOut["limit"])
    }

    @Test fun theirOwnSitesStandAfterTheLocalNetworkAndBeforeEveryOtherRule() {
        val rules = listOf(GroupRule(group("Fast"), names = listOf("domain:listed.example.com")))
        val custom = CustomRules.of(listOf("mine.example.com"), emptyList())
        val session = build(
            input(list(rules, groups = listOf(main, fast)), custom = custom).copy(
                sites = listOf(
                    OwnSite("x", "example.com", GroupTarget.Direct()),
                    OwnSite("x", "a.example.com", server("Unused")),
                    OwnSite("x", "198.51.100.0/24", GroupTarget.Block()),
                    OwnSite("x", "gone.example.com", server("Left the list")),
                    OwnSite("x", "lost.example.com", group("Left the list too")),
                )
            )
        )
        val written = session.json().list("routing", "rules")
        val names = written.map { (it["domain"].texts() + it["ip"].texts()).firstOrNull() }
        val own = listOf("198.51.100.0/24", "domain:a.example.com", "domain:example.com")
        // The narrower first: a range by its length, a name by its labels.
        assertEquals(own, names.filter { it in own })
        assertTrue(names.indexOf(XrayConfig.PRIVATE_RANGES.first()) < names.indexOf(own.first()), "$names")
        assertTrue(names.indexOf(own.last()) < names.indexOf("domain:mine.example.com"), "$names")
        assertTrue(names.indexOf(own.last()) < names.indexOf("domain:listed.example.com"), "$names")
        // A server only their own site names gets an outbound.
        assertTrue("Unused" in session.tags.values)
        assertEquals("Unused", session.target(written[names.indexOf("domain:a.example.com")]))
        // One whose target left the list goes through a server, never directly, and is counted.
        for (gone in listOf("domain:gone.example.com", "domain:lost.example.com")) {
            assertEquals(session.target(written[0]), session.target(written[names.indexOf(gone)]), gone)
        }
        assertEquals(2, session.leftOut["site"])
        // None of them is a rule of the list's.
        assertEquals(session.rules.size, written.size)
        assertNull(session.rules[names.indexOf("domain:a.example.com")])
    }

    @Test fun nothingToChooseIsSaidInWords() {
        val nobody = list(groups = listOf(choose("Main 🌍", server("gone"), GroupTarget.Direct())))
        val failure = assertFailsWith<IllegalArgumentException> { build(input(nobody)) }
        assertEquals(CoreGroups.NOTHING_TO_CHOOSE, failure.message)
        assertFailsWith<IllegalArgumentException> { build(input(list(), of = emptyMap())) }
    }

    @Test fun theComputersInboundsAreTheirPlans() {
        val session = CoreInbound.groups(input(list()), CoreInbound.Plan(CoreInbound.Proxy(2080)))
        val inbounds = session.json().list("inbounds")
        assertEquals("noauth", inbounds.single().getValue("settings").jsonObject["auth"].text())
        assertEquals(build(input(list())).tags, session.tags)
    }

    @Test
    fun besideATunnelTheAppsOwnPortGoesByTheLine() {
        val groups = input(list())
        val system = CoreInbound.groups(groups, CoreInbound.Plan(CoreInbound.System(10808, login)))
        val first = system.json().list("routing", "rules").first()
        assertEquals(listOf(login.username), first["user"].texts())
        assertEquals("g0-line", first["balancerTag"].text())
        // A proxy's port is the other programs' too: they go by the rules.
        val proxy = CoreInbound.groups(groups, CoreInbound.Plan(CoreInbound.Proxy(10808, login)))
        assertTrue(proxy.json().list("routing", "rules").none { it["user"] != null })
    }

    @Test
    fun theSessionSaysWhatItsTagsAndRulesStandFor() {
        val rules = listOf(
            GroupRule(group("Fast"), names = listOf("full:a.example.com"), addresses = listOf("198.51.100.0/24")),
            GroupRule(GroupTarget.Direct(), names = listOf("full:b.example.com")),
        )
        val session = build(input(list(rules)))
        val written = session.json().list("routing", "rules")
        assertEquals(written.size, session.rules.size)
        // A rule with names and addresses is two of the core's, both the list's first.
        assertEquals(listOf(0, 0, 1), session.rules.filterNotNull())
        val main = session.groups.single { it.name == "Main 🌍" }
        assertEquals(listOf("Fast", "Berlin", "No VPN"), main.members.keys.toList())
        val balancers = session.json().list("routing", "balancers")
        assertEquals(session.groups.map { it.tag } + session.groups.mapNotNull { it.twin?.tag }, balancers.map { it["tag"].text() })
    }
}
