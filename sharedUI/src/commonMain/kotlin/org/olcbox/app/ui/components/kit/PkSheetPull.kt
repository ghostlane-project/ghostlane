package org.olcbox.app.ui.components.kit

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A sheet pulled down this far goes away, however slowly it was pulled. */
private val Away = 48.dp

/** A flick closes it sooner: this far, at [FastPerSecond]. */
private val AwayByAFlick = 12.dp
private val FastPerSecond = 250.dp

/** How far a list may have scrolled before the same swipe takes the sheet: it was at its top, near enough. */
private val NearlyAtTop = 24.dp

/** The moment before the finger is lifted that says where it was going. */
private const val LAST_MOMENT_MILLIS = 100L

@Composable
internal fun rememberSheetPull(close: () -> Unit): SheetPull {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val latest by rememberUpdatedState(close)
    return remember(scope, density) { SheetPull(scope, density) { latest() } }
}

/** The sheet under this follows a finger, from its title and from the lists in it. */
internal fun Modifier.pkSheetPull(pull: SheetPull): Modifier = this
    .pointerInput(pull) { pull.watch(this) }
    .pointerInput(pull) { pull.follow(this) }
    .nestedScroll(pull)

/**
 * A sheet under a finger: it goes down with the finger, and when that is lifted it goes away or
 * comes back.
 *
 * By the app's own rule and not by Material's, which asks for the finger's speed first: a swipe
 * that had slowed down before its end had to be longer than half of the sheet, or the sheet rose
 * again. Here the way is enough ([Away]). The speed is the sheet's own over the last moment, and
 * not the finger's place in what it drags, by which Compose 1.13 finds no speed on an iPhone.
 */
internal class SheetPull(
    private val scope: CoroutineScope,
    density: Density,
    private val close: () -> Unit
) : NestedScrollConnection {
    /** How far the sheet stands below its place, in pixels. */
    var by by mutableFloatStateOf(0f)
        private set

    private val away = with(density) { Away.toPx() }
    private val awayByAFlick = with(density) { AwayByAFlick.toPx() }
    private val fast = with(density) { FastPerSecond.toPx() } / 1000
    private val nearlyAtTop = with(density) { NearlyAtTop.toPx() }

    /** Whether a finger moves things now: a wheel has no end at which the sheet could settle. */
    private var byFinger = false

    /** How far a list has scrolled to its top under this finger. */
    private var scrolled = 0f

    /** The times of this pointer event and of the one before it. */
    private var now = 0L
    private var before = 0L

    /** When the sheet stood where, since this finger came. */
    private val places = ArrayDeque<Pair<Long, Float>>()
    private var settling: Job? = null
    private var gone = false

    private fun pull(way: Float) {
        settling?.cancel()
        if (places.isEmpty()) places.addLast(before to by)
        by = (by + way).coerceAtLeast(0f)
        places.addLast(now to by)
    }

    /** Hears every press and every end of one, whoever takes what is between. */
    suspend fun watch(scope: PointerInputScope) = scope.awaitPointerEventScope {
        var pressed = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            before = now
            now = event.changes.maxOf { it.uptimeMillis }
            if (event.type == PointerEventType.Scroll) byFinger = false
            val presses = event.changes.any { it.pressed }
            if (presses && !pressed) {
                byFinger = true
                scrolled = 0f
                places.clear()
            }
            if (pressed && !presses) {
                // A frame later: what a list has still to hand over of this swipe comes before it.
                val lifted = now
                this@SheetPull.scope.launch {
                    withFrameNanos { }
                    letGo(lifted)
                }
            }
            pressed = presses
        }
    }

    /** The parts of the sheet that do not scroll by themselves. */
    suspend fun follow(scope: PointerInputScope) = scope.awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val first = awaitVerticalTouchSlopOrCancellation(down.id) { change, over ->
            if (over > 0f || by > 0f) {
                change.consume()
                pull(over)
            }
        } ?: return@awaitEachGesture
        verticalDrag(first.id) { change ->
            pull(change.positionChange().y)
            change.consume()
        }
    }

    // A sheet that was pulled goes back up before what is in it scrolls.
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!byFinger || source != NestedScrollSource.UserInput || by == 0f || available.y >= 0f) return Offset.Zero
        val taken = maxOf(available.y, -by)
        pull(taken)
        return Offset(0f, taken)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (!byFinger || source != NestedScrollSource.UserInput) return Offset.Zero
        scrolled += consumed.y.coerceAtLeast(0f)
        // A swipe that brought a list to its top ends there: the next one takes the sheet.
        if (available.y <= 0f || scrolled > nearlyAtTop) return Offset.Zero
        pull(available.y)
        return Offset(0f, available.y)
    }

    /** The end of a swipe that moved the sheet does not throw the list in it. */
    override suspend fun onPreFling(available: Velocity): Velocity = if (by > 0f) available else Velocity.Zero

    private fun letGo(lifted: Long) {
        if (by == 0f || gone) return
        val from = places.firstOrNull { lifted - it.first <= LAST_MOMENT_MILLIS }
        val speed = if (from == null) 0f else (by - from.second) / (lifted - from.first).coerceAtLeast(1)
        // Not by a finger that took it back: that one changed its mind.
        val goes = places.isNotEmpty() && speed > -fast && (by >= away || speed >= fast && by >= awayByAFlick)
        if (goes) {
            gone = true
            close()
        } else {
            settling?.cancel()
            settling = scope.launch {
                animate(by, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { value, _ -> by = value }
            }
        }
    }
}
