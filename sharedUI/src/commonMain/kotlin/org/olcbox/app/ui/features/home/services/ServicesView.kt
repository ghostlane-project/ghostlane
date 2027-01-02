package org.olcbox.app.ui.features.home.services

import androidx.compose.runtime.Immutable
import org.olcbox.app.data.model.Road
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.data.model.ServicesChoice
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.core.GroupState
import org.olcbox.app.net.services.LineFilter
import org.olcbox.app.net.services.ServiceLine
import org.olcbox.app.net.services.ServiceLines
import org.olcbox.app.net.services.Services
import org.olcbox.app.net.services.ServicesPlan
import org.olcbox.app.net.services.kinds
import org.olcbox.app.net.services.lines
import org.olcbox.app.net.services.roads

/** What became of a way. */
enum class WayState {
    GOES,

    /** No server of it answers: what goes by it waits. */
    SILENT,

    /** The device has no network: no server can answer, and nobody is to blame for it. */
    NO_NETWORK,

    /** The lists have no server there any more: what goes by it is stopped. */
    GONE
}

/** Where a way comes out now. */
@Immutable
data class WayNow(
    /** The two letters of the country; null where there is none to name. */
    val country: String? = null,
    /** The server in use, by its name in its list; null where no session says one. */
    val server: String? = null,
    val kind: TransportKind? = null,
    val delayMs: Int? = null,
    val state: WayState = WayState.GOES,
    /** How the server in use is reached; null where the lists have one road only, and there is nothing to tell apart. */
    val road: Road? = null
)

/** One service of the card, or with no [what] everything else. */
@Immutable
data class ServiceRow(
    val what: Routed?,
    val way: ServiceWay,
    val now: WayNow,
    /** The country everything else was sent to and that the lists have no more: [way] carries it in its place. */
    val gone: String? = null
)

/** One country of the sheet. */
@Immutable
data class CountryCell(
    val code: String,
    /** The kind of line that answered first, or the one asked for; null where nobody has asked. */
    val kind: TransportKind?,
    val delayMs: Int?,
    /** Every server of it was asked, and none answered. */
    val silent: Boolean,
    /** It has a line of what is asked for. Where it has none the rest is said of its other lines. */
    val offered: Boolean,
    /** The road of the line [kind] is of, as in [WayNow.road]. */
    val road: Road? = null
)

/**
 * The person's services as they stand: where each goes, by what the running session says ([live]), and
 * with none by the last measurement of the lists ([pings], by the entry's storage id).
 */
class ServicesView(
    private val choice: ServicesChoice,
    private val lines: ServiceLines,
    live: List<GroupState>?,
    private val pings: Map<String, Int?> = emptyMap(),
    private val hasNetwork: Boolean = true
) {
    private val groups: Map<String, GroupState>? = live?.associateBy { it.name }
    private val byName: Map<String, ServiceLine> = (lines.all + listOfNotNull(lines.picked)).associateBy { it.name }

    private class Answer(val delayMs: Int?)

    /** What each server answered to whoever asked it last. A group in a group is the server it stands on. */
    private val answers: Map<String, Answer> = buildMap {
        if (live == null) {
            byName.values.forEach { line -> if (line.storageId in pings) put(line.name, Answer(pings[line.storageId])) }
            return@buildMap
        }
        for (group in live) for (member in group.members) {
            if (member.delayMs == null && !member.silent) continue
            val server = groups?.get(member.name)?.server ?: member.name
            if (member.delayMs != null || server !in this) put(server, Answer(member.delayMs))
        }
    }

    /** The kinds of line there are to any country, the most preferred first. */
    val kinds: List<TransportKind> = lines.countries.values.flatten().kinds()

    /** The roads there are to any country, where they are more than one. */
    val roads: List<Road> = lines.countries.values.flatten().roads()

    /** What the card lists, without a service this build does not know. */
    val rows: List<ServiceRow> = choice.shown
        .filter { (what, _) -> what !is Routed.Service || Services.of(what.id) != null }
        .map { (what, way) -> ServiceRow(what, way, now(way)) }

    /** Everything else is never stopped: with its country gone it goes by the picked server, and the row says so. */
    val rest: ServiceRow = choice.routes.restWay.let { way ->
        val gone = (way as? ServiceWay.Country)?.code?.takeIf { now(way).state == WayState.GONE }
        val by = meant(if (gone == null) way else ServiceWay.Picked)
        ServiceRow(null, by, now(by), gone)
    }

    /** With a room picked, which carries no service, a server of its country stands in for it, or the fastest. */
    private fun meant(way: ServiceWay): ServiceWay =
        if (way != ServiceWay.Picked || lines.picked != null) way
        else lines.pickedCountry?.takeIf { it in lines.countries }?.let { ServiceWay.Country(it) } ?: ServiceWay.Fastest

    /** How many servers the ways stand on; only a running session has such. */
    val serversAtWork: Int =
        if (live == null) 0
        else (rows + rest).filter { it.now.state == WayState.GOES }.mapNotNull { it.now.server }.distinct().size

    /** [filter] without what the lists have no more. */
    fun known(filter: LineFilter) = LineFilter(filter.kind?.takeIf { it in kinds }, filter.road?.takeIf { it in roads })

    /** What of [filter] the country [code] has: all of it, its road, its kind, or none of it. */
    fun has(code: String, filter: LineFilter): LineFilter {
        val here = lines.countries[code].orEmpty()
        return listOf(filter, LineFilter(road = filter.road), LineFilter(kind = filter.kind)).firstOrNull { here.any(it::takes) } ?: LineFilter()
    }

    fun now(way: ServiceWay): WayNow = when (way) {
        ServiceWay.Direct, ServiceWay.Block -> WayNow()
        is ServiceWay.Country -> if (!lines.carries(ServiceWay.Country(way.code))) WayNow(way.code, state = WayState.GONE) else
            (inGroup(*ServicesPlan.groupsFor(way).toTypedArray()) ?: measured(way)).copy(country = way.code)
        ServiceWay.Fastest -> inGroup(ServicesPlan.FASTEST, ServicesPlan.PICKED) ?: WayNow()
        ServiceWay.Picked -> lines.picked?.let { line ->
            inGroup(ServicesPlan.PICKED) ?: WayNow(line.country, line.name, line.kind, answers[line.name]?.delayMs, road = told(line))
        } ?: now(meant(way))
    }

    /** The first of these groups that the session has. */
    private fun inGroup(vararg names: String): WayNow? {
        val group = names.firstNotNullOfOrNull { groups?.get(it) } ?: return null
        val member = group.members.firstOrNull { it.name == group.member }
        val line = group.server?.let(byName::get)
        return WayNow(
            country = line?.country,
            server = group.server,
            kind = line?.kind,
            delayMs = member?.delayMs ?: answers[group.server]?.delayMs,
            state = when {
                !hasNetwork -> WayState.NO_NETWORK
                member?.silent == true -> WayState.SILENT
                else -> WayState.GOES
            },
            road = line?.let(::told)
        )
    }

    private fun told(line: ServiceLine): Road? = line.road.takeIf { roads.isNotEmpty() }

    /** With no session: what the lists' own measurement says of a country, and nothing it does not say. */
    private fun measured(way: ServiceWay.Country): WayNow =
        cell(way.code, has(way.code, way.lines)).let { WayNow(way.code, kind = it.kind, delayMs = it.delayMs, road = it.road) }

    /** Every country there are servers in, for a choice among the lines [filter] takes. */
    fun countries(filter: LineFilter = LineFilter()): List<CountryCell> =
        lines.countries.keys.map { code -> has(code, filter).let { cell(code, it).copy(offered = it == filter) } }

    private fun cell(code: String, filter: LineFilter): CountryCell {
        val here = lines.countries[code].orEmpty().filter(filter::takes)
        val asked = here.filter { it.name in answers }
        val best = asked.filter { answers.getValue(it.name).delayMs != null }.minByOrNull { answers.getValue(it.name).delayMs!! }
        return CountryCell(
            code = code,
            kind = best?.kind ?: filter.kind,
            delayMs = best?.let { answers.getValue(it.name).delayMs },
            silent = best == null && here.isNotEmpty() && asked.size == here.size,
            offered = here.isNotEmpty(),
            road = best?.let(::told) ?: filter.road?.takeIf { it in roads }
        )
    }

    /** One server of each country that has a line [filter] takes: whom to ask with no session how far the country is. */
    fun toMeasure(filter: LineFilter = LineFilter()): List<String> = lines.countries.values.mapNotNull { here ->
        val of = here.filter(filter::takes)
        of.minByOrNull { line -> of.kinds().indexOf(line.kind) }?.storageId
    }

    /** The groups of the running session to ask the same: that of the fastest holds each exit by its first line alone. */
    fun groupsToMeasure(filter: LineFilter = LineFilter()): List<String> =
        if (filter.isAny) listOf(ServicesPlan.FASTEST)
        else lines.countries.mapNotNull { (code, here) ->
            if (here.none(filter::takes)) return@mapNotNull null
            // A country with one road has no group of it, nor has a road with one kind a group of that.
            val road = filter.road?.takeIf { here.roads().isNotEmpty() }
            val kind = filter.kind?.takeUnless { road != null && here.filter { it.road == road }.kinds().size == 1 }
            ServicesPlan.countryGroup(code, kind, road)
        }.filter { it in groups.orEmpty() }
}
