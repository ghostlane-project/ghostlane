package org.olcbox.app.data.sets

import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.vpn.desktop.engine.host.HostGeodata
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Where this computer keeps the sets of its lists' routing profiles. */
object DesktopProviderSets {
    private val keeper by lazy {
        ProviderSetsKeeper(
            FileProviderSetsStore(
                dir = DesktopPaths.appDataDir().resolve("provider-sets").toFile(),
                coreDir = DesktopPaths.appDataDir().resolve(HostGeodata.DIRECTORY).toFile(),
                replace = ::replace
            )
        )
    }

    /** The one keeper of the process: two of them would download the same files beside each other. */
    fun keeper(): ProviderSetsKeeper = keeper

    /** Windows' own rename refuses to replace a file. */
    internal fun replace(from: File, to: File): Boolean {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return true
    }
}
