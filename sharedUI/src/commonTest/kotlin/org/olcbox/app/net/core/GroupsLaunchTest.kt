package org.olcbox.app.net.core

import kotlinx.coroutines.test.runTest
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.net.CustomRules
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.Routing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** What a session with groups is started from ([GroupsLaunch]). */
class GroupsLaunchTest {
    private val list = "https://lists.example.org/abc"

    private fun entry(id: String, listName: String?, url: String = list, kind: LocationKind = LocationKind.Vless) =
        LocationEntry.from(
            storageId = id,
            location = LocationConfig(
                name = id, id = "x", kind = kind, key = "k".repeat(64),
                rawLink = "trojan://made-up@$id.example.com:443#$id".takeIf { kind != LocationKind.Olcrtc }
            ),
            subscriptionUrl = url
        ).copy(listName = listName)

    private val groups = ListGroups(
        groups = listOf(ServerGroup("Main", GroupKind.SELECT, listOf(GroupTarget.Server("NL")), "NL")),
        rules = emptyList(), sets = emptyList(), rest = GroupTarget.Group("Main")
    )

    private val bundle = LocationBundleV4(
        activeLocationId = "de",
        locations = listOf(
            entry("nl", "NL"), entry("de", "DE"), entry("room", "Room", kind = LocationKind.Olcrtc),
            entry("hand", null), entry("other", "Other", url = "https://lists.example.org/def")
        ),
        settings = SubscriptionSettings(listsByRules = setOf(list))
            .withGroupChoice(list, "Main", "NL")
    )

    @Test fun theListsServersAreTakenByTheirNamesInIt() {
        val launch = assertNotNull(groupsLaunch(bundle, groups))
        assertEquals(listOf("NL", "DE"), launch.servers.keys.toList())
        assertEquals("nl.example.com", launch.servers.getValue("NL").host)
        assertEquals(mapOf("Main" to "NL"), launch.choices)
        assertEquals("lists.example.org", launch.label)
    }

    @Test fun aListThatGoesByAServerHasNone() {
        assertNull(groupsLaunch(bundle, null))
        assertNull(groupsLaunch(bundle.copy(settings = SubscriptionSettings()), groups))
        assertNull(groupsLaunch(bundle.copy(activeLocationId = "other"), groups))
    }

    @Test fun aLineStartedAgainGoesByTheChoicesKeptSince() = runTest {
        val launch = assertNotNull(groupsLaunch(bundle, groups))
        assertEquals(mapOf("Main" to "DE"), launch.withChoicesOf(bundle.settings.withGroupChoice(list, "Main", "DE")).choices)
        assertEquals(emptyMap(), launch.withChoicesOf(bundle.settings.withGroupChoice(list, "Main", null)).choices)
    }

    @Test fun aLineStartedAgainGoesByTheSitesOfNow() = runTest {
        val launch = assertNotNull(groupsLaunch(bundle, groups))
        val later = launch.withChoicesOf(bundle.settings.withOwnSite(list, "bank.example", GroupTarget.Server("NL")))
        assertEquals(listOf("bank.example"), later.sites.map { it.site })
        assertNotEquals(launch.built.sites, later.built.sites)
        assertEquals(launch.built.list, later.built.list)
    }

    @Test fun whatASessionIsBuiltFromNamesTheListAndTheSitesButNoChoice() = runTest {
        val launch = assertNotNull(groupsLaunch(bundle, groups))
        assertEquals(launch.built, launch.withChoicesOf(bundle.settings.withGroupChoice(list, "Main", "DE")).built)
        val moved = assertNotNull(groupsLaunch(bundle.copy(locations = bundle.locations.filter { it.storageId != "de" }.let { it }, activeLocationId = "nl"), groups))
        assertNotEquals(launch.built.list, moved.built.list)
        assertEquals(launch.built.sites, moved.built.sites)
    }

    @Test fun ofTheRoutingOnlyWhatThePersonWroteIsKept() {
        val launch = assertNotNull(groupsLaunch(bundle, groups))
        val resolvers = DirectDns.Servers(listOf("192.0.2.53"))
        val global = launch.input(Routing.Global, resolvers, ProgramSupport.NONE)
        assertEquals(CustomRules.NONE, global.custom)
        assertEquals(emptyList(), global.outsideApps)
        assertEquals("192.0.2.53", global.resolvers.first())
        val own = CustomRules(direct = emptyList(), tunnel = emptyList())
        val rules = Routing.Rules("/sets", resolvers, Routing.Policy.Bypass("ru"), own, outsideApps = listOf("a.exe"))
        val written = launch.input(rules, resolvers, ProgramSupport.BY_PATH)
        assertEquals(own, written.custom)
        assertEquals(listOf("a.exe"), written.outsideApps)
    }
}
