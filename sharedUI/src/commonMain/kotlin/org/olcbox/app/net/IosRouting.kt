package org.olcbox.app.net

import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.tunnelRouting

/** The routing of a start on the iPhone, the same for both engines of the packet tunnel. */
internal class IosRouting(
    bundle: LocationBundleV4,
    entry: LocationEntry,
    ready: (ProviderSets?) -> ReadySets? = { null }
) {
    val settings = bundle.tunnelRouting(entry, ready = ready)
    val rules = settings.toRules(RuleSets.IOS_RELATIVE_DIR, DirectDns.Placeholder)

    suspend fun geodata(): XrayGeodata.Lists? = settings.mode.region?.let { XrayGeodata.lists(it) }
}
