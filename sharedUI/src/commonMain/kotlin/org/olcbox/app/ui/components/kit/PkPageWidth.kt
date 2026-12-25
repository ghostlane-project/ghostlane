package org.olcbox.app.ui.components.kit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import kotlin.math.max

/**
 * The app is one column, on every platform and at every size of window: this wide
 * at the most, its margins with it, and in the middle of a window wider than that.
 *
 * Wider, and a row's name and its value stand so far apart that the eye loses the
 * line between them. It is one number for the board, the bar under it, the settings
 * and the sheets, so that nothing changes its width on the way from one to another.
 */
val PK_COLUMN_WIDTH = 640.dp

/**
 * The column's margins, in the place of a horizontal padding of [margin]: that much
 * on either side inside the column, and in a wide window the empty sides besides.
 *
 * Put after `verticalScroll`, so that the sides scroll the page too. A page held
 * narrow from outside would leave a wheel or a finger on the empty part of a wide
 * window pulling at nothing.
 *
 * [widest] is for a page of words set in the middle, which are read in shorter
 * lines than a list is: it is held to less than the column, never to more.
 */
fun Modifier.pkPageMargins(margin: Dp, widest: Dp = PK_COLUMN_WIDTH): Modifier = layout { measurable, constraints ->
    val side = if (constraints.hasBoundedWidth) {
        margin.roundToPx() + max(0, (constraints.maxWidth - widest.roundToPx()) / 2)
    } else {
        margin.roundToPx()
    }
    val page = measurable.measure(constraints.offset(horizontal = -2 * side))
    layout(constraints.constrainWidth(page.width + 2 * side), page.height) { page.placeRelative(side, 0) }
}

/**
 * A page that is a lazy list: as wide as the window, with the column's margins
 * inside it, for the same reason as [pkPageMargins]. [above] and [below] are the
 * room before its first line and after its last.
 */
@Composable
fun PkPageList(
    margin: Dp,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    above: Dp = 0.dp,
    below: Dp = 0.dp,
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: LazyListScope.() -> Unit
) {
    BoxWithConstraints(modifier) {
        val side = margin + ((maxWidth - PK_COLUMN_WIDTH) / 2).coerceAtLeast(0.dp)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(start = side, top = above, end = side, bottom = below),
            verticalArrangement = verticalArrangement,
            content = content
        )
    }
}
