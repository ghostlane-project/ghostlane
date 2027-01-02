package org.olcbox.app.ui.features.home

import org.olcbox.app.ui.components.ProviderRoutingCard
import org.olcbox.app.ui.components.modeInForce
import org.olcbox.app.ui.components.tunnelsOnlyListed
import org.olcbox.app.ui.components.kit.PkDialogText
import org.olcbox.app.ui.components.kit.PkDialog
import multiplatform_app.sharedui.generated.resources.room_full_choose_another
import org.olcbox.app.ui.components.kit.pkTvFocus
import org.olcbox.app.ui.components.kit.boardWords
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.home_list_sends_all_but_listed_direct
import multiplatform_app.sharedui.generated.resources.home_list_sends_part_direct
import multiplatform_app.sharedui.generated.resources.server_list_loading
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.action_cancel
import multiplatform_app.sharedui.generated.resources.action_remove
import multiplatform_app.sharedui.generated.resources.import_confirm_add
import multiplatform_app.sharedui.generated.resources.import_confirm_many_body
import multiplatform_app.sharedui.generated.resources.import_confirm_more
import multiplatform_app.sharedui.generated.resources.import_confirm_spare
import multiplatform_app.sharedui.generated.resources.import_confirm_unprotected
import multiplatform_app.sharedui.generated.resources.import_confirm_own_list_body
import multiplatform_app.sharedui.generated.resources.import_confirm_room
import multiplatform_app.sharedui.generated.resources.import_restore_body
import multiplatform_app.sharedui.generated.resources.import_restore_confirm
import multiplatform_app.sharedui.generated.resources.import_restore_title
import multiplatform_app.sharedui.generated.resources.import_confirm_hidden_body
import multiplatform_app.sharedui.generated.resources.import_confirm_list_body
import multiplatform_app.sharedui.generated.resources.import_confirm_list_title
import multiplatform_app.sharedui.generated.resources.import_confirm_server_body
import multiplatform_app.sharedui.generated.resources.import_confirm_server_title
import multiplatform_app.sharedui.generated.resources.import_confirm_unknown_body
import multiplatform_app.sharedui.generated.resources.imported_from_clipboard
import multiplatform_app.sharedui.generated.resources.latency_nothing_measurable
import multiplatform_app.sharedui.generated.resources.latency_on_connected
import multiplatform_app.sharedui.generated.resources.lowest_latency
import multiplatform_app.sharedui.generated.resources.pinned_named
import multiplatform_app.sharedui.generated.resources.reconnecting_lowest
import multiplatform_app.sharedui.generated.resources.reconnecting_new_location
import multiplatform_app.sharedui.generated.resources.reconnecting_through
import multiplatform_app.sharedui.generated.resources.remove_list_body
import multiplatform_app.sharedui.generated.resources.remove_location_body
import multiplatform_app.sharedui.generated.resources.remove_location_question
import multiplatform_app.sharedui.generated.resources.remove_server_list_body
import multiplatform_app.sharedui.generated.resources.remove_server_list_question
import multiplatform_app.sharedui.generated.resources.removed_locations
import multiplatform_app.sharedui.generated.resources.server_list_removed
import multiplatform_app.sharedui.generated.resources.status_add_list_to_start
import multiplatform_app.sharedui.generated.resources.status_connected
import multiplatform_app.sharedui.generated.resources.status_connecting
import multiplatform_app.sharedui.generated.resources.status_no_server_list
import multiplatform_app.sharedui.generated.resources.status_not_connected
import multiplatform_app.sharedui.generated.resources.status_pick_server
import multiplatform_app.sharedui.generated.resources.status_proxy_only
import multiplatform_app.sharedui.generated.resources.status_room_full
import multiplatform_app.sharedui.generated.resources.this_server_list
import multiplatform_app.sharedui.generated.resources.unpinned_named
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.pluralStringResource
import org.olcbox.app.ui.features.home.components.listWords
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import multiplatform_app.sharedui.generated.resources.services_all_by
import multiplatform_app.sharedui.generated.resources.services_rules_now
import multiplatform_app.sharedui.generated.resources.services_short
import multiplatform_app.sharedui.generated.resources.services_undo
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.ServicesChoice
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.ui.features.home.services.ServicesCardActions
import org.olcbox.app.ui.features.home.services.ServicesCardState
import org.olcbox.app.ui.features.home.services.ServicesSheet
import org.olcbox.app.ui.features.home.services.ServicesSheets
import org.olcbox.app.ui.features.home.services.ServicesView
import org.olcbox.app.ui.features.home.services.servicesSaid
import org.olcbox.app.ui.features.home.services.servicesSheetsHost
import org.olcbox.app.net.ListAddress
import org.olcbox.app.net.services.ServicesPlan
import org.olcbox.app.ui.features.home.rules.GroupSheet
import org.olcbox.app.ui.features.home.rules.GroupSheetActions
import org.olcbox.app.ui.features.home.rules.RulesCardState
import org.olcbox.app.ui.features.home.rules.RulesView
import multiplatform_app.sharedui.generated.resources.rules_reconnecting
import multiplatform_app.sharedui.generated.resources.rules_servers_at_work
import multiplatform_app.sharedui.generated.resources.rules_title
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.ScrollState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import org.olcbox.app.ui.features.home.components.subscriptionTitle
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.olcbox.app.admin.AdminState
import org.olcbox.app.data.repository.SubscriptionRefreshReport
import org.olcbox.app.net.ImportPreview
import org.olcbox.app.net.transportKind
import org.olcbox.app.ui.components.AdminPasswordDialog
import org.olcbox.app.ui.components.CameraRationaleSheet
import org.olcbox.app.ui.components.ComputerFirstConnect
import org.olcbox.app.ui.components.VpnDisclosureScreen
import org.olcbox.app.ui.components.kit.boardAction
import org.olcbox.app.ui.components.kit.fill
import org.olcbox.app.ui.components.kit.boardSecondaryAction
import org.olcbox.app.ui.components.kit.boardHeading
import org.olcbox.app.ui.components.kit.roomIsBlocked
import org.olcbox.app.ui.components.kit.sortLabel
import org.olcbox.app.ui.features.home.components.AddConfigurationSheet
import org.olcbox.app.ui.features.home.components.LogsSheet
import org.olcbox.app.ui.features.home.components.buildBoardModel
import org.olcbox.app.ui.features.home.components.formatSessionDuration
import org.olcbox.app.ui.features.home.components.locationDisplayParts
import org.olcbox.app.ui.features.home.components.pin
import org.olcbox.app.ui.features.home.components.pingFor
import org.olcbox.app.ui.features.home.components.rememberBoardModel
import org.olcbox.app.ui.features.locations.LocationViewModel
import org.olcbox.app.ui.features.locations.PingsState
import org.olcbox.app.ui.features.onboarding.OnboardingScreen
import org.olcbox.app.update.currentUpdatePlatform
import org.olcbox.app.util.formatByteSize
import org.olcbox.app.util.nowMillis

/**
 * The board, and the two pinned things that frame it.
 *
 * What changed from the layout this replaces, and why: the 200dp circular power
 * dial is gone. It was the most recognisable piece of a silhouette shared with
 * every other sing-box front end, it ate the top third of the screen to say one
 * word, and it could not name what it would connect to. The bar at the bottom
 * always does.
 *
 * Everything here is state and effects; the layout itself is `HomeScreenContent`.
 */
@Composable
fun HomeScreen(
    viewModel: HomeScreenViewModel,
    locationViewModel: LocationViewModel,
    scrollState: ScrollState,
    onToggleClick: () -> Unit = { viewModel.ToggleVpn() },
    onImportFileRequested: () -> Unit = {},
    onImportFromClipboardRequested: (onImported: () -> Unit, onError: (String) -> Unit) -> Unit = { _, _ -> },
    onScanQrRequested: () -> Unit = {},
    onImportFromPhoneRequested: (() -> Unit)? = null,
    onSaveLogsRequested: (onSaved: (String) -> Unit, onError: (String) -> Unit) -> Unit = { _, _ -> },
    showAppSettingsButton: Boolean = false,
    canScanQr: Boolean = false,
    onAppSettingsClick: () -> Unit = {},
    /**
     * Where the line that says a proxy session leaves programs out goes: a
     * desktop's connection mode. Null on a platform that does not say it.
     */
    onProxyModeClick: (() -> Unit)? = null,
    /** What the selected server's list asks of routing, and where the line about it goes. */
    providerRoutingCard: ProviderRoutingCard? = null,
    onRoutingClick: () -> Unit = {},
    /** A computer's note before the first connect. Null on a phone, which keeps its disclosure. */
    computerFirstConnect: ComputerFirstConnect? = null,
    showSplitTunnelingButton: Boolean = false,
    onSplitTunnelingClick: () -> Unit = {},
    onOpenLocationSettings: (String?) -> Unit,
    onAddLocation: () -> Unit,
    onGetSubscriptionClick: () -> Unit = {},
    showGetSubscription: Boolean = true,
    showCustomLocation: Boolean = true,
    /** Opens a provider's support or web link. Platform-supplied. */
    onOpenExternalUrl: (String) -> Unit = {},
    /** The platform has drawn another page over this one: see [HomeScreenContent]. */
    covered: Boolean = false,
    /** "What goes where" and "Your sites" of the list at an address; null where nobody can show them. */
    onOpenSites: ((String) -> Unit)? = null,
    onOpenOwnSites: ((String) -> Unit)? = null
) {
    var isLogsSheetOpen by rememberSaveable { mutableStateOf(false) }
    var isAddSheetOpen by rememberSaveable { mutableStateOf(false) }
    var isRefreshingSubscriptions by remember { mutableStateOf(false) }
    var refreshingSubscriptionUrl by remember { mutableStateOf<String?>(null) }
    var showAdminDialog by remember { mutableStateOf(false) }
    var lowestMeasureRequest by remember { mutableStateOf(0L) }
    // Asked once per launch, before the system's own prompt. On iOS that prompt
    // cannot be shown twice, so arriving at it with no explanation attached is a
    // permission spent.
    var showCameraRationale by remember { mutableStateOf(false) }

    val state by viewModel.state.collectAsState()
    val connectedSince by viewModel.connectedSince.collectAsState()
    val channelLatency by viewModel.channelLatency.collectAsState()
    val subscriptionSettings by viewModel.subscriptionSettings.collectAsState()
    val routingSettings by viewModel.routingSettings.collectAsState()
    val subscriptionSettingsLoaded by viewModel.subscriptionSettingsLoaded.collectAsState()
    // 24 exits x 3 transports is 72 rows out of one server list; without a filter
    // the list is unusable. Chips only appear for transports actually present.
    //
    // The settings' to keep, not this screen's: on a phone the screen is built
    // again on every return to the app, and what it remembered went with it.
    val transportFilter = subscriptionSettings.transportFilter
    // What is typed in the search field: this visit's, never written to the settings.
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val pingsState = locationViewModel.pingsState
    val locations = locationViewModel.locations.toList()
    val hasSubscriptions = locations.any { !it.subscriptionUrl.isNullOrBlank() }

    // The per-location editor and "create custom location" are plumbing, and this
    // predicate fails closed: see AdminState.plumbingVisible. Everything a user
    // legitimately needs — settings, server lists, split tunneling, logs — is
    // visible regardless.
    val admin = AdminState.plumbingVisible

    val requiresSetup = state.requiresSetup

    /**
     * Building a location by hand is plumbing, so it answers to the same gate the
     * per-location editor does — which is what `AdminState.plumbingVisible` has
     * documented all along ("the per-location configurator *and* create custom
     * location"). The button was never wired to it.
     *
     * The comment that used to sit here argued the opposite: that adding a location
     * by hand is the same act as importing a link, and neither should be gated. It
     * was wrong on its own terms, because the button already went nowhere —
     * `OlcboxAppContent` bounces `LocationSettings` straight back home unless the
     * gate is open. On desktop, Windows and Linux this was a control that did
     * nothing at all, offering to hand-build a location out of a room, a key, a
     * provider and a transport to somebody who only wants to pick an exit.
     *
     * The platform flag still has the last word: iOS says no to it regardless.
     */
    val canCreateCustomLocation = showCustomLocation && admin

    // Elapsed time is not derived from anything Compose can observe, so it is
    // resampled on a timer rather than recomputed on recomposition. Only while a
    // session is up, and only while the screen is in front of somebody: a loop
    // ticking over an idle screen, or behind one — an Android app in the
    // background lives as long as its tunnel does, a desktop's window sits in
    // the tray — is a wakeup a second for a number nobody is reading.
    //
    // The same tick has the model read the session's counters, there and then.
    // The model keeps the chart and the totals, because this screen does not
    // last: see HomeScreenViewModel.sessionTraffic.
    //
    // Held in state objects that nothing in this function reads. The strip reads
    // them, through the lambdas below, so a second passing recomposes a strip
    // rather than the whole board — which is what it did, once a second, for
    // every card, every seat pip with its colour animation and every canvas on
    // the screen.
    val nowTick = remember { mutableStateOf(nowMillis()) }
    val sessionTraffic = viewModel.sessionTraffic
    // Asked at each edge of a session, which is when it can change: the mode a
    // desktop connects in is chosen in the settings between two sessions.
    val countsTraffic = remember(state.isVpnConnected, state.isVpnLoading) { viewModel.countsTraffic }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.isVpnConnected, connectedSince, lifecycle) {
        // Whichever way this runs, the model is told which session this is. One
        // that ended, or another that began, has none of the last one's seconds;
        // the same one has them all, when it is only this screen that is new.
        viewModel.trafficSessionIs(connectedSince)
        if (!state.isVpnConnected) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Read first, then wait. A screen that comes back to a session has
            // the time it was away to set down at once, and a timer that showed
            // the second it left at for a second more is a timer that jumps.
            while (true) {
                nowTick.value = nowMillis()
                viewModel.sampleTraffic()
                delay(1_000)
            }
        }
    }

    // A link, an intent or a scanned code that asks the app to add something
    // asks the person first, naming the host in full; nothing is fetched before
    // the yes, and No leaves nothing behind.
    val pendingImport by viewModel.pendingImport.collectAsState()
    pendingImport?.let { pending ->
        val backup = pending.restore && pending.preview.kind == ImportPreview.Kind.Backup
        PkDialog(
            title = stringResource(
                when {
                    backup -> Res.string.import_restore_title
                    pending.preview.kind == ImportPreview.Kind.Server -> Res.string.import_confirm_server_title
                    else -> Res.string.import_confirm_list_title
                }
            ),
            onDismiss = { viewModel.cancelPendingImport() },
            confirmLabel = stringResource(if (backup) Res.string.import_restore_confirm else Res.string.import_confirm_add),
            onConfirm = { viewModel.confirmPendingImport() },
            dismissLabel = stringResource(Res.string.action_cancel)
        ) {
            PkDialogText(importQuestion(pending, backup))
        }
    }

    // Null while the stored answer is still arriving, so a returning user does
    // not get the welcome screen flashed at them on every launch.
    val onboardingSeen by viewModel.onboardingSeen.collectAsState()
    if (onboardingSeen == false) {
        OnboardingScreen(
            onFinished = { viewModel.markOnboardingSeen() },
            onAddServerList = { isAddSheetOpen = true },
            canScanQr = canScanQr
        )
        return
    }

    val vpnDisclosureAccepted by viewModel.vpnDisclosureAccepted.collectAsState()
    var showVpnDisclosure by remember { mutableStateOf(false) }

    // Removing something is one tap away on the board now, so it asks first. Both
    // are irreversible and one of them takes a dozen rows with it.
    var confirmRemove by remember { mutableStateOf<PendingRemoval?>(null) }
    confirmRemove?.let { pending ->
        val isList = pending is PendingRemoval.ServerList
        PkDialog(
            title = stringResource(if (isList) Res.string.remove_server_list_question else Res.string.remove_location_question),
            onDismiss = { confirmRemove = null },
            confirmLabel = stringResource(Res.string.action_remove),
            onConfirm = {
                when (pending) {
                    is PendingRemoval.ServerList -> viewModel.deleteSubscription(pending.url) { removed ->
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                if (removed == 0) getString(Res.string.server_list_removed)
                                else getPluralString(Res.plurals.removed_locations, removed, removed)
                            )
                        }
                        locationViewModel.loadLocations()
                    }
                    is PendingRemoval.Location -> locationViewModel.deleteLocation(pending.id) {
                        viewModel.locationRemoved()
                    }
                }
                confirmRemove = null
            },
            dismissLabel = stringResource(Res.string.action_cancel)
        ) {
            PkDialogText(
                when (pending) {
                    // A list its host refused brought no locations in: "and
                    // the 0 locations it brought in" would be a sentence
                    // about nothing. It goes as one thing does.
                    is PendingRemoval.ServerList -> if (pending.count == 0) {
                        stringResource(Res.string.remove_list_body, pending.title)
                    } else {
                        pluralStringResource(Res.plurals.remove_server_list_body, pending.count, pending.title, pending.count)
                    }
                    is PendingRemoval.Location ->
                        stringResource(Res.string.remove_location_body, pending.title)
                }
            )
        }
    }

    /**
     * Restarts only if the refresh changed the config the running tunnel is
     * built from, by the rule every screen that refreshes asks
     * ([SubscriptionRefreshReport.restartsRunningTunnel]). A refresh that
     * changed nothing about the active location has no reason to tear its
     * tunnel down. Refresh used to restart unconditionally, so pressing the
     * arrow on one server list dropped a connection running on another: the
     * user pressed "update the list" and got their traffic cut.
     *
     * Whether it changed is the refresh's own answer
     * ([SubscriptionRefreshReport.selectionChanged]). This screen used to
     * work it out, from the selected config as it was before the refresh and
     * as it is after. A refresh no longer keeps the store while it downloads,
     * so a server picked meanwhile stood between the two: the pick had started
     * the tunnel again on that server, and the refresh's return, up to half a
     * minute later, started it once more, for a change that was not its own.
     */
    fun restartIfRefreshChangedSelection(report: SubscriptionRefreshReport) {
        // Vanished counts too: the location the tunnel runs on being gone is exactly
        // when a restart is right, and the refresh says so, once another is
        // selected. With nothing selected (a refusal took the server away) the
        // rule starts nothing, whatever moved.
        viewModel.restartVpnAfterRefresh(report, selectionMoved = report.selectionChanged)
    }

    fun refreshSubscriptions() {
        isRefreshingSubscriptions = true
        viewModel.refreshSubscriptions { report ->
            locationViewModel.loadLocations {
                isRefreshingSubscriptions = false
                restartIfRefreshChangedSelection(report)
                scope.launch { snackbarHostState.showSnackbar(report.localizedBulkMessage()) }
            }
        }
    }

    fun refreshSubscription(url: String) {
        refreshingSubscriptionUrl = url
        viewModel.refreshSubscription(url) { report ->
            locationViewModel.loadLocations {
                refreshingSubscriptionUrl = null
                restartIfRefreshChangedSelection(report)
                scope.launch { snackbarHostState.showSnackbar(report.localizedSingleMessage()) }
            }
        }
    }

    fun refreshHttpPings(
        targetLocationIds: List<String>? = null,
        overallDeadlineMs: Long? = null,
        onComplete: (onlineCount: Int, totalCount: Int) -> Unit = { _, _ -> }
    ) {
        // The control is always there; the measurement is not always possible.
        // Latency is timed through a connection, so with nothing connected only an
        // olcRTC room can be probed — say that instead of appearing to do nothing,
        // which is what the user is left with otherwise.
        val measurable = locations.any { item ->
            (targetLocationIds == null || item.storageId in targetLocationIds) &&
                item.config?.let { viewModel.canPing(it) } == true
        }
        if (!measurable) {
            scope.launch {
                snackbarHostState.showSnackbar(
                    getString(
                        if (state.isVpnConnected) Res.string.latency_on_connected
                        else Res.string.latency_nothing_measurable
                    )
                )
            }
            onComplete(0, 0)
            return
        }

        locationViewModel.refreshPings(
            targetLocationIds = targetLocationIds,
            performPing = { config -> viewModel.performPingFor(config) },
            canPing = { config -> viewModel.canPing(config) },
            overallDeadlineMs = overallDeadlineMs,
            onComplete = onComplete,
        )
    }

    // A small request over the existing tunnel, including Telemost. No room is
    // joined merely to draw this value; leaving the screen cancels the sampler.
    // Loading toggles retain the column and in-flight startup probes. Mark those
    // results historical instead of presenting an old network as a live sample.
    LaunchedEffect(state.isVpnConnected, state.isVpnLoading, connectedSince) {
        locationViewModel.markPingsStale()
    }
    LaunchedEffect(state.isVpnConnected, state.isVpnLoading, connectedSince, lifecycle) {
        if (state.isVpnConnected && !state.isVpnLoading) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    viewModel.measureActiveChannel()
                    delay(30_000)
                }
            }
        }
    }

    // Occupancy goes stale on its own, so it has to be re-asked.
    //
    // It was fetched once, when the location list loaded, and then never again — so a
    // node that filled up, or the slot the user just freed by disconnecting, kept
    // showing whatever was true minutes ago. A number that only moves when the list
    // reloads is worse than no number: it looks live and is not.
    //
    // Re-asked on every change of connection state, because that is the moment the
    // count moves and the moment the user is looking at it, and on a slow tick besides
    // for everyone else's comings and goings. The tick is well inside the server's
    // five-minute presence window, so a freed slot shows up long before it would
    // matter, and each pass is one small request per olcRTC location. It is also what
    // feeds the sparkline on each card.
    LaunchedEffect(state.isVpnConnected) {
        while (true) {
            locationViewModel.refreshOlcrtcSlots()
            delay(OCCUPANCY_REFRESH_MS)
        }
    }

    // What the app does on its own when it opens. Each is off unless asked for:
    // connecting without being told to is not a default anyone should inherit.
    // Once for the app, which is not once for this screen: the model keeps the
    // mark (HomeScreenViewModel.launchActionsDone).
    LaunchedEffect(subscriptionSettingsLoaded, locations.isEmpty()) {
        // Only once the stored settings have actually arrived: the first value is
        // a default object, and acting on it would ignore what the user chose.
        //
        // And only once there are locations to act on. Settings load faster than
        // the location list, so "ping on launch" fired against an empty list,
        // found nothing measurable and announced that instead — which is exactly
        // what "the checkbox does nothing" looks like from outside.
        if (viewModel.launchActionsDone || !subscriptionSettingsLoaded || locations.isEmpty()) {
            return@LaunchedEffect
        }
        val settings = subscriptionSettings
        viewModel.launchActionsDone = true
        if (settings.refreshOnOpen && hasSubscriptions) refreshSubscriptions()
        if (settings.pingOnLaunch) refreshHttpPings()
        // Not over a connect already on its way (connectUnasked): the press
        // would cancel it.
        if (settings.connectOnLaunch && state.canStartVpn && !state.isVpnConnected &&
            !viewModel.state.value.isVpnLoading
        ) {
            onToggleClick()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.autoRefreshNotice.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    // ── what the board is, computed once for the head and the list ──────────

    val selectedId = locationViewModel.selectedLocationId
    val selectedItem = locations.firstOrNull { it.storageId == selectedId }
    // ── by the person's services, or by a list's rules ──────────────────────
    // No server is "the one in use" then, and everything below that names one asks first.
    val serviceLines by viewModel.serviceLines.collectAsState()
    val servicesChoice = ServicesChoice(subscriptionSettings.services, routingSettings.mode)
    val byServices = servicesChoice.routes.on && serviceLines?.isEmpty == false
    val readLists by viewModel.rules.lists.collectAsState()
    val rulesLists = readLists.orEmpty()
    val rulesLive by viewModel.rules.live.collectAsState()
    val rulesTesting by viewModel.rules.testing.collectAsState()
    val hasNetwork by viewModel.rules.hasNetwork.collectAsState()
    // Not read here: it changes with everything that is opened, and only one line says it.
    val rulesConnections = viewModel.rules.open.collectAsState()
    val rulesControl by viewModel.rules.control.collectAsState()
    val rulesPending by viewModel.rulesPending.collectAsState()
    val rulesAddress = selectedItem?.subscriptionUrl?.trim()?.takeIf(String::isNotEmpty)
        ?.let { ListAddress.of(it).address }
        ?.takeIf { !byServices && it in subscriptionSettings.listsByRules && it in rulesLists }
    val byRules = rulesAddress != null || byServices
    // The core is asked once a second, so only while somebody looks at the card.
    LaunchedEffect(byRules, lifecycle) {
        if (byRules) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { viewModel.rules.watch() }
            launch { viewModel.rules.watchConnections() }
        }
    }
    val live = rulesLive.takeIf { state.isVpnConnected }
    val rulesViews = rulesLists.mapValues { (address, list) ->
        RulesView(list, subscriptionSettings.groupChoicesOf(address), live.takeIf { address == rulesAddress })
    }
    val chosenView = rulesAddress?.let { rulesViews[it] }
    var openGroup by rememberSaveable { mutableStateOf<String?>(null) }
    // Kept as it is while the phone is turned over, and made again when what it says has changed.
    val servicesView = serviceLines?.takeIf { it.countries.size > 1 || byServices }?.let { lines ->
        val groups = live.takeIf { byServices }
        remember(servicesChoice, lines, groups, hasNetwork, pingsState.takeIf { groups == null }) {
            ServicesView(
                servicesChoice, lines, groups,
                if (groups == null) locationViewModel.pingSnapshot(lines.all.map { it.storageId }) else emptyMap(),
                hasNetwork
            )
        }
    }
    var servicesSheet by rememberSaveable(stateSaver = ServicesSheet.Saver) { mutableStateOf<ServicesSheet?>(null) }
    val selectedConfig = selectedItem?.config.takeUnless { byRules }
    // Servers on the board and none of them selected: a refusal took the
    // selected one with its list (LocationBundleV4.selectionWithdrawn). The
    // strip and the button ask for a pick, not for a list, which the person has;
    // so too while Android holds the tunnel for that pick.
    val pickServer = state.picksServer(hasLocations = locations.isNotEmpty(), selectedId = selectedId)
    val knownSubscriptionUrls = remember(locations) {
        locations.mapNotNull {
            it.subscriptionUrl?.trim()?.takeIf(String::isNotEmpty)
        }.toSet()
    }
    val lowestSubscriptionUrls = remember(knownSubscriptionUrls, subscriptionSettings) {
        knownSubscriptionUrls.filterTo(mutableSetOf()) {
            subscriptionSettings.lowestEnabledFor(it)
        }
    }
    val model = rememberBoardModel(
        locations = locations,
        activeFilterKey = transportFilter,
        sort = subscriptionSettings.sort,
        lowestSubscriptionUrls = lowestSubscriptionUrls,
        pinned = subscriptionSettings.pinnedLocations,
        refused = locationViewModel.refusedLists,
        pingsState = pingsState,
        query = searchQuery
    )
    val lowestActive = !byRules && selectedItem?.subscriptionUrl?.trim()?.let { it in lowestSubscriptionUrls } == true
    val actualSelectedName = selectedItem?.let { locationDisplayParts(it).second }
    // "Lowest latency" is the choice before a session; the server it stands
    // for is said in the line below, and is the name once there is one.
    val rulesTitle = stringResource(if (byServices) Res.string.services_short else Res.string.rules_title)
    val selectedName = if (byRules) {
        rulesTitle
    } else if (lowestActive) {
        stringResource(Res.string.lowest_latency)
    } else {
        actualSelectedName
    }
    val selectedSlots = if (lowestActive || byRules) null else selectedId?.let { locationViewModel.olcrtcSlots[it] }
    val serversAtWork = (if (byServices) servicesView?.serversAtWork else chosenView?.serversAtWork())?.takeIf { it > 0 }
        ?.let { pluralStringResource(Res.plurals.rules_servers_at_work, it, it) }

    fun startLowestConnection(subscriptionUrl: String) {
        val groupIds = locations.filter {
            it.subscriptionUrl?.trim() == subscriptionUrl.trim() &&
                it.config?.let(viewModel::canPing) == true
        }.map { it.storageId }

        // The busy action is Cancel. Invalidate the completion callback before
        // cancelling its probes so a late result cannot start a tunnel anyway.
        if (state.isVpnLoading) {
            lowestMeasureRequest++
            locationViewModel.cancelPings(groupIds)
            onToggleClick()
            return
        }
        val request = ++lowestMeasureRequest
        // A manual Measure may still be running. Start one complete, coherent
        // snapshot for Connect instead of waiting for only the rows it missed.
        locationViewModel.cancelPings(groupIds)
        viewModel.startVpnContinuation()
        refreshHttpPings(groupIds, overallDeadlineMs = LOWEST_CONNECT_BUDGET_MS) { _, _ ->
            if (request != lowestMeasureRequest) return@refreshHttpPings
            val pings = locationViewModel.pingSnapshot(groupIds)
            val providerOrder = groupIds.withIndex().associate { it.value to it.index }
            val ranked = groupIds.sortedWith(
                compareBy<String> { pings[it] ?: Int.MAX_VALUE }
                    .thenBy { providerOrder[it] ?: Int.MAX_VALUE }
            )
            if (request == lowestMeasureRequest) {
                // The platform callback owns VPN permission. Keeping the ranked
                // candidates in the ViewModel also survives this composable
                // leaving while Android's system dialog is visible.
                viewModel.queueLowestAfterPermission(ranked)
                onToggleClick()
            }
        }
    }

    /**
     * One press on a server or on a list's rules and the services are out of use: said, and taken back by one
     * more, with the server that was picked before ([picked]), the lists as they were set ([was]) and the
     * tunnel that was up ([wasUp]).
     */
    fun sayServicesAreOff(was: SubscriptionSettings, picked: String?, wasUp: Boolean, words: suspend () -> String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val undone = snackbarHostState.showSnackbar(
                words(), actionLabel = getString(Res.string.services_undo), duration = SnackbarDuration.Long
            )
            if (undone == SnackbarResult.ActionPerformed) {
                // A search for the fastest server may still be under way, and would connect to it.
                lowestMeasureRequest++
                locationViewModel.cancelPings(locations.map { it.storageId })
                viewModel.backToServices(was, picked, wasUp) { locationViewModel.loadLocations() }
            }
        }
    }

    fun startSelectedConnection() {
        if (state.isVpnConnected && !state.isVpnLoading) {
            onToggleClick()
            return
        }
        val selectedSubscription = selectedItem?.subscriptionUrl?.trim()
        if (!lowestActive || selectedSubscription.isNullOrEmpty()) {
            onToggleClick()
            return
        }
        startLowestConnection(selectedSubscription)
    }

    if (showVpnDisclosure) {
        VpnDisclosureScreen(
            onAccept = {
                showVpnDisclosure = false
                viewModel.acceptVpnDisclosure()
                startSelectedConnection()
            },
            onDecline = { showVpnDisclosure = false },
            computer = computerFirstConnect
        )
    }

    val words = listWords()
    val statusWords = statusWords()
    val boardWords = boardWords()
    val thisServerList = stringResource(Res.string.this_server_list)
    val loadingList = stringResource(Res.string.server_list_loading)
    val underWay = state.underWay?.let { localizedNotice(it) }
    val notice = state.notice(
        keyGone = !byRules && selectedId != null && selectedId in locationViewModel.olcrtcRevoked
    )
    val contactUrl = state.providerSupportUrl
    HomeScreenContent(
        chrome = HomeChrome(
            tag = remember { headerTag(currentUpdatePlatform().os) },
            // By rules or by services the line says that, where it would name a server.
            statusLabel = if (byRules && state.isVpnConnected) rulesTitle else statusLabel(
                isConnected = state.isVpnConnected,
                isConnecting = state.isVpnLoading,
                requiresSetup = requiresSetup,
                serverName = actualSelectedName,
                pickServer = pickServer,
                words = statusWords
            ),
            statusMeta = {
                if (state.importing) loadingList else statusMeta(
                    isConnected = state.isVpnConnected,
                    isConnecting = state.isVpnLoading,
                    progress = underWay,
                    transportLabel = if (byRules) serversAtWork else selectedConfig?.transportKind()?.label(),
                    bytesLine = sessionTraffic.totals
                        // Arrow, figure and unit hold together when the line wraps.
                        ?.let { "↓ ${formatByteSize(it.bytesIn)}".tied() + "   " + "↑ ${formatByteSize(it.bytesOut)}".tied() }
                        // By the list's rules the line starts with words, which in Persian would
                        // turn the figures that follow round: they are set apart, left to right.
                        ?.let { if (byRules) "\u2066$it\u2069" else it }
                        .orEmpty(),
                    pingLine = channelLatency?.millis?.let { boardWords.pingMs.fill(it).tied() },
                    requiresSetup = requiresSetup,
                    isFull = roomIsBlocked(selectedSlots, mine = state.isVpnConnected),
                    protocolLine = if (byRules) serversAtWork
                    else selectedConfig?.protocolLabels()?.joinToString(" · "),
                    lowestServer = actualSelectedName.takeIf { lowestActive },
                    pickServer = pickServer,
                    words = statusWords
                )
            },
            statusValue = {
                statusValue(
                    isConnected = state.isVpnConnected,
                    connectedSince = connectedSince,
                    nowEpochMs = nowTick.value,
                    exitName = selectedName
                )
            },
            isActive = state.isVpnConnected,
            isBusy = state.isVpnLoading,
            // No chart where nothing will be drawn on it. A strip that stood
            // open for one all the same was an empty rule and two rates still
            // to come, for as long as the session lasted.
            traffic = sessionTraffic.window.takeIf { countsTraffic },
            notice = notice?.let { localizedNotice(it) },
            noticeDismissible = state.noticeDismissible,
            noticeGuideUrl = notice?.let { noticeGuideUrl(it) },
            noticeContactUrl = contactUrl,
            // The session's own answer: a proxy session is the one nothing
            // counts, since only the programs that use the proxy pass through it.
            modeNote = stringResource(Res.string.status_proxy_only)
                .takeIf { onProxyModeClick != null && state.isVpnConnected && !countsTraffic },
            // Said before a connect as well as during one.
            // The provider's routing profile does not apply to a session by the list's rules. Under the services it does.
            routeNote = providerRoutingCard?.past?.takeIf { rulesAddress == null }?.let { past ->
                stringResource(
                    when (past) {
                        ProviderRoutingCard.Past.Part -> Res.string.home_list_sends_part_direct
                        ProviderRoutingCard.Past.AllButListed -> Res.string.home_list_sends_all_but_listed_direct
                    }
                )
            },
            heading = boardHeading(model.allRooms, boardWords),
            sort = subscriptionSettings.sort,
            sortLabel = sortLabel(subscriptionSettings.sort, boardWords),
            action = boardAction(
                requiresSetup = requiresSetup,
                isConnected = state.isVpnConnected,
                isConnecting = state.isVpnLoading,
                selectedIsFull = roomIsBlocked(selectedSlots, mine = state.isVpnConnected),
                exitName = selectedName.takeUnless { byRules },
                pickServer = pickServer,
                lowest = lowestActive,
                words = boardWords
            ),
            showAppSettingsButton = showAppSettingsButton,
            showSplitTunnelingButton = showSplitTunnelingButton,
            showLock = AdminState.showLock,
            secondaryAction = boardSecondaryAction(state.offersDisconnect, boardWords)
        ),
        board = HomeBoard(
            model = model,
            // No server card is chosen while the list's rules are.
            selectedLocationId = selectedId.takeUnless { byRules },
            rules = rulesViews.mapValues { (address, view) ->
                val chosen = address == rulesAddress
                RulesCardState(
                    chosen = chosen,
                    rows = if (chosen) view.rows() else emptyList(),
                    running = state.isVpnConnected,
                    sites = if (chosen) subscriptionSettings.ownSitesOf(address).size else 0,
                    pending = rulesPending.shown.takeIf { chosen },
                    lost = chosen && subscriptionSettings.ownSitesOf(address).any { !view.has(it.to) },
                    where = !state.isVpnConnected || rulesControl != null,
                    waiting = chosen && state.isVpnConnected && rulesControl?.missing?.isNotEmpty() == true,
                    connections = rulesConnections.takeIf { chosen && state.isVpnConnected }
                )
            },
            services = servicesView?.let { view ->
                ServicesCardState(
                    on = byServices,
                    rows = view.rows,
                    rest = view.rest,
                    connections = rulesConnections.takeIf { byServices && state.isVpnConnected },
                    // What the picked server's provider set for its list is at work under the services too.
                    onlyBlocked = providerRoutingCard.modeInForce(routingSettings.mode) == RoutingMode.BlockedOnly,
                    onlyListed = providerRoutingCard.tunnelsOnlyListed(),
                    where = !state.isVpnConnected || rulesControl != null
                )
            },
            isConnected = state.isVpnConnected,
            pingsState = pingsState,
            pingsStale = locationViewModel.stalePingIds.any { id -> locations.any { it.storageId == id } },
            olcrtcSlots = locationViewModel.olcrtcSlots,
            occupancyHistory = locationViewModel.olcrtcHistory,
            revokedKeys = locationViewModel.olcrtcRevoked,
            transportFilter = transportFilter,
            query = searchQuery,
            canScanQr = canScanQr,
            isRefreshingSubscriptions = isRefreshingSubscriptions,
            refreshingSubscriptionUrl = refreshingSubscriptionUrl,
            lowestSubscriptionUrls = lowestSubscriptionUrls,
            foldedSubscriptionUrls = subscriptionSettings.foldedSubscriptionUrls,
            collapsible = subscriptionSettings.collapsible,
            showSettings = admin,
            showCustomLocation = canCreateCustomLocation,
            showGetSubscription = showGetSubscription
        ),
        callbacks = HomeCallbacks(
            onRulesChosen = { url ->
                val wasConnected = state.isVpnConnected
                val (was, picked) = subscriptionSettings to selectedId
                viewModel.chooseRules(url) {
                    // The chosen entry may have moved to this list.
                    locationViewModel.loadLocations()
                    if (byServices) {
                        sayServicesAreOff(was, picked, wasConnected) { getString(Res.string.services_rules_now) }
                    } else if (wasConnected) {
                        scope.launch {
                            snackbarHostState.showSnackbar(getString(Res.string.rules_reconnecting))
                        }
                    }
                }
            },
            onRulesGroup = { openGroup = it },
            onRulesWhere = onOpenSites?.let { open -> { url -> open(ListAddress.of(url.trim()).address) } },
            onRulesOwn = onOpenOwnSites?.let { open -> { url -> open(ListAddress.of(url.trim()).address) } },
            onRulesApply = viewModel::applyRules,
            services = ServicesCardActions(
                onTurn = { on ->
                    viewModel.changeServices { it.turned(on) }
                    // With nothing in it yet the card says little: what it is for is in the sheet.
                    if (on && servicesChoice.routes.routes.isEmpty()) servicesSheet = ServicesSheet.Add
                },
                onService = { servicesSheet = ServicesSheet.Ways(it) },
                onAdd = { servicesSheet = ServicesSheet.Add },
                onWhere = onOpenSites?.let { open -> { open(ServicesPlan.ADDRESS) } }
            ),
            // Hidden admin gesture: 7 taps on the brand within ~3s.
            onBrandTap = { if (AdminState.registerTitleTap(nowMillis())) showAdminDialog = true },
            onDiagnosticsClick = { isLogsSheetOpen = true },
            onLockClick = { AdminState.lock() },
            onSplitTunnelingClick = onSplitTunnelingClick,
            onAddClick = { isAddSheetOpen = true },
            onSettingsClick = onAppSettingsClick,
            onSortSelected = { sort ->
                viewModel.updateSubscriptionSettings(subscriptionSettings.copy(sort = sort))
            },
            onFullRoom = {
                scope.launch {
                    // One line, however many times the room is pressed.
                    snackbarHostState.currentSnackbarData?.dismiss()
                    snackbarHostState.showSnackbar(getString(Res.string.room_full_choose_another))
                }
            },
            onFilterSelected = { key -> viewModel.changeSubscriptionSettings { it.copy(transportFilter = key) } },
            onQueryChange = { searchQuery = it },
            onShowAll = {
                searchQuery = ""
                viewModel.changeSubscriptionSettings { it.copy(transportFilter = null) }
            },
            onActionClick = {
                when (actionTarget(requiresSetup, pickServer, vpnDisclosureAccepted, state.isVpnConnected)) {
                    ActionTarget.Board -> scope.launch { scrollState.animateScrollTo(0) }
                    ActionTarget.AddServerList -> isAddSheetOpen = true
                    ActionTarget.Disclosure -> showVpnDisclosure = true
                    ActionTarget.Connection -> startSelectedConnection()
                }
            },
            onDismissNotice = { viewModel.dismissFailure() },
            onModeNoteClick = { onProxyModeClick?.invoke() },
            onRouteNoteClick = onRoutingClick,
            onPullToRefresh = { refreshSubscriptions() },
            onLocationSelected = { id ->
                viewModel.cancelAutomaticSelection()
                // Read before the switch: picking a card while connected tears the
                // tunnel down and builds a new one, which took seconds and
                // announced itself only as a spinner.
                val wasConnected = state.isVpnConnected
                val (was, picked) = subscriptionSettings to selectedId
                val name = locations.firstOrNull { it.storageId == id }
                    ?.let { locationDisplayParts(it).second }
                val target = locations.firstOrNull { it.storageId == id }
                val settings = subscriptionSettings.withLowestEnabled(
                    target?.subscriptionUrl,
                    enabled = false,
                    knownSubscriptionUrls = knownSubscriptionUrls
                )
                viewModel.updateSubscriptionSettings(settings) {
                    locationViewModel.selectLocation(id) {
                        viewModel.loadCurrentConfig()
                        viewModel.restartVpnIfRunning()
                        if (byServices) {
                            sayServicesAreOff(was, picked, wasConnected) { getString(Res.string.services_all_by, name?.takeIf { it.isNotBlank() } ?: target?.fullName.orEmpty()) }
                        } else if (wasConnected) {
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    name?.takeIf { it.isNotBlank() }
                                        ?.let { getString(Res.string.reconnecting_through, it) }
                                        ?: getString(Res.string.reconnecting_new_location)
                                )
                            }
                        }
                    }
                }
            },
            onLowestSelected = { subscriptionUrl, fallbackId ->
                viewModel.cancelAutomaticSelection()
                val wasConnected = state.isVpnConnected
                val (was, picked) = subscriptionSettings to selectedId
                val settings = subscriptionSettings.withLowestEnabled(
                    subscriptionUrl,
                    enabled = true,
                    knownSubscriptionUrls = knownSubscriptionUrls
                )
                viewModel.updateSubscriptionSettings(settings) {
                    val alreadyInList = locations.firstOrNull { it.storageId == selectedId }
                        ?.subscriptionUrl?.trim() == subscriptionUrl.trim()
                    val selectId = if (alreadyInList) selectedId else fallbackId
                    locationViewModel.selectLocation(selectId ?: fallbackId) {
                        viewModel.loadCurrentConfig()
                        if (byServices) {
                            sayServicesAreOff(was, picked, wasConnected) { getString(Res.string.services_all_by, getString(Res.string.lowest_latency)) }
                        } else if (wasConnected) {
                            scope.launch {
                                snackbarHostState.showSnackbar(getString(Res.string.reconnecting_lowest))
                            }
                        }
                        startLowestConnection(subscriptionUrl)
                    }
                }
            },
            onFoldToggle = { url ->
                // Said as what the list becomes, not as "the other way". The
                // same change is made to the stored settings after it is made
                // here, and a turn made to a store that had missed one would
                // leave the two apart from then on.
                val fold = !viewModel.subscriptionSettings.value.isFolded(url)
                viewModel.changeSubscriptionSettings { it.withFolded(url, folded = fold) }
            },
            onPinToggle = { id ->
                locations.firstOrNull { it.storageId == id }?.let { item ->
                    val pin = item.pin()
                    // Said as what the room becomes, for the reason above.
                    val pinned = !viewModel.subscriptionSettings.value.isPinned(pin)
                    viewModel.changeSubscriptionSettings { it.withPinned(pin, pinned = pinned) }
                    // The card leaves from under the finger: to the top of its
                    // list, or back down into it. From the middle of a hundred
                    // rooms that is a card that vanished, unless it is said
                    // where it went. Nothing is said of a change that was not
                    // made — the settings had not arrived.
                    if (viewModel.subscriptionSettings.value.isPinned(pin) == pinned) {
                        val name = locationDisplayParts(item).second.ifBlank { item.fullName }
                        scope.launch {
                            // One pin after another is one line that changes,
                            // not a queue of them four seconds each.
                            snackbarHostState.currentSnackbarData?.dismiss()
                            snackbarHostState.showSnackbar(
                                getString(if (pinned) Res.string.pinned_named else Res.string.unpinned_named, name)
                            )
                        }
                    }
                }
            },
            onLocationSettingsClick = { id -> onOpenLocationSettings(id) },
            onMeasure = { ids -> refreshHttpPings(ids) },
            onRefreshSubscriptionClick = { url -> refreshSubscription(url) },
            onDeleteLocationClick = { id ->
                locations.firstOrNull { it.storageId == id }?.let { item ->
                    confirmRemove = PendingRemoval.Location(id = id, title = item.fullName)
                }
            },
            onDeleteSubscriptionClick = { url ->
                val members = locations.filter { it.subscriptionUrl?.trim() == url.trim() }
                // A list its host refused has no members, and its name from what the host said.
                val refused = locationViewModel.refusedLists.firstOrNull { it.subscriptionUrl.trim() == url.trim() }
                confirmRemove = PendingRemoval.ServerList(
                    url = url,
                    title = (members.firstOrNull()?.subscriptionTitle(words) ?: refused?.subscriptionTitle(words))
                        ?.takeIf { it.isNotBlank() }
                        ?: thisServerList,
                    count = members.size
                )
            },
            onOpenUrl = onOpenExternalUrl,
            onAddLocationClick = onAddLocation,
            onGetSubscriptionClick = onGetSubscriptionClick,
            canPing = { config -> viewModel.canPing(config) },
            // Ends the hold: the platform is holding the tunnel (Reconnecting),
            // which a toggle stops.
            onSecondaryActionClick = { onToggleClick() }
        ),
        scrollState = scrollState,
        snackbarHostState = snackbarHostState,
        covered = covered
    )

    servicesSheet?.let { up ->
        if (servicesView == null) return@let
        val steered = live != null && byServices
        val sites by viewModel.rules.sites.collectAsState()
        ServicesSheets(
            up,
            servicesSheetsHost(
                viewModel, servicesChoice, servicesView, sites,
                onSheet = { servicesSheet = it },
                say = { what, way, before ->
                    scope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        val undone = snackbarHostState.showSnackbar(
                            servicesSaid(what, way), actionLabel = getString(Res.string.services_undo), duration = SnackbarDuration.Short
                        )
                        if (undone == SnackbarResult.ActionPerformed) viewModel.changeServices { before }
                    }
                },
                onMeasure = when {
                    steered -> ({ lines -> viewModel.rules.test(servicesView.groupsToMeasure(lines)) })
                    // With no session each country is asked by one of its servers, as the list's own "Measure" does.
                    !state.isVpnConnected -> ({ lines -> refreshHttpPings(servicesView.toMeasure(lines)) })
                    else -> null
                },
                measuring = if (steered) rulesTesting.isNotEmpty()
                else pingsState is PingsState.Loading
            )
        )
    }

    val sheet = openGroup?.let { chosenView?.sheet(it) }
    if (sheet != null && rulesAddress != null) {
        // Running with nothing to ask through: a choice then takes a new start.
        val steered = live != null
        GroupSheet(
            state = sheet,
            actions = GroupSheetActions(
                onMeasure = { viewModel.rules.test(sheet.name) }.takeIf { steered },
                onChoose = {
                    viewModel.chooseMember(rulesAddress, sheet.name, it) {
                        scope.launch { snackbarHostState.showSnackbar(getString(Res.string.rules_reconnecting)) }
                    }
                },
                testing = sheet.name in rulesTesting,
                atOnce = steered || !state.isVpnConnected
            ),
            onDismiss = { openGroup = null }
        )
    }

    if (isLogsSheetOpen) {
        val logs by viewModel.logs.collectAsState()
        // Gone with the sheet: the next opening says nothing of the last one.
        var logsResult by remember { mutableStateOf<String?>(null) }
        val say: (String) -> Unit = { logsResult = it }
        LogsSheet(
            logs = logs,
            verboseDebugLogs = routingSettings.verboseDebugLogs,
            onVerboseDebugLogsChanged = { enabled ->
                viewModel.updateRoutingSettings(routingSettings.copy(verboseDebugLogs = enabled))
            },
            chromeDtls = routingSettings.olcrtcChromeDtls,
            onChromeDtlsChanged = { enabled ->
                viewModel.updateRoutingSettings(routingSettings.copy(olcrtcChromeDtls = enabled))
            },
            onSaveClick = { onSaveLogsRequested(say, say) },
            onShareClick = { viewModel.onShareLogs(onShared = say, onError = say) },
            result = logsResult,
            onDismiss = { isLogsSheetOpen = false }
        )
    }

    if (isAddSheetOpen) {
        AddConfigurationSheet(
            canScanQr = canScanQr,
            hasSubscriptions = hasSubscriptions,
            onDismiss = { isAddSheetOpen = false },
            onScanQrClick = {
                isAddSheetOpen = false
                showCameraRationale = true
            },
            onPasteLinkClick = {
                isAddSheetOpen = false
                onImportFromClipboardRequested(
                    { scope.launch { snackbarHostState.showSnackbar(getString(Res.string.imported_from_clipboard)) } },
                    { message -> scope.launch { snackbarHostState.showSnackbar(message) } }
                )
            },
            onImportFileClick = {
                isAddSheetOpen = false
                onImportFileRequested()
            },
            onImportFromPhoneClick = onImportFromPhoneRequested?.let { open ->
                {
                    isAddSheetOpen = false
                    open()
                }
            },
            onUpdateSubscriptionsClick = {
                isAddSheetOpen = false
                refreshSubscriptions()
            },
            onAddCustomLocationClick = {
                isAddSheetOpen = false
                onAddLocation()
            },
            onGetSubscriptionClick = {
                isAddSheetOpen = false
                onGetSubscriptionClick()
            },
            showGetSubscription = showGetSubscription,
            // The same answer as the board above: these two disagreed once, so the
            // button appeared or vanished depending on which way in you took.
            showCustomLocation = canCreateCustomLocation
        )
    }

    if (showCameraRationale) {
        // The only way out is forward, into the system prompt: App Review reads a
        // message that can be dismissed as a permission request being delayed.
        CameraRationaleSheet(
            onContinue = {
                showCameraRationale = false
                onScanQrRequested()
            }
        )
    }

    if (showAdminDialog) {
        AdminPasswordDialog(
            onDismiss = { showAdminDialog = false },
            onSubmit = { AdminState.tryUnlock(it) },
        )
    }
}

private const val IMPORT_HOSTS_SHOWN = 3

/**
 * The mono tag beside the brand, on the iPhone only.
 *
 * `OLCRTC CORE` is there for App Review: olcRTC is the one thing in this app no
 * other App Store client implements, and the header is the first place a
 * reviewer's eye lands. Elsewhere it is an engine's name a person cannot use.
 */
internal fun headerTag(os: String): String = if (os == "ios") "OLCRTC CORE" else ""

private const val LOWEST_CONNECT_BUDGET_MS = 6_000L

/**
 * The words of the status strip. English by default, so the helpers below stay
 * pure; the screen passes [statusWords], read from string resources.
 */
internal data class StatusWords(
    val connected: String = "connected",
    val connecting: String = "connecting",
    val noServerList: String = "no server list",
    val notConnected: String = "not connected",
    val addServerListToStart: String = "Add a server list to start",
    val pickServer: String = "Pick a server",
    val roomFull: String = "this room is full"
)

/** [StatusWords] in the user's language. */
@Composable
internal fun statusWords(): StatusWords = StatusWords(
    connected = stringResource(Res.string.status_connected),
    connecting = stringResource(Res.string.status_connecting),
    noServerList = stringResource(Res.string.status_no_server_list),
    notConnected = stringResource(Res.string.status_not_connected),
    addServerListToStart = stringResource(Res.string.status_add_list_to_start),
    pickServer = stringResource(Res.string.status_pick_server),
    roomFull = stringResource(Res.string.status_room_full)
)

/**
 * What the status strip's first line says, and once there is a session, where
 * it is to: the button says only DISCONNECT, and with the list scrolled no other
 * text names the server. [pickServer]: servers are on the board and none is
 * selected (a refusal took the selected one with its list), which is no case of
 * "no server list".
 */
internal fun statusLabel(
    isConnected: Boolean,
    isConnecting: Boolean,
    requiresSetup: Boolean,
    serverName: String? = null,
    pickServer: Boolean = false,
    words: StatusWords = StatusWords()
): String = when {
    isConnected -> listOfNotNull(words.connected, serverName?.takeIf { it.isNotBlank() })
        .joinToString(" · ")
    isConnecting -> words.connecting
    requiresSetup && pickServer -> words.notConnected
    requiresSetup -> words.noServerList
    else -> words.notConnected
}

/**
 * The second line. On the way up, what is being tried ([progress], a sentence of
 * smart connect's); while connected, the transport, the traffic and the delay;
 * before that, what would be joined, led by the server that "Lowest latency"
 * stands for ([lowestServer]).
 */
internal fun statusMeta(
    isConnected: Boolean,
    bytesLine: String,
    requiresSetup: Boolean,
    isFull: Boolean,
    protocolLine: String?,
    pickServer: Boolean = false,
    words: StatusWords = StatusWords(),
    isConnecting: Boolean = false,
    progress: String? = null,
    transportLabel: String? = null,
    pingLine: String? = null,
    lowestServer: String? = null
): String {
    fun joined(vararg parts: String?) = parts.filterNot { it.isNullOrBlank() }.joinToString(" · ")
    return when {
        isConnecting && progress != null -> progress
        isConnected && bytesLine.isNotBlank() -> joined(transportLabel, bytesLine, pingLine)
        isConnected -> joined(protocolLine, pingLine)
        requiresSetup && pickServer -> words.pickServer
        requiresSetup -> words.addServerListToStart
        isFull -> words.roomFull
        else -> joined(lowestServer, protocolLine)
    }
}

/** Where a press of the bar's one button goes. */
internal enum class ActionTarget {
    /** The board, scrolled to its top: there are servers on it and none is selected. */
    Board,

    /** The sheet that adds a server list: there is nothing to connect to yet. */
    AddServerList,

    /** The VPN disclosure, before the first connection. */
    Disclosure,

    /** Connect, or end the session. */
    Connection
}

/**
 * Where a press of the bar's one button goes. With servers on the board and
 * none selected it is the board, never the add sheet: the person has lists,
 * and adding the refused one again would change nothing.
 */
internal fun actionTarget(
    requiresSetup: Boolean,
    pickServer: Boolean,
    disclosureAccepted: Boolean,
    isConnected: Boolean
): ActionTarget = when {
    requiresSetup && pickServer -> ActionTarget.Board
    requiresSetup -> ActionTarget.AddServerList
    // Only on the way up, and before the system's own VPN dialog: the
    // disclosure has to be what explains that prompt, not something the user
    // meets after granting it. Stopping never asks.
    !disclosureAccepted && !isConnected -> ActionTarget.Disclosure
    else -> ActionTarget.Connection
}

/**
 * The one number worth the weight: the session timer, or the exit's name before
 * there is a session to time.
 */
internal fun statusValue(
    isConnected: Boolean,
    connectedSince: Long?,
    nowEpochMs: Long,
    exitName: String?
): String = when {
    isConnected && connectedSince != null -> formatSessionDuration(nowEpochMs - connectedSince)
    isConnected -> ""
    // Whole: the strip cuts it itself where there is truly no room, and says so
    // with an ellipsis. Cut by a count of letters, "DE · olcRTC · WB" read as
    // the server beside it in the list.
    else -> exitName?.trim().orEmpty()
}

/** With every space one that a line cannot be broken at. */
private fun String.tied(): String = replace(' ', '\u00A0')

/**
 * How often the server is re-asked how full each olcRTC node is.
 *
 * Comfortably inside the five-minute window the server uses to decide somebody has
 * left, so a slot that frees is visible long before anyone would act on it, and slow
 * enough that a list of rooms costs a handful of requests a minute.
 */
private const val OCCUPANCY_REFRESH_MS = 45_000L

/** The words of the question before an import: what would be added, from where, and what to know of the address. */
@Composable
private fun importQuestion(pending: PendingImport, backup: Boolean): String {
    val preview = pending.preview
    val names = preview.hosts + preview.rooms.map { stringResource(Res.string.import_confirm_room, it) }
    val shown = names.take(IMPORT_HOSTS_SHOWN)
    val listed = shown.joinToString("\n") +
        if (names.size > shown.size) "\n" + stringResource(Res.string.import_confirm_more, names.size - shown.size) else ""
    val host = preview.host.orEmpty()
    val body = when {
        backup -> stringResource(Res.string.import_restore_body, preview.count, listed)
        preview.kind == ImportPreview.Kind.Hidden -> stringResource(Res.string.import_confirm_hidden_body)
        names.isEmpty() -> stringResource(Res.string.import_confirm_unknown_body)
        preview.count > 1 -> stringResource(Res.string.import_confirm_many_body, preview.count, listed)
        preview.kind == ImportPreview.Kind.Server ->
            stringResource(Res.string.import_confirm_server_body, listed)
        pending.own -> stringResource(Res.string.import_confirm_own_list_body, host)
        else -> stringResource(Res.string.import_confirm_list_body, host)
    }
    val spare = preview.spareHost?.let { "\n\n" + stringResource(Res.string.import_confirm_spare, it) }.orEmpty()
    val warning = if (preview.unprotected) "\n\n" + stringResource(Res.string.import_confirm_unprotected) else ""
    return body + spare + warning
}
