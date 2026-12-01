package org.olcbox.app.desktop

import java.nio.file.Files

/**
 * What the Dock and the Cmd-Tab switcher show of the app: macOS's activation
 * policy. The numbers are NSApplicationActivationPolicy's own and are what is
 * handed to AppKit.
 */
internal enum class DockPolicy(val code: Long) {
    /** In the Dock and the switcher, with a menu bar of its own. */
    Regular(0),

    /** Neither: the status item (our tray icon) is all that is left of the app. */
    Accessory(1);

    companion object {
        fun fromCode(code: Long): DockPolicy? = entries.firstOrNull { it.code == code }
    }
}

/**
 * The one rule for leaving the Dock, kept apart from AppKit so every case of it
 * can be tested on any machine.
 */
internal object DockPresence {

    /**
     * The policy the app should have, or null where it is not this code's to
     * touch (anywhere but macOS).
     *
     * The Dock is left only while the window is closed AND a tray icon can bring
     * it back. Without the tray an app out of the Dock and out of the switcher
     * has no way to be opened again short of a second launch; the window's close
     * button quits the app in that case (main.kt), and this rule agrees with it
     * by never hiding.
     */
    fun wanted(
        os: DesktopOs,
        hideWhenClosed: Boolean,
        windowOpen: Boolean,
        trayPresent: Boolean,
    ): DockPolicy? = when {
        os != DesktopOs.MacOS -> null
        hideWhenClosed && !windowOpen && trayPresent -> DockPolicy.Accessory
        else -> DockPolicy.Regular
    }
}

/** The two calls into AppKit the app needs; a fake stands in for it in tests. */
internal interface ActivationBackend {
    /** True only when AppKit took the policy. */
    fun setPolicy(policy: DockPolicy): Boolean

    /** Brings the app's windows to the front, as a click on its Dock icon would. */
    fun activate()
}

/**
 * Keeps the app's Dock presence at what [DockPresence.wanted] says, and calls
 * AppKit only when that differs from what it last set. The app starts in the
 * Dock, so with the setting off nothing is ever called: no policy change and,
 * above all, no activation that would take the focus from another app at launch.
 */
internal class DockController(
    private val os: DesktopOs,
    private val backend: ActivationBackend,
) {
    private var current = DockPolicy.Regular

    /**
     * True when the app is as wanted. False means a call to AppKit failed and
     * the caller should ask again: the one case that matters is a failed return
     * to the Dock with the window open.
     */
    @Synchronized
    fun update(hideWhenClosed: Boolean, windowOpen: Boolean, trayPresent: Boolean): Boolean {
        val wanted = DockPresence.wanted(os, hideWhenClosed, windowOpen, trayPresent) ?: return true
        if (wanted == current) return true
        if (!backend.setPolicy(wanted)) return false
        current = wanted
        // A window ordered in while the app was an accessory does not come to the
        // front by itself once the app is regular again.
        if (wanted == DockPolicy.Regular) backend.activate()
        return true
    }
}

/**
 * The person's choice, a file beside the other desktop preferences. Off unless
 * the file says on, and read only where the row is offered.
 */
internal object DockPreference {
    private val file by lazy { DesktopPaths.appDataDir().resolve("hide_dock_when_closed") }

    fun enabled(): Boolean = runCatching { Files.readString(file).trim() == "on" }.getOrDefault(false)

    fun set(on: Boolean) {
        runCatching {
            Files.createDirectories(file.parent)
            Files.writeString(file, if (on) "on" else "off")
        }
    }
}

/**
 * What the desktop app's `main` sees of all this: the row's offer, the stored
 * choice, and the one call that makes the Dock follow the window.
 */
object DesktopDock {
    private val controller by lazy { DockController(DesktopPaths.os, MacAppKit) }

    /** The settings row exists only where it can do something. */
    val offered: Boolean get() = DesktopPaths.os == DesktopOs.MacOS && MacAppKit.available

    fun hideWhenClosed(): Boolean = DockPreference.enabled()

    fun setHideWhenClosed(on: Boolean) = DockPreference.set(on)

    /**
     * Blocks until AppKit has answered (up to a few seconds), so it belongs off
     * the UI thread. False means the Dock is not as wanted yet and the call
     * should be repeated.
     */
    fun update(hideWhenClosed: Boolean, windowOpen: Boolean, trayPresent: Boolean): Boolean =
        controller.update(hideWhenClosed, windowOpen, trayPresent)
}
