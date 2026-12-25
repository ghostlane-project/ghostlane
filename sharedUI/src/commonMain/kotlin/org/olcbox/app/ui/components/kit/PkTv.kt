package org.olcbox.app.ui.components.kit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import org.olcbox.app.ui.theme.LocalPkPalette

/** True on a television, where every control is reached with a remote's arrows. */
val LocalTelevision = staticCompositionLocalOf { false }

/**
 * The television's focus ring for a control that draws its own feedback and so
 * never asks for the app's: Material's buttons, which only tint, and from across
 * a room that does not say what OK will press. Nothing anywhere else.
 */
fun Modifier.pkTvFocus(): Modifier = composed {
    if (!LocalTelevision.current) return@composed Modifier
    val accent = LocalPkPalette.current.accent
    var focused by remember { mutableStateOf(false) }
    Modifier
        .onFocusChanged { focused = it.hasFocus }
        .drawWithContent {
            drawContent()
            if (focused) {
                val stroke = 3.dp.toPx()
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(size.height / 2),
                    style = Stroke(stroke)
                )
            }
        }
}
