package org.olcbox.app.ui.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import org.olcbox.app.util.flagOf
import org.olcbox.app.util.leadingEmojiEnd
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A flag is a flag on a desktop whose own fonts have none.
 *
 * Seen on Windows: a server's flag was its two letters, nearly black on the
 * nearly black card, because the emoji font of Windows has no flags. The machine
 * these tests run on is shown the app's fonts and no others, which is a Linux
 * desktop with no emoji font: it stands for both.
 *
 * Read off the picture. What a text says is the same with and without a font to
 * draw it; whether there is any colour where the flag should be is not.
 */
@OptIn(ExperimentalTestApi::class)
class FlagPicturesTest {
    private val phone = Phone("iphone", 393, 852)

    private val scenes = mapOf(
        // Names that bring no flag, only a country's code.
        "codes" to BoardFixture.Scene(connected = false, seats = false),
        // Names that open with their own.
        "flags" to BoardFixture.Scene(
            connected = false,
            selectedId = BoardFixture.FLAGGED,
            folded = setOf(BoardFixture.OUR_LIST)
        )
    )

    @Test fun everyFlagAndSignInFrontOfANameIsAPictureOnTheBoard() {
        for (language in listOf("en", "fa")) for ((name, scene) in scenes) {
            val seen = measuredOn(phone.copy(language = language), { BoardFixture.Home(scene) }) {
                val picture = screen()
                laidTexts()
                    .filter { it.text.isNotEmpty() && leadingEmojiEnd(it.text) == it.text.length }
                    .filter { it.shownWhole() }
                    .map { it.text to it.colouredShare(picture) }
            }
            assertTrue(seen.size >= 3, "$name in $language: only ${seen.map { it.first }} in front of the names")
            if (name == "codes") assertTrue(seen.any { it.first == "⚡" }, "$language: no card for the fastest of a list")
            val dull = seen.filter { it.second < COLOURED }
            assertTrue(dull.isEmpty(), "$name in $language: no picture where one should be: $dull")
        }
    }

    @Test fun aFlagInsideAnyTextIsAPicture() {
        val name = "Frankfurt ${flagOf("DE")} 7"
        val without = "Frankfurt 7"
        for (language in listOf("en", "fa")) {
            val shares = measuredOn(phone.copy(language = language), {
                OnTheGround {
                    val type = MaterialTheme.typography
                    // The three faces of the theme, the tracked capitals of the
                    // status strip among them: tracking is what can keep two
                    // letters from being joined.
                    for (style in listOf(type.titleMedium, type.bodyMedium, type.labelMedium)) {
                        Text(name, style = style)
                        Text(without, style = style)
                    }
                    BasicTextField(name, onValueChange = {}, textStyle = type.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface))
                }
            }) {
                val picture = screen()
                // A field's words are its layout's: it has no text of its own to show.
                laidTexts().map { it.layout.layoutInput.text.text to it.colouredShare(picture) }
            }
            assertEquals(4, shares.count { flagOf("DE") in it.first }, "$language: $shares")
            for ((text, share) in shares) {
                if (flagOf("DE") in text) assertTrue(share > 0.02f, "$language: no flag in \"$text\": $share")
                else assertEquals(0f, share, "$language: colour in \"$text\"")
            }
        }
    }

    // A dialog, a menu and a sheet are windows of their own, with fonts of their own.
    @Test fun aFlagInADialogIsAPictureToo() {
        val share = measuredOn(phone, { OnTheGround { Dialog(onDismissRequest = {}) { Text(flagOf("DE"), fontSize = 20.sp) } } }) {
            val picture = screen()
            laidTexts().single().colouredShare(picture)
        }
        assertTrue(share > COLOURED, "$share")
    }

    // A flag of a part of a country is one base and a run of tags, not a pair of letters.
    @Test fun aPartOfACountryHasItsFlagAndACodeWithoutOneIsStillLegible() {
        fun part(tags: String) = "\uD83C\uDFF4" + tags.map { "\uDB40" + ('\uDC00' + it.code) }.joinToString("") + "\uDB40\uDC7F"
        val texts = listOf(part("gbeng"), part("gbsct"), part("gbwls"), "\uD83C\uDDFD\uD83C\uDDFD")
        val shown = measuredOn(phone, { OnTheGround { texts.forEach { Text(it, fontSize = 20.sp) } } }) {
            val picture = screen()
            laidTexts().map { Triple(it.text, it.colouredShare(picture), it.layout.size.width / RENDER_DENSITY) }
        }
        assertEquals(texts, shown.map { it.first })
        for ((text, share, width) in shown.take(3)) {
            assertTrue(share > 0.1f, "$text: $share")
            assertTrue(width < 30f, "$text is $width wide: more than one picture")
        }
        // Nobody's flag: its two letters, as every phone draws them, and not two empty boxes.
        assertTrue(shown.last().second > COLOURED, "the letters of a code with no flag: ${shown.last()}")
    }

    // Twemoji is drawn for a white page. The first stripe of this flag is black, and
    // on a near-black card a flag of two stripes is another country's.
    @Test fun theBlackOfAFlagIsToldFromTheGround() {
        val stripes = measuredOn(phone, { OnTheGround { Text(flagOf("DE"), fontSize = 40.sp) } }) {
            val picture = screen()
            val box = laidTexts().single().node.place()
            val ground = picture[picture.width - 1, picture.height - 1].luminance()
            val middle = box.center.x.toInt()
            (box.top.toInt() until box.bottom.toInt()).count { y ->
                (picture[middle, y].luminance() + 0.05f) / (ground + 0.05f) > LEAST_CONTRAST
            } / (40 * RENDER_DENSITY)
        }
        // A flag is 26 of the 36 units its picture is drawn in, two thirds of them red and gold.
        assertTrue(stripes > 0.65f, "$stripes of the letter's height is flag")
    }

    // A shield and a cloud are letters of a text until the selector follows them, and
    // a name writes them with it. Some are grey, so it is not a colour that is looked
    // for: each has to be something else than the empty box of a sign no font has.
    @Test fun aSignThatIsALetterByDefaultIsAPictureWhereANameAsksForOne() {
        val signs = LETTERS_BY_DEFAULT.map { "$it\uFE0F" }
        val shapes = measuredOn(phone, { OnTheGround { (listOf(NO_FONT_HAS_IT) + signs).forEach { Text(it, fontSize = 20.sp) } } }) {
            val picture = screen()
            laidTexts().associate { it.text to it.shape(picture) }
        }
        assertEquals(signs.size + 1, shapes.size)
        val emptyBox = shapes.getValue(NO_FONT_HAS_IT)
        assertTrue(emptyBox.any { it }, "nothing at all where no font has a sign")
        assertEquals(emptyList(), signs.filter { shapes[it] == emptyBox }, "signs that are an empty box")
    }

    // No font here has this one. What is left is an empty box, and it can be seen.
    @Test fun aSignNoFontHasIsNotBlackOnBlack() {
        val faint = measuredOn(phone, { OnTheGround { Text(NO_FONT_HAS_IT) } }) {
            assertEquals(listOf(NO_FONT_HAS_IT), laidTexts().map { it.text })
            faintTexts()
        }
        assertTrue(faint.isEmpty(), "$faint")
    }

    @Test fun aFlagMakesNoLineTaller() {
        val name = "Frankfurt"
        val heights = measuredOn(phone, {
            OnTheGround {
                val type = MaterialTheme.typography
                for (style in listOf(type.titleMedium, type.bodyMedium, type.labelMedium)) {
                    // A line whose height nobody set is as tall as the tallest font on it.
                    val free = TextStyle(fontFamily = style.fontFamily, fontSize = 15.sp)
                    Text(name, style = free)
                    Text("$name ${flagOf("DE")}", style = free)
                }
            }
        }) { laidTexts().map { it.layout.size.height } }
        assertEquals(6, heights.size)
        for ((plain, flagged) in heights.chunked(2).map { it[0] to it[1] }) assertEquals(plain, flagged)
    }

    /** The same boards, and the pictures alone, for a person to look at: written only when `OLCBOX_RENDER_DIR` names a directory. */
    @Test fun theBoardsToLookAt() {
        val dir = renderDir() ?: return
        for (language in listOf("en", "fa")) for ((name, scene) in scenes) {
            val shaped = phone.copy(language = language)
            File(dir, "flag-pictures-$name-${shaped.label}.png").writeBytes(renderPng(shaped) { BoardFixture.Home(scene) })
        }
        val codes = ('A'..'Z').flatMap { first -> ('A'..'Z').map { "$first$it" } }
        val all = codes.map(::flagOf).filter { it.isNotEmpty() }.joinToString(" ")
        File(dir, "flag-pictures-all.png").writeBytes(renderPng(phone) { OnTheGround { Text(all, fontSize = 18.sp) } })
        val marks = "⚡🔥🚀⭐🌟✨💎👑🏆🎯🌐🌍🌎🌏🌊🌈🌙🏠🏢🏁🚩🔒🔐🔑🔰✅❌⛔🚫❗❓🟢🟡🟠🔴🔵🟣⚪💚💙💛💜🎮🎬🎵📺📱💻📡📶🔋🔌" +
            "📢🔔💬📌🎁💰💳📅📊📈🆓🆕🆙🔝💯⏰⏳⌛🔄🔗🤖👤👥👍👋🐢🐇🦅🦊🐼🧪" + LETTERS_BY_DEFAULT.joinToString("") { "$it\uFE0F" }
        File(dir, "flag-pictures-marks.png").writeBytes(renderPng(phone) { OnTheGround { Text(marks, fontSize = 22.sp) } })
    }

    @Composable
    private fun OnTheGround(content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
    }

    /** The whole scene: a dialog is a root of its own. */
    private fun DesktopComposeUiTest.screen(): PixelMap = captureToImage().toPixelMap()

    private fun LaidText.shownWhole(): Boolean {
        val whole = node.place()
        val shown = node.boundsInRoot
        return shown.width >= whole.width - 1f && shown.height >= whole.height - 1f
    }

    /**
     * How much of a text's box is in a colour: neither the ground nor anything
     * the theme writes a name in, both of which are greys.
     */
    private fun LaidText.colouredShare(picture: PixelMap): Float {
        val coloured = pixels(picture).map { pixel ->
            val strongest = max(pixel.red, max(pixel.green, pixel.blue))
            val weakest = min(pixel.red, min(pixel.green, pixel.blue))
            strongest - weakest > 0.3f
        }
        return if (coloured.isEmpty()) 0f else coloured.count { it }.toFloat() / coloured.size
    }

    /** Which pixels of a text's box are told from the ground, in a colour or in a grey. */
    private fun LaidText.shape(picture: PixelMap): List<Boolean> {
        val ground = picture[picture.width - 1, picture.height - 1].luminance()
        return pixels(picture).map { (it.luminance() + 0.05f) / (ground + 0.05f) > LEAST_CONTRAST }
    }

    private fun LaidText.pixels(picture: PixelMap): List<Color> = buildList {
        val box = node.place()
        for (y in max(0, floor(box.top).toInt()) until min(picture.height, ceil(box.bottom).toInt())) {
            for (x in max(0, floor(box.left).toInt()) until min(picture.width, ceil(box.right).toInt())) {
                add(picture[x, y])
            }
        }
    }

    private companion object {
        /** The least of its box a flag colours. White is not a colour here, and half of some flags is white. */
        const val COLOURED = 0.12f

        /** A sign that is in neither carried font, nor in the fonts the tests are shown. */
        const val NO_FONT_HAS_IT = "\uD83E\uDDA9"

        /** The carried signs that are letters of a text by default, without the selector that makes pictures of them. */
        val LETTERS_BY_DEFAULT = listOf(
            "\uD83D\uDEE1", "❤", "☁", "☀", "❄", "✈", "⚙", "⚠", "✔", "➡", "▶", "♾", "♻", "☢", "☣", "☠", "⚔", "⚜",
            "\uD83D\uDDA5", "\uD83D\uDEF0", "\uD83D\uDDDD", "\uD83C\uDF96", "\uD83D\uDD4A", "\uD83C\uDFDD", "\uD83C\uDFD6", "\uD83C\uDFD4"
        )
    }
}
