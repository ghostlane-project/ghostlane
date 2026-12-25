package org.olcbox.app.vpn.olc

import org.olcbox.app.vpn.OlcrtcFailure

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
 * The iPhone, the Android and the desktop builds have the slot. On the iPhone the host
 * installs a probe when the app carries a module (`SwiftExternalModuleProbe`),
 * and the tunnel extension runs the line (`ExtEngine`). On Android the
 * process installs one when the package carries the module's library, and the
 * service runs the line (`ExternalEngineSession`). On the desktop the build may
 * carry the module's program beside the room program; the manager installs a
 * probe at its start when it does (`HostExternal`), and runs the line as it runs
 * a room. With no probe installed, which is every build without a module,
 * [accepts] answers no,
 * and a provider the app does not carry is refused as it always was
 * ([RustCarriers.unknownRefusal]).
 *
 * ai-generated: the whole file.
 */
object ExternalModule {
    /**
     * What a line of the module is refused with where only a system proxy or a
     * proxy port could carry it: the port always asks for a login, which a
     * browser's SOCKS setting cannot give. One sentence for every platform.
     */
    const val PROXY_REFUSAL = OlcrtcFailure.VPN_MODE_ONLY

    /** Logged once per start when the user's routing rules are set aside for a line of the module, which carries no core. */
    const val RULES_NOT_APPLIED = "Routing rules do not apply to this line"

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
