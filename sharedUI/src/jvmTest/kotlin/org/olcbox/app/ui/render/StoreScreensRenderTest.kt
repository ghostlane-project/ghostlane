package org.olcbox.app.ui.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.detail_all_traffic
import multiplatform_app.sharedui.generated.resources.detail_exit
import multiplatform_app.sharedui.generated.resources.label_transport
import multiplatform_app.sharedui.generated.resources.plan_traffic
import multiplatform_app.sharedui.generated.resources.smart_moved
import multiplatform_app.sharedui.generated.resources.system_vpn
import multiplatform_app.sharedui.generated.resources.system_vpn_summary
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.share.SubscriptionShareItem
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.OlcrtcSlots
import org.olcbox.app.net.services.ServicesPlan
import org.olcbox.app.ui.OlcboxAppContent
import org.olcbox.app.ui.components.ApplicationSettingsSheet
import org.olcbox.app.ui.components.RoutingSettingsScreen
import org.olcbox.app.ui.components.VpnDisclosureScreen
import org.olcbox.app.ui.components.kit.LocalPkComputer
import org.olcbox.app.ui.components.kit.ThroughputWindow
import org.olcbox.app.ui.features.home.components.AddConfigurationSheet
import org.olcbox.app.ui.features.home.headerTag
import org.olcbox.app.ui.features.locations.LocationItem
import org.olcbox.app.ui.navigation.AppScreen
import org.olcbox.app.ui.theme.AppTheme
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.inLook
import org.olcbox.app.update.AppUpdateSettings
import org.olcbox.app.util.flagOf
import org.olcbox.app.util.nowMillis
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * The app's screens that the stores' pictures, the App Store's header and the
 * README's pictures are put together from (`tools/store-pictures`): both looks,
 * English and Russian, an iPhone's, an Android phone's and a tablet's.
 *
 * Written when `OLCBOX_RENDER_DIR` names a directory, as
 * `screen-<name>-<look>-<language>-<device>.png`, with `screens.json`: where on
 * each screen the parts are that a picture draws larger than the rest.
 *
 * What may be on them: the made-up list, no purchase and no price, no meeting
 * service's name and no provider's.
 */
@OptIn(ExperimentalTestApi::class)
class StoreScreensRenderTest {
    private val app = AppFixture()

    @BeforeTest fun begin() = app.begin()
    @AfterTest fun end() = app.end()

    private class Words(val list: String, val countries: List<String>)

    private val words = mapOf(
        "en" to Words("My servers", listOf(
            "Germany", "Netherlands", "France", "Sweden", "Finland", "Poland",
            "Spain", "Italy", "Switzerland", "United Kingdom", "Canada", "United States"
        )),
        "ru" to Words("Мои серверы", listOf(
            "Германия", "Нидерланды", "Франция", "Швеция", "Финляндия", "Польша",
            "Испания", "Италия", "Швейцария", "Великобритания", "Канада", "США"
        ))
    )

    private val codes = listOf(
        "DE" to "🇩🇪", "NL" to "🇳🇱", "FR" to "🇫🇷", "SE" to "🇸🇪", "FI" to "🇫🇮", "PL" to "🇵🇱",
        "ES" to "🇪🇸", "IT" to "🇮🇹", "CH" to "🇨🇭", "GB" to "🇬🇧", "CA" to "🇨🇦", "US" to "🇺🇸"
    )

    private fun row(id: String, name: String, language: String, config: LocationConfig, now: Long) = LocationItem(
        storageId = id,
        fullName = name,
        config = config,
        subscriptionUrl = LIST,
        metadata = LocationMetadata(
            name = name,
            subscription = SubscriptionMetadata(name = words.getValue(language).list, lastRefreshAtEpochMs = now - 8 * 60_000L)
        )
    )

    /** One room a country. The room in use is under the fold: its card names a meeting service. */
    private fun rooms(language: String) = BoardFixture.Shop(
        rows = { now ->
            codes.map { (code, flag) ->
                val name = "$flag $code · olcRTC"
                val config = LocationConfig(
                    name = name, id = "room-$code", key = "k".repeat(64),
                    bypassProvider = LocationConfig.PROVIDER_JITSI, transport = LocationConfig.TRANSPORT_DATACHANNEL
                ).normalized()
                row("room-$code", name, language, config, now)
            }
        },
        seats = codes.mapIndexed { index, (code, _) ->
            "room-$code" to OlcrtcSlots(slots_total = 8, slots_free = listOf(5, 2, 8, 6, 3, 7, 1, 4, 8, 6, 5, 3)[index])
        }.toMap(),
        traffic = ::session,
        delayMs = 43
    )

    private fun servers(language: String) = BoardFixture.Shop(
        rows = { now ->
            words.getValue(language).countries.mapIndexed { index, country ->
                val link = links[index % links.size].replace("HOST", "198.51.100.${index + 1}")
                val kind = when (link.substringBefore("://")) {
                    "hysteria2" -> LocationKind.Hysteria2
                    "trojan" -> LocationKind.Trojan
                    else -> LocationKind.Vless
                }
                val name = "${codes[index].second} $country"
                row("server-$index", name, language, LocationConfig(name = name, id = "server-$index", kind = kind, rawLink = link), now)
            }
        },
        seats = emptyMap(),
        traffic = ::session,
        delayMs = 43,
        services = true
    )

    /** The groups of a list, by what they are for: a store's picture names nobody else's app. */
    private val kinds = mapOf(
        "en" to mapOf("YouTube" to "Video", "Telegram" to "Messengers", "Russian sites" to "Local sites"),
        "ru" to mapOf("YouTube" to "Видео", "Telegram" to "Мессенджеры", "Российские сайты" to "Местные сайты")
    )

    /** The app over a list with groups, and for the README over an ordinary one with the person's services. */
    private fun grouped(language: String): AppFixture.Models {
        val fixture = RulesFixture(language, reworded = kinds.getValue(language), listName = words.getValue(language).list)
        val tunnel = RulesTunnel(up = true, control = fixture.control)
        val clock = HandClock()
        val models = app.models(fixture.source, tunnel, clock, repository = fixture.repository)
        runBlocking {
            models.home.subscriptionSettingsLoaded.first { it }
            models.home.rules.lists.first { !it.isNullOrEmpty() }
        }
        return models.also { it.watched(tunnel, clock) }
    }

    private fun serviced(language: String): AppFixture.Models {
        val said = codes.map { it.first }.zip(words.getValue(language).countries).toMap()
        val fixture = ServicesFixture(
            routes = ServicesFixture.pictured,
            mode = if (language == "ru") RoutingMode.BypassRussia else RoutingMode.Global,
            servers = ServicesFixture.ALL_WELL, listName = words.getValue(language).list,
            named = { code -> flagOf(code) + " " + said.getValue(code) }
        )
        val tunnel = RulesTunnel(up = true, control = fixture.control())
        val clock = HandClock()
        val models = app.models(fixture.source, tunnel, clock, repository = fixture.repository)
        runBlocking {
            models.home.subscriptionSettingsLoaded.first { it }
            models.home.serviceLines.first { it != null }
        }
        return models.also { it.watched(tunnel, clock) }
    }

    @Composable
    private fun App(models: AppFixture.Models, screen: AppScreen = AppScreen.Home) =
        CompositionLocalProvider(LocalLifecycleOwner provides Seen()) {
            OlcboxAppContent(
                homeViewModel = models.home,
                locationViewModel = models.locations,
                currentScreen = screen,
                onNavigate = {},
                onToggleClick = {},
                onImportFileRequested = {},
                onImportFromClipboardRequested = { _, _ -> },
                onSaveLogsRequested = { _, _ -> },
                showAppSettingsButton = true,
                onAppSettingsClick = {}
            )
        }

    private val rules = RoutingSettings(
        directRules = listOf("bank.example.com", "shop.example.net", "203.0.113.0/24"),
        tunnelRules = listOf("news.example.org", "video.example.com")
    )

    @Composable
    private fun Rooms(language: String, system: String, connected: Boolean) = BoardFixture.Home(
        BoardFixture.Scene(connected = connected, selectedId = "room-CA"), shop = rooms(language), tag = headerTag(system), system = system
    )

    @Composable
    private fun Servers(language: String, system: String, connected: Boolean = true, id: String = "server-0", message: String? = null) =
        BoardFixture.Home(
            BoardFixture.Scene(connected = connected, selectedId = id, message = message),
            shop = servers(language), tag = headerTag(system), system = system
        )

    @Composable
    private fun Settings(language: String, connected: Boolean) = ApplicationSettingsSheet(
        updateSettings = AppUpdateSettings(),
        updateStatusText = null,
        updateDownloadProgress = null,
        updateOffer = null,
        subscriptions = listOf(
            SubscriptionShareItem(
                url = LIST, name = words.getValue(language).list, updateIntervalHours = 12,
                lastRefreshAtEpochMs = nowMillis() - 8 * 60_000L, locationCount = 12
            )
        ),
        logs = MutableStateFlow(emptyList()),
        connectionSummary = stringResource(Res.string.system_vpn) + " · WebTunnel",
        connectionDetails = listOf(
            stringResource(Res.string.label_transport) to "WebTunnel",
            stringResource(Res.string.detail_exit) to "${codes[0].second} ${words.getValue(language).countries[0]}",
            stringResource(Res.string.plan_traffic) to stringResource(Res.string.detail_all_traffic)
        ),
        isConnectionActive = connected,
        connectionModeTitle = stringResource(Res.string.system_vpn),
        connectionModeSummary = stringResource(Res.string.system_vpn_summary),
        showUpdates = false,
        killSwitch = true,
        onDismiss = {},
        onSaveLogsClick = {},
        onShareLogsClick = {},
        onUpdateIntervalSelected = {},
        onCheckUpdatesClick = {},
        onDownloadUpdateClick = {},
        onLaterUpdateClick = {},
        onSubscriptionShareClick = {},
        onSubscriptionRefreshClick = {}
    )

    private val said = mapOf(
        "en" to mapOf("more" to "More connection settings", "kill" to "Kill switch"),
        "ru" to mapOf("more" to "Другие настройки подключения", "kill" to "Блокировка без VPN (kill switch)")
    )

    @Test fun theScreens() {
        val dir = renderDir() ?: return
        val places = StringBuilder("{")
        val grouped = words.keys.associateWith { grouped(it) }
        val serviced = words.keys.associateWith { serviced(it) }
        for (look in listOf(Look.Dark, Look.Light)) inLook(look) {
            for (language in words.keys) for ((device, shape) in shapes) {
                val system = if (device == "ios") "ios" else "android"
                fun draw(
                    name: String,
                    phone: Phone = shape,
                    content: @Composable () -> Unit,
                    /** What is pressed before the picture: a page the first one opens. */
                    press: String? = null,
                    /** What is scrolled to the top of the page before the picture. */
                    top: String? = null,
                    /** Pixels to a point of the picture; the places are in points whatever it is. */
                    density: Float = DENSITY,
                    parts: DesktopComposeUiTest.() -> Map<String, Rect> = { emptyMap() }
                ) {
                    val key = "$name-${look.stored}-$language-$device"
                    val file = File(dir, "screen-$key.png")
                    // Some pages have no ground of their own: the app stands them on one.
                    val whole: @Composable () -> Unit = {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content() }
                    }
                    // A scene draws a sheet and the screen under it as one picture; a page that
                    // has to be opened or scrolled first is taken from the test that does it.
                    val asItOpens = press == null && top == null
                    if (asItOpens) file.writeBytes(picture(phone.copy(language = language), density, whole))
                    measuredOn(phone.copy(language = language), whole, DENSITY) {
                        if (!asItOpens) {
                            if (top != null) scrolledTo(top)
                            if (press != null) {
                                onNode(hasText(press, substring = true) and hasClickAction()).apply { runCatching { performScrollTo() } }.performClick()
                            }
                            mainClock.advanceTimeBy(1_500)
                            waitForIdle()
                            val taken = Image.makeFromBitmap(onRoot().captureToImage().asSkiaBitmap())
                            file.writeBytes(taken.encodeToData(EncodedImageFormat.PNG)!!.bytes)
                        }
                        if (places.length > 1) places.append(",\n")
                        places.append("\"$key\":{\"size\":[${phone.widthDp},${phone.heightDp}]")
                        for ((part, at) in parts()) {
                            places.append(",\"$part\":[${listOf(at.left, at.top, at.right, at.bottom).joinToString(",") { (it / DENSITY * 10).roundToInt().div(10.0).toString() }}]")
                        }
                        places.append("}")
                    }
                }

                draw("rooms", content = { Rooms(language, system, connected = true) }, parts = {
                    mapOf("strip" to strip(), "heading" to heading(), "card" to card("NL"), "first" to card("DE"))
                })
                draw("servers", content = { Servers(language, system) }, parts = {
                    mapOf("strip" to strip(), "heading" to heading(), "card" to card(words.getValue(language).countries[0]))
                })
                draw("moved", content = {
                    val said = words.getValue(language).countries
                    Servers(language, system, id = "server-1", message = stringResource(Res.string.smart_moved, said[0], said[1]))
                }, parts = {
                    mapOf("strip" to strip(), "heading" to heading(), "card" to card(words.getValue(language).countries[1]), "message" to message(language))
                })
                draw("other", content = { Servers(language, system, id = "server-1") }, parts = {
                    mapOf("strip" to strip(), "heading" to heading(), "card" to card(words.getValue(language).countries[1]))
                })
                // From the list on: the card over the lists is off while the list goes by its rules.
                draw("groups", content = { App(grouped.getValue(language)) }, top = words.getValue(language).list, parts = {
                    val said = kinds.getValue(language)
                    mapOf("strip" to strip(), "first" to card(said.getValue("YouTube")), "second" to card(said.getValue("Telegram")))
                })
                draw("routing", content = { RoutingSettingsScreen(settings = rules, enabled = true, onChanged = {}, onBack = {}) })
                draw("disclosure", content = {
                    Servers(language, system, connected = false)
                    VpnDisclosureScreen(onAccept = {}, onDecline = {})
                }, parts = { mapOf("sheet" to sheet()) })
                draw("add", content = {
                    Servers(language, system, connected = false)
                    AddConfigurationSheet(
                        canScanQr = true, hasSubscriptions = true, onDismiss = {}, onScanQrClick = {}, onPasteLinkClick = {},
                        onImportFileClick = {}, onUpdateSubscriptionsClick = {}, onAddCustomLocationClick = {},
                        showGetSubscription = false, showCustomLocation = system == "android"
                    )
                }, parts = {
                    val rows = if (language == "ru") listOf("Сканировать", "Вставить", "Открыть") else listOf("Scan", "Paste", "Open")
                    mapOf("sheet" to sheet(), "scan" to card(rows[0]), "paste" to card(rows[1]), "file" to card(rows[2]))
                })
                val names = said.getValue(language)
                // The note under the switch is the system's own: what an iPhone does is not what a computer does.
                if (system == "ios") onSystem("ios") {
                    draw("more", content = { Settings(language, connected = true) }, press = names.getValue("more"), parts = { mapOf("kill" to card(names.getValue("kill"))) })
                }
                if (system == "ios") {
                    // Only the README's: these show services by their names.
                    draw("services", content = { App(serviced.getValue(language)) }, parts = {
                        mapOf("strip" to strip(), "first" to card("YouTube"), "second" to card("Claude"))
                    })
                    draw("flows", content = { App(serviced.getValue(language), AppScreen.Sites(ServicesPlan.ADDRESS)) })
                    // Every room on one screen, twice as fine: the wall behind the wide pictures.
                    draw("wall", Phone("wall", 392, 1330), density = 2 * DENSITY, content = { Rooms(language, system, connected = true) }, parts = {
                        mapOf("strip" to strip()) + codes.associate { (code, _) -> code to room(code) }
                    })
                    draw("window", Phone("desktop", 760, 700), content = { Servers(language, "macos") })
                }
            }
        }
        File(dir, "screens.json").writeText(places.append("}\n").toString())
    }

    /** Brings the line that says [text] to the top of the page it scrolls in. */
    private fun DesktopComposeUiTest.scrolledTo(text: String) {
        val page = onNode(SemanticsMatcher("scrolls down") {
            (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0f
        })
        val line = onAllNodes(hasText(text), useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot.top
        val by = line - page.fetchSemanticsNode().boundsInRoot.top - 14 * DENSITY
        page.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, by) }
    }

    /** Draws as if on that system: the app asks the machine what it is, and says what holds there. */
    private fun onSystem(name: String, draw: () -> Unit) {
        val real = System.getProperty("os.name")
        System.setProperty("os.name", name)
        try {
            draw()
        } finally {
            System.setProperty("os.name", real)
        }
    }

    private fun picture(phone: Phone, density: Float, content: @Composable () -> Unit): ByteArray {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(phone.language))
        val scene = ImageComposeScene(
            width = (phone.widthDp * density).roundToInt(), height = (phone.heightDp * density).roundToInt(), density = Density(density, 1f)
        ) {
            CompositionLocalProvider(LocalPkComputer provides phone.isComputer, LocalLayoutDirection provides LayoutDirection.Ltr) {
                AppTheme(content)
            }
        }
        try {
            // A sheet slides up and a colour arrives over frames; each is held outside the Java heap until it is closed.
            for (frame in 0..15) scene.render(frame * 100_000_000L).close()
            return scene.render(1_600_000_000L).use { drawn -> drawn.encodeToData(EncodedImageFormat.PNG)!!.use { it.bytes } }
        } finally {
            scene.close()
            Locale.setDefault(previous)
        }
    }

    /** The card or the row with this name, as a press would find it: the one called that, or else one with that in its words. */
    private fun DesktopComposeUiTest.card(name: String): Rect =
        sequenceOf(false, true).firstNotNullOfOrNull { part ->
            onAllNodes(hasClickAction() and hasText(name, substring = part)).fetchSemanticsNodes().firstOrNull()?.place()
        } ?: laidTexts().firstOrNull { it.text == name }?.node?.place() ?: Rect.Zero

    /** The card of the room in that country, whatever kind of space its name is written with. */
    private fun DesktopComposeUiTest.room(code: String): Rect {
        val name = Regex("""(^|\W)$code\W+olcRTC""")
        return onAllNodes(hasClickAction()).fetchSemanticsNodes()
            .first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { name.containsMatchIn(it.text) } }.place()
    }

    private fun DesktopComposeUiTest.heading(): Rect =
        (laidTexts().firstOrNull { it.text in setOf("Rooms", "Servers", "Комнаты", "Серверы") }
            ?: error("no heading among ${laidTexts().map { it.text }}")).node.place()

    /** The sheet that is up, from its top edge: the pane the system reads out as one. */
    private fun DesktopComposeUiTest.sheet(): Rect =
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNodes().lastOrNull()?.place()
            ?: error("no sheet is up")

    /** The bar the app tells it in: its text, and the room around that. */
    private fun DesktopComposeUiTest.message(language: String): Rect {
        val text = laidTexts().first { it.text.contains(if (language == "ru") "не отвечает" else "does not answer") }.node.place()
        val width = onAllNodes(isRoot()).fetchSemanticsNodes().first().size.width
        val aside = text.left
        return Rect(aside - 16f * DENSITY, text.top - 14f * DENSITY, width - aside + 16f * DENSITY, text.bottom + 14f * DENSITY)
    }

    /** The strip is not a control and has no node of its own: it is its texts and the room around them. */
    private fun DesktopComposeUiTest.strip(): Rect {
        val texts = laidTexts().map { it.text to it.node.place() }
        val time = texts.first { (text, _) -> TIME.matches(text) }.second
        val label = texts.first { (text, _) -> LABEL.containsMatchIn(text) }.second
        val speed = texts.last { (text, _) -> text.endsWith("KB/s") }.second
        val aside = 15f * DENSITY
        val above = 14f * DENSITY
        // As far from the screen's left edge as the time is from its right one.
        return Rect(onAllNodes(isRoot()).fetchSemanticsNodes().first().size.width - time.right - aside, label.top - above, time.right + aside, speed.bottom + above)
    }

    private companion object {
        const val DENSITY = 3.5f
        const val LIST = "https://lists.example.com/sub/my"
        val TIME = Regex("""\d+:\d\d:\d\d""")

        /** The strip's first line, which names the server; the tag on the server's card is the bare word. */
        val LABEL = Regex("^(CONNECTED|ПОДКЛЮЧЕНО).{3,}|^(BY THE LIST'S RULES|ПО ПРАВИЛАМ СПИСКА|BY SERVICES|ПО СЕРВИСАМ)$")

        /** Google Play's pictures are 9:16, shorter than an iPhone's: its phone is a wider one. */
        val shapes = listOf("ios" to Phone("iphone", 392, 852), "android" to Phone("android", 412, 800), "tablet" to Phone("tablet", 600, 960))

        private const val USER = "11111111-1111-1111-1111-111111111111"
        private const val REALITY = "security=reality&pbk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&sid=ab&sni=www.example.com&fp=chrome"

        /** WebTunnel, Reality, Hysteria2, XHTTP, Trojan: a protocol a country, over and over. */
        val links = listOf(
            "vless://$USER@HOST:443?security=tls&sni=www.example.com&host=www.example.com&type=httpupgrade&path=%2Fu&fp=chrome",
            "vless://$USER@HOST:443?type=tcp&$REALITY&flow=xtls-rprx-vision",
            "hysteria2://password@HOST:443?sni=www.example.com",
            "vless://$USER@HOST:443?type=xhttp&$REALITY&path=%2Fx&mode=auto",
            "trojan://password@HOST:443?sni=www.example.com"
        )

        fun session(): ThroughputWindow = ThroughputWindow().apply {
            var received = 0L
            var sent = 0L
            record(received, sent, atMillis = 0L)
            repeat(45) { second ->
                val (down, up) = carriedIn(second)
                received += down
                sent += up
                record(received, sent, atMillis = (second + 1) * 1_000L)
            }
        }
    }
}
