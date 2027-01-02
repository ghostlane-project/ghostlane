package org.olcbox.app.net.services

import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.Road
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.net.TransportGroup
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.TransportSelector
import org.olcbox.app.net.core.CoreGroups
import org.olcbox.app.net.transportKind

/** A server a session by services can hold. */
class ServiceLine(
    /** What the session and the screens call it: one name to one server, over all lists. */
    val name: String,
    val storageId: String,
    val kind: TransportKind,
    /** The two letters of the country it comes out in; null where its name does not say one. */
    val country: String?,
    /** The exit it leads to: lines of one exit differ only in the way to it. */
    val exit: TransportGroup.Key,
    val spec: OutboundSpec,
    /** How it gets there; null where its name tells of a server on the way and not in which country. */
    val road: Road? = Road.Straight
)

/** Which of a country's servers are meant: those of one [kind] of line, by one [road], or any. */
data class LineFilter(val kind: TransportKind? = null, val road: Road? = null) {
    val isAny: Boolean get() = this == LineFilter()

    fun takes(line: ServiceLine): Boolean = (kind == null || line.kind == kind) && (road == null || line.road == road)
}

val ServiceWay.Country.lines: LineFilter get() = LineFilter(kind, road)

/**
 * The servers of every list that a session by services can hold, by the country each comes out in.
 *
 * Left out is a room, which no outbound of the core can be, and what the app never moves anybody to by
 * itself: a proxy or a line in the clear, and one through a relay. One of those that the person picked
 * is here as [picked], and in no country.
 */
class ServiceLines(
    entries: List<LocationEntry>,
    /** The entry picked on the first screen. */
    active: LocationEntry?
) {
    /** In the lists' order, without a [picked] one the app moves nobody to. */
    val all: List<ServiceLine>

    /** Two letters to the country's servers. */
    val countries: Map<String, List<ServiceLine>>

    /** The server picked on the first screen; null where it is a room, or none is picked. */
    val picked: ServiceLine?

    /** The country of what is picked, a room's too. */
    val pickedCountry: String?

    init {
        val taken = HashSet<String>()
        val (moved, unmoved) = entries
            .filter { it.location.transportKind() !in LEFT_OUT || it.storageId == active?.storageId }
            .mapNotNull { lineOf(it, taken) }
            .partition { it.kind !in LEFT_OUT }
        all = moved
        countries = all.filter { it.country != null }.groupBy { it.country!! }
        picked = (all + unmoved).firstOrNull { it.storageId == active?.storageId }
        pickedCountry = picked?.country ?: active?.let { countryOf(TransportGroup.keyOf(it).baseName) }
    }

    val isEmpty: Boolean get() = all.isEmpty() && picked == null

    /** The kinds of line there are to the country [code], the most preferred first. */
    fun kinds(code: String): List<TransportKind> = countries[code].orEmpty().kinds()

    /** Whether a server here can carry [way], the kind it names too. */
    fun carries(way: ServiceWay): Boolean = when (way) {
        is ServiceWay.Country -> countries[way.code].orEmpty().any(way.lines::takes)
        ServiceWay.Fastest, ServiceWay.Picked -> !isEmpty
        ServiceWay.Direct, ServiceWay.Block -> true
    }

    companion object {
        private val LEFT_OUT = setOf(TransportKind.Socks, TransportKind.Plain, TransportKind.Relay)

        /** Whether the lines of these [entries] would be any. */
        fun any(entries: List<LocationEntry>, activeId: String?): Boolean = entries.any {
            (it.location.transportKind() !in LEFT_OUT || it.storageId == activeId) && lineOf(it, HashSet()) != null
        }

        /** What many lists write between a route's entry and its exit, as in `🇷🇺 Москва → 🇩🇪`. */
        private val ARROWS = listOf("→", "⟶", "⇒", "➔", "➜", "➝", "➞", "➡", "->", "=>")

        /** A route as ProofKit writes it, behind a seller's own name too: `Мой VPN FI 2 via RU`, `Shop NL Direct`. */
        private val ROUTE = Regex("""(?:^|\s)([A-Z]{2})(?: \d+)? (?:Direct|via)(?=\s|$)""")

        /**
         * The country a server's name says it comes out in: by its code or flag, else in words. Of a route
         * only what its last arrow leads to counts, and where that says none there is none: the country
         * before it is on the way.
         */
        fun countryOf(name: String): String? {
            val end = ARROWS.maxOf { arrow -> name.lastIndexOf(arrow).let { if (it < 0) 0 else it + arrow.length } }
            // ➡ is mostly followed by the sign that asks for its picture.
            val exit = name.substring(end).trim { it.isWhitespace() || it == '\uFE0F' }.ifEmpty { name }
            val code = ROUTE.find(exit)?.let { it.groupValues[1] }?.takeIf(Countries::isCode)
                ?: TransportGroup.countryOf(exit)?.takeIf(Countries::isCode)
                ?: Countries.inName(exit)
            return if (code == "UK") "GB" else code
        }

        /** Before the country a route goes through: `DE via RU`, `Германия (через Россию)`, `德国 经俄罗斯`. */
        private val THROUGH = Regex(
            """(?:^|[^\p{L}\p{N}])(?:(?:via|through|через|از طریق|از راه)\s+(?:the\s+)?|经由?|經由?)(.+)""", RegexOption.IGNORE_CASE
        )

        /** The country [text] opens with, by its flag, its code or its name: what comes after is of something else. */
        private fun countryAtStart(text: String): String? = TransportGroup.countryOf(text.take(FLAG))?.takeIf { text[0] == '\uD83C' }
            ?: text.takeWhile { it in 'A'..'Z' }.takeIf { it.length == 2 && text.getOrNull(2)?.isLetter() != true && Countries.isCode(it) }
                ?.let { if (it == "UK") "GB" else it }
            ?: Countries.atStart(text)

        /** The chars of a flag. */
        private const val FLAG = 4

        /**
         * How a server is reached, by its name: a route names the country it begins in, before its first
         * arrow or behind `via`. A name that tells of no route is of a server the device connects to
         * itself, and so is one that goes `via` what is no country; null where an arrow tells of a route
         * and nothing before it says where that begins.
         */
        fun roadOf(name: String): Road? {
            THROUGH.find(name)?.let { said -> countryAtStart(said.groupValues[1]) }?.let { return Road.Via(it) }
            val stops = name.split(*ARROWS.toTypedArray()).map { stop -> stop.trim { it.isWhitespace() || it == '\uFE0F' } }
            // An arrow with nothing before it, or nothing behind it, is a picture.
            if (stops.last().isEmpty()) return Road.Straight
            val begins = stops.dropLast(1).firstOrNull { it.isNotEmpty() } ?: return Road.Straight
            return countryOf(begins)?.let(Road::Via)
        }

        private fun lineOf(entry: LocationEntry, taken: MutableSet<String>): ServiceLine? {
            if (entry.kind == LocationKind.Olcrtc) return null
            // An entry that only shows a text leads nowhere.
            if (TransportGroup.dialledHost(entry) == null) return null
            val spec = entry.rawLink?.let(LinkParser::parse) ?: return null
            if (!CoreGroups.dials(spec)) return null
            val exit = TransportGroup.keyOf(entry)
            val plain = entry.name.ifBlank { entry.location.displayName() }.trim()
            var name = plain
            var more = 2
            while (!taken.add(name)) name = "$plain (${more++})"
            return ServiceLine(
                name, entry.storageId, entry.location.transportKind(), countryOf(exit.baseName), exit, spec, roadOf(exit.baseName)
            )
        }
    }
}

/** The kinds of these lines, the most preferred first. */
internal fun List<ServiceLine>.kinds(): List<TransportKind> = map { it.kind }.distinct().sortedBy(TransportSelector::rank)

/** The roads of these lines there is a choice between, the one without a stop first; none where all go by one. */
internal fun List<ServiceLine>.roads(): List<Road> = map { it.road }.distinct().takeIf { it.size > 1 }.orEmpty()
    .filterNotNull().sortedBy { if (it == Road.Straight) "" else it.key }
