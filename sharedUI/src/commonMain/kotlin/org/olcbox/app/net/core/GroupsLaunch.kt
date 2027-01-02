package org.olcbox.app.net.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.services_title
import org.jetbrains.compose.resources.getString
import org.olcbox.app.crypt.PlatformCrypto
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.ListGroupsLimits
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.model.activeListUrl
import org.olcbox.app.data.model.goesByRules
import org.olcbox.app.data.model.goesByServices
import org.olcbox.app.data.repository.LocationsRepository
import org.olcbox.app.data.sets.ListSetsReady
import org.olcbox.app.net.CustomRules
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.ListAddress
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.Routing
import org.olcbox.app.net.XrayGeodata
import org.olcbox.app.net.services.ServiceLines
import org.olcbox.app.net.services.ServicesPlan
import org.olcbox.app.ui.features.home.components.ListWords
import org.olcbox.app.ui.features.home.components.listTitle

/**
 * What a session was written from, as two short hashes: of the list (address, groups, servers) and
 * of the person's own sites. No choice is in it.
 */
data class BuiltFrom(val list: String, val sites: String) {
    companion object {
        /** Of a session nothing is known of. */
        val UNKNOWN = BuiltFrom("", "")
    }
}

/** A session that goes by its list's rules, or by the person's services: the groups, and what of them the core dials. */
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
    /**
     * For a session by the person's services the servers of all lists, of which [groups] is one plan. The
     * mode of the settings and what the list in use adds then stand after the services. Null by a list's
     * rules, which say everything themselves.
     */
    val services: ServicesLines? = null,
) {
    /** What a session by services is planned from again when the person changes one. */
    class ServicesLines(val lines: ServiceLines, val limit: Int)

    val built: BuiltFrom by lazy {
        val own = sites.map { "${it.site}=${it.to}" }.sorted().joinToString("\n")
        if (services != null) {
            // The servers and the groups over them, by no name of theirs: a list may say the traffic or the
            // days that are left in them, and then they are others after every refresh.
            val number = servers.keys.withIndex().associate { (at, name) -> name to "$at" }
            BuiltFrom(
                list = shortHash(
                    url,
                    servers.values.joinToString("\n") { it.toString().replace("tag=${it.tag}", "") },
                    groups.groups.joinToString("\n") { group ->
                        "${group.name} ${group.kind} ${group.members.joinToString { number[it.name] ?: it.name }}"
                    },
                ),
                sites = shortHash(own, groups.rules.toString(), choices.toString()),
            )
        } else {
            BuiltFrom(
                list = shortHash(
                    ListAddress.of(url).address,
                    Json.encodeToString(ListGroups.serializer(), groups),
                    servers.entries.sortedBy { it.key }.joinToString("\n") { "${it.key}=${it.value}" },
                ),
                sites = shortHash(own),
            )
        }
    }

    /** The sets and country lists the list's rules name that are not on the device. */
    val missing: Set<String>
        get() {
            val rules = groups.rules + groups.rules.flatMap { rule -> rule.sets.flatMap { sets.sets[it]?.rest.orEmpty() } }
            return buildSet {
                for (rule in rules) {
                    rule.sets.filterTo(this) { it !in sets.sets }
                    rule.names.filterTo(this) { it.startsWith("geosite:") && it !in sets.geo }
                    rule.addresses.filterTo(this) { it.startsWith("geoip:") && it != "geoip:private" && it !in sets.geo }
                }
            }
        }

    /** Whether any server of the list is known by a hostname, which is to be looked up. */
    fun namesServers(): Boolean = servers.values.any { CoreLines.hostnames(it).isNotEmpty() }

    fun with(sets: ListSetsReady) = GroupsLaunch(url, label, groups, servers, choices, sets, sites, services)

    /** This launch with [choices] in its groups. */
    fun choosing(choices: Map<String, String>) = GroupsLaunch(url, label, groups, servers, choices, sets, sites, services)

    /**
     * This launch with the choices and the own sites [settings] keep now. A line that is started
     * again is started from what the session began with, and the person may have changed both since.
     */
    suspend fun withChoicesOf(settings: SubscriptionSettings): GroupsLaunch =
        if (services != null) planned(services, settings.services, label)
        else GroupsLaunch(url, label, groups, servers, settings.groupChoicesOf(url), sets, settings.ownSitesOf(url))

    /**
     * What the builder is given. By a list's rules, of [routing] only what the person wrote themselves is
     * kept, their own direct and tunnel rules and the programs they keep outside: the rest is the list's
     * say. By services the whole of it is, with [lists] of the region its mode names.
     */
    fun input(
        routing: Routing,
        resolvers: DirectDns,
        programs: ProgramSupport,
        memberLimit: Int = ListGroupsLimits.MEMBERS,
        lists: XrayGeodata.Lists? = null,
    ): GroupsInput {
        val own = routing as? Routing.RuleBased
        // What the list in use adds is written in its steps, after the services.
        val added = own?.listed?.takeIf { services != null }
        val custom = own?.custom ?: CustomRules.NONE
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
            custom = if (added == null) custom else CustomRules(
                custom.direct.filter { it.text in added.ownRules }, custom.tunnel.filter { it.text in added.ownRules }
            ),
            outsideApps = own?.outsideApps.orEmpty(),
            built = built,
            missing = missing,
            mode = own?.takeIf { services != null },
            lists = lists?.takeIf { services != null },
            byServices = services != null,
        )
    }
}

/**
 * Keeps a choice made in the running session for the next start of it. Where the person's services go is
 * kept by whoever changes that ([SubscriptionSettings.services]), before the session hears of it.
 */
suspend fun GroupsLaunch.keep(repository: LocationsRepository, group: String, member: String?) {
    if (services == null) repository.changeSubscriptionSettings { it.withGroupChoice(url, group, member) }
}

private fun shortHash(vararg parts: String): String =
    PlatformCrypto.sha256(parts.joinToString("\u0000").encodeToByteArray()).take(8)
        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

/**
 * The session of [services] in which everything goes where [routes] say. Its [GroupsLaunch.choices] hold
 * where what no service takes goes.
 */
private suspend fun planned(services: GroupsLaunch.ServicesLines, routes: ServiceRoutes, label: String): GroupsLaunch {
    val plan = ServicesPlan(services.lines, routes, services.limit)
    val regions = routes.known.mapNotNull { (what, _) -> (what as? Routed.Region)?.code }.distinct()
    return GroupsLaunch(
        url = ServicesPlan.ADDRESS,
        label = label,
        groups = plan.groups(regions.associateWith { XrayGeodata.lists(it) }),
        servers = plan.servers,
        choices = plan.choices(),
        sites = plan.sites(),
        services = services,
    )
}

/**
 * The location whose line a session of this bundle is, [picked] being the one in use. By [groups] a room
 * carries nothing: a server of theirs stands in for it, for everything that is decided by the kind of line.
 */
fun LocationBundleV4.lineOf(picked: LocationConfig, groups: GroupsLaunch?): LocationConfig {
    if (groups == null || picked.kind != LocationKind.Olcrtc) return picked
    val lines = groups.services?.lines
    val of = if (lines != null) {
        val id = (lines.countries[lines.pickedCountry] ?: lines.all).firstOrNull()?.storageId
        locations.firstOrNull { it.storageId == id }
    } else {
        val list = ListAddress.of(groups.url).address
        locations.firstOrNull { entry ->
            entry.kind != LocationKind.Olcrtc && entry.listName in groups.servers &&
                entry.subscriptionUrl?.let { ListAddress.of(it.trim()).address } == list
        }
    }
    return of?.location?.normalized() ?: picked
}

/** The servers [bundle]'s lists have for the person's services. Every link is read, so this is not for the main thread. */
suspend fun linesForServices(bundle: LocationBundleV4): ServiceLines = withContext(Dispatchers.Default) {
    ServiceLines(bundle.locations, bundle.locations.firstOrNull { it.storageId == bundle.activeLocationId })
}

/**
 * What a session of [bundle] by the person's services is started from, called [label]; null when they are
 * off, and with no server any of them could go by.
 */
suspend fun servicesLaunch(bundle: LocationBundleV4, label: String, memberLimit: Int = ListGroupsLimits.MEMBERS): GroupsLaunch? {
    if (!goesByServices(bundle)) return null
    val lines = linesForServices(bundle)
    if (lines.isEmpty) return null
    return withContext(Dispatchers.Default) {
        planned(GroupsLaunch.ServicesLines(lines, minOf(memberLimit, ServicesPlan.LINES)), bundle.settings.services, label)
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

/**
 * What a session of [bundle] is started from when it has groups: the person's services, else the rules of
 * the list in use, whose stored groups are read only for a list that was put to go by them. [memberLimit]
 * is the most servers a session holds on this platform.
 */
suspend fun LocationsRepository.groupsLaunch(
    bundle: LocationBundleV4,
    memberLimit: Int = ListGroupsLimits.MEMBERS,
): GroupsLaunch? {
    if (goesByServices(bundle)) servicesLaunch(bundle, getString(Res.string.services_title), memberLimit)?.let { return it }
    val url = bundle.activeListUrl() ?: return null
    if (ListAddress.of(url).address !in bundle.settings.listsByRules) return null
    return groupsLaunch(bundle.withoutServices(), getListGroups(url))
}

/** Whose groups a session goes by, where it does not go by one server. */
enum class ByGroups { SERVICES, LIST }

/** Whose [groupsLaunch] of [bundle] would be, without making it: one server the services can go by is enough. */
suspend fun LocationsRepository.goesByGroups(bundle: LocationBundleV4): ByGroups? {
    if (goesByServices(bundle) && withContext(Dispatchers.Default) { ServiceLines.any(bundle.locations, bundle.activeLocationId) }) return ByGroups.SERVICES
    val url = bundle.activeListUrl() ?: return null
    if (ListAddress.of(url).address !in bundle.settings.listsByRules) return null
    return ByGroups.LIST.takeIf { groupsLaunch(bundle.withoutServices(), getListGroups(url)) != null }
}

/** With no server for any of them, services that are on are no reason to leave a list's rules. */
private fun LocationBundleV4.withoutServices(): LocationBundleV4 = copy(settings = settings.withoutServices())
