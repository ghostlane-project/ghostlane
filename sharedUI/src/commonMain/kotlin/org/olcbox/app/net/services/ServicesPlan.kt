package org.olcbox.app.net.services

import org.olcbox.app.data.model.GroupCheck
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupRule
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.TransportGroup
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.TransportSelector
import org.olcbox.app.net.XrayGeodata

/**
 * A session by services, as the groups and rules the writer of a list's session takes
 * ([ListGroups], `CoreGroups`).
 *
 * All the ways a service can go are there from the start, whoever goes by them: a country
 * ([countryGroup]), a country by one kind of line, the fastest of all ([FASTEST]) and the picked server
 * ([PICKED]). So a service that is sent another way changes a rule and nothing else, and the running
 * core takes that without an end to anything. What no rule takes goes by one more group, [REST], in which
 * the person's choice stands.
 *
 * Every member of a country's group comes out in that country. A server that does not answer is left
 * for another of it, and when none answers the service waits: it does not leave by another country, nor
 * past the tunnel.
 */
class ServicesPlan(
    private val of: ServiceLines,
    private val routes: ServiceRoutes,
    /** The most servers a session holds here. */
    limit: Int = LINES
) {
    /** The servers of the session: all there are, or where [limit] leaves no room, those of the countries in use first. */
    val lines: List<ServiceLine>
    private val countries: Map<String, List<ServiceLine>>
    private val exits: Map<TransportGroup.Key, List<ServiceLine>>
    private val picked: ServiceLine?

    /** Each group by its name, in the order they are written. */
    private val made = LinkedHashMap<String, ServerGroup>()

    init {
        val ways = routes.known.map { it.second } + routes.restWay
        val inUse = ways.filterIsInstance<ServiceWay.Country>()
        picked = of.picked
        lines = within(limit, inUse)
        // A picked one that the app moves nobody to carries what is sent by it, and nothing else.
        val moved = lines.filter { it !== picked || it in of.all }
        countries = moved.filter { it.country != null }.groupBy { it.country!! }
        exits = moved.groupBy { it.exit }
        write(inUse)
    }

    val isEmpty: Boolean get() = lines.isEmpty()
    val servers: Map<String, OutboundSpec> get() = lines.associate { it.name to it.spec }

    /**
     * What [way] is in this session. A country with no server left is REJECT: its services are not let
     * through, where any other answer would send them through a country the person did not name.
     */
    fun target(way: ServiceWay): GroupTarget = when (way) {
        is ServiceWay.Country -> listOfNotNull(way.kind?.let { countryGroup(way.code, it) }, countryGroup(way.code))
            .firstOrNull { it in made }?.let { GroupTarget.Group(it) } ?: GroupTarget.Block()
        ServiceWay.Fastest -> GroupTarget.Group(listOf(FASTEST, PICKED).first { it in made })
        ServiceWay.Picked -> GroupTarget.Group(
            listOfNotNull(PICKED, of.pickedCountry?.let { countryGroup(it) }, FASTEST).first { it in made }
        )
        ServiceWay.Direct -> GroupTarget.Direct()
        ServiceWay.Block -> GroupTarget.Block()
    }

    private fun write(inUse: List<ServiceWay.Country>) {
        if (lines.isEmpty()) return
        // The core holds so many groups and no more. What is in use has its place first, then the
        // exits; a country of a huge list may have to do without a group for each kind of its lines.
        var room = GROUPS - ALWAYS - countries.size
        val kinds = countries.flatMap { (code, of) -> of.kinds().map { code to it } }
        val (used, unused) = kinds.partition { (code, kind) -> inUse.any { it.code == code && it.kind == kind } }
        val kept = used.take(room).toMutableSet().also { room -= it.size }
        val manyWays = exits.filterValues { it.size > 1 }.keys.take(room).toSet().also { room -= it.size }
        kept += unused.take(room)

        // An exit is its lines, the most preferred first; with one line it is that line.
        val ends = exits.entries.withIndex().associate { (at, exit) ->
            val ordered = exit.value.preferred().map { GroupTarget.Server(it.name) }
            exit.key to if (exit.key !in manyWays) ordered else {
                add("$EXIT$at", GroupKind.FIRST_ALIVE, ordered)
                listOf(GroupTarget.Group("$EXIT$at"))
            }
        }
        for ((code, here) in countries) {
            add(countryGroup(code), GroupKind.FASTEST, here.map { it.exit }.distinct().flatMap { ends.getValue(it) }, STAYS_IN_COUNTRY)
            for (kind in here.kinds()) {
                if (code to kind !in kept) continue
                val first = here.filter { it.kind == kind }.map { GroupTarget.Server(it.name) }
                // The rest of the country once none of that kind answers.
                add(countryGroup(code, kind), GroupKind.FIRST_ALIVE, first + GroupTarget.Group(countryGroup(code)))
            }
        }
        asked().flatMap { ends.getValue(it) }.takeIf { it.isNotEmpty() }?.let { add(FASTEST, GroupKind.FASTEST, it, STAYS_FASTEST) }
        picked?.let { line ->
            val sameExit = exits[line.exit].orEmpty().filter { it !== line }.preferred()
            add(
                PICKED, GroupKind.FIRST_ALIVE,
                (listOf(line) + sameExit).map { GroupTarget.Server(it.name) } +
                    listOfNotNull(line.country?.let { countryGroup(it) }?.takeIf { it in made }?.let { GroupTarget.Group(it) })
            )
        }
        val ways = made.keys.filterNot { it.startsWith(EXIT) }.map { GroupTarget.Group(it) }
        add(REST, GroupKind.SELECT, ways + GroupTarget.Direct(), first = target(ServiceWay.Picked).name)
    }

    private fun add(name: String, kind: GroupKind, members: List<GroupTarget>, tolerance: Int = 0, first: String = members.first().name) {
        made[name] = ServerGroup(name, kind, members, first, CHECK.copy(tolerance = tolerance), hidden = true)
    }

    /** The exits that are asked which is the fastest of all: one of each country in turn, [ASKED] of them. */
    private fun asked(): List<TransportGroup.Key> =
        inTurn(exits.keys.groupBy { exits.getValue(it).first().country }.values.map { it.toList() }).take(ASKED)

    /** The lines of the session: all, or the picked one and those in use, then one more of each country in turn. */
    private fun within(limit: Int, inUse: List<ServiceWay.Country>): List<ServiceLine> {
        val all = (listOfNotNull(picked) + of.all).distinct()
        if (all.size <= limit) return all
        fun ordered(codes: (String?) -> Boolean) = inTurn(
            of.all.filter { codes(it.country) }.groupBy { it.country }.map { (code, here) ->
                val asked = inUse.filter { it.code == code }.mapNotNull { it.kind }.toSet()
                // A line of a kind somebody asked for, then an exit's best before the second of any.
                here.filter { it.kind in asked }.take(LINES_OF_A_KIND) + inTurn(here.groupBy { it.exit }.values.map { it.preferred() })
            }
        )
        val used = inUse.map { it.code }.toSet()
        return (listOfNotNull(picked) + ordered { it in used } + ordered { it !in used }).distinct().take(limit)
    }

    private fun List<ServiceLine>.preferred() = sortedBy { TransportSelector.rank(it.kind) }

    /** The person's sites, each with what its way is; the writer puts them before every rule. */
    fun sites(): List<OwnSite> = routes.known.mapNotNull { (what, way) ->
        (what as? Routed.Site)?.let { OwnSite(ADDRESS, it.site, target(way)) }
    }

    /**
     * The services and the countries' own sites as rules, the narrower before the wider: what was said of a
     * service is not to be taken by another that holds its names among more. [regions] are the lists of each
     * country a route names.
     */
    private fun rules(regions: Map<String, XrayGeodata.Lists>): List<GroupRule> {
        val placed = ArrayList<Pair<Service, GroupTarget>>()
        for ((what, way) in routes.known) {
            val service = (what as? Routed.Service)?.let { Services.of(it.id) } ?: continue
            val wider = placed.indexOfFirst { (other, _) -> other.holds(service) }
            placed.add(if (wider < 0) placed.size else wider, service to target(way))
        }
        return placed.map { (service, to) ->
            GroupRule(to, names = service.sites.map(::inForm), addresses = service.ranges, resolve = false)
        } + routes.known.mapNotNull { (what, way) ->
            val lists = (what as? Routed.Region)?.let { regions[it.code] } ?: return@mapNotNull null
            GroupRule(target(way), names = lists.domains, addresses = lists.cidrs, resolve = false)
        }
    }

    fun groups(regions: Map<String, XrayGeodata.Lists> = emptyMap()) =
        ListGroups(groups = made.values.toList(), rules = rules(regions), rest = GroupTarget.Group(REST))

    /** The choices of the session's groups: where what no rule takes goes. */
    fun choices(): Map<String, String> = mapOf(REST to restMember(routes.restWay))

    /** The member of [REST] that [way] is. Stopping everything is no way for it: what is picked carries it then. */
    fun restMember(way: ServiceWay): String =
        target(way).takeUnless { it is GroupTarget.Block }?.name ?: target(ServiceWay.Picked).name

    companion object {
        /** What stands where a list's address would: settings, records and sets know a session by it. */
        const val ADDRESS = "services"

        const val REST = "rest"
        const val FASTEST = "fastest"
        const val PICKED = "picked"
        private const val EXIT = "exit:"

        /** The most servers of a session where memory does not say less. */
        const val LINES = 400

        /** The core holds 255 groups; [REST] is written twice (`SessionGroup.Twin`). */
        private const val GROUPS = 255
        private const val ALWAYS = 4

        /** How many exits are asked which of them is the fastest of all. */
        private const val ASKED = 24
        private const val LINES_OF_A_KIND = 8

        /**
         * How many milliseconds later a server may answer than the best of its country and stay in use: a
         * service sees the address change.
         */
        private const val STAYS_IN_COUNTRY = 500
        private const val STAYS_FASTEST = 250

        private val CHECK = GroupCheck(interval = 600, lazy = true)

        fun countryGroup(code: String, kind: TransportKind? = null): String =
            if (kind == null) "country:$code" else "country:$code:${kind.name}"

        private fun inForm(site: String): String = if (':' in site) site else "domain:$site"

        /** The first of each, then the second of each, and so on. */
        private fun <T> inTurn(of: List<List<T>>): List<T> =
            (0 until (of.maxOfOrNull { it.size } ?: 0)).flatMap { at -> of.mapNotNull { it.getOrNull(at) } }
    }
}

/** Whether a name of [other] is a name of this service, or lies under one. */
private fun Service.holds(other: Service): Boolean {
    val mine = sites.mapTo(HashSet()) { it.substringAfter(':') }
    return other.sites.any { site ->
        generateSequence(site.substringAfter(':')) { it.substringAfter('.', "").ifEmpty { null } }.any { it in mine }
    }
}
