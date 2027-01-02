package org.olcbox.app.data.model

import kotlinx.serialization.Serializable
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.net.TransportKind

/**
 * Where the person sends their services, each by a country of its own, whatever list the servers
 * are of. No server's name is in it: a country's servers are found at each start, so a list that
 * was refreshed, or one more list, leaves everything here as it is.
 *
 * What is kept is plain words ([Routed.key], [ServiceWay.key]): one that this build does not know
 * is left out by [known], and the settings around it still read.
 */
@Serializable
data class ServiceRoutes(
    /** Sessions go by these, whatever server is picked. */
    val on: Boolean = false,
    /** In the order the screen has them. It decides nothing: of two that fit, the narrower wins. */
    val routes: List<ServiceRoute> = emptyList(),
    /** Where what no route takes goes, as [ServiceWay.key]. */
    val rest: String = ServiceWay.Picked.key
) {
    /** The routes this build can follow. */
    val known: List<Pair<Routed, ServiceWay>>
        get() = routes.mapNotNull { route ->
            val what = Routed.of(route.what) ?: return@mapNotNull null
            val way = ServiceWay.of(route.way) ?: return@mapNotNull null
            what to way
        }

    val restWay: ServiceWay get() = ServiceWay.of(rest) ?: ServiceWay.Picked

    fun wayOf(what: Routed): ServiceWay? = routes.firstOrNull { it.what == what.key }?.let { ServiceWay.of(it.way) }

    /** With [what] going by [way], in the place it has; with none, without it. */
    fun with(what: Routed, way: ServiceWay?): ServiceRoutes {
        val at = routes.indexOfFirst { it.what == what.key }
        val changed = when {
            way == null -> routes.filterNot { it.what == what.key }
            at >= 0 -> routes.toMutableList().also { it[at] = ServiceRoute(what.key, way.key) }
            routes.size >= MOST -> routes
            else -> routes + ServiceRoute(what.key, way.key)
        }
        return copy(routes = changed)
    }

    fun withRest(way: ServiceWay): ServiceRoutes = copy(rest = way.key)

    /** One way to a thing, the last one written, and no more than [MOST] of them. */
    fun normalized(): ServiceRoutes = copy(
        routes = routes.filter { it.what.isNotBlank() && it.way.isNotBlank() }
            .associateBy { it.what }.values.toList().takeLast(MOST)
    )

    companion object {
        /** Each is a rule of the core or two, and a row of the screen. */
        const val MOST = 300
    }
}

/**
 * What the screen of the services shows and changes: the routes, and with them the mode of the settings,
 * which says the same of one country's own sites. Past the tunnel those are the mode, here as in the
 * settings; anywhere else they are a route.
 */
data class ServicesChoice(val routes: ServiceRoutes, val mode: RoutingMode) {
    /** Everything that has a way of its own, in the screen's order. */
    val shown: List<Pair<Routed, ServiceWay>>
        get() {
            val known = routes.known
            val region = mode.region?.let(Routed::Region)?.takeIf { region -> known.none { it.first == region } }
            return known + listOfNotNull(region?.let { it to ServiceWay.Direct })
        }

    fun wayOf(what: Routed): ServiceWay? = shown.firstOrNull { it.first == what }?.second

    /** With [what] going by [way]; with none, by no way of its own. */
    fun with(what: Routed, way: ServiceWay?): ServicesChoice {
        val own = (what as? Routed.Region)?.let { region -> RoutingMode.entries.first { it.region == region.code } }
            ?: return copy(routes = routes.with(what, way))
        // The settings hold one mode: beside another one the sites of this country are a route.
        if (way == ServiceWay.Direct && (mode == own || mode == RoutingMode.Global)) {
            return ServicesChoice(routes.with(what, null), own)
        }
        return ServicesChoice(routes.with(what, way), if (mode == own) RoutingMode.Global else mode)
    }

    fun withRest(way: ServiceWay): ServicesChoice = copy(routes = routes.withRest(way))

    fun turned(on: Boolean): ServicesChoice = copy(routes = routes.copy(on = on))
}

@Serializable
data class ServiceRoute(
    /** [Routed.key]. */
    val what: String,
    /** [ServiceWay.key]. */
    val way: String
)

/** What a route is of. */
sealed interface Routed {
    val key: String

    /** A service of the app's own list (`Services`), by its id. */
    data class Service(val id: String) : Routed {
        override val key: String get() = "service:$id"
    }

    /** The sites of a country the app has lists of (`RoutingMode.region`), by its two letters. */
    data class Region(val code: String) : Routed {
        override val key: String get() = "region:$code"
    }

    /** A site with every name under it, or an address range, in [RoutingRule]'s spelling. */
    data class Site(val site: String) : Routed {
        override val key: String get() = "site:$site"
    }

    companion object {
        fun of(key: String): Routed? {
            val value = key.substringAfter(':', "")
            return when (key.substringBefore(':')) {
                "service" -> value.takeIf(String::isNotEmpty)?.let(::Service)
                "region" -> value.takeIf { code -> RoutingMode.entries.any { it.region == code } }?.let(::Region)
                "site" -> RoutingRule.parse(value)?.let { Site(it.text) }
                else -> null
            }
        }
    }
}

/** How a country is reached: at once, or by a server of another one on the way. */
sealed interface Road {
    val key: String

    /** The device connects to the country's own server. */
    data object Straight : Road {
        override val key: String get() = "straight"
    }

    /** To a server in the country [code] first, and from it on. */
    data class Via(val code: String) : Road {
        override val key: String get() = code
    }

    companion object {
        fun of(key: String): Road? = when {
            key == Straight.key -> Straight
            isCountryCode(key) -> Via(key)
            else -> null
        }
    }
}

private fun isCountryCode(text: String): Boolean = text.length == 2 && text.all { it in 'A'..'Z' }

/** Where a service goes. */
sealed interface ServiceWay {
    val key: String

    /**
     * Through a country, by its two letters. With a [kind] of line or a [road], by those for as long as
     * one of them answers there, else by any other of the same country: never by another country.
     */
    data class Country(val code: String, val kind: TransportKind? = null, val road: Road? = null) : ServiceWay {
        // A build that knows no roads reads what stands before them, and an empty kind as none.
        override val key: String get() = listOfNotNull("country", code, kind?.name ?: road?.let { "" }, road?.key).joinToString(":")
    }

    /** Through whichever server answers fastest, of any country. */
    data object Fastest : ServiceWay {
        override val key: String get() = "fastest"
    }

    data object Direct : ServiceWay {
        override val key: String get() = "direct"
    }

    data object Block : ServiceWay {
        override val key: String get() = "block"
    }

    /** Through the server picked on the first screen. Only what no route takes goes so. */
    data object Picked : ServiceWay {
        override val key: String get() = "picked"
    }

    companion object {
        fun of(key: String): ServiceWay? {
            val parts = key.split(':')
            return when (parts.first()) {
                "country" -> {
                    val code = parts.getOrNull(1)?.takeIf(::isCountryCode) ?: return null
                    // A kind or a road this build does not know: the country stands, the rest is its own choice again.
                    Country(
                        code,
                        parts.getOrNull(2)?.let { name -> TransportKind.entries.firstOrNull { it.name == name } },
                        parts.getOrNull(3)?.let(Road::of)
                    )
                }
                Fastest.key -> Fastest
                Direct.key -> Direct
                Block.key -> Block
                Picked.key -> Picked
                else -> null
            }
        }
    }
}
