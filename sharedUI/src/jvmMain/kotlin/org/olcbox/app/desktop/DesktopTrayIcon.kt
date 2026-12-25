package org.olcbox.app.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.painter.Painter
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The icon the app keeps in the macOS menu bar or the Windows / Linux tray.
 *
 * - macOS: the lane mark in black on transparency, handed to AppKit as a
 *   template image (see `apple.awt.enableTemplateImages` in
 *   [DesktopWindowChrome.installProcessProperties]), so the system tints it
 *   exactly like its neighbours in every state the menu bar has: white on a
 *   dark bar, black on a light one, dimmed on an inactive display, on the
 *   highlight while its menu is open.
 * - Windows: the same mark in the colour the taskbar's own icons use, white on
 *   a dark taskbar and black on a light one, read from the setting Windows
 *   itself follows. White alone would vanish on Windows 11's default light
 *   taskbar. When that setting cannot be read, the coloured tile, which shows
 *   on both.
 * - Linux: a square dark tile with the mark drawn bold and a light rim. Not the
 *   mark alone: the AWT tray has no transparency there, it paints whatever the
 *   icon leaves clear in a light grey of its own, on a dark bar too.
 *
 * It also says whether the VPN is up, which is what a tray icon is looked at
 * for, and says it the way each of those places can:
 *
 * - Windows: the mark turns green ([DesktopTrayIcon.LIVE]).
 * - macOS: a template image has no colour to turn, AppKit paints it in the
 *   menu bar's own. It says it by shape: the front dot is a ring while the VPN
 *   is down and filled while it is up. Full strength in both: a faint icon in
 *   the menu bar reads as one that is switched off.
 * - Linux, and the coloured tile: a green rim.
 */
internal sealed interface TrayIconLook {
    /**
     * The lane mark alone, in one colour, its ink [inkFraction] of the canvas.
     * [template] is the menu bar's: every dot at full strength. [hollow] leaves
     * the front dot a ring.
     */
    data class Mark(
        val color: Color,
        val inkFraction: Float,
        val template: Boolean = false,
        val hollow: Boolean = false
    ) : TrayIconLook

    /** The square tile of a Linux tray, drawn in the top left [reach] of the canvas. */
    data class Tile(val live: Boolean, val reach: Float) : TrayIconLook

    /** The coloured launcher tile, in the frame that says the VPN is up when [live]. */
    data class AppIcon(val live: Boolean) : TrayIconLook
}

internal object DesktopTrayIcon {

    /**
     * Compose's `Tray` asks AppKit to auto-size the image, which scales the
     * whole canvas to the menu bar's height less a point (21 pt on a 22 pt
     * bar). At 0.8 the mark is about 17 x 14 pt inside it, about the size of
     * the system glyphs beside it, rather than a mark filling the bar edge to
     * edge.
     */
    const val MAC_INK_FRACTION = 0.80f

    /** A 16 px tray slot is filled nearly edge to edge, as the system icons are. */
    const val WINDOWS_INK_FRACTION = 0.94f

    /**
     * How much of its image GNOME shows. AWT draws every X11 tray icon at
     * 24 px whatever the slot, and GNOME's slot is 16: the rest is cut off at
     * the right and at the bottom.
     */
    const val GNOME_REACH = 16f / 24f

    /**
     * The colour of a VPN that is up: the lime of the dot that leads the lane
     * in the app's own icon.
     */
    val LIVE = Color(0xFFB5F23D)

    /**
     * The same on a light taskbar: a darker green of that hue. Lime on
     * near-white is a mark nobody finds.
     */
    val LIVE_ON_LIGHT = Color(0xFF4F7F00)

    /**
     * [connected] is a tunnel that is up, not one on its way up. [desktop] is
     * `XDG_CURRENT_DESKTOP`, read on Linux.
     */
    fun look(
        os: DesktopOs,
        windowsTaskbarIsLight: Boolean?,
        connected: Boolean,
        desktop: String? = null
    ): TrayIconLook = when (os) {
        // Black by convention: a template image is judged by its alpha alone.
        DesktopOs.MacOS -> TrayIconLook.Mark(Color.Black, MAC_INK_FRACTION, template = true, hollow = !connected)
        DesktopOs.Windows -> when (windowsTaskbarIsLight) {
            true -> TrayIconLook.Mark(if (connected) LIVE_ON_LIGHT else Color.Black, WINDOWS_INK_FRACTION)
            false -> TrayIconLook.Mark(if (connected) LIVE else Color.White, WINDOWS_INK_FRACTION)
            null -> TrayIconLook.AppIcon(live = connected)
        }
        DesktopOs.Linux, DesktopOs.Other -> TrayIconLook.Tile(
            live = connected,
            // "GNOME", "ubuntu:GNOME", "GNOME-Classic:GNOME".
            reach = if (desktop.orEmpty().split(':').any { it.equals("GNOME", ignoreCase = true) }) GNOME_REACH else 1f
        )
    }
}

/** Often enough that switching Windows between light and dark is followed within a breath. */
private const val WINDOWS_THEME_POLL_MS = 3_000L

/**
 * The tray icon for this platform and this moment; [appIcon] wherever the
 * coloured tile is still the right answer. [connected] is a tunnel that is up.
 */
@Composable
fun rememberDesktopTrayIcon(appIcon: Painter, connected: Boolean): Painter {
    val os = remember { DesktopPaths.os }
    var windowsTaskbarIsLight by remember {
        mutableStateOf(if (os == DesktopOs.Windows) WindowsTaskbar.isLight() else null)
    }
    if (os == DesktopOs.Windows) {
        // There is no event for this short of a window procedure of our own;
        // reading one registry value is cheaper than anything that would need.
        LaunchedEffect(Unit) {
            while (true) {
                delay(WINDOWS_THEME_POLL_MS)
                windowsTaskbarIsLight = WindowsTaskbar.isLight()
            }
        }
    }
    val desktop = remember { System.getenv("XDG_CURRENT_DESKTOP") }
    val appIconLive = remember(appIcon) { LiveFramePainter(appIcon) }
    return when (val look = DesktopTrayIcon.look(os, windowsTaskbarIsLight, connected, desktop)) {
        // Remembered per look: Compose's Tray rebuilds the native image only
        // when it is handed a different painter.
        is TrayIconLook.Mark -> remember(look) {
            LaneMarkPainter(look.color, look.inkFraction, look.template, look.hollow)
        }
        is TrayIconLook.Tile -> remember(look) { LinuxTilePainter(look.live, look.reach) }
        is TrayIconLook.AppIcon -> if (look.live) appIconLive else appIcon
    }
}

/**
 * [base], the tile, in the frame that says the VPN is up: the lime of
 * [DesktopTrayIcon.LIVE] all round it.
 *
 * A frame and not a change of the tile's colour: the tile is a picture with
 * colours of its own, and the taskbar may be any colour at all (this is what
 * Windows gets when its theme cannot be read). Lime round a dark tile shows on
 * a dark one and on a light one. And not a dot in a corner: the tile has a lime
 * dot already, and at 16 px two of them are a riddle.
 *
 * The tile is drawn a little smaller inside the frame's shape, so the frame
 * has the tile's own corners and nothing of the panel between them.
 */
internal class LiveFramePainter(private val base: Painter) : Painter() {

    override val intrinsicSize: Size get() = base.intrinsicSize

    override fun DrawScope.onDraw() {
        val side = min(size.width, size.height)
        drawRoundRect(color = DesktopTrayIcon.LIVE, cornerRadius = CornerRadius(side * TILE_CORNER))
        inset(side * FRAME) {
            with(base) { draw(size) }
        }
    }

    internal companion object {
        /** The tile's corner: `radius=7 * u` of its 32-unit box in `tools/render-appicons.py`. */
        const val TILE_CORNER = 7f / 32f

        /** The frame's width, of the icon's side: two pixels in a 22 px slot. */
        const val FRAME = 3f / 32f
    }
}

/**
 * The lane mark's measures in the 32-unit box of `tools/render-appicons.py`:
 * two edges on a 32° diagonal and dots running along it. Change the two
 * together.
 */
internal class Lane(
    val half: Float,
    val offset: Float,
    val stroke: Float,
    val dots: List<Dot>
) {
    /** [position] along the axis in units of [half]. */
    class Dot(val position: Float, val radius: Float, val opacity: Float)

    /** The farthest ink from the centre: an edge's end, plus its round cap. */
    val halfInkWidth: Float get() = half * AXIS_X + offset * AXIS_RISE + stroke / 2f
    val halfInkHeight: Float get() = half * AXIS_RISE + offset * AXIS_X + stroke / 2f

    companion object {
        private const val ANGLE = 32.0 * PI / 180.0
        val AXIS_X = cos(ANGLE).toFloat()
        val AXIS_RISE = sin(ANGLE).toFloat()

        /**
         * One colour, in a tray: heavier than the icon's own edges, which come
         * out as hairlines beside system glyphs, and further apart, so that the
         * front dot has room to be a ring.
         */
        val MONO = Lane(
            half = 11f, offset = 5.2f, stroke = 2.4f,
            dots = listOf(Dot(-0.78f, 1.6f, 0.60f), Dot(-0.22f, 2.0f, 0.80f), Dot(0.50f, 3.0f, 1f))
        )

        /** The icon's drawing for 32 px and below, `SMALL` in the generator. */
        val SMALL = Lane(
            half = 10.6f, offset = 5.6f, stroke = 2.6f,
            dots = listOf(Dot(-0.42f, 2.8f, 0.85f), Dot(0.48f, 3.9f, 1f))
        )
    }
}

/**
 * [lane] around [centre], one unit of its box being [unit] pixels. [dotColor]
 * colours each dot; the front one is a ring when [hollow].
 */
private fun DrawScope.drawLane(
    lane: Lane,
    centre: Offset,
    unit: Float,
    edgeColor: Color,
    hollow: Boolean = false,
    dotColor: (index: Int, dot: Lane.Dot) -> Color
) {
    // Up and to the right; y grows downwards on a canvas.
    val along = Offset(Lane.AXIS_X, -Lane.AXIS_RISE) * unit
    val across = Offset(Lane.AXIS_RISE, Lane.AXIS_X) * (lane.offset * unit)

    for (side in floatArrayOf(-1f, 1f)) {
        val offset = across * side
        drawLine(
            color = edgeColor,
            start = centre - along * lane.half + offset,
            end = centre + along * lane.half + offset,
            strokeWidth = lane.stroke * unit,
            cap = StrokeCap.Round
        )
    }
    lane.dots.forEachIndexed { index, dot ->
        val at = centre + along * (lane.half * dot.position)
        val color = dotColor(index, dot)
        if (hollow && index == lane.dots.lastIndex) {
            val width = RING * unit
            drawCircle(color, radius = dot.radius * unit - width / 2f, center = at, style = Stroke(width))
        } else {
            drawCircle(color, radius = dot.radius * unit, center = at)
        }
    }
}

/** The width of a hollow dot's ring, in the lane's units. */
private const val RING = 1.2f

/**
 * The lane mark in one colour.
 *
 * Drawn rather than shipped as a PNG: Compose hands AWT a vector painter at 1x
 * and at the screen's scale, while a bitmap gets one 22 px variant that a
 * Retina menu bar then blows up.
 */
internal class LaneMarkPainter(
    private val color: Color,
    private val inkFraction: Float,
    private val template: Boolean = false,
    private val hollow: Boolean = false
) : Painter() {

    override val intrinsicSize: Size get() = Size.Unspecified

    override fun DrawScope.onDraw() {
        val lane = Lane.MONO
        val unit = min(
            size.width * inkFraction / (2f * lane.halfInkWidth),
            size.height * inkFraction / (2f * lane.halfInkHeight)
        )
        drawLane(lane, Offset(size.width / 2f, size.height / 2f), unit, color, hollow) { _, dot ->
            if (template) color else color.copy(alpha = color.alpha * dot.opacity)
        }
    }
}

/**
 * The Linux tray's icon: the dark tile with the mark drawn bold, square and
 * opaque all over, since AWT shows anything clear as light grey. The rim keeps
 * it apart from a dark bar, and turns green while the VPN is up.
 */
internal class LinuxTilePainter(private val live: Boolean, private val reach: Float) : Painter() {

    override val intrinsicSize: Size get() = Size.Unspecified

    override fun DrawScope.onDraw() {
        drawRect(TILE)
        val side = min(size.width, size.height) * reach
        val unit = side / 32f
        val rim = unit * if (live) LIVE_RIM else IDLE_RIM
        drawRect(
            color = if (live) DesktopTrayIcon.LIVE else EDGE,
            topLeft = Offset(rim / 2f, rim / 2f),
            size = Size(side - rim, side - rim),
            style = Stroke(rim)
        )
        drawLane(Lane.SMALL, Offset(side / 2f, side / 2f), unit, EDGE) { index, dot ->
            if (index == Lane.SMALL.dots.lastIndex) DesktopTrayIcon.LIVE else TRAIL.copy(alpha = dot.opacity)
        }
    }

    internal companion object {
        /** `BG`, `EDGE` and `INDIGO` of `tools/render-appicons.py`. */
        val TILE = Color(0xFF07080D)
        val EDGE = Color(0xFF6B6E8C)
        val TRAIL = Color(0xFF6675FF)

        /** The rim's width, of 32: about one pixel and two in a 22 px slot. */
        const val IDLE_RIM = 1.6f
        const val LIVE_RIM = 2.8f
    }
}

/**
 * Whether the Windows taskbar is light, the way the system's own tray icons
 * decide: `SystemUsesLightTheme` under the current user's Personalize key.
 */
internal object WindowsTaskbar {

    private const val PERSONALIZE_KEY =
        "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"
    private const val SYSTEM_USES_LIGHT_THEME = "SystemUsesLightTheme"

    private const val ERROR_SUCCESS = 0
    private const val ERROR_FILE_NOT_FOUND = 2
    private const val RRF_RT_REG_DWORD = 0x00000010

    /** HKEY_CURRENT_USER is `(HKEY)(ULONG_PTR)(LONG)0x80000001`: sign-extended on 64-bit. */
    private val HKEY_CURRENT_USER = Pointer(0x80000001L.toInt().toLong())

    @Suppress("FunctionName")
    private interface Advapi32 : StdCallLibrary {
        fun RegGetValueW(
            key: Pointer,
            subKey: WString,
            value: WString,
            flags: Int,
            type: IntByReference?,
            data: IntByReference,
            dataSize: IntByReference
        ): Int
    }

    private val advapi32: Advapi32? by lazy {
        runCatching { Native.load("advapi32", Advapi32::class.java) }.getOrNull()
    }

    /**
     * True for a light taskbar, false for a dark one — also when the value is
     * missing, which it is on Windows 10 releases older than the light taskbar
     * (1903). Null when it cannot be read at all, and then nobody guesses.
     */
    fun isLight(): Boolean? {
        val api = advapi32 ?: return null
        return runCatching {
            val data = IntByReference()
            val size = IntByReference(Int.SIZE_BYTES)
            when (
                api.RegGetValueW(
                    HKEY_CURRENT_USER,
                    WString(PERSONALIZE_KEY),
                    WString(SYSTEM_USES_LIGHT_THEME),
                    RRF_RT_REG_DWORD,
                    null,
                    data,
                    size
                )
            ) {
                ERROR_SUCCESS -> data.value != 0
                ERROR_FILE_NOT_FOUND -> false
                else -> null
            }
        }.getOrNull()
    }
}
