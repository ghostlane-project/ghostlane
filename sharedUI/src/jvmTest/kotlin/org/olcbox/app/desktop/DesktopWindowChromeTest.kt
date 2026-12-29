package org.olcbox.app.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowDecoration
import org.olcbox.app.ui.theme.Look
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopWindowChromeTest {

    @Test fun theMacAsksForTemplateTrayImagesAndTheChosenAppearance() {
        for ((look, appearance) in listOf(
            Look.Dark to "NSAppearanceNameDarkAqua",
            Look.Light to "NSAppearanceNameAqua",
            Look.System to "system"
        )) {
            assertEquals(
                mapOf(
                    "apple.awt.enableTemplateImages" to "true",
                    "apple.laf.useScreenMenuBar" to "true",
                    "apple.awt.application.appearance" to appearance
                ),
                DesktopWindowChrome.processProperties(DesktopOs.MacOS, look)
            )
        }
    }

    @Test fun nothingProcessWideChangesOffTheMac() {
        assertTrue(DesktopWindowChrome.processProperties(DesktopOs.Windows, Look.Light).isEmpty())
        assertTrue(DesktopWindowChrome.processProperties(DesktopOs.Linux, Look.Light).isEmpty())
        assertTrue(DesktopWindowChrome.processProperties(DesktopOs.Other, Look.Light).isEmpty())
    }

    @Test fun onTheMacTheContentStartsBelowTheTitleBarItRunsUnder() {
        assertEquals(28.dp, DesktopWindowChrome.titleBarInset(DesktopOs.MacOS, fullscreen = false))
    }

    @Test fun fullScreenHasNoTitleBarToKeepClearOf() {
        assertEquals(0.dp, DesktopWindowChrome.titleBarInset(DesktopOs.MacOS, fullscreen = true))
    }

    /** Linux too, though the bar there is the app's own: it is a component above the content and not a strip over it. */
    @Test fun windowsAndLinuxKeepTheirTitleBarAboveTheContent() {
        assertEquals(0.dp, DesktopWindowChrome.titleBarInset(DesktopOs.Windows, fullscreen = false))
        assertEquals(0.dp, DesktopWindowChrome.titleBarInset(DesktopOs.Linux, fullscreen = false))
    }

    /** Resizing is the frame's own there, so Compose's resizer, which every open sheet covers, is given no width. */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test fun onlyLinuxOpensAWindowWithoutTheSystemsFrame() {
        assertEquals(WindowDecoration.Undecorated(resizerThickness = 0.dp), DesktopWindowChrome.decoration(DesktopOs.Linux, null))
        assertEquals(WindowDecoration.SystemDefault, DesktopWindowChrome.decoration(DesktopOs.Linux, "system"))
        assertEquals(WindowDecoration.SystemDefault, DesktopWindowChrome.decoration(DesktopOs.Windows, null))
        assertEquals(WindowDecoration.SystemDefault, DesktopWindowChrome.decoration(DesktopOs.MacOS, null))
    }

    /** The dark mode off and the light ground: a light look under a dark caption is the thing to catch. */
    @Test fun theCaptionIsOfTheLook() {
        fun told(dark: Boolean, knows: (Int) -> Boolean = { true }): List<Pair<Int, Int>> {
            val told = mutableListOf<Pair<Int, Int>>()
            WindowsCaption.paint(dark) { attribute, value ->
                told += attribute to value
                if (knows(attribute)) 0 else -1
            }
            return told
        }
        assertEquals(listOf(20 to 0, 35 to 0x00F9F5F4, 36 to 0x001C1412), told(dark = false))
        assertEquals(listOf(20 to 1, 35 to 0x000D0807, 36 to 0x00F2ECE8), told(dark = true))
        // Windows 10 before 20H1 knows the dark mode by another number.
        assertEquals(listOf(20 to 0, 19 to 0), told(dark = false) { it != 20 }.take(2))
    }

    /** Windows 10 shows a new dark mode only at the next change of the window's activity, and has no caption colour. */
    @Test fun aCaptionWithoutAColourIsMadeToDrawItselfAgain() {
        assertTrue(WindowsCaption.paint(dark = false) { _, _ -> 0 }, "Windows 11 draws the colour at once")
        assertFalse(WindowsCaption.paint(dark = false) { attribute, _ -> if (attribute == 20) 0 else -1 })
        // Both states, so that there is a change, and the true one is the one that stays.
        for (active in listOf(true, false)) assertEquals(listOf(!active, active), WindowsCaption.redraw(active))
    }

    /** DWM reads 0x00BBGGRR: an ARGB int would swap red and blue, and its alpha byte is no COLORREF. */
    @Test fun theCaptionColourReachesDwmAsAColorref() {
        assertEquals(0x000D0807, WindowsCaption.colorRef(Color(0xFF07080D)))
        assertEquals(0x00F2ECE8, WindowsCaption.colorRef(Color(0xFFE8ECF2)))
        assertEquals(0x000000FF, WindowsCaption.colorRef(Color.Red))
    }
}
