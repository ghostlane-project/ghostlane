package org.olcbox.app.vpn.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Where the app's one Swift bridge (`libolcboxtunneld.dylib`, from
 * `desktopApp/nativebridge/OlcboxTunnelDaemon.swift`) is on disk, made once and
 * shared by everything that calls into it, so it is not copied out of the jar
 * twice.
 */
internal object MacNativeBridge {
    private const val LIBRARY_RESOURCE = "native/libolcboxtunneld.dylib"

    /**
     * A bridge built outside the app's jar, named before anything asks for
     * [path]. Only a test sets it (MacAppKitRealTest, for the check that builds
     * the bridge itself, since sharedUI's tests do not depend on the desktop
     * app's build). The app has no switch, by environment or otherwise, that
     * makes it load a library other than its own: its signature is what the
     * root tunnel daemon trusts.
     */
    @Volatile
    var builtElsewhere: String? = null

    /** Null where there is no such library: any platform but macOS, or a build made without it. */
    val path: String? by lazy {
        builtElsewhere ?: runCatching {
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
