package org.olcbox.app.ui.features.home.rules

import org.olcbox.app.data.model.GroupRule
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.net.core.FlowKind
import org.olcbox.app.net.core.FlowState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The rows of "What goes where", why each went so, and the person's own sites. */
class SitesViewTest {
    private fun flow(
        id: Long,
        site: String,
        received: Long = 0,
        server: String? = "Berlin",
        kind: FlowKind = FlowKind.SERVER,
        rule: Int? = null,
        ended: Boolean = false
    ) = FlowState(id, site, 443, "tcp", rule, "Main", server, null, 0, received, ended, kind)

    @Test fun oneRowASiteItsBytesAddedAndItsPlaceKept() {
        val log = SiteLog()
        log.take(listOf(flow(1, "a.com", 10), flow(2, "b.com", 5)))
        val rows = log.take(listOf(flow(1, "a.com", 20, ended = true), flow(3, "a.com", 7, server = "Paris")))
        assertEquals(listOf("b.com", "a.com"), rows.map { it.site })
        assertEquals(27, rows.last().received)
        assertEquals(WayEnd.Server("Paris"), rows.last().end, "the newest way")
        // The core has forgotten the ended ones: what was counted stays.
        val later = log.take(listOf(flow(4, "c.com")))
        assertEquals(listOf("c.com", "b.com", "a.com"), later.map { it.site })
        assertEquals(27, later.last().received)
    }

    @Test fun theOldestSiteGoesWhenTheLogIsFull() {
        val log = SiteLog(most = 2)
        assertEquals(listOf("c", "b"), log.take(listOf(flow(1, "a"), flow(2, "b"), flow(3, "c"))).map { it.site })
    }

    @Test fun theFiltersAndTheSearch() {
        val rows = SiteLog().take(
            listOf(
                flow(1, "vpn.com"),
                flow(2, "direct.com", kind = FlowKind.DIRECT, server = "DIRECT"),
                flow(3, "ads.com", kind = FlowKind.BLOCKED, server = "REJECT")
            )
        )
        fun of(filter: SiteFilter, typed: String = "") = shownSites(rows, filter, typed).map { it.site }
        assertEquals(listOf("vpn.com"), of(SiteFilter.VPN))
        assertEquals(listOf("direct.com"), of(SiteFilter.DIRECT))
        assertEquals(listOf("ads.com"), of(SiteFilter.BLOCKED))
        assertEquals(listOf("vpn.com"), of(SiteFilter.ALL, " berlin "))
    }

    @Test fun theNameASiteIsCalledBy() {
        assertEquals("googlevideo.com", registrable("rr3---sn-a.googlevideo.com"))
        assertEquals("bbc.co.uk", registrable("news.bbc.co.uk"))
        assertEquals("example.com", registrable("Example.com"))
        assertEquals("203.0.113.7/32", registrable("203.0.113.7"))
        assertEquals("printer", registrable("printer"))
    }

    @Test fun theLocalNetworkAndAWordWithoutADotAreNotToBeSentElsewhere() {
        assertEquals(false, canChoose("192.168.1.1"))
        assertEquals(false, canChoose("printer"))
        assertEquals(true, canChoose("203.0.113.7"))
        assertEquals(null to SiteRefusal.LOCAL, typedSite("10.0.0.0/8", emptyList()))
        assertEquals(null to SiteRefusal.BAD, typedSite("two words", emptyList()))
        assertEquals("example.com" to null, typedSite("https://Example.com/page", emptyList()))
        val full = List(OwnSite.PER_LIST) { OwnSite("x", "s$it.com", GroupTarget.Direct()) }
        assertEquals(null to SiteRefusal.FULL, typedSite("more.com", full))
        assertEquals("s1.com" to null, typedSite("s1.com", full))
    }

    @Test fun whyIsSaidFromWhatOfTheRuleFitsTheSite() {
        val to = GroupTarget.Group("Main")
        val groups = ListGroups(
            rules = listOf(
                GroupRule(to, names = listOf("domain:youtube.com", "keyword:tube", "geosite:video")),
                GroupRule(to, sets = listOf("social")),
                GroupRule(to, addresses = listOf("geoip:ru")),
                GroupRule(to, ports = listOf("22"))
            )
        )
        fun said(site: String, rule: Int?, own: List<OwnSite> = emptyList()) =
            why(SiteLog().take(listOf(flow(1, site, rule = rule))).single(), groups, own)
        assertEquals(Why.Named("youtube.com"), said("www.youtube.com", 0))
        assertEquals(Why.Word("tube"), said("tube.example.com", 0))
        assertEquals(Why.InSet("video"), said("other.example.com", 0))
        assertEquals(Why.InSet("social"), said("x.com", 1))
        assertEquals(Why.Country("RU"), said("203.0.113.7", 2))
        assertEquals(Why.Port, said("git.example.com", 3))
        assertEquals(Why.Rest, said("x.com", null))
        assertEquals(Why.Local, said("192.168.0.1", null))
        assertEquals(Why.Own, said("www.youtube.com", 0, listOf(OwnSite("x", "youtube.com", to))))
    }

    @Test fun noRuleIsNamedOfAListThatChangedSinceTheSessionWasWritten() {
        val groups = ListGroups(rules = listOf(GroupRule(GroupTarget.Direct(), names = listOf("domain:example.com"))))
        val row = SiteLog().take(listOf(flow(1, "a.example.com", rule = 0))).single()
        assertEquals(Why.Named("example.com"), why(row, groups, emptyList()))
        assertEquals(Why.Listed, why(row, groups, emptyList(), sameList = false))
    }

    @Test fun theNarrowestOfTheirOwnSitesTakesAHost() {
        val own = listOf(
            OwnSite("x", "example.com", GroupTarget.Direct()),
            OwnSite("x", "mail.example.com", GroupTarget.Block()),
            OwnSite("x", "203.0.113.0/24", GroupTarget.Direct())
        )
        assertEquals("mail.example.com", ownFor("in.mail.example.com", own)?.site)
        assertEquals("example.com", ownFor("www.example.com", own)?.site)
        assertEquals("203.0.113.0/24", ownFor("203.0.113.9", own)?.site)
        assertNull(ownFor("example.org", own))
        assertNull(ownFor("badexample.com", own))
    }

    @Test fun ownSitesAreKeptByListReplacedInPlaceAndGoWithIt() {
        val list = "https://lists.example.org/a"
        var settings = SubscriptionSettings()
            .withOwnSite(list, "a.com", GroupTarget.Direct())
            .withOwnSite(list, "b.com", GroupTarget.Server("Berlin"))
            .withOwnSite("https://lists.example.org/other", "a.com", GroupTarget.Block())
            .withOwnSite(list, "a.com", GroupTarget.Group("Main"))
        assertEquals(listOf("a.com", "b.com"), settings.ownSitesOf(list).map { it.site })
        assertEquals(GroupTarget.Group("Main"), settings.ownSitesOf(list).first().to)
        settings = settings.withOwnSite(list, "b.com", null)
        assertEquals(listOf("a.com"), settings.ownSitesOf(list).map { it.site })
        val moved = settings.withListMoved(list, "https://lists.example.org/new")
        assertEquals(listOf("a.com"), moved.ownSitesOf("https://lists.example.org/new").map { it.site })
        assertEquals(emptyList(), moved.ownSitesOf(list))
        assertEquals(emptyList(), settings.withoutSubscription(list).ownSitesOf(list))
    }

    @Test fun aListHoldsNoMoreThanItsBoundAndKeepsWhatItHas() {
        val list = "https://lists.example.org/a"
        var settings = SubscriptionSettings(
            ownSites = List(OwnSite.PER_LIST + 20) { OwnSite(list, "s$it.com", GroupTarget.Direct()) }
        ).normalized()
        assertEquals(OwnSite.PER_LIST, settings.ownSitesOf(list).size)
        val first = settings.ownSitesOf(list).first().site
        settings = settings.withOwnSite(list, "new.com", GroupTarget.Direct())
        assertEquals(first, settings.ownSitesOf(list).first().site)
        assertEquals(false, settings.ownSitesOf(list).any { it.site == "new.com" })
    }
}
