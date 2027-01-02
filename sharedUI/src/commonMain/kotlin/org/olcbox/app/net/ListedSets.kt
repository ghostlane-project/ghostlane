package org.olcbox.app.net

import org.olcbox.app.data.model.RouteStep

/** What is kept of a profile's sets on this device: which of its lists have names, and which have addresses. */
data class ReadySets(
    /** What the file is kept under; see `ProviderSetsKeeper.handToCore`. */
    val key: String,
    val names: Set<RouteStep>,
    val addresses: Set<RouteStep>,
    /** Items of the profile in the file, and items there was no such set for, or no room. */
    val carried: Int = 0,
    val missing: Int = 0,
    /** Every set the profile sends through the tunnel is in the file. */
    val wholeTunnel: Boolean = true
)

/**
 * What a list's routing profile adds to a tunnel's rules beyond a mode and the
 * plain rules both sides may have: the sets it names, what it blocks, and
 * whether only what it names is tunnelled.
 *
 * The sets are one file the core reads from its geodata folder, [FILE], with an
 * entry for each step's names ([nameCode]) and addresses ([addressCode]). The
 * names say nothing of the sets, and the file is the same name for every list.
 */
data class ListedSets(
    /** The order the three steps are asked in. */
    val order: List<RouteStep> = RouteStep.DEFAULT_ORDER,
    /** Plain rules for what is blocked, in `RoutingRule.text`'s spelling. */
    val block: List<String> = emptyList(),
    /** The file, when it is on this device. */
    val ready: ReadySets? = null,
    /** Everything the rules do not name goes straight out. */
    val onlyListed: Boolean = false,
    /**
     * The plain rules that are the user's own, in `RoutingRule.text`'s
     * spelling. The settings a tunnel starts with hold the list's beside them;
     * the user's stand ahead of every step of the list, and the list's in the
     * step they belong to.
     */
    val ownRules: Set<String> = emptySet()
) {
    /** The key of the file the core must be handed, or null when no rule names it. */
    val fileKey: String? get() = ready?.takeIf { it.names.isNotEmpty() || it.addresses.isNotEmpty() }?.key

    /** No rule comes of it: it says only which of the plain rules are the user's, and in what order the list's stand. */
    val addsNothing: Boolean get() = block.isEmpty() && fileKey == null && !onlyListed

    companion object {
        /** The file's name in the core's geodata folder. */
        const val FILE = "listed.dat"

        fun nameCode(step: RouteStep): String = step.name.lowercase()

        fun addressCode(step: RouteStep): String = step.name.lowercase() + "-ip"
    }
}

/** A routing, and the folder the core reads its list's sets from when it names any. */
class HandedRouting(
    val routing: Routing,
    val geodataDir: String?,
    /** The sets are here and could not be handed over: what is said in the log of the start. */
    val setsLeftOut: Boolean = false
) {
    companion object {
        const val LEFT_OUT = "The list's sets could not be given to the core and are left out of this start"
    }
}

/**
 * This routing once [hand] put the file its sets are kept under into the
 * core's geodata folder and answered with the folder. Where it could not, the
 * sets are left out, and with them "only what the list names": a core refuses
 * a whole configuration over a file it does not find, and what was to be
 * tunnelled must not go straight out for want of one.
 */
suspend fun Routing.withSetsHanded(hand: suspend (key: String) -> String?): HandedRouting {
    val rules = this as? Routing.Rules
    val listed = rules?.listed
    val key = listed?.fileKey ?: return HandedRouting(this, null)
    hand(key)?.let { return HandedRouting(this, it) }
    val left = listed.copy(ready = null, onlyListed = false).takeIf {
        !it.addsNothing || (rules.custom.direct + rules.custom.tunnel).any { rule -> rule.text !in it.ownRules }
    }
    return HandedRouting(rules.copy(listed = left), null, setsLeftOut = true)
}
