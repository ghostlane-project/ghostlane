package org.olcbox.app.ui.components.kit

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import kotlin.math.max

/**
 * The widest a page of settings grows. Past it a row's name and its value stand
 * so far apart that the eye loses the line between them.
 */
private val PAGE_MAX_WIDTH = 680.dp

/**
 * The margins of a page that scrolls: [margin] on either side, and on a tablet or
 * a wide window whatever keeps the page [PAGE_MAX_WIDTH] wide and in the middle.
 *
 * Put after `verticalScroll`, in the place of a horizontal padding: the margins
 * then scroll the page too, where a page held narrow from outside would leave a
 * hand on the empty half of an iPad pulling at nothing.
 */
fun Modifier.pkPageMargins(margin: Dp): Modifier = layout { measurable, constraints ->
    val side = if (constraints.hasBoundedWidth) {
        max(margin.roundToPx(), (constraints.maxWidth - PAGE_MAX_WIDTH.roundToPx()) / 2)
    } else {
        margin.roundToPx()
    }
    val page = measurable.measure(constraints.offset(horizontal = -2 * side))
    layout(constraints.constrainWidth(page.width + 2 * side), page.height) { page.placeRelative(side, 0) }
}
