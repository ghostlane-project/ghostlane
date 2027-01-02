package org.olcbox.app.ui.components.marks

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.PathParser

/** What stands in front of the name of a service, a site or a group. [Marks] finds it, [MarkTile] draws it. */
@Immutable
sealed interface Mark {
    /** A mark in one colour on a ground of its own, the same in both looks. */
    sealed interface Inked : Mark {
        /** One colour, or several from the bottom left corner to the top right one. */
        val ground: List<Color>

        /** At least 3 to 1 on all of [ground]. */
        val ink: Color
    }

    /** A service's own mark: a path on a square of 24 by 24, from [MarkPaths]. */
    data class Brand(
        val path: String,
        override val ground: List<Color>,
        override val ink: Color,
        /** A name drawn out in letters is wide and low: it takes more of the tile to be as large as the others. */
        val isWide: Boolean = false
    ) : Inked {
        internal val outline: Path by lazy { pathOf(path) }
    }

    /** One of our own drawings. */
    data class Drawn(
        val drawing: Drawing,
        override val ground: List<Color> = listOf(drawing.ground),
        override val ink: Color = drawing.ink
    ) : Inked

    /** One to three letters, for what has no mark that may be drawn. */
    data class Letters(val text: String, override val ground: List<Color>, override val ink: Color = Color.White) : Inked

    /** An emoji or a flag, in colours of its own. */
    data class Picture(val text: String) : Mark
}

/**
 * Our own drawings, as lines of 2 on a square of 24: the weight of the app's icons (`PkIcons`).
 *
 * Each is for a kind of sites, with the ground it stands on where nobody gives it another.
 */
enum class Drawing(
    internal val lines: String,
    /** What is filled and not drawn as a line; empty for most. */
    internal val filled: String,
    internal val ground: Color,
    internal val ink: Color = Color.White
) {
    /** All sites there are, and the rest of them. */
    Globe("M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M3 12h18M12 3c3.2 3 3.2 15 0 18M12 3c-3.2 3-3.2 15 0 18", "", Color(0xFF4A5379)),

    /** A talk with a machine. */
    Chat(
        "M20.5 11.5a8 8 0 0 1-11.7 7.1L3.5 20l1.5-5a8 8 0 1 1 15.5-3.5z",
        "M12.5 7c.4 2.9 1.6 4.1 4.5 4.5-2.9.4-4.1 1.6-4.5 4.5-.4-2.9-1.6-4.1-4.5-4.5 2.9-.4 4.1-1.6 4.5-4.5z",
        Color(0xFF0F8F70)
    ),

    /** What thinks for people. */
    Spark(
        "M10 5.2c.9 5 2.8 6.9 7.8 7.8-5 .9-6.9 2.8-7.8 7.8-.9-5-2.8-6.9-7.8-7.8 5-.9 6.9-2.8 7.8-7.8zM18.8 2.8v4.4M16.6 5H21",
        "", Color(0xFF6D4BC9)
    ),

    /** Films and broadcasts. */
    Play(
        "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0",
        "M10 8.1v7.8c0 .5.5.8.9.5l6-3.9c.4-.2.4-.8 0-1l-6-3.9c-.4-.3-.9 0-.9.5z",
        Color(0xFFB23A5B)
    ),
    Gamepad(
        "M7.5 6.5h9a5 5 0 0 1 4.9 4l1 5a2.6 2.6 0 0 1-4.6 2.2L16 15.5H8l-1.8 2.2a2.6 2.6 0 0 1-4.6-2.2l1-5a5 5 0 0 1 " +
            "4.9-4zM8.5 9v4M6.5 11h4",
        "M14.7 9.2a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0-2.4 0M16.6 12.3a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0-2.4 0",
        Color(0xFF3F7A55)
    ),

    /** What is not let through: advertising, mostly. */
    Shield("M12 3l7.5 2.8v5.4c0 4.6-3 8.4-7.5 9.8-4.5-1.4-7.5-5.2-7.5-9.8V5.8zM8.2 8.2l7.6 7.6", "", Color(0xFFB4462E)),

    /** The sites of one's own country, which need no way round. */
    House("M3 11.5L12 4l9 7.5M5.5 9.8V20h13V9.8M10 20v-5.5h4V20", "", Color(0xFF2F6F8F)),

    /** Whatever is fastest: lime, as it is in the lists of servers. */
    Bolt("M13 3L5 13.5h6L10.5 21 19 10.5h-6z", "", Color(0xFFB5F23D), DARK_INK),
    Bank("M3.5 9.5L12 4l8.5 5.5zM6 13v4.5M10 13v4.5M14 13v4.5M18 13v4.5M3.5 20.5h17", "", Color(0xFF2B6A7C)),
    Note(
        "M9 17.5V5.5l10.5-2v12M9 9.2l10.5-2M3.9 17.5a2.55 2.55 0 1 0 5.1 0a2.55 2.55 0 1 0-5.1 0M14.4 15.5a2.55 2.55 0 1 0 " +
            "5.1 0a2.55 2.55 0 1 0-5.1 0",
        "", Color(0xFF9A4BA8)
    ),
    Coin(
        "M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M9.5 8h4a2 2 0 0 1 0 4h-4zM9.5 12h4.6a2 2 0 0 1 0 4H9.5zM11.5 6.2V8M11.5 16v1.8",
        "", Color(0xFFB56A00)
    ),
    Briefcase(
        "M4.5 7.5h15a1.5 1.5 0 0 1 1.5 1.5v9a1.5 1.5 0 0 1-1.5 1.5h-15A1.5 1.5 0 0 1 3 18V9a1.5 1.5 0 0 1 1.5-1.5zM8.5 " +
            "7.5V5.5A1.5 1.5 0 0 1 10 4h4a1.5 1.5 0 0 1 1.5 1.5v2M3 13h18M12 12v2",
        "", Color(0xFF5B6478)
    ),
    People(
        "M5.6 8a3.4 3.4 0 1 0 6.8 0a3.4 3.4 0 1 0-6.8 0M2.5 19.5c.4-3.6 3-5.7 6.5-5.7s6.1 2.1 6.5 5.7M15.5 4.9a3.4 3.4 0 0 " +
            "1 0 6.2M17.5 14.2c2.3.8 3.7 2.6 4 5.3",
        "", Color(0xFF3566C4)
    ),

    /** A choice between servers. */
    Ways(
        "M3 6.5h4.5l7 11H20M3 17.5h4.5l2-3.1M12.6 9.6l1.9-3.1H20M17.6 4l2.6 2.5L17.6 9M17.6 15l2.6 2.5-2.6 2.5",
        "", Color(0xFF4A57E0)
    );

    internal val stroke: Path by lazy { pathOf(lines) }
    internal val fill: Path? by lazy { filled.takeIf { it.isNotEmpty() }?.let(::pathOf) }
}

/** The ink of a ground too light for white. */
internal val DARK_INK = Color(0xFF0C0F14)

/** Read once for each mark, and kept: the same path is drawn in every frame of a list that moves. */
private fun pathOf(data: String): Path = PathParser().parsePathString(data).toPath()
