package org.olcbox.app.desktop

import java.awt.image.BufferedImage
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The window's own icon. The launcher's file carries one, and the window that
 * opens from it does not take it over: with none of its own, AWT gives it
 * Java's.
 */
class DesktopWindowIconTest {

    private val art = File("../desktopApp/appIcons/WindowsIcon.ico")

    @Test fun theWindowsIconFileGivesEverySizeATitleBarATaskbarAndASwitcherAskFor() {
        val images = DesktopWindowIcon.images(art.readBytes())
        assertEquals(listOf(16, 20, 24, 32, 40, 48, 64, 128, 256), images.map { it.width })
        assertTrue(images.all { it.width == it.height })
    }

    /** Lime on a dark tile, and not an empty square that decoded without an error. */
    @Test fun everySizeIsThePictureOfTheApp() {
        val images = DesktopWindowIcon.images(art.readBytes())
        assertEquals(9, images.size)
        for (image in images) {
            val lime = image.pixels().count { (red, green, blue, alpha) -> alpha > 200 && green > 180 && green > red + 20 && blue < 140 }
            assertTrue(lime > 0, "no lime in the ${image.width} px icon")
        }
    }

    @Test fun aFileThatIsNoIconGivesNoImagesAndNoError() {
        assertEquals(emptyList(), DesktopWindowIcon.images(ByteArray(0)))
        assertEquals(emptyList(), DesktopWindowIcon.images("not an icon at all".encodeToByteArray()))
        // Cut in the middle: the sizes that are whole are kept.
        val cut = DesktopWindowIcon.images(art.readBytes().copyOf(4_000))
        assertTrue(cut.size in 1..6, "${cut.size} images of a file cut short")
    }

    @Test fun windowsAndLinuxAreGivenTheIconAndAMacIsLeftWithItsBundles() {
        assertTrue(DesktopWindowIcon.isOurs(DesktopOs.Windows))
        assertTrue(DesktopWindowIcon.isOurs(DesktopOs.Linux))
        assertEquals(false, DesktopWindowIcon.isOurs(DesktopOs.MacOS))
    }

    /** The desktop module puts its appIcons folder on the classpath, and the window reads this name there. */
    @Test fun theFileIsWhereTheWindowLooksForIt() {
        assertEquals(art.name, DesktopWindowIcon.RESOURCE)
        assertTrue("resources.srcDir(layout.projectDirectory.dir(\"appIcons\"))" in File("../desktopApp/build.gradle.kts").readText())
    }

    private data class Pixel(val red: Int, val green: Int, val blue: Int, val alpha: Int)

    private fun BufferedImage.pixels(): List<Pixel> = (0 until height).flatMap { y ->
        (0 until width).map { x ->
            val argb = getRGB(x, y)
            Pixel((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF, (argb shr 24) and 0xFF)
        }
    }
}
