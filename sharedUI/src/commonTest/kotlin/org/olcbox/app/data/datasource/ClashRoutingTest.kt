package org.olcbox.app.data.datasource

import org.olcbox.app.data.model.ProviderRoutingPlan
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.net.ServerConfigs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The rules of a Clash config as the plan a seller's routing profile becomes ([clashRouting]). */
class ClashRoutingTest {
    private val groups = """
        proxy-groups:
          - {name: Proxy, type: select, proxies: [Auto, nl]}
          - {name: Auto, type: url-test, proxies: [nl]}
          - {name: Home, type: select, proxies: [DIRECT, Proxy]}
          - {name: Ads, type: select, proxies: [REJECT, DIRECT]}
          - {name: Loop, type: select, proxies: [Loop]}
    """.trimIndent()

    private fun config(vararg rules: String, more: String = "") = """
        |mixed-port: 7890
        |proxies:
        |  - {name: nl, type: trojan, server: nl.example.com, port: 443, password: made-up}
        |$groups
        |$more
        |rules:
        |${rules.joinToString("\n") { "  - $it" }}
    """.trimMargin()

    private fun plan(vararg rules: String, more: String = ""): ProviderRoutingPlan =
        assertIs<SellerRouting.Plan>(clashRouting(config(*rules, more = more))).plan

    @Test fun rulesGoWhereTheirGroupsSend() {
        val plan = plan(
            "DOMAIN-SUFFIX,ads.example,Ads",
            "DOMAIN-SUFFIX,video.example,Proxy",
            "DOMAIN-SUFFIX,bank.example,Home",
            "DOMAIN-SUFFIX,loop.example,Loop",
            "IP-CIDR,203.0.113.0/24,DIRECT,no-resolve",
            "IP-CIDR6,2001:db8::/32,REJECT",
            "MATCH,Proxy"
        )
        assertEquals(listOf("bank.example", "203.0.113.0/24"), plan.direct)
        assertEquals(listOf("video.example", "loop.example"), plan.tunnel)
        assertEquals(listOf("ads.example", "2001:db8::/32"), plan.block)
        assertEquals(false, plan.onlyListed)
        assertEquals(0, plan.dropped)
    }

    @Test fun aConfigThatLeavesItsServersToOtherListsIsOneToo() {
        val rules = "proxy-providers: {a: {type: http, url: \"https://lists.example.org/a\"}}\nrules:\n  - DOMAIN-SUFFIX,bank.example,DIRECT\n  - MATCH,A"
        for (servers in listOf("", "proxies:\n", "proxies: ~\n", "proxies: []\n")) {
            assertEquals(listOf("bank.example"), assertIs<SellerRouting.Plan>(clashRouting(servers + rules)).plan.direct, servers)
            // There is no server in it all the same.
            assertEquals(null, ServerConfigs.linksOf(servers + rules).orEmpty().firstOrNull(), servers)
        }
        for (other in listOf(
            "proxies: none\n$rules",
            "proxy-providers:\nrules:\n  - DOMAIN-SUFFIX,bank.example,DIRECT",
            """{"outbounds":[],"proxy-providers":{"a":{}},"rules":["DOMAIN-SUFFIX,bank.example,DIRECT"]}"""
        )) assertIs<SellerRouting.Silent>(clashRouting(other), other)
    }

    @Test fun setsAndWordsAreKept() {
        val plan = plan(
            "GEOSITE,category-ads-all,REJECT",
            "DOMAIN,one.example.com,Proxy",
            "DOMAIN-KEYWORD,tube,Proxy",
            "\"DOMAIN-REGEX,^a{1,2}\\\\.example\\\\.com$,Proxy\"",
            "GEOIP,Telegram,Proxy,no-resolve",
            "GEOIP,LAN,DIRECT",
            "GEOSITE,steam@ru,DIRECT",
            "MATCH,Proxy"
        )
        assertEquals(
            ProviderSets(
                block = listOf("geosite:category-ads-all"),
                tunnel = listOf("full:one.example.com", "keyword:tube", "regexp:^a{1,2}\\.example\\.com$", "geoip:telegram"),
                direct = listOf("geosite:steam@ru")
            ).copy(tunnel = plan.sets!!.tunnel),
            plan.sets
        )
        // The files' sets come first in a plan, then what has no plain form.
        assertEquals(
            setOf("full:one.example.com", "keyword:tube", "regexp:^a{1,2}\\.example\\.com$", "geoip:telegram"),
            plan.sets!!.tunnel.toSet()
        )
        assertEquals(0, plan.dropped)
    }

    @Test fun aRegionThatGoesDirectIsTheAppsOwnMode() {
        val plan = plan("GEOSITE,category-ru,DIRECT", "GEOIP,RU,DIRECT", "MATCH,Proxy")
        assertEquals(RoutingMode.BypassRussia, plan.mode)
        assertEquals(null, plan.sets)
    }

    /** What no rule names goes straight out: by the last rule, and where there is none. */
    @Test fun onlyWhatIsNamedRidesTheTunnel() {
        for (last in listOf(arrayOf("MATCH,DIRECT"), arrayOf("MATCH,Home"), emptyArray())) {
            assertTrue(plan("DOMAIN-SUFFIX,video.example,Proxy", *last).onlyListed)
        }
        // A tunnel rule the app has no form for would go straight out: the user's own mode stays.
        val partial = plan("DOMAIN-SUFFIX,video.example,Proxy", "RULE-SET,more,Proxy", "MATCH,DIRECT")
        assertEquals(false, partial.onlyListed)
        assertEquals(1, partial.dropped)
    }

    @Test fun whatHasNoFormIsCounted() {
        val plan = plan(
            "PROCESS-NAME,game.exe,DIRECT",
            "AND,((NETWORK,UDP),(DST-PORT,443)),REJECT",
            "RULE-SET,list,DIRECT",
            "DOMAIN-SUFFIX,bank.example,DIRECT",
            "MATCH,REJECT"
        )
        assertEquals(listOf("bank.example"), plan.direct)
        assertEquals(4, plan.dropped)
    }

    @Test fun rulesAfterTheLastOneSayNothing() {
        assertEquals(listOf("a.example"), plan("DOMAIN-SUFFIX,a.example,DIRECT", "MATCH,Proxy", "DOMAIN-SUFFIX,b.example,DIRECT").direct)
    }

    @Test fun theStepsStandInTheConfigsOrder() {
        // A site through the tunnel ahead of the set it is in, and a site straight out ahead of the one it is under.
        val tunnelFirst = plan("DOMAIN-SUFFIX,shop.example,Proxy", "GEOSITE,category-shops,DIRECT", "MATCH,Proxy")
        assertEquals(null, tunnelFirst.order)
        val directFirst = plan(
            "DOMAIN-SUFFIX,mail.search.example,DIRECT", "DOMAIN-SUFFIX,search.example,Proxy", "GEOSITE,category-ads-all,REJECT", "MATCH,Proxy"
        )
        assertTrue(directFirst.order!!.indexOf(RouteStep.Direct) < directFirst.order!!.indexOf(RouteStep.Tunnel))
        val blockLast = plan("DOMAIN-SUFFIX,cdn.ads.example,Proxy", "GEOSITE,category-ads-all,REJECT", "MATCH,Proxy")
        assertTrue(blockLast.order!!.indexOf(RouteStep.Tunnel) < blockLast.order!!.indexOf(RouteStep.Block))
    }

    /** What the config sends through a server does not leave past it, however many rules would rather have it otherwise. */
    @Test fun aTunnelRuleNeverLosesToADirectOne() {
        val others = Array(101) { "DOMAIN-SUFFIX,s$it.example,DIRECT" }
        val many = plan("DOMAIN-SUFFIX,x.a.example,Proxy", "DOMAIN-SUFFIX,a.example,DIRECT", *others, "GEOSITE,youtube,Proxy", "MATCH,Proxy")
        assertEquals(null, many.order, "the tunnel's step stands ahead")
        val both = plan(
            "DOMAIN-SUFFIX,bank.b.example,DIRECT", "DOMAIN-SUFFIX,b.example,Proxy", "DOMAIN-SUFFIX,c.example,Proxy", "GEOIP,CN,DIRECT", "MATCH,Proxy"
        )
        assertEquals(null, both.order, "c.example may be in the direct set")
    }

    @Test fun aNameKeptDirectUnderATunnelledOneStaysDirect() {
        val plan = plan("DOMAIN-SUFFIX,bank.a.example,DIRECT", "DOMAIN-SUFFIX,a.example,Proxy", "IP-CIDR,192.168.0.0/16,DIRECT", "MATCH,DIRECT")
        assertEquals(listOf(RouteStep.Block, RouteStep.Direct, RouteStep.Tunnel), plan.order)
        assertEquals(plan.order, plan.listed(null)?.order)
    }

    @Test fun theConfigsOwnFilesAreAsked() {
        val more = "geox-url:\n  geosite: https://files.example/geosite.dat\n  geoip: https://files.example/geoip.dat"
        val sets = plan("GEOSITE,youtube,Proxy", "MATCH,Proxy", more = more).sets!!
        assertEquals("https://files.example/geosite.dat", sets.namesUrl)
        assertEquals("https://files.example/geoip.dat", sets.addressesUrl)
    }

    @Test fun aConfigThatNamesNothingTakesThePlanDown() {
        assertEquals(SellerRouting.TakenDown, clashRouting(config("MATCH,Proxy")))
        assertEquals(SellerRouting.TakenDown, clashRouting(config("DOMAIN-SUFFIX,a.example,DIRECT", more = "mode: global")))
    }

    @Test fun anotherListSaysNothing() {
        assertEquals(SellerRouting.Silent, clashRouting("trojan://made-up@nl.example.com:443#nl\n"))
        assertEquals(SellerRouting.Silent, clashRouting("""{"outbounds":[],"proxies":[]}"""))
        assertEquals(SellerRouting.Silent, clashRouting("rules:\n  - MATCH,DIRECT\n"))
    }

    @Test fun aConfigInJsonIsTheSame() {
        val json = """{"proxies":[{"name":"nl"}],"rules":["DOMAIN-SUFFIX,bank.example,DIRECT","MATCH,nl"]}"""
        assertEquals(listOf("bank.example"), assertIs<SellerRouting.Plan>(clashRouting(json)).plan.direct)
    }

    @Test fun aLongListIsReadInItsTimeAndCutWithACount() {
        val rules = Array(20_000) { "DOMAIN-SUFFIX,site$it.example,DIRECT" }
        val plan = plan(*rules, "MATCH,Proxy")
        assertEquals(ProviderRoutingPlan.MAX_RULES, plan.direct.size)
        assertEquals(20_000 - ProviderRoutingPlan.MAX_RULES, plan.dropped)
    }
}
