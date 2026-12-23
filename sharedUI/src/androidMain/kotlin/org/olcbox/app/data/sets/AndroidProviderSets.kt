package org.olcbox.app.data.sets

import android.content.Context
import java.io.File

/** Where this phone keeps the sets of its lists' routing profiles, for the app and for the VPN service. */
object AndroidProviderSets {
    /** The folder the core reads geodata from, under filesDir. */
    const val CORE_DIR = "xray-geodata"

    fun keeper(context: Context): ProviderSetsKeeper = ProviderSetsKeeper(
        FileProviderSetsStore(
            // Downloaded again where it is missing, so it is kept out of backups.
            dir = File(context.noBackupFilesDir, "provider-sets"),
            coreDir = File(context.filesDir, CORE_DIR)
        )
    )
}
