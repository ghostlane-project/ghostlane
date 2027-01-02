package org.olcbox.app.ui.features.home.services

import androidx.compose.runtime.Immutable
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.data.model.ServicesChoice
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.core.GroupState
import org.olcbox.app.net.services.ServiceLine
import org.olcbox.app.net.services.ServiceLines
import org.olcbox.app.net.services.Services
import org.olcbox.app.net.services.ServicesPlan
import org.olcbox.app.net.services.kinds

/** What became of a way. */
enum class WayState {
    GOES,

    /** No server of it answers: what goes by it waits. */
    SILENT,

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
    val state: WayState = WayState.GOES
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
    /** It has a line of the kind asked for. Where it has none the rest is said of its other lines. */
    val offered: Boolean
)

/**
 * The person's services as they stand: where each goes, by what the running session says ([live]), and
 * with none by the last measurement of the lists ([pings], by the entry's storage id).
 */
class ServicesView(
    private val choice: ServicesChoice,
    private val lines: ServiceLines,
    live: List<GroupState>?,
    private val pings: Map<String, Int?> = emptyMap()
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

    /** The kinds of line there are to any country, the most preferred first. */
    val kinds: List<TransportKind> = lines.countries.values.flatten().kinds()

    fun now(way: ServiceWay): WayNow = when (way) {
        ServiceWay.Direct, ServiceWay.Block -> WayNow()
        is ServiceWay.Country -> if (!lines.carries(ServiceWay.Country(way.code))) WayNow(way.code, state = WayState.GONE) else
            (inGroup(ServicesPlan.countryGroup(way.code, way.kind), ServicesPlan.countryGroup(way.code)) ?: measured(way))
                .copy(country = way.code)
        ServiceWay.Fastest -> inGroup(ServicesPlan.FASTEST, ServicesPlan.PICKED) ?: WayNow()
        ServiceWay.Picked -> lines.picked?.let { line ->
            inGroup(ServicesPlan.PICKED) ?: WayNow(line.country, line.name, line.kind, answers[line.name]?.delayMs)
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
            state = if (member?.silent == true) WayState.SILENT else WayState.GOES
        )
    }

    /** With no session: what the lists' own measurement says of a country, and nothing it does not say. */
    private fun measured(way: ServiceWay.Country): WayNow =
        cell(way.code, way.kind).let { WayNow(way.code, kind = way.kind ?: it.kind, delayMs = it.delayMs) }

    /** Every country there are servers in, for a choice among the lines of [kind], or of all with none. */
    fun countries(kind: TransportKind?): List<CountryCell> =
        lines.countries.keys.map { code -> cell(code, kind).let { if (it.offered) it else cell(code, null).copy(offered = false) } }

    private fun cell(code: String, kind: TransportKind?): CountryCell {
        val here = lines.countries[code].orEmpty().filter { kind == null || it.kind == kind }
        val asked = here.filter { it.name in answers }
        val best = asked.filter { answers.getValue(it.name).delayMs != null }.minByOrNull { answers.getValue(it.name).delayMs!! }
        return CountryCell(
            code = code,
            kind = best?.kind ?: kind,
            delayMs = best?.let { answers.getValue(it.name).delayMs },
            silent = best == null && here.isNotEmpty() && asked.size == here.size,
            offered = here.isNotEmpty()
        )
    }

    /** One server of each country that has a line of [kind], or any with none: whom to ask with no session how far the country is. */
    fun toMeasure(kind: TransportKind? = null): List<String> = lines.countries.values.mapNotNull { here ->
        val of = here.filter { kind == null || it.kind == kind }
        of.minByOrNull { line -> of.kinds().indexOf(line.kind) }?.storageId
    }

    /** The groups of the running session to ask the same: that of the fastest holds each exit by its first line alone. */
    fun groupsToMeasure(kind: TransportKind? = null): List<String> =
        if (kind == null) listOf(ServicesPlan.FASTEST)
        else lines.countries.keys.map { ServicesPlan.countryGroup(it, kind) }.filter { it in groups.orEmpty() }
}
