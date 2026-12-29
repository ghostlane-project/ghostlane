package org.olcbox.app.ui.features.locations

import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.ping_failed
import org.jetbrains.compose.resources.getString
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.olcbox.app.data.datasource.createProxyHttpClient
import org.olcbox.app.vpn.OwnRequestWay
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.OlcrtcNodeStatus
import org.olcbox.app.net.OlcrtcSlots
import org.olcbox.app.ui.components.kit.appendOccupancy
import org.olcbox.app.net.OlcrtcStatusClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.RefusedList
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.settingsHidden
import org.olcbox.app.data.model.shownName
import org.olcbox.app.data.repository.LocationsRepository

data class LocationItem(
    val storageId: String,
    val fullName: String,
    val config: LocationConfig? = null,
    val subscriptionUrl: String? = null,
    /** See LocationEntry.subscriptionOriginLink — an encrypted subscription never prints its URL. */
    val subscriptionOriginLink: String? = null,
    val metadata: LocationMetadata? = null
)

sealed class PingsState {
    object Idle : PingsState()

    data class Loading(
        val lastPings: Map<String, Int?>? = null,
        val currentPings: Map<String, Int?> = emptyMap(),
        val pendingLocationIds: Set<String> = emptySet(),
        val completed: Int = 0,
        val total: Int = 0
    ) : PingsState()

    data class Success(
        val pings: Map<String, Int?>
    ) : PingsState()

    data class Error(
        val message: String,
        val lastPings: Map<String, Int?>? = null
    ) : PingsState()
}

class LocationViewModel(
    private val locationsRepository: LocationsRepository,
    private val olcrtcStatus: OlcrtcStatusClient =
        OlcrtcStatusClient(createProxyHttpClient()),
    /** The way the app's own requests go now (VpnManager.ownRequestWay). */
    private val ownRequestWay: () -> OwnRequestWay = { OwnRequestWay.Direct },
) : ViewModel() {

    /** Keys the status service has said it does not know, until the lists change. */
    private val unknownKeys = mutableSetOf<String>()
    private var askedOf: Set<Pair<String?, String>> = emptySet()
    private var askedBy: OwnRequestWay? = null

    var locations = mutableStateListOf<LocationItem>()
        private set

    var selectedLocationId by mutableStateOf<String?>(null)
        private set

    /**
     * The server lists whose host refused this device: no rows, and on the
     * board all the same, saying why (see RefusedList). Read with [locations].
     */
    var refusedLists by mutableStateOf<List<RefusedList>>(emptyList())
        private set

    var pingsState by mutableStateOf<PingsState>(PingsState.Idle)
        private set

    var stalePingIds by mutableStateOf<Set<String>>(emptySet())
        private set
    private var pingEpoch = 0L

    /** Keep startup/manual measurements, but don't present an old path as live. */
    fun markPingsStale() {
        pingEpoch++
        stalePingIds = stalePingIds + currentPingsSnapshot().keys + activePingJobs.keys
    }

    /**
     * olcRTC occupancy per location storage id.
     *
     * Absent means "not known", never "empty": a node that did not answer must render
     * as it did before occupancy existed rather than as one with no users, which would
     * invite people onto a node that may well be full.
     */
    var olcrtcSlots by mutableStateOf<Map<String, OlcrtcSlots>>(emptyMap())
        private set

    /**
     * How full each olcRTC node has been over the last few polls, by storage id.
     *
     * Not persisted, and deliberately: the sparkline it draws answers "is this
     * filling up or emptying out", which is a question about now. A line restored
     * from yesterday's samples would answer a question nobody asked, and would do
     * it confidently.
     *
     * Fed by [refreshOlcrtcSlots], which already runs on the screen's own tick.
     */
    var olcrtcHistory by mutableStateOf<Map<String, List<Float>>>(emptyMap())
        private set

    /**
     * Locations whose room key the coordinator no longer recognises.
     *
     * Held apart from [olcrtcSlots] because it is a different kind of fact: absent
     * occupancy means "not known", this means "known, and the answer is that this
     * will never connect again". Only a `404` puts an id in here — a coordinator we
     * cannot reach leaves the set exactly as it was.
     */
    var olcrtcRevoked by mutableStateOf<Set<String>>(emptySet())
        private set

    private var olcrtcSlotsJob: Job? = null

    private val activePingJobs = mutableMapOf<String, Job>()
    private val pingSemaphore = Semaphore(LOCATION_PING_PARALLELISM)
    private var loadLocationsJob: Job? = null
    private var loadLocationsRequest = 0
    private val providerDrafts = mutableMapOf<String, ProviderDraft>()

    var editingConfig by mutableStateOf(LocationConfig())
    var editingName by mutableStateOf("")
    var editingId by mutableStateOf<String?>(null)
    var editingSubscriptionUrl by mutableStateOf<String?>(null)
        private set
    var editingSubscriptionIntervalHours by mutableStateOf(SubscriptionMetadata.DEFAULT_UPDATE_INTERVAL_HOURS.toString())
        private set
    var editingServiceProvider by mutableStateOf(LocationConfig.DEFAULT_BYPASS_PROVIDER)
        private set

    var isSaving by mutableStateOf(false)
        private set

    var nameError by mutableStateOf<FieldError?>(null)
        private set

    var serverError by mutableStateOf<FieldError?>(null)
        private set

    var keyError by mutableStateOf<FieldError?>(null)
        private set

    val isFormValid: Boolean
        get() = nameError == null &&
                serverError == null &&
                keyError == null &&
                editingName.isNotBlank() &&
                editingConfig.id.isNotBlank() &&
                editingConfig.key.isNotBlank()

    init {
        loadLocations()
        viewModelScope.launch {
            locationsRepository.changes
                .drop(1)
                .collect {
                    loadLocations()
                }
        }
    }

    fun loadLocations(onComplete: () -> Unit = {}) {
        val requestId = ++loadLocationsRequest
        loadLocationsJob?.cancel()
        loadLocationsJob = viewModelScope.launch {
            val bundle = locationsRepository.getBundle()
            val savedConfigs = bundle.locations
            val currentSelectedId = bundle.activeLocationId

            val nextLocations = savedConfigs.map { entry ->
                val normalized = entry.location
                LocationItem(
                    storageId = entry.storageId,
                    fullName = normalized.shownName(entry.settingsHidden()),
                    config = normalized,
                    subscriptionUrl = entry.subscriptionUrl,
                    subscriptionOriginLink = entry.subscriptionOriginLink,
                    metadata = entry.metadata
                )
            }

            if (requestId != loadLocationsRequest) return@launch

            locations.clear()
            locations.addAll(nextLocations)
            refusedLists = bundle.refusedLists
            refreshOlcrtcSlots()

            // Nothing selected on purpose stays so: the list the selected server
            // came from refused this device, and choosing the first server here
            // would choose for the person what the store declined to (see
            // LocationBundleV4.selectionWithdrawn).
            val nextSelectedId = if (
                !bundle.selectionWithdrawn &&
                nextLocations.isNotEmpty() &&
                (
                        currentSelectedId.isNullOrBlank() ||
                                nextLocations.none { it.storageId == currentSelectedId }
                        )
            ) {
                nextLocations.firstOrNull()?.storageId
            } else {
                currentSelectedId
            }
            if (
                nextSelectedId != currentSelectedId &&
                nextLocations.any { it.storageId == nextSelectedId }
            ) {
                locationsRepository.setActiveLocationId(nextSelectedId)
            }

            if (requestId != loadLocationsRequest) return@launch

            selectedLocationId = nextSelectedId
            onComplete()
        }
    }

    fun selectLocation(id: String, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            locationsRepository.setActiveLocationId(id)
            selectedLocationId = id
            onComplete()
        }
    }

    fun refreshPings(
        targetLocationIds: List<String>? = null,
        performPing: suspend (LocationConfig) -> Long?,
        /**
         * Asked before probing. Static capability is not enough on its own: on
         * iOS the only location that can be measured while the tunnel is up is
         * the one carrying it, and that is a question about state, not kind.
         */
        canPing: (LocationConfig) -> Boolean = { it.isPingable() },
        /** A short caller-owned budget for pre-connect ranking; null keeps the board refresh budget. */
        overallDeadlineMs: Long? = null,
        onComplete: (onlineCount: Int, totalCount: Int) -> Unit = { _, _ -> },
        onError: (String) -> Unit = {}
    ) {
        val requestEpoch = pingEpoch
        val previousPings = currentPingsSnapshot()
        val locationsSnapshot = locations.toList()

        val pingableLocations = locationsSnapshot
            .filter { location ->
                location.config?.let(canPing) == true &&
                        (targetLocationIds == null || targetLocationIds.contains(location.storageId))
            }
            .filterNot { location ->
                activePingJobs.containsKey(location.storageId)
            }

        if (locationsSnapshot.isEmpty()) {
            if (activePingJobs.isEmpty()) {
                pingsState = PingsState.Success(emptyMap())
            }
            onComplete(0, 0)
            return
        }

        if (pingableLocations.isEmpty()) {
            emitPingState(previousPings)
            onComplete(0, 0)
            return
        }

        var completedForThisRequest = 0
        var onlineForThisRequest = 0
        val totalForThisRequest = pingableLocations.size
        val jobsToStart = mutableListOf<Job>()
        var deadlineJob: Job? = null

        pingableLocations.forEach { location ->
            val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
                var ping: Int? = null
                var completedNormally = false
                var errorMessage: String? = null
                try {
                    ping = try {
                        pingSemaphore.withPermit {
                            checkLocationPing(location, performPing, canPing)?.toInt()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    completedNormally = true
                    // Do not cancel measure-on-start during connection setup. Its
                    // answer is still useful, just historical after a path change.
                    stalePingIds = if (requestEpoch == pingEpoch) stalePingIds - location.storageId
                        else stalePingIds + location.storageId

                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    completedNormally = true
                    errorMessage = e.message ?: getString(Res.string.ping_failed)
                } finally {
                    // By identity, so a job that was cancelled and replaced
                    // cannot evict its replacement. Written out rather than
                    // remove(key, value), which is a JVM-only overload: on the
                    // Apple targets that call does not exist and the whole
                    // module fails to compile.
                    val mine = currentCoroutineContext()[Job]
                    if (activePingJobs[location.storageId] === mine) {
                        activePingJobs.remove(location.storageId)
                    }
                    val updatedPings = currentPingsSnapshot().toMutableMap()
                    if (completedNormally) updatedPings[location.storageId] = ping
                    if (ping != null) onlineForThisRequest++
                    completedForThisRequest++
                    errorMessage?.let(onError)
                    emitPingState(updatedPings)
                    if (completedForThisRequest == totalForThisRequest) {
                        deadlineJob?.cancel()
                        onComplete(onlineForThisRequest, totalForThisRequest)
                    }
                }
            }

            activePingJobs[location.storageId] = job
            jobsToStart.add(job)
        }

        emitPingState(previousPings)
        deadlineJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val batches = (totalForThisRequest + LOCATION_PING_PARALLELISM - 1) /
                LOCATION_PING_PARALLELISM
            val requestDeadline = overallDeadlineMs ?: maxOf(
                LOCATION_PING_MINIMUM_DEADLINE_MS,
                batches * LOCATION_PING_TIMEOUT_MS + LOCATION_PING_DEADLINE_GRACE_MS
            )
            delay(requestDeadline)
            jobsToStart.filter(Job::isActive).forEach { it.cancel() }
        }
        jobsToStart.forEach { it.start() }
        deadlineJob.start()
    }

    private fun currentPingsSnapshot(): Map<String, Int?> {
        return when (val state = pingsState) {
            PingsState.Idle -> emptyMap()

            is PingsState.Loading -> {
                state.currentPings.ifEmpty {
                    state.lastPings.orEmpty()
                }
            }

            is PingsState.Success -> {
                state.pings
            }

            is PingsState.Error -> {
                state.lastPings.orEmpty()
            }
        }
    }

    /** A stable copy used to connect in the same order the board just rendered. */
    fun pingSnapshot(locationIds: Collection<String>): Map<String, Int?> {
        val wanted = locationIds.toSet()
        return currentPingsSnapshot().filterKeys { it in wanted }
    }

    /** Cancel an in-flight Connect measurement without discarding completed values. */
    fun cancelPings(locationIds: Collection<String>? = null) {
        pingEpoch++
        val wanted = locationIds?.toSet()
        val ids = activePingJobs.keys.filter { wanted == null || it in wanted }
        ids.forEach { id -> activePingJobs.remove(id)?.cancel() }
        emitPingState()
    }

    private fun emitPingState(
        pings: Map<String, Int?> = currentPingsSnapshot()
    ) {
        val pendingIds = activePingJobs.keys.toSet()

        pingsState = if (pendingIds.isEmpty()) {
            PingsState.Success(pings)
        } else {
            PingsState.Loading(
                lastPings = pings,
                currentPings = pings,
                pendingLocationIds = pendingIds,
                completed = 0,
                total = pendingIds.size
            )
        }
    }

    private suspend fun checkLocationPing(
        location: LocationItem,
        performPing: suspend (LocationConfig) -> Long?,
        canPing: (LocationConfig) -> Boolean
    ): Long? {
        val config = location.config?.takeIf(canPing) ?: return null

        return withTimeoutOrNull(LOCATION_PING_TIMEOUT_MS) {
            repeat(LOCATION_PING_ATTEMPTS) { attempt ->
                val result = try {
                    performPing(config)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }

                if (result != null) {
                    return@withTimeoutOrNull result
                }

                if (attempt < LOCATION_PING_ATTEMPTS - 1) {
                    delay(LOCATION_PING_RETRY_DELAY_MS)
                }
            }

            null
        }
    }

    fun startEditing(id: String?) {
        nameError = null
        serverError = null
        keyError = null
        isSaving = false
        providerDrafts.clear()

        if (id == null) {
            editingId = null
            editingConfig = LocationConfig()
            editingName = ""
            editingSubscriptionUrl = null
            editingSubscriptionIntervalHours = SubscriptionMetadata.DEFAULT_UPDATE_INTERVAL_HOURS.toString()
        } else {
            val location = locations.find { it.storageId == id }
            editingId = id
            editingConfig = location?.config?.normalized() ?: LocationConfig()
            editingName = editingConfig.displayName()
            editingSubscriptionUrl = location?.subscriptionUrl
            editingSubscriptionIntervalHours = (
                location?.metadata?.subscription?.updateIntervalHours
                    ?: SubscriptionMetadata.DEFAULT_UPDATE_INTERVAL_HOURS
                ).toString()
        }
        val provider = LocationConfig.normalizeProvider(editingConfig.bypassProvider)
        editingServiceProvider = if (provider == LocationConfig.PROVIDER_JITSI) {
            LocationConfig.DEFAULT_BYPASS_PROVIDER
        } else {
            provider
        }
        providerDrafts[provider] = ProviderDraft(
            room = editingConfig.id,
            key = editingConfig.key,
            serverKey = editingConfig.serverKey
        )
    }

    fun onNameChanged(value: String) {
        editingName = value
        validateName(value)
    }

    fun onServerChanged(value: String) {
        editingConfig = editingConfig.copy(id = value)
        validateServer(value)
    }

    fun onSniChanged(value: String) = Unit

    fun onPasswordChanged(value: String) {
        // The server key came with the room key in one link; a key typed over it
        // is another setup, and a pin with no field to change it would shut it out.
        val serverKey = if (value == editingConfig.key) editingConfig.serverKey else ""
        editingConfig = editingConfig.copy(key = value, serverKey = serverKey)
        validateKey(value)
    }

    fun onBypassProviderChanged(value: String) {
        val provider = LocationConfig.normalizeProvider(value)
        val currentProvider = LocationConfig.normalizeProvider(editingConfig.bypassProvider)
        if (provider == currentProvider) return

        providerDrafts[currentProvider] = ProviderDraft(
            room = editingConfig.id,
            key = editingConfig.key,
            serverKey = editingConfig.serverKey
        )

        if (provider != LocationConfig.PROVIDER_JITSI) {
            editingServiceProvider = provider
        }

        val restored = providerDrafts[provider] ?: ProviderDraft()

        editingConfig = editingConfig.copy(
            bypassProvider = provider,
            transport = LocationConfig.normalizeTransport(editingConfig.transport, provider),
            id = restored.room,
            key = restored.key,
            serverKey = restored.serverKey
        )
        serverError = null
        keyError = null
    }

    fun onTransportChanged(value: String) {
        editingConfig = editingConfig.copy(
            transport = LocationConfig.normalizeTransport(value, editingConfig.bypassProvider)
        )
    }

    fun onVp8FpsChanged(value: String) {
        editingConfig = editingConfig.copy(
            vp8Fps = value.filter { it.isDigit() }.toIntOrNull() ?: 0
        )
    }

    fun onVp8BatchChanged(value: String) {
        editingConfig = editingConfig.copy(
            vp8Batch = value.filter { it.isDigit() }.toIntOrNull() ?: 0
        )
    }

    fun onSubscriptionIntervalChanged(value: String) {
        editingSubscriptionIntervalHours = value.filter { it.isDigit() }.take(3)
    }

    private fun validateName(name: String) {
        nameError = when {
            name.isBlank() -> FieldError.NameEmpty
            name.length > 30 -> FieldError.NameTooLong
            else -> null
        }
    }

    private fun validateServer(server: String) {
        serverError = when {
            server.isBlank() -> FieldError.RoomEmpty
            server.length > 256 -> FieldError.RoomTooLong
            else -> null
        }
    }

    private fun validateKey(key: String) {
        keyError = when {
            key.isBlank() -> FieldError.KeyEmpty
            !key.matches(Regex("^[a-fA-F0-9]{64}$")) -> FieldError.KeyNotHex
            else -> null
        }
    }

    fun saveEditing(onComplete: () -> Unit) {
        validateName(editingName)
        validateServer(editingConfig.id)
        validateKey(editingConfig.key)

        if (!isFormValid || isSaving) return

        viewModelScope.launch {
            isSaving = true

            val id = editingId ?: "custom_${(100..999).random()}"
            val finalConfig = editingConfig.copy(name = editingName).normalized()

            locationsRepository.saveLocation(id, finalConfig)
            editingSubscriptionUrl?.let { url ->
                val interval = editingSubscriptionIntervalHours.toIntOrNull()
                    ?: SubscriptionMetadata.DEFAULT_UPDATE_INTERVAL_HOURS
                locationsRepository.setSubscriptionUpdateInterval(url, interval)
            }
            locationsRepository.setActiveLocationId(id)

            loadLocations()

            delay(600)

            onComplete()

            isSaving = false
        }
    }

    fun deleteLocation(id: String, onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            locationsRepository.deleteLocation(id)
            loadLocations(onComplete)
        }
    }

    private companion object {
        const val LOCATION_PING_ATTEMPTS = 1
        const val LOCATION_PING_TIMEOUT_MS = 12_000L
        const val LOCATION_PING_RETRY_DELAY_MS = 0L
        const val LOCATION_PING_PARALLELISM = 4
        const val LOCATION_PING_MINIMUM_DEADLINE_MS = 30_000L
        const val LOCATION_PING_DEADLINE_GRACE_MS = 2_000L
    }

    private data class ProviderDraft(
        val room: String = "",
        val key: String = "",
        val serverKey: String = ""
    )

    /**
     * Refreshes occupancy for every olcRTC location that carries a key.
     *
     * Best-effort and non-blocking: failures leave the previous answer in place rather
     * than clearing it, because a momentary network blip should not make every node
     * look unknown while the user is reading the list. A pass that is asking the same
     * keys the same way is left to finish: cancelled, its answers would be lost and
     * every key asked again. Any other one in flight is cancelled, so a fast reload
     * cannot leave two writers racing over one map.
     */
    fun refreshOlcrtcSlots() {
        val lists = locations.mapNotNull { item -> item.config?.let { item.subscriptionUrl to it.key } }.toSet()
        val way = ownRequestWay()
        if (olcrtcSlotsJob?.isActive == true && lists == askedOf && way == askedBy) return
        olcrtcSlotsJob?.cancel()
        if (lists != askedOf) {
            askedOf = lists
            unknownKeys.clear()
        }
        askedBy = way
        olcrtcSlotsJob = viewModelScope.launch {
            val targets = OlcrtcProbePlan.targets(locations)
            // Everyone with a list is asked for occupancy; only these may have a
            // 404 read as revocation. See OlcrtcProbePlan.revocable.
            val revocable = OlcrtcProbePlan.revocable(locations, OlcrtcStatusClient.DEFAULT_BASE_URL)
            if (targets.isEmpty()) return@launch

            // While a session is up the question goes through it, or is not asked:
            // beside the tunnel it would name the rooms to whoever watches the line.
            if (way == OwnRequestWay.Closed) return@launch
            val through = (way as? OwnRequestWay.Through)?.let { createProxyHttpClient(it.proxy, ownLogin = true) }
            val ask = through?.let { OlcrtcStatusClient(it) } ?: olcrtcStatus

            val fetched = mutableMapOf<String, OlcrtcSlots>()
            val gone = mutableSetOf<String>()
            val alive = mutableSetOf<String>()
            try {
                for ((storageId, key) in targets) {
                    // A session that came up or ended meanwhile has a pass of its own.
                    if (ownRequestWay() != way) return@launch
                    val status = if (key in unknownKeys) OlcrtcNodeStatus.KeyGone else ask.statusFor(key)
                    if (status == OlcrtcNodeStatus.KeyGone) unknownKeys += key
                    when (status) {
                        is OlcrtcNodeStatus.Occupancy -> {
                            fetched[storageId] = status.slots
                            alive += storageId
                        }
                        OlcrtcNodeStatus.KeyGone -> if (storageId in revocable) gone += storageId
                        // No answer changes nothing either way.
                        OlcrtcNodeStatus.Unavailable -> Unit
                    }
                }
            } finally {
                through?.close()
            }
            olcrtcRevoked = OlcrtcProbePlan.nextRevoked(
                previous = olcrtcRevoked,
                // Only the rooms whose 404 carries meaning. A room outside this
                // set is not being judged, so a mark left on it by an earlier
                // pass is dropped rather than renewed.
                probed = targets.map { it.first }.toSet() intersect revocable,
                alive = alive,
                gone = gone
            )
            // Merge rather than replace: a node that failed this pass keeps the number
            // it had, which is older but truer than nothing.
            olcrtcSlots = olcrtcSlots + fetched
            // Only nodes that answered this pass get a sample. Repeating the last
            // reading for one that did not would draw a flat line through an
            // outage, which is the one shape that means "nothing is changing".
            olcrtcHistory = olcrtcHistory + fetched.mapValues { (storageId, slots) ->
                appendOccupancy(olcrtcHistory[storageId], slots)
            }
        }
    }
}

/** Why a field of the location form is refused. The screen says it in the user's language. */
enum class FieldError { NameEmpty, NameTooLong, RoomEmpty, RoomTooLong, KeyEmpty, KeyNotHex }
