package org.olcbox.app.net.services

import org.olcbox.app.net.RoutingRule

/** Where the people live a service is made for, and which part of the list it stands in. */
enum class ServicePart { World, Russia, Iran, China }

/**
 * A service people know by its name, and the sites it is made of: [SERVICE_TABLE], which
 * `scripts/services` makes. What is left out of a service, and why, is said there.
 */
class Service internal constructor(
    /** Kept in the person's settings: it never changes, and never comes to mean something else. */
    val id: String,
    val part: ServicePart,
    name: String,
    /**
     * The address people know it by, `youtube.com`; null where it is many services. Of [sites] it is the one
     * to show or to offer: among the others are names that only look like it, kept by its owner or by others.
     */
    val site: String?,
    ru: String? = null,
    fa: String? = null,
    zh: String? = null,
    /** What else it is called, a comma between two. */
    said: String = "",
    /** Its name is an everyday word, and means it only where nothing else is said. */
    alone: Boolean = false,
    /** The services with a name over one of its own. */
    private val under: String = "",
    ranges: String = "",
    private val table: String
) {
    /** By language: "en" always, and each of the others where its people write the name in another way. */
    val names: Map<String, String> = buildMap {
        put("en", name)
        ru?.let { put("ru", it) }
        fa?.let { put("fa", it) }
        zh?.let { put("zh", it) }
    }

    /** What it is called in [language], a tag such as `ru` or `zh-Hans`. */
    fun name(language: String): String = names[language.baseLanguage()] ?: names.getValue("en")

    /**
     * Its sites in the words of the core's rules, which are those of a list's rules here
     * (`GroupRule.names`): `domain:` a name with everything under it, `full:` a name alone, `regexp:` a
     * pattern. Made at each call.
     */
    val sites: List<String>
        get() = table.listed().map { word ->
            when (word.first()) {
                '=' -> FULL + word.drop(1)
                '~' -> PATTERN + word.drop(1)
                else -> UNDER + word
            }
        }

    /** The address ranges that are its own; empty for all but Telegram, whose programs dial addresses. */
    val ranges: List<String> = ranges.listed()

    /**
     * How many services stand over this one, one over the other: some names of YouTube's are under
     * Google's, so YouTube is a step deeper. Where several have a rule, the deeper one's stands first:
     * behind the wider it would never be asked.
     */
    val depth: Int by lazy { under.listed().maxOfOrNull { Services.of(it)!!.depth + 1 } ?: 0 }

    /** The name that means it only as a whole text, or null. */
    internal val aloneName: String? = name.takeIf { alone }

    /** The names that mean it wherever a text says them. */
    internal val saidNames: List<String> =
        (names.values - setOfNotNull(aloneName)) + said.split(',').map { it.trim() }.filter { it.isNotEmpty() }

    override fun toString(): String = "Service($id)"

    internal companion object {
        const val UNDER = "domain:"
        const val FULL = "full:"
        const val PATTERN = "regexp:"
    }
}

/** The services of the app's own list. */
object Services {
    /** By part, and in each the most wanted first. */
    val all: List<Service> get() = SERVICE_TABLE

    private val byId: Map<String, Service> by lazy { all.associateBy { it.id } }
    private val sites: Sites by lazy { Sites(all) }
    private val names by lazy { NameFinder(all.flatMap { service -> service.saidNames.map { it to service } }) }
    private val aloneNames by lazy { NameFinder(all.mapNotNull { service -> service.aloneName?.let { it to service } }) }

    /** The service with this [Service.id]; null for one of another build's. */
    fun of(id: String): Service? = byId[id]

    /**
     * The service [site] is of, or null. The longest of the names that fit decides, and of two services
     * with one name the narrower: `youtubei.googleapis.com` is YouTube's, and the rest of it Google's.
     *
     * [site] is a name or an address, in any spelling [RoutingRule.parse] takes.
     */
    fun ofSite(site: String): Service? {
        if (site.isPlainName()) return sites.of(site)
        return when (val rule = RoutingRule.parse(site)) {
            is RoutingRule.Domain -> sites.of(rule.name)
            is RoutingRule.Cidr -> sites.of(rule)
            null -> null
        }
    }

    /** The service [text] calls by its name, in any language: the first of several, and null for none. */
    fun inName(text: String): Service? = aloneNames.whole(text) ?: names.allIn(text).firstOrNull()

    /** A name as the connections have it, which needs no reading. */
    private fun String.isPlainName(): Boolean =
        isNotEmpty() && last() in 'a'..'z' && all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }

    /** Whose each site is. */
    private class Sites(services: List<Service>) {
        private val under = HashMap<String, Service>()
        private val full = HashMap<String, Service>()
        private val patterns = ArrayList<Pair<Regex, Service>>()
        private val ranges = services.flatMap { service ->
            service.ranges.map { (RoutingRule.parse(it) as RoutingRule.Cidr) to service }
        }

        init {
            // The wider first: of two with one name the narrower keeps it.
            for (service in services.sortedBy { it.depth }) for (site in service.sites) {
                val name = site.substringAfter(':')
                when (site.substring(0, site.length - name.length)) {
                    Service.UNDER -> under[name] = service
                    Service.FULL -> full[name] = service
                    Service.PATTERN -> patterns += Regex(name) to service
                }
            }
        }

        fun of(name: String): Service? {
            patterns.firstOrNull { (pattern, _) -> pattern.matches(name) }?.let { return it.second }
            full[name]?.let { return it }
            var end = name
            while (end.isNotEmpty()) {
                under[end]?.let { return it }
                end = end.substringAfter('.', "")
            }
            return null
        }

        fun of(address: RoutingRule.Cidr): Service? = ranges.firstOrNull { (range, _) -> address.isWithin(range) }?.second
    }
}

/** `zh` of `zh-Hans-CN`. */
internal fun String.baseLanguage(): String = substringBefore('-').substringBefore('_').lowercase()

/** The words of a list with spaces or new lines between them. */
private fun String.listed(): List<String> = split(' ', '\n').filter { it.isNotEmpty() }
