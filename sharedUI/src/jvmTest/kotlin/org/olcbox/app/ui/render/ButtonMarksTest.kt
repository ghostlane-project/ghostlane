package org.olcbox.app.ui.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import org.olcbox.app.ui.components.kit.PkAction
import org.olcbox.app.ui.components.kit.PkActionBar
import org.olcbox.app.ui.components.kit.PkActionKind
import org.olcbox.app.ui.features.home.components.PkSheetButton
import org.olcbox.app.ui.features.onboarding.OnboardingScreen
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A button shows that the pointer is over it, that the keyboard is on it and that
 * it is held down.
 *
 * All three are one thin layer of the content colour over the button. The theme's
 * is light, for the dark cards, and on a lime button a light layer is no change at
 * all: a person who moves with Tab does not see that Connect is where they are.
 */
@OptIn(ExperimentalTestApi::class)
class ButtonMarksTest {
    private val phone = Phone("iphone", 393, 852)

    @Test fun theOneButtonOfTheBoardShowsThemInEveryColourItHas() {
        // Not a blocked one: it does nothing, and says so by not answering.
        val kinds = listOf(PkActionKind.Go, PkActionKind.Stop, PkActionKind.Busy)
        assertMarked(kinds.size) { kinds.forEach { PkActionBar(action = PkAction("$it", it), onClick = {}) } }
    }

    @Test fun theButtonsOfASheetShowThem() = assertMarked(2) {
        PkSheetButton(label = "Continue", onClick = {}, primary = true)
        PkSheetButton(label = "Not now", onClick = {})
    }

    @Test fun theButtonsOfTheFirstScreenShowThem() = assertMarked(2) {
        OnboardingScreen(onFinished = {}, onAddServerList = {})
    }

    private fun assertMarked(buttons: Int, content: @Composable () -> Unit) {
        val unseen = Mark.entries.flatMap { mark ->
            // A screen for each: a button that was pressed keeps the keyboard.
            measuredOn(phone, {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
            }) {
                val all = onAllNodes(hasClickAction())
                assertEquals(buttons, all.fetchSemanticsNodes().size)
                (0 until buttons).mapNotNull { index ->
                    val button = all[index]
                    val resting = side(button)
                    when (mark) {
                        Mark.Pointer -> button.performMouseInput { moveTo(center) }
                        Mark.Keyboard -> button.requestFocus()
                        Mark.Press -> button.performTouchInput { down(center) }
                    }
                    waitForIdle()
                    val marked = side(button)
                    if (mark == Mark.Press) button.performTouchInput { up() }
                    val step = resting.zip(marked) { a, b -> (max(a, b) + 0.05f) / (min(a, b) + 0.05f) }.max()
                    if (step < LEAST_STEP) "$mark on button $index: ${(step * 1000).roundToInt() / 1000f} to 1" else null
                }
            }
        }
        assertTrue(unseen.isEmpty(), "marks nobody can see: $unseen")
    }

    /**
     * The light of the button along its middle from its edge to where its words may
     * begin. A mark is a veil over all of it, or a ring near the edge.
     */
    private fun DesktopComposeUiTest.side(button: SemanticsNodeInteraction): List<Float> {
        val place = button.fetchSemanticsNode().place()
        val picture = captureToImage().toPixelMap()
        return (1..(8 * RENDER_DENSITY).toInt()).map { picture[place.left.toInt() + it, place.center.y.toInt()].luminance() }
    }

    private enum class Mark { Pointer, Keyboard, Press }

    private companion object {
        /** What the layer makes of a dark card under a resting pointer, and a little less. */
        const val LEAST_STEP = 1.1f
    }
}
