package org.olcbox.app.ui.render

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.LocalPlatformWindowInsets
import androidx.compose.ui.platform.PlatformInsets
import androidx.compose.ui.platform.PlatformWindowInsets
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The windows an iPad gives the app, and the ones a Mac does when it runs the
 * iPad app: the whole screen both ways up, and beside another app any width in
 * between. Held to what every phone is held to: nothing cut, and nothing a person
 * needs put where they cannot reach it.
 */
@OptIn(ExperimentalTestApi::class)
class TabletTest {
    private val windows = listOf(
        Phone("ipad-13", 1024, 1366),
        Phone("ipad-13", 1366, 1024),
        Phone("ipad-13", 1366, 1024, 1.6f, "ru"),
        Phone("ipad-11", 834, 1194, 1f, "ru"),
        Phone("ipad-11", 1194, 834, 1f, "fa"),
        Phone("ipad-mini", 744, 1133, 2f, "en"),
        // Beside another app: a half of the large one on its side, and a half of
        // the small one, on either side of where one pane becomes two.
        Phone("half-13", 678, 1024, 1f, "ru"),
        Phone("half-11", 590, 834, 1.3f, "en"),
        Phone("third-11", 375, 834, 1f, "ru")
    )

    private val scenes = mapOf(
        "in-room" to BoardFixture.Scene(connected = true),
        "idle" to BoardFixture.Scene(connected = false, selectedId = BoardFixture.FLAGGED, seats = false),
        "new" to BoardFixture.Scene(connected = false, empty = true),
        "failed" to BoardFixture.Scene(connected = false, seats = false, notice = BoardFixture.NOTICE)
    )

    @Test fun theBoardFits() {
        val wrong = windows.flatMap { window ->
            scenes.flatMap { (name, scene) ->
                measuredOn(window, { BoardFixture.Home(scene) }) {
                    laidTexts().filter { it.cut }.map { "$name on ${window.label}: cut \"${it.text}\"" } +
                        outOfReach(window).map { "$name on ${window.label}: out of reach $it" }
                }
            }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    @Test fun everyOtherScreenFits() {
        val wrong = windows.flatMap { window ->
            Screens.all.flatMap { (name, screen) ->
                measuredOn(window, screen) {
                    laidTexts().filter { it.cut }.map { "$name on ${window.label}: cut \"${it.text}\"" } +
                        outOfReach(window).map { "$name on ${window.label}: out of reach $it" }
                }
            }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    /**
     * The bar's button keeps one home indicator's height off the screen's edge, not
     * two, and the list beside it scrolls to that edge with its last line above it.
     */
    @OptIn(InternalComposeUiApi::class)
    @Test fun theHomeIndicatorIsKeptClearOnce() {
        val window = Phone("ipad-13", 1024, 1366)
        val indicator = 20
        val insets = object : PlatformWindowInsets {
            override val navigationBars = PlatformInsets(bottom = indicator)
            override val systemBars = navigationBars
        }
        val scene = BoardFixture.Scene(connected = false, selectedId = BoardFixture.FLAGGED, seats = false)
        measuredOn(window, {
            CompositionLocalProvider(LocalPlatformWindowInsets provides insets) { BoardFixture.Home(scene) }
        }, density = 1f) {
            val pressable = onAllNodes(hasClickAction()).fetchSemanticsNodes()
            val button = pressable.filter { it.boundsInRoot.left > window.widthDp / 2f }.maxBy { it.boundsInRoot.bottom }
            assertEquals(window.heightDp - indicator - 12f, button.boundsInRoot.bottom, 1f)
            val list = pressable.filter { it.boundsInRoot.right < window.widthDp * 0.6f }
            assertTrue(list.any { it.boundsInRoot.bottom > window.heightDp - indicator }, "the list stops short of the screen's edge")
        }
    }

    /** Written only when `OLCBOX_RENDER_DIR` names a directory. */
    @Test fun pictures() {
        val dir = renderDir() ?: return
        for (window in windows) {
            for ((name, scene) in scenes) {
                File(dir, "board-$name-${window.label}.png").writeBytes(renderPng(window) { BoardFixture.Home(scene) })
            }
            for ((name, screen) in Screens.all) {
                File(dir, "screen-$name-${window.label}.png").writeBytes(renderPng(window, screen))
            }
        }
    }
}
