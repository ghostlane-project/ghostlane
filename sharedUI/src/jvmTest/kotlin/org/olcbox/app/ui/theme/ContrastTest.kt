package org.olcbox.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.olcbox.app.ui.components.kit.PK_FOCUS_INNER
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The small text of this app is 9 and 10 sp: it needs 4.5 to 1 on whatever it is
 * written on, in either look.
 */
class ContrastTest {
    private class Lit(val name: String, val colors: ColorScheme, val palette: PkPalette) {
        /** The page, a card, and the two ways a card says it is the chosen one. */
        val grounds: List<Pair<String, Color>> = listOf(
            "the page" to colors.background,
            "a card" to colors.surfaceContainer,
            "a chosen card" to palette.accent.copy(alpha = 0.06f).compositeOver(colors.background),
            "a chosen setting" to colors.secondaryContainer
        )

        /** The top of a screen, where the page's glow is strongest (pkScreenBackground). */
        val glow: Color = colors.primary.copy(alpha = 0.10f).compositeOver(colors.background)
    }

    private val looks = listOf(false, true).map { dark ->
        Lit(if (dark) "dark" else "light", lookColorScheme(dark), lookPalette(dark))
    }

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun assertReads(said: String, text: Color, ground: Color, least: Float = 4.5f) =
        assertTrue(contrast(text, ground) >= least, "$said: ${contrast(text, ground)}, not $least")

    @Test fun theGreysCanBeReadAndStayApart() {
        for (look in looks) for ((where, ground) in look.grounds + ("the glow" to look.glow)) {
            assertReads("${look.name} faint grey on $where", look.palette.textMuted, ground)
            assertTrue(
                contrast(look.palette.textDim, ground) >= contrast(look.palette.textMuted, ground) + 1f,
                "${look.name}: one grey, not two, on $where"
            )
        }
    }

    @Test fun theWordsOfEveryColourCanBeRead() {
        for (look in looks) {
            val palette = look.palette
            val words = listOf(
                "accent" to palette.accent,
                "accent2" to palette.accent2,
                "success" to palette.success,
                "warning" to palette.warning,
                "danger" to palette.danger,
                "link" to palette.link,
                "the page's words" to look.colors.onSurface,
                "the second words" to look.colors.onSurfaceVariant
            )
            for ((where, ground) in look.grounds) for ((what, colour) in words) {
                assertReads("${look.name} $what on $where", colour, ground)
            }
        }
    }

    /** The board's marked filter is written in the accent on a wash of it, and so is the badge of the server in use. */
    @Test fun theAccentCanBeReadOnAWashOfItself() {
        for (look in looks) for ((where, ground) in look.grounds) {
            val palette = look.palette
            assertReads("${look.name} filter on $where", palette.accent, palette.accentSoft.compositeOver(ground))
            assertReads("${look.name} badge on $where", palette.accent, palette.accent.copy(alpha = 0.14f).compositeOver(ground))
        }
    }

    @Test fun theWordsOfTheButtonsAndOfAnErrorCanBeRead() {
        for (look in looks) {
            assertReads("${look.name} lime button", look.colors.onTertiary, look.palette.accentFill)
            // The stop button's words and an error's are the same pair.
            assertReads("${look.name} stop button", look.colors.onErrorContainer, look.colors.errorContainer)
            assertReads("${look.name} filled button", look.colors.onPrimary, look.colors.primary, least = 3.5f)
        }
    }

    /** A ring is not read, it is seen: 3 to 1 is what that takes. */
    @Test fun theFocusRingIsSeenOnBothGroundsAndOnTheLimeButton() {
        for (look in looks) {
            for ((where, ground) in look.grounds) {
                assertReads("${look.name} ring on $where", look.palette.accent, ground, least = 3f)
            }
            // On the lime button the ring or the dark line inside it does the telling.
            val button = look.palette.accentFill
            assertTrue(
                maxOf(contrast(look.palette.accent, button), contrast(PK_FOCUS_INNER, button)) >= 3f,
                "${look.name}: no ring on the lime button"
            )
        }
    }
}
