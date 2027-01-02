package org.olcbox.app.ui.render

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.share.SubscriptionShareItem
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.RuleSide
import org.olcbox.app.net.RulesAdded
import org.olcbox.app.ui.components.AdminPasswordDialog
import org.olcbox.app.ui.components.ApplicationConnectionModeOption
import org.olcbox.app.ui.components.ApplicationSettingsSheet
import org.olcbox.app.ui.components.ApplicationSocksProxySettings
import org.olcbox.app.ui.components.ApplicationUpdateDoneDialog
import org.olcbox.app.ui.components.ApplicationUpdateOfferSheet
import org.olcbox.app.ui.components.CameraRationaleSheet
import org.olcbox.app.ui.components.CustomRulesCard
import org.olcbox.app.ui.components.ProviderRoutingCard
import org.olcbox.app.ui.components.ProviderRoutingCardView
import org.olcbox.app.ui.components.RouterEntry
import org.olcbox.app.ui.components.RouterExportSheet
import org.olcbox.app.ui.components.RoutingSettingsScreen
import org.olcbox.app.ui.components.SubscriptionSettingsScreen
import org.olcbox.app.ui.components.CameraProblem
import org.olcbox.app.ui.components.QrScannerLayout
import org.olcbox.app.ui.components.ComputerConnect
import org.olcbox.app.ui.components.ComputerFirstConnect
import org.olcbox.app.ui.components.VpnDisclosureScreen
import org.olcbox.app.ui.components.kit.pkPageMargins
import org.olcbox.app.ui.components.kit.pkScreenBackground
import org.olcbox.app.ui.features.home.components.AddConfigurationSheet
import org.olcbox.app.ui.features.home.components.LogsSheet
import org.olcbox.app.ui.features.home.rules.GroupRow
import org.olcbox.app.ui.features.home.rules.GroupSheet
import org.olcbox.app.ui.features.home.rules.GroupSheetActions
import org.olcbox.app.ui.features.home.rules.GroupSheetState
import org.olcbox.app.ui.features.home.rules.MemberRow
import org.olcbox.app.ui.features.home.rules.RulesCard
import org.olcbox.app.ui.features.home.rules.RulesCardState
import org.olcbox.app.ui.features.home.rules.OwnSiteRow
import org.olcbox.app.ui.features.home.rules.OwnSitesPage
import org.olcbox.app.ui.features.home.rules.Pending
import org.olcbox.app.ui.features.home.rules.SiteLog
import org.olcbox.app.ui.features.home.rules.SiteRow
import org.olcbox.app.ui.features.home.rules.SiteSheet
import org.olcbox.app.ui.features.home.rules.SiteSheetActions
import org.olcbox.app.ui.features.home.rules.SiteSheetState
import org.olcbox.app.ui.features.home.rules.SitesPage
import org.olcbox.app.ui.features.home.rules.Why
import org.olcbox.app.ui.features.home.rules.WayEnd
import org.olcbox.app.ui.features.home.services.ServicesCard
import org.olcbox.app.ui.features.home.services.ServicesCardActions
import org.olcbox.app.ui.features.home.services.ServicesCardState
import org.olcbox.app.ui.features.home.services.ServicesSheet
import org.olcbox.app.ui.features.home.services.ServicesSheets
import org.olcbox.app.ui.features.home.services.ServicesSitesPage
import org.olcbox.app.ui.features.onboarding.OnboardingScreen
import org.olcbox.app.update.AppUpdateAsset
import org.olcbox.app.update.AppUpdateInfo
import org.olcbox.app.update.AppUpdateSettings
import org.olcbox.app.update.ReleaseChannel
import org.olcbox.app.util.nowMillis

/**
 * The screens that are not the board, each with enough fabricated state to be
 * drawn: what a person meets on the way in, the sheets the header's buttons
 * open, and the settings behind them.
 */
internal object Screens {
    private const val REALITY =
        "vless://11111111-1111-1111-1111-111111111111@198.51.100.7:443?type=tcp&security=reality" +
            "&pbk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&sid=ab&sni=www.example.com&fp=chrome&flow=xtls-rprx-vision#Madrid"

    private val update = AppUpdateInfo(
        channel = ReleaseChannel.Stable,
        version = "1.0.470",
        htmlUrl = "https://example.org/releases/v1.0.470",
        publishedAt = "2026-10-12T10:00:00Z",
        asset = AppUpdateAsset(name = "Ghostlane-1.0.470.dmg", downloadUrl = "https://example.org/g.dmg", sizeBytes = 84_000_000L),
        isUpdateAvailable = true
    )

    private val lists = listOf(
        SubscriptionShareItem(
            url = "https://proofkit.org/sub/0123456789abcdef0123456789abcdef/olcrtc?crypt=1",
            name = "",
            updateIntervalHours = 12,
            lastRefreshAtEpochMs = nowMillis() - 8 * 60_000L,
            locationCount = 30,
            originLink = "olcrtc://crypt1/ZmFicmljYXRlZA"
        ),
        SubscriptionShareItem(
            url = "https://lists.example.org/sub/partner-with-a-long-address",
            name = "@provider-list",
            updateIntervalHours = 24,
            lastRefreshAtEpochMs = nowMillis(),
            locationCount = 3
        )
    )

    /** Both lists filled, the tunnel's past the length that gets a filter. */
    private val providersCard = ProviderRoutingCard(
        listName = "Lab list",
        mode = RoutingMode.BypassRussia,
        modeNotOffered = false,
        direct = 12,
        tunnel = 3,
        dropped = 4,
        on = true,
        blocked = 2,
        sets = ProviderRoutingCard.Sets.Ready(carried = 18, missing = 1)
    )

    private val filledRules = RoutingSettings(
        directRules = listOf("example.com", "203.0.113.0/24", "bank.example.net", "2001:db8::/32", "a-very-long-name-for-a-site-that-wraps.example.co.uk"),
        tunnelRules = List(11) { "site-$it.example.org" }
    )

    @Composable
    private fun RulesCardAlone(card: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).pkPageMargins(24.dp).padding(vertical = 16.dp)) { card() }
    }

    private val log = List(40) { line ->
        "12:0${line % 10}:1$line olcrtc: room de-wb joined, link up in 0.4 s, relay answers, stream $line opened to 203.0.113.$line:443"
    }

    /** The settings, with their way out and their server lists for a test to say. */
    @Composable
    fun Settings(subscriptions: List<SubscriptionShareItem> = lists, onDismiss: () -> Unit = {}) {
        ApplicationSettingsSheet(
            updateSettings = AppUpdateSettings(),
            updateStatusText = "Up to date",
            updateDownloadProgress = null,
            updateOffer = null,
            subscriptions = subscriptions,
            logs = MutableStateFlow(log),
            connectionSummary = "Connected · DE · olcRTC · WB",
            connectionDetails = listOf("Room" to "de-wb", "Carrier" to "WB Stream", "Transport" to "VP8"),
            socksProxySettings = ApplicationSocksProxySettings(username = "ghost", password = "0123456789abcdef"),
            isConnectionActive = true,
            connectionModeOptions = listOf(
                ApplicationConnectionModeOption(id = "vpn", title = "VPN", summary = "The whole device goes through the tunnel"),
                ApplicationConnectionModeOption(id = "proxy", title = "Proxy", summary = "Only apps pointed at the local SOCKS5 port")
            ),
            selectedConnectionModeId = "vpn",
            killSwitch = true,
            onDismiss = onDismiss,
            onSaveLogsClick = {},
            onShareLogsClick = {},
            onUpdateIntervalSelected = {},
            onCheckUpdatesClick = {},
            onDownloadUpdateClick = {},
            onLaterUpdateClick = {},
            onSubscriptionShareClick = {},
            onSubscriptionRouterClick = {},
            onSubscriptionRefreshClick = {}
        )
    }

    /** More server lists than any window has room for. */
    val manyLists: List<SubscriptionShareItem> =
        List(20) { SubscriptionShareItem(url = "https://lists.example.org/sub/$it", name = "List $it", updateIntervalHours = 24, lastRefreshAtEpochMs = nowMillis(), locationCount = 3) }

    private val groupRows = listOf(
        GroupRow("YouTube", false, WayEnd.Server("\uD83C\uDDE9\uD83C\uDDEA Germany"), 43, false),
        GroupRow("Games and everything that plays together", true, WayEnd.Server("A server with a long name, Frankfurt 2"), null, true),
        GroupRow("Russian sites", false, WayEnd.Direct, null, false),
        GroupRow("Ads", false, WayEnd.Block, null, false)
    )

    private val groupSheet = GroupSheetState(
        name = "Games and everything that plays together",
        offersList = true,
        listDecides = true,
        members = listOf(
            MemberRow("A server with a long name, Frankfurt 2", GroupTarget.Server("a"), "VLESS Reality", silent = true, inUse = true),
            MemberRow("Fastest", GroupTarget.Group("Fastest"), standsOn = WayEnd.Server("Finland"), auto = true, delayMs = 38),
            MemberRow("DIRECT", GroupTarget.Direct())
        )
    )

    private val siteRows = listOf(
        SiteRow("rr3---sn-4g5e6nsz.a-very-long-name.example.com", "Games and everything that plays together",
            WayEnd.Server("A server with a long name, Frankfurt 2"), 48_500_000, "org.example.browser", null, 3),
        SiteRow("bank.example", null, WayEnd.Direct, 84_000, null, null, 2),
        SiteRow("ads.example", "Ads", WayEnd.Block, 0, null, null, 1)
    )

    private val siteSheet = SiteSheetState(
        site = "a-very-long-name.example.com",
        choice = null,
        asList = "Games and everything that plays together",
        groups = listOf(MemberRow("Fastest", GroupTarget.Group("Fastest"), standsOn = WayEnd.Server("Finland"), auto = true, delayMs = 38)),
        servers = listOf(MemberRow("A server with a long name, Frankfurt 2", GroupTarget.Server("a"), "VLESS Reality", silent = true))
    )

    /** A person's services over an ordinary list, in which one country does not answer. */
    private val services by lazy { ServicesFixture() }

    val all: Map<String, @Composable () -> Unit> = linkedMapOf(
        "what-goes-where" to {
            SitesPage(siteRows, true, { Why.Named("a-very-long-name.example.com") }, pending = Pending.SITES, {}, {}, {}, {}, ownSites = 3)
        },
        "your-sites" to {
            OwnSitesPage(
                sites = listOf(
                    OwnSiteRow("a-very-long-name.example.com", GroupTarget.Server("A server with a long name, Frankfurt 2"), false),
                    OwnSiteRow("203.0.113.0/24", GroupTarget.Server("Oslo"), true)
                ),
                pending = Pending.LIST, onBack = {}, onAdd = { null }, onSite = {}, onRemove = {}, onApply = {}
            )
        },
        "site-sheet" to {
            SiteSheet(siteSheet, SiteSheetActions(onChoose = {}, running = true), onDismiss = {})
        },
        "rules-card" to {
            // On a screen's ground and in its column, as the card stands on the first screen.
            Column(
                Modifier.fillMaxSize().then(pkScreenBackground()).verticalScroll(rememberScrollState())
                    .pkPageMargins(16.dp).padding(vertical = 16.dp)
            ) {
                RulesCard(RulesCardState(true, groupRows, connections = mutableStateOf(24)), {}, {}, onWhere = {})
                RulesCard(RulesCardState(false, emptyList()), {}, {}, onWhere = null)
            }
        },
        "services-card" to {
            Column(
                Modifier.fillMaxSize().then(pkScreenBackground()).verticalScroll(rememberScrollState())
                    .pkPageMargins(16.dp).padding(vertical = 16.dp)
            ) {
                val actions = ServicesCardActions({}, {}, {}, onWhere = {})
                val view = services.view()
                ServicesCard(ServicesCardState(true, view.rows, view.rest, connections = mutableStateOf(24), onlyBlocked = true), actions)
                ServicesCard(ServicesCardState(false, emptyList(), view.rest), actions)
            }
        },
        "services-add" to { ServicesSheets(ServicesSheet.Add, services.host()) },
        "services-ways" to { ServicesSheets(ServicesSheet.Ways(ServicesFixture.youtube, fromAdd = true, site = "googlevideo.com"), services.host()) },
        "services-rest" to { ServicesSheets(ServicesSheet.Ways(null), services.host()) },
        "services-flows" to {
            ServicesSitesPage(SiteLog().take(services.flowing()), services.lines, services.choice, running = true, onBack = {}, onSite = {})
        },
        "group-sheet" to { GroupSheet(groupSheet, GroupSheetActions(onMeasure = {}, onChoose = {}), onDismiss = {}) },
        "onboarding" to { OnboardingScreen(onFinished = {}, onAddServerList = {}) },
        "onboarding-iphone" to { OnboardingScreen(onFinished = {}, onAddServerList = {}, picksProtocol = false) },
        "onboarding-no-scan" to { OnboardingScreen(onFinished = {}, onAddServerList = {}, canScanQr = false) },
        "first-connect-windows" to {
            VpnDisclosureScreen(
                onAccept = {},
                onDecline = {},
                computer = ComputerFirstConnect(ComputerConnect.WholeWindows, onUseProxy = {})
            )
        },
        "first-connect-proxy" to {
            VpnDisclosureScreen(onAccept = {}, onDecline = {}, computer = ComputerFirstConnect(ComputerConnect.Proxy))
        },
        "scanner" to { QrScannerLayout(problem = null, onBack = {}, onOpenSettings = {}) {} },
        "scanner-refused" to { QrScannerLayout(problem = CameraProblem.Refused, onBack = {}, onOpenSettings = {}) {} },
        "disclosure" to { VpnDisclosureScreen(onAccept = {}, onDecline = {}) },
        "add" to {
            AddConfigurationSheet(
                canScanQr = true,
                hasSubscriptions = true,
                onDismiss = {},
                onScanQrClick = {},
                onPasteLinkClick = {},
                onImportFileClick = {},
                onImportFromPhoneClick = {},
                onUpdateSubscriptionsClick = {},
                onAddCustomLocationClick = {},
                onGetSubscriptionClick = {},
                showGetSubscription = false,
                showCustomLocation = true
            )
        },
        "camera" to { CameraRationaleSheet(onContinue = {}) },
        "lists" to { SubscriptionSettingsScreen(settings = SubscriptionSettings(), onChanged = {}) },
        // The sentence about rooms is drawn on every one: whether it is there is the system's, not the picture's.
        "routing" to { RoutingSettingsScreen(settings = RoutingSettings(), enabled = true, onChanged = {}, onBack = {}) },
        "routing-rules-filled" to {
            RoutingSettingsScreen(settings = filledRules, enabled = true, onChanged = {}, onBack = {})
        },
        "routing-rules-unclear" to {
            RulesCardAlone {
                CustomRulesCard(
                    settings = RoutingSettings(directRules = listOf("example.com", "203.0.113.0/24"), tunnelRules = listOf("news.example.org")),
                    enabled = true,
                    onChanged = {},
                    initialInput = "sunny-day\n300.1.1.1",
                    initialSide = RuleSide.Tunnel,
                    initialReport = RulesAdded(RoutingSettings(), added = 3, moved = 1, already = 0, unclear = listOf("sunny-day", "300.1.1.1"))
                )
            }
        },
        "routing-rules-off" to {
            RulesCardAlone {
                CustomRulesCard(settings = filledRules, enabled = false, onChanged = {})
            }
        },
        "routing-provider" to {
            RoutingSettingsScreen(
                settings = RoutingSettings(directRules = listOf("mine.example")),
                enabled = true,
                onChanged = {},
                onBack = {},
                providerCard = providersCard,
                onProviderRoutingChanged = {}
            )
        },
        "routing-provider-open" to {
            RulesCardAlone { ProviderRoutingCardView(card = providersCard, enabled = true, onChanged = {}, initiallyOpen = true) }
        },
        "logs" to {
            LogsSheet(
                logs = log,
                verboseDebugLogs = false,
                onVerboseDebugLogsChanged = {},
                chromeDtls = false,
                onChromeDtlsChanged = {},
                onSaveClick = {},
                onShareClick = {},
                onDismiss = {}
            )
        },
        "settings" to { Settings() },
        "update" to { ApplicationUpdateOfferSheet(info = update, downloadProgress = 0.4f, onLater = {}, onDownload = {}) },
        "update-replaced" to { ApplicationUpdateDoneDialog(savedFile = null, onQuit = {}, onClose = {}) },
        "update-saved" to {
            ApplicationUpdateDoneDialog(
                savedFile = "/home/anna/.olcbox/updates/Ghostlane-1.0.560-linux-amd64.AppImage",
                onQuit = {},
                onClose = {}
            )
        },
        "router" to {
            RouterExportSheet(
                entries = listOf(
                    RouterEntry("🇪🇸 ES · Madrid", REALITY, LinkParser.parse(REALITY)!!),
                    RouterEntry("🇳🇱 Netherlands-Amsterdam-03", REALITY, LinkParser.parse(REALITY)!!)
                ),
                onCopy = {},
                onDismiss = {}
            )
        },
        "admin" to { AdminPasswordDialog(onDismiss = {}, onSubmit = { false }) }
    )
}
