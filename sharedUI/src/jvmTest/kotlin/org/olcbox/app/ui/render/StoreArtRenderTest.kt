package org.olcbox.app.ui.render

import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.inLook
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.skia.EncodedImageFormat
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.net.OlcrtcSlots
import org.olcbox.app.ui.components.kit.LocalPkBoardColumns
import org.olcbox.app.ui.components.kit.PkBrand
import org.olcbox.app.ui.components.kit.PkRoomCard
import org.olcbox.app.ui.components.kit.PkStatusStrip
import org.olcbox.app.ui.components.kit.ThroughputWindow
import org.olcbox.app.ui.components.kit.boardWords
import org.olcbox.app.ui.components.kit.rememberBoardColumns
import org.olcbox.app.ui.components.kit.seatCountText
import org.olcbox.app.ui.components.kit.seatDisplay
import org.olcbox.app.ui.components.kit.transportTag
import org.olcbox.app.ui.components.kit.wireShape
import org.olcbox.app.ui.theme.AppTheme
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * The pictures the stores ask for beside the screenshots: the App Store's header
 * and search result, Google Play's feature graphic and its banner for televisions.
 *
 * One idea in every shape: a wall of rooms with their seats, and the session a
 * person is in lit in the middle of it. Drawn by the app's own components, its
 * status strip and its room cards, so that what a person sees in the store is
 * what they open, and so that the pictures are made again from the code when the
 * board changes. Written only when `OLCBOX_RENDER_DIR` names a directory;
 * `OLCBOX_RENDER_FONTS` names one with an emoji font, for the flags:
 *
 *     OLCBOX_RENDER_DIR=/tmp/store OLCBOX_RENDER_FONTS=/path/to/emoji-font-dir \
 *         ./gradlew :sharedUI:jvmTest --rerun --no-configuration-cache --tests '*StoreArtRenderTest*'
 *
 * The words are the listing's own subtitle, and only where nothing beside the
 * picture says them: the product page prints the app's name and that line right
 * under its header. No price, no address, no other platform, no list of
 * somebody else's, and no meeting service's name: a room in use says which
 * service it is on, so the session is the strip alone and every card is a room
 * nobody here is in. An idle room has no latency, as in the app: timing a room
 * means joining it.
 *
 * Apple cuts these to what a device shows and names the part that is always
 * left (October 2026, in pixels of the sizes below): 1646 by 661 of the header,
 * 2168 by 1030 of the search result, 1402 by 962 of the universal one, each in
 * the middle. The strip and the words are inside it; the wall is what may go.
 */
class StoreArtRenderTest {
    /** One picture: its size in pixels, how many of them a point takes, and what is on it. */
    private class Art(val name: String, val width: Int, val height: Int, val density: Float, val content: @Composable () -> Unit)

    private val arts = listOf(
        // The product page's header, 21:9.
        Art("appstore-header-3840x1646", 3840, 1646, density = 4.2f) { Wall(middle = { Session(390.dp) }) },
        // Search results, 3:2, at the largest size taken.
        Art("appstore-search-3840x2560", 3840, 2560, density = 5.2f) { Said() },
        // 16:9, the one size both places take ("Use header asset in search results").
        Art("appstore-universal-5244x2950", 5244, 2950, density = 3.6f) { Said() },
        // Play crops the edges of this one in some places.
        Art("play-feature-1024x500", 1024, 500, density = 1.6f) { Beside(name = false) },
        // A television's launcher shows the banner alone: it says whose it is.
        Art("play-tv-banner-1280x720", 1280, 720, density = 2.08f) { Beside(name = true) }
    )

    @Test fun theStorePictures() {
        val dir = renderDir() ?: return
        val language = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            // The stores show the app as it starts, whatever this machine has chosen.
            inLook(Look.Dark) { for (art in arts) draw(art, dir) }
        } finally {
            Locale.setDefault(language)
        }
    }

    private fun draw(art: Art, dir: File) {
        val scene = ImageComposeScene(width = art.width, height = art.height, density = Density(art.density, 1f)) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                AppTheme {
                    CompositionLocalProvider(LocalPkBoardColumns provides rememberBoardColumns()) {
                        Box(Modifier.fillMaxSize().background(LIME), contentAlignment = Alignment.Center) { art.content() }
                    }
                }
            }
        }
        try {
            // The cards' colours arrive over frames.
            for (frame in 0..12) scene.render(frame * 100_000_000L).close()
            val png = scene.render(1_300_000_000L).use { picture ->
                picture.encodeToData(EncodedImageFormat.PNG)!!.use { it.bytes }
            }
            // The stores take no picture with an alpha channel, opaque or not.
            val drawn = ImageIO.read(ByteArrayInputStream(png))
            val flat = BufferedImage(drawn.width, drawn.height, BufferedImage.TYPE_INT_RGB)
            flat.createGraphics().apply { drawImage(drawn, 0, 0, null); dispose() }
            ImageIO.write(flat, "png", File(dir, "${art.name}.png"))
        } finally {
            scene.close()
        }
    }

    /**
     * Columns of rooms past every edge, and [middle] in the middle column with as
     * many rooms over it as under it. [words]: there are words at the top of
     * [middle], and no room stands beside them or right over them.
     */
    @Composable
    private fun Wall(words: Boolean = false, middle: @Composable () -> Unit) {
        Row(
            Modifier.wrapContentSize(unbounded = true),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (column in 0 until COLUMNS) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (column == COLUMNS / 2) {
                        for (row in 0 until ROWS) Place(column, row, shown = !words || row < ROWS - 1)
                        middle()
                        for (row in ROWS until 2 * ROWS) Place(column, row)
                    } else {
                        // One room more than half the middle column, so that no
                        // two columns stand level with each other.
                        for (row in 0..2 * ROWS) Place(column, row, shown = !words || row > ROWS || row < ROWS - 2)
                    }
                }
            }
        }
    }

    @Composable
    private fun Place(column: Int, row: Int, shown: Boolean = true) {
        val (code, flag, free) = rooms[(column * 5 + row) % rooms.size]
        // Kept in its place unseen, so that the rows under it stay in theirs.
        Box(Modifier.width(CARD).then(if (shown) Modifier else Modifier.scale(0f))) { Room("$code · olcRTC", flag, free) }
    }

    /** The subtitle over the session, and the rooms under them. */
    @Composable
    private fun Said() {
        Wall(words = true) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Words("A tunnel inside\na video call", size = 58, centered = true)
                Spacer(Modifier.height(16.dp))
                Session(CARD)
                Spacer(Modifier.height(4.dp))
            }
        }
    }

    /** The words beside the session, for a picture that is seen small. */
    @Composable
    private fun Beside(name: Boolean) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.offset(x = if (name) 302.dp else 330.dp).wrapContentSize(Alignment.CenterStart, unbounded = true)) {
                Column(Modifier.width(300.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (index in 0..2) Listed(index)
                    Session(300.dp)
                    for (index in 3..5) Listed(index)
                }
            }
            Column(Modifier.offset(x = 34.dp)) {
                if (name) {
                    Words(PkBrand.name, size = 48, centered = false)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "A tunnel inside\na video call",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 24.sp, lineHeight = 29.sp),
                        color = NIGHT
                    )
                } else {
                    Words("A tunnel\ninside a\nvideo call", size = 56, centered = false)
                }
            }
        }
    }

    @Composable
    private fun Listed(index: Int) {
        val (code, flag, free) = rooms[index]
        Room("$code · olcRTC", flag, free)
    }

    @Composable
    private fun Words(text: String, size: Int, centered: Boolean) = Text(
        text = text,
        style = MaterialTheme.typography.titleLarge.copy(
            fontSize = size.sp,
            lineHeight = (size - 1).sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-size * 0.039f).sp
        ),
        color = NIGHT,
        textAlign = if (centered) TextAlign.Center else TextAlign.Start,
        softWrap = false
    )

    /** The session: the strip the board has at its top, over everything else here. */
    @Composable
    private fun Session(width: Dp) {
        Box(Modifier.width(width).shadow(18.dp, RoundedCornerShape(16.dp))) {
            PkStatusStrip(
                label = "connected · olcRTC",
                isActive = true,
                isBusy = false,
                meta = { "↓ 2.6 GB   ↑ 516 MB" },
                value = { "6:51:24" },
                traffic = session()
            )
        }
    }

    /**
     * Three quarters of a minute of a session that ends in the middle of a
     * video: the newest bars are the tall ones, beside the figures that name
     * them, where a session that ends idle is a chart of what has stopped.
     */
    private fun session(): ThroughputWindow = ThroughputWindow().apply {
        var received = 0L
        var sent = 0L
        // A reading a second, as a session that is watched is read.
        record(received, sent, atMillis = 0L)
        repeat(seconds) { second ->
            val (down, up) = when {
                second < 6 -> 500L to 350L
                second < 10 -> 420_000L + second * 30_000L to 26_000L
                second < 17 -> 2_400L to 1_100L
                second < 23 -> 60_000L to 780_000L + (second % 3) * 110_000L
                second < 27 -> 1_800L to 900L
                else -> 1_650_000L + (second % 5) * 240_000L to 52_000L + (second % 3) * 8_000L
            }
            received += down
            sent += up
            record(received, sent, atMillis = (second + 1) * 1_000L)
        }
    }

    @Composable
    private fun Room(name: String, flag: String, free: Int) {
        val words = boardWords()
        val slots = OlcrtcSlots(slots_total = 8, slots_free = free)
        val config = LocationConfig(
            name = name,
            id = "room",
            key = "k".repeat(64),
            bypassProvider = LocationConfig.PROVIDER_JITSI,
            transport = LocationConfig.TRANSPORT_DATACHANNEL
        ).normalized()
        val level = slots.used.toFloat() / slots.slots_total
        Box(Modifier.background(NIGHT, RoundedCornerShape(14.dp))) {
            PkRoomCard(
                title = name,
                tag = transportTag(config),
                emoji = flag,
                selected = false,
                connectedHere = false,
                blocked = false,
                seats = seatDisplay(slots, mine = false),
                // As the room's own page counts them: Google Play takes the word
                // "free" on its feature graphic for a price.
                freeText = seatCountText(slots),
                freeIsFull = false,
                freeIsTight = slots.slots_free in 1..2,
                history = List(8) { step -> (level * (0.6f + 0.05f * step)).coerceIn(0f, 1f) },
                pingMs = null,
                isMeasuring = false,
                isOffline = false,
                keyGone = false,
                wire = wireShape(config, words),
                onClick = {},
                onMeasure = {},
                pinned = false,
                onPinToggle = {}
            )
        }
    }

    private companion object {
        val LIME = Color(0xFFB5F23D)
        val NIGHT = Color(0xFF07080D)

        /** A card as wide as a phone's list has it. */
        val CARD = 372.dp

        /** Enough of both to run off the edges of the widest and the tallest picture. */
        const val COLUMNS = 5
        const val ROWS = 5

        /** A country's code, its flag, and how many of a room's eight seats nobody has. */
        val rooms = listOf(
            Triple("DE", "🇩🇪", 5), Triple("NL", "🇳🇱", 2), Triple("FR", "🇫🇷", 8), Triple("SE", "🇸🇪", 6),
            Triple("FI", "🇫🇮", 3), Triple("PL", "🇵🇱", 7), Triple("ES", "🇪🇸", 1), Triple("IT", "🇮🇹", 4),
            Triple("CH", "🇨🇭", 8), Triple("GB", "🇬🇧", 6), Triple("CA", "🇨🇦", 5), Triple("US", "🇺🇸", 3)
        )
    }
}
