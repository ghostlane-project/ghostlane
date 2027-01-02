package org.olcbox.app.net

/** A routing with what its rules read: the lists of the region it names, and the folder the core reads files from. */
class ReadyRouting(
    val routing: Routing,
    /** Under a bypass the region's lists, which are written into the configuration. */
    val lists: XrayGeodata.Lists?,
    /** Null where no rule names a file. */
    val geodataDir: String?,
    val blockedOnly: Boolean,
    /** As [HandedRouting.setsLeftOut]. */
    val setsLeftOut: Boolean
)

/**
 * This routing made ready for a start: the sets of the list in use handed over by [hand]
 * ([withSetsHanded]), the blocked-only mode's list by [refilter], each answering with the core's folder.
 */
suspend fun Routing.ready(hand: suspend (key: String) -> String?, refilter: suspend () -> String): ReadyRouting {
    val handed = withSetsHanded(hand)
    val policy = (handed.routing as? Routing.RuleBased)?.policy
    val blockedOnly = policy == Routing.Policy.BlockedOnly
    return ReadyRouting(
        routing = handed.routing,
        lists = (policy as? Routing.Policy.Bypass)?.let { XrayGeodata.lists(it.region) },
        geodataDir = if (blockedOnly) refilter() else handed.geodataDir,
        blockedOnly = blockedOnly,
        setsLeftOut = handed.setsLeftOut
    )
}
