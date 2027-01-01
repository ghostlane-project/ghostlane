package org.olcbox.app.ui.render

import kotlinx.coroutines.delay
import org.olcbox.app.vpn.TrafficCounters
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
import androidx.compose.ui.Modifier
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
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.share.SubscriptionShareItem
import org.olcbox.app.net.LocationKind
import org.olcbox.app.ui.OlcboxAppContent
import org.olcbox.app.ui.components.ApplicationSettingsSheet
import org.olcbox.app.ui.components.RoutingSettingsScreen
import org.olcbox.app.ui.features.home.components.AddConfigurationSheet
import org.olcbox.app.ui.features.home.headerTag
import org.olcbox.app.ui.features.locations.LocationItem
import org.olcbox.app.ui.navigation.AppScreen
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.inLook
import org.olcbox.app.update.AppUpdateSettings
import org.olcbox.app.util.nowMillis

/**
 * The pictures of the documentation site, drawn from the app's own screens: a
 * phone connected, the same in a computer's window, adding servers, settings,
 * routing, the question before a list is added, a list's rules on the first screen
 * and what goes where by them. Each in both looks, in
 * English, Russian and Persian. Written as `docs-<picture>-<look>-<language>.png`
 * when `OLCBOX_RENDER_DIR` names a directory; `site/scripts/pictures.py` then
 * cuts and compresses them (see `site/README.md`).
 *
 * Every server is made up: a country and a flag, a protocol, an address set
 * aside for examples. No meeting service, no provider; the groups and sites of
 * the list with rules are as plain.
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
        delayMs = 143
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
            "direct.example.com" to "bank.example.com",
            "youtube.com" to "video.example.com",
            "googlevideo.com" to "media.example.net",
            "telegram.org" to "chat.example.org"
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
            flow(1, "banner.example.net", fixture.ads, "REJECT", 0, 3, FlowKind.BLOCKED),
            flow(2, "bank.example.com", null, "DIRECT", 84_000, 0, FlowKind.DIRECT),
            flow(3, "shop.example.net", fixture.rest, fixture.finland, 310_000, null, FlowKind.SERVER),
            flow(4, "chat.example.org", fixture.telegram, fixture.netherlands, 640_000, 2, FlowKind.SERVER),
            flow(5, "media.example.net", fixture.youtube, fixture.germany, 48_500_000, 1, FlowKind.SERVER),
            flow(6, "video.example.com", fixture.youtube, fixture.germany, 3_100_000, 1, FlowKind.SERVER)
        )
        val tunnel = RulesTunnel(up = true, control = fixture.control)
        val since = nowMillis()
        tunnel.traffic = {
            val gone = nowMillis() - since
            TrafficCounters(2_600_000_000L + gone * 1_800, 516_000_000L + gone * 140)
        }
        val models = app.models(fixture.source, tunnel, repository = fixture.repository)
        runBlocking {
            models.home.subscriptionSettingsLoaded.first { it }
            models.home.rules.lists.first { !it.isNullOrEmpty() }
            // Some seconds of the session on record, so that the panel shows its speeds.
            models.home.trafficSessionIs(tunnel.connectedSince.value)
            repeat(6) {
                models.home.sampleTraffic()
                delay(1_000)
            }
        }
        return Ruled(fixture, models)
    }

    @Composable
    private fun App(ruled: Ruled, screen: AppScreen) {
        CompositionLocalProvider(LocalLifecycleOwner provides Seen()) {
            OlcboxAppContent(
                homeViewModel = ruled.models.home,
                locationViewModel = ruled.models.locations,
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
                write("rules", phone) { App(session, AppScreen.Home) }
                write("flows", phone) { App(session, AppScreen.Sites(session.fixture.address)) }
            }
        }
    }

    private companion object {
        const val LIST = "https://lists.example.com/sub/my"
    }
}
