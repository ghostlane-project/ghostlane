package org.olcbox.app.ui.render

import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.inLook
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.skia.EncodedImageFormat
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.OlcrtcSlots
import org.olcbox.app.ui.features.home.headerTag
import org.olcbox.app.ui.components.RoutingSettingsScreen
import org.olcbox.app.ui.components.VpnDisclosureScreen
import org.olcbox.app.ui.components.kit.LocalPkComputer
import org.olcbox.app.ui.components.kit.ThroughputWindow
import org.olcbox.app.ui.components.kit.pkScreenBackground
import org.olcbox.app.ui.features.home.components.AddConfigurationSheet
import org.olcbox.app.ui.features.locations.LocationItem
import org.olcbox.app.ui.theme.AppTheme
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.test.Test

/**
 * The stores' screenshots, drawn from the app's own screens: the App Store's
 * three sizes of iPhone, and Google Play's phone and tablet.
 *
 * Each picture is made in two passes. First the screen itself, by the app's own
 * composables, as wide as a phone and as tall as the picture has room for, at
 * the pixels it has on the picture; then that screen as a card that runs off the
 * bottom edge, under a caption. The screen is a picture by the second pass, so a
 * sheet and its scrim stay inside the phone they belong to.
 *
 * A store shows these a third of a screen wide, and a search result smaller
 * still. So the caption is three short lines as large as the width takes, the
 * card is nearly as wide as the picture, one thing on it stands out ([Lift]),
 * and no two neighbours have the same ground.
 *
 * Written only when `OLCBOX_RENDER_DIR` names a directory. `OLCBOX_RENDER_FONTS`
 * names one with an emoji font in it: the tests are shown the app's own fonts
 * and no others (`sharedUI/build.gradle.kts`), and without it every flag is an
 * empty box:
 *
 *     OLCBOX_RENDER_DIR=/tmp/shots OLCBOX_RENDER_FONTS=/path/to/emoji-font-dir \
 *         ./gradlew :sharedUI:jvmTest --rerun --no-configuration-cache --tests '*StoreScreenshotsRenderTest*'
 *
 * What may be on these pictures: the order, the demo lists, no purchase and no
 * price, no meeting service's name, the words of the captions.
 */
@OptIn(ExperimentalTestApi::class)
class StoreScreenshotsRenderTest {
    /**
     * A picture's size in pixels, the units it is drawn in across, and the
     * width of the phone or tablet whose screen the card is.
     */
    private class Slot(val name: String, val widthPx: Int, val heightPx: Int, val screenDp: Int = 392, val units: Int = 440) {
        /** Pixels to a unit. */
        val unit = widthPx.toFloat() / units
        val height = heightPx / unit
        val android = name.startsWith("play")
        /** For what the screen draws on one system alone: the tag beside the brand. */
        val system = if (android) "android" else "ios"
    }

    private val slots = listOf(
        // The large iPhone; the store makes the smaller sizes out of it where it can.
        Slot("appstore-6.9in-1320x2868", 1320, 2868),
        Slot("appstore-6.5in-1284x2778", 1284, 2778),
        Slot("appstore-6.3in-1206x2622", 1206, 2622),
        // 9:16, the shape Google Play takes for the places it recommends apps in.
        // Shorter than an iPhone's, so its screen is a wider phone's: as many rooms.
        Slot("play-phone-1440x2560", 1440, 2560, screenDp = 440),
        // Narrower than the 640 dp the app's column grows to: the card is the
        // column, with no empty sides beside it.
        Slot("play-tablet-1800x3200", 1800, 3200, screenDp = 600, units = 640)
    )

    /** What a picture stands on. Three are the app's own signal colours, one its night. */
    private enum class Ground(val color: Color, val words: Color, val under: Color) {
        Lime(Color(0xFFB5F23D), Color(0xFF07080D), Color(0xFF26310A)),
        Indigo(Color(0xFF6675FF), Color.White, Color.White),
        Amber(Color(0xFFFFB547), Color(0xFF07080D), Color(0xFF3D2807)),
        Night(Color(0xFF11141F), Color(0xFFE8ECF2), Color(0xFFA7AEC0))
    }

    /** The one thing on a screen drawn larger than the rest, over the place it has there. */
    private sealed class Lift(val corner: Int) {
        /** The strip over the board: the session, its time and its traffic. */
        data object Strip : Lift(corner = 16)

        /** The card of the row with this name. */
        class Card(val name: String) : Lift(corner = 14)
    }

    /** [bright]: the words of [caption] in the accent, on a ground that lets it show. */
    private class Frame(
        val file: String,
        val ground: Ground,
        val caption: String,
        val under: String,
        val bright: String = "",
        val lift: Lift? = null,
        /** Whether the screen is shown from its list's heading down: see the third. */
        val headCut: (Slot) -> Boolean = { false },
        val screen: @Composable (Slot) -> Unit
    )

    /**
     * The order is the listing's. Search shows the first three: the two things
     * no other app has are the first and the third of them. No frame is the
     * empty board, and none shows a purchase, a price, a provider's name or a
     * meeting service's.
     */
    private val frames = listOf(
        Frame(
            "01-video-call", Ground.Lime, "A tunnel\ninside a\nvideo call",
            "olcRTC carries your traffic as a call", lift = Lift.Strip
        ) {
            BoardFixture.Home(BoardFixture.Scene(connected = true, selectedId = ROOM_IN_USE), shop = rooms, tag = headerTag(it.system))
        },
        Frame(
            "02-website", Ground.Indigo, "A tunnel that\nlooks like\na website",
            "WebTunnel, Reality, Hysteria2, XHTTP", lift = Lift.Card("Germany"),
            // Google Play's phone is too short for the strip and the whole card of the server in use.
            headCut = { it.height < 800 }
        ) {
            BoardFixture.Home(BoardFixture.Scene(connected = true, selectedId = SERVER_IN_USE), shop = servers, tag = headerTag(it.system))
        },
        // Not "free seats": the listing keeps the word "free" out of everything
        // that is read beside the app, whatever it is said of.
        Frame(
            "03-seats", Ground.Night, "See the\nseats before\nyou join",
            "Every room says how full it is", bright = "seats", lift = Lift.Card("NL"), headCut = { true }
        ) {
            // Idle, the strip says which service the chosen room is on, and that
            // line is not for a store: the board is shown from under it.
            BoardFixture.Home(BoardFixture.Scene(connected = false, selectedId = ROOM_IN_USE), shop = rooms, tag = headerTag(it.system))
        },
        Frame(
            "04-rules", Ground.Amber, "Choose\nwhat goes\nthrough",
            "Your own rules for sites and addresses"
        ) {
            RoutingSettingsScreen(settings = rules, enabled = true, onChanged = {}, onBack = {})
        },
        Frame(
            "05-no-account", Ground.Night, "No account.\nNo analytics.\nNo ads.",
            "It says how it works before it connects", bright = "No ads."
        ) {
            // Asked over the board, at the first press of its button.
            BoardFixture.Home(BoardFixture.Scene(connected = false, selectedId = SERVER_IN_USE), shop = servers, tag = headerTag(it.system))
            VpnDisclosureScreen(onAccept = {}, onDecline = {})
        },
        Frame(
            "06-your-list", Ground.Lime, "Bring your\nown server\nlist",
            "Scan a code, paste a link or open a file"
        ) { slot ->
            // The sheet over the screen its button is on. On an iPhone there is
            // no custom location (`MainViewController`), and nothing to buy anywhere.
            BoardFixture.Home(BoardFixture.Scene(connected = false, selectedId = SERVER_IN_USE), shop = servers, tag = headerTag(slot.system))
            AddConfigurationSheet(
                canScanQr = true,
                hasSubscriptions = true,
                onDismiss = {},
                onScanQrClick = {},
                onPasteLinkClick = {},
                onImportFileClick = {},
                onUpdateSubscriptionsClick = {},
                onAddCustomLocationClick = {},
                showGetSubscription = false,
                showCustomLocation = slot.android
            )
        }
    )

    /** Addresses set aside for examples, and nobody's country. */
    private val rules = RoutingSettings(
        directRules = listOf("bank.example.com", "shop.example.net", "203.0.113.0/24"),
        tunnelRules = listOf("news.example.org", "video.example.com")
    )

    /** The demo lists' rows, each with its flag (a name that brings its own flag is drawn so everywhere). */
    private fun row(id: String, name: String, config: LocationConfig, now: Long) = LocationItem(
        storageId = id,
        fullName = name,
        config = config,
        subscriptionUrl = DEMO_LIST,
        metadata = LocationMetadata(
            name = name,
            subscription = SubscriptionMetadata(name = "Demo list", lastRefreshAtEpochMs = now - 8 * 60_000L)
        )
    )

    /**
     * One room a country, named as a list names them.
     *
     * The room in use is far down the list on purpose. Its card says what the
     * session looks like from outside, "a <service> media session", and no
     * meeting service is named on a picture for the store.
     */
    private val rooms = BoardFixture.Shop(
        rows = { now ->
            countries.map { (code, flag) ->
                val name = "$flag $code · olcRTC"
                val config = LocationConfig(
                    name = name,
                    id = "room-demo-$code",
                    key = "k".repeat(64),
                    bypassProvider = LocationConfig.PROVIDER_JITSI,
                    transport = LocationConfig.TRANSPORT_DATACHANNEL
                ).normalized()
                row("demo-$code", name, config, now)
            }
        },
        // Eight seats a room; none full, two nearly.
        seats = countries.mapIndexed { index, (code, _) ->
            val free = listOf(5, 2, 8, 6, 3, 7, 1, 4, 8, 6, 5, 3)[index % 12]
            "demo-$code" to OlcrtcSlots(slots_total = 8, slots_free = free)
        }.toMap(),
        traffic = ::session,
        // Connected, the room in use is timed by a request through its own
        // tunnel: the figure the status strip prints as HTTP.
        delayMs = 143
    )

    /** A list of ordinary servers, a protocol a country: what the filters and the tags are for. */
    private val servers = BoardFixture.Shop(
        rows = { now ->
            protocols.mapIndexed { index, (name, link) ->
                val kind = when (link.substringBefore("://")) {
                    "hysteria2" -> LocationKind.Hysteria2
                    "trojan" -> LocationKind.Trojan
                    "ss" -> LocationKind.Shadowsocks
                    else -> LocationKind.Vless
                }
                row("server-$index", name, LocationConfig(name = name, id = "server-$index", kind = kind, rawLink = link), now)
            }
        },
        seats = emptyMap(),
        traffic = ::session,
        delayMs = 143
    )

    @Test fun theScreenshots() {
        val dir = renderDir() ?: return
        // The listing is English only; the language is put back for the tests
        // that run after this one in the same JVM.
        val language = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            // The stores show the app as it starts, whatever this machine has chosen.
            inLook(Look.Dark) { for (slot in slots) for (frame in frames) draw(slot, frame, dir) }
        } finally {
            Locale.setDefault(language)
        }
    }

    private fun draw(slot: Slot, frame: Frame, dir: File) {
        // The screen, by the app's own composables, at the pixels the card
        // has: nothing is scaled between the app's drawing and the picture.
        val cardWidth = slot.units - 2 * CARD_SIDE
        val density = cardWidth * slot.unit / slot.screenDp
        // As tall as what is left under the caption, so that the button at the
        // foot of a screen is on the picture.
        val heightDp = ceil((slot.height - CARD_Y) * slot.unit / density).toInt()
        val content: @Composable () -> Unit = { OnCard { frame.screen(slot) } }
        val cut = if (frame.headCut(slot)) headOf(slot.screenDp, heightDp, density, content) else 0
        val card = part(
            screen(slot.screenDp, heightDp + cut, density, content),
            Rect(0f, cut.toFloat(), slot.screenDp.toFloat(), (heightDp + cut).toFloat()), density
        )

        val lifted = frame.lift?.let { lift ->
            val place = placeOf(lift, slot.screenDp, heightDp + cut, density, content)
            // Inside the picture's edges, on a tablet's wide screen too.
            val by = LIFT.coerceAtMost((slot.units - 2 * LIFT_SIDE) * slot.unit / (place.width * density))
            val larger = screen(slot.screenDp, heightDp + cut, density * by, content)
            Lifted(image(part(larger, place, density * by)), place.translate(0f, -cut.toFloat()), density / slot.unit, by, lift.corner)
        }

        val scene = ImageComposeScene(width = slot.widthPx, height = slot.heightPx, density = Density(slot.unit, 1f)) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                AppTheme { Captioned(frame, image(card), cardWidth, heightDp * density / slot.unit, lifted) }
            }
        }
        val framed = try {
            for (tick in 0..3) scene.render(tick * 100_000_000L).close()
            scene.render(400_000_000L).use { picture -> picture.encodeToData(EncodedImageFormat.PNG)!!.use { it.bytes } }
        } finally {
            scene.close()
        }
        write(File(dir, "${slot.name}-${frame.file}.png"), framed)
    }

    /** A part of the screen drawn [by] times as large; [place] is where it is on the screen, in points, [scale] units to one. */
    private class Lifted(val picture: ImageBitmap, val place: Rect, val scale: Float, val by: Float, val corner: Int)

    private fun image(png: ByteArray): ImageBitmap =
        org.jetbrains.skia.Image.makeFromEncoded(png).use { it.toComposeImageBitmap() }

    /** What [place], in points, holds of a screen drawn at [density] pixels to a point. */
    private fun part(png: ByteArray, place: Rect, density: Float): ByteArray {
        val whole = ImageIO.read(ByteArrayInputStream(png))
        val left = (place.left * density).roundToInt()
        val top = (place.top * density).roundToInt()
        val part = whole.getSubimage(
            left,
            top,
            (place.width * density).roundToInt().coerceAtMost(whole.width - left),
            (place.height * density).roundToInt().coerceAtMost(whole.height - top)
        )
        return ByteArrayOutputStream().also { ImageIO.write(part, "png", it) }.toByteArray()
    }

    /** The ground and the clear space every card's screen has: see [CARD_TOP]. */
    @Composable
    private fun OnCard(content: @Composable () -> Unit) {
        // A phone, whatever draws it: on a computer the kinds of server wrap on two lines.
        CompositionLocalProvider(LocalPkComputer provides false) {
            Box(Modifier.fillMaxSize().then(pkScreenBackground()).padding(top = CARD_TOP.dp, bottom = CARD_BOTTOM.dp)) { content() }
        }
    }

    /**
     * Where the thing to lift is on the screen, in points. Asked of the screen as
     * it is laid out, so that a board that changes does not leave a picture of
     * half a card.
     */
    private fun placeOf(lift: Lift, widthDp: Int, heightDp: Int, density: Float, content: @Composable () -> Unit): Rect =
        measuredOn(Phone("store", widthDp, heightDp), content, density) {
            val place = when (lift) {
                is Lift.Card -> onAllNodes(hasClickAction() and hasText(lift.name, substring = true))
                    .fetchSemanticsNodes().first().place()
                Lift.Strip -> {
                    // The strip is not a control and has no node of its own: it is
                    // its texts and the room around them.
                    val texts = laidTexts().map { it.text to it.node.place() }
                    val time = texts.first { (text, _) -> TIME.matches(text) }.second
                    val label = texts.first { (text, _) -> text.startsWith("CONNECTED") }.second
                    val speed = texts.last { (text, _) -> text.endsWith("KB/s") }.second
                    Rect(
                        left = widthDp * density - time.right,
                        top = label.top,
                        right = time.right,
                        bottom = speed.bottom
                    ).let { inner ->
                        val aside = STRIP_ASIDE * density
                        val above = STRIP_ABOVE * density
                        Rect(inner.left - aside, inner.top - above, inner.right + aside, inner.bottom + above)
                    }
                }
            }
            Rect(place.left / density, place.top / density, place.right / density, place.bottom / density)
        }

    /** How much of the screen is over its list's heading, in points. */
    private fun headOf(widthDp: Int, heightDp: Int, density: Float, content: @Composable () -> Unit): Int =
        measuredOn(Phone("store", widthDp, heightDp), content, density) {
            val heading = laidTexts().first { it.text == "Rooms" || it.text == "Servers" }.node.place()
            (heading.top / density).toInt() - HEADING_CLEAR
        }

    /**
     * A screen of the app on a phone [widthDp] by [heightDp] points. There is no
     * clock and no battery over it: those are the phone's, and nothing is on
     * these pictures that the app does not draw.
     */
    private fun screen(widthDp: Int, heightDp: Int, density: Float, content: @Composable () -> Unit): ByteArray {
        val scene = ImageComposeScene(
            width = (widthDp * density).roundToInt(),
            height = (heightDp * density).roundToInt(),
            density = Density(density, 1f)
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) { AppTheme(content) }
        }
        try {
            // A sheet slides up and a colour arrives over frames; each frame is
            // closed as it is made (it is held outside the Java heap).
            for (tick in 0..15) scene.render(tick * 100_000_000L).close()
            return scene.render(1_600_000_000L).use { picture -> picture.encodeToData(EncodedImageFormat.PNG)!!.use { it.bytes } }
        } finally {
            scene.close()
        }
    }

    @Composable
    private fun Captioned(frame: Frame, card: ImageBitmap, cardWidth: Int, cardHeight: Float, lifted: Lifted?) {
        val ground = frame.ground
        Box(Modifier.fillMaxSize().background(ground.color)) {
            Text(
                text = buildAnnotatedString {
                    append(frame.caption)
                    val from = frame.caption.indexOf(frame.bright)
                    if (frame.bright.isNotEmpty()) {
                        addStyle(SpanStyle(color = Ground.Lime.color), from, from + frame.bright.length)
                    }
                },
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = 61.sp,
                    lineHeight = 60.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-2.4).sp
                ),
                color = ground.words,
                softWrap = false,
                modifier = Modifier.offset(x = 27.dp, y = 38.dp)
            )
            Text(
                text = frame.under,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 19.sp, lineHeight = 25.sp),
                color = ground.under,
                softWrap = false,
                modifier = Modifier.offset(x = 30.dp, y = 238.dp)
            )
            val shape = RoundedCornerShape(topStart = CARD_CORNER.dp, topEnd = CARD_CORNER.dp)
            Picture(
                card,
                Modifier
                    .offset(x = CARD_SIDE.dp, y = CARD_Y.dp)
                    .requiredSizeFromCorner(cardWidth.toFloat(), cardHeight)
                    .shadow(28.dp, shape)
                    .clip(shape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            )
            if (lifted != null) {
                val width = lifted.place.width * lifted.scale * lifted.by
                val height = lifted.place.height * lifted.scale * lifted.by
                val raised = RoundedCornerShape((lifted.corner * lifted.scale * lifted.by).dp)
                Picture(
                    lifted.picture,
                    Modifier
                        .offset(
                            x = (CARD_SIDE + lifted.place.center.x * lifted.scale - width / 2).dp,
                            y = (CARD_Y + lifted.place.center.y * lifted.scale - height / 2).dp
                        )
                        .requiredSizeFromCorner(width, height)
                        .shadow(22.dp, raised)
                        .clip(raised)
                )
            }
        }
    }

    /** The size asked for, past the picture's edge too, laid from its own top left corner. */
    private fun Modifier.requiredSizeFromCorner(width: Float, height: Float): Modifier =
        wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(width.dp, height.dp)

    @Composable
    private fun Picture(picture: ImageBitmap, modifier: Modifier) = Image(
        bitmap = picture,
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        filterQuality = FilterQuality.High,
        modifier = modifier
    )

    /** The store takes no picture with an alpha channel, opaque or not. */
    private fun write(file: File, png: ByteArray) {
        val drawn = ImageIO.read(ByteArrayInputStream(png))
        val flat = BufferedImage(drawn.width, drawn.height, BufferedImage.TYPE_INT_RGB)
        flat.createGraphics().apply { drawImage(drawn, 0, 0, null); dispose() }
        ImageIO.write(flat, "png", file)
    }

    private companion object {
        const val DEMO_LIST = "https://lists.example.org/demo"

        val countries = listOf(
            "DE" to "🇩🇪", "NL" to "🇳🇱", "FR" to "🇫🇷", "SE" to "🇸🇪", "FI" to "🇫🇮", "PL" to "🇵🇱",
            "ES" to "🇪🇸", "IT" to "🇮🇹", "CH" to "🇨🇭", "GB" to "🇬🇧", "CA" to "🇨🇦", "US" to "🇺🇸"
        )

        private const val USER = "11111111-1111-1111-1111-111111111111"
        private const val REALITY = "security=reality&pbk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&sid=ab&sni=www.example.com&fp=chrome"
        private const val SITE = "security=tls&sni=www.example.com&host=www.example.com&type=httpupgrade&path=%2Fu&fp=chrome"

        /** Names a list gives, and example addresses behind them. */
        val protocols = listOf(
            "🇩🇪 Germany" to "vless://$USER@198.51.100.1:443?$SITE",
            "🇳🇱 Netherlands" to "vless://$USER@198.51.100.2:443?type=tcp&$REALITY&flow=xtls-rprx-vision",
            "🇫🇷 France" to "hysteria2://password@198.51.100.3:443?sni=www.example.com",
            "🇸🇪 Sweden" to "vless://$USER@198.51.100.4:443?type=xhttp&$REALITY&path=%2Fx&mode=auto",
            "🇫🇮 Finland" to "trojan://password@198.51.100.5:443?sni=www.example.com",
            "🇵🇱 Poland" to "vless://$USER@198.51.100.6:443?$SITE",
            "🇪🇸 Spain" to "vless://$USER@198.51.100.7:443?type=tcp&$REALITY&flow=xtls-rprx-vision",
            "🇮🇹 Italy" to "hysteria2://password@198.51.100.8:443?sni=www.example.com",
            "🇨🇭 Switzerland" to "ss://YWVzLTI1Ni1nY206cGFzc3dvcmQ@198.51.100.9:8388",
            "🇬🇧 United Kingdom" to "vless://$USER@198.51.100.10:443?type=xhttp&$REALITY&path=%2Fx&mode=auto",
            "🇨🇦 Canada" to "vless://$USER@198.51.100.11:443?type=tcp&$REALITY&flow=xtls-rprx-vision",
            "🇺🇸 United States" to "vless://$USER@198.51.100.12:443?$SITE"
        )

        /** The eleventh room: under the fold of every picture the board is on. */
        const val ROOM_IN_USE = "demo-CA"

        /** The first server, over WebTunnel: its card says "ordinary HTTPS". */
        const val SERVER_IN_USE = "server-0"

        val TIME = Regex("""\d+:\d\d:\d\d""")

        /**
         * Three quarters of a minute of a session that ends in the middle of a
         * video: the newest bars are the tall ones, beside the figures that
         * name them (the shape `StoreArtRenderTest` draws).
         */
        fun session(): ThroughputWindow = ThroughputWindow().apply {
            var received = 0L
            var sent = 0L
            record(received, sent, atMillis = 0L)
            repeat(45) { second ->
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

        /** The card in the picture's units: its sides, its top, its upper corners. */
        const val CARD_SIDE = 22
        const val CARD_Y = 292
        const val CARD_CORNER = 38

        /** Clear of the card's corners and of the picture's lower edge, in points of the screen. */
        const val CARD_TOP = 18
        const val CARD_BOTTOM = 10

        /** The room over the heading of a screen shown from it down, in points: less than there is under the strip. */
        const val HEADING_CLEAR = 17

        /** How much larger the lifted part is at most, and how far from the picture's sides it stays. */
        const val LIFT = 1.13f
        const val LIFT_SIDE = 10

        /** The room the strip keeps around its texts, its border included. */
        const val STRIP_ASIDE = 15f
        const val STRIP_ABOVE = 14f
    }
}
