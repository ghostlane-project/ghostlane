package org.olcbox.app.ui.activities

import org.olcbox.app.update.updateDownloadProblem
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.ui.components.RouterExportSheet
import org.olcbox.app.ui.components.selectedServerProviderRoutingCard
import org.olcbox.app.ui.components.routerEntries
import org.olcbox.app.ui.tv.isTelevision
import org.olcbox.app.ui.tv.hasCamera
import org.olcbox.app.ui.tv.PhoneImportSheet
import org.olcbox.app.ui.features.home.localizedSingleMessage
import multiplatform_app.sharedui.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.location_qr
import multiplatform_app.sharedui.generated.resources.no_browser
import multiplatform_app.sharedui.generated.resources.qr_imported
import multiplatform_app.sharedui.generated.resources.server_list_added
import multiplatform_app.sharedui.generated.resources.server_list_qr
import multiplatform_app.sharedui.generated.resources.servers_added_from_file
import multiplatform_app.sharedui.generated.resources.server_list_removed
import multiplatform_app.sharedui.generated.resources.share_no_server_list
import multiplatform_app.sharedui.generated.resources.update_allow_install
import multiplatform_app.sharedui.generated.resources.update_already_downloaded
import multiplatform_app.sharedui.generated.resources.update_available_version
import multiplatform_app.sharedui.generated.resources.update_check_failed
import multiplatform_app.sharedui.generated.resources.update_checking
import multiplatform_app.sharedui.generated.resources.update_downloading
import multiplatform_app.sharedui.generated.resources.update_installing
import multiplatform_app.sharedui.generated.resources.update_service_unavailable
import multiplatform_app.sharedui.generated.resources.update_up_to_date
import org.jetbrains.compose.resources.getString
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import androidx.datastore.preferences.core.edit
import org.olcbox.app.net.SharedText
import org.olcbox.app.ui.components.NotificationAskDialog
import org.olcbox.app.vpn.NotificationAsk
import org.olcbox.app.vpn.data.KEY_NOTIFICATION_ASKED
import org.olcbox.app.vpn.data.vpnPrefDataStore
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import org.olcbox.app.admin.AdminState
import org.olcbox.app.data.datasource.AndroidLocations
import org.olcbox.app.data.share.ConfigShareService
import org.olcbox.app.ui.components.kit.PkBrand
import org.olcbox.app.update.AndroidUpdateSettingsStore
import org.olcbox.app.update.AppUpdateInfo
import org.olcbox.app.update.AppUpdateSettings
import org.olcbox.app.update.AppUpdateService
import org.olcbox.app.update.AndroidUpdateInstaller
import org.olcbox.app.update.identity
import org.olcbox.app.update.isDownloaded
import org.olcbox.app.update.isUpdateCheckDue
import org.olcbox.app.update.shouldShowOffer
import org.olcbox.app.ui.OlcboxAppContent
import org.olcbox.app.ui.components.ApplicationUpdateOfferSheet
import org.olcbox.app.ui.features.home.HomeScreenViewModel
import org.olcbox.app.ui.features.home.LocalSellerButtons
import org.olcbox.app.ui.features.home.browsableLink
import org.olcbox.app.ui.features.locations.LocationViewModel
import org.olcbox.app.ui.features.locations.subscriptionShareItems
import org.olcbox.app.ui.navigation.AppScreen
import org.olcbox.app.vpn.AndroidConnectionMode
import org.olcbox.app.vpn.AndroidSplitTunnelList
import org.olcbox.app.vpn.AndroidSplitTunnelMode
import org.olcbox.app.vpn.AndroidVpnManager
import org.olcbox.app.vpn.ExpiryNotifier

@Composable
fun AndroidMainScreen(
    viewModel: HomeScreenViewModel,
    locationViewModel: LocationViewModel,
    vpnManager: AndroidVpnManager,
    appUpdateService: AppUpdateService? = null,
    /** An import link the activity received; taken once, then cleared. */
    pendingImportLink: MutableStateFlow<String?>? = null,
    /** Plain text another app shared to us; anyone's, taken once, then cleared. */
    pendingSharedText: MutableStateFlow<String?>? = null,
    /**
     * Whether a seller's block under its list carries its button. False in the
     * build Google Play distributes ([LocalSellerButtons] says why).
     */
    sellerButtons: Boolean = true
) {
    CompositionLocalProvider(LocalSellerButtons provides sellerButtons) {
        AndroidMainScreenContent(
            viewModel = viewModel,
            locationViewModel = locationViewModel,
            vpnManager = vpnManager,
            appUpdateService = appUpdateService,
            pendingImportLink = pendingImportLink,
            pendingSharedText = pendingSharedText
        )
    }
}

@Composable
private fun AndroidMainScreenContent(
    viewModel: HomeScreenViewModel,
    locationViewModel: LocationViewModel,
    vpnManager: AndroidVpnManager,
    appUpdateService: AppUpdateService?,
    pendingImportLink: MutableStateFlow<String?>?,
    pendingSharedText: MutableStateFlow<String?>?
) {

    var currentScreenRoute by rememberSaveable { mutableStateOf("home") }
    var currentLocationId by rememberSaveable { mutableStateOf<String?>(null) }

    // The list a page of its rules is of.
    var currentListAddress by rememberSaveable { mutableStateOf("") }
    var ownSitesFromSites by rememberSaveable { mutableStateOf(false) }

    val currentScreen: AppScreen =
        when (currentScreenRoute) {
            "location_settings" -> AppScreen.LocationSettings(currentLocationId)
            "sites" -> AppScreen.Sites(currentListAddress)
            "own_sites" -> AppScreen.OwnSites(currentListAddress, ownSitesFromSites)
            else -> AppScreen.Home
        }

    val navigate: (AppScreen) -> Unit = { screen ->
        when (screen) {
            AppScreen.Home -> {
                currentScreenRoute = "home"
                currentLocationId = null
            }
            is AppScreen.LocationSettings -> {
                currentScreenRoute = "location_settings"
                currentLocationId = screen.locationId
            }
            is AppScreen.Sites -> {
                currentScreenRoute = "sites"
                currentListAddress = screen.address
            }
            is AppScreen.OwnSites -> {
                currentScreenRoute = "own_sites"
                currentListAddress = screen.address
                ownSitesFromSites = screen.fromSites
            }
        }
    }

    val context = LocalContext.current
    // A TV has no camera to scan with and no clipboard worth the name: it takes a
    // server list from a phone on the same network instead.
    val television = remember(context) { context.isTelevision() }
    val camera = remember(context) { context.hasCamera() }
    var phoneImportOpen by rememberSaveable { mutableStateOf(false) }
    var routerExportUrl by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Android's permission to notify, asked for after a first Connect with one
    // line of our own before it. The connection goes on whatever the answer.
    var askNotifications by rememberSaveable { mutableStateOf(false) }
    val notificationRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    fun askForNotificationsOnce() {
        scope.launch {
            val asked = context.vpnPrefDataStore.data.first()[KEY_NOTIFICATION_ASKED] == true
            val granted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (NotificationAsk.due(Build.VERSION.SDK_INT, granted, television, asked)) {
                context.vpnPrefDataStore.edit { it[KEY_NOTIFICATION_ASKED] = true }
                askNotifications = true
            }
        }
    }

    // A list's last days are told when the screen opens and after every saved change
    // of the lists (a refresh brings the provider's newest date); the notifier decides
    // what, if anything, is due, and never throws.
    LaunchedEffect(Unit) {
        val repository = AndroidLocations.repository(context.applicationContext)
        repository.changes.collect { ExpiryNotifier.check(context, repository) }
    }

    val connectionMode by vpnManager.connectionMode.collectAsState()
    val proxySettings by vpnManager.proxySettings.collectAsState()
    val splitTunnelSettings by vpnManager.splitTunnelSettings.collectAsState()
    val installedApps by vpnManager.installedApps.collectAsState()
    val homeState by viewModel.state.collectAsState()
    val subscriptionSettings by viewModel.subscriptionSettings.collectAsState()
    val routingSettings by viewModel.routingSettings.collectAsState()
    val logs by viewModel.logs.collectAsState()
    val pendingLogSaveCallbacks = remember {
        mutableStateOf<Pair<(String) -> Unit, (String) -> Unit>?>(null)
    }
    val pendingVpnAction = remember {
        mutableStateOf<PendingVpnPermissionAction?>(null)
    }
    var isAppSettingsOpen by rememberSaveable { mutableStateOf(false) }
    var appSettingsInitialRoute by rememberSaveable { mutableStateOf(AppSettingsInitialRoute.Hub) }
    var shareSheetPayload by remember { mutableStateOf<Pair<String, String>?>(null) }
    var splitTunnelRestartPending by rememberSaveable { mutableStateOf(false) }
    val updateSettingsStore = remember(context) {
        AndroidUpdateSettingsStore(context)
    }
    val updateInstaller = remember(context, vpnManager) {
        AndroidUpdateInstaller(context) {
            vpnManager.subscriptionFetchProxy()
        }
    }
    var updateSettings by remember { mutableStateOf(AppUpdateSettings()) }
    var updateStatusText by remember { mutableStateOf<String?>(null) }
    var updateDownloadProgress by remember { mutableStateOf<Float?>(null) }
    var downloadProblem by remember { mutableStateOf<String?>(null) }
    var updateOffer by remember { mutableStateOf<AppUpdateInfo?>(null) }
    var relaunchAfterInstall by remember { mutableStateOf(false) }
    val subscriptionRows = subscriptionShareItems(locationViewModel.locations.toList())

    val updateInstallLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result: ActivityResult ->
        if (relaunchAfterInstall && result.resultCode == Activity.RESULT_OK) {
            relaunchAfterInstall = false
            updateInstaller.relaunchIntent()?.let { intent ->
                runCatching { context.startActivity(intent) }
            }
        } else {
            relaunchAfterInstall = false
        }
    }

    fun markSplitTunnelChanged() {
        if (homeState.isVpnConnected && connectionMode == AndroidConnectionMode.Tun) {
            splitTunnelRestartPending = true
        }
    }

    fun applyPendingSplitTunnelRestart() {
        if (splitTunnelRestartPending && homeState.isVpnConnected && connectionMode == AndroidConnectionMode.Tun) {
            viewModel.restartVpnIfRunning()
        }
        splitTunnelRestartPending = false
    }

    suspend fun saveUpdateSettings(settings: AppUpdateSettings) {
        val normalized = settings.normalized()
        updateSettings = normalized
        updateSettingsStore.save(normalized)
    }

    // Said from callbacks, which cannot read a resource themselves.
    val serverListAddedText = stringResource(Res.string.server_list_added)
    val qrImportedText = stringResource(Res.string.qr_imported)
    val addedFromFileText = stringResource(Res.string.servers_added_from_file)
    val noBrowserText = stringResource(Res.string.no_browser)
    val serverListRemovedText = stringResource(Res.string.server_list_removed)
    val locationQrTitle = stringResource(Res.string.location_qr)
    val serverListQrTitle = stringResource(Res.string.server_list_qr)

    // A web address to the system browser, and nothing else.
    val openWebPage: (String) -> Unit = { url ->
        browsableLink(url)?.let { link ->
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(link))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure {
                Toast.makeText(context, noBrowserText, Toast.LENGTH_SHORT).show()
            }
        }
    }

    suspend fun showUpdateResult(info: AppUpdateInfo) {
        if (info.isDownloaded(updateSettings)) {
            updateOffer = null
            updateStatusText = getString(Res.string.update_already_downloaded)
        } else if (info.isUpdateAvailable) {
            updateOffer = info
            updateStatusText = getString(Res.string.update_available_version, info.version)
        } else {
            updateOffer = null
            updateStatusText = getString(Res.string.update_up_to_date)
        }
    }

    fun checkUpdate(manual: Boolean) {
        val service = appUpdateService
        if (service == null) {
            scope.launch { updateStatusText = getString(Res.string.update_service_unavailable) }
            return
        }
        scope.launch {
            val previousSettings = updateSettings
            val checkStartedAt = kotlin.time.Clock.System.now().toEpochMilliseconds()
            if (!manual && !previousSettings.isUpdateCheckDue(checkStartedAt)) return@launch

            updateStatusText = getString(Res.string.update_checking)
            val result = service.check(
                previousSettings.channel,
                vpnManager.subscriptionFetchProxy()
            )
            val checkedAt = kotlin.time.Clock.System.now().toEpochMilliseconds()
            val checkedSettings = previousSettings.copy(lastCheckAtEpochMs = checkedAt).normalized()
            saveUpdateSettings(checkedSettings)
            result.fold(
                onSuccess = { info ->
                    if (manual || info.shouldShowOffer(previousSettings, checkedAt)) {
                        showUpdateResult(info)
                    } else {
                        updateOffer = null
                        updateStatusText = null
                    }
                },
                onFailure = { error ->
                    android.util.Log.w("Update", "check failed", error)
                    updateStatusText = getString(Res.string.update_check_failed)
                }
            )
        }
    }

    fun downloadUpdate(info: AppUpdateInfo) {
        scope.launch {
            downloadProblem = null
            if (!updateInstaller.canRequestPackageInstalls()) {
                updateInstaller.openUnknownSourcesSettings()
                updateStatusText = getString(Res.string.update_allow_install)
                Toast.makeText(context, updateStatusText, Toast.LENGTH_LONG).show()
                return@launch
            }

            updateDownloadProgress = 0f
            updateStatusText = getString(Res.string.update_downloading, info.asset.name)
            val result = updateInstaller.download(info.asset) { progress ->
                updateDownloadProgress = progress
            }
            val file = result.getOrElse { error ->
                android.util.Log.w("Update", "download failed", error)
                updateStatusText = updateDownloadProblem(error)
                updateDownloadProgress = null
                downloadProblem = updateStatusText
                return@launch
            }
            updateStatusText = getString(Res.string.update_installing, info.asset.name)
            saveUpdateSettings(
                updateSettings.copy(
                    lastSeenUpdateVersion = info.identity(),
                    lastDownloadedUpdateVersion = info.identity()
                )
            )
            updateOffer = null
            updateDownloadProgress = null
            relaunchAfterInstall = true
            updateInstallLauncher.launch(updateInstaller.installIntent(file))
        }
    }

    fun postponeUpdate(info: AppUpdateInfo) {
        scope.launch {
            saveUpdateSettings(updateSettings.copy(lastSeenUpdateVersion = info.identity()))
            downloadProblem = null
            updateOffer = null
        }
    }

    LaunchedEffect(appUpdateService) {
        val loaded = updateSettingsStore.load()
        updateSettings = loaded
        if (appUpdateService != null) {
            checkUpdate(manual = false)
        }
    }

    fun reloadLocationsAfterImport(onComplete: () -> Unit = {}) {
        locationViewModel.loadLocations {
            viewModel.loadCurrentConfig(onComplete)
        }
    }

    // A link from a bot or a panel goes through the same import as a paste;
    // the person sees the list appear, or a toast saying why not.
    if (pendingImportLink != null) {
        LaunchedEffect(pendingImportLink) {
            pendingImportLink.collect { link ->
                if (link == null) return@collect
                pendingImportLink.value = null
                viewModel.onImportLink(
                    uri = link,
                    onComplete = {
                        reloadLocationsAfterImport {
                            Toast.makeText(context, serverListAddedText, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onError = { message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
                )
            }
        }
    }

    // Text shared from a chat or a browser goes through the same question as a
    // pressed link, when there is a server list in it at all.
    if (pendingSharedText != null) {
        val noServerListText = stringResource(Res.string.share_no_server_list)
        LaunchedEffect(pendingSharedText) {
            pendingSharedText.collect { text ->
                if (text == null) return@collect
                pendingSharedText.value = null
                val payload = SharedText.importPayload(text)
                if (payload == null) {
                    Toast.makeText(context, noServerListText, Toast.LENGTH_LONG).show()
                    return@collect
                }
                viewModel.askBeforeImport(
                    rawText = payload,
                    onComplete = {
                        reloadLocationsAfterImport {
                            Toast.makeText(context, serverListAddedText, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onError = { message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
                )
            }
        }
    }

    val vpnRequestLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result: ActivityResult ->
        if (result.resultCode == Activity.RESULT_OK) {
            when (val action = pendingVpnAction.value) {
                PendingVpnPermissionAction.Toggle -> {
                    viewModel.ToggleVpn()
                    askForNotificationsOnce()
                }
                is PendingVpnPermissionAction.RestartWithMode -> {
                    vpnManager.selectConnectionMode(action.mode)
                    viewModel.restartVpnIfRunning()
                }
                null -> Unit
            }
        } else if (pendingVpnAction.value is PendingVpnPermissionAction.Toggle) {
            viewModel.cancelPendingLowest()
        }
        pendingVpnAction.value = null
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            viewModel.onFileSelected(
                fileSource = it,
                onComplete = {
                    reloadLocationsAfterImport {
                        Toast.makeText(context, addedFromFileText, Toast.LENGTH_SHORT).show()
                    }
                },
                onError = { message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
            )
        }
    }

    val qrScannerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result: ActivityResult ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult

        val rawText = result.data?.getStringExtra(QrScannerActivity.EXTRA_QR_TEXT)
            ?.trim()
            .orEmpty()

        if (rawText.isBlank()) return@rememberLauncherForActivityResult

        // A code seen by the camera is outside the person's own typing: it asks first.
        viewModel.askBeforeImport(
            rawText = rawText,
            onComplete = {
                reloadLocationsAfterImport {
                    Toast.makeText(context, qrImportedText, Toast.LENGTH_SHORT).show()
                }
            },
            onError = { message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
        )
    }

    val logSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        val callbacks = pendingLogSaveCallbacks.value
        pendingLogSaveCallbacks.value = null
        if (uri == null || callbacks == null) return@rememberLauncherForActivityResult

        viewModel.onSaveLogsToFile(
            target = uri,
            onSaved = callbacks.first,
            onError = callbacks.second
        )
    }

    fun navigateHomeFromLocationSettings() {
        viewModel.loadCurrentConfig()
        navigate(AppScreen.Home)
    }

    BackHandler(enabled = currentScreen is AppScreen.LocationSettings) {
        navigateHomeFromLocationSettings()
    }

    // One card for the settings and for the home screen's line about it.
    val listRoutingCard = selectedServerProviderRoutingCard(
        // By a list's rules its routing profile does not apply.
        selected = homeState.selectedLocation.takeUnless { homeState.byListsRules },
        routing = routingSettings,
        settings = subscriptionSettings,
        offered = RoutingMode.entries,
        sets = viewModel.providerSets
    )

    OlcboxAppContent(
        homeViewModel = viewModel,
        locationViewModel = locationViewModel,
        currentScreen = currentScreen,
        onNavigate = navigate,
        onToggleClick = {
            val prepIntent = if (connectionMode == AndroidConnectionMode.Tun) {
                VpnService.prepare(context)
            } else {
                null
            }
            if (prepIntent != null) {
                pendingVpnAction.value = PendingVpnPermissionAction.Toggle
                vpnRequestLauncher.launch(prepIntent)
            } else {
                val connects = !homeState.isVpnConnected && !homeState.isVpnLoading
                viewModel.ToggleVpn()
                if (connects) askForNotificationsOnce()
            }
        },
        onImportFileRequested = {
            filePickerLauncher.launch("*/*")
        },
        onImportFromClipboardRequested = { onImported, onError ->
            viewModel.onPasteFromClipboard(
                onComplete = {
                    reloadLocationsAfterImport(onImported)
                },
                onError = onError
            )
        },
        onScanQrRequested = {
            qrScannerLauncher.launch(Intent(context, QrScannerActivity::class.java))
        },
        onShareLocationRequested = { config ->
            shareSheetPayload = locationQrTitle to ConfigShareService.olcRtcUri(config)
        },
        onSaveLogsRequested = { onSaved, onError ->
            pendingLogSaveCallbacks.value = onSaved to onError
            logSaveLauncher.launch(viewModel.suggestedLogsFileName())
        },
        showAppSettingsButton = true,
        // A list's own buttons (its provider's page and support, a seller's
        // button): a web address to the system browser, and nothing else.
        onOpenExternalUrl = openWebPage,
        onGetSubscriptionClick = {
            runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(PkBrand.siteUrl))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.onFailure {
                Toast.makeText(context, noBrowserText, Toast.LENGTH_SHORT).show()
            }
        },
        // The call to action to go and buy a subscription is gone from every
        // platform, not only the one that was made to remove it. It went first on
        // iOS because App Review 3.1.1 required it there; leaving it standing on
        // Android and desktop meant the same app asked for money in two places
        // and not in a third, which is a difference nobody chose.
        showGetSubscription = false,
        showSplitTunnelingButton = false,
        canScanQr = camera,
        onImportFromPhoneRequested = if (television || !camera) ({ phoneImportOpen = true }) else null,
        onAppSettingsClick = {
            appSettingsInitialRoute = AppSettingsInitialRoute.Hub
            isAppSettingsOpen = true
        },
        onSplitTunnelingClick = {
            appSettingsInitialRoute = AppSettingsInitialRoute.SplitTunneling
            isAppSettingsOpen = true
        },
        providerRoutingCard = listRoutingCard,
        onRoutingClick = {
            appSettingsInitialRoute = AppSettingsInitialRoute.Routing
            isAppSettingsOpen = true
        }
    )

    shareSheetPayload?.let { (title, payload) ->
        AndroidConfigShareSheet(
            title = title,
            payload = payload,
            onDismiss = { shareSheetPayload = null }
        )
    }

    routerExportUrl?.let { url ->
        RouterExportSheet(
            entries = routerEntries(locationViewModel.locations.toList(), url),
            onCopy = viewModel::copyToClipboard,
            onDismiss = { routerExportUrl = null }
        )
    }

    if (phoneImportOpen) {
        PhoneImportSheet(
            onLink = { link ->
                phoneImportOpen = false
                // Sent from another device over the network: it asks first.
                viewModel.askBeforeImport(
                    rawText = link,
                    onComplete = {
                        reloadLocationsAfterImport {
                            Toast.makeText(context, serverListAddedText, Toast.LENGTH_SHORT).show()
                        }
                    },
                    onError = { message -> Toast.makeText(context, message, Toast.LENGTH_LONG).show() }
                )
            },
            onDismiss = { phoneImportOpen = false }
        )
    }

    updateOffer?.let { info ->
        ApplicationUpdateOfferSheet(
            info = info,
            downloadProgress = updateDownloadProgress,
            onLater = { postponeUpdate(info) },
            onDownload = { downloadUpdate(info) },
            problem = downloadProblem
        )
    }

    if (askNotifications) {
        NotificationAskDialog(
            onContinue = {
                askNotifications = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onLater = { askNotifications = false }
        )
    }

    if (isAppSettingsOpen) {
        // Also after the screen was built again, which opens without the Settings button.
        LaunchedEffect(Unit) { vpnManager.refreshInstalledApps() }
        AppSettingsSheet(
            initialRoute = appSettingsInitialRoute,
            selectedMode = connectionMode,
            proxySettings = proxySettings,
            splitTunnelSettings = splitTunnelSettings,
            installedApps = installedApps,
            logs = logs,
            showUpdates = appUpdateService != null,
            updateSettings = updateSettings,
            updateStatusText = updateStatusText,
            updateDownloadProgress = updateDownloadProgress,
            subscriptions = subscriptionRows,
            subscriptionSettings = subscriptionSettings,
            onSubscriptionSettingsChanged = viewModel::updateSubscriptionSettings,
            routingSettings = routingSettings,
            onRoutingSettingsChanged = viewModel::updateRoutingSettings,
            providerRoutingCard = listRoutingCard,
            onProviderRoutingChanged = { on ->
                // The switch is the person's own, kept by the list's address. A
                // running tunnel starts again once it is saved, as it does for a
                // change of the user's own routing: the start reads what is stored.
                homeState.selectedLocation?.subscriptionUrl?.let { url ->
                    viewModel.updateSubscriptionSettings(subscriptionSettings.withProviderRouting(url, on)) {
                        viewModel.restartVpnIfRunning()
                    }
                }
            },
            enabled = !homeState.isVpnLoading,
            isConnectionActive = homeState.isVpnConnected,
            onDismiss = {
                isAppSettingsOpen = false
                applyPendingSplitTunnelRestart()
            },
            onSaveLogsClick = {
                val showToast: (String) -> Unit = { message ->
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
                pendingLogSaveCallbacks.value = showToast to showToast
                logSaveLauncher.launch(viewModel.suggestedLogsFileName())
            },
            onShareLogsClick = {
                val showToast: (String) -> Unit = { message ->
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
                viewModel.onShareLogs(showToast, showToast)
            },
            onUpdateIntervalSelected = { hours ->
                scope.launch {
                    saveUpdateSettings(updateSettings.copy(intervalHours = hours))
                }
            },
            onCheckUpdatesClick = {
                checkUpdate(manual = true)
            },
            onOpenUrl = openWebPage,
            onReplayOnboarding = {
                // The welcome is drawn under the settings: leave them, or
                // nothing seems to happen.
                isAppSettingsOpen = false
                applyPendingSplitTunnelRestart()
                viewModel.replayOnboarding()
            },
            onSubscriptionRouterClick = { url -> routerExportUrl = url },
            onSubscriptionShareClick = { url ->
                shareSheetPayload = serverListQrTitle to ConfigShareService.subscriptionQrText(url)
            },
            onSubscriptionRefreshClick = { url ->
                viewModel.refreshSubscription(url) { report ->
                    reloadLocationsAfterImport {
                        viewModel.restartVpnAfterRefresh(report)
                        scope.launch {
                            Toast.makeText(
                                context,
                                report.localizedSingleMessage(),
                                if (report.hasFailures) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            },
            onSubscriptionDeleteClick = { url ->
                viewModel.deleteSubscription(url) {
                    reloadLocationsAfterImport {
                        Toast.makeText(
                            context,
                            serverListRemovedText,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            },
            onModeSelected = { mode ->
                if (mode != connectionMode && homeState.isVpnConnected) {
                    val prepIntent = if (mode == AndroidConnectionMode.Tun) {
                        VpnService.prepare(context)
                    } else {
                        null
                    }
                    if (prepIntent != null) {
                        pendingVpnAction.value = PendingVpnPermissionAction.RestartWithMode(mode)
                        vpnRequestLauncher.launch(prepIntent)
                    } else {
                        vpnManager.selectConnectionMode(mode)
                        viewModel.restartVpnIfRunning()
                    }
                } else if (mode != connectionMode) {
                    vpnManager.selectConnectionMode(mode)
                }
            },
            onProxySettingsSaved = { host, username, password, port ->
                vpnManager.updateProxySettings(host, username, password, port)
                if (homeState.isVpnConnected) {
                    viewModel.restartVpnIfRunning()
                }
            },
            onProxyPasswordRegenerated = {
                vpnManager.regenerateProxyPassword()
                if (homeState.isVpnConnected) {
                    viewModel.restartVpnIfRunning()
                }
            },
            onSplitTunnelModeSelected = { mode: AndroidSplitTunnelMode ->
                vpnManager.selectSplitTunnelMode(mode)
                markSplitTunnelChanged()
            },
            onSplitTunnelAppToggled = { list: AndroidSplitTunnelList, packageName: String ->
                vpnManager.toggleSplitTunnelApp(list, packageName)
                markSplitTunnelChanged()
            },
            onSplitTunnelAppsSelected = { list: AndroidSplitTunnelList, packages: Set<String> ->
                vpnManager.setSplitTunnelApps(list, packages)
                markSplitTunnelChanged()
            }
        )
    }
}

private sealed class PendingVpnPermissionAction {
    object Toggle : PendingVpnPermissionAction()
    data class RestartWithMode(val mode: AndroidConnectionMode) : PendingVpnPermissionAction()
}
