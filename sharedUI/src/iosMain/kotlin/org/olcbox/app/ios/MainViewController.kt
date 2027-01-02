package org.olcbox.app.ios

import org.olcbox.app.vpn.ownRequestWay
import org.olcbox.app.ui.features.home.browsableLink
import org.olcbox.app.ui.features.home.localizedSingleMessage
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_cancel
import multiplatform_app.sharedui.generated.resources.action_close
import multiplatform_app.sharedui.generated.resources.action_open_settings
import multiplatform_app.sharedui.generated.resources.camera_off
import multiplatform_app.sharedui.generated.resources.camera_unavailable
import multiplatform_app.sharedui.generated.resources.import_read_failed
import multiplatform_app.sharedui.generated.resources.qr_scan_hint
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.command_connected
import multiplatform_app.sharedui.generated.resources.command_connecting
import multiplatform_app.sharedui.generated.resources.command_disconnected
import multiplatform_app.sharedui.generated.resources.command_open_first
import multiplatform_app.sharedui.generated.resources.command_unlock_first
import multiplatform_app.sharedui.generated.resources.connection_not_connected
import multiplatform_app.sharedui.generated.resources.detail_all_traffic
import multiplatform_app.sharedui.generated.resources.detail_exit
import multiplatform_app.sharedui.generated.resources.detail_not_routed
import multiplatform_app.sharedui.generated.resources.imported_from_qr
import multiplatform_app.sharedui.generated.resources.label_transport
import multiplatform_app.sharedui.generated.resources.plan_traffic
import multiplatform_app.sharedui.generated.resources.servers_added_from_file
import multiplatform_app.sharedui.generated.resources.server_list_added
import multiplatform_app.sharedui.generated.resources.server_list_removed
import multiplatform_app.sharedui.generated.resources.share_location_title
import multiplatform_app.sharedui.generated.resources.share_server_list_title
import multiplatform_app.sharedui.generated.resources.system_vpn
import multiplatform_app.sharedui.generated.resources.system_vpn_summary
import org.jetbrains.compose.resources.getString
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import org.olcbox.app.data.datasource.IosLocationsDataSourceImpl
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.exporter.IosLogExporter
import org.olcbox.app.data.importer.IosConfigImporter
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.sets.IosProviderSets
import org.olcbox.app.data.share.ConfigShareService
import org.olcbox.app.ui.OlcboxAppContent
import org.olcbox.app.ui.components.ApplicationSettingsSheet
import org.olcbox.app.ui.components.ExpiryNoticeAskDialog
import org.olcbox.app.ui.components.selectedServerProviderRoutingCard
import org.olcbox.app.ui.features.home.HomeScreenViewModel
import org.olcbox.app.ui.features.locations.LocationViewModel
import org.olcbox.app.ui.features.locations.subscriptionShareItems
import org.olcbox.app.ui.navigation.AppScreen
import org.olcbox.app.ui.theme.AppLook
import org.olcbox.app.ui.theme.AppTheme
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.net.TransportGroup
import org.olcbox.app.net.transportKind
import org.olcbox.app.update.AppUpdateSettings
import org.olcbox.app.vpn.CommandOutcome
import org.olcbox.app.vpn.ExpiryNoticePlanner
import org.olcbox.app.vpn.IosVpnManager
import org.olcbox.app.vpn.OutsideCommand
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

/** What one refresh of several lists takes to save them all, so that the notices are planned once. */
private const val NOTICES_SETTLE_MILLIS = 1_000L

class IosAppFactory {
    fun createSession(
        platformBridge: IosPlatformBridge,
        olcRtcBridge: IosOlcRtcBridge,
        packetTunnelBridge: IosPacketTunnelBridge,
        lineProbeBridge: IosLineProbeBridge,
        setsBridge: IosSetsBridge
    ): IosAppSession {
        return IosAppSession(platformBridge, olcRtcBridge, packetTunnelBridge, lineProbeBridge, setsBridge)
    }

    fun createViewController(
        platformBridge: IosPlatformBridge,
        olcRtcBridge: IosOlcRtcBridge,
        packetTunnelBridge: IosPacketTunnelBridge,
        lineProbeBridge: IosLineProbeBridge,
        setsBridge: IosSetsBridge
    ): UIViewController {
        return createSession(platformBridge, olcRtcBridge, packetTunnelBridge, lineProbeBridge, setsBridge).createViewController()
    }
}

class IosAppSession internal constructor(
    private val platformBridge: IosPlatformBridge,
    olcRtcBridge: IosOlcRtcBridge,
    private val packetTunnelBridge: IosPacketTunnelBridge,
    lineProbeBridge: IosLineProbeBridge,
    setsBridge: IosSetsBridge
) {
    /**
     * The store, the tunnel's manager and the screens' models: made when the
     * first screen is, or with the first link the system hands over, and not
     * with the session.
     *
     * The session is made in the SwiftUI App's init, and the system may run
     * that on a phone not unlocked since its restart, to have the app ready
     * before anyone opens it. The app's files cannot be read then. The home
     * screen's model reads the intro seen, the accepted disclosure, the
     * subscription settings and the routing once, as it is made, and nothing
     * reads them again: made with the session, it could keep a fresh
     * install's answers for as long as the app ran, show the intro again,
     * and write its defaults over the stored settings at the next change of
     * one. A screen is made, and a link arrives, only once the person has
     * opened the app, which is after the unlock.
     *
     * The store's own wait for a file that cannot be read yet
     * ([IosLocationsDataSourceImpl.loadLocationBundle]) stays, for a read
     * that comes too early all the same.
     */
    private val builtDependencies = lazy {
        IosAppDependencies(platformBridge, olcRtcBridge, packetTunnelBridge, lineProbeBridge, setsBridge)
    }
    private val dependencies by builtDependencies

    fun createViewController(): UIViewController {
        // Asked for here and not in the composition below: the first asking
        // is what makes the models, and they are not made while a screen is
        // being composed.
        val built = dependencies
        countTheDraggedWay()
        return ComposeUIViewController {
            IosApp(platformBridge, built)
        }
    }

    private var stopDressing: (() -> Unit)? = null

    /**
     * Keeps [window] in the chosen look, from this call on. What the system
     * draws there follows the window's style, and so does what Compose reads as
     * the system's: for "like the system" the style is left unspecified, or the
     * screens would be told the window's own choice back.
     */
    fun dressWindow(window: UIWindow) {
        stopDressing?.invoke()
        stopDressing = AppLook.watch { look ->
            window.overrideUserInterfaceStyle = when (look) {
                Look.Dark -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
                Look.Light -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
                Look.System -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
            }
        }
    }

    /**
     * A `ghostlane://add?url=…` (or `proofkit://`) or `https://proofkit.org/add#…` link the system
     * handed to the app: the same import a paste goes through, then the board
     * reloads. The outcome is said out loud either way — a link tapped in a
     * bot is a promise that something will appear.
     */
    fun handleIncomingLink(uri: String) {
        dependencies.homeViewModel.onImportLink(
            uri = uri,
            onComplete = {
                dependencies.locationViewModel.loadLocations {
                    dependencies.homeViewModel.loadCurrentConfig()
                    dependencies.homeViewModel.viewModelScope.launch {
                        platformBridge.showMessage(getString(Res.string.server_list_added))
                    }
                }
            },
            onError = { message -> platformBridge.showMessage(message) }
        )
    }

    /**
     * A command of Shortcuts, Siri or the Action button. It may be what
     * started the app, with no screen and nobody looking.
     *
     * [profileSaved] is whether the phone has the app's VPN profile: saving the
     * first one asks the person, which only an open app can. The models are not
     * made over files iOS still keeps closed, for the reason
     * [builtDependencies] gives.
     */
    fun runCommand(command: OutsideCommand, profileSaved: Boolean, callback: IosCommandCallback) {
        MainScope().launch {
            val outcome = when {
                !builtDependencies.isInitialized() && IosLocationsDataSourceImpl().isClosedUntilUnlock() ->
                    CommandOutcome.Refused(getString(Res.string.command_unlock_first))
                !profileSaved -> CommandOutcome.Refused(getString(Res.string.command_open_first))
                else -> dependencies.homeViewModel.runCommand(command, running = packetTunnelBridge.isRunning())
            }
            callback.onCommandResult(
                IosCommandResult(
                    success = outcome !is CommandOutcome.Refused,
                    stopped = outcome == CommandOutcome.Disconnected,
                    message = when (outcome) {
                        CommandOutcome.Connected -> getString(Res.string.command_connected)
                        CommandOutcome.Disconnected -> getString(Res.string.command_disconnected)
                        CommandOutcome.Connecting -> getString(Res.string.command_connecting)
                        is CommandOutcome.Refused -> outcome.reason
                    }
                )
            )
        }
    }

    /** Whether a connection is being chosen or made. On the main thread. */
    fun isComingUp(): Boolean = builtDependencies.isInitialized() && dependencies.homeViewModel.isComingUp()

    /**
     * Runs the Kotlin/Native collector now, on the caller's thread.
     *
     * The iOS host drops the Compose view controller when the app goes to the
     * background (olcbox#24). Everything the scene owned — the Metal layer,
     * the Skia context, the drawables — is unreachable from that moment, but
     * unreachable is not freed: it stays allocated until the collector runs,
     * and a backgrounded app that allocates nothing gives it no reason to run.
     * The 1.0.423 samples showed exactly that, 180–215 MB still held three and
     * eight seconds into the background, gone only once the foreground began
     * allocating again. This is the host asking for the collection it would
     * otherwise wait for.
     */
    @OptIn(NativeRuntimeApi::class)
    fun collectGarbage() {
        GC.collect()
    }

    fun close() {
        // Nothing was made when no screen ever was, and closing does not make it.
        if (builtDependencies.isInitialized()) dependencies.close()
    }
}

private class IosAppDependencies(
    platformBridge: IosPlatformBridge,
    olcRtcBridge: IosOlcRtcBridge,
    packetTunnelBridge: IosPacketTunnelBridge,
    lineProbeBridge: IosLineProbeBridge,
    setsBridge: IosSetsBridge
) {
    private val locationsDataSource = IosLocationsDataSourceImpl()
    // The log is the manager's, which is made with the lists: by the time a list is read, it is here.
    val locationsRepository = LocationsRepositoryImpl(
        locationsDataSource,
        listGroups = IosProviderSets.listGroups(),
        log = { vpnManager.addLog(it) }
    )
    private val providerSets = IosProviderSets.keeper()
    private val listSets = IosProviderSets.listSets { request ->
        suspendCancellableCoroutine { continuation ->
            setsBridge.convert(
                request,
                object : IosBridgeCallback {
                    override fun onResult(result: IosBridgeResult) {
                        if (continuation.isActive) continuation.resume(result.success)
                    }
                }
            )
        }
    }
    val vpnManager: IosVpnManager = IosVpnManager(locationsRepository, olcRtcBridge, packetTunnelBridge, lineProbeBridge, providerSets, listSets)
    // No AppUpdateService here on purpose — see the comment in IosApp.
    val homeViewModel = HomeScreenViewModel(
        vpnManager = vpnManager,
        locationsRepository = locationsRepository,
        configImporter = IosConfigImporter(platformBridge),
        logExporter = IosLogExporter(platformBridge),
        askForRating = platformBridge::askForRating,
        providerSets = providerSets,
        listSets = listSets
    )
    val locationViewModel = LocationViewModel(locationsRepository, ownRequestWay = { vpnManager.ownRequestWay() })

    /** The last days of a list whose provider asked for notices of them. */
    val expiryNotices = ExpiryNoticePlanner(locationsRepository::getBundle, IosNoticeBoard(platformBridge))

    init {
        // Planned anew after every saved change of the lists, a screen up or not: a
        // refresh brings the provider's newest date, and a list that is gone takes
        // its notices with it, also when the app is left the moment after.
        homeViewModel.viewModelScope.launch {
            locationsRepository.changes.collectLatest {
                delay(NOTICES_SETTLE_MILLIS)
                expiryNotices.update()
            }
        }
    }

    fun close() {
        vpnManager.close()
    }
}

@Composable
private fun IosApp(
    platformBridge: IosPlatformBridge,
    dependencies: IosAppDependencies
) {
    var currentScreen by remember { mutableStateOf<AppScreen>(AppScreen.Home) }
    var isAppSettingsOpen by remember { mutableStateOf(false) }
    var settingsAtRouting by remember { mutableStateOf(false) }
    // No update machinery on iOS. The App Store owns updates here: its version
    // numbers are not the release feed's, an "Update available" sheet over a
    // store build is simply wrong, and pointing anyone at a download page to
    // obtain the app is grounds for rejection. The state below exists only
    // because the shared sheet takes it; `showUpdates = false` means none of it
    // is ever displayed and nothing is ever fetched.
    val updateSettings = remember { AppUpdateSettings() }

    fun reloadLocationsAfterImport(onComplete: () -> Unit = {}) {
        dependencies.locationViewModel.loadLocations {
            dependencies.homeViewModel.loadCurrentConfig(onComplete)
        }
    }

    LaunchedEffect(Unit) {
        dependencies.locationViewModel.loadLocations()
        dependencies.homeViewModel.loadCurrentConfig()
    }

    // The screen is made anew every time the app is come back to: the permission may
    // have changed in Settings meanwhile, and the notices that came have been seen.
    LaunchedEffect(Unit) { dependencies.expiryNotices.update() }

    AppTheme {
        val homeState by dependencies.homeViewModel.state.collectAsState()
        val subscriptionSettings by dependencies.homeViewModel.subscriptionSettings.collectAsState()
        val routingSettings by dependencies.homeViewModel.routingSettings.collectAsState()
        // What the connection actually is, not what it was two rewrites ago.
        // olcRTC ran as an in-app SOCKS endpoint on 127.0.0.1 once; it runs in
        // the packet tunnel extension now, like every other transport, and the
        // port a user could set there is overridden inside the extension. The
        // sheet went on describing "Local SOCKS5 proxy 127.0.0.1:<port>" and
        // offering credentials that changed nothing observable.
        val activeLocation = homeState.selectedLocation?.config
        val connectionSummary = when {
            homeState.isVpnConnected ->
                listOfNotNull(
                    stringResource(Res.string.system_vpn),
                    activeLocation?.transportKind()?.label()
                ).joinToString(" · ")

            else -> stringResource(Res.string.connection_not_connected)
        }
        // Said from callbacks, which cannot read a resource themselves.
        val addedFromFileText = stringResource(Res.string.servers_added_from_file)
        val importedFromQrText = stringResource(Res.string.imported_from_qr)
        val serverListRemovedText = stringResource(Res.string.server_list_removed)
        val locationShareTitle = stringResource(Res.string.share_location_title)
        val serverListShareTitle = stringResource(Res.string.share_server_list_title)
        val scanHint = stringResource(Res.string.qr_scan_hint)
        val cancelText = stringResource(Res.string.action_cancel)
        val closeText = stringResource(Res.string.action_close)
        val openSettingsText = stringResource(Res.string.action_open_settings)
        val cameraOffText = stringResource(Res.string.camera_off)
        val cameraUnavailableText = stringResource(Res.string.camera_unavailable)
        val fileUnreadableText = stringResource(Res.string.import_read_failed)
        val noticesToAsk by dependencies.expiryNotices.toAsk.collectAsState()
        val scope = rememberCoroutineScope()
        // Once a line is up: the list has shown what it is for, and the system is
        // not asking anything else.
        if (noticesToAsk && homeState.isVpnConnected) {
            ExpiryNoticeAskDialog(onContinue = { scope.launch { dependencies.expiryNotices.ask() } })
        }
        fun sayProblem(problem: IosTextProblem) {
            when (problem) {
                // Only the person can turn it on again, and only in Settings.
                IosTextProblem.CAMERA_OFF ->
                    platformBridge.showSettingsMessage(cameraOffText, openSettingsText, closeText)
                IosTextProblem.CAMERA_UNAVAILABLE -> platformBridge.showMessage(cameraUnavailableText)
                IosTextProblem.FILE_UNREADABLE -> platformBridge.showMessage(fileUnreadableText)
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            // One card for the settings and for the home screen's line about it.
            val listRoutingCard = selectedServerProviderRoutingCard(
                homeState.selectedLocation, routingSettings, subscriptionSettings, RoutingMode.entries,
                dependencies.homeViewModel.providerSets
            )
            OlcboxAppContent(
                homeViewModel = dependencies.homeViewModel,
                locationViewModel = dependencies.locationViewModel,
                currentScreen = currentScreen,
                onNavigate = { screen -> currentScreen = screen },
                onToggleClick = {
                    dependencies.homeViewModel.ToggleVpn()
                },
                onImportFileRequested = {
                    platformBridge.pickConfigText(object : IosTextCallback {
                        override fun onSuccess(text: String) {
                            dependencies.homeViewModel.onImportedFile(
                                text = text,
                                onComplete = {
                                    reloadLocationsAfterImport {
                                        platformBridge.showMessage(addedFromFileText)
                                    }
                                },
                                onError = platformBridge::showMessage
                            )
                        }

                        override fun onError(problem: IosTextProblem) = sayProblem(problem)

                        override fun onCancelled() = Unit
                    })
                },
                onImportFromClipboardRequested = { onImported, onError ->
                    dependencies.homeViewModel.onPasteFromClipboard(
                        onComplete = {
                            reloadLocationsAfterImport(onImported)
                        },
                        onError = onError
                    )
                },
                onScanQrRequested = {
                    platformBridge.scanQrCode(scanHint, cancelText, object : IosTextCallback {
                        override fun onSuccess(text: String) {
                            dependencies.homeViewModel.askBeforeImport(
                                rawText = text,
                                onComplete = {
                                    reloadLocationsAfterImport {
                                        platformBridge.showMessage(importedFromQrText)
                                    }
                                },
                                onError = platformBridge::showMessage
                            )
                        }

                        override fun onError(problem: IosTextProblem) = sayProblem(problem)

                        override fun onCancelled() = Unit
                    })
                },
                onShareLocationRequested = { config: LocationConfig ->
                    platformBridge.shareText(locationShareTitle, ConfigShareService.olcRtcUri(config))
                },
                onSaveLogsRequested = { onSaved, onError ->
                    dependencies.homeViewModel.onSaveLogsToFile(
                        target = dependencies.homeViewModel.suggestedLogsFileName(),
                        onSaved = onSaved,
                        onError = onError
                    )
                },
                showAppSettingsButton = true,
                // Guideline 3.1.1. This used to open proofkit.org, where the
                // service is bought, and that is a call to action for a purchase
                // outside In-App Purchase however it is worded — which is what
                // the 2026-08-03 rejection named. The app is unchanged
                // otherwise: a subscription link still arrives by QR, paste or
                // file, exactly as it does in every other client.
                //
                // Nothing here is disabled or greyed out. The row is gone, so
                // there is nothing to explain and nothing to tap.
                showGetSubscription = false,
                // Not on iOS: the app is a client for locations it is given,
                // not an editor for ones typed in by hand.
                showCustomLocation = false,
                onOpenExternalUrl = { url -> browsableLink(url)?.let(platformBridge::openUrl) },
                showSplitTunnelingButton = false,
                canScanQr = true,
                onAppSettingsClick = { isAppSettingsOpen = true },
                onSplitTunnelingClick = {},
                providerRoutingCard = listRoutingCard,
                onRoutingClick = {
                    settingsAtRouting = true
                    isAppSettingsOpen = true
                }
            )

            if (isAppSettingsOpen) {
                val selected = homeState.selectedLocation
                ApplicationSettingsSheet(
                    updateSettings = updateSettings,
                    updateStatusText = null,
                    updateDownloadProgress = null,
                    updateOffer = null,
                    subscriptions = subscriptionShareItems(dependencies.locationViewModel.locations.toList()),
                    logs = dependencies.homeViewModel.logs,
                    connectionSummary = connectionSummary,
                    connectionDetails = listOfNotNull(
                        activeLocation?.transportKind()?.label()?.let { stringResource(Res.string.label_transport) to it },
                        homeState.selectedLocation?.fullName
                            ?.let { TransportGroup.baseName(it) }
                            ?.takeIf { it.isNotBlank() }
                            ?.let { stringResource(Res.string.detail_exit) to it },
                        stringResource(Res.string.plan_traffic) to stringResource(
                            if (homeState.isVpnConnected) Res.string.detail_all_traffic else Res.string.detail_not_routed
                        )
                    ),
                    // No local proxy to configure: the extension carries
                    // everything, and its SOCKS port is internal to it.
                    socksProxySettings = null,
                    isConnectionActive = homeState.isVpnConnected,
                    subscriptionSettings = subscriptionSettings,
                    onSubscriptionSettingsChanged = dependencies.homeViewModel::updateSubscriptionSettings,
                    routingSettings = routingSettings,
                    onRoutingSettingsChanged = dependencies.homeViewModel::updateRoutingSettings,
                    providerRoutingCard = listRoutingCard,
                    startAtRouting = settingsAtRouting,
                    onProviderRoutingChanged = { on ->
                        selected?.subscriptionUrl?.let { url ->
                            dependencies.homeViewModel.updateSubscriptionSettings(
                                subscriptionSettings.withProviderRouting(url, on)
                            ) { dependencies.homeViewModel.restartVpnIfRunning() }
                        }
                    },
                    connectionModeTitle = stringResource(Res.string.system_vpn),
                    connectionModeSummary = stringResource(Res.string.system_vpn_summary),
                    showUpdates = false,
                    onDismiss = {
                        isAppSettingsOpen = false
                        settingsAtRouting = false
                    },
                    onSaveLogsClick = {
                        dependencies.homeViewModel.onSaveLogsToFile(
                            target = dependencies.homeViewModel.suggestedLogsFileName(),
                            onSaved = platformBridge::showMessage,
                            onError = platformBridge::showMessage
                        )
                    },
                    onShareLogsClick = {
                        dependencies.homeViewModel.onShareLogs(
                            onShared = platformBridge::showMessage,
                            onError = platformBridge::showMessage
                        )
                    },
                    // Unreachable with showUpdates = false; no update UI is built.
                    onUpdateIntervalSelected = {},
                    onCheckUpdatesClick = {},
                    onDownloadUpdateClick = {},
                    onLaterUpdateClick = {},
                    onSubscriptionShareClick = { url ->
                        platformBridge.shareText(serverListShareTitle, ConfigShareService.subscriptionQrText(url))
                    },
                    onSubscriptionRefreshClick = { url ->
                        dependencies.homeViewModel.refreshSubscription(url) { report ->
                            reloadLocationsAfterImport {
                                dependencies.homeViewModel.restartVpnAfterRefresh(report)
                                dependencies.homeViewModel.viewModelScope.launch {
                                    platformBridge.showMessage(report.localizedSingleMessage())
                                }
                            }
                        }
                    },
                    onOpenUrl = { url -> browsableLink(url)?.let(platformBridge::openUrl) },
                    onReplayOnboarding = {
                        // The welcome is drawn under the settings: leave them, or
                        // nothing seems to happen.
                        isAppSettingsOpen = false
                        dependencies.homeViewModel.replayOnboarding()
                    },
                    onSubscriptionDeleteClick = { url ->
                        dependencies.homeViewModel.deleteSubscription(url) {
                            reloadLocationsAfterImport {
                                platformBridge.showMessage(
                                    serverListRemovedText
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}
