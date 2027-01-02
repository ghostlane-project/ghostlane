package org.olcbox.app.ui.components.marks

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.olcbox.app.ui.theme.lookIsDark

/**
 * [mark] on a rounded ground.
 *
 * All of it is a drawing, letters too. So it is as large as it is asked to be at any text size, and it says
 * nothing to a screen reader: the name stands beside it.
 */
@Composable
fun MarkTile(mark: Mark, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(size * CORNER)
    val grounds = when (mark) {
        is Mark.Inked -> mark.ground
        is Mark.Picture -> listOf(MaterialTheme.colorScheme.surfaceContainerHighest)
    }
    val brush = if (grounds.size == 1) SolidColor(grounds.single()) else Brush.linearGradient(grounds, BOTTOM_LEFT, TOP_RIGHT)
    Box(
        modifier
            .size(size)
            .background(brush, shape)
            .then(edgeOf(grounds)?.let { Modifier.border(1.dp, it, shape) } ?: Modifier),
        contentAlignment = Alignment.Center
    ) {
        when (mark) {
            is Mark.Brand -> Spacer(
                Modifier.size(size * if (mark.isWide) WIDE_SHARE else SHARE).drawBehind {
                    onSquareOf24 { drawPath(mark.outline, mark.ink) }
                }
            )
            is Mark.Drawn -> Spacer(
                Modifier.size(size * DRAWN_SHARE).drawBehind {
                    onSquareOf24 {
                        drawPath(mark.drawing.stroke, mark.ink, style = LINE)
                        mark.drawing.fill?.let { drawPath(it, mark.ink) }
                    }
                }
            )
            is Mark.Letters -> DrawnText(mark.text, size * if (mark.text.length > 2) SMALL_LETTERS else LETTERS, mark.ink)
            is Mark.Picture -> DrawnText(mark.text, size * PICTURE, MaterialTheme.colorScheme.onSurface)
        }
    }
}

/** Letters as a drawing in the middle of the tile. As a text they would be one more text of the screen. */
@Composable
private fun DrawnText(text: String, height: Dp, ink: Color) {
    val measurer = rememberTextMeasurer(cacheSize = 1)
    val font = MaterialTheme.typography.bodyLarge.fontFamily
    Spacer(
        Modifier.fillMaxSize().drawWithCache {
            val style = TextStyle(
                color = ink, fontSize = height.toSp(), fontWeight = FontWeight.SemiBold, fontFamily = font,
                // Not the screen's: in a Persian one `D+` would be `+D`.
                textDirection = TextDirection.Ltr
            )
            val laid = measurer.measure(text, style, softWrap = false, maxLines = 1)
            val corner = Offset((size.width - laid.size.width) / 2f, (size.height - laid.size.height) / 2f)
            onDrawBehind { drawText(laid, topLeft = corner) }
        }
    )
}

/** A tile as dark as the page, or as pale as it, has a thin line round it: without one it has no shape. */
@Composable
private fun edgeOf(grounds: List<Color>): Color? = when {
    lookIsDark() -> Color.White.copy(alpha = 0.18f).takeIf { grounds.all { it.luminance() < 0.04f } }
    else -> Color.Black.copy(alpha = 0.14f).takeIf { grounds.all { it.luminance() > 0.75f } }
}

private fun DrawScope.onSquareOf24(draw: DrawScope.() -> Unit) =
    withTransform({ scale(size.width / 24f, size.height / 24f, Offset.Zero) }, draw)

private const val CORNER = 0.3f
private const val SHARE = 0.56f
private const val WIDE_SHARE = 0.72f

/** A little more than a brand's: our drawings keep a margin inside their square. */
private const val DRAWN_SHARE = 0.6f
private const val LETTERS = 0.42f
private const val SMALL_LETTERS = 0.3f
private const val PICTURE = 0.56f

private val LINE = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
private val BOTTOM_LEFT = Offset(0f, Float.POSITIVE_INFINITY)
private val TOP_RIGHT = Offset(Float.POSITIVE_INFINITY, 0f)
