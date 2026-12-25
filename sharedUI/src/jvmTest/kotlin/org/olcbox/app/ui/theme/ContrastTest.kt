package org.olcbox.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertTrue

/** The small text of this app is 9 and 10 sp: it needs 4.5 to 1 on whatever it is written on. */
class ContrastTest {
    private val colors = OlcboxDarkColorScheme
    private val palette = PkPalette()

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    @Test fun theGreysCanBeReadOnThePageAndOnACard() {
        val selected = palette.accent.copy(alpha = 0.06f).compositeOver(colors.background)
        for (ground in listOf(colors.background, colors.surfaceContainer, selected)) {
            assertTrue(contrast(palette.textMuted, ground) >= 4.5f, "faint: ${contrast(palette.textMuted, ground)}")
            // And the two greys stay apart.
            assertTrue(contrast(palette.textDim, ground) >= contrast(palette.textMuted, ground) + 1f, "one grey, not two")
        }
    }

    @Test fun theErrorCanBeReadOnItsCard() {
        assertTrue(contrast(colors.onErrorContainer, colors.errorContainer) >= 4.5f)
    }
}
