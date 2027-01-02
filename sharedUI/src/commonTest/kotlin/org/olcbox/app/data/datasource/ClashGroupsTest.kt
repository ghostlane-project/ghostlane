package org.olcbox.app.data.datasource

import kotlinx.serialization.json.Json
import org.olcbox.app.data.model.GroupCheck
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupRule
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.ListGroupsLimits
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.RuleSet
import org.olcbox.app.data.model.SetBehavior
import org.olcbox.app.data.model.SetFormat
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/** The groups, rules and sets of a Clash config ([clashGroups]). */
class ClashGroupsTest {
    private val names = listOf("🇩🇪 Berlin", "🇳🇱 Amsterdam", "US 1", "US 2")

    private fun proxy(name: String, type: String = "trojan") =
        "  - {name: \"$name\", type: $type, server: ${if (type == "ss") "ss" else "a"}.example.com, port: 443, password: made-up${if (type == "ss") ", cipher: aes-128-gcm" else ""}}"

    private val proxies = buildString {
        appendLine("proxies:")
        appendLine(proxy("🇩🇪 Berlin"))
        appendLine(proxy("🇳🇱 Amsterdam"))
        appendLine(proxy("US 1"))
        appendLine(proxy("US 2", "ss"))
        appendLine("  - {name: No VPN, type: direct}")
        appendLine("  - {name: Nowhere, type: reject}")
        appendLine("  - {name: DNS-OUT, type: dns}")
    }

    private val usual = """
        proxy-groups:
          - {name: Main, type: select, proxies: [Auto, "🇩🇪 Berlin", DIRECT]}
          - {name: Auto, type: url-test, proxies: ["🇩🇪 Berlin", US 1], url: "https://check.example.com/g", interval: 60, tolerance: 150}
          - {name: Video, type: fallback, proxies: [US 1, US 2], hidden: true, icon: "https://icons.example.com/v.png"}
          - {name: Home, type: select, proxies: [No VPN, Main]}
          - {name: Ads, type: select, proxies: [REJECT, DIRECT]}
    """.trimIndent()

    private fun config(groups: String = usual, rules: List<String> = emptyList(), more: String = "") =
        proxies + groups + "\n" + more + "\nrules:\n" + rules.joinToString("\n") { "  - '${it.replace("'", "''")}'" } + "\n"

    private fun read(text: String, servers: List<String> = names): ListGroups = assertNotNull(readClashGroups(text, servers.toSet()))

    private fun rules(vararg lines: String, more: String = ""): ListGroups = read(config(rules = lines.toList(), more = more))

    private val main = GroupTarget.Group("Main")
    private val direct = GroupTarget.Direct()
    private val block = GroupTarget.Block()

    @Test fun groupsStandAsTheConfigWritesThem() {
        val groups = read(config(rules = listOf("MATCH,Main"))).groups.associateBy { it.name }
        assertEquals(listOf("Main", "Auto", "Video", "Home", "Ads"), groups.keys.toList())
        val auto = groups.getValue("Auto")
        assertEquals(GroupKind.FASTEST, auto.kind)
        assertEquals(GroupCheck(url = "https://check.example.com/g", interval = 60, tolerance = 150), auto.check)
        val video = groups.getValue("Video")
        assertEquals(GroupKind.FIRST_ALIVE, video.kind)
        assertEquals(true, video.hidden)
        assertEquals("https://icons.example.com/v.png", video.icon)
        assertEquals(GroupCheck(), video.check)
        assertEquals(
            listOf(GroupTarget.Group("Auto"), GroupTarget.Server("🇩🇪 Berlin"), GroupTarget.Direct()),
            groups.getValue("Main").members
        )
        assertEquals("Auto", groups.getValue("Main").first)
        // A list's own name for DIRECT stays.
        assertEquals(GroupTarget.Direct("No VPN"), groups.getValue("Home").members.first())
        assertEquals(listOf(GroupTarget.Block(), GroupTarget.Direct()), groups.getValue("Ads").members)
    }

    @Test fun theKindsOfGroup() {
        val groups = read(
            config(
                """
                |proxy-groups:
                |  - {name: A, type: load-balance, proxies: [US 1]}
                |  - {name: B, type: load-balance, strategy: sticky-sessions, proxies: [US 1]}
                |  - {name: C, type: load-balance, strategy: round-robin, proxies: [US 1]}
                |  - {name: D, type: relay, proxies: [US 1, US 2]}
                |  - {name: E, type: smart, proxies: [US 1]}
                |  - {name: F, type: select, proxies: [D, E, US 2], default-selected: US 2}
                """.trimMargin(),
                rules = listOf("DOMAIN,one.example.com,D", "DOMAIN,two.example.com,E", "MATCH,F")
            )
        )
        assertEquals(
            listOf("A" to GroupKind.BY_SITE, "B" to GroupKind.BY_SITE, "C" to GroupKind.IN_TURN, "F" to GroupKind.SELECT),
            groups.groups.map { it.name to it.kind }
        )
        assertEquals(listOf(GroupTarget.Server("US 2")), groups.group("F")!!.members)
        assertTrue(groups.rules.isEmpty())
        assertEquals(mapOf("relay" to 1, "group" to 1, "DOMAIN" to 2), groups.leftOut)
    }

    @Test fun everyNameRuleInTheCoresForms() {
        val read = rules(
            "DOMAIN,One.example.com,Main",
            "DOMAIN-SUFFIX,+.two.example.com,Main",
            "DOMAIN-KEYWORD,Tube,Main",
            "DOMAIN-REGEX,^a{1,2}\\.example\\.com$,Main",
            "DOMAIN-WILDCARD,*.three.example.com,Main",
            "DOMAIN-WILDCARD,*video*,Main",
            "DOMAIN-WILDCARD,a?.example.com,Main",
            "DOMAIN-WILDCARD,plain.example.com,Main",
            "GEOSITE,Category-Ads-All,Main",
            "DOMAIN,пример.example,Main",
            "MATCH,DIRECT"
        )
        assertEquals(
            listOf(
                GroupRule(
                    main,
                    names = listOf(
                        "full:one.example.com", "domain:two.example.com", "keyword:tube",
                        "regexp:^a{1,2}\\.example\\.com$", "regexp:^.*\\.three\\.example\\.com$", "keyword:video",
                        "regexp:^a.\\.example\\.com$", "full:plain.example.com", "geosite:category-ads-all",
                        "full:xn--e1afmkfd.example"
                    )
                )
            ),
            read.rules
        )
        assertEquals(direct, read.rest)
        assertEquals(emptyMap(), read.leftOut)
    }

    @Test fun addressesPortsAndNetworks() {
        val read = rules(
            "IP-CIDR,203.0.113.7/24,DIRECT,no-resolve",
            "IP-CIDR6,2001:db8::1/32,DIRECT,no-resolve",
            "IP-CIDR,198.51.100.0/24,DIRECT",
            "GEOIP,LAN,DIRECT",
            "GEOIP,RU,DIRECT",
            "DST-PORT,80/443,Main",
            "DST-PORT,2000-1000,Main",
            "SRC-PORT,5000,Main",
            "NETWORK,UDP,Main",
            "NETWORK,udp,Main",
            "NETWORK,tcp,Main",
            "DST-PORT,70000,Main",
            "NETWORK,icmp,Main",
            "IP-CIDR,example.com,Main",
            "MATCH,Main"
        )
        assertEquals(
            listOf(
                GroupRule(direct, addresses = listOf("203.0.113.0/24", "2001:db8::/32"), resolve = false),
                GroupRule(direct, addresses = listOf("198.51.100.0/24", "geoip:private", "geoip:ru")),
                GroupRule(main, ports = listOf("80", "443", "1000-2000")),
                GroupRule(main, sourcePorts = listOf("5000")),
                GroupRule(main, network = "udp"),
                GroupRule(main, network = "tcp")
            ),
            read.rules
        )
        assertEquals(mapOf("DST-PORT" to 1, "NETWORK" to 1, "IP-CIDR" to 1), read.leftOut)
    }

    @Test fun programsInEveryForm() {
        val read = rules(
            "PROCESS-NAME,Telegram.exe,Main",
            "PROCESS-PATH,C:\\Program Files\\a (x86)\\b.exe,Main",
            "PROCESS-NAME-REGEX,(?i).*discord.*,Main",
            "PROCESS-NAME-REGEX,^com\\.Example\\.,Main",
            "PROCESS-PATH-REGEX,/opt/[a-z]{1,3}/,Main",
            "PROCESS-NAME-WILDCARD,*gram?,Main",
            "PROCESS-PATH-WILDCARD,/usr/*/x,Main",
            "PROCESS-NAME-REGEX,(?!no)yes,Main",
            "PROCESS-NAME-REGEX,(a)\\1,Main",
            "PROCESS-NAME-REGEX,a++,Main",
            "PROCESS-NAME-REGEX,(,Main",
            "MATCH,DIRECT"
        )
        assertEquals(
            listOf(
                GroupRule(
                    main,
                    programs = listOf(
                        "name:Telegram.exe",
                        "path-regexp:^C:\\\\Program Files\\\\a \\(x86\\)\\\\b\\.exe$",
                        "regexp:(?i).*discord.*",
                        "regexp:(?i)^com\\.Example\\.",
                        "path-regexp:/opt/[a-z]{1,3}/",
                        "regexp:^.*gram.$",
                        "path-regexp:^/usr/.*/x$"
                    )
                )
            ),
            read.rules
        )
        assertEquals(mapOf("PROCESS-NAME-REGEX" to 4), read.leftOut)
    }

    @Test fun logicBecomesConditionsOrSeveralRules() {
        val read = rules(
            "AND,((NETWORK,udp),(DST-PORT,443)),REJECT-DROP",
            "OR,((DST-PORT,5223),(DOMAIN-SUFFIX,push.example.com),(DOMAIN-SUFFIX,fcm.example.com)),DIRECT",
            "AND,((OR,((DOMAIN,a.example.com),(IP-CIDR,203.0.113.0/24,no-resolve))),(NETWORK,udp)),Main",
            "NOT,((DOMAIN,b.example.com)),Main",
            "AND,((DOMAIN,c.example.com),(DOMAIN-KEYWORD,d)),Main",
            "AND,((NOT,((DOMAIN,e.example.com))),(NETWORK,udp)),Main",
            "SUB-RULE,(NETWORK,udp),other",
            "SUB-RULE,(NETWORK,udp),Main",
            "SRC-IP-CIDR,192.0.2.0/24,Main",
            "IP-CIDR,192.0.2.0/24,Main,src",
            "DSCP,4,Main",
            "UID,1000,Main",
            "IN-TYPE,SOCKS,Main",
            "WHATEVER,1,Main",
            "MATCH,Main"
        )
        assertEquals(
            listOf(
                GroupRule(block, network = "udp", ports = listOf("443"), allOf = true),
                GroupRule(direct, ports = listOf("5223")),
                GroupRule(direct, names = listOf("domain:push.example.com", "domain:fcm.example.com")),
                GroupRule(main, names = listOf("full:a.example.com"), network = "udp", allOf = true),
                GroupRule(main, addresses = listOf("203.0.113.0/24"), network = "udp", resolve = false, allOf = true)
            ),
            read.rules
        )
        assertEquals(
            mapOf(
                "NOT" to 2, "AND" to 1, "SUB-RULE" to 2, "SRC-IP-CIDR" to 1, "SRC" to 1,
                "DSCP" to 1, "UID" to 1, "IN-TYPE" to 1, "other" to 1
            ),
            read.leftOut
        )
    }

    @Test fun setsAreNamedOrWrittenInPlace() {
        val more = """
            rule-providers:
              sites: {type: http, behavior: domain, format: mrs, url: "https://sets.example.com/s.mrs", interval: 86400}
              nets: {type: http, behavior: ipcidr, format: text, url: "https://sets.example.com/n.txt"}
              many: {type: http, behavior: classical, url: "https://sets.example.com/c.yaml"}
              unused: {type: http, behavior: domain, url: "https://sets.example.com/u.yaml"}
              plain: {type: http, behavior: domain, url: "http://sets.example.com/p.yaml"}
              local: {type: file, behavior: domain, path: ./x.yaml}
              bad: {type: http, behavior: classical, format: mrs, url: "https://sets.example.com/b.mrs"}
              names: {type: inline, behavior: domain, payload: ["+.in.example.com", ".under.example.com", "*.one.example.com", "exact.example.com", "a/b"]}
              ips: {type: inline, behavior: ipcidr, payload: [10.0.0.0/8, 'fc00::/7', nonsense]}
              lines: {type: inline, behavior: classical, payload: ["DOMAIN,l.example.com", "IP-CIDR,203.0.113.0/24", "DST-PORT,22", "RULE-SET,sites", "MATCH,x"]}
        """.trimIndent()
        val read = rules(
            "RULE-SET,sites,Main,no-resolve",
            "RULE-SET,nets,Main,no-resolve",
            "RULE-SET,many,Main",
            "RULE-SET,plain,Main",
            "RULE-SET,local,Main",
            "RULE-SET,bad,Main",
            "RULE-SET,missing,Main",
            "RULE-SET,names,DIRECT",
            "RULE-SET,ips,DIRECT,no-resolve",
            "RULE-SET,lines,REJECT,no-resolve",
            "MATCH,Main",
            more = more
        )
        assertEquals(
            listOf(
                GroupRule(main, sets = listOf("sites")),
                GroupRule(main, sets = listOf("nets"), resolve = false),
                GroupRule(main, sets = listOf("many")),
                GroupRule(
                    direct,
                    names = listOf(
                        "domain:in.example.com", "regexp:^.+\\.under\\.example\\.com$",
                        "regexp:^[^.]+\\.one\\.example\\.com$", "full:exact.example.com"
                    )
                ),
                GroupRule(direct, addresses = listOf("10.0.0.0/8", "fc00::/7"), resolve = false),
                GroupRule(block, names = listOf("full:l.example.com")),
                GroupRule(block, addresses = listOf("203.0.113.0/24"), resolve = false),
                GroupRule(block, ports = listOf("22"))
            ),
            read.rules
        )
        assertEquals(
            listOf(
                RuleSet("sites", SetBehavior.DOMAIN, SetFormat.MRS, "https://sets.example.com/s.mrs", 86400),
                RuleSet("nets", SetBehavior.IPCIDR, SetFormat.TEXT, "https://sets.example.com/n.txt"),
                RuleSet("many", SetBehavior.CLASSICAL, SetFormat.YAML, "https://sets.example.com/c.yaml")
            ),
            read.sets
        )
        // plain, local, bad, missing, one line of `names` and one of `ips`; then `lines`'s own two.
        assertEquals(mapOf("RULE-SET" to 7, "MATCH" to 1), read.leftOut)
    }

    @Test fun setsInLogic() {
        val more = """
            rule-providers:
              sites: {type: http, behavior: domain, url: "https://sets.example.com/s"}
              nets: {type: http, behavior: ipcidr, url: "https://sets.example.com/n"}
              other: {type: http, behavior: domain, url: "https://sets.example.com/o"}
        """.trimIndent()
        val read = rules(
            "OR,((RULE-SET,sites),(RULE-SET,nets)),Main",
            "AND,((RULE-SET,nets),(NETWORK,udp),(DST-PORT,19200-19500)),Main",
            "AND,((RULE-SET,sites),(RULE-SET,nets)),DIRECT",
            "AND,((RULE-SET,sites),(RULE-SET,other)),DIRECT",
            "AND,((RULE-SET,sites),(DOMAIN,a.example.com)),DIRECT",
            "MATCH,Main",
            more = more
        )
        assertEquals(
            listOf(
                GroupRule(main, sets = listOf("sites", "nets")),
                GroupRule(main, sets = listOf("nets"), network = "udp", ports = listOf("19200-19500"), allOf = true),
                GroupRule(direct, sets = listOf("sites", "nets"), allOf = true)
            ),
            read.rules
        )
        assertEquals(mapOf("AND" to 2), read.leftOut)
        assertEquals(listOf("sites", "nets"), read.sets.map { it.name })
    }

    @Test fun passAndCompatible() {
        val read = read(
            config(
                """
                |proxy-groups:
                |  - {name: Skip, type: select, proxies: [PASS, DIRECT]}
                |  - {name: Through, type: select, proxies: [Skip, US 1]}
                |  - {name: Later, type: select, proxies: [US 1, PASS]}
                |  - {name: Like direct, type: select, proxies: [COMPATIBLE]}
                """.trimMargin(),
                rules = listOf(
                    "DOMAIN,a.example.com,Skip", "DOMAIN,b.example.com,Through", "DOMAIN,c.example.com,PASS",
                    "DOMAIN,d.example.com,COMPATIBLE", "MATCH,Later"
                )
            )
        )
        assertEquals(listOf("Later", "Like direct"), read.groups.map { it.name })
        assertEquals(listOf(GroupTarget.Server("US 1")), read.group("Later")!!.members)
        assertEquals(listOf(GroupRule(direct, names = listOf("full:d.example.com"))), read.rules)
        assertEquals(mapOf("DOMAIN" to 3), read.leftOut)
    }

    @Test fun whoAGroupTakes() {
        val groups = """
            proxy-groups:
              - {name: All, type: select, include-all: true}
              - {name: Only US, type: select, include-all-proxies: true, filter: "(?i)us"}
              - {name: Two, type: select, include-all: true, filter: "Amsterdam`US 1"}
              - {name: Not US, type: select, include-all: true, exclude-filter: "US|VPN", exclude-type: "Reject|dns"}
              - {name: No ss, type: select, include-all: true, exclude-type: "Shadowsocks|direct|reject|dns"}
              - {name: Listed, type: select, proxies: [US 2, Nowhere], include-all: true, filter: Berlin}
              - {name: Empty, type: select, include-all: true, filter: Paris}
              - {name: Held, type: select, include-all: true, filter: Paris, empty-fallback: REJECT}
              - {name: Slow, type: select, include-all: true, filter: "^(a+)+b"}
              - {name: Broken, type: select, include-all: true, filter: "("}
              - {name: Far, type: select, use: [remote]}
              - {name: Gone, type: select, proxies: [dropped, DNS-OUT]}
        """.trimIndent()
        val read = read(config(groups, rules = listOf("DOMAIN,a.example.com,Empty", "MATCH,All"), more = "proxy-providers: {remote: {type: http}}"))
        val members = read.groups.associate { group -> group.name to group.members.map { it.name } }
        assertEquals(listOf("No VPN", "Nowhere", "US 1", "US 2", "🇩🇪 Berlin", "🇳🇱 Amsterdam"), members["All"])
        assertEquals(listOf("US 1", "US 2"), members["Only US"])
        // Beside a nested list, here or not, the patterns are an order too; without one they find name by name.
        assertEquals(listOf("🇳🇱 Amsterdam", "US 1"), members["Two"])
        assertEquals(
            listOf("US 1", "🇳🇱 Amsterdam"),
            read(config(groups, rules = listOf("MATCH,All"))).group("Two")!!.members.map { it.name }
        )
        // "No VPN" has a VPN in it, and goes too.
        assertEquals(listOf("🇩🇪 Berlin", "🇳🇱 Amsterdam"), members["Not US"])
        assertEquals(listOf("US 1", "🇩🇪 Berlin", "🇳🇱 Amsterdam"), members["No ss"])
        assertEquals(listOf("US 2", "Nowhere", "🇩🇪 Berlin"), members["Listed"])
        assertEquals(listOf(GroupTarget.Block()), read.group("Held")!!.members)
        assertNull(read.group("Empty"))
        assertNull(read.group("Slow"))
        assertNull(read.group("Broken"))
        assertNull(read.group("Far"))
        assertNull(read.group("Gone"))
        // Each group that would have taken a provider's servers: the seven `include-all` ones run here, and `Far`.
        assertEquals(8, read.leftOut["proxy-providers"])
        assertEquals(2, read.leftOut["filter"])
        assertEquals(1, read.leftOut["DOMAIN"])
    }

    @Test fun groupsInGroupsAndCircles() {
        val read = read(
            config(
                """
                |proxy-groups:
                |  - {name: A, type: select, proxies: [B, US 1]}
                |  - {name: B, type: select, proxies: [C]}
                |  - {name: C, type: select, proxies: [A, US 2]}
                |  - {name: Self, type: select, proxies: [Self]}
                |  - {name: A, type: select, proxies: [US 2]}
                |  - {name: US 1, type: select, proxies: [US 2]}
                """.trimMargin(),
                rules = listOf("DOMAIN,a.example.com,Self", "MATCH,A")
            )
        )
        assertEquals(listOf("A", "B", "C"), read.groups.map { it.name })
        assertEquals(listOf(GroupTarget.Server("US 2")), read.group("C")!!.members)
        assertEquals(mapOf("cycle" to 2, "group" to 3, "DOMAIN" to 1), read.leftOut)
    }

    @Test fun groupsNoDeeperThanTheCoreTakes() {
        val chain = (1..12).joinToString("\n") { "  - {name: G$it, type: select, proxies: [G${it + 1}, US 1]}" }
        val read = read(config("proxy-groups:\n$chain\n  - {name: G13, type: select, proxies: [US 1]}", listOf("MATCH,G1")))
        val groups = read.groups.associateBy { it.name }
        fun depth(name: String): Int =
            1 + (groups.getValue(name).members.filterIsInstance<GroupTarget.Group>().maxOfOrNull { depth(it.name) } ?: 0)
        assertTrue(groups.keys.all { depth(it) <= ListGroupsLimits.GROUP_DEPTH })
        assertTrue((read.leftOut["limit"] ?: 0) > 0)
    }

    @Test fun aGroupWhoseStartIsGoneDoesNotStartOnDirect() {
        fun groups(members: String, kind: String = "select", more: String = "") = readClashGroups(
            config(
                """
                proxy-groups:
                - {name: AUTO, type: url-test, use: [provider1]}
                - {name: PROXY, type: $kind, proxies: [$members]}
                - {name: Other, type: select, proxies: [US 1]}
                """.trimIndent(),
                listOf("MATCH,PROXY"), more
            ),
            names.toSet()
        )?.group("PROXY")
        for (kind in listOf("select", "fallback")) {
            assertEquals(names.first(), groups("AUTO, DIRECT, ${names.first()}", kind)?.first, kind)
        }
        // Nothing left that leads anywhere: the group goes, as an empty one does.
        assertNull(groups("AUTO, DIRECT, REJECT"))
        // One the author wrote of DIRECT and REJECT alone stays.
        assertEquals("DIRECT", groups("DIRECT, REJECT")?.first)
        assertEquals("DIRECT", groups("DIRECT, ${names.first()}")?.first)
    }

    @Test fun aFilterCannotKeepTheReaderComputing() {
        val long = "a".repeat(200)
        fun read(vararg filters: String): ListGroups = assertNotNull(
            readClashGroups(
                "proxies:\n" + (0 until 20).joinToString("\n") { proxy("$long$it".takeLast(200)) } + "\n" +
                    "proxy-groups:\n" + filters.mapIndexed { at, filter ->
                        "  - {name: G$at, type: select, include-all: true, filter: '$filter'}"
                    }.joinToString("\n") + "\n  - {name: Plain, type: select, proxies: [DIRECT]}\nrules:\n  - MATCH,Plain\n",
                (0 until 20).map { "$long$it".takeLast(200) }.toSet()
            )
        )
        val started = TimeSource.Monotonic.markNow()
        // Too dear by itself: refused before it is run, and the others are run all the same.
        for (dear in listOf(".{0,99}".repeat(100) + "z", ".{0,99}.{0,99}.{0,99}.{0,99}z", "^(a+)+b", "(a|a)".repeat(40) + "z", "^" + "a?".repeat(40) + "z")) {
            val read = read(dear, "a")
            assertNull(read.group("G0"), dear)
            assertNotNull(read.group("G1"), dear)
            assertEquals(1, read.leftOut["filter"], dear)
        }
        // Each look may be taken, and all of them are too many: the list's bound ends them, and the later filters.
        val spent = read("a", ".*a.*a", "a.*a.*a.*b", "a")
        assertEquals(listOf(true, true, false, false), (0..3).map { spent.group("G$it") != null })
        assertEquals(2, spent.leftOut["filter"])
        assertTrue(started.elapsedNow().inWholeMilliseconds < 5_000, "${started.elapsedNow()}")
    }

    @Test fun whatIsRestWithoutMatch() {
        assertEquals(direct, rules("DOMAIN,a.example.com,DIRECT").rest)
        assertEquals(GroupTarget.Group("Auto"), rules("DOMAIN,a.example.com,Auto").rest)
        // Blocking all else is not something to make up.
        assertEquals(main, rules("DOMAIN,a.example.com,REJECT").rest)
        assertEquals(main, rules().rest)
        assertEquals(block, rules("MATCH,REJECT").rest)
        // A `MATCH` that cannot be followed goes through the first group, whatever stands before it.
        assertEquals(main, rules("DOMAIN,a.example.com,DIRECT", "MATCH,Unheard").rest)
        assertEquals(1, rules("MATCH,Unheard").leftOut["MATCH"])
        // A server of the list is a target of its own.
        assertEquals(GroupTarget.Server("US 1"), rules("MATCH,US 1").rest)
        assertEquals(emptyList(), rules("MATCH,Main", "DOMAIN,a.example.com,DIRECT").rules)
    }

    @Test fun modes() {
        val groups = read(config(rules = listOf("DOMAIN,a.example.com,DIRECT"), more = "mode: Global"))
        assertTrue(groups.rules.isEmpty())
        assertEquals(main, groups.rest)
        assertNull(clashGroups(config(more = "mode: direct"), names.toSet()))
    }

    @Test fun aListWithNothingToAddHasNoGroups() {
        val servers = names.toSet()
        val all = "proxy-groups:\n  - {name: P, type: select, proxies: [US 2, US 1, \"🇩🇪 Berlin\", \"🇳🇱 Amsterdam\"]}"
        assertNull(clashGroups(config(all, listOf("DOMAIN,a.example.com,DIRECT", "MATCH,P")), servers))
        assertNull(clashGroups(config("proxy-groups: []"), servers))
        assertNull(clashGroups(proxies, servers))
        assertNull(clashGroups("trojan://made-up@a.example.com:443#a", servers))
        assertNull(clashGroups("""{"outbounds":[],"proxies":[]}""", servers))
        val rule = listOf("DOMAIN,a.example.com,DIRECT", "MATCH,P")
        assertNotNull(clashGroups(config("proxy-groups:\n  - {name: P, type: url-test, proxies: [US 1]}", rule), servers))
        assertNotNull(clashGroups(config("proxy-groups:\n  - {name: P, type: select, proxies: [US 1]}", rule), servers))
        assertNotNull(clashGroups(config(all.replace("US 2, ", "US 2, DIRECT, "), rule), servers))
    }

    @Test fun aListWithoutARuleHasNoGroups() {
        val groups = "proxy-groups:\n  - {name: P, type: url-test, proxies: [US 1]}\n  - {name: Q, type: select, proxies: [P, DIRECT]}"
        assertNull(clashGroups(config(groups), names.toSet()))
        assertNull(clashGroups(config(groups, listOf("MATCH,Q")), names.toSet()))
        assertNotNull(clashGroups(config(groups, listOf("DOMAIN,a.example.com,P", "MATCH,Q")), names.toSet()))
    }

    @Test fun aRepeatedGroupIsTakenWhereItGoesOneWay() {
        fun members(filter: String): List<String>? = read(
            config("proxy-groups:\n  - {name: P, type: select, include-all: true, filter: '$filter'}\n  - {name: Q, type: select, proxies: [US 1]}")
        ).group("P")?.members?.map { it.name }
        val rest = listOf("US 1", "US 2")
        assertEquals(rest, members("^((?!VPN|Nowhere|DNS|Berlin|Amsterdam).)*$"))
        assertEquals(rest, members("(?i)^(?:(?!vpn|nowhere|dns|(berlin|amsterdam)).)+$"))
        assertEquals(rest, members("^(U|S| |1|2)+$"))
        // Where a repeat may go two ways at each character there are more than can be tried.
        assertNull(members("^((?!a).|b)*$"))
        assertNull(members("^(\\w|S)*$"))
        assertNull(members("^" + "a?".repeat(20) + "$"))
        // Nothing has to be there for these to be found, and so they are in every name.
        for (any in listOf("((?!a).|b)*", "(\\w|S)*$", "a?".repeat(20))) assertEquals(6, members(any)?.size, any)
    }

    @Test fun whatTheEngineCannotCompileIsLeftOut() {
        val refused = listOf(
            "a\\h", "\\p{javaLowerCase}", "\\Qx\\E", "[\\w-.]+", "a{,3}", "(?=a)b", "(a)\\1", "a++", "a**", "\\w{400}",
            "(a{30}){30}", "[a&&[b]]", "(?d)a", "\\<a"
        )
        for (pattern in refused) {
            val read = read(config(rules = listOf("DOMAIN-REGEX,$pattern,DIRECT", "MATCH,Main")))
            assertEquals(emptyList(), read.rules, pattern)
        }
        val taken = listOf(
            "^a\\.b$", "\\d{1,3}", "^(\\d{1,3}\\.){3}\\d{1,3}$", "[a-z0-9_-]+\\.x", "(?i)a(?:b|c)*?", "(?<n>a)", "a\\/b", "[^.]+$", "\\bx\\B"
        )
        for (pattern in taken) {
            val read = read(config(rules = listOf("DOMAIN-REGEX,$pattern,DIRECT", "MATCH,Main")))
            assertEquals(1, read.rules.size, pattern)
        }
    }

    @Test fun windowsLinesAByteOrderMarkAndJson() {
        val text = config(rules = listOf("DOMAIN,a.example.com,DIRECT", "MATCH,Main"))
        val plain = read(text)
        assertEquals(plain, read("\uFEFF" + text.replace("\n", "\r\n")))
        val json = """{"proxies":[{"name":"US 1","type":"trojan"}],"proxy-groups":[{"name":"P","type":"url-test","proxies":["US 1"],"interval":120}],"rules":["MATCH,P"]}"""
        assertEquals(120, read(json).groups.single().check.interval)
    }

    @Test fun wrongTypesAreNoCrash() {
        val wrong = listOf(
            "proxy-groups: 7", "proxy-groups: {a: b}", "proxy-groups: [1, [], null, {name: [x]}, {name: x}]",
            "proxy-groups: [{name: P, type: select, proxies: {a: b}, use: 5, interval: [1], filter: [2]}]",
            "proxy-groups: [{name: P, type: url-test, proxies: [US 1, [2], {}, null], interval: -5, timeout: x, tolerance: 1e9, expected-status: {}, url: 5}]"
        )
        val rest = listOf(
            "rules: 5", "rules: [1, [], {a: b}, null, ',', ',,,', 'AND', 'AND,,Main', 'AND,(((,Main', 'AND,((AND,((AND,))),Main', 'RULE-SET,x,Main']",
            "rules: [MATCH]\nrule-providers: 5", "rules: ['RULE-SET,x,P']\nrule-providers: {x: 5}",
            "rules: ['RULE-SET,x,P']\nrule-providers: {x: {type: inline, behavior: classical, payload: 5}}"
        )
        for (groups in wrong) for (rules in rest) readClashGroups(proxies + groups + "\n" + rules, names.toSet())
        val last = read(proxies + wrong.last())
        assertEquals(listOf(GroupTarget.Server("US 1")), last.groups.single().members)
        assertEquals(GroupCheck(), last.groups.single().check.copy(tolerance = 0))
    }

    @Test fun aSetThatNamesItselfEnds() {
        val more = "rule-providers: {x: {type: inline, behavior: classical, payload: ['AND,((RULE-SET,x),(NETWORK,udp))', 'OR,((RULE-SET,x),(RULE-SET,x))']}}"
        rules("RULE-SET,x,Main", "MATCH,Main", more = more)
    }

    @Test fun overTheLimitsIsLeftOutAndCounted() {
        val groups = (0..ListGroupsLimits.GROUPS + 4).joinToString("\n") { "  - {name: G$it, type: select, proxies: [US 1]}" }
        val many = read(config("proxy-groups:\n$groups", listOf("MATCH,G0")))
        assertEquals(ListGroupsLimits.GROUPS, many.groups.size)
        assertEquals(5, many.leftOut["limit"])

        val lines = Array(ListGroupsLimits.RULE_LINES + 3) { "DOMAIN,s$it.example.com,DIRECT" }
        val long = rules(*lines, "MATCH,REJECT")
        assertEquals(ListGroupsLimits.RULE_LINES, long.rules.single().names.size)
        assertEquals(3, long.leftOut["limit"])
        assertEquals(block, long.rest, "MATCH is read however long the list before it is")

        val sets = (0..ListGroupsLimits.SETS).joinToString("\n") {
            "  s$it: {type: http, behavior: domain, url: \"https://sets.example.com/$it\"}"
        }
        val named = rules(*Array(ListGroupsLimits.SETS + 1) { "RULE-SET,s$it,Main" }, more = "rule-providers:\n$sets")
        assertEquals(ListGroupsLimits.SETS, named.sets.size)
        assertEquals(1, named.leftOut["limit"])

        val long2 = "n".repeat(ListGroupsLimits.NAME + 1)
        val longName = read(config("proxy-groups:\n  - {name: $long2, type: select, proxies: [US 1]}\n  - {name: P, type: url-test, proxies: [US 1]}", emptyList()))
        assertEquals(listOf("P"), longName.groups.map { it.name })

        val any = "OR,(" + List(ListGroupsLimits.ALTERNATIVES + 2) { "(DOMAIN,o$it.example.com)" }.joinToString(",") + ")"
        assertEquals(ListGroupsLimits.ALTERNATIVES, rules("$any,Main").rules.single().names.size)
        val cross = "AND,((OR,(" + "(DST-PORT,1),".repeat(9) + "(DST-PORT,2))),(OR,(" + "(NETWORK,udp),".repeat(9) + "(NETWORK,tcp)))),Main"
        assertTrue(rules(cross).rules.isEmpty())
    }

    @Test fun whatEveryListSaysHolds() {
        val random = Random(7)
        val words = listOf(
            "Main", "Auto", "Loop", "DIRECT", "REJECT", "PASS", "US 1", "US 2", "gone", "No VPN", "DNS-OUT", "COMPATIBLE", "Nowhere"
        )
        val types = listOf("select", "url-test", "fallback", "load-balance", "relay", "what")
        val lines = listOf(
            "DOMAIN,a.example.com", "DST-PORT,1", "NETWORK,udp", "RULE-SET,s", "AND,((NETWORK,udp),(DST-PORT,2))", "NOT,((DST-PORT,1))", "MATCH"
        )
        repeat(400) {
            fun some() = List(random.nextInt(4)) { words.random(random) }
            val groups = List(1 + random.nextInt(5)) {
                "  - {name: ${listOf("Main", "Auto", "Loop", "Other").random(random)}, type: ${types.random(random)}, proxies: [${some().joinToString()}]}"
            }
            val rules = List(random.nextInt(8)) {
                val line = lines.random(random)
                if (line == "MATCH") "MATCH,${words.random(random)}" else "$line,${(words + "Other").random(random)}"
            }
            val read = readClashGroups(
                config("proxy-groups:\n" + groups.joinToString("\n"), rules, "rule-providers: {s: {type: http, behavior: domain, url: 'https://s.example.com'}}"),
                names.toSet()
            ) ?: return@repeat
            assertSound(read, names.toSet())
        }
    }

    @Test fun whatIsWrittenIsReadBack() {
        val read = rules(
            "AND,((NETWORK,udp),(DST-PORT,443)),REJECT", "RULE-SET,s,DIRECT,no-resolve", "DOMAIN,a.example.com,US 1", "MATCH,Main",
            more = "rule-providers: {s: {type: http, behavior: ipcidr, url: 'https://s.example.com', interval: 600}}"
        )
        val json = Json { explicitNulls = false }
        assertEquals(read, json.decodeFromString(ListGroups.serializer(), json.encodeToString(ListGroups.serializer(), read)))
        val full = Json { encodeDefaults = true }
        assertEquals(read, full.decodeFromString(ListGroups.serializer(), full.encodeToString(ListGroups.serializer(), read)))
    }

    @Test fun aChoiceWhoseMemberIsGoneFallsBackToTheAuthors() {
        val group = rules("MATCH,Main").group("Main")!!
        assertEquals(GroupTarget.Server("🇩🇪 Berlin"), group.chosen("🇩🇪 Berlin"))
        assertEquals(GroupTarget.Group("Auto"), group.chosen("gone"))
        assertEquals(GroupTarget.Group("Auto"), group.chosen(null))
    }

    @Test fun aServerKeepsTheNameItHasInTheConfig() {
        val text = config(rules = listOf("MATCH,Main")).replace("\"US 1\", type", "\"US 1?serverDescription=Fast\", type")
        val entries = assertNotNull(ListReader.read(text, "https://lists.example.org/a")).bundle.locations
        assertEquals(listOf("🇩🇪 Berlin", "🇳🇱 Amsterdam", "US 1?serverDescription=Fast", "US 2"), entries.map { it.listName })
        assertEquals("US 1", entries[2].name)
        // The seller's fragment changes the line and not the name.
        val cut = assertNotNull(ListReader.read(text, "https://lists.example.org/a", fragment = "1,2,tlshello"))
        assertEquals(entries.map { it.listName }, cut.bundle.locations.map { it.listName })

        val json = Json { encodeDefaults = true; explicitNulls = false }
        val stored = json.encodeToString(LocationEntry.serializer(), entries.first())
        assertEquals("🇩🇪 Berlin", json.decodeFromString(LocationEntry.serializer(), stored).normalized().listName)
        val links = assertNotNull(ListReader.read("trojan://made-up@a.example.com:443#a")).bundle.locations.single()
        assertNull(links.listName)
        assertTrue("list_name" !in json.encodeToString(LocationEntry.serializer(), links))
    }

    @Test fun aStoreFromBeforeOpens() {
        val before = """{"version":5,"active_location_id":"a","locations":[{"storage_id":"a","name":"a","kind":"Trojan",
            "endpoint":{"room_id":"a.example.com:443","key":""},"raw_link":"trojan://made-up@a.example.com:443#a"}],
            "settings":{"auto_update":true}}"""
        val bundle = Json { ignoreUnknownKeys = true }.decodeFromString(LocationBundleV4.serializer(), before).normalized()
        assertNull(bundle.locations.single().listName)
        assertEquals(emptyList(), bundle.settings.groupChoices)
    }
}

/** Every target names something that is there. */
internal fun assertSound(read: ListGroups, servers: Set<String>) {
    val groups = read.groups.map { it.name }
    assertEquals(groups, groups.distinct())
    val sets = read.sets.mapTo(mutableSetOf()) { it.name }
    fun there(target: GroupTarget) {
        when (target) {
            is GroupTarget.Group -> assertTrue(target.name in groups, "group ${target.name}")
            is GroupTarget.Server -> assertTrue(target.name in servers, "server ${target.name}")
            is GroupTarget.Direct, is GroupTarget.Block -> Unit
        }
    }
    for (group in read.groups) {
        assertTrue(group.members.isNotEmpty(), group.name)
        group.members.forEach(::there)
        assertTrue(group.members.any { it.name == group.first }, group.name)
    }
    for (rule in read.rules) {
        there(rule.to)
        assertTrue(sets.containsAll(rule.sets))
    }
    there(read.rest)
    // No circle: every walk down ends.
    fun walk(name: String, above: Set<String>) {
        assertTrue(name !in above, "circle at $name")
        read.group(name)!!.members.filterIsInstance<GroupTarget.Group>().forEach { walk(it.name, above + name) }
    }
    groups.forEach { walk(it, emptySet()) }
}
