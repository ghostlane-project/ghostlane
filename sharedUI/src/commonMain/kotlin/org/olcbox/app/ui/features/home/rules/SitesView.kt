package org.olcbox.app.ui.features.home.rules

import androidx.compose.runtime.Immutable
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.net.alwaysDirect
import org.olcbox.app.net.core.FlowKind
import org.olcbox.app.net.core.FlowState

/** One site of the page "What goes where": every connection of one host. */
@Immutable
data class SiteRow(
    val site: String,
    /** The group the newest connection went by; null for a rule that names a server, and past the VPN. */
    val group: String?,
    /** Where the newest connection went. */
    val end: WayEnd,
    /** Bytes received by all its connections. */
    val received: Long,
    val program: String?,
    /** The list's rule that took the newest connection, by its place in [ListGroups.rules]. */
    val rule: Int?,
    /** By when the site was first seen: a row keeps its place by this, whatever changes in it. */
    val seq: Long,
    /** In a session by the person's services, whose rule took the newest connection ([FlowState.said]). */
    val said: String? = null
)

/**
 * What the core has told of the connections, gathered by site. The core keeps only so many ended
 * connections, so what was counted is kept here: a row never goes and its bytes never fall.
 * One log to one run of the core, whose numbers of connections start again.
 */
class SiteLog(private val most: Int = 1_000) {
    private class Site(val seq: Long) {
        val received = HashMap<Long, Long>()
        var newest: FlowState? = null
    }

    private val sites = LinkedHashMap<String, Site>()

    /** The newest site first. */
    fun take(flows: List<FlowState>): List<SiteRow> {
        for (flow in flows.sortedBy { it.id }) {
            if (flow.site.isEmpty()) continue
            val site = sites.getOrPut(flow.site) { Site(flow.id) }
            site.received[flow.id] = flow.received
            if (flow.id >= (site.newest?.id ?: 0)) site.newest = flow
        }
        while (sites.size > most) sites.remove(sites.entries.minBy { it.value.seq }.key)
        return sites.entries.sortedByDescending { it.value.seq }.map { (name, site) ->
            val newest = site.newest!!
            SiteRow(
                site = name,
                group = newest.group,
                end = when (newest.kind) {
                    FlowKind.DIRECT -> WayEnd.Direct
                    FlowKind.BLOCKED -> WayEnd.Block
                    FlowKind.SERVER -> newest.server?.let { WayEnd.Server(it) } ?: WayEnd.Several
                },
                received = site.received.values.sum(),
                program = newest.program,
                rule = newest.rule,
                seq = site.seq,
                said = newest.said
            )
        }
    }
}

/** The filters of the page. */
enum class SiteFilter {
    ALL, VPN, DIRECT, BLOCKED;

    fun takes(row: SiteRow): Boolean = when (this) {
        ALL -> true
        VPN -> row.end != WayEnd.Direct && row.end != WayEnd.Block
        DIRECT -> row.end == WayEnd.Direct
        BLOCKED -> row.end == WayEnd.Block
    }
}

/** Those of [rows] that [filter] takes and that have [query] in a name they show. */
fun shownSites(rows: List<SiteRow>, filter: SiteFilter, query: String): List<SiteRow> {
    val typed = query.trim()
    return rows.filter { row ->
        filter.takes(row) && (typed.isEmpty() ||
            listOfNotNull(row.site, row.group, (row.end as? WayEnd.Server)?.name, row.program)
                .any { it.contains(typed, ignoreCase = true) })
    }
}

/** Why a connection went the way it did, in the terms a person can be told. */
sealed interface Why {
    /** A site the person put there themselves. */
    data object Own : Why
    data object Local : Why
    /** No rule of the list names it. */
    data object Rest : Why
    data class Named(val name: String) : Why
    data class Word(val word: String) : Why
    data class InSet(val name: String) : Why
    data class Country(val code: String) : Why
    data object Address : Why
    data object Program : Why
    data object Port : Why
    data object Kind : Why
    /** A rule of the list of which nothing shorter can be said. */
    data object Listed : Why
}

private fun address(site: String): RoutingRule.Cidr? = RoutingRule.parse(site) as? RoutingRule.Cidr

private fun covers(name: String, host: String): Boolean = host == name || host.endsWith(".$name")

/** The person's own site that takes [host]: the narrowest of those that cover it, as the core is given them. */
fun ownFor(host: String, own: List<OwnSite>): OwnSite? {
    val at = address(host)
    val name = host.lowercase().removeSuffix(".")
    return own.mapNotNull { site ->
        when (val rule = RoutingRule.parse(site.site)) {
            is RoutingRule.Domain ->
                if (at == null && covers(rule.name, name)) site to rule.name.count { it == '.' } else null
            is RoutingRule.Cidr -> if (at != null && at.isWithin(rule)) site to rule.prefixLength else null
            null -> null
        }
    }.maxByOrNull { it.second }?.first
}

/**
 * The site the sheet of [host] offers, and the person's entry for exactly that site. A typed host is
 * its own site; one a connection went to is offered as the name a person would call it by. An entry
 * that only covers it is another site: a choice made here is not written over it.
 */
fun sheetSite(host: String, typed: Boolean, own: List<OwnSite>): Pair<String, OwnSite?> {
    val site = if (typed) host else registrable(host)
    val rule = RoutingRule.parse(site)
    val entry = own.firstOrNull { RoutingRule.parse(it.site) == rule }
    return (entry?.site ?: site) to entry
}

/** Whether [host] is the local network's, which goes directly whatever anybody says. */
fun isLocal(host: String): Boolean = address(host)?.alwaysDirect() == true

/** Whether the person can send [host] their own way: a name or an address outside the local network. */
fun canChoose(host: String): Boolean = RoutingRule.parse(host) != null && !isLocal(host)

/** Endings under which names are sold one label deeper, as in `bbc.co.uk`. */
private val SECOND_LEVEL = setOf("co", "com", "net", "org", "gov", "edu", "ac")

/**
 * The name a person would call [host] by: `rr3.sn-x.googlevideo.com` is `googlevideo.com`. The last
 * two labels, three under an ending such as `co.uk`; an address is itself. The app carries no list
 * of public suffixes, and the sheet says the name it took, so a person sees what they choose for.
 */
fun registrable(host: String): String = when (val rule = RoutingRule.parse(host)) {
    is RoutingRule.Domain -> {
        val labels = rule.name.split('.')
        val take = if (labels.size > 2 && labels.last().length == 2 && labels[labels.size - 2] in SECOND_LEVEL) 3 else 2
        labels.takeLast(take).joinToString(".")
    }
    is RoutingRule.Cidr -> rule.prefix
    null -> host
}

/** Why [row] went the way it did: by what of the list's rule fits it, as far as the app can tell. */
fun why(row: SiteRow, groups: ListGroups, own: List<OwnSite>, sameList: Boolean = true): Why {
    ownFor(row.site, own)?.let { return Why.Own }
    if (isLocal(row.site)) return Why.Local
    val number = row.rule ?: return Why.Rest
    // The session counts the rules of the list it was written from, not of one that changed since.
    if (!sameList) return Why.Listed
    val rule = groups.rules.getOrNull(number) ?: return Why.Rest
    val host = row.site.lowercase().removeSuffix(".")
    fun after(prefix: String, entry: String) = entry.removePrefix(prefix).takeIf { entry.startsWith(prefix) }?.lowercase()
    if (address(row.site) == null) {
        for (entry in rule.names) {
            (after("domain:", entry) ?: after("full:", entry))?.takeIf { covers(it, host) }?.let { return Why.Named(it) }
            after("keyword:", entry)?.takeIf { it in host }?.let { return Why.Word(it) }
        }
    }
    rule.sets.firstOrNull()?.let { return Why.InSet(it) }
    rule.names.firstOrNull { it.startsWith("geosite:") }?.let { return Why.InSet(it.removePrefix("geosite:")) }
    for (entry in rule.addresses) {
        if (entry == "geoip:private") return Why.Local
        after("geoip:", entry)?.let { return Why.Country(it.uppercase()) }
    }
    return when {
        rule.addresses.isNotEmpty() -> Why.Address
        rule.programs.isNotEmpty() -> Why.Program
        rule.ports.isNotEmpty() || rule.sourcePorts.isNotEmpty() -> Why.Port
        rule.network != null -> Why.Kind
        else -> Why.Listed
    }
}

/** What the sheet of one site shows. */
@Immutable
data class SiteSheetState(
    /** The site a choice is written for. */
    val site: String,
    /** What the person chose for it; null while it goes as in the list. */
    val choice: GroupTarget?,
    /** Where the list sends it now; null where the app cannot tell. */
    val asList: String?,
    val groups: List<MemberRow>,
    val servers: List<MemberRow>
)
