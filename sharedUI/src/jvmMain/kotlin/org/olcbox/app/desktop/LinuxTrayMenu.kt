package org.olcbox.app.desktop

import org.freedesktop.dbus.types.Variant

/**
 * What the Linux tray shows, and the parts of it that need no bus: the pixels
 * in the order the panel reads them and the menu with its revision.
 */

/**
 * One size of the tray icon: [argb] holds `width * height` pixels, row by row,
 * each `0xAARRGGBB` and not premultiplied, as `BufferedImage.getRGB` gives them.
 */
class TrayIcon(val width: Int, val height: Int, val argb: IntArray) {
    init {
        require(width > 0 && height > 0 && argb.size == width * height) { "not a ${width}x$height picture" }
    }

    // By content: the caller renders the icon again for every state, and an
    // unchanged picture must not be announced as a new one.
    override fun equals(other: Any?): Boolean =
        other is TrayIcon && other.width == width && other.height == height && other.argb.contentEquals(argb)

    override fun hashCode(): Int = 31 * (31 * width + height) + argb.contentHashCode()
}

/** A row of the menu. [id] is the caller's own, above zero and used once; zero is the menu itself. */
data class TrayMenuRow(
    val id: Int,
    val text: String = "",
    val enabled: Boolean = true,
    val separator: Boolean = false
)

/**
 * Everything the tray says. [tooltip] is the line under [title], so it does not
 * repeat the name. [rightToLeft] is for a language written that way.
 */
data class TrayState(
    val title: String,
    val tooltip: String,
    val icons: List<TrayIcon>,
    val menu: List<TrayMenuRow>,
    val rightToLeft: Boolean = false
)

/** The bytes of an IconPixmap: ARGB32 in network byte order, so alpha comes first. */
internal fun argbNetworkOrder(argb: IntArray): ByteArray {
    val bytes = ByteArray(argb.size * 4)
    argb.forEachIndexed { index, pixel ->
        bytes[index * 4] = (pixel ushr 24).toByte()
        bytes[index * 4 + 1] = (pixel ushr 16).toByte()
        bytes[index * 4 + 2] = (pixel ushr 8).toByte()
        bytes[index * 4 + 3] = pixel.toByte()
    }
    return bytes
}

/** What a new list of rows means for a panel that has read the old one. */
internal sealed interface TrayMenuChange {
    data object None : TrayMenuChange

    /** Rows came, went or moved: the panel reads the menu again. */
    data class Layout(val revision: Int) : TrayMenuChange

    /** The same rows with other words or another state. */
    data class Rows(val changed: List<TrayMenuRow>) : TrayMenuChange
}

/** The menu a panel reads over the bus, from the thread of the bus and from ours. */
internal class TrayMenuModel {
    private var rows: List<TrayMenuRow> = emptyList()
    private var revision = 1

    @Synchronized
    fun snapshot(): Pair<Int, List<TrayMenuRow>> = revision to rows

    @Synchronized
    fun row(id: Int): TrayMenuRow? = rows.firstOrNull { it.id == id }

    @Synchronized
    fun replace(next: List<TrayMenuRow>): TrayMenuChange {
        val ids = next.map { it.id }
        require(ids.all { it > 0 } && ids.size == ids.toSet().size) { "menu ids must be above zero and unlike: $ids" }
        val old = rows
        if (old == next) return TrayMenuChange.None
        rows = next
        if (old.map { it.id to it.separator } != next.map { it.id to it.separator }) {
            return TrayMenuChange.Layout(++revision)
        }
        return TrayMenuChange.Rows(next.filterIndexed { index, row -> row != old[index] })
    }
}

/** A row's dbusmenu properties; [names] empty means all of them. */
internal fun trayMenuProperties(row: TrayMenuRow, names: List<String> = emptyList()): Map<String, Variant<*>> {
    val all: Map<String, Variant<*>> = if (row.separator) {
        mapOf("type" to Variant("separator"))
    } else {
        // A single underscore marks a shortcut letter in this protocol.
        mapOf("label" to Variant(row.text.replace("_", "__")), "enabled" to Variant(row.enabled))
    }
    return if (names.isEmpty()) all else all.filterKeys { it in names }
}
