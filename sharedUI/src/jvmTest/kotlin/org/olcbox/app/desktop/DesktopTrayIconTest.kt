package org.olcbox.app.desktop

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import java.awt.image.BufferedImage
import java.awt.image.MultiResolutionImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopTrayIconTest {

    /** The app draws inside `application {}`, which starts Compose's graphics; a test has no such thing around it. */
    @OptIn(InternalComposeUiApi::class)
    @BeforeTest fun startTheGraphics() = registerSkikoComposeImplementation()

    /** Full strength in both states: a faint menu bar icon reads as switched off. */
    @Test fun theMacMenuBarGetsTheMarkInFullBlackAndTellsTheStateByShape() {
        for (connected in listOf(true, false)) {
            assertEquals(
                TrayIconLook.Mark(Color.Black, DesktopTrayIcon.MAC_INK_FRACTION, template = true, hollow = !connected),
                DesktopTrayIcon.look(DesktopOs.MacOS, windowsTaskbarIsLight = null, connected = connected)
            )
        }
    }

    @Test fun windowsDrawsTheMarkInTheColourOfItsOwnTaskbarIcons() {
        assertEquals(
            TrayIconLook.Mark(Color.White, DesktopTrayIcon.WINDOWS_INK_FRACTION),
            DesktopTrayIcon.look(DesktopOs.Windows, windowsTaskbarIsLight = false, connected = false)
        )
        assertEquals(
            TrayIconLook.Mark(Color.Black, DesktopTrayIcon.WINDOWS_INK_FRACTION),
            DesktopTrayIcon.look(DesktopOs.Windows, windowsTaskbarIsLight = true, connected = false)
        )
    }

    @Test fun windowsTurnsTheMarkGreenWhileTheVpnIsUp() {
        assertEquals(
            TrayIconLook.Mark(DesktopTrayIcon.LIVE, DesktopTrayIcon.WINDOWS_INK_FRACTION),
            DesktopTrayIcon.look(DesktopOs.Windows, windowsTaskbarIsLight = false, connected = true)
        )
        assertEquals(
            TrayIconLook.Mark(DesktopTrayIcon.LIVE_ON_LIGHT, DesktopTrayIcon.WINDOWS_INK_FRACTION),
            DesktopTrayIcon.look(DesktopOs.Windows, windowsTaskbarIsLight = true, connected = true)
        )
    }

    /**
     * The green has to be findable on the taskbar it is drawn on. 3:1 is what
     * is asked of a graphic; the taskbars are Windows 11's two, near enough.
     */
    @Test fun theGreenStandsOutOnTheTaskbarItIsDrawnOn() {
        val darkTaskbar = Color(0xFF202020)
        val lightTaskbar = Color(0xFFF3F3F3)
        assertTrue(contrast(DesktopTrayIcon.LIVE, darkTaskbar) >= 3f)
        assertTrue(contrast(DesktopTrayIcon.LIVE_ON_LIGHT, lightTaskbar) >= 3f)
        assertTrue(contrast(DesktopTrayIcon.LIVE, lightTaskbar) < 3f, "lime on a light taskbar is why there are two greens")
    }

    @Test fun aTaskbarNobodyCouldReadKeepsTheTileThatShowsOnBoth() {
        assertEquals(
            TrayIconLook.AppIcon(live = false),
            DesktopTrayIcon.look(DesktopOs.Windows, windowsTaskbarIsLight = null, connected = false)
        )
        assertEquals(
            TrayIconLook.AppIcon(live = true),
            DesktopTrayIcon.look(DesktopOs.Windows, windowsTaskbarIsLight = null, connected = true)
        )
    }

    @Test fun linuxGetsItsOwnTileAndGnomeGetsItInThePartItShows() {
        for (desktop in listOf(null, "KDE", "XFCE", "X-Cinnamon")) {
            assertEquals(
                TrayIconLook.Tile(live = false, reach = 1f),
                DesktopTrayIcon.look(DesktopOs.Linux, windowsTaskbarIsLight = null, connected = false, desktop = desktop)
            )
        }
        for (desktop in listOf("GNOME", "ubuntu:GNOME")) {
            assertEquals(
                TrayIconLook.Tile(live = true, reach = DesktopTrayIcon.GNOME_REACH),
                DesktopTrayIcon.look(DesktopOs.Linux, windowsTaskbarIsLight = null, connected = true, desktop = desktop)
            )
        }
        assertEquals(
            TrayIconLook.Tile(live = false, reach = 1f),
            DesktopTrayIcon.look(DesktopOs.Other, windowsTaskbarIsLight = true, connected = false)
        )
    }

    /** AWT paints what an X11 tray icon leaves clear in light grey: nothing may be clear. */
    @Test fun theLinuxTileIsOpaqueAllOverWithARimThatTellsTheState() {
        for (live in listOf(false, true)) {
            val image = renderAsTheTrayDoes(LinuxTilePainter(live, reach = 1f))
            image.forEachPixel { argb -> assertEquals(0xFF, argb ushr 24, "a pixel that is not opaque") }
            val middle = image.width / 2
            val last = image.width - 1
            val rim = if (live) 0xB5F23D else 0x6B6E8C
            for ((x, y) in listOf(middle to 0, middle to last, 0 to middle, last to middle)) {
                assertNear(rim, image.getRGB(x, y) and 0xFFFFFF, "the rim at $x,$y, live=$live")
            }
        }
    }

    @Test fun onGnomeTheWholeTileIsInsideTheTopLeftTwoThirds() {
        val image = renderAsTheTrayDoes(LinuxTilePainter(live = true, reach = DesktopTrayIcon.GNOME_REACH))
        val shown = (image.width * DesktopTrayIcon.GNOME_REACH).toInt()
        assertNear(0xB5F23D, image.getRGB(shown / 2, shown - 2) and 0xFFFFFF, "the rim's lower side")
        assertNear(0xB5F23D, image.getRGB(shown - 2, shown / 2) and 0xFFFFFF, "the rim's right side")
        image.forEachPixel { argb -> assertEquals(0xFF, argb ushr 24, "a pixel that is not opaque") }
        for (y in 0 until image.height) for (x in 0 until image.width) {
            if (x > shown || y > shown) assertNear(0x07080D, image.getRGB(x, y) and 0xFFFFFF, "ink that GNOME cuts off, at $x,$y")
        }
    }

    @Test fun theLinuxRimStandsOutOnADarkBar() {
        assertTrue(contrast(LinuxTilePainter.EDGE, Color(0xFF131313)) >= 3f)
    }

    @Test fun offWindowsTheTaskbarIsUnknownRatherThanACrash() {
        if (DesktopPaths.os != DesktopOs.Windows) assertNull(WindowsTaskbar.isLight())
    }

    /**
     * AppKit keeps only the alpha of a template image. Colour anywhere in it is
     * a sign the wrong painter reached the menu bar — the coloured tile would
     * come out as a solid rounded square.
     */
    @Test fun theMenuBarImageIsBlackInkOnTransparency() {
        val image = renderAsTheTrayDoes(menuBarMark(connected = true))
        var inked = 0
        var clear = 0
        image.forEachPixel { argb ->
            val alpha = argb ushr 24
            if (alpha == 0) {
                clear++
            } else {
                inked++
                assertEquals(0, argb and 0xFFFFFF, "a template pixel with colour: 0x${argb.toUInt().toString(16)}")
            }
        }
        assertTrue(inked > 0, "nothing drawn")
        assertTrue(clear > inked, "the mark is a glyph on transparency, not a filled tile")
    }

    /** Idle, the same mark with its front dot open: same size, same strength, less ink. */
    @Test fun theIdleMenuBarMarkIsAsStrongAndItsFrontDotIsARing() {
        val idle = renderAsTheTrayDoes(menuBarMark(connected = false))
        val up = renderAsTheTrayDoes(menuBarMark(connected = true))
        assertEquals(up.inkBounds(), idle.inkBounds())
        var strongest = 0
        var opened = 0
        for (y in 0 until idle.height) for (x in 0 until idle.width) {
            strongest = maxOf(strongest, idle.getRGB(x, y) ushr 24)
            if (up.getRGB(x, y) ushr 24 == 0xFF && idle.getRGB(x, y) ushr 24 == 0) opened++
        }
        assertEquals(0xFF, strongest, "the idle ink is at full strength")
        assertTrue(opened >= 8, "only $opened pixels tell idle from connected")
    }

    /** The frame goes all round in the colour that means "up", and the tile inside it is the tile. */
    @Test fun theTileGetsALimeFrameWhileTheVpnIsUp() {
        val tile = ColorPainter(Color(0xFF6675FF))
        val live = renderAsTheTrayDoes(LiveFramePainter(tile))
        val last = live.width - 1
        val middle = live.width / 2
        val frame = (live.width * LiveFramePainter.FRAME).toInt()

        for ((x, y) in listOf(middle to 1, middle to last - 1, 1 to middle, last - 1 to middle)) {
            assertNear(0xB5F23D, live.getRGB(x, y) and 0xFFFFFF, "the frame at $x,$y")
        }
        assertNear(0x6675FF, live.getRGB(middle, middle) and 0xFFFFFF, "the middle of the tile")
        assertNear(0x6675FF, live.getRGB(middle, frame + 2) and 0xFFFFFF, "the tile just inside the frame")
        assertEquals(0, live.getRGB(0, 0) ushr 24, "outside the frame's round corner something was drawn")
    }

    /**
     * Centred, with room around it: AppKit scales the whole canvas to the menu
     * bar's height, so the margin is what keeps the mark the size of the icons
     * beside it instead of edge to edge.
     */
    @Test fun theMarkSitsCentredWithAMarginAllRound() {
        val image = renderAsTheTrayDoes(menuBarMark(connected = true))
        val ink = image.inkBounds()

        assertTrue(ink.left > 0 && ink.top > 0, "ink touches the top or left edge: $ink")
        assertTrue(ink.right < image.width - 1 && ink.bottom < image.height - 1, "ink touches the bottom or right edge: $ink")
        assertTrue(abs(ink.left - (image.width - 1 - ink.right)) <= 1, "not centred across: $ink")
        assertTrue(abs(ink.top - (image.height - 1 - ink.bottom)) <= 1, "not centred down: $ink")

        val inkWidth = (ink.right - ink.left + 1).toFloat() / image.width
        assertTrue(
            abs(inkWidth - DesktopTrayIcon.MAC_INK_FRACTION) <= 0.05f,
            "ink spans $inkWidth of the canvas, meant ${DesktopTrayIcon.MAC_INK_FRACTION}"
        )
    }

    /**
     * Through the same call Compose's `Tray` makes — a 22 x 22 image, asked for
     * the Retina variant AppKit uses on a 2x menu bar.
     */
    private fun renderAsTheTrayDoes(painter: Painter): BufferedImage {
        val image = painter.toAwtImage(Density(2f), LayoutDirection.Ltr, Size(22f, 22f))
        val retina = (image as MultiResolutionImage).getResolutionVariant(44.0, 44.0)
        return retina as BufferedImage
    }

    @Test fun picturesOfTheTrayIcons() {
        val dir = File("build/tray-icons").apply { mkdirs() }
        val looks = mapOf(
            "mac-idle" to menuBarMark(connected = false),
            "mac-up" to menuBarMark(connected = true),
            "windows-idle" to LaneMarkPainter(Color.White, DesktopTrayIcon.WINDOWS_INK_FRACTION),
            "windows-up" to LaneMarkPainter(DesktopTrayIcon.LIVE, DesktopTrayIcon.WINDOWS_INK_FRACTION),
            "linux-idle" to LinuxTilePainter(live = false, reach = 1f),
            "linux-up" to LinuxTilePainter(live = true, reach = 1f),
            "gnome-idle" to LinuxTilePainter(live = false, reach = DesktopTrayIcon.GNOME_REACH),
            "gnome-up" to LinuxTilePainter(live = true, reach = DesktopTrayIcon.GNOME_REACH)
        )
        for ((name, painter) in looks) {
            for ((side, density) in listOf(16f to 1f, 22f to 1f, 22f to 2f)) {
                val image = painter.toAwtImage(Density(density), LayoutDirection.Ltr, Size(side, side))
                val px = (side * density).toDouble()
                val variant = (image as MultiResolutionImage).getResolutionVariant(px, px) as BufferedImage
                ImageIO.write(variant, "png", File(dir, "$name-${px.toInt()}.png"))
            }
        }
    }

    private fun menuBarMark(connected: Boolean) =
        LaneMarkPainter(Color.Black, DesktopTrayIcon.MAC_INK_FRACTION, template = true, hollow = !connected)

    private fun contrast(a: Color, b: Color): Float {
        val lighter = maxOf(a.luminance(), b.luminance())
        val darker = minOf(a.luminance(), b.luminance())
        return (lighter + 0.05f) / (darker + 0.05f)
    }

    /** Within a couple of steps a channel: a renderer is allowed its rounding. */
    private fun assertNear(expected: Int, actual: Int, what: String) {
        for (shift in intArrayOf(16, 8, 0)) {
            val e = (expected shr shift) and 0xFF
            val a = (actual shr shift) and 0xFF
            assertTrue(abs(e - a) <= 2, "$what is 0x${actual.toString(16)}, meant 0x${expected.toString(16)}")
        }
    }

    private data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

    private fun BufferedImage.inkBounds(): Bounds {
        var left = width
        var top = height
        var right = -1
        var bottom = -1
        for (y in 0 until height) for (x in 0 until width) {
            if (getRGB(x, y) ushr 24 != 0) {
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = maxOf(bottom, y)
            }
        }
        return Bounds(left, top, right, bottom)
    }

    private inline fun BufferedImage.forEachPixel(action: (Int) -> Unit) {
        for (y in 0 until height) for (x in 0 until width) action(getRGB(x, y))
    }
}
