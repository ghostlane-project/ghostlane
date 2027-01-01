package org.olcbox.app.data.sets

import android.content.Context
import java.io.File

/** Where this phone keeps the sets of its lists' routing profiles, for the app and for the VPN service. */
object AndroidProviderSets {
    /** The folder the core reads geodata from, under filesDir. */
    const val CORE_DIR = "xray-geodata"

    private var keeper: ProviderSetsKeeper? = null

    /** The one keeper of the process: two of them would download the same files beside each other. */
    @Synchronized
    fun keeper(context: Context): ProviderSetsKeeper = keeper ?: ProviderSetsKeeper(store(context)).also { keeper = it }

    /** The groups of the lists, in the same folder. */
    fun listGroups(context: Context): ListGroupsKeeper = ListGroupsKeeper(store(context))

    private fun store(context: Context) = FileProviderSetsStore(
        // Downloaded again where it is missing, so it is kept out of backups.
        dir = File(context.noBackupFilesDir, "provider-sets"),
        coreDir = File(context.filesDir, CORE_DIR)
    )
}
