package org.olcbox.app.ui.render

import org.olcbox.app.net.core.FlowState
import org.olcbox.app.net.core.FlowKind
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlinx.coroutines.flow.MutableStateFlow
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.detail_all_traffic
import multiplatform_app.sharedui.generated.resources.detail_exit
import multiplatform_app.sharedui.generated.resources.label_transport
import multiplatform_app.sharedui.generated.resources.plan_traffic
import multiplatform_app.sharedui.generated.resources.system_vpn
import multiplatform_app.sharedui.generated.resources.system_vpn_summary
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.Road
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.share.SubscriptionShareItem
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.services.ServicesPlan
import org.olcbox.app.ui.OlcboxAppContent
import org.olcbox.app.ui.components.ApplicationSettingsSheet
import org.olcbox.app.ui.components.RoutingSettingsScreen
import org.olcbox.app.ui.features.home.components.AddConfigurationSheet
import org.olcbox.app.ui.features.home.headerTag
import org.olcbox.app.ui.features.home.services.ServicesSheet
import org.olcbox.app.ui.features.home.services.ServicesSheetSurface
import org.olcbox.app.ui.features.home.services.ServicesSheetsHost
import org.olcbox.app.ui.features.locations.LocationItem
import org.olcbox.app.ui.navigation.AppScreen
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.inLook
import org.olcbox.app.update.AppUpdateSettings
import org.olcbox.app.util.flagOf
import org.olcbox.app.util.nowMillis

/**
 * The pictures of the documentation site, drawn from the app's own screens: a
 * phone connected, the same in a computer's window, adding servers, settings,
 * routing, the question before a list is added, a list's rules on the first screen
 * and what goes where by them, and the person's services with their sheets. Each in
 * both looks, in English, Russian and Persian. Written as `docs-<picture>-<look>-<language>.png`
 * when `OLCBOX_RENDER_DIR` names a directory; `site/scripts/pictures.py` then
 * cuts and compresses them (see `site/README.md`).
 *
 * Every server is made up: a country and a flag, a protocol, an address set
 * aside for examples. No meeting service, no provider; the groups and sites of
 * the list with rules are as plain. Only the pictures of the services show real
 * ones, which is what they are about.
 */
class DocsPicturesRenderTest {
    private val app = AppFixture()

    @BeforeTest fun begin() = app.begin()

    @AfterTest fun end() = app.end()

    private val phone = Phone("iphone", 393, 852)

    /** The app is one column of at most 640 points: at that width its window is filled. */
    private val window = Phone("desktop", 640, 640)

    private class Words(val list: String, val countries: List<String>)

    private val words = mapOf(
        "en" to Words("My servers", listOf("Germany", "Netherlands", "France", "Sweden", "Finland", "Spain", "Poland", "Switzerland")),
        "ru" to Words("Мои серверы", listOf("Германия", "Нидерланды", "Франция", "Швеция", "Финляндия", "Испания", "Польша", "Швейцария")),
        "fa" to Words("سرورهای من", listOf("آلمان", "هلند", "فرانسه", "سوئد", "فنلاند", "اسپانیا", "لهستان", "سوئیس"))
    )

    private val flags = listOf("🇩🇪", "🇳🇱", "🇫🇷", "🇸🇪", "🇫🇮", "🇪🇸", "🇵🇱", "🇨🇭")

    /** WebTunnel, Reality, Hysteria2 and XHTTP, twice over, at addresses kept for examples. */
    private fun link(index: Int): String {
        val user = "11111111-1111-1111-1111-111111111111"
        val host = "198.51.100.${index + 1}:443"
        val reality = "security=reality&pbk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&sid=ab&sni=www.example.com&fp=chrome"
        return when (index % 4) {
            0 -> "vless://$user@$host?security=tls&sni=www.example.com&host=www.example.com&type=httpupgrade&path=%2Fu&fp=chrome"
            1 -> "vless://$user@$host?type=tcp&$reality&flow=xtls-rprx-vision"
            2 -> "hysteria2://password@$host?sni=www.example.com"
            else -> "vless://$user@$host?type=xhttp&$reality&path=%2Fx&mode=auto"
        }
    }

    private fun rows(language: String, now: Long): List<LocationItem> {
        val said = words.getValue(language)
        return said.countries.mapIndexed { index, country ->
            val name = "${flags[index]} $country"
            val link = link(index)
            val kind = if (link.startsWith("hysteria2")) LocationKind.Hysteria2 else LocationKind.Vless
            LocationItem(
                storageId = "server-$index",
                fullName = name,
                config = LocationConfig(name = name, id = "server-$index", kind = kind, rawLink = link),
                subscriptionUrl = LIST,
                metadata = LocationMetadata(
                    name = name,
                    subscription = SubscriptionMetadata(name = said.list, lastRefreshAtEpochMs = now - 8 * 60_000L)
                )
            )
        }
    }

    private fun shop(language: String) = BoardFixture.Shop(
        rows = { now -> rows(language, now) },
        seats = emptyMap(),
        traffic = BoardFixture::session,
        delayMs = 143,
        services = true
    )

    @Composable
    private fun Board(language: String, connected: Boolean, system: String) = BoardFixture.Home(
        BoardFixture.Scene(connected = connected, selectedId = "server-0"),
        shop = shop(language),
        tag = headerTag(system)
    )

    @Composable
    private fun Settings(language: String) {
        val first = rows(language, nowMillis()).first()
        val label = "WebTunnel"
        ApplicationSettingsSheet(
            updateSettings = AppUpdateSettings(),
            updateStatusText = null,
            updateDownloadProgress = null,
            updateOffer = null,
            subscriptions = listOf(
                SubscriptionShareItem(
                    url = LIST,
                    name = words.getValue(language).list,
                    updateIntervalHours = 12,
                    lastRefreshAtEpochMs = nowMillis() - 8 * 60_000L,
                    locationCount = 8
                )
            ),
            logs = MutableStateFlow(emptyList()),
            connectionSummary = stringResource(Res.string.system_vpn) + " · " + label,
            connectionDetails = listOf(
                stringResource(Res.string.label_transport) to label,
                stringResource(Res.string.detail_exit) to first.fullName,
                stringResource(Res.string.plan_traffic) to stringResource(Res.string.detail_all_traffic)
            ),
            isConnectionActive = true,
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
    }

    private val rules = RoutingSettings(
        directRules = listOf("bank.example.com", "shop.example.net", "203.0.113.0/24"),
        tunnelRules = listOf("news.example.org", "video.example.com")
    )

    /** The app itself, asked by a link to add a list: the question is its own. */
    private fun question(language: String): @Composable () -> Unit {
        val entries = rows(language, nowMillis()).map { item ->
            LocationEntry.from(
                storageId = item.storageId,
                location = item.config!!,
                subscriptionUrl = item.subscriptionUrl,
                subscriptionOriginLink = item.subscriptionOriginLink,
                metadata = item.metadata
            )
        }
        val models = app.models(
            Memory(
                LocationBundleV4(
                    activeLocationId = "server-0",
                    locations = entries,
                    settings = SubscriptionSettings(autoUpdate = false),
                    onboardingSeenAt = 1L,
                    vpnDisclosureAcceptedAt = 1L
                )
            )
        )
        models.home.askBeforeImport("https://lists.example.com/sub/demo", {}, {})
        return {
            OlcboxAppContent(
                homeViewModel = models.home,
                locationViewModel = models.locations,
                currentScreen = AppScreen.Home,
                onNavigate = {},
                onToggleClick = {},
                onImportFileRequested = {},
                onImportFromClipboardRequested = { _, _ -> },
                onSaveLogsRequested = { _, _ -> },
                showAppSettingsButton = true,
                onAppSettingsClick = {}
            )
        }
    }

    /** The words of the list with rules, by those [RulesFixture] has of its own. */
    private fun ruleWords(language: String): Map<String, String> {
        val sites = mapOf(
            "direct.example.com" to "bank.example",
            "youtube.com" to "video.example",
            "googlevideo.com" to "media.example",
            "telegram.org" to "chat.example"
        )
        val names = when (language) {
            "ru" -> mapOf(
                "YouTube" to "Видео", "Telegram" to "Мессенджер", "Российские сайты" to "Местные сайты"
            )
            "fa" -> mapOf(
                "🇩🇪 Germany" to "🇩🇪 آلمان", "🇫🇮 Finland" to "🇫🇮 فنلاند", "🇳🇱 Netherlands" to "🇳🇱 هلند",
                "🇺🇸 United States" to "🇺🇸 آمریکا", "⚡ Fastest" to "⚡ سریع‌ترین", "YouTube" to "ویدیو",
                "Telegram" to "پیام‌رسان", "Games" to "بازی‌ها", "Russian sites" to "سایت‌های داخلی",
                "Ads" to "تبلیغات", "Everything else" to "بقیه"
            )
            else -> mapOf("YouTube" to "Video", "Telegram" to "Messenger", "Russian sites" to "Local sites")
        }
        return names + sites
    }

    private class Ruled(val fixture: RulesFixture, val models: AppFixture.Models)

    /** A session that goes by the rules of its list, some minutes old. */
    private fun ruled(language: String): Ruled {
        val fixture = RulesFixture(language, reworded = ruleWords(language))
        fun flow(id: Long, site: String, group: String?, server: String, received: Long, rule: Int?, kind: FlowKind) =
            FlowState(id, site, 443, "tcp", rule, group, server, null, 1_000, received, false, kind)
        // The rules by their place in the list: the bank's, video's (both names), the messenger's, the ads' word.
        fixture.control.flows.value = listOf(
            flow(1, "banner.example", fixture.ads, "REJECT", 0, 3, FlowKind.BLOCKED),
            flow(2, "bank.example", null, "DIRECT", 84_000, 0, FlowKind.DIRECT),
            flow(3, "shop.example", fixture.rest, fixture.finland, 310_000, null, FlowKind.SERVER),
            flow(4, "chat.example", fixture.telegram, fixture.netherlands, 640_000, 2, FlowKind.SERVER),
            flow(5, "media.example", fixture.youtube, fixture.germany, 48_500_000, 1, FlowKind.SERVER),
            flow(6, "video.example", fixture.youtube, fixture.germany, 3_100_000, 1, FlowKind.SERVER)
        )
        val tunnel = RulesTunnel(up = true, control = fixture.control)
        val clock = HandClock()
        val models = app.models(fixture.source, tunnel, clock, repository = fixture.repository)
        runBlocking {
            models.home.subscriptionSettingsLoaded.first { it }
            models.home.rules.lists.first { !it.isNullOrEmpty() }
        }
        models.watched(tunnel, clock)
        return Ruled(fixture, models)
    }

    private val served = mapOf(
        "en" to mapOf(
            "FI" to "Finland", "NL" to "Netherlands", "DE" to "Germany", "SE" to "Sweden", "FR" to "France",
            "GB" to "United Kingdom", "PL" to "Poland", "US" to "United States"
        ),
        "ru" to mapOf(
            "FI" to "Финляндия", "NL" to "Нидерланды", "DE" to "Германия", "SE" to "Швеция", "FR" to "Франция",
            "GB" to "Великобритания", "PL" to "Польша", "US" to "США"
        ),
        "fa" to mapOf(
            "FI" to "فنلاند", "NL" to "هلند", "DE" to "آلمان", "SE" to "سوئد", "FR" to "فرانسه",
            "GB" to "بریتانیا", "PL" to "لهستان", "US" to "آمریکا"
        )
    )

    /** The country whose own sites the reader of that language sends past the tunnel. */
    private val home = mapOf("en" to RoutingMode.Global, "ru" to RoutingMode.BypassRussia, "fa" to RoutingMode.BypassIran)

    /** A session by the person's services, over an ordinary list. */
    private fun serviced(language: String, twoRoads: Boolean = false): ServicedApp {
        val said = served.getValue(language)
        val mode = home.getValue(language)
        val fixture = ServicesFixture(
            routes = if (twoRoads) ServicesFixture.pictured.with(ServicesFixture.youtube, ServiceWay.Country("FI", road = Road.Via("RU"))) else ServicesFixture.pictured,
            mode = mode, servers = if (twoRoads) ServicesFixture.ALL_WELL + ServicesFixture.THROUGH else ServicesFixture.ALL_WELL, listName = words.getValue(language).list,
            named = { code -> flagOf(code) + " " + said.getValue(code) }
        )
        val tunnel = RulesTunnel(up = true, control = fixture.control())
        val clock = HandClock()
        val models = app.models(fixture.source, tunnel, clock, repository = fixture.repository)
        runBlocking {
            models.home.subscriptionSettingsLoaded.first { it }
            models.home.serviceLines.first { it != null }
        }
        models.watched(tunnel, clock)
        return ServicedApp(models, fixture.host())
    }

    private class ServicedApp(val models: AppFixture.Models, val host: ServicesSheetsHost)

    /** A sheet of the services over the first screen, as it stands when it is open. */
    @Composable
    private fun Over(session: ServicedApp, sheet: ServicesSheet) {
        App(session.models, AppScreen.Home)
        Box(Modifier.fillMaxSize().background(Color(0xB8030409)), Alignment.BottomCenter) { ServicesSheetSurface(sheet, session.host) }
    }

    @Composable
    private fun App(models: AppFixture.Models, screen: AppScreen) {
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
    }

    @Test fun thePicturesOfTheSite() {
        val dir = renderDir() ?: return
        val ruled = words.keys.associateWith { ruled(it) }
        val serviced = words.keys.associateWith { serviced(it) }
        val byRoad = words.keys.associateWith { serviced(it, twoRoads = true) }
        for (look in listOf(Look.Dark, Look.Light)) inLook(look) {
            for (language in words.keys) {
                fun write(name: String, shape: Phone, content: @Composable () -> Unit) =
                    File(dir, "docs-$name-${look.stored}-$language.png")
                        .writeBytes(renderPng(shape.copy(language = language), content))

                write("main", phone) { Board(language, connected = true, system = "ios") }
                write("window", window) { Board(language, connected = true, system = "windows") }
                write("add", phone) {
                    Board(language, connected = false, system = "ios")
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
                        showCustomLocation = false
                    )
                }
                write("settings", phone) { Settings(language) }
                write("routing", phone) {
                    // The page has no ground of its own: the app stands it on one.
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        RoutingSettingsScreen(settings = rules, enabled = true, onChanged = {}, onBack = {})
                    }
                }
                write("question", phone, question(language))
                val session = ruled.getValue(language)
                write("rules", phone) { App(session.models, AppScreen.Home) }
                write("flows", phone) { App(session.models, AppScreen.Sites(session.fixture.address)) }
                val services = serviced.getValue(language)
                write("services", phone) { App(services.models, AppScreen.Home) }
                write("services-add", phone) { Over(services, ServicesSheet.Add) }
                write("services-country", phone) { Over(services, ServicesSheet.Ways(ServicesFixture.youtube)) }
                write("services-road", phone) { Over(byRoad.getValue(language), ServicesSheet.Ways(ServicesFixture.youtube)) }
                write("services-flows", phone) { App(services.models, AppScreen.Sites(ServicesPlan.ADDRESS)) }
            }
        }
    }

    private companion object {
        const val LIST = "https://lists.example.com/sub/my"
    }
}
