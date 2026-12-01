package org.olcbox.app.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import org.olcbox.app.vpn.desktop.MacNativeBridge

/**
 * The Dock's activation policy, through the app's own Swift bridge
 * (`desktopApp/nativebridge/OlcboxTunnelDaemon.swift`, `olcbox_dock_*`).
 *
 * `-[NSApplication setActivationPolicy:]` has to run on AppKit's main thread.
 * The hop to it is made inside Swift, and nothing there calls back into the JVM:
 * a JNA callback arrives on whatever thread the JVM lends, and the bridge's
 * rule is to poll instead. A request returns at once, and [setPolicy] then
 * reads the system's own record of the process until it says the new policy, or
 * gives up.
 *
 * Never from a thread that must not block for up to a few seconds.
 */
internal object MacAppKit : ActivationBackend {
    private const val POLL_MS = 50L
    private const val DEADLINE_MS = 3000L

    private interface Dock : Library {
        fun olcbox_dock_request(policy: Int, bringForward: Int): Int
        fun olcbox_dock_policy(): Int
        fun olcbox_dock_app_policy(): Int
    }

    /**
     * Null off macOS, without the bridge, and with a bridge made before these
     * functions: the symbols are looked up here so a stale library makes the
     * row absent instead of failing at the first press.
     */
    private val dock: Dock? by lazy {
        if (DesktopPaths.os != DesktopOs.MacOS) return@lazy null
        runCatching {
            val path = MacNativeBridge.path ?: return@runCatching null
            val library = NativeLibrary.getInstance(path)
            library.getFunction("olcbox_dock_request")
            library.getFunction("olcbox_dock_policy")
            library.getFunction("olcbox_dock_app_policy")
            Native.load(path, Dock::class.java)
        }.getOrNull()
    }

    val available: Boolean get() = dock != null

    /** True only when the system reads the new policy for this process. */
    override fun setPolicy(policy: DockPolicy): Boolean {
        val bridge = dock ?: return false
        if (bridge.olcbox_dock_request(policy.code.toInt(), 0) != 0) return false
        return waitFor(policy)
    }

    /**
     * Only ever after a return to the regular policy, which it asks for again
     * with the activation: the policy is already there, so only the activation
     * is new.
     */
    override fun activate() {
        dock?.olcbox_dock_request(DockPolicy.Regular.code.toInt(), 1)
    }

    private fun waitFor(policy: DockPolicy): Boolean {
        val deadline = System.nanoTime() + DEADLINE_MS * 1_000_000
        while (true) {
            if (systemPolicy() == policy) return true
            if (System.nanoTime() >= deadline) return false
            Thread.sleep(POLL_MS)
        }
    }

    /** The application object's own answer after the last request, null before one. */
    fun applicationPolicy(): DockPolicy? = dock?.let { DockPolicy.fromCode(it.olcbox_dock_app_policy().toLong()) }

    /** What the system's record of this process (NSRunningApplication) says. */
    fun systemPolicy(): DockPolicy? = dock?.let { DockPolicy.fromCode(it.olcbox_dock_policy().toLong()) }
}
