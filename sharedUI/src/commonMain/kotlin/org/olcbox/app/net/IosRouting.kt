package org.olcbox.app.net

import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.tunnelRouting

/** The settings screen and both packet tunnel engines share the same set of modes. */
internal class IosRouting(
    bundle: LocationBundleV4,
    entry: LocationEntry,
    ready: (ProviderSets?) -> ReadySets? = { null }
) {
    val settings = supported(bundle.tunnelRouting(entry, modes, ready))
    val rules = settings.toRules(RuleSets.IOS_RELATIVE_DIR, DirectDns.Placeholder)

    suspend fun geodata(): XrayGeodata.Lists? = settings.mode.region?.let { XrayGeodata.lists(it) }

    companion object {
        // The extension receives regional lists inline. BlockedOnly needs a separate refilter.dat.
        val modes = listOf(RoutingMode.Global, RoutingMode.BypassRussia, RoutingMode.BypassIran, RoutingMode.BypassChina)

        fun supported(settings: RoutingSettings): RoutingSettings =
            if (settings.mode in modes) settings else settings.copy(mode = RoutingMode.Global)
    }
}
