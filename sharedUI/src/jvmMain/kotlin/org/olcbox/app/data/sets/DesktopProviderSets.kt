package org.olcbox.app.data.sets

import org.olcbox.app.desktop.DesktopPaths
import org.olcbox.app.vpn.desktop.engine.host.HostGeodata
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Where this computer keeps the sets of its lists' routing profiles. */
object DesktopProviderSets {
    fun keeper(): ProviderSetsKeeper = ProviderSetsKeeper(
        FileProviderSetsStore(
            dir = DesktopPaths.appDataDir().resolve("provider-sets").toFile(),
            coreDir = DesktopPaths.appDataDir().resolve(HostGeodata.DIRECTORY).toFile(),
            replace = { from, to ->
                Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
                true
            }
        )
    )
}
