package org.olcbox.app.net

import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.vpn.olc.OlcSession

/**
 * Groups the locations that are the same exit reached over different transports.
 *
 * The coordinator publishes one exit several times and tells them apart by a name
 * suffix: `US via RU | 0.13TON/GB`, `… · Hysteria2`, `… · XHTTP`, `… · WebTunnel`, `… · Relay`. The edge host is
 * NOT usable as the key — one RU edge fronts US, JP, IT and IN, so host grouping
 * would mix countries.
 *
 * If that naming convention ever changes, every group collapses to a single member:
 * fallback quietly stops happening, which is the safe direction. A wrong grouping
 * would connect someone to another country; a missing one only costs the feature.
 */
object TransportGroup {

    /** Suffixes the coordinator appends, longest first so stripping is unambiguous. */
    private val TRANSPORT_SUFFIXES = listOf(
        " · Hysteria2", " · WebTunnel", " · olcRTC", " · XHTTP", " · Relay",
        // Not the coordinator's: the names other lists give these lines.
        " · AmneziaWG", " · WireGuard", " · MASQUE", " · AnyTLS", " · TUIC",
    )

    data class Key(
        val subscriptionUrl: String?,
        val baseName: String
    )

    /** Display name with the transport suffix removed. */
    fun baseName(name: String): String {
        val trimmed = name.trim()
        val suffix = TRANSPORT_SUFFIXES.firstOrNull { trimmed.endsWith(it) } ?: return trimmed
        return trimmed.removeSuffix(suffix).trim()
    }

    fun keyOf(entry: LocationEntry): Key = Key(
        subscriptionUrl = entry.subscriptionUrl?.trim()?.takeIf { it.isNotBlank() },
        baseName = baseName(entry.name.ifBlank { entry.location.displayName() })
    )

    /**
     * Siblings of [entry] — the same exit over other transports.
     *
     * olcRTC never joins a group: there is a single olcRTC entry and it is a
     * different exit country and price line, so falling into it automatically
     * would move the user somewhere they did not choose.
     */
    fun siblings(entry: LocationEntry, all: List<LocationEntry>): List<LocationEntry> {
        if (entry.location.kind == LocationKind.Olcrtc) return listOf(entry)
        val key = keyOf(entry)
        return all.filter { candidate ->
            candidate.location.kind != LocationKind.Olcrtc && keyOf(candidate) == key
        }
    }

    fun groupByExit(all: List<LocationEntry>): Map<Key, List<LocationEntry>> =
        all.filter { it.location.kind != LocationKind.Olcrtc }.groupBy { keyOf(it) }

    /**
     * The country a line serves, from its name: the two capital letters it
     * opens with ([leadingCodeOf]), or else the flag in it, as most lists write
     * it. Null when it has neither: names of countries in words are not guessed
     * at, and such a line gets no country step. Null too for two different
     * flags: that is a route, which end of it is the country cannot be told,
     * and a session must not move between countries on a guess.
     */
    fun countryOf(name: String): String? = leadingCodeOf(name) ?: flagCodeOf(name)

    /**
     * The code a name leads with: a core line's base name (`US via RU | 0.13TON/GB`,
     * `DE Direct | …`) and an olcRTC line's (`DE · olcRTC`, `DE · olcRTC · WB`).
     * Two capital letters and nothing else, or null. What draws a name asks this
     * one: a flag in a name is already on the screen, and there is no text to cut.
     */
    fun leadingCodeOf(name: String): String? {
        val first = name.trim().substringBefore(' ').substringBefore('|').trim()
        return first.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } }
    }

    /** The code of [name]'s flag, or null with none or with two different ones: each a pair of regional indicators. */
    private fun flagCodeOf(name: String): String? {
        var code: String? = null
        var i = 0
        while (i + 3 < name.length) {
            val first = indicatorAt(name, i)
            val second = if (first != null) indicatorAt(name, i + 2) else null
            if (first == null || second == null) {
                i++
                continue
            }
            val flag = "$first$second"
            if (code != null && code != flag) return null
            code = flag
            i += 4
        }
        return code?.takeIf { it !in NOT_COUNTRIES }
    }

    /** Flags of no one country: a session could not stay inside them. */
    private val NOT_COUNTRIES = setOf("EU", "UN")

    /** The letter of the regional indicator whose surrogate pair starts at [i], or null. */
    private fun indicatorAt(text: String, i: Int): Char? {
        // U+1F1E6 (A) to U+1F1FF (Z) are D83C DDE6 to D83C DDFF.
        if (text[i] != '\uD83C' || text[i + 1] !in '\uDDE6'..'\uDDFF') return null
        return 'A' + (text[i + 1] - '\uDDE6')
    }

    /**
     * The other exits of [entry]'s country in the same server list: core lines
     * only, in the list's order, [entry]'s own exit left out, and so are SOCKS5
     * proxies and lines that go nowhere ([dialledHost]). Where a session
     * may go when its exit stops answering (SessionFailover). For an olcRTC
     * [entry] these are all the country's core lines. Nothing for a list whose
     * names say no country ([countryOf]), as for [olcrtcFallbacks].
     */
    fun sameCountryExits(entry: LocationEntry, all: List<LocationEntry>): List<LocationEntry> {
        val url = entry.subscriptionUrl?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
        val own = keyOf(entry)
        val country = countryOf(own.baseName) ?: return emptyList()
        return all.filter { candidate ->
            candidate.location.kind != LocationKind.Olcrtc &&
                candidate.location.kind != LocationKind.Socks &&
                candidate.subscriptionUrl?.trim() == url &&
                dialledHost(candidate) != null &&
                keyOf(candidate).let { it != own && countryOf(it.baseName) == country }
        }
    }

    /**
     * The other olcRTC rooms of an olcRTC [entry]'s country in the same list, in
     * the list's order, but for those this app cannot join ([OlcSession.refusal]).
     */
    fun otherRooms(entry: LocationEntry, all: List<LocationEntry>): List<LocationEntry> {
        if (entry.location.kind != LocationKind.Olcrtc) return emptyList()
        val url = entry.subscriptionUrl?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
        val country = countryOf(entry.name.ifBlank { entry.location.displayName() }) ?: return emptyList()
        return all.filter { candidate ->
            candidate.storageId != entry.storageId &&
                candidate.location.kind == LocationKind.Olcrtc &&
                candidate.subscriptionUrl?.trim() == url &&
                countryOf(candidate.name.ifBlank { candidate.location.displayName() }) == country &&
                joinable(candidate)
        }
    }

    /**
     * The olcRTC lines of [entry]'s subscription for [entry]'s own country, in the
     * order the subscription lists them (Telemost, WB, SaluteJazz). The smart
     * connect's last resort: the same country, never another one, so no line for
     * this country means none at all. A room this app cannot join
     * ([OlcSession.refusal]) is left out: connected last, it would end in a
     * refusal while the next one works.
     */
    fun olcrtcFallbacks(entry: LocationEntry, all: List<LocationEntry>): List<LocationEntry> {
        if (entry.location.kind == LocationKind.Olcrtc) return emptyList()
        val url = entry.subscriptionUrl?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
        val country = countryOf(keyOf(entry).baseName) ?: return emptyList()
        return all.filter { candidate ->
            candidate.location.kind == LocationKind.Olcrtc &&
                candidate.subscriptionUrl?.trim() == url &&
                countryOf(candidate.name.ifBlank { candidate.location.displayName() }) == country &&
                joinable(candidate)
        }
    }

    /**
     * The exits of [entry]'s list other than [entry]'s own, each as its core
     * lines, in the list's order. Of any country: where smart connect looks
     * when the tapped exit is silent. Nothing for a line that is in no list.
     */
    fun otherExits(entry: LocationEntry, all: List<LocationEntry>): Map<Key, List<LocationEntry>> {
        val url = entry.subscriptionUrl?.trim()?.takeIf { it.isNotBlank() } ?: return emptyMap()
        val own = keyOf(entry)
        return groupByExit(all.filter { it.subscriptionUrl?.trim() == url }) - own
    }

    /** Every olcRTC line of [entry]'s list this app can join, of any country, in the list's order. */
    fun listRooms(entry: LocationEntry, all: List<LocationEntry>): List<LocationEntry> {
        val url = entry.subscriptionUrl?.trim()?.takeIf { it.isNotBlank() } ?: return emptyList()
        return all.filter { candidate ->
            candidate.location.kind == LocationKind.Olcrtc &&
                candidate.subscriptionUrl?.trim() == url &&
                joinable(candidate)
        }
    }

    /**
     * The server a core line dials, or null where there is none to ask: a link
     * that does not parse, or a loopback, unspecified or empty address, which
     * lists use for a line that only shows a text. Nobody is moved to such a line.
     */
    fun dialledHost(line: LocationEntry): String? {
        val host = line.location.rawLink?.let { LinkParser.parse(it) }?.host
            ?.trim()?.removePrefix("[")?.removeSuffix("]")?.removeSuffix(".")?.lowercase()
            ?: return null
        val nowhere = host.isEmpty() || host == "localhost" || host == "0.0.0.0" ||
            (host.startsWith("127.") && host.all { it.isDigit() || it == '.' }) ||
            // `::` and `::1`, however many of their zeros are written out.
            (':' in host && host.filterNot { it == ':' || it == '0' }.let { it == "" || it == "1" })
        return host.takeUnless { nowhere }
    }

    /**
     * [lines] with those on an address not in [asked] first, each such address
     * once, and added to it: one dead or blocked address often carries many lines.
     */
    fun newAddressesFirst(lines: List<LocationEntry>, asked: MutableSet<String>): List<LocationEntry> {
        val (fresh, seen) = byNewAddress(lines, asked)
        return fresh + seen
    }

    /** [newAddressesFirst] in its two parts. */
    fun byNewAddress(lines: List<LocationEntry>, asked: MutableSet<String>): Pair<List<LocationEntry>, List<LocationEntry>> =
        lines.partition { asked.add(dialledHost(it).orEmpty()) }

    private fun joinable(room: LocationEntry): Boolean = OlcSession.refusal(room.location.normalized()) == null
}
