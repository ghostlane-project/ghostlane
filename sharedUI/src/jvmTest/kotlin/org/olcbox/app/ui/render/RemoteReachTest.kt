package org.olcbox.app.ui.render

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.olcbox.app.ui.components.kit.LocalTelevision
import org.olcbox.app.ui.components.kit.PkBrand
import org.olcbox.app.ui.components.kit.ThroughputWindow
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * On a television there is a remote and nothing else: what its four arrows do
 * not come to, nobody can press.
 */
@OptIn(ExperimentalTestApi::class)
class RemoteReachTest {
    private val focused = SemanticsMatcher.expectValue(SemanticsProperties.Focused, true)
    private val phones = listOf(Phone("tv", 960, 540), Phone("tv-fa", 960, 540, 1f, "fa"))

    /** The focus of the window, the sheet or the dialog this stands in: each has its own. */
    private fun SemanticsNode.focus(): FocusManager {
        val window = layoutInfo.javaClass.methods.first { it.name.startsWith("getOwner") && it.parameterCount == 0 }
            .apply { isAccessible = true }.invoke(layoutInfo)
        val owner = window.javaClass.methods.firstOrNull { it.name.startsWith("getFocusOwner") }
            ?: error("${window.javaClass}: ${window.javaClass.methods.map { it.name }.sorted()}")
        return owner.apply { isAccessible = true }.invoke(window) as FocusManager
    }

    private val notForARemote = setOf(
        // Seven presses on the name open the admin's page: not a stop on a remote's way (TelevisionFocusTest).
        PkBrand.name, "OLCRTC CORE",
        // It stands inside the field it reads, and the keyboard's own Done is the same press.
        "Add"
    )

    private val ways = mapOf(
        Key.DirectionDown to FocusDirection.Down,
        Key.DirectionUp to FocusDirection.Up,
        Key.DirectionLeft to FocusDirection.Left,
        Key.DirectionRight to FocusDirection.Right
    )

    private fun SemanticsNode.name(): String =
        config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
            ?: config.getOrNull(SemanticsActions.OnClick)?.label
            ?: config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
            ?: "a control"

    private fun DesktopComposeUiTest.pressable(): Map<Int, SemanticsNode> =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced && it.config.getOrNull(SemanticsActions.RequestFocus) != null }
            .filter { it.config.getOrNull(SemanticsProperties.Disabled) == null }
            .associateBy { it.id }

    private fun DesktopComposeUiTest.standsOn(): SemanticsNode? =
        onAllNodes(focused, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()

    /** The names of what no arrow reaches from the first thing that takes the focus. */
    private fun notReached(phone: Phone, content: @Composable () -> Unit): List<String> =
        measuredOn(phone, { CompositionLocalProvider(LocalTelevision provides true, content = content) }) {
            fun press(key: Key, way: FocusDirection) {
                val from = standsOn() ?: return
                // Android's text fields give the arrows away; a computer's keep them for the caret.
                if (from.config.getOrNull(SemanticsActions.SetText) == null) {
                    onAllNodes(focused, useUnmergedTree = true).onFirst().performKeyInput { pressKey(key) }
                    waitForIdle()
                }
                // Android moves the focus by an arrow nobody took; a computer does not.
                if (standsOn()?.id == from.id) runOnUiThread { from.focus().moveFocus(way) }
                waitForIdle()
            }
            val start = pressable().values.firstOrNull() ?: return@measuredOn emptyList()
            val seen = mutableSetOf(start.id)
            val next = ArrayDeque(listOf(start.id))
            while (next.isNotEmpty()) {
                val from = next.removeFirst()
                for ((key, way) in ways) {
                    val node = pressable()[from] ?: break
                    runOnUiThread { node.config[SemanticsActions.RequestFocus].action?.invoke() }
                    waitForIdle()
                    press(key, way)
                    standsOn()?.id?.takeIf(seen::add)?.let(next::addLast)
                }
            }
            pressable().filterKeys { it !in seen }.values.map { it.name() } - notForARemote
        }

    /** A few rows of each kind: a walk over a hundred cards says no more than one over six. */
    private val board = BoardFixture.Shop(
        rows = { now -> BoardFixture.locations(now).let { it.take(3) + it.takeLast(3) } },
        seats = emptyMap(),
        traffic = { ThroughputWindow() }
    )

    @Test
    fun everyButtonOfTheBoardIsReached() {
        val left = phones.associate { phone ->
            phone.label to notReached(phone) { BoardFixture.Home(BoardFixture.Scene(connected = false), shop = board) }
        }.filterValues { it.isNotEmpty() }
        assertEquals(emptyMap(), left)
    }

    @Test
    fun everyButtonOfEveryOtherScreenIsReached() {
        val left = Screens.all.mapValues { (_, screen) -> notReached(phones.first(), screen) }.filterValues { it.isNotEmpty() }
        assertEquals(emptyMap(), left)
    }
}
