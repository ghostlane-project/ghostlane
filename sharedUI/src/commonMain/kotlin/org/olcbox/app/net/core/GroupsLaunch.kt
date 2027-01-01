package org.olcbox.app.net.core

import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.ListGroupsLimits
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.model.activeListUrl
import org.olcbox.app.data.model.goesByRules
import org.olcbox.app.data.repository.LocationsRepository
import org.olcbox.app.data.sets.ListSetsReady
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.ListAddress
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.Routing
import org.olcbox.app.ui.features.home.components.ListWords
import org.olcbox.app.ui.features.home.components.listTitle

/** A session that goes by its list's rules: the list, and what of it the core dials. */
class GroupsLaunch(
    val url: String,
    /** The list's name: what the session is called. */
    val label: String,
    val groups: ListGroups,
    /** The list's servers, by the name each has in the list. */
    val servers: Map<String, OutboundSpec>,
    /** The person's choices in this list's groups. */
    val choices: Map<String, String>,
    /** What of the list's sets and country lists is on the device. */
    val sets: ListSetsReady = ListSetsReady(),
    /** The person's own sites of this list. */
    val sites: List<OwnSite> = emptyList(),
) {
    fun with(sets: ListSetsReady) = GroupsLaunch(url, label, groups, servers, choices, sets, sites)

    /**
     * This launch with the choices [settings] keep now. A line that is started again is started
     * from what the session began with, and the person may have chosen since.
     */
    fun withChoicesOf(settings: SubscriptionSettings) =
        GroupsLaunch(url, label, groups, servers, settings.groupChoicesOf(url), sets, sites)

    /**
     * What the builder is given. Of [routing] only what the person wrote themselves is kept, their
     * own direct and tunnel rules and the programs they keep outside: the rest is the list's say.
     */
    fun input(
        routing: Routing,
        resolvers: DirectDns,
        programs: ProgramSupport,
        memberLimit: Int = ListGroupsLimits.MEMBERS,
    ): GroupsInput {
        val own = routing as? Routing.RuleBased
        return GroupsInput(
            groups = groups,
            servers = servers,
            resolvers = CoreDns.directResolvers(resolvers),
            programs = programs,
            memberLimit = memberLimit,
            sets = sets.sets,
            geo = sets.geo,
            choices = choices,
            sites = sites,
            custom = own?.custom ?: org.olcbox.app.net.CustomRules.NONE,
            outsideApps = own?.outsideApps.orEmpty(),
        )
    }
}

/** What a session of [bundle] is started from when it goes by the rules of [groups]; null when by a server. */
fun groupsLaunch(bundle: LocationBundleV4, groups: ListGroups?): GroupsLaunch? {
    if (groups == null || !goesByRules(bundle, groups)) return null
    val url = bundle.activeListUrl() ?: return null
    val address = ListAddress.of(url).address
    val entries = bundle.locations.filter { entry ->
        entry.subscriptionUrl?.let { ListAddress.of(it.trim()).address } == address
    }
    val servers = LinkedHashMap<String, OutboundSpec>()
    for (entry in entries) {
        val name = entry.listName ?: continue
        // A room has no outbound of the core's: it cannot be a member.
        if (entry.kind == LocationKind.Olcrtc) continue
        servers[name] = entry.rawLink?.let(LinkParser::parse) ?: continue
    }
    val active = entries.firstOrNull { it.storageId == bundle.activeLocationId } ?: return null
    return GroupsLaunch(
        url = url,
        label = listTitle(active.metadata?.subscription, url, active.subscriptionOriginLink, ListWords()),
        groups = groups,
        servers = servers,
        choices = bundle.settings.groupChoicesOf(url),
        sites = bundle.settings.ownSitesOf(url),
    )
}

/** [groupsLaunch] over the stored groups, which are read only for a list that was put to go by its rules. */
suspend fun LocationsRepository.groupsLaunch(bundle: LocationBundleV4): GroupsLaunch? {
    val url = bundle.activeListUrl() ?: return null
    if (ListAddress.of(url).address !in bundle.settings.listsByRules) return null
    return groupsLaunch(bundle, getListGroups(url))
}
