package org.olcbox.app.desktop

import java.awt.Window
import java.awt.event.HierarchyEvent
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO

/**
 * The app's icon on its window: the title bar, the taskbar and the window
 * switcher show the window's own, and a window that is given none has Java's
 * cup, whatever icon the program's file carries.
 *
 * Every size comes from the file the Windows build already ships its icon in
 * ([RESOURCE], on the classpath of the desktop module on every system), where
 * the small ones are drawn for their size and not scaled down.
 */
internal object DesktopWindowIcon {

    const val RESOURCE = "WindowsIcon.ico"

    /** A Mac shows the bundle's icon in the Dock and none on the window. */
    fun isOurs(os: DesktopOs): Boolean = os == DesktopOs.Windows || os == DesktopOs.Linux

    /**
     * Gives [window] the icon once it is about to have a native window, and not
     * before: Compose clears the window's icon when it first applies what it was
     * told of the window, which is after `init`. A dialog with this window as its
     * owner shows the same icon.
     */
    fun applyOnceDisplayable(window: Window) {
        window.addHierarchyListener { event ->
            val displayabilityChanged = event.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() != 0L
            if (displayabilityChanged && window.isDisplayable && images.isNotEmpty()) window.iconImages = images
        }
    }

    internal val images: List<BufferedImage> by lazy {
        val file = runCatching { DesktopWindowIcon::class.java.getResourceAsStream("/$RESOURCE")?.use { it.readBytes() } }
        file.getOrNull()?.let(::images).orEmpty()
    }

    /**
     * The pictures in an .ico file, smallest first: a directory of sixteen bytes
     * an entry, each naming where its picture lies. Ours are PNG, which Java reads;
     * an entry it cannot read is left out.
     */
    fun images(ico: ByteArray): List<BufferedImage> {
        if (ico.size < HEADER) return emptyList()
        val file = ByteBuffer.wrap(ico).order(ByteOrder.LITTLE_ENDIAN)
        if (file.getShort(0).toInt() != 0 || file.getShort(2).toInt() != 1) return emptyList()
        return (0 until file.getShort(4).toInt()).mapNotNull { index ->
            runCatching {
                val entry = HEADER + index * ENTRY
                val length = file.getInt(entry + 8)
                val offset = file.getInt(entry + 12)
                require(offset >= 0 && length > 0 && length <= ico.size - offset)
                ImageIO.read(ByteArrayInputStream(ico, offset, length))
            }.getOrNull()
        }.sortedBy { it.width }
    }

    private const val HEADER = 6
    private const val ENTRY = 16
}
