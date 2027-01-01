package org.olcbox.app.data.sets

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.olcbox.app.vpn.service.RustCore
import org.olcbox.app.vpn.service.RustGroupsBackend
import java.io.File

/** Where this phone keeps the sets of its lists' routing profiles, for the app and for the VPN service. */
object AndroidProviderSets {
    /** The folder the core reads geodata from, under filesDir. */
    const val CORE_DIR = "xray-geodata"

    private var keeper: ProviderSetsKeeper? = null

    /** The one keeper of the process: two of them would download the same files beside each other. */
    @Synchronized
    fun keeper(context: Context): ProviderSetsKeeper = keeper ?: ProviderSetsKeeper(store(context)).also { keeper = it }

    private var sets: ListSetsKeeper? = null

    /** What the rules of the lists that go by them name, in the same folder; one for the process. */
    @Synchronized
    fun listSets(context: Context): ListSetsKeeper = sets ?: ListSetsKeeper(
        store(context),
        converter = { request ->
            withContext(Dispatchers.IO) { (RustCore.backend as? RustGroupsBackend)?.convertSets(request) == true }
        }
    ).also { sets = it }

    /** The groups of the lists, in the same folder. */
    fun listGroups(context: Context): ListGroupsKeeper = ListGroupsKeeper(store(context))

    private fun store(context: Context) = FileProviderSetsStore(
        // Downloaded again where it is missing, so it is kept out of backups.
        dir = File(context.noBackupFilesDir, "provider-sets"),
        coreDir = File(context.filesDir, CORE_DIR)
    )
}
