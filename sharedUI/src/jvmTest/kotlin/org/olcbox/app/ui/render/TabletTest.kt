package org.olcbox.app.ui.render

import androidx.compose.ui.test.ExperimentalTestApi
import java.io.File
import kotlin.test.Test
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
