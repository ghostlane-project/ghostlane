package org.olcbox.app.ui.theme

import org.jetbrains.skia.Data
import org.jetbrains.skia.Font
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.TextLine
import org.jetbrains.skia.Typeface
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.TextStyle
import org.jetbrains.skia.paragraph.TypefaceFontProvider
import org.olcbox.app.crypt.PlatformCrypto
import org.olcbox.app.util.flagOf
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class CarriedPicturesTest {
    private val root = File("..").canonicalFile
    private val carried = File(root, "desktopApp/carried")
    private val paths = listOf(CarriedPictures.FLAGS, CarriedPictures.MARKS)

    @Test fun windowsTakesTheCarriedPicturesWhateverItsFontsAre() {
        // Its emoji font has an answer for a flag, only not a flag: it is not asked.
        assertTrue(CarriedPictures.neededOn("windows") { fail("Windows was asked whether it draws flags") })
    }

    @Test fun aLinuxDesktopTakesThemOnlyWhereItHasNone() {
        assertTrue(CarriedPictures.neededOn("linux") { false })
        assertFalse(CarriedPictures.neededOn("linux") { true })
    }

    @Test fun everySystemWithPicturesOfItsOwnKeepsThem() {
        for (os in listOf("macos", "ios", "android", "unknown")) {
            assertFalse(CarriedPictures.neededOn(os) { false }, os)
        }
    }

    @Test fun aDesktopWithNoEmojiFontIsFoundToHaveNoFlags() {
        // The tests are shown the app's own fonts and no others: sharedUI/build.gradle.kts.
        // Fontconfig is what does it, and only Linux has one; a run that makes
        // pictures may add a font with flags on purpose.
        if (!System.getProperty("os.name").startsWith("Linux")) return
        if (!System.getenv("OLCBOX_RENDER_FONTS").isNullOrBlank()) return
        assertFalse(CarriedPictures.systemDrawsFlags())
    }

    @Test fun aFontDrawsFlagsWhenAColouredOneComesOutOfIt() {
        assertTrue(CarriedPictures.drawsFlags(typeface(CarriedPictures.FLAGS)), "a font of flags")
        assertFalse(CarriedPictures.drawsFlags(typeface(CarriedPictures.MARKS)), "a colour font with no flags in it")
        // The same flags with the table of their colours under the name of one this text
        // engine does not draw. The letters are joined and the font says it has colours;
        // on the screen there are none.
        val font = File(carried, CarriedPictures.FLAGS).readBytes()
        assertFalse(CarriedPictures.drawsFlags(typeface(font.withTableRenamed("COLR", "SVG "))), "a font of pictures that are not drawn")
    }

    @Test fun everyFlagTheAppPutsInFrontOfANameIsOnePicture() {
        val typeface = typeface(CarriedPictures.FLAGS)
        val codes = ('A'..'Z').flatMap { first -> ('A'..'Z').map { "$first$it" } }.filter { flagOf(it).isNotEmpty() }
        assertTrue(codes.size > 250, "only ${codes.size} codes have a flag")
        assertEquals(emptyList(), codes.filter { glyphs(typeface, flagOf(it)).size != 1 }, "codes whose flag is not one glyph")
        // The letters alone, for a pair that is nobody's flag.
        assertEquals(2, glyphs(typeface, "\uD83C\uDDFD\uD83C\uDDFD").count { it.toInt() != 0 })
    }

    // The mark that keeps two letters of a Persian word apart was dropped by a font
    // with no space in it, and the word came back in two pieces, wider than it is
    // where no flags stand behind the text.
    @Test fun aPersianWordIsAsWideWithTheFlagsBehindItAsWithout() {
        val face = File(root, "sharedUI/src/commonMain/composeResources/font/ibm_plex_sans_regular.ttf").readBytes()
        fun width(word: String, vararg families: String): Float {
            val provider = TypefaceFontProvider()
                .registerTypeface(FontMgr.default.makeFromData(Data.makeFromBytes(face)), "face")
                .registerTypeface(typeface(CarriedPictures.FLAGS), "flags")
            val fonts = FontCollection().setAssetFontManager(provider).setDefaultFontManager(FontMgr.default)
            val style = TextStyle().setFontFamilies(arrayOf(*families)).setFontSize(32f)
            return ParagraphBuilder(ParagraphStyle(), fonts).pushStyle(style).addText(word).build().layout(1000f).maxIntrinsicWidth
        }
        for (word in listOf("نصب\u200Cشده", "فهرست رمزگذاری\u200Cشده", "751 میلی\u200Cثانیه", "نه متصل")) {
            assertEquals(width(word, "face"), width(word, "face", "flags"), word)
        }
    }

    // The flags are asked before the system's own fonts and stand behind every
    // text: a digit or a letter in that file would be one of another face.
    @Test fun neitherFileHasAnythingTheTextIsWrittenIn() {
        for (path in paths) {
            val typeface = typeface(path)
            val taken = (0x21..0x22FF).filter { typeface.getUTF32Glyph(it).toInt() != 0 }.map { it.toString(16) }
            assertEquals(emptyList(), taken, path)
        }
    }

    @Test fun theFilesAreTheOnesTheScriptMade() {
        val lock = File(root, "tools/picture-fonts.lock").readLines()
        for (path in paths) {
            val file = File(carried, path)
            val sha = PlatformCrypto.sha256(file.readBytes()).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            assertTrue("$sha  ${file.name}" in lock, "${file.name} is $sha, which tools/picture-fonts.lock does not name")
            assertTrue(file.length() < 256 * 1024, "${file.name} has grown to ${file.length()} bytes")
        }
        assertEquals(paths.map { File(it).name }.sorted(), File(carried, "fonts").list()?.sorted())
    }

    @Test fun onlyThePackagesThatNeedThemTakeThem() {
        fun carriedBy(os: String) = File(root, "desktopApp/gradle/native-$os.resources.txt").readLines()
            .map { it.split(' ') }.filter { it.size == 3 && it[1] == "carried" }.map { it[2] }.distinct()
        assertEquals(paths, carriedBy("windows"))
        assertEquals(paths, carriedBy("linux"))
        assertEquals(emptyList(), carriedBy("macos"))
        // What every package takes is under commonMain: a phone's would grow too.
        val everywhere = File(root, "sharedUI/src").walk().filter { it.name in paths.map { path -> File(path).name } }
        assertEquals(emptyList(), everywhere.toList())
    }

    private fun typeface(path: String): Typeface = typeface(File(carried, path).readBytes())

    private fun typeface(font: ByteArray): Typeface =
        FontMgr.default.makeFromData(Data.makeFromBytes(font)) ?: fail("not a font")

    /** A font's list of its tables is a tag and three numbers for each, in the order of the tags. */
    private fun ByteArray.withTableRenamed(from: String, to: String): ByteArray {
        val head = 12
        val entry = 16
        val count = (this[4].toInt() and 0xFF shl 8) or (this[5].toInt() and 0xFF)
        val list = List(count) { copyOfRange(head + it * entry, head + (it + 1) * entry) }
        val renamed = list.map { if (it.decodeToString(0, 4) == from) to.encodeToByteArray() + it.copyOfRange(4, entry) else it }
        assertFalse(list.map { it.toList() } == renamed.map { it.toList() }, "no table $from")
        return copyOfRange(0, head) + renamed.sortedBy { it.decodeToString(0, 4) }.reduce(ByteArray::plus) +
            copyOfRange(head + count * entry, size)
    }

    private fun glyphs(typeface: Typeface, text: String): ShortArray =
        Font(typeface, 16f).use { font -> TextLine.make(text, font).use { it.glyphs } }
}
