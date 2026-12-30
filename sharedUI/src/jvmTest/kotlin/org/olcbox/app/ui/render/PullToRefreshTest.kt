package org.olcbox.app.ui.render

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import org.olcbox.app.ui.components.kit.PkBottomSheet
import org.olcbox.app.ui.components.kit.ThroughputWindow
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What is pulled down: the circle over the list of servers, and a sheet by the
 * text in it. A finger lets go, and each goes back or on. A wheel and two fingers
 * on a laptop's trackpad only scroll: no letting go ever comes, and the circle
 * stayed half out, wherever the scrolling left it.
 */
@OptIn(ExperimentalTestApi::class)
class PullToRefreshTest {
    private val board = BoardFixture.Shop(
        rows = { now -> BoardFixture.locations(now) },
        seats = emptyMap(),
        traffic = { ThroughputWindow() }
    )

    /** How far the circle is out: 0 is away, 1 is where letting go refreshes. */
    private fun DesktopComposeUiTest.pulledOut(): Float {
        waitForIdle()
        return onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .maxOfOrNull { it.config[SemanticsProperties.ProgressBarRangeInfo].current } ?: 0f
    }

    private fun after(screen: Phone, act: DesktopComposeUiTest.() -> Unit): Float = measuredOn(
        screen,
        { BoardFixture.Home(BoardFixture.Scene(connected = false), shop = board) }
    ) {
        act()
        pulledOut()
    }

    private fun DesktopComposeUiTest.wheel(vararg notches: Float) {
        onAllNodes(isRoot()).onFirst().performMouseInput {
            moveTo(center)
            for (notch in notches) scroll(notch)
        }
    }

    @Test
    fun aWheelOrATrackpadLeavesNoCircleBehind() {
        for (window in listOf(Phone("desktop", 520, 820), Phone("desktop", 1100, 900))) {
            assertEquals(0f, after(window) { wheel(-1f, -1f, -1f) }, "${window.label}: up at the top of the list")
            assertEquals(0f, after(window) { wheel(3f, -6f, -1f) }, "${window.label}: down, and back past the top")
        }
    }

    /** How far a sheet has gone down after [act] on the text in it. */
    private fun sheetWentDown(screen: Phone, act: DesktopComposeUiTest.() -> Unit): Float = measuredOn(
        screen,
        {
            PkBottomSheet(title = TITLE, subtitle = null, onDismiss = {}) {
                Column(Modifier.testTag(TEXT).verticalScroll(rememberScrollState())) {
                    repeat(120) { Text("line $it") }
                }
            }
        }
    ) {
        val before = onNodeWithText(TITLE).fetchSemanticsNode().positionInRoot.y
        act()
        waitForIdle()
        onNodeWithText(TITLE).fetchSemanticsNode().positionInRoot.y - before
    }

    @Test
    fun aWheelOrATrackpadLeavesTheSheetWhereItIs() {
        val down = sheetWentDown(Phone("desktop", 520, 820)) {
            onNodeWithTag(TEXT).performMouseInput {
                moveTo(center)
                for (notch in listOf(3f, -6f, -1f)) scroll(notch)
            }
        }
        assertEquals(0f, down)
    }

    @Test
    fun aFingerStillPullsTheSheet() {
        val down = sheetWentDown(Phone("iphone", 393, 852)) {
            onNodeWithTag(TEXT).performTouchInput {
                down(center)
                repeat(6) { moveBy(Offset(0f, 40f)) }
            }
        }
        assertEquals(true, down > 0f, "a finger held low on the text pulls the sheet down")
    }

    @Test
    fun aFingerStillPullsItOut() {
        val pulled = after(Phone("iphone", 393, 852)) {
            onAllNodes(isRoot()).onFirst().performTouchInput {
                down(center)
                repeat(6) { moveBy(Offset(0f, 40f)) }
            }
        }
        assertEquals(true, pulled > 0f, "a finger held low on the list pulls the circle out")
    }

    private companion object {
        const val TITLE = "A sheet"
        const val TEXT = "text"
    }
}
