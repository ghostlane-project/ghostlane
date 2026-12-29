package org.olcbox.app.ui.render

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.toArgb
import org.jetbrains.skia.Bitmap
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.inLook
import org.olcbox.app.ui.theme.lookColorScheme
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every screen in the light look: pictures when somebody asks for them, and with
 * or without them, that none has kept the dark look's ground.
 */
class LightLookTest {
    private val phone = Phone("phone", 392, 850)

    private val shots: Map<String, @Composable () -> Unit> =
        LinkedHashMap<String, @Composable () -> Unit>().apply {
            putAll(Screens.all)
            put("board-connected", { BoardFixture.Home(BoardFixture.Scene(connected = true), tag = "") })
            put("board-idle", { BoardFixture.Home(BoardFixture.Scene(connected = false), tag = "") })
        }

    /** The grounds of the dark look, exactly: a part that is still painted with one of them did not follow. */
    private val darkGrounds: Set<Int> = with(lookColorScheme(dark = true)) {
        listOf(
            background, surfaceVariant, surfaceContainerLowest, surfaceContainerLow,
            surfaceContainer, surfaceContainerHigh, surfaceContainerHighest, errorContainer, primaryContainer
        ).map { it.toArgb() }.toSet()
    }

    /** What share of the picture, looking at every fourth point each way, is a dark ground. */
    private fun darkShare(screen: @Composable () -> Unit): Float = onPhone(phone, screen) { scene ->
        scene.render(2_000_000_000L).use { image ->
            val bitmap = Bitmap.makeFromImage(image)
            var dark = 0
            var all = 0
            for (x in 0 until bitmap.width step 4) for (y in 0 until bitmap.height step 4) {
                all++
                if (bitmap.getColor(x, y) in darkGrounds) dark++
            }
            bitmap.close()
            dark.toFloat() / all
        }
    }

    @Test fun noScreenKeepsTheDarkGround() {
        // The measure finds that ground where it is: without this it could pass by finding nothing.
        val inDark = inLook(Look.Dark) { darkShare(shots.getValue("settings")) }
        assertTrue(inDark > 0.5f, "the measure sees $inDark of the dark settings as dark")
        inLook(Look.Light) {
            val kept = shots.mapValues { darkShare(it.value) }.filterValues { it > 0.005f }
            assertTrue(kept.isEmpty(), "still on a dark ground: $kept")
        }
    }

    /** The scanner's square holds a camera's picture, and lime corners are drawn over it: not on a white card. */
    @Test fun theViewfinderStaysBlack() = inLook(Look.Light) {
        onPhone(phone, shots.getValue("scanner")) { scene ->
            scene.render(2_000_000_000L).use { image ->
                val bitmap = Bitmap.makeFromImage(image)
                val middle = bitmap.getColor(bitmap.width / 2, bitmap.height / 4)
                bitmap.close()
                assertEquals(0xFF000000.toInt(), middle)
            }
        }
    }

    @Test fun picturesInTheLightLook() {
        val dir = renderDir() ?: return
        inLook(Look.Light) {
            for ((name, screen) in shots) for (language in listOf("en", "ru", "fa")) {
                File(dir, "light-$name-$language.png").writeBytes(renderPng(phone.copy(language = language), screen))
            }
        }
    }
}
