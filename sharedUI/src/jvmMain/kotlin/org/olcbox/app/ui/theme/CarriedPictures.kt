@file:OptIn(InternalComposeUiApi::class)

package org.olcbox.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.PlatformTypefacesLoader
import androidx.compose.ui.text.font.createPlatformFontFamilyResolver
import androidx.compose.ui.text.font.platformTypefacesLoader
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.platform.FontLoadResult
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.Paint
import org.jetbrains.skia.TextLine
import org.jetbrains.skia.Typeface
import org.olcbox.app.update.currentUpdatePlatform
import org.olcbox.app.util.flagOf
import kotlin.math.ceil
import org.jetbrains.skia.Color as SkColor
import org.jetbrains.skia.Font as SkFont
import org.jetbrains.skia.FontStyle as SkFontStyle

/**
 * The pictures the app brings along for a desktop whose own fonts have none: the
 * flags, and the few signs people put in front of a server's name.
 *
 * Windows' emoji font has no flags and answers for one with the two letters of
 * its code. A Linux desktop has whatever fonts its owner installed, and with no
 * emoji font among them every picture is an empty box. The packages of those two
 * carry both files (`desktopApp/carried`, made by `tools/picture-fonts.sh`); a
 * Mac draws all of it itself, and its package has neither.
 */
internal object CarriedPictures {
    /** Every flag, and nothing else: asked before the system's own fonts. */
    const val FLAGS = "fonts/ghostlane-flags.ttf"

    /** The usual signs: asked after all of the system's own fonts. */
    const val MARKS = "fonts/ghostlane-marks.ttf"

    /** Whether the text on a desktop of [os] is drawn with the carried pictures to hand. */
    fun neededOn(os: String, systemDrawsFlags: () -> Boolean): Boolean = when (os) {
        "windows" -> true
        "linux" -> !systemDrawsFlags()
        else -> false
    }

    /**
     * Whether the font this system answers with for a flag draws one. The question
     * is the one the text engine asks when it meets a flag, so the answer is the
     * font it would take.
     */
    fun systemDrawsFlags(): Boolean = FontMgr.default
        .matchFamilyStyleCharacter(null, SkFontStyle.NORMAL, arrayOf(EMOJI_LOCALE), FLAG.codePointAt(0))
        ?.use(::drawsFlags) ?: false

    /**
     * Whether [typeface] draws a flag: the pair of letters joined into a single
     * glyph, and a picture of it with a colour in it.
     *
     * Drawn and looked at, not read off the tables the font has. There are fonts
     * that keep their pictures in a table this text engine does not draw (`SVG `
     * is one), and a flag of theirs is an outline or nothing at all.
     */
    fun drawsFlags(typeface: Typeface): Boolean = SkFont(typeface, FLAG_SIZE).use { font ->
        TextLine.make(FLAG, font).use { line -> line.glyphs.size == 1 && line.hasColour() }
    }

    private fun TextLine.hasColour(): Boolean = Bitmap().use { bitmap ->
        bitmap.allocN32Pixels(ceil(width).toInt().coerceAtLeast(1), ceil(height).toInt().coerceAtLeast(1))
        bitmap.erase(SkColor.WHITE)
        Canvas(bitmap).use { canvas -> Paint().use { canvas.drawTextLine(this, 0f, -ascent, it) } }
        (0 until bitmap.height).any { y ->
            (0 until bitmap.width).any { x ->
                val pixel = bitmap.getColor(x, y)
                val parts = listOf(SkColor.getR(pixel), SkColor.getG(pixel), SkColor.getB(pixel))
                parts.max() - parts.min() > COLOURED
            }
        }
    }

    /** The carried file at [path], or null in a package that has none. */
    fun font(path: String): Font? = CarriedPictures::class.java.classLoader.getResourceAsStream(path)
        ?.use { it.readBytes() }
        ?.let { Font(identity = path, data = it) }

    /** "A script of pictures", as a language: what the text engine asks for an emoji in. */
    private const val EMOJI_LOCALE = "und-Zsye"

    /** The flag the question is asked about: two of its three stripes are in a colour. */
    private val FLAG = flagOf("DE")
    private const val FLAG_SIZE = 16f

    /** How far apart the parts of a colour are in what is no grey, of 255. */
    private const val COLOURED = 64
}

/**
 * [content] with the carried pictures behind every text in it, where the system
 * needs them.
 *
 * Behind every text and not at the places a flag was thought of: a name with a
 * flag in it reaches a card, a button, the status strip, a field and a dialog, and
 * each new place would have to remember. A dialog and a menu are windows of their
 * own and are given this with the rest of what surrounds them.
 */
@Composable
internal fun WithCarriedPictures(content: @Composable () -> Unit) {
    val system = LocalFontFamilyResolver.current
    val resolver = remember(system) { if (needed) system.withCarriedPictures() else system }
    CompositionLocalProvider(LocalFontFamilyResolver provides resolver, content = content)
}

/** Asked once: the fonts of a system do not change under a running app. */
private val needed: Boolean by lazy {
    CarriedPictures.neededOn(currentUpdatePlatform().os, CarriedPictures::systemDrawsFlags)
}

private fun FontFamily.Resolver.withCarriedPictures(): FontFamily.Resolver {
    val system = platformTypefacesLoader() ?: return this
    // A theme inside a theme.
    if (system is PicturesBehindTheText) return this
    val flags = CarriedPictures.font(CarriedPictures.FLAGS) ?: return this
    return createPlatformFontFamilyResolver(PicturesBehindTheText(system, flags, CarriedPictures.font(CarriedPictures.MARKS)))
}

/**
 * The window's own fonts, with [flags] named second for every text and [marks] last.
 *
 * Compose takes one font for a text and leaves the letters that font does not
 * have to the system. The text engine under it takes a list, and looks for a
 * letter in each font of the list before it asks the system: a flag has to be in
 * that list, since Windows has an answer for it, only not a flag. The list is
 * reached through this seam alone, which Compose keeps for its own modules: a
 * release that moves it stops this file from compiling, and FlagPicturesTest
 * says whether what replaced it still draws a flag.
 *
 * [marks] is loaded and never named. A font that is known to the window and
 * asked for by nobody is where the engine looks when the system has nothing.
 */
private class PicturesBehindTheText(
    private val system: PlatformTypefacesLoader,
    flags: Font,
    marks: Font?
) : PlatformTypefacesLoader by system {
    private val flagNames = (system.loadBlocking(flags) as FontLoadResult).aliases

    init {
        marks?.let(system::loadBlocking)
    }

    // The same font asked for here and of [system] is two different answers.
    override val cacheKey: Any get() = this

    override fun loadBlocking(font: Font): Any? = system.loadBlocking(font).withFlags()

    override suspend fun awaitLoad(font: Font): Any? = system.awaitLoad(font).withFlags()

    override fun loadPlatformTypes(fontFamily: FontFamily, fontWeight: FontWeight, fontStyle: FontStyle): Any =
        system.loadPlatformTypes(fontFamily, fontWeight, fontStyle).withFlags() ?: error("no font for $fontFamily")

    private fun Any?.withFlags(): Any? =
        if (this is FontLoadResult) FontLoadResult(typeface, aliases + flagNames) else this
}
