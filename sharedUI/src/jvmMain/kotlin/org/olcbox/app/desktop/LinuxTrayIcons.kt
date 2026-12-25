package org.olcbox.app.desktop

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/** The sizes panels ask for: 16 and 22 in a thin panel, 48 on a doubled screen. */
val LINUX_TRAY_ICON_SIZES = listOf(16, 22, 24, 32, 48)

/** How many times larger than asked for a picture is drawn before it is averaged down. */
private const val OVERSAMPLE = 8

/** [painter] at each of [sizes], for [TrayState.icons]. */
fun trayIcons(painter: Painter, sizes: List<Int> = LINUX_TRAY_ICON_SIZES): List<TrayIcon> = sizes.map { size ->
    // Drawn large and averaged down: the app's icon is a 512 px bitmap, and one
    // pass from that to 16 px skips most of it and leaves ragged edges.
    val side = size * OVERSAMPLE
    val bitmap = ImageBitmap(side, side)
    CanvasDrawScope().draw(
        Density(1f),
        LayoutDirection.Ltr,
        Canvas(bitmap),
        Size(side.toFloat(), side.toFloat())
    ) {
        with(painter) { draw(this@draw.size) }
    }
    val large = IntArray(side * side)
    bitmap.readPixels(large)
    TrayIcon(size, size, averageDown(large, size, OVERSAMPLE))
}

/**
 * [source], `(size * factor)` square and not premultiplied, as a `size` square.
 * Colours count by their alpha: a clear pixel has no colour to mix in.
 */
internal fun averageDown(source: IntArray, size: Int, factor: Int): IntArray {
    val side = size * factor
    return IntArray(size * size) { index ->
        var alpha = 0
        var red = 0
        var green = 0
        var blue = 0
        for (y in 0 until factor) {
            for (x in 0 until factor) {
                val pixel = source[(index / size * factor + y) * side + index % size * factor + x]
                val a = pixel ushr 24
                alpha += a
                red += (pixel shr 16 and 0xFF) * a
                green += (pixel shr 8 and 0xFF) * a
                blue += (pixel and 0xFF) * a
            }
        }
        if (alpha == 0) {
            0
        } else {
            (alpha / (factor * factor) shl 24) or (red / alpha shl 16) or (green / alpha shl 8) or (blue / alpha)
        }
    }
}
