package org.olcbox.app.ui.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaPath
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.skia.Bitmap
import org.olcbox.app.net.services.Services
import org.olcbox.app.ui.components.marks.Drawing
import org.olcbox.app.ui.components.marks.Mark
import org.olcbox.app.ui.components.marks.MarkTile
import org.olcbox.app.ui.components.marks.Marks
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.inLook
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The marks as they are drawn, in both looks: that each is there, and that no two are taken for one. */
@OptIn(ExperimentalTestApi::class)
class MarkPicturesTest {
    private val services = Services.all.map { it.name("ru") to Marks.ofService(it.id) }
    private val drawings = Drawing.entries.map { it.name to Mark.Drawn(it) }
    private val besides = listOf("FI" to Marks.ofCountry("FI"), "RU" to Marks.ofCountry("RU"), "🎁" to Mark.Picture("🎁")) +
        listOf("example.com", "пример.рф", "news.example.org", "shop.example.net", "abc.test", "203.0.113.7").map { it to Marks.ofSite(it) }
    private val all: List<Pair<String, Mark>> = services + drawings + besides

    @Composable
    private fun Sheet() = Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        for (row in all.chunked(ACROSS)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((name, mark) in row) Column(
                Modifier.width(80.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                MarkTile(mark)
                Text(
                    name, style = MaterialTheme.typography.bodySmall, fontSize = 10.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
                )
            }
        }
    }

    @Test fun picturesOfAllMarks() {
        val dir = renderDir() ?: return
        val rows = (all.size + ACROSS - 1) / ACROSS
        for (look in listOf(Look.Dark, Look.Light)) inLook(look) {
            File(dir, "marks-${look.stored}.png").writeBytes(renderPng(Phone("desktop", ACROSS * 86 + 26, rows * 76 + 18)) { Sheet() })
        }
    }

    /** What is misread in a path runs out of it: a line through the tile and over the row. */
    @Test fun noMarkLeavesItsSquare() {
        val drawn = all.mapNotNull { (name, mark) -> (mark as? Mark.Brand)?.let { name to it.outline } } +
            Drawing.entries.flatMap { drawing -> listOfNotNull(drawing.stroke, drawing.fill).map { drawing.name to it } }
        for ((name, path) in drawn) with(path.asSkiaPath().computeTightBounds()) {
            assertTrue(left > -0.05f && top > -0.05f && right < 24.05f && bottom < 24.05f, "$name: $this")
            assertTrue(maxOf(width, height) > 5f, "$name: $this")
        }
    }

    /** One tile of 40 dp as it stands on a card: the colours of its points, row by row. */
    private fun points(mark: Mark, fontScale: Float = 1f, language: String = "en"): IntArray =
        onPhone(Phone("desktop", 40, 40, fontScale, language), { Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer)) { MarkTile(mark) } }) { scene ->
            scene.render(2_000_000_000L).use { image ->
                val bitmap = Bitmap.makeFromImage(image)
                IntArray(bitmap.width * bitmap.height) { bitmap.getColor(it % bitmap.width, it / bitmap.width) }.also { bitmap.close() }
            }
        }

    /** How far apart two tiles are: 0 for one picture, 1 for a white one and a black one. */
    private fun between(a: IntArray, b: IntArray): Float {
        assertEquals(a.size, b.size)
        var sum = 0L
        for (at in a.indices) for (shift in intArrayOf(0, 8, 16)) sum += abs((a[at] shr shift and 0xFF) - (b[at] shr shift and 0xFF))
        return sum / (a.size * 3 * 255f)
    }

    @Test fun noTwoMarksLookTheSame() {
        for (look in listOf(Look.Dark, Look.Light)) inLook(look) {
            // The banks of two countries have one drawing: their names tell them apart.
            val tiles = all.distinctBy { it.second }.map { (name, mark) -> name to points(mark) }
            for ((name, tile) in tiles) assertTrue(tile.toSet().size > 8, "$name: nothing is drawn on its ground in the ${look.stored} look")
            val alike = tiles.indices.flatMap { a -> (a + 1 until tiles.size).map { b -> Triple(tiles[a].first, tiles[b].first, between(tiles[a].second, tiles[b].second)) } }
                .sortedBy { it.third }
            println("the most alike in the ${look.stored} look: ${alike.take(6)}")
            assertTrue(alike.first().third > ALIKE, "too much alike in the ${look.stored} look: ${alike.filter { it.third <= ALIKE }}")
        }
    }

    /** Letters and flags are pictures here: as large at any text size, and the same way round in Persian. */
    @Test fun aMarkIsTheSameWhateverTheTextSizeAndTheLanguage() {
        for (id in listOf("youtube", "disney", "max", "sber", "chatgpt")) {
            val mark = Marks.ofService(id)
            val usual = points(mark)
            assertTrue(between(usual, points(mark, fontScale = 2f)) < 0.005f, "$id at twice the text size")
            assertTrue(between(usual, points(mark, language = "fa")) < 0.005f, "$id in Persian")
        }
    }

    /** The name stands beside it: a reader that read the mark too would say "in LinkedIn". It is no text at all. */
    @Test fun aMarkSaysNothing() {
        val rows = listOf("LinkedIn" to Marks.ofService("linkedin"), "Finland" to Marks.ofCountry("FI"), "Telegram" to Marks.ofService("telegram"))
        val said = measuredOn(Phone("phone", 300, 400), { Column { for ((name, mark) in rows) Row { MarkTile(mark); Text(name) } } }) {
            laidTexts().map { it.text }
        }
        assertEquals(rows.map { it.first }, said)
    }

    private companion object {
        const val ACROSS = 12

        /** Two letters for two others on one ground are this far apart and more. */
        const val ALIKE = 0.015f
    }
}
