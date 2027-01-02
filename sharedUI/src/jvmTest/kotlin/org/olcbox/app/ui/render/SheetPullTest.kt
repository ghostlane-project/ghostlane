package org.olcbox.app.ui.render

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.olcbox.app.ui.components.kit.PkBottomSheet
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A sheet goes away by the swipes people make: short ones and slow ones, from its title and from its
 * rows. `scripts/ios-ui/SheetSwipeTest.swift` does the same on the app in an iPhone simulator.
 */
@OptIn(ExperimentalTestApi::class)
class SheetPullTest {
    /** Whether the sheet went away after [act]; one that stays has to stand where it stood. */
    private fun goes(from: Int = 0, act: DesktopComposeUiTest.() -> Unit): Boolean {
        var closed = 0
        measuredOn(Phone("iphone", 393, 852), {
            PkBottomSheet(title = TITLE, subtitle = null, onDismiss = { closed++ }) {
                LazyColumn(state = rememberLazyListState(from)) {
                    items(60) { Text("row $it", Modifier.fillMaxWidth().clickable {}.padding(14.dp)) }
                }
            }
        }) {
            fun top() = onNodeWithText(TITLE).fetchSemanticsNode().positionInRoot.y
            val before = top()
            act()
            waitForIdle()
            if (closed == 0) assertEquals(before, top(), 1f, "the sheet was left half way")
        }
        return closed.also { assertEquals(true, it <= 1, "told $it times") } == 1
    }

    /** A finger is read every 8 milliseconds. */
    private fun TouchInjectionScope.go(way: Int, speed: Int) {
        val steps = maxOf(1, kotlin.math.abs(way) * 1000 / speed / 8)
        repeat(steps) { moveBy(Offset(0f, way.dp.toPx() / steps), delayMillis = 8) }
    }

    private fun DesktopComposeUiTest.swipe(from: String, path: TouchInjectionScope.() -> Unit) {
        onNodeWithText(from).performTouchInput {
            down(center)
            path()
            up()
        }
    }

    @Test fun aShortSwipeClosesIt() {
        val swipes = listOf(70 to 400, 90 to 700, 120 to 300, 120 to 1000, 180 to 500, 250 to 1500, 90 to 90, 40 to 1000)
        for (from in listOf(TITLE, "row 2")) for ((way, speed) in swipes) {
            assertEquals(true, goes { swipe(from) { go(way, speed) } }, "$way points at $speed from $from")
        }
    }

    @Test fun aFingerThatRestsBeforeItIsLiftedClosesItToo() {
        for (from in listOf(TITLE, "row 2")) {
            assertEquals(true, goes { swipe(from) { go(120, 400); advanceEventTime(600) } }, "from $from")
        }
    }

    @Test fun aTouchThatIsNoSwipeLeavesIt() {
        for (from in listOf(TITLE, "row 2")) {
            for ((way, speed) in listOf(30 to 60, 50 to 100)) {
                assertEquals(false, goes { swipe(from) { go(way, speed) } }, "$way points at $speed from $from")
            }
            assertEquals(false, goes { swipe(from) { go(200, 800); go(-120, 800) } }, "taken back, from $from")
        }
    }

    /** A list in its middle is scrolled and no more; once at its top, the next swipe takes the sheet. */
    @Test fun aListThatIsNotAtItsTopKeepsTheSwipe() {
        assertEquals(false, goes(from = 20) { swipe("row 22") { go(400, 800) } })
        assertEquals(true, goes(from = 6) {
            // The finger rests before it is lifted, so the list is not thrown on. The way to its top is longer.
            swipe("row 7") { go(150, 600); advanceEventTime(600) }
            waitForIdle()
            onNodeWithText("row 0").assertDoesNotExist()
            swipe("row 5") { go(500, 600); advanceEventTime(600) }
            waitForIdle()
            onNodeWithText("row 0").assertIsDisplayed()
            swipe("row 2") { go(120, 600) }
        })
    }

    /** What was pulled goes back before the list under the finger scrolls. */
    @Test fun aSheetPulledAndPushedBackLeavesItsListAtTheTop() {
        assertEquals(false, goes {
            swipe("row 2") { go(150, 800); go(-140, 800) }
            waitForIdle()
            onNodeWithText("row 0").assertIsDisplayed()
        })
    }

    private companion object {
        const val TITLE = "A sheet"
    }
}
