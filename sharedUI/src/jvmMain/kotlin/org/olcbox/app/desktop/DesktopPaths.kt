package org.olcbox.app.desktop

import org.olcbox.app.vpn.RoomGuests
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.Path

internal enum class DesktopOs {
    MacOS,
    Windows,
    Linux,
    Other
}

internal object DesktopPaths {
    val os: DesktopOs
        get() {
            val name = System.getProperty("os.name").lowercase()
            return when {
                name.contains("mac") || name.contains("darwin") -> DesktopOs.MacOS
                name.contains("windows") -> DesktopOs.Windows
                name.contains("linux") -> DesktopOs.Linux
                else -> DesktopOs.Other
            }
        }

    val arch: String
        get() = System.getProperty("os.arch").lowercase()

    /**
     * The `guest_store` of a room's session ([RoomGuests]), or null when the app
     * has no directory of its own. One file serves the tunnel's engine and the
     * check's: every one of them runs as the person, on the Mac through the
     * tunnel helper too (it sets the user before it runs the program), and on
     * Windows elevated, where the directory's inherited rights let the
     * unelevated app's engine replace what the elevated one wrote.
     */
    fun roomGuestFile(): String? = runCatching { appDataDir().resolve(RoomGuests.FILE_NAME).toString() }.getOrNull()

    fun appDataDir(): Path {
        // A portable development build keeps this in its launcher JVM options,
        // so Windows elevation preserves isolation from the installed app.
        System.getProperty("olcbox.appDataDir")?.takeIf { it.isNotBlank() }?.let {
            return Path(it).also { directory -> Files.createDirectories(directory) }
        }
        val home = Path(System.getProperty("user.home"))
        val dir = when (os) {
            DesktopOs.MacOS -> home.resolve("Library").resolve("Application Support").resolve("Olcbox")
            DesktopOs.Windows -> {
                val appData = System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
                (appData?.let { Path(it) } ?: home.resolve("AppData").resolve("Roaming")).resolve("Olcbox")
            }
            DesktopOs.Linux,
            DesktopOs.Other -> home.resolve(".olcbox")
        }
        Files.createDirectories(dir)
        return dir
    }
}
