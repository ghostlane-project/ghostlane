package org.olcbox.app.vpn.olc

import kotlin.concurrent.Volatile

/**
 * Whether the build's external module carries an olcRTC provider. Implemented
 * by the platform that carries the module.
 */
fun interface ExternalModuleProbe {
    fun accepts(provider: String): Boolean
}

/**
 * The external module slot: a closed library a build may carry beside the
 * app's own engine, which runs olcRTC lines on providers the app itself does
 * not carry. The app knows it only through its slot: whether it accepts a
 * provider, and, for a line it accepts, a start with the link's fields passed
 * on unread.
 *
 * Only the iPhone build has the slot for now: its host installs a [probe] when
 * the tunnel extension carries a module (`SwiftExternalModuleProbe`), and the
 * extension runs the line (`ExtEngine`). With no probe installed, which is
 * every other platform and every build without a module, [accepts] answers
 * no, and a provider the app does not carry is refused as it always was
 * ([RustCarriers.unknownRefusal]).
 *
 * ai-generated: the whole file.
 */
object ExternalModule {
    @Volatile
    private var probe: ExternalModuleProbe? = null

    /** Installs the build's probe, or takes it away with null. */
    fun install(probe: ExternalModuleProbe?) {
        this.probe = probe
    }

    /** Whether a module is installed and carries [provider] (named as the app names it). */
    fun accepts(provider: String): Boolean {
        val current = probe ?: return false
        val name = provider.trim()
        return name.isNotEmpty() && current.accepts(name)
    }
}
