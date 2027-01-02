package org.olcbox.app.ui.features.home

import org.olcbox.app.ui.features.home.rules.RulesPending
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.GroupsControl
import org.olcbox.app.net.core.BuiltFrom
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.blocked_incomplete
import multiplatform_app.sharedui.generated.resources.blocked_invalid
import multiplatform_app.sharedui.generated.resources.blocked_no_location
import multiplatform_app.sharedui.generated.resources.clipboard_empty
import multiplatform_app.sharedui.generated.resources.connect_select_failed
import multiplatform_app.sharedui.generated.resources.command_open_first
import multiplatform_app.sharedui.generated.resources.connect_start_failed
import multiplatform_app.sharedui.generated.resources.import_busy
import multiplatform_app.sharedui.generated.resources.import_empty
import multiplatform_app.sharedui.generated.resources.import_failed
import multiplatform_app.sharedui.generated.resources.import_added_left_out
import multiplatform_app.sharedui.generated.resources.import_left_out
import multiplatform_app.sharedui.generated.resources.left_out_damaged
import multiplatform_app.sharedui.generated.resources.left_out_not_supported
import multiplatform_app.sharedui.generated.resources.left_out_this_device
import multiplatform_app.sharedui.generated.resources.import_needs_released_build
import multiplatform_app.sharedui.generated.resources.import_not_a_link
import multiplatform_app.sharedui.generated.resources.import_nested_only
import multiplatform_app.sharedui.generated.resources.import_nothing_valid
import multiplatform_app.sharedui.generated.resources.import_partner_unresolved
import multiplatform_app.sharedui.generated.resources.import_read_failed
import multiplatform_app.sharedui.generated.resources.logs_save_failed
import multiplatform_app.sharedui.generated.resources.logs_saved
import multiplatform_app.sharedui.generated.resources.logs_saved_to
import multiplatform_app.sharedui.generated.resources.logs_share_failed
import multiplatform_app.sharedui.generated.resources.mismatch_explanation
import multiplatform_app.sharedui.generated.resources.smart_blocked_checking
import multiplatform_app.sharedui.generated.resources.smart_checking
import multiplatform_app.sharedui.generated.resources.smart_last_resort_through
import multiplatform_app.sharedui.generated.resources.smart_moved
import multiplatform_app.sharedui.generated.resources.smart_through
import multiplatform_app.sharedui.generated.resources.smart_unchecked
import multiplatform_app.sharedui.generated.resources.smart_whitelist_through
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.olcbox.app.net.core.ByGroups
import org.olcbox.app.net.core.GroupState
import org.olcbox.app.ui.features.home.services.ServicesView
import org.olcbox.app.ui.features.home.services.WayState
import org.olcbox.app.net.core.goesByGroups
import org.olcbox.app.net.core.groupsLaunch
import org.olcbox.app.net.core.linesForServices
import org.olcbox.app.net.services.ServiceLines
import kotlinx.serialization.json.JsonObject
import org.olcbox.app.net.ListAddress
import org.olcbox.app.net.ServerConfigs
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.ui.features.home.rules.HomeRules
import org.olcbox.app.crypt.CryptCodec
import org.olcbox.app.data.datasource.createProxyHttpClient
import org.olcbox.app.data.datasource.MAX_LIST_SERVERS
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.net.SmartConnect
import org.olcbox.app.net.TransportGroup
import org.olcbox.app.net.WhitelistCheck
import org.olcbox.app.net.transportKind
import org.olcbox.app.net.ImportLink
import org.olcbox.app.net.isPartnerLink
import org.olcbox.app.net.LocationKind
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.olcbox.app.data.exporter.ExportCancelled
import org.olcbox.app.data.exporter.LogExporter
import org.olcbox.app.data.importer.ConfigImporter
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.RatingRecord
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.log.LogsExport
import org.olcbox.app.net.ImportPreview
import org.olcbox.app.data.model.ServicesChoice
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.model.settingsHidden
import org.olcbox.app.data.model.shownName
import org.olcbox.app.util.nowMillis
import org.olcbox.app.data.repository.LocationsRepository
import org.olcbox.app.data.repository.SubscriptionRefreshReport
import org.olcbox.app.data.sets.ListSetsKeeper
import org.olcbox.app.data.sets.ProviderSetsKeeper
import org.olcbox.app.ui.features.locations.LocationItem
import org.olcbox.app.vpn.ADMIN_PASSWORD_AHEAD
import org.olcbox.app.vpn.isKillSwitchHoldSentence
import org.olcbox.app.vpn.OlcrtcFailure
import org.olcbox.app.vpn.CommandOutcome
import org.olcbox.app.vpn.OutsideCommand
import org.olcbox.app.vpn.VpnManager
import org.olcbox.app.vpn.VpnStatus
import org.olcbox.app.vpn.isAdminRefusal
import org.olcbox.app.vpn.TunnelHold
import org.olcbox.app.vpn.failureKeptAcrossAttempts

class HomeScreenViewModel(
    private val vpnManager: VpnManager,
    private val locationsRepository: LocationsRepository,
    private val configImporter: ConfigImporter,
    private val logExporter: LogExporter,
    /**
     * The clock a reading of the session's counters is timed by. One that goes
     * on while the app does not: what a phone's chart shows of the time its app
     * spent in the background is measured by it.
     */
    private val clock: () -> Long = ::nowMillis,
    /**
     * Asks for a rating in the store the app came from, and says whether it
     * could: not from the background, nor over something else on the screen.
     * Null where there is no store to ask for. See [RatingRecord].
     */
    private val askForRating: (() -> Boolean)? = null,
    /** Downloads what the lists' routing profiles name; null where nothing does. */
    val providerSets: ProviderSetsKeeper? = null,
    /** Downloads what the rules of a list that goes by them name; null where no such session starts. */
    private val listSets: ListSetsKeeper? = null
) : ViewModel() {

    private val _state = MutableStateFlow(
        HomeScreenState(
            isVpnConnected = false,
            isVpnLoading = false,
            selectedLocation = null,
            configData = LocationConfig(),
            shouldShowConfigInvalidReminder = false,
            canStartVpn = false,
            startBlockedReason = "Add a server first"
        )
    )
    val state get() = _state.asStateFlow()

    private val _pendingImport = MutableStateFlow<PendingImport?>(null)
    /** An import from outside waiting for the person's yes; see [askBeforeImport]. */
    val pendingImport get() = _pendingImport.asStateFlow()
    private var pendingImportCallbacks: Pair<() -> Unit, (String) -> Unit>? = null
    private var previewJob: Job? = null
    val logs get() = vpnManager.logs

    /** The lists that have groups of their own, and the running session's view of them. */
    val rules = HomeRules(viewModelScope, vpnManager, locationsRepository)

    private val _serviceLines = MutableStateFlow<ServiceLines?>(null)
    /**
     * The servers the person's services can go by, over all lists; null until they have been read, and
     * where no session holds groups.
     */
    val serviceLines: StateFlow<ServiceLines?> = _serviceLines.asStateFlow()

    private suspend fun loadServiceLines() {
        if (vpnManager.takesGroups) _serviceLines.value = linesForServices(locationsRepository.getBundle())
    }

    private val _rulesPending = MutableStateFlow(RulesPending())
    /**
     * How what is stored differs from what the running session was written from, where the core did not
     * take it while it runs: one press of "Apply" starts it again ([applyRules]).
     */
    val rulesPending: StateFlow<RulesPending> = _rulesPending.asStateFlow()

    /** Moves when this model has written the settings: the store announces no change of them. */
    private val settingsWritten = MutableStateFlow(0)

    /** Names that have come and started the session again: once each, so a core that cannot use one does not loop. */
    private val setsRetried = mutableSetOf<String>()

    private suspend fun pendingOf(control: GroupsControl?): RulesPending {
        // What changes in the services goes to the session by itself ([rulesChanged]).
        if (_subscriptionSettings.value.services.on) return RulesPending()
        val built = control?.built?.takeUnless { it == BuiltFrom.UNKNOWN } ?: return RulesPending()
        val now = rulesLaunch()?.built ?: return RulesPending()
        return RulesPending(list = now.list != built.list, sites = now.sites != built.sites)
    }

    /**
     * Starts the running session again when a set or country list it was written without has come.
     * Only where the list is still the one it was written from: a changed list waits for the press.
     */
    private suspend fun restartIfSetsCame() {
        val keeper = listSets ?: return
        val control = vpnManager.groupsControl.value?.takeIf { it.missing.isNotEmpty() } ?: return
        val launch = rulesLaunch()?.takeIf { it.built.list == control.built.list } ?: return
        val came = control.missing - launch.with(keeper.ready(launch.url, launch.groups)).missing - setsRetried
        if (came.isEmpty()) return
        setsRetried += came
        restartVpnIfRunning()
    }

    /** Told when something a running session's rules are written from was changed; several at once are one. */
    private val rulesChanged = Channel<Unit>(Channel.CONFLATED)

    /**
     * Puts the running session on the rules as they are stored now, with no end to what they leave as it
     * is. False where that takes a new start.
     */
    private suspend fun takeRules(): Boolean {
        if (!vpnManager.status.value.isRunning()) return true
        val control = vpnManager.groupsControl.value ?: return false
        val launch = rulesLaunch() ?: return false
        val sets = listSets.takeIf { launch.services == null }?.ready(launch.url, launch.groups)
        return control.take(if (sets == null) launch else launch.with(sets))
    }

    /**
     * A list may say the traffic or the days that are left in its servers' names, and then they are others
     * after every refresh. A session by the services, which holds the same servers, goes on by the new names:
     * by those of its start the screens would find no country of any.
     */
    private suspend fun takeNames() {
        val control = vpnManager.groupsControl.value ?: return
        val launch = rulesLaunch()?.takeIf { it.services != null && it.built.list == control.built.list } ?: return
        val known = knownNames?.takeIf { (of, _) -> of === control }?.second
        knownNames = control to launch.servers.keys.toSet()
        if (known != null && known != launch.servers.keys) control.take(launch)
    }

    /** The names a running session by the services has for its servers; one that has just come has those of now. */
    private var knownNames: Pair<GroupsControl, Set<String>>? = null

    /**
     * A tunnel the system's own switch started goes by the last start, and the services may have been changed
     * since. By services then, it stays so, as it stays with its server: what was pressed with no tunnel up
     * is not what it carries. What the services are now it takes, with a new start where it went by none.
     */
    private suspend fun followAdopted() {
        val control = vpnManager.groupsControl.value
        if (control?.byServices == true && !locationsRepository.getSubscriptionSettings().services.on) {
            fun SubscriptionSettings.again() = copy(services = services.copy(on = true))
            _subscriptionSettings.update { it.again() }
            locationsRepository.changeSubscriptionSettings { it.again() }
            settingsWritten.update { it + 1 }
            loadCurrentConfigNow()
        }
        val goesBy = goesByGroups() ?: return
        if (goesBy == ByGroups.SERVICES || control == null) rulesChanged.trySend(Unit)
    }

    /** What the lists held when a session was started again for it: once each, so that dead servers do not loop. */
    private var renewedFor: String? = null

    /**
     * A service whose servers have all fallen silent waits, and goes by no other country. The lists may have
     * brought others since the session was started, as when a provider moves its servers: then it starts
     * again by those.
     */
    private suspend fun leaveSilentServers(live: List<GroupState>?) {
        val lines = _serviceLines.value
        val services = _subscriptionSettings.value.services
        if (live == null || lines == null || !services.on) return
        if (live.none { group -> group.members.any { it.silent && it.name == group.member } }) return
        val view = ServicesView(ServicesChoice(services, _routingSettings.value.mode), lines, live, hasNetwork = rules.hasNetwork.value)
        if ((view.rows + view.rest).none { it.now.state == WayState.SILENT }) return
        val built = vpnManager.groupsControl.value?.built?.list ?: return
        val now = rulesLaunch()?.takeIf { it.services != null }?.built?.list ?: return
        if (now == built || now == renewedFor) return
        renewedFor = now
        restartVpnIfRunning()
    }

    /**
     * With [site] of the list at [address] going [to], or, with none, as the list has it. A running
     * session takes it at once; where its core cannot, it waits for the press of "Apply".
     */
    fun setOwnSite(address: String, site: String, to: GroupTarget?) {
        if (!_subscriptionSettingsLoaded.value) return
        _subscriptionSettings.update { it.withOwnSite(address, site, to).normalized() }
        viewModelScope.launch {
            locationsRepository.changeSubscriptionSettings { it.withOwnSite(address, site, to) }
            val byThisList = rulesLaunch()?.let { it.services == null && ListAddress.of(it.url).address == address } == true
            if (byThisList && vpnManager.groupsControl.value != null) takeRules()
            settingsWritten.update { it + 1 }
        }
    }

    /**
     * Changes where the person's services go. A running session goes on by it at once, or is started again
     * where its core cannot take it: nobody presses "Apply" for a country.
     */
    fun changeServices(change: (ServicesChoice) -> ServicesChoice) {
        if (!_subscriptionSettingsLoaded.value) return
        val mode = _routingSettings.value.mode
        val next = change(ServicesChoice(_subscriptionSettings.value.services, mode))
        _subscriptionSettings.update { it.copy(services = next.routes).normalized() }
        _routingSettings.update { it.copy(mode = next.mode) }
        viewModelScope.launch {
            locationsRepository.changeSubscriptionSettings {
                it.copy(services = change(ServicesChoice(it.services, mode)).routes)
            }
            if (next.mode != mode) {
                locationsRepository.saveRoutingSettings(locationsRepository.getRoutingSettings().copy(mode = next.mode))
            }
            settingsWritten.update { it + 1 }
            loadCurrentConfigNow()
            rulesChanged.trySend(Unit)
        }
    }

    /**
     * Takes back a press that put the services out of use: they are on again, with the server that was picked
     * before it ([picked]) and what the lists were set to by then ([was]). [wasUp]: a tunnel was up, which a
     * search for the fastest server takes down before it goes on.
     */
    fun backToServices(was: SubscriptionSettings, picked: String?, wasUp: Boolean, onDone: () -> Unit = {}) {
        cancelAutomaticSelection()
        fun SubscriptionSettings.asBefore() = copy(
            services = services.copy(on = true),
            listsByRules = was.listsByRules,
            autoSelectLowest = was.autoSelectLowest,
            lowestSubscriptionUrls = was.lowestSubscriptionUrls
        ).normalized()
        _subscriptionSettings.update { it.asBefore() }
        viewModelScope.launch {
            // A list may have gone with the server while the line stood there.
            if (picked != null && locationsRepository.getAllLocations().any { it.storageId == picked }) {
                locationsRepository.setActiveLocationId(picked)
            }
            locationsRepository.changeSubscriptionSettings { it.asBefore() }
            settingsWritten.update { it + 1 }
            loadCurrentConfigNow()
            if (wasUp && !vpnManager.status.value.isRunning()) vpnManager.startVpn() else rulesChanged.trySend(Unit)
            onDone()
        }
    }

    /** Starts the running session again by what is stored; connections open anew. */
    fun applyRules() = restartVpnIfRunning()

    /**
     * Passed straight through rather than copied into [HomeScreenState]: it is
     * the platform's answer, and on iOS it can name a moment from before this
     * process existed — a tunnel outlives the app there. Mirroring it into our
     * own state would only give it a chance to disagree.
     */
    val connectedSince get() = vpnManager.connectedSince

    /**
     * The session's traffic: its totals and the chart of its last seconds.
     *
     * Here and not in the screen. The screen had it, and on an iPhone the
     * screen is built again on every return to the app: leave with a session
     * up, come back five seconds later, and the chart was an empty rule.
     */
    val sessionTraffic = SessionTraffic()

    /** When the session [sessionTraffic] is about came up; null for none. */
    private var trafficSession: Long? = null

    /** Whether a session here will have its traffic counted: see [VpnManager.countsTraffic]. */
    val countsTraffic: Boolean get() = vpnManager.countsTraffic

    /**
     * Says which session the screen is showing, by the moment it came up, or
     * that it is showing none.
     *
     * Another session's seconds are not this one's, so they are forgotten when
     * the answer changes — and only then. A screen says this every time it is
     * built, and the same session built a screen again keeps its chart; so does
     * a session that reconnects, which keeps the moment it came up.
     */
    fun trafficSessionIs(connectedSince: Long?) {
        if (connectedSince == trafficSession) return
        trafficSession = connectedSince
        sessionTraffic.reset()
    }

    /**
     * Reads the session's counters as they stand and puts them on record as of
     * now. Called by the screen's own second, so the second the chart draws is
     * the one that was measured; and timed when the answer is in, because on a
     * desktop it is asked of another process and can take a while to come.
     */
    suspend fun sampleTraffic() {
        val reading = vpnManager.readTraffic() ?: return
        sessionTraffic.take(reading, clock())
    }

    /**
     * How far down the board is scrolled, in pixels, as its screen last said.
     *
     * Kept for the screen that comes after it over this model. The iPhone's host
     * drops the whole scene in the background and builds another on the way back
     * in, and a scene's own memory of where its list stood goes with it.
     */
    var boardScroll: Int = 0

    /**
     * Whether what the app does by itself when it opens has been done: refresh
     * the lists, measure, connect, each only where it was asked for.
     *
     * Here and not in the screen for the same reason as [boardScroll]. The
     * screen used to remember it, so on an iPhone every return to the app was
     * the app opening: with "connect on launch" on, somebody who disconnected,
     * looked at another app and came back was connected again.
     */
    var launchActionsDone: Boolean = false

    private var selectionJob: Job? = null

    /** Whether [selectionJob] picks the lowest ping, which only a list's setting asks for. */
    private var selectionIsLowest = false

    /** The line the person pressed Connect on, while smart connect searches for it. */
    private var searchingFor: String? = null

    /** That smart connect went to another server, to be said once the session is up. */
    private var moveToTell: String? = null
    private var pendingLowestCandidates: List<String>? = null

    /** Manual choice/stop wins over a pending rank or failover cooldown. */
    fun cancelAutomaticSelection() {
        moveToTell = null
        searchingFor = null
        selectionIsLowest = false
        pendingLowestCandidates = null
        selectionJob?.cancel()
        selectionJob = null
        if (vpnManager.status.value is VpnStatus.Disconnected || vpnManager.status.value is VpnStatus.Error) {
            _state.update { it.copy(isVpnLoading = false) }
        }
    }

    /**
     * The failure a new attempt starts from: none, except the sentence that
     * says the Linux desktop's kill switch is holding traffic, while the
     * status is still that. An attempt can end before it reaches the platform
     * (no valid location, a transport the server does not speak); the status
     * behind the sentence then never changes, and cleared here it would not
     * come back.
     */
    private fun keptFailure(): String? = vpnManager.status.value.failureKeptAcrossAttempts()

    private fun startLowest(preferredLocationIds: List<String>? = null) {
        cancelAutomaticSelection()
        _state.update { it.copy(isVpnLoading = true, failure = keptFailure()) }
        selectionIsLowest = true
        selectionJob = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                LowestConnection(vpnManager, locationsRepository) {
                    loadCurrentConfigNow()
                }.run(preferredLocationIds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = e.message ?: getString(Res.string.connect_select_failed)
                _state.update { it.copy(isVpnLoading = false).failed(failure) }
            } finally {
                // A cancelled old job must not clear a newer connection attempt.
                if (selectionJob === currentCoroutineContext()[Job]) {
                    selectionJob = null
                    _state.update { it.copy(isVpnLoading = false) }
                }
            }
        }
        selectionJob?.start()
    }

    /** Connect in the order already measured and displayed by the home screen. */
    fun connectLowest(preferredLocationIds: List<String>? = null) = startLowest(preferredLocationIds)

    /**
     * Smart connect: run [active]'s plan, make the first transport that gets through
     * the active one, then connect. In [selectionJob], so a second tap cancels it as it cancels Lowest.
     */
    private fun startSmartConnect(active: LocationEntry) {
        cancelAutomaticSelection()
        _state.update { it.copy(isVpnLoading = true, failure = null, progress = null) }
        searchingFor = active.storageId
        selectionJob = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                chooseTransport(active)
                vpnManager.startVpn()
            } catch (e: CancellationException) {
                _state.update { it.copy(progress = null) }
                throw e
            } catch (e: Exception) {
                val failure = e.message ?: getString(Res.string.connect_start_failed)
                _state.update {
                    it.copy(isVpnLoading = false, progress = null).failed(failure)
                }
            } finally {
                if (selectionJob === currentCoroutineContext()[Job]) {
                    selectionJob = null
                    searchingFor = null
                }
            }
        }
        selectionJob?.start()
    }

    /**
     * Which line to connect, made the active location before the VPN starts: one of
     * [active]'s transports, another server when [active]'s exit is silent, or a
     * room (see [SmartConnect.plan]). Leaves [active] as it is when there is nothing
     * to choose between or nothing got through: smart connect never refuses to connect.
     */
    internal suspend fun chooseTransport(active: LocationEntry) {
        val settings = locationsRepository.getSubscriptionSettings()
        val all = locationsRepository.getAllLocations()
        val key = SmartConnect.groupKey(active)
        val lastWinner = settings.lastKnownGoodTransport[key]
        val plan = SmartConnect.plan(active, all, lastWinner)
        if (plan.isEmpty()) return

        val choice = coroutineScope {
            // Only worth asking when there is an olcRTC room to go to, and not
            // waited for: the first transport is asked meanwhile.
            val whitelist = async { plan.any { it is SmartConnect.Step.Connect } && whitelistCheck() }
            val transports = async { askPlan(plan) { whitelist.await() } }
            try {
                val answered = select<SmartConnect.Asked?> {
                    transports.onAwait { it }
                    whitelist.onAwait { null }
                } ?: if (whitelist.await()) SmartConnect.Asked.NoneThrough(null) else transports.await()
                when (answered) {
                    is SmartConnect.Asked.Through -> Choice(
                        answered.entry,
                        moved = plan.any { it.beyond && it.entry.storageId == answered.entry.storageId }
                    )
                    SmartConnect.Asked.CannotAsk -> null
                    is SmartConnect.Asked.NoneThrough -> {
                        val only = whitelist.await()
                        val rooms = SmartConnect.plan(active, all, lastWinner, only)
                            .filterIsInstance<SmartConnect.Step.Connect>()
                        // The country's room, or else one of any country, which
                        // is part of the wider search and needs a network as it does.
                        rooms.firstOrNull { !it.beyond || vpnManager.networkPresent() }
                            ?.let {
                                Choice(
                                    it.entry,
                                    note = if (only) Res.string.smart_whitelist_through else Res.string.smart_last_resort_through,
                                    moved = it.beyond
                                )
                            }
                            ?: Choice(active, Res.string.smart_unchecked)
                    }
                }
            } finally {
                whitelist.cancel()
                transports.cancel()
            }
        } ?: return
        val (entry, note, moved) = choice
        // A line picked meanwhile is the person's, and the start that follows connects it.
        if (locationsRepository.getActiveLocationId() != active.storageId) {
            _state.update { it.copy(progress = null) }
            return
        }
        // A refresh may have dropped the winner: stored all the same, it would
        // leave the first line of the whole store selected.
        val gone = entry.storageId != active.storageId &&
            locationsRepository.getAllLocations().none { it.storageId == entry.storageId }
        if (note == Res.string.smart_unchecked || gone) {
            val unchecked = getString(Res.string.smart_unchecked)
            _state.update { it.copy(progress = unchecked) }
            return
        }
        if (entry.storageId != active.storageId) {
            locationsRepository.setActiveLocationId(entry.storageId)
            loadCurrentConfigNow()
        }
        // The winner is remembered for its exit only, so not when the app went elsewhere.
        if (!moved) {
            // Read again: the search can take long enough for a setting to have changed.
            val now = locationsRepository.getSubscriptionSettings()
            locationsRepository.saveSubscriptionSettings(
                now.copy(lastKnownGoodTransport = now.lastKnownGoodTransport + (key to entry.storageId))
            )
        }
        val label = entry.location.transportKind().label()
        val progress = when {
            // A room taken where only domestic sites answer: the tapped server was not waited for.
            moved && note == Res.string.smart_whitelist_through -> getString(note, lineName(entry))
            moved -> getString(Res.string.smart_moved, lineName(active), lineName(entry))
                .also { moveToTell = it }
            note != null -> getString(note, label)
            entry.storageId != active.storageId -> getString(Res.string.smart_through, label)
            else -> null
        }
        _state.update { it.copy(progress = progress) }
    }

    /**
     * Keeps the memory of a line that is alone in its exit honest, since such a
     * line is connected unasked next time ([SmartConnect.plan]): kept when a
     * session on it carries traffic, dropped when one does not come up or stops
     * answering with a network there. Where "connected" does not say that much,
     * the channel the screen measures does ([measureActiveChannel]).
     */
    private suspend fun noteWhetherTheLineCarries(status: VpnStatus) {
        val carries = when (status) {
            VpnStatus.Connected -> if (vpnManager.connectedMeansTraffic) true else return
            // A refused password says nothing about the line.
            is VpnStatus.Error -> if (status.isAdminRefusal()) return else false
            VpnStatus.Reconnecting -> if (vpnManager.networkPresent()) false else return
            else -> return
        }
        rememberWhetherTheLineCarries(carries)
    }

    /** An exit with several transports is asked every time, and its memory is the check's alone. */
    private suspend fun rememberWhetherTheLineCarries(carries: Boolean) {
        // With groups the active entry was not what carried this, or not alone.
        if (goesByGroups() != null) return
        val active = locationsRepository.getActiveLocation() ?: return
        if (active.location.kind == LocationKind.Olcrtc || active.location.kind == LocationKind.Socks) return
        if (TransportGroup.siblings(active, locationsRepository.getAllLocations()).size != 1) return
        val key = SmartConnect.groupKey(active)
        val known = locationsRepository.getSubscriptionSettings().lastKnownGoodTransport[key] == active.storageId
        if (known == carries) return
        subscriptionSettingsLoaded.first { it }
        changeSubscriptionSettings {
            val remembered = it.lastKnownGoodTransport
            it.copy(lastKnownGoodTransport = if (carries) remembered + (key to active.storageId) else remembered - key)
        }
    }

    /** The line to connect, what the screen says of it, and whether it is outside the tapped exit. */
    private data class Choice(val entry: LocationEntry, val note: StringResource? = null, val moved: Boolean = false)

    /** A line as the screen names it among others: its exit's name, a room's own. */
    private fun lineName(entry: LocationEntry): String =
        if (entry.location.kind == LocationKind.Olcrtc) entry.shownName() else TransportGroup.baseName(entry.shownName())

    /**
     * Asks [plan]'s core lines, saying on the screen which one is being asked:
     * the tapped exit's own transports and, once it has had its turn, the lines
     * beyond it ([SmartConnect.firstThroughBeyond]). Not those where rooms go
     * first ([roomsFirst]), nor without a network.
     */
    private suspend fun askPlan(plan: List<SmartConnect.Step>, roomsFirst: suspend () -> Boolean): SmartConnect.Asked {
        val (beyond, own) = plan.filterIsInstance<SmartConnect.Step.Probe>().partition { it.beyond }
        val far = beyond.map { it.entry }
        fun called(entry: LocationEntry) = if (entry in far) lineName(entry) else entry.location.transportKind().label()
        return SmartConnect.firstThroughBeyond(
            own = own.map { it.entry },
            beyond = far,
            mayGoBeyond = { !roomsFirst() && vpnManager.networkPresent() },
            asking = { entry, failed ->
                val name = called(entry)
                val progress = failed?.let { getString(Res.string.smart_blocked_checking, called(it), name) }
                    ?: getString(Res.string.smart_checking, name)
                _state.update { it.copy(progress = progress) }
            },
            ask = { vpnManager.probeTransport(it.location) }
        )
    }

    /** Asked before a plan that has an olcRTC room to go to; a test puts its own answer here. */
    internal var whitelistCheck: suspend () -> Boolean = { whitelistMode() }

    private suspend fun whitelistMode(): Boolean {
        val client = createProxyHttpClient(
            null,
            connectTimeoutMs = WhitelistCheck.TIMEOUT_MS,
            requestTimeoutMs = WhitelistCheck.TIMEOUT_MS,
            socketTimeoutMs = WhitelistCheck.TIMEOUT_MS,
            followRedirects = false
        )
        return try {
            WhitelistCheck.detect(client)
        } finally {
            client.close()
        }
    }

    /** Keep the measured order while the platform obtains VPN permission. */
    fun queueLowestAfterPermission(preferredLocationIds: List<String>) {
        pendingLowestCandidates = preferredLocationIds
        _state.update { it.copy(isVpnLoading = true, failure = keptFailure()) }
    }

    /** Android calls this when its system permission sheet is declined. */
    fun cancelPendingLowest() {
        if (pendingLowestCandidates != null) {
            pendingLowestCandidates = null
            _state.update { it.copy(isVpnLoading = false) }
        }
    }

    /**
     * What a background refresh found, when the user asked to be told. A shared
     * flow rather than state: it is an event, and replaying the last one on every
     * recomposition would show the same message twice.
     */
    private val _autoRefreshNotice = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val autoRefreshNotice = _autoRefreshNotice.asSharedFlow()

    private val _channelLatency = MutableStateFlow<org.olcbox.app.net.ChannelMeasurement?>(null)
    val channelLatency = _channelLatency.asStateFlow()
    private var measurementEpoch = 0L
    private var measurementRequest = 0L

    /** The session last measured, by its start, and whether its channel answered. */
    private var channelTold: Pair<Long?, Boolean>? = null

    suspend fun measureActiveChannel(): Long? {
        val epoch = measurementEpoch
        val request = ++measurementRequest
        val session = vpnManager.connectedSince.value
        val config = _state.value.configData
        val result = vpnManager.measureCurrentChannel()
        // connectedSince survives a network migration. The separate epoch
        // rejects its old sample even if the session clock did not change.
        if (epoch == measurementEpoch && request == measurementRequest &&
            vpnManager.status.value is VpnStatus.Connected &&
            vpnManager.connectedSince.value == session && _state.value.configData == config) {
            _channelLatency.value = org.olcbox.app.net.ChannelMeasurement(result)
            // The store is asked only when the answer is news for this session.
            val told = session to (result != null)
            if (!vpnManager.connectedMeansTraffic && told != channelTold) {
                channelTold = told
                rememberWhetherTheLineCarries(result != null)
            }
        }
        return result
    }

    private val _subscriptionSettings = MutableStateFlow(SubscriptionSettings())
    val subscriptionSettings = _subscriptionSettings.asStateFlow()

    /**
     * Whether [subscriptionSettings] is what was stored or merely the defaults.
     *
     * The load is asynchronous, so the first value every screen sees is a fresh
     * object. Acting on it — connecting on launch, refreshing on open — would be
     * acting on settings the user never chose, and doing so once is enough to
     * make the real ones look ignored.
     */
    private val _subscriptionSettingsLoaded = MutableStateFlow(false)
    val subscriptionSettingsLoaded = _subscriptionSettingsLoaded.asStateFlow()

    fun updateSubscriptionSettings(settings: SubscriptionSettings, onComplete: () -> Unit = {}) {
        val normalized = settings.normalized()
        viewModelScope.launch {
            // Which way a list goes and what was chosen in its groups are written from elsewhere
            // too (a running session keeps a choice): a screen's older copy must not take them back.
            val stored = locationsRepository.getSubscriptionSettings()
            val kept = normalized.copy(
                listsByRules = stored.listsByRules,
                groupChoices = stored.groupChoices,
                ownSites = stored.ownSites,
                services = stored.services
            )
            locationsRepository.saveSubscriptionSettings(kept)
            _subscriptionSettings.value = kept
            onComplete()
        }
    }

    /**
     * Makes [change] to the settings as they stand: on the screen at once, and
     * in the store after.
     *
     * For what a press on the board decides — a list folded away. Shown first,
     * because the chevron turns under the finger and a disk is not that quick;
     * and made to the settings as they stand rather than to the copy a screen
     * was last drawn from, so that two presses inside one write are both kept.
     * The store is asked to make the same change to what it holds, see
     * [LocationsRepository.changeSubscriptionSettings], so [change] says what
     * to change and is run twice.
     *
     * Nothing is changed before the stored settings have arrived. Until then
     * what is held here is a fresh object, and a change written from it would
     * replace everything the user had set.
     */
    fun changeSubscriptionSettings(change: (SubscriptionSettings) -> SubscriptionSettings) {
        if (!_subscriptionSettingsLoaded.value) return
        _subscriptionSettings.update { change(it).normalized() }
        viewModelScope.launch {
            locationsRepository.changeSubscriptionSettings(change)
            settingsWritten.update { it + 1 }
        }
    }

    /**
     * Takes from the store what is changed there without this model: a pick of a server or of a
     * list's rules, and with it whether "Lowest latency" is on, and the choices in the groups.
     */
    private suspend fun syncListSettings() {
        if (!_subscriptionSettingsLoaded.value) return
        val stored = locationsRepository.getSubscriptionSettings()
        _subscriptionSettings.update {
            it.copy(
                autoSelectLowest = stored.autoSelectLowest,
                lowestSubscriptionUrls = stored.lowestSubscriptionUrls,
                listsByRules = stored.listsByRules,
                groupChoices = stored.groupChoices,
                ownSites = stored.ownSites,
                services = stored.services
            )
        }
    }

    /**
     * The person's pick of the rules of the list at [url]: a running tunnel starts again by them,
     * as it does for a pick of another server. [onChosen] is told once the store has it.
     */
    fun chooseRules(url: String, onChosen: () -> Unit = {}) {
        cancelAutomaticSelection()
        viewModelScope.launch {
            locationsRepository.chooseRules(url)
            syncListSettings()
            loadCurrentConfigNow()
            onChosen()
            restartVpnIfRunning()
        }
    }

    /**
     * The person's choice in [group] of the list at [address]; with no [member], as the list
     * decides. A running session of that list is told at once, and needs no new start.
     */
    fun chooseMember(address: String, group: String, member: String?, onRestart: () -> Unit = {}) {
        if (!_subscriptionSettingsLoaded.value) return
        // On the screen before the core has answered.
        _subscriptionSettings.update { it.withGroupChoice(address, group, member) }
        viewModelScope.launch {
            val running = rulesLaunch()?.takeIf { ListAddress.of(it.url).address == address }
            val control = vpnManager.groupsControl.value.takeIf { running != null }
            val taken = control?.choose(group, member) == true
            // Kept here too: a session keeps nothing of a member it does not have.
            locationsRepository.changeSubscriptionSettings { it.withGroupChoice(address, group, member) }
            // A session that cannot be steered, or was written before the list had this group or
            // member, takes the choice by starting again.
            if (running != null && !taken && vpnManager.status.value.isRunning()) {
                restartVpnIfRunning()
                onRestart()
            }
        }
    }

    /** What a session with groups would be started from now; null when by a server. */
    private suspend fun rulesLaunch(): GroupsLaunch? {
        if (!vpnManager.takesGroups) return null
        return locationsRepository.groupsLaunch(locationsRepository.getBundle(), vpnManager.memberLimit)
    }

    /** Whose such a launch would be; null where there is none. */
    private suspend fun goesByGroups(): ByGroups? =
        if (vpnManager.takesGroups) locationsRepository.goesByGroups(locationsRepository.getBundle()) else null

    private val _routingSettings = MutableStateFlow(RoutingSettings())
    val routingSettings = _routingSettings.asStateFlow()

    /**
     * Saves and, if a tunnel is up, puts it to work: a routing choice that takes
     * effect at some unannounced later connect is the kind of setting people
     * toggle twice and stop trusting. A session with groups takes other rules
     * while it runs; anything else is a new start, as a connection-mode change is.
     */
    fun updateRoutingSettings(settings: RoutingSettings) {
        val before = _routingSettings.value
        if (before == settings) return
        _routingSettings.value = settings
        val onlyRules = settings.copy(mode = before.mode, directRules = before.directRules, tunnelRules = before.tunnelRules) == before
        viewModelScope.launch {
            locationsRepository.saveRoutingSettings(settings)
            if (onlyRules && vpnManager.groupsControl.value != null) rulesChanged.trySend(Unit) else restartVpnIfRunning()
        }
    }

    /**
     * Whether the VPN disclosure has been accepted. Starts false and is only
     * raised by the stored value, so the worst a slow load can do is ask again —
     * the opposite mistake would connect without ever having asked.
     */
    private val _vpnDisclosureAccepted = MutableStateFlow(false)
    val vpnDisclosureAccepted = _vpnDisclosureAccepted.asStateFlow()

    fun acceptVpnDisclosure() {
        _vpnDisclosureAccepted.value = true
        viewModelScope.launch { locationsRepository.acceptVpnDisclosure(nowMillis()) }
    }

    /**
     * Whether the first-run walkthrough has run. Null until the stored answer
     * arrives — the opposite of the flag above, and for the same kind of reason:
     * defaulting to "not seen" would flash the welcome screen at
     * somebody on their hundredth launch, every launch, for as long as the read
     * took.
     */
    private val _onboardingSeen = MutableStateFlow<Boolean?>(null)
    val onboardingSeen = _onboardingSeen.asStateFlow()

    fun markOnboardingSeen() {
        _onboardingSeen.value = true
        viewModelScope.launch { locationsRepository.setOnboardingSeen(nowMillis()) }
    }

    /** "Replay first run". Clears the note so the walkthrough is offered again. */
    fun replayOnboarding() {
        _onboardingSeen.value = false
        viewModelScope.launch { locationsRepository.setOnboardingSeen(null) }
    }

    init {
        viewModelScope.launch {
            subscriptionSettings.collect { settings ->
                // Only what the setting itself started. A connect the person pressed
                // is not ended by a list folded, a filter chip or a pin.
                if (!settings.hasAnyLowest() && (selectionIsLowest || pendingLowestCandidates != null)) {
                    cancelAutomaticSelection()
                }
            }
        }
        loadCurrentConfig()
        viewModelScope.launch {
            _subscriptionSettings.value = locationsRepository.getSubscriptionSettings()
            _subscriptionSettingsLoaded.value = true
        }
        viewModelScope.launch { rules.load() }
        viewModelScope.launch { loadServiceLines() }
        viewModelScope.launch { for (changed in rulesChanged) if (!takeRules()) restartVpnIfRunning() }
        viewModelScope.launch {
            combine(vpnManager.groupsControl, locationsRepository.changes, settingsWritten) { control, _, _ -> control }
                .collectLatest { _rulesPending.value = pendingOf(it) }
        }
        // The files may have come before there was a session to ask what it lacks.
        viewModelScope.launch {
            vpnManager.groupsControl.collect {
                restartIfSetsCame()
                takeNames()
            }
        }
        viewModelScope.launch { rules.live.collect { leaveSilentServers(it) } }
        viewModelScope.launch { vpnManager.adopted.collect { followAdopted() } }
        viewModelScope.launch {
            _routingSettings.value = locationsRepository.getRoutingSettings()
        }
        viewModelScope.launch {
            _vpnDisclosureAccepted.value = locationsRepository.isVpnDisclosureAccepted()
        }
        viewModelScope.launch {
            _onboardingSeen.value = locationsRepository.isOnboardingSeen()
        }
        viewModelScope.launch { vpnManager.status.collect { noteWhetherTheLineCarries(it) } }
        viewModelScope.launch {
            vpnManager.askingForAdminPassword.collect { asks -> _state.update { it.copy(asksPassword = asks) } }
        }
        startSubscriptionAutoRefresh()
        startProviderSets()

        viewModelScope.launch {
            locationsRepository.changes
                .drop(1)
                .collect {
                    syncListSettings()
                    loadCurrentConfigNow()
                    rules.load()
                    loadServiceLines()
                    takeNames()
                    // A refresh ends a search only by taking the pressed line away.
                    val tapped = searchingFor
                    if (tapped != null && locationsRepository.getAllLocations().none { it.storageId == tapped }) {
                        cancelAutomaticSelection()
                    }
                }
        }

        viewModelScope.launch {
            // What the tunnel did on its own, in the same place the app's other
            // one-off messages appear: a session over UDP that the carrier
            // silenced, moved to a TCP transport (#27), and a
            // session moved to another line of the country because its own
            // stopped answering. Both change the active location, and on
            // Android the one who changed it is the VPN service, with a
            // repository of its own, so the screen reads it again here.
            vpnManager.notices.collect {
                loadCurrentConfigNow()
                _autoRefreshNotice.emit(it)
            }
        }

        viewModelScope.launch {
            // The tunnel just came up: pull the server lists through it, so
            // the session begins with the rooms the server has now rather than
            // the ones stored when the app last ran. Where a list is reachable
            // only through the tunnel, this is the first chance to read it.
            var wasConnected = false
            vpnManager.status.collect { status ->
                val nowConnected = status is VpnStatus.Connected
                if (nowConnected && !wasConnected) {
                    viewModelScope.launch { refreshSubscriptionsThroughTheTunnel() }
                }
                wasConnected = nowConnected
            }
        }

        askForRating?.let { ask -> viewModelScope.launch { askForRatingWhenItWorks(ask) } }

        viewModelScope.launch {
            combine(vpnManager.status, vpnManager.hold) { status, hold -> status to hold }.collect { (status, hold) ->
                _state.update {
                    val next = it.applying(status, hold)
                    // Between failover attempts the old tunnel is deliberately
                    // down. Keep Cancel visible until the selection job ends.
                    if (selectionJob?.isActive == true && status is VpnStatus.Disconnected) {
                        next.copy(isVpnLoading = true)
                    } else {
                        next
                    }
                }
                // Said where the app's other one-off messages are: what stood
                // under the button is gone the moment the session is up.
                if (status is VpnStatus.Connected) {
                    moveToTell?.let { moveToTell = null; _autoRefreshNotice.emit(it) }
                } else if (status is VpnStatus.Error) {
                    moveToTell = null
                }
                if (status !is VpnStatus.Connected) {
                    measurementEpoch++
                    _channelLatency.value = null
                }
            }
        }
    }

    /**
     * Once a session has held, and never in a run of the app that saw one fail.
     * The system decides whether anything is shown, and tells nobody what was
     * answered, so there is nothing here to ask the person first or thank for.
     */
    private suspend fun askForRatingWhenItWorks(ask: () -> Boolean) {
        var failed = false
        vpnManager.status.collectLatest { status ->
            if (status is VpnStatus.Error) failed = true
            if (failed || status !is VpnStatus.Connected) return@collectLatest
            delay(RatingRecord.GOOD_SESSION_MILLIS)
            withContext(NonCancellable) {
                val now = clock()
                val record = locationsRepository.getRatingRecord().afterGoodSession(now)
                locationsRepository.setRatingRecord(if (record.mayAsk(now) && ask()) record.asked(now) else record)
            }
        }
    }

    fun loadCurrentConfig(onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            loadCurrentConfigNow()
            onComplete()
        }
    }

    private suspend fun loadCurrentConfigNow() {
        val active = locationsRepository.getActiveLocation()
        if (active == null) {
            val reason = getString(Res.string.blocked_no_location)
            _state.update {
                it.copy(
                    selectedLocation = null,
                    configData = LocationConfig(),
                    canStartVpn = false,
                    startBlockedReason = reason
                )
            }
            return
        }

        val normalized = active.location
        val locationItem = LocationItem(
            storageId = active.storageId,
            fullName = normalized.shownName(active.settingsHidden()),
            config = normalized,
            subscriptionUrl = active.subscriptionUrl,
            subscriptionOriginLink = active.subscriptionOriginLink,
            metadata = active.metadata
        )

        val blocked = if (normalized.isComplete()) null else getString(Res.string.blocked_incomplete)
        val byGroups = goesByGroups()
        _state.update {
            it.copy(
                byGroups = byGroups,
                configData = normalized,
                selectedLocation = locationItem,
                // A connection that failed before this screen knew what was selected.
                failedLocation = it.failedLocation ?: locationItem.takeIf { _ -> it.failure != null && it.selectedLocation == null },
                canStartVpn = normalized.isComplete(),
                startBlockedReason = blocked
            )
        }
    }

    suspend fun performPing(): Long? {
        return vpnManager.ping(_state.value.configData)
    }

    suspend fun performPingFor(config: LocationConfig): Long? {
        return vpnManager.ping(config)
    }

    /** See [VpnManager.canPing]: never probe what cannot answer. */
    fun canPing(config: LocationConfig): Boolean = vpnManager.canPing(config)

    suspend fun checkConnectionFor(config: LocationConfig): Long? {
        return vpnManager.checkConnection(config)
    }

    fun startVpnContinuation() {
        _state.update { it.copy(isVpnLoading = true, failure = keptFailure()) }
    }

    /** The user has read the last failure and waved it away. */
    fun dismissFailure() {
        _state.update { it.copy(failure = keptFailure()) }
    }

    /**
     * A connect nobody pressed for: "connect on launch", and the Windows app
     * reopened with administrator rights to finish the connect that asked for
     * them. Both can be true of one start, and a second press would cancel
     * what the first began.
     */
    fun connectUnasked() {
        if (_state.value.isVpnLoading || _state.value.isVpnConnected) return
        ToggleVpn()
    }

    fun ToggleVpn() {
        val status = vpnManager.status.value
        pendingLowestCandidates?.let { ranked ->
            pendingLowestCandidates = null
            startLowest(ranked)
            return
        }
        if ((selectionJob?.isActive == true && status !is VpnStatus.Connected) ||
            _state.value.isVpnLoading ||
            status is VpnStatus.Connecting ||
            status is VpnStatus.Reconnecting
        ) {
            cancelAutomaticSelection()
            viewModelScope.launch {
                vpnManager.stopVpn()
                _state.update { it.copy(isVpnConnected = false, isVpnLoading = false) }
            }
            return
        }
        press(downAlready = false)
    }

    /**
     * What a press with nothing on its way does. [downAlready] is a command's
     * word that the tunnel this model still calls connected is gone, so what
     * is wanted is a connection and not the end of one.
     */
    private fun press(downAlready: Boolean) {
        viewModelScope.launch {
            _state.update { it.copy(isVpnLoading = true, failure = keptFailure()) }
            try {
                if (!downAlready && (_state.value.isVpnConnected || vpnManager.status.value is VpnStatus.Connected)) {
                    cancelAutomaticSelection()
                    refreshSubscriptionsBeforeStop()
                    vpnManager.stopVpn()
                } else {
                    val active = locationsRepository.getActiveLocation()
                    if (active == null || !active.location.isComplete()) {
                        val reason = getString(Res.string.blocked_invalid)
                        _state.update {
                            it.copy(
                                isVpnLoading = false,
                                canStartVpn = false,
                                startBlockedReason = reason
                            )
                        }
                        return@launch
                    }
                    // By its list's rules or the person's services: the groups pick among the servers and
                    // watch them, so nothing here picks one, and one server's transport says nothing.
                    if (goesByGroups() != null) {
                        vpnManager.startVpn()
                        return@launch
                    }
                    // Said before a twenty-second wait for a peer that would
                    // never speak this transport: the server is set up for
                    // the one the link named, and the fix is on the server.
                    TransportMismatch.explanation(active, getString(Res.string.mismatch_explanation))?.let { why ->
                        _state.update { it.copy(isVpnLoading = false).failed(why) }
                        return@launch
                    }
                    val settings = locationsRepository.getSubscriptionSettings()
                    if (settings.lowestEnabledFor(active.subscriptionUrl)) {
                        startLowest()
                    } else if (settings.smartConnect && vpnManager.canProbeTransports) {
                        startSmartConnect(active)
                    } else {
                        vpnManager.startVpn()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = e.message ?: getString(Res.string.connect_start_failed)
                _state.update {
                    it.copy(isVpnLoading = false).failed(failure)
                }
            }
        }
    }

    /**
     * A command given outside the app: what the big button would do, and how it
     * went. A connect goes the way a press goes, smart connect and the lowest
     * ping included, and one over a tunnel that is up does nothing.
     *
     * [running] is the platform's own word that a tunnel is up, and it is taken
     * over the status both ways. A command can be what starts this process, and
     * the status then has yet to hear of a tunnel that was up before it; or it
     * wakes one that slept while the VPN was switched off in the system's
     * settings, and the status still says connected.
     */
    suspend fun runCommand(
        command: OutsideCommand,
        running: Boolean,
        patienceMillis: Long = COMMAND_PATIENCE_MILLIS
    ): CommandOutcome {
        _subscriptionSettingsLoaded.first { it }
        val status = vpnManager.status.value
        val up = running || isComingUp() || status is VpnStatus.Connecting || status is VpnStatus.Reconnecting
        val connect = when (command) {
            OutsideCommand.Connect -> true
            OutsideCommand.Disconnect -> false
            OutsideCommand.Toggle -> !up
        }
        if (!connect) {
            cancelAutomaticSelection()
            if (running) refreshSubscriptionsBeforeStop()
            // Asked for with nothing up as well: a kill switch may be holding the network with no tunnel.
            vpnManager.stopVpn()
            return CommandOutcome.Disconnected
        }
        if (running) return CommandOutcome.Connected
        if (!up) {
            // The first connection explains itself on the screen, and the system asks its own question over it.
            if (!locationsRepository.isVpnDisclosureAccepted()) {
                return CommandOutcome.Refused(getString(Res.string.command_open_first))
            }
            if (status is VpnStatus.Connected) press(downAlready = true) else ToggleVpn()
        }
        withTimeoutOrNull(patienceMillis) { while (isComingUp()) delay(COMMAND_LOOK_MILLIS) }
            ?: return CommandOutcome.Connecting
        val ended = _state.value
        return if (ended.isVpnConnected) {
            CommandOutcome.Connected
        } else {
            CommandOutcome.Refused(
                ended.failure?.let { noticeText(it) } ?: ended.startBlockedReason
                    ?: getString(Res.string.connect_start_failed)
            )
        }
    }

    /** A connection being chosen or being made. */
    fun isComingUp(): Boolean = selectionJob?.isActive == true || _state.value.isVpnLoading

    /**
     * After a refresh of the server lists, starts a running tunnel again when
     * the refresh calls for it, by the one rule
     * ([SubscriptionRefreshReport.restartsRunningTunnel]) and the selection as
     * the refresh left it, which this model has read by the time a refresh
     * hands its report on. [selectionMoved] is what the refresh says of itself
     * ([SubscriptionRefreshReport.selectionChanged]), which the home screen
     * passes; the settings screens do not say. [restartVpnIfRunning] asks the
     * store again before it starts anything.
     */
    fun restartVpnAfterRefresh(report: SubscriptionRefreshReport, selectionMoved: Boolean? = null) {
        val hasSelection = _state.value.selectedLocation != null
        if (report.restartsRunningTunnel(hasSelection = hasSelection, selectionMoved = selectionMoved)) {
            restartVpnIfRunning()
            return
        }
        viewModelScope.launch { restartIfServersDiffer() }
    }

    /**
     * By a list's rules the session holds all of the list's servers and its groups, and by the services
     * the servers of every list, so a change of any of them is a change of the tunnel, whatever became of
     * the active entry. Only of what the session goes by: a pick made meanwhile has started its own.
     */
    private suspend fun restartIfServersDiffer() {
        val built = vpnManager.groupsControl.value?.built?.takeUnless { it == BuiltFrom.UNKNOWN } ?: return
        // None is a list that no longer goes by rules: the session must not go on by them.
        if (rulesLaunch()?.built?.list != built.list) restartVpnIfRunning()
    }

    /** After a server was removed by hand: what is selected now, and a running session without it. */
    fun locationRemoved() {
        viewModelScope.launch {
            loadCurrentConfigNow()
            restartIfServersDiffer()
        }
    }

    /**
     * Starts a running tunnel again on the selected server: after a change of
     * a setting the tunnel is built from (routing, the connection mode, the
     * proxy, the apps that bypass it), after a pick or an edit of a server,
     * after a refresh that calls for it.
     *
     * With nothing selected there is nothing to start it again on, so nothing
     * is started and nothing is stopped. That is the state a refusal leaves
     * when its list held the selected server (LocationBundleV4.selectionWithdrawn):
     * the session runs on, and a start with no server would end it on iOS
     * and the desktop, or hold it on Android, for a setting the person changed.
     * The store is asked and not this model's [HomeScreenState.selectedLocation]:
     * a pick writes the store and then calls here before the model has read it.
     * It is asked past its lock ([LocationsRepository.peekActiveLocationId]): a
     * restart waits for nothing else that is being done with the store, a
     * refresh least of all (it used to hold that lock while it downloaded, and
     * does not now). And the status is asked again once the answer is in: a
     * Disconnect pressed meanwhile stands, and is not undone by a start.
     */
    fun restartVpnIfRunning() {
        // With no tunnel there is nothing to start again, and a search under way goes on.
        if (searchingFor == null || vpnManager.status.value.isRunning()) cancelAutomaticSelection()
        when (vpnManager.status.value) {
            VpnStatus.Connected,
            VpnStatus.Connecting,
            VpnStatus.Reconnecting -> viewModelScope.launch {
                if (locationsRepository.peekActiveLocationId() == null) return@launch
                if (!vpnManager.status.value.isRunning()) return@launch
                _state.update { it.copy(isVpnLoading = true, failure = null) }
                vpnManager.startVpn()
            }

            VpnStatus.Disconnected,
            VpnStatus.Stopping,
            is VpnStatus.Error -> Unit
        }
    }
    private fun updateLocationConfig(block: (LocationConfig) -> LocationConfig) {
        _state.update { it.copy(configData = block(it.configData)) }
    }
    fun suggestedLogsFileName(): String = "ghostlane-logs.txt"

    /** What a sheet copies for the user: the platform's clipboard, with no message of its own. */
    fun copyToClipboard(text: String) = configImporter.copyToClipboard(text)

    fun onSaveLogsToFile(
        target: Any,
        onSaved: (String) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            val content = buildLogsExport(logs.value)
            logExporter.writeLogs(target, content)
                .onSuccess { savedPath ->
                    onSaved(
                        // "Logs saved" is what an exporter answers when it has no path to name.
                        if (savedPath.isBlank() || savedPath == "Logs saved") {
                            getString(Res.string.logs_saved)
                        } else {
                            getString(Res.string.logs_saved_to, savedPath)
                        }
                    )
                }
                .onFailure { error ->
                    if (error is ExportCancelled) return@onFailure
                    onError(error.message ?: getString(Res.string.logs_save_failed))
                }
        }
    }

    fun onShareLogs(
        onShared: (String) -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            val content = buildLogsExport(logs.value)
            logExporter.shareLogs(content)
                // A share sheet that did its work needs no word after it.
                .onSuccess { message -> if (message.isNotBlank()) onShared(message) }
                .onFailure { error ->
                    if (error is ExportCancelled) return@onFailure
                    onError(error.message ?: getString(Res.string.logs_share_failed))
                }
        }
    }

    fun onPasteFromClipboard(
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ) {
        val text = configImporter.getFromClipboard()
        if (text == null) {
            viewModelScope.launch { onError(getString(Res.string.clipboard_empty)) }
            return
        }
        onImportFullConfig(text, onComplete, onError)
    }

    fun onFileSelected(
        fileSource: Any,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            val text = configImporter.readTextFromSource(fileSource)
            if (text == null) {
                onError(getString(Res.string.import_read_failed))
            } else {
                onImportedFile(text, onComplete, onError)
            }
        }
    }

    /**
     * The text of a file the person chose. A saved copy of the server list is
     * asked about, with what restoring it does, and only its yes restores;
     * anything else is added as a paste is.
     */
    fun onImportedFile(
        text: String,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            if (previewOf(text).kind == ImportPreview.Kind.Backup) {
                askBeforeImport(text, onComplete, onError, restore = true)
            } else {
                onImportFullConfig(text, onComplete, onError)
            }
        }
    }

    /** Read on the screen's thread only when it is short: a whole list takes long enough to be seen. */
    private suspend fun previewOf(text: String): ImportPreview {
        fun read() = runCatching { ImportPreview.of(text) }.getOrElse { ImportPreview(ImportPreview.Kind.Server, null) }
        return if (text.length <= PREVIEW_AT_ONCE_CHARS) read() else withContext(Dispatchers.Default) { read() }
    }

    /**
     * A `ghostlane://add?url=…` (or `proofkit://`) or `https://proofkit.org/add#…` link, handed
     * to the app by the system: the same import a paste goes through, once
     * the payload is out of the envelope. So is a button written for another
     * app, which Android hands over too. Not an import link at all is an
     * answer, not a crash — a bot or a panel may hand us a link we never
     * taught it.
     */
    fun onImportLink(
        uri: String,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ) {
        val payload = ImportLink.payloadOf(uri) ?: ImportLink.listAddressOf(uri)
        if (payload == null) {
            viewModelScope.launch { onError(getString(Res.string.import_not_a_link)) }
            return
        }
        askBeforeImport(payload, onComplete, onError)
    }

    /**
     * An import that began outside the person's own typing (a link another app
     * or a page opened, a scanned code): what is to be added and where from is
     * put to the person first. Nothing is fetched or stored until
     * [confirmPendingImport]; [cancelPendingImport] leaves no trace.
     *
     * Two of the person's own imports are asked about too: a list address that
     * is not protected on the way ([own]), and a saved copy chosen as a file
     * ([restore]).
     */
    fun askBeforeImport(
        rawText: String,
        onComplete: () -> Unit,
        onError: (String) -> Unit,
        own: Boolean = false,
        restore: Boolean = false
    ) {
        if (rawText.isBlank()) {
            viewModelScope.launch { onError(getString(Res.string.import_empty)) }
            return
        }
        if (_pendingImport.value != null || previewJob?.isActive == true) {
            // What the open question adds stays what the person was shown.
            viewModelScope.launch { onError(getString(Res.string.import_busy)) }
            return
        }
        pendingImportCallbacks = onComplete to onError
        previewJob = viewModelScope.launch {
            var preview = previewOf(rawText)
            // A saved copy that came from outside only adds, and is asked about as that.
            if (!restore && preview.kind == ImportPreview.Kind.Backup) {
                preview = preview.copy(
                    kind = if (preview.count > 1) ImportPreview.Kind.List else ImportPreview.Kind.Server
                )
            }
            _pendingImport.value = PendingImport(rawText, preview, own = own, restore = restore)
        }
    }

    fun confirmPendingImport() {
        val pending = _pendingImport.value ?: return
        val callbacks = pendingImportCallbacks
        _pendingImport.value = null
        pendingImportCallbacks = null
        import(pending.text, pending.restore, callbacks?.first ?: {}, callbacks?.second ?: {})
    }

    fun cancelPendingImport() {
        previewJob?.cancel()
        _pendingImport.value = null
        pendingImportCallbacks = null
    }

    fun onImportFullConfig(
        rawText: String,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (rawText.isBlank()) {
            viewModelScope.launch { onError(getString(Res.string.import_empty)) }
            return
        }
        if (ImportPreview.isUnprotected(rawText)) {
            askBeforeImport(rawText, onComplete, onError, own = true)
            return
        }
        import(rawText, restore = false, onComplete, onError)
    }

    private fun import(
        rawText: String,
        restore: Boolean,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            val telling = tellThatImporting()
            try {
                val report = withContext(Dispatchers.IO) {
                    locationsRepository.importReport(
                        text = rawText,
                        subscriptionProxy = vpnManager.subscriptionFetchProxy(),
                        restore = restore
                    )
                }
                // The first launch can be a provider's link. Its list is on the
                // board, so the screen that asks for one has nothing left to ask.
                if ((report.imported || report.refused != null) && _onboardingSeen.value != true) markOnboardingSeen()
                // The list's host refused this device. The list is on the board
                // now with nothing in it but why; said here too, because the
                // person who pasted it is waiting to hear what came of it, and
                // "Server list added" would be the wrong answer.
                report.refused?.let { refusal ->
                    loadCurrentConfigNow()
                    onError(refusal.localizedText())
                    return@launch
                }
                if (!report.imported) {
                    // A partner link that did not resolve is not a malformed config
                    // — the user's next move is their provider's bot, not another paste.
                    val failure = report.failure
                    onError(
                        when {
                            isPartnerLink(rawText) -> getString(Res.string.import_partner_unresolved)
                            CryptCodec.lacksKeyFor(rawText) -> getString(Res.string.import_needs_released_build)
                            failure != null -> failure.localizedMessage()
                            // The lists inside a config are asked for only with one that came by its address.
                            ServerConfigs.clashConfig(rawText)?.get("proxy-providers") is JsonObject -> getString(Res.string.import_nested_only)
                            else -> getString(Res.string.import_nothing_valid)
                        }
                    )
                    return@launch
                }
                loadCurrentConfigNow()
                onComplete()
                // One sentence or two, said once: how many came, how many lines
                // did not and why, and that a longer list was cut.
                val refused = report.refusedLines
                val notes = buildList {
                    if (refused.total > 0) {
                        val why = listOfNotNull(
                            refused.notSupported.takeIf { it > 0 }
                                ?.let { getString(Res.string.left_out_not_supported, it) },
                            refused.damaged.takeIf { it > 0 }?.let { getString(Res.string.left_out_damaged, it) },
                            refused.thisDevice.takeIf { it > 0 }
                                ?.let { getString(Res.string.left_out_this_device, it) }
                        ).joinToString(" · ")
                        add(getString(Res.string.import_added_left_out, report.added, refused.total, why))
                    }
                    if (report.leftOut) add(getString(Res.string.import_left_out, MAX_LIST_SERVERS))
                }
                if (notes.isNotEmpty()) onError(notes.joinToString(" "))
            } catch (e: Exception) {
                val message = e.message ?: getString(Res.string.import_failed)
                _state.update {
                    it.copy(
                        canStartVpn = false,
                        startBlockedReason = message
                    )
                }
                onError(message)
            } finally {
                stopTellingThatImporting(telling)
            }
        }
    }

    /** Imports under way: the screen says so while there is one that takes longer than a blink. */
    private var importsRunning = 0

    private fun tellThatImporting(): Job {
        importsRunning++
        return viewModelScope.launch {
            delay(IMPORT_NOTICE_AFTER_MILLIS)
            _state.update { it.copy(importing = true) }
        }
    }

    private fun stopTellingThatImporting(telling: Job) {
        telling.cancel()
        if (--importsRunning == 0) _state.update { it.copy(importing = false) }
    }

    fun refreshSubscriptions(
        onComplete: (report: SubscriptionRefreshReport) -> Unit = {}
    ) {
        viewModelScope.launch {
            val report = locationsRepository.refreshSubscriptions(
                subscriptionProxy = vpnManager.subscriptionFetchProxy()
            )
            loadCurrentConfigNow()
            onComplete(report)
        }
    }

    fun refreshSubscription(
        subscriptionUrl: String,
        onComplete: (report: SubscriptionRefreshReport) -> Unit = {}
    ) {
        viewModelScope.launch {
            val report = locationsRepository.refreshSubscription(
                subscriptionUrl = subscriptionUrl,
                subscriptionProxy = vpnManager.subscriptionFetchProxy()
            )
            loadCurrentConfigNow()
            onComplete(report)
        }
    }

    /**
     * Removes a subscription and every location it brought in. Stops the tunnel
     * first when the active location is one of them, otherwise the VPN would keep
     * running against a config the user just deleted. A session by the services may
     * hold servers of it beside those of other lists: it goes on without them.
     */
    fun deleteSubscription(
        subscriptionUrl: String,
        onComplete: (removedCount: Int) -> Unit = {}
    ) {
        cancelAutomaticSelection()
        viewModelScope.launch {
            val activeBelongsToSubscription = locationsRepository.getActiveLocation()
                ?.subscriptionUrl?.trim() == subscriptionUrl.trim()
            val stopped = activeBelongsToSubscription && _state.value.isVpnConnected
            if (stopped) {
                vpnManager.stopVpn()
                _state.update { it.copy(isVpnConnected = false, isVpnLoading = false) }
            }
            val removed = locationsRepository.deleteSubscription(subscriptionUrl)
            // The store forgot what the settings kept about the list as it
            // removed it. The copy held here forgets it too, or the next
            // setting saved from this screen would write it back.
            _subscriptionSettings.update { it.withoutSubscription(subscriptionUrl) }
            loadCurrentConfigNow()
            // One that is being stopped may say that it runs still, and is not to come back.
            if (!stopped) restartIfServersDiffer()
            onComplete(removed)
        }
    }

    /**
     * Polls every few minutes and refreshes whatever is due, rather than sleeping
     * for the whole interval: the interval is a user setting that can change
     * under us, and a coroutine parked for a week would not notice.
     */
    private fun startSubscriptionAutoRefresh() {
        viewModelScope.launch {
            subscriptionSettingsLoaded.first { it }
            subscriptionSettings.map { it.autoUpdate to it.updateIntervalHours }
                .distinctUntilChanged().collectLatest { (autoUpdate, _) ->
                if (autoUpdate) {
                    while (true) {
                        refreshDueSubscriptionsIfNeeded()
                        delay(SUBSCRIPTION_AUTO_REFRESH_POLL_MS)
                    }
                }
            }
        }
    }

    /**
     * Keeps the sets of the lists' routing profiles: looked at when the stored
     * lists change and every few minutes, so that a download that failed is
     * tried again and a week-old one renewed.
     */
    private fun startProviderSets() {
        val keeper = providerSets
        if (keeper == null && listSets == null) return
        viewModelScope.launch {
            subscriptionSettingsLoaded.first { it }
            while (true) {
                // A change that comes while a file is downloaded is looked at after it: the
                // file is most likely still asked for, and would begin again.
                val seen = locationsRepository.changes.value
                keeper?.keep(
                    bundle = locationsRepository.getBundle(),
                    proxy = vpnManager.subscriptionFetchProxy(),
                    renew = _subscriptionSettings.value.autoUpdate
                )
                keepListSets()
                withTimeoutOrNull(SUBSCRIPTION_AUTO_REFRESH_POLL_MS) { locationsRepository.changes.first { it != seen } }
            }
        }
    }

    /**
     * What the rules of each list that goes by them name, downloaded beside the session. The files
     * of every list with groups are kept: a person may put it back on its rules at any press.
     */
    private suspend fun keepListSets() {
        val keeper = listSets ?: return
        val bundle = locationsRepository.getBundle()
        val urls = bundle.settings.listsByRules
        // A list its host refused is still here, and is served again with its groups.
        val all = bundle.locations.mapNotNull { it.subscriptionUrl } + bundle.refusedLists.map { it.subscriptionUrl }
        val withGroups = all.map(String::trim).filter(String::isNotEmpty)
            .distinct()
            .filter { locationsRepository.getListGroups(it) != null }
        keeper.retain(urls + withGroups)
        for (url in urls) {
            val groups = locationsRepository.getListGroups(url) ?: continue
            keeper.keep(url, groups, vpnManager.subscriptionFetchProxy())
        }
        restartIfSetsCame()
    }

    private suspend fun refreshDueSubscriptionsIfNeeded() {
        // Background pass: failures here are not surfaced — the user did not ask
        // for it, and the next manual refresh will report the reason.
        val report = withContext(Dispatchers.IO) {
            locationsRepository.refreshDueSubscriptions(
                subscriptionProxy = vpnManager.subscriptionFetchProxy()
            )
        }
        if (report.updatedCount > 0) {
            loadCurrentConfigNow()
            if (_subscriptionSettings.value.notifyOnUpdate) {
                _autoRefreshNotice.emit(report.localizedBulkMessage())
            }
        }
    }

    /**
     * Refreshes every subscription over the live tunnel, when auto-update is
     * on. A failure is not surfaced: the user did not ask, and the scheduled
     * pass reports the reason next time. Together with the periodic pass and
     * the extension's own reads after a room handover (iOS), this is what
     * keeps a client on a rotating server holding a live room.
     */
    private suspend fun refreshSubscriptionsThroughTheTunnel() {
        if (!_subscriptionSettings.value.autoUpdate) return
        runCatching {
            withContext(Dispatchers.IO) {
                locationsRepository.refreshSubscriptions(
                    subscriptionProxy = vpnManager.subscriptionFetchProxy()
                )
            }
        }
        loadCurrentConfigNow()
    }

    /**
     * One more pull through the still-live tunnel before it is torn down, so
     * the stored lists are current for the next start. Only where the wait
     * buys something - an olcRTC location whose server advertised standby
     * rooms - and bounded: Stop must never hang on a tunnel that is already
     * dying, and everyone else stops at once.
     */
    private suspend fun refreshSubscriptionsBeforeStop() {
        if (!_subscriptionSettings.value.autoUpdate) return
        val active = locationsRepository.getActiveLocation()?.location ?: return
        if (active.kind != LocationKind.Olcrtc || active.failoverRoomIds.isEmpty()) return
        withTimeoutOrNull(PRE_DISCONNECT_REFRESH_TIMEOUT_MS) {
            runCatching {
                withContext(Dispatchers.IO) {
                    locationsRepository.refreshSubscriptions(
                        subscriptionProxy = vpnManager.subscriptionFetchProxy()
                    )
                }
            }
        }
    }

    private suspend fun buildLogsExport(logs: List<String>): String =
        LogsExport.build(vpnManager, logs)
}

/** What an import would add, held until the person says yes. */
data class PendingImport(
    val text: String,
    val preview: ImportPreview,
    /** The person's own paste or file, not another app's or a page's doing. */
    val own: Boolean = false,
    /** A saved copy the person chose as a file: the yes restores it. */
    val restore: Boolean = false
)

/**
 * Whether a list's provider can be of help with [failure]. Not where the cause
 * is this device's, and least of all with no network or with the kill switch
 * holding it, when the page would not open either.
 */
private fun providerCanHelp(failure: String): Boolean =
    failure !in OlcrtcFailure.OF_THIS_DEVICE && !failure.isKillSwitchHoldSentence()

/** Text up to this long is read for the question at once; a longer one away from the screen's thread. */
private const val PREVIEW_AT_ONCE_CHARS = 16 * 1024

data class HomeScreenState(
    val isVpnConnected: Boolean,
    val isVpnLoading: Boolean = false,
    val selectedLocation: LocationItem?,
    val configData: LocationConfig,
    val shouldShowConfigInvalidReminder: Boolean,
    val canStartVpn: Boolean,
    val startBlockedReason: String?,
    /** Why the last connection attempt failed, or null when nothing has. */
    val failure: String? = null,
    /** What smart connect is doing ("Checking Reality…"), until the connection settles. */
    val progress: String? = null,
    /**
     * The platform holds the tunnel until a server is picked
     * ([TunnelHold.NonePicked]): traffic waits, and the screen is the pick,
     * with Disconnect beside it to end the hold.
     */
    val heldForPick: Boolean = false,
    /** A server list is being fetched or read: said in the strip, calmly, until the answer comes. */
    val importing: Boolean = false,
    /** The system is about to ask for the administrator's password, on a connect. */
    val asksPassword: Boolean = false,
    /** The server that [failure] tells of ([failed]). */
    val failedLocation: LocationItem? = null,
    /**
     * Whose groups a session goes by, its list's or those of the person's services, and not by
     * [selectedLocation], which then only says which list. What names "the server in use" asks this first.
     */
    val byGroups: ByGroups? = null
) {
    /** By a list's rules, which say everything themselves: what its provider's routing profile adds does not apply. */
    val byListsRules: Boolean get() = byGroups == ByGroups.LIST

    /**
     * The state after a connection failed with [why]. The failure is the server's that is
     * selected now, and stays its when another is picked under the words.
     */
    fun failed(why: String): HomeScreenState =
        copy(failure = why, failedLocation = failedLocation.takeIf { failure == why } ?: selectedLocation)

    /** Where the provider of the server that would not connect can be written to, or null. */
    val providerSupportUrl: String?
        get() = failedLocation?.metadata?.subscription?.supportUrl
            ?.takeIf { failure?.let(::providerCanHelp) == true }
            ?.let(::browsableLink)

    /** Nothing to connect and no session on its way: the screen asks for a list, or for a pick. */
    val requiresSetup: Boolean
        get() = !canStartVpn && !isVpnConnected && !isVpnLoading

    /**
     * Servers on the board ([hasLocations]) and none of them selected
     * ([selectedId] null): the strip and the button ask for a pick, never for
     * a list the person has. So after a refusal took the selected server with
     * its list, and while the platform holds a tunnel for a pick.
     */
    fun picksServer(hasLocations: Boolean, selectedId: String?): Boolean =
        requiresSetup && hasLocations && selectedId == null

    /**
     * What is under way while connecting, for the strip's calm second line:
     * the system's question for the password announced before it comes, else
     * what the attempt is trying. Both are part of an ordinary connect.
     */
    val underWay: String?
        get() = ADMIN_PASSWORD_AHEAD.takeIf { asksPassword && isVpnLoading } ?: progress

    /** Disconnect is offered beside the pick: the hold blocks traffic, and the person may end it instead. */
    val offersDisconnect: Boolean
        get() = heldForPick

    /**
     * The one line worth putting in the red band under the status strip: what
     * went wrong, or failing that what is stopping the user from starting at
     * all. Never [progress]: an ordinary connect is no failure and must not look
     * like one, so the strip says it in its own calm second line.
     *
     * `startBlockedReason` is deliberately not shown while a location is merely
     * missing — the status pill already says "no location" and the button reads
     * SETUP, so repeating it adds noise rather than information.
     */
    /**
     * [keyGone]: the status probe has marked the selected room's key as revoked. A
     * server without our key stays silent, which the engine cannot tell from an
     * older server, so the protocol text is replaced by the one remedy that works.
     */
    fun notice(keyGone: Boolean = false): String? = failure
        ?.let {
            val revocable = it == OlcrtcFailure.PROTOCOL ||
                it == OlcrtcFailure.KEY ||
                it == OlcrtcFailure.SILENT
            if (keyGone && revocable) OlcrtcFailure.KEY_GONE else it
        }
        ?: startBlockedReason?.takeIf { selectedLocation != null && !canStartVpn }

    /**
     * Whether the notice can be waved away. A failure can: it is about an
     * attempt that is over. The one exception says a desktop's kill switch
     * is holding traffic. The machine has no network for as long as
     * that block stands, the status behind the sentence does not change, so
     * nothing would say it a second time, and without it the screen reads
     * "not connected" over a machine where nothing loads.
     */
    val noticeDismissible: Boolean
        get() = failure != null && !failure.isKillSwitchHoldSentence()

    /**
     * The state after the platform reports [status], and why it holds when it
     * does ([hold]). Pure, so it can be tested.
     */
    fun applying(status: VpnStatus, hold: TunnelHold? = null): HomeScreenState = when (status) {
        VpnStatus.Connected ->
            copy(isVpnConnected = true, isVpnLoading = false, failure = null, progress = null, heldForPick = false)

        VpnStatus.Connecting ->
            copy(isVpnConnected = false, isVpnLoading = true, failure = null, heldForPick = false)

        // A hold for a pick is no reconnect: nothing is on its way until the
        // person picks a server, so it is not drawn as one (a spinner and
        // CANCEL) but as the pick it waits for.
        VpnStatus.Reconnecting -> if (hold == TunnelHold.NonePicked) {
            copy(isVpnConnected = false, isVpnLoading = false, progress = null, heldForPick = true)
        } else {
            copy(isVpnConnected = true, isVpnLoading = true, heldForPick = false)
        }

        // A stop is the user acting on the message — or on nothing, but either
        // way past it. These two used to leave `failure` alone, which meant the
        // banner outlived everything short of a relaunch: read it, press stop,
        // and a red box about a room you had given up on stayed for the rest
        // of the session.
        VpnStatus.Stopping ->
            copy(isVpnConnected = false, isVpnLoading = false, failure = null, progress = null, heldForPick = false)

        VpnStatus.Disconnected ->
            copy(isVpnConnected = false, isVpnLoading = false, failure = null, progress = null, heldForPick = false)

        // The reason used to stop here. The extension goes to real trouble to
        // explain itself — it writes a stage breadcrumb the app reads back
        // precisely because the system will only ever say "disconnected" — and
        // this dropped the message on the floor, leaving a button that spins,
        // returns to START and says nothing. The commonest case of all is a
        // user who declined the VPN permission prompt.
        is VpnStatus.Error ->
            copy(isVpnConnected = false, isVpnLoading = false, progress = null, heldForPick = false)
                .failed(OlcrtcFailure.describe(status.message))
    }
}

/**
 * How often the due check runs, not how often a subscription refreshes — that
 * is [SubscriptionSettings.updateIntervalHours], and a shorter poll is what lets
 * a one-hour setting mean one hour.
 */
private const val SUBSCRIPTION_AUTO_REFRESH_POLL_MS = 5L * 60L * 1_000L
private const val PRE_DISCONNECT_REFRESH_TIMEOUT_MS = 3_000L

/** How long a command given outside the app waits for the connection: the system gives one half a minute in all. */
private const val COMMAND_PATIENCE_MILLIS = 20_000L
/** How long an import may take before the screen says it is loading. */
internal const val IMPORT_NOTICE_AFTER_MILLIS = 400L

private const val COMMAND_LOOK_MILLIS = 100L

/** A tunnel that is up or on its way up: one [HomeScreenViewModel.restartVpnIfRunning] starts again. */
private fun VpnStatus.isRunning(): Boolean =
    this is VpnStatus.Connected || this is VpnStatus.Connecting || this is VpnStatus.Reconnecting
