package org.olcbox.app.vpn.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Where the app's one Swift bridge (`libolcboxtunneld.dylib`, from
 * `desktopApp/nativebridge/OlcboxTunnelDaemon.swift`) is on disk, made once and
 * shared by everything that calls into it, so it is not copied out of the jar
 * twice.
 *
 * The environment variable names a dylib to use instead. It is for a check that
 * builds the bridge itself (scripts/desktop-checks/mac-dock.sh): the packaged
 * library is made by the desktop app's build, which sharedUI's tests do not
 * depend on. Unset, as in the app, it changes nothing.
 */
internal object MacNativeBridge {
    const val OVERRIDE_ENV = "OLCBOX_NATIVE_BRIDGE"
    private const val LIBRARY_RESOURCE = "native/libolcboxtunneld.dylib"

    /** Null where there is no such library: any platform but macOS, or a build made without it. */
    val path: String? by lazy {
        runCatching {
            System.getenv(OVERRIDE_ENV)?.takeIf { it.isNotBlank() }?.let { return@runCatching it }
            val stream = MacNativeBridge::class.java.classLoader
                ?.getResourceAsStream(LIBRARY_RESOURCE)
                ?: return@runCatching null
            val temp: Path = Files.createTempFile("olcboxtunneld-", ".dylib")
            temp.toFile().deleteOnExit()
            stream.use { Files.copy(it, temp, StandardCopyOption.REPLACE_EXISTING) }
            temp.toAbsolutePath().toString()
        }.getOrNull()
    }
}
