package org.olcbox.app.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowDecoration
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import org.olcbox.app.ui.theme.AppLook
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.lookColorScheme
import org.olcbox.app.ui.theme.lookIsDark
import java.awt.event.HierarchyEvent
import javax.swing.JFrame

/**
 * The desktop window's own chrome, made to read as part of the app.
 *
 * The window around the app does not take the app's look by itself: the JDK pins
 * every macOS AWT application to the light Aqua appearance unless told otherwise
 * (its Swing look and feel cannot draw dark mode, JDK-8231438), and Windows
 * draws a light caption unless a window opts in to a dark one. Both are told the
 * look as the window is made ([prepare]) and again when it changes
 * ([FollowLook]).
 *
 * - macOS: the content runs up under a transparent title bar with its title
 *   hidden, so the traffic lights sit on the app's background. The bar is still
 *   AppKit's: pressing on it drags the window and a double click does what the
 *   system setting says, which is why the screens keep their content below
 *   [titleBarInset] (the kit's `LocalWindowTitleBarInset`). All three client
 *   properties ship in the JDK we bundle (21): full content and the transparent
 *   bar since 12 (JDK-8211301), the hidden title since 17 (JDK-8265005).
 * - Windows: DWM is asked for a dark caption or a light one, and on Windows 11
 *   for a caption in the app's own background colour — no custom-drawn title bar, so snapping,
 *   the system menu and the caption buttons stay the system's.
 * - Linux: the window manager would draw the frame, in the desktop's colours
 *   and with no way to ask for others, so the window asks for none and the app
 *   draws its own ([LinuxWindowFrame]). `OLCBOX_LINUX_FRAME=system` gives the
 *   window manager's back.
 *
 * On Windows and Linux the window is given the app's icon as well
 * ([DesktopWindowIcon]).
 */
object DesktopWindowChrome {

    /**
     * The title bar AppKit draws over a full-content window: 28 pt on every
     * macOS since 11. A Compose dp is an AppKit point on the Mac.
     */
    val MacTitleBarHeight: Dp = 28.dp

    private const val FULL_WINDOW_CONTENT = "apple.awt.fullWindowContent"
    private const val TRANSPARENT_TITLE_BAR = "apple.awt.transparentTitleBar"
    private const val WINDOW_TITLE_VISIBLE = "apple.awt.windowTitleVisible"

    /**
     * Process-wide switches the JDK reads once, so this has to run before
     * anything touches AWT — first thing in `main`, ahead of `application {}`.
     *
     * A value already given on the command line (`-D…`) wins, which is also the
     * way to compare against the JDK's defaults on a real Mac.
     */
    fun installProcessProperties() {
        for ((key, value) in processProperties(DesktopPaths.os, AppLook.choice)) {
            if (System.getProperty(key) == null) System.setProperty(key, value)
        }
    }

    internal fun processProperties(os: DesktopOs, look: Look): Map<String, String> = when (os) {
        DesktopOs.MacOS -> mapOf(
            // The tray icon becomes a template image: AppKit keeps its alpha
            // and tints it like every other menu bar icon — white on a dark
            // bar, black on a light one. Read once, when the first tray icon's
            // peer class loads (JDK-8252015, JDK 17+).
            "apple.awt.enableTemplateImages" to "true",
            // The window's menu goes to the menu bar at the top of the screen,
            // not into the window.
            "apple.laf.useScreenMenuBar" to "true",
            // The app's look instead of the forced light Aqua (JDK-8231438,
            // JDK 14+), so that the traffic lights and the file dialogs are of
            // it from the first frame; "system" leaves them to the Mac's. Safe
            // here because nothing on screen is a Swing component: the window
            // is Compose, the dialogs are native and so is the menu bar above
            // the screen. Read when AWT launches NSApplication, so a later
            // change goes through the bridge ([MacAppKit.setLook]).
            "apple.awt.application.appearance" to when (look) {
                Look.Dark -> "NSAppearanceNameDarkAqua"
                Look.Light -> "NSAppearanceNameAqua"
                Look.System -> "system"
            }
        )
        DesktopOs.Windows, DesktopOs.Linux, DesktopOs.Other -> emptyMap()
    }

    /**
     * Called with the window before it has a native peer (Compose's
     * `SwingWindow(init = …)`): AWT builds the NSWindow's style from these
     * client properties when it creates it.
     */
    fun prepare(window: JFrame) = prepare(window, DesktopPaths.os)

    internal fun prepare(window: JFrame, os: DesktopOs) {
        val dark = AppLook.choice.isDark(systemDark = AppLook.choice == Look.System && desktopSystemIsDark())
        // What shows before Compose draws its first frame and at the edge that
        // a live resize uncovers, on every platform: the app's ground, not the
        // look and feel's light grey.
        window.background = ground(dark)
        when (os) {
            DesktopOs.MacOS -> window.rootPane.apply {
                putClientProperty(FULL_WINDOW_CONTENT, true)
                putClientProperty(TRANSPARENT_TITLE_BAR, true)
                putClientProperty(WINDOW_TITLE_VISIBLE, false)
            }
            DesktopOs.Windows -> {
                WindowsCaption.dress(window, dark)
                WindowsCaption.applyOnceDisplayable(window)
            }
            DesktopOs.Linux -> if (OwnWindowFrame.isUsed(os, System.getenv(OwnWindowFrame.SWITCH))) {
                LinuxWindowFrame.install(window)
                LinuxWindowFrame.of(window)?.dress(dark)
            }
            DesktopOs.Other -> Unit
        }
        if (DesktopWindowIcon.isOurs(os)) DesktopWindowIcon.applyOnceDisplayable(window)
    }

    /**
     * Keeps what is around the content in the app's look, while the app is open:
     * the choice and, when it is to follow the system, the system.
     */
    @Composable
    fun FollowLook(window: JFrame) {
        val dark = lookIsDark()
        val choice = AppLook.choice
        LaunchedEffect(window, dark, choice) {
            window.background = ground(dark)
            when (DesktopPaths.os) {
                // The whole app's and not this window's: the file dialogs are of
                // it too. The choice and not [dark]: to follow the system, the
                // Mac is told nothing at all.
                DesktopOs.MacOS -> MacAppKit.setLook(choice)
                DesktopOs.Windows -> WindowsCaption.dress(window, dark)
                DesktopOs.Linux -> LinuxWindowFrame.of(window)?.dress(dark)
                DesktopOs.Other -> Unit
            }
        }
    }

    private fun ground(dark: Boolean) = java.awt.Color(lookColorScheme(dark).background.toArgb(), true)

    /** Who draws the frame around the window: what `SwingWindow(decoration = …)` is told. */
    @OptIn(ExperimentalComposeUiApi::class)
    fun decoration(): WindowDecoration = decoration(DesktopPaths.os, System.getenv(OwnWindowFrame.SWITCH))

    /**
     * No width for Compose's own resizer: it lies in the content, under every
     * sheet that is open, and the title bar is not part of the content.
     */
    @OptIn(ExperimentalComposeUiApi::class)
    internal fun decoration(os: DesktopOs, setting: String?): WindowDecoration =
        if (OwnWindowFrame.isUsed(os, setting)) WindowDecoration.Undecorated(resizerThickness = 0.dp)
        else WindowDecoration.SystemDefault

    /**
     * Gives the buttons of the title bar the app draws their names, which a
     * screen reader says. It is composed with the window's content because the
     * strings are read there; where the system draws the bar it does nothing.
     */
    @Composable
    fun NameTitleBarButtons(window: JFrame) {
        val frame = remember(window) { LinuxWindowFrame.of(window) } ?: return
        val names = mapOf(
            TitleBarButton.Minimize to DesktopText.Minimize.text(),
            TitleBarButton.Maximize to DesktopText.Maximize.text(),
            TitleBarButton.Restore to DesktopText.Restore.text(),
            TitleBarButton.Close to DesktopText.Close.text()
        )
        SideEffect { frame.name(names) }
    }

    /**
     * How far the app keeps its content below the top edge of the window. Only a
     * Mac's bar lies over the content; the others, the app's own on Linux among
     * them, stand above it.
     *
     * Zero in full screen: macOS hides the title bar there and slides it back
     * over the content only while the pointer is at the top of the screen, the
     * way it does for every app.
     */
    fun titleBarInset(fullscreen: Boolean): Dp = titleBarInset(DesktopPaths.os, fullscreen)

    internal fun titleBarInset(os: DesktopOs, fullscreen: Boolean): Dp =
        if (os == DesktopOs.MacOS && !fullscreen) MacTitleBarHeight else 0.dp
}

/**
 * The Windows caption, through DWM — the one part of the frame an application
 * may recolour without drawing the whole title bar itself.
 */
internal object WindowsCaption {

    // dwmapi.h. 20 is the documented dark-mode attribute since Windows 10 20H1;
    // 1809 to 1909 answer to 19 for the same thing.
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE = 20
    private const val DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1 = 19

    // Windows 11 (build 22000) and later; Windows 10 rejects them, harmlessly.
    private const val DWMWA_CAPTION_COLOR = 35
    private const val DWMWA_TEXT_COLOR = 36

    private const val S_OK = 0

    /** The window's own note of its look, for a peer that is made after it was said. */
    private const val DARK = "ghostlane.dark-caption"

    @Suppress("FunctionName")
    private interface Dwmapi : StdCallLibrary {
        fun DwmSetWindowAttribute(hwnd: Pointer, attribute: Int, value: IntByReference, size: Int): Int
    }

    private val dwmapi: Dwmapi? by lazy {
        runCatching { Native.load("dwmapi", Dwmapi::class.java) }.getOrNull()
    }

    private const val WM_NCACTIVATE = 0x0086

    @Suppress("FunctionName")
    private interface User32 : StdCallLibrary {
        fun PostMessageW(hwnd: Pointer, message: Int, wParam: Pointer?, lParam: Pointer?): Boolean
    }

    private val user32: User32? by lazy {
        runCatching { Native.load("user32", User32::class.java) }.getOrNull()
    }

    /** The caption in the look: now if the window has a peer, and at [applyOnceDisplayable] otherwise. */
    fun dress(window: JFrame, dark: Boolean) {
        window.rootPane.putClientProperty(DARK, dark)
        if (window.isDisplayable) apply(window)
    }

    /**
     * Applies the colours the moment the window has an HWND and before it is
     * first shown — `addNotify` reports that synchronously — so the caption
     * never paints light first. Again after any later re-creation of the peer.
     */
    fun applyOnceDisplayable(window: JFrame) {
        window.addHierarchyListener { event ->
            val displayabilityChanged =
                (event.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong()) != 0L
            if (displayabilityChanged && window.isDisplayable) apply(window)
        }
    }

    private fun apply(window: JFrame) {
        // Cosmetic through and through: a DWM that is missing or says no leaves
        // the stock caption, never a window that fails to open.
        runCatching {
            val dwm = dwmapi ?: return
            val hwnd = Native.getWindowPointer(window)
            if (hwnd == null || Pointer.nativeValue(hwnd) == 0L) return
            val coloured = paint(window.rootPane.getClientProperty(DARK) != false) { attribute, value ->
                dwm.set(hwnd, attribute, value)
            }
            if (!coloured && window.isShowing) {
                for (active in redraw(window.isActive)) {
                    // Posted: the window's own thread draws it, and this one does not wait.
                    user32?.PostMessageW(hwnd, WM_NCACTIVATE, if (active) Pointer.createConstant(1) else null, null)
                }
            }
        }
    }

    /**
     * Windows 10 takes a new dark mode and goes on showing the old caption until
     * the window is left or entered. So it is told of both, one after the other,
     * the true one last. Windows 11 draws a new colour at once.
     */
    internal fun redraw(active: Boolean): List<Boolean> = listOf(!active, active)

    /**
     * What DWM is told of a caption in the look; [set] answers with DWM's result.
     * False where it takes no colour for one, which is Windows 10.
     */
    internal fun paint(dark: Boolean, set: (attribute: Int, value: Int) -> Int): Boolean {
        val immersive = if (dark) 1 else 0
        if (set(DWMWA_USE_IMMERSIVE_DARK_MODE, immersive) != S_OK) {
            set(DWMWA_USE_IMMERSIVE_DARK_MODE_BEFORE_20H1, immersive)
        }
        val scheme = lookColorScheme(dark)
        val coloured = set(DWMWA_CAPTION_COLOR, colorRef(scheme.background)) == S_OK
        set(DWMWA_TEXT_COLOR, colorRef(scheme.onBackground))
        return coloured
    }

    private fun Dwmapi.set(hwnd: Pointer, attribute: Int, value: Int): Int =
        DwmSetWindowAttribute(hwnd, attribute, IntByReference(value), Int.SIZE_BYTES)

    /** A Win32 COLORREF: 0x00BBGGRR, red in the low byte. */
    fun colorRef(color: Color): Int {
        val argb = color.toArgb()
        val red = (argb shr 16) and 0xFF
        val green = (argb shr 8) and 0xFF
        val blue = argb and 0xFF
        return (blue shl 16) or (green shl 8) or red
    }
}
