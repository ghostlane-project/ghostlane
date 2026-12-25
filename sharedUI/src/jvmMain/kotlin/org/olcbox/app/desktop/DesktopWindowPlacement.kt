package org.olcbox.app.desktop

import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** A rectangle on the desktop, in the units AWT and Compose's dp share. */
data class DesktopBounds(val x: Int, val y: Int, val width: Int, val height: Int) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height
}

/**
 * Where the window opens: where it was left, if that is still on a screen, else
 * in the middle of the main one, and never taller or wider than the part of the
 * screen it may use. Windows and Linux take a size as given, so without this the
 * Connect button of a small laptop is under the taskbar.
 */
object DesktopWindowPlacement {
    const val DEFAULT_WIDTH = 430
    const val DEFAULT_HEIGHT = 780
    const val MINIMUM_WIDTH = 350
    const val MINIMUM_HEIGHT = 480

    /** Left free around a window that has to be shortened. */
    private const val MARGIN = 8

    /** The strip at the top that a window is dragged back by, and how much of it must be reachable. */
    private const val TITLE_HEIGHT = 32
    private const val REACHABLE_WIDTH = 100
    private const val REACHABLE_HEIGHT = 16

    fun opening(saved: DesktopBounds?, screens: List<DesktopBounds>, primary: DesktopBounds): DesktopBounds {
        val screen = saved?.let { window -> screens.filter { reaches(window, it) }.maxByOrNull { overlap(window, it) } }
        if (saved == null || screen == null) {
            val width = fit(saved?.width ?: DEFAULT_WIDTH, MINIMUM_WIDTH, primary.width)
            val height = fit(saved?.height ?: DEFAULT_HEIGHT, MINIMUM_HEIGHT, primary.height)
            return DesktopBounds(
                primary.x + (primary.width - width) / 2,
                primary.y + (primary.height - height) / 2,
                width,
                height
            )
        }
        val width = fit(saved.width, MINIMUM_WIDTH, screen.width)
        val height = fit(saved.height, MINIMUM_HEIGHT, screen.height)
        // A window that reached below the screen moves up by as much.
        val y = saved.y.coerceAtMost(screen.bottom - height).coerceAtLeast(screen.y)
        return DesktopBounds(saved.x, y, width, height)
    }

    /** The smallest the person may make the window on a screen [usable] big. */
    fun minimumSize(usable: DesktopBounds): java.awt.Dimension = java.awt.Dimension(
        minOf(MINIMUM_WIDTH, usable.width),
        minOf(MINIMUM_HEIGHT, usable.height)
    )

    private fun fit(wanted: Int, least: Int, usable: Int): Int =
        if (wanted <= usable) maxOf(wanted, minOf(least, usable)) else maxOf(usable - 2 * MARGIN, minOf(least, usable))

    private fun reaches(window: DesktopBounds, screen: DesktopBounds): Boolean {
        val across = minOf(window.right, screen.right) - maxOf(window.x, screen.x)
        val down = minOf(window.y + TITLE_HEIGHT, screen.bottom) - maxOf(window.y, screen.y)
        return across >= REACHABLE_WIDTH && down >= REACHABLE_HEIGHT
    }

    private fun overlap(window: DesktopBounds, screen: DesktopBounds): Long {
        val across = (minOf(window.right, screen.right) - maxOf(window.x, screen.x)).coerceAtLeast(0)
        val down = (minOf(window.bottom, screen.bottom) - maxOf(window.y, screen.y)).coerceAtLeast(0)
        return across.toLong() * down
    }

    /** The screens there are now, each without its taskbar or panels; the main one first. */
    fun screensNow(): List<DesktopBounds> {
        val environment = GraphicsEnvironment.getLocalGraphicsEnvironment()
        val main = environment.maximumWindowBounds.let { DesktopBounds(it.x, it.y, it.width, it.height) }
        val others = environment.screenDevices.filter { it != environment.defaultScreenDevice }.mapNotNull { device ->
            runCatching {
                val configuration = device.defaultConfiguration
                val bounds = configuration.bounds
                val insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration)
                DesktopBounds(
                    bounds.x + insets.left,
                    bounds.y + insets.top,
                    bounds.width - insets.left - insets.right,
                    bounds.height - insets.top - insets.bottom
                )
            }.getOrNull()
        }
        return listOf(main) + others
    }
}

/** The window's last size and place, a small file beside the other desktop preferences. */
class WindowBoundsStore(private val file: Path) {

    fun load(): DesktopBounds? = runCatching {
        val numbers = Files.readString(file).trim().split(' ').map { it.toInt() }
        val (x, y, width, height) = numbers
        DesktopBounds(x, y, width, height).takeIf { numbers.size == 4 && width > 0 && height > 0 }
    }.getOrNull()

    fun save(bounds: DesktopBounds) {
        runCatching {
            Files.createDirectories(file.parent)
            val temporary = file.resolveSibling("${file.fileName}.tmp")
            Files.writeString(temporary, "${bounds.x} ${bounds.y} ${bounds.width} ${bounds.height}")
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        fun forThisUser(): WindowBoundsStore = WindowBoundsStore(DesktopPaths.appDataDir().resolve("window_bounds"))
    }
}
