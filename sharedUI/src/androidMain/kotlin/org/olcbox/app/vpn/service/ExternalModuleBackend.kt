package org.olcbox.app.vpn.service

import org.olcbox.app.vpn.olc.ExternalModule

/**
 * The seam between the service and the external module's library
 * ([ExternalModule]; the slot is iosApp/Tests/ExtModule/glext.h).
 *
 * The service lives in this library, the code that loads the module in
 * :androidApp (`org.olcbox.app.rustcore.ExtModuleEngine`, compiled only with
 * the core, where JNA is), so the service sees only this interface. A build
 * whose package carries no `libglext.so` has no backend: [ExternalModuleHost.backend]
 * is null, no probe is installed, and a provider the app does not carry is
 * refused as it always was.
 *
 * ai-generated: the whole file.
 */
interface ExternalModuleBackend {
    /** The probe [ExternalModule.install] is given, or null when the library is absent or not version 1 of the slot. */
    fun probe(): org.olcbox.app.vpn.olc.ExternalModuleProbe?

    /**
     * Starts the line and returns once it is ready; throws with the module's sentence otherwise.
     * [protect] is offered every socket the module opens (true: use it), [onEnded] is told, off the
     * module's thread, the sentence of a line that was ready and ended. Stops a previous line first.
     */
    fun start(
        configJson: String,
        protect: (Int) -> Boolean,
        log: (level: Int, line: String) -> Unit,
        onEnded: (String) -> Unit
    )

    /** Stops and frees the line, if one runs. Never throws. */
    fun stop()
    fun isRunning(): Boolean
}

/** Finds the backend by name, as [RustCore] finds the core. */
object ExternalModuleHost {
    private const val ENGINE_CLASS = "org.olcbox.app.rustcore.ExtModuleEngine"

    /** The backend, or null in a build that does not carry the module's loader. */
    val backend: ExternalModuleBackend? by lazy {
        runCatching {
            Class.forName(ENGINE_CLASS).getField("INSTANCE").get(null) as ExternalModuleBackend
        }.getOrNull()
    }

    /**
     * Installs the probe when the package carries the module and it speaks this version of the
     * slot; otherwise leaves the slot empty. Safe to repeat. Never throws.
     */
    fun install() {
        val probe = runCatching { backend?.probe() }.getOrNull()
        ExternalModule.install(probe)
    }
}
