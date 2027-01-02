package org.olcbox.app.net.services

import org.olcbox.app.data.model.GroupCheck
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupRule
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.data.model.Road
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
 * ([countryGroup]), a country by one kind of line or one road, the fastest of all ([FASTEST]) and the picked server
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
        is ServiceWay.Country -> groupsFor(way).firstOrNull { it in made }?.let { GroupTarget.Group(it) } ?: GroupTarget.Block()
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
        // exits; a country of a huge list may have to do without a group for each road and kind of its lines.
        var room = GROUPS - ALWAYS - countries.size
        val asks = countries.flatMap { (code, here) -> here.asks(code) }
        val kept = mutableSetOf<ServiceWay.Country>()
        fun keep(ask: ServiceWay.Country) {
            // A road of several exits is two groups: the fastest of them, and the country behind it.
            val takes = if (ask.road != null && ask.kind == null) 2 else 1
            if (ask !in kept && takes <= room) {
                kept += ask
                room -= takes
            }
        }
        // One by a kind and a road goes on to the road's own group.
        asks.filter { ask -> inUse.any { it == ask || it.copy(kind = null) == ask } }.forEach(::keep)
        val manyWays = exits.filterValues { it.size > 1 }.keys.take(room).toSet().also { room -= it.size }
        asks.sortedBy { if (it.kind == null) 0 else if (it.road == null) 1 else 2 }.forEach(::keep)

        // An exit is its lines, the most preferred first; with one line it is that line.
        val ends = exits.entries.withIndex().associate { (at, exit) ->
            val ordered = exit.value.preferred().map { GroupTarget.Server(it.name) }
            exit.key to if (exit.key !in manyWays) ordered else {
                add("$EXIT$at", GroupKind.FIRST_ALIVE, ordered)
                listOf(GroupTarget.Group("$EXIT$at"))
            }
        }
        for ((code, here) in countries) {
            fun exitsOf(of: List<ServiceLine>) = of.map { it.exit }.distinct().flatMap { ends.getValue(it) }
            add(countryGroup(code), GroupKind.FASTEST, exitsOf(here), STAYS_IN_COUNTRY)
            for (ask in here.asks(code)) {
                if (ask !in kept) continue
                val of = here.filter(ask.lines::takes)
                val first = if (ask.kind != null) of.map { GroupTarget.Server(it.name) } else exitsOf(of).let { ends ->
                    if (ends.size == 1) ends else {
                        val road = "$ROAD$code:${ask.road!!.key}"
                        add(road, GroupKind.FASTEST, ends, STAYS_IN_COUNTRY)
                        listOf(GroupTarget.Group(road))
                    }
                }
                // Once none of these answers: the others of the road, where one was asked for, and the country's.
                val then = groupsFor(ask).drop(1).first { it in made }
                add(countryGroup(code, ask.kind, ask.road), GroupKind.FIRST_ALIVE, first + GroupTarget.Group(then))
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
        val ways = made.keys.filterNot { it.startsWith(EXIT) || it.startsWith(ROAD) }.map { GroupTarget.Group(it) }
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
                val asked = inUse.filter { it.code == code }.map { it.lines }.filterNot { it.isAny }
                // A line of a kind or a road somebody asked for, then an exit's best before the second of any.
                here.filter { line -> asked.any { it.takes(line) } }.take(LINES_OF_A_KIND) +
                    inTurn(here.groupBy { it.exit }.values.map { it.preferred() })
            }
        )
        val used = inUse.map { it.code }.toSet()
        return (listOfNotNull(picked) + ordered { it in used } + ordered { it !in used }).distinct().take(limit)
    }

    private fun List<ServiceLine>.preferred() = sortedBy { TransportSelector.rank(it.kind) }

    /**
     * What can be asked of a country [code] with these servers: each road where there are two, each kind, and
     * each kind by each road that has several. In this order each stands behind the one it goes on to.
     */
    private fun List<ServiceLine>.asks(code: String): List<ServiceWay.Country> {
        val roads = roads()
        return roads.map { ServiceWay.Country(code, road = it) } + kinds().map { ServiceWay.Country(code, it) } +
            roads.flatMap { road ->
                filter { it.road == road }.kinds().takeIf { it.size > 1 }.orEmpty().map { ServiceWay.Country(code, it, road) }
            }
    }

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
        val services = routes.known
            .mapNotNull { (what, way) -> (what as? Routed.Service)?.let { Services.of(it.id) }?.let { it to way } }
            .sortedByDescending { (service, _) -> service.depth }
        return services.map { (service, way) ->
            val of = Routed.Service(service.id).key
            GroupRule(target(way), names = service.sites, addresses = service.ranges, resolve = false, of = of)
        } + routes.known.mapNotNull { (what, way) ->
            val lists = (what as? Routed.Region)?.let { regions[it.code] } ?: return@mapNotNull null
            GroupRule(target(way), names = lists.domains, addresses = lists.cidrs, resolve = false, of = what.key)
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
        private const val ROAD = "road:"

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

        fun countryGroup(code: String, kind: TransportKind? = null, road: Road? = null): String =
            ServiceWay.Country(code, kind, road).key

        /**
         * The groups that can carry [way], the one it asks for first. The road counts for more than the kind:
         * of a country that has both and not together it is the road that is kept.
         */
        fun groupsFor(way: ServiceWay.Country): List<String> = listOf(
            way, way.copy(kind = null), way.copy(road = null), ServiceWay.Country(way.code)
        ).map { it.key }.distinct()

        /** The first of each, then the second of each, and so on. */
        private fun <T> inTurn(of: List<List<T>>): List<T> =
            (0 until (of.maxOfOrNull { it.size } ?: 0)).flatMap { at -> of.mapNotNull { it.getOrNull(at) } }
    }
}
