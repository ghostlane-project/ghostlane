package org.olcbox.app.vpn.desktop

/** How the machine leaves now: the interface of its default route and the next hop. */
internal data class PhysicalRoute(val alias: String, val index: Int, val gateway: String)

/**
 * One IPv4 default route whose adapter is not the tunnel's. [metric] is the
 * route's and the adapter's together, as Windows adds them up. An adapter that
 * is not [connected] may keep its route in the table; Windows passes it over.
 * [system] marks the way the machine's own connections take now, which Windows
 * says of none while the tunnel is up.
 */
internal data class DefaultWay(
    val route: PhysicalRoute,
    val metric: Int,
    val connected: Boolean,
    val system: Boolean = false,
) {
    /** Whether a socket held to it gets out: what Windows itself takes does, whatever kind of adapter it is. */
    val usable: Boolean get() = connected || system
}

/**
 * Which of a Windows machine's default routes is its way out: the one Windows
 * itself takes.
 *
 * It is not always the one with the lowest metric. An adapter that is not
 * connected keeps its route, and a socket held to it is refused at once
 * (10065, unreachable host). A gateway that does not answer is left within
 * seconds, and nothing in the table says so. Of two with one metric Windows
 * takes one for some addresses and the other for the rest; the question is
 * always about the same address, so its answer stays.
 *
 * With the tunnel up Windows names the tunnel. The way in use then stays the
 * answer until another one has a lower metric; one that had it already when
 * Windows chose is no such other ([passedOver]), until it has been away.
 */
internal class WindowsWayOut {
    /** The usable adapters Windows did not take, though their metric was no higher. */
    private var passedOver: Set<String> = emptySet()

    /** The way out among [ways] for a line that leaves by [inUse], or for a new one; null when there is none. */
    @Synchronized
    fun choose(ways: List<DefaultWay>, inUse: String? = null): PhysicalRoute? {
        val usable = ways.filter { it.usable }
        val system = usable.firstOrNull { it.system }
        if (system != null) {
            passedOver = usable.filter { it != system && it.metric <= system.metric }.map { it.route.alias }.toSet()
            return system.route
        }
        passedOver = if (inUse == null) emptySet() else passedOver intersect usable.map { it.route.alias }.toSet()
        val current = usable.firstOrNull { it.route.alias == inUse }
        val best = usable.filterNot { it.route.alias in passedOver }.ifEmpty { usable }.minByOrNull { it.metric }
        return (if (current != null && best != null && current.metric <= best.metric) current else best)?.route
    }

    companion object {
        /** The lines `alias|index|gateway|metric|connection|system` of [output]; whatever else was printed is left out. */
        fun parse(output: String): List<DefaultWay> = output.lines().mapNotNull { line ->
            val parts = line.trim().split('|')
            if (parts.size != 6 || parts[0].isBlank()) return@mapNotNull null
            DefaultWay(
                route = PhysicalRoute(parts[0], parts[1].toIntOrNull() ?: return@mapNotNull null, parts[2]),
                metric = parts[3].toIntOrNull() ?: return@mapNotNull null,
                connected = parts[4] == "Connected",
                system = parts[5] == "True",
            )
        }

        /** The log's line: the way out [chosen], its gateway, and the other default routes there are. */
        fun said(ways: List<DefaultWay>, chosen: PhysicalRoute?): String {
            val leaves = chosen?.let { "Windows leaves by ${it.alias} (${it.gateway})" } ?: "Windows has no way out"
            val others = ways.filter { it.route != chosen }.joinToString {
                "${it.route.alias} (${it.route.gateway}${if (it.usable) "" else ", not connected"})"
            }
            return if (others.isEmpty()) leaves else "$leaves; passed over: $others"
        }
    }
}
