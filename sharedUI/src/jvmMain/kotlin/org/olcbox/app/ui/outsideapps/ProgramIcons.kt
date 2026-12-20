package org.olcbox.app.ui.outsideapps

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.swing.Icon
import javax.swing.filechooser.FileSystemView
import org.olcbox.app.vpn.OutsideAppPath

/**
 * The shell's own icon of a program, as a picture the screen can draw. Read off the UI thread
 * (the shell may take a moment for a file on a network drive), kept for the next time the row is
 * shown, and absent (not an error) for a file the shell has no icon for: the row then draws its
 * neutral placeholder.
 */
object ProgramIcons {
    /** The picture is this many pixels square, large enough for a high-density screen. */
    private const val SIZE = 48

    private const val LIMIT = 400

    /** Recently used last; a miss is kept too, so a file with no icon is not asked again at every redraw. */
    private val cache = object : LinkedHashMap<String, ImageBitmap?>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap?>?): Boolean = size > LIMIT
    }

    /** What is already known of [path]: the picture, null for none, and [Known.No] before it was asked. */
    @Synchronized
    fun known(path: String): Known {
        val key = OutsideAppPath.key(path)
        return if (cache.containsKey(key)) Known.Yes(cache[key]) else Known.No
    }

    sealed interface Known {
        data object No : Known
        data class Yes(val icon: ImageBitmap?) : Known
    }

    /** The icon of [path], read once. Null when the shell has none. */
    suspend fun load(path: String): ImageBitmap? {
        (known(path) as? Known.Yes)?.let { return it.icon }
        val icon = withContext(Dispatchers.IO) { runCatching { read(File(path)) }.getOrNull() }
        synchronized(this) { cache[OutsideAppPath.key(path)] = icon }
        return icon
    }

    private fun read(file: File): ImageBitmap? {
        val view = FileSystemView.getFileSystemView()
        // The sized call is the newer one; an older runtime has only the plain one, whose icon is
        // smaller and is scaled up.
        val icon: Icon = runCatching { view.getSystemIcon(file, SIZE, SIZE) }.getOrNull() ?: view.getSystemIcon(file) ?: return null
        if (icon.iconWidth <= 0 || icon.iconHeight <= 0) return null
        val image = BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val scale = minOf(SIZE.toDouble() / icon.iconWidth, SIZE.toDouble() / icon.iconHeight)
            graphics.translate((SIZE - icon.iconWidth * scale) / 2, (SIZE - icon.iconHeight * scale) / 2)
            graphics.scale(scale, scale)
            icon.paintIcon(null, graphics, 0, 0)
        } finally {
            graphics.dispose()
        }
        return image.toComposeImageBitmap()
    }
}
