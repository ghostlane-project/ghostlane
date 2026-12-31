package org.olcbox.app.ui.components.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput

/**
 * For what scrolls inside something that can be pulled down: the list under the
 * refresh circle, the text of a sheet. What a list has left over at its top goes
 * to what is around it, which follows a finger and settles when the finger lets
 * go. A wheel and two fingers on a trackpad never let go: the circle stayed half
 * out, and the sheet half down. What they have left over ends here.
 */
@Composable
internal fun Modifier.pkNoPullByWheel(): Modifier {
    val wheel = remember { Wheel() }
    return this.pointerInput(wheel) { wheel.watch(this) }.nestedScroll(wheel)
}

private class Wheel : NestedScrollConnection {
    /** Whether the wheel turned, and nothing was pressed since. */
    private var turned = false

    suspend fun watch(scope: PointerInputScope) = scope.awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            when {
                event.type == PointerEventType.Scroll -> turned = true
                event.changes.any { it.pressed } -> turned = false
            }
        }
    }

    // Only for the wheel. A remote's step to a card scrolls too, until the card
    // is where the system wants it: told at the top of the list that the list
    // had moved, it would go on for ever.
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
        if (turned && source == NestedScrollSource.UserInput) available else Offset.Zero
}
