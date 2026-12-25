package org.olcbox.app.ui.render

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import org.olcbox.app.ui.components.kit.ThroughputWindow
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What a phone reads aloud to someone who does not see it, and what its system
 * finds a button by: every control has a name there. What its label only draws
 * is no name: a text hidden from accessibility is not read.
 */
@OptIn(ExperimentalTestApi::class)
class SpokenNamesTest {
    private val phone = Phone("phone", 393, 852)

    private fun SemanticsNode.said(): List<String> = listOfNotNull(
        config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(),
        config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text },
        config.getOrNull(SemanticsProperties.EditableText)?.text,
        config.getOrNull(SemanticsProperties.StateDescription)
    ).filter { it.isNotBlank() }

    /** What this control is read out as: its own words and those of what it holds, but for other controls. */
    private fun SemanticsNode.spoken(): List<String> {
        if (config.getOrNull(SemanticsProperties.HideFromAccessibility) != null) return emptyList()
        return said() + children
            .filter { it.config.getOrNull(SemanticsActions.OnClick) == null }
            .flatMap { it.spoken() }
    }

    /** Where the controls without a name are and what a press on them is said to do. */
    private fun nameless(content: @Composable () -> Unit): List<String> = measuredOn(phone, content) {
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced && it.spoken().isEmpty() }
            .map { "${it.config.getOrNull(SemanticsActions.OnClick)?.label} at ${it.boundsInRoot}" }
    }

    @Test
    fun everyControlOfTheBoardHasAName() {
        val board = BoardFixture.Shop(
            rows = { now -> BoardFixture.locations(now).let { it.take(3) + it.takeLast(3) } },
            seats = emptyMap(),
            traffic = { ThroughputWindow() }
        )
        for (connected in listOf(false, true)) {
            assertEquals(emptyList(), nameless { BoardFixture.Home(BoardFixture.Scene(connected = connected), shop = board) })
        }
    }

    @Test
    fun everyControlOfEveryOtherScreenHasAName() {
        assertEquals(emptyMap(), Screens.all.mapValues { (_, screen) -> nameless(screen) }.filterValues { it.isNotEmpty() })
    }
}
