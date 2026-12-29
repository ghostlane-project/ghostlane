package org.olcbox.app.data.datasource

import kotlin.coroutines.cancellation.CancellationException
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.request
import io.ktor.http.HeadersBuilder
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.CurrentAppInfo
import org.olcbox.app.crypt.CryptCodec
import org.olcbox.app.crypt.HiddenLinks
import org.olcbox.app.data.device.DeviceDescription
import org.olcbox.app.data.device.asciiHeader
import org.olcbox.app.data.device.deviceDescription
import org.olcbox.app.data.device.platformRoutingRegion
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.identity.PersistentDeviceIdentityProvider
import org.olcbox.app.data.model.DeviceRefusal
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.vpn.rooms.OlcrtcServerKey
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.model.startingRoutingMode
import org.olcbox.app.data.model.RatingRecord
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.RefusedList
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.repository.ImportReport
import org.olcbox.app.data.repository.LocationsRepository
import org.olcbox.app.net.HttpPartnerLinkResolver
import org.olcbox.app.net.ImportLink
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.ServerConfigs
import org.olcbox.app.net.PartnerLinkResolver
import org.olcbox.app.net.PartnerLinkResult
import org.olcbox.app.net.isPartnerLink
import org.olcbox.app.util.formatByteSize
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.OutboundSpec
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.data.repository.SubscriptionRefreshError
import org.olcbox.app.data.repository.SubscriptionRefreshFailure
import org.olcbox.app.data.repository.SubscriptionRefreshReport

/** Reports why a subscription fetch failed, without changing the fetch control flow. */
internal typealias SubscriptionFailureSink = (SubscriptionRefreshError, Int?) -> Unit

/** The most a list's answer may hold, counted while it is read; more fails the fetch. */
internal const val MAX_LIST_BODY_BYTES = 8 * 1024 * 1024
/** The longest a host that is not ready is waited for while one list is asked for. */
private const val MAX_RETRY_AFTER_SECONDS = 30
/** The year 9999, in seconds: a later time is no time. */
private const val MAX_UNIX_SECONDS = 253_402_300_799L

interface LocationsDataSource {
    suspend fun loadLocationBundle(): LocationBundleV4?

    /**
     * Whether a bundle is stored at all, one that cannot be read included:
     * none at all is what a new install has. The stores answer by their file.
     */
    suspend fun hasStoredBundle(): Boolean = loadLocationBundle() != null
    suspend fun saveLocationBundle(bundle: LocationBundleV4)
    suspend fun loadLegacyLocations(): List<Pair<String, String>>
    suspend fun loadLegacyActiveLocationId(): String?
    /**
     * The stored device id: null when none is stored. An id that is stored and
     * cannot be read is an exception, never null: null makes a new id, and a
     * new id is a new device on every list that counts them.
     */
    suspend fun loadDeviceIdentity(): String? = null

    /** Stores the device id; an exception when it could not be stored. */
    suspend fun saveDeviceIdentity(value: String) = Unit
}

/**
 * [ownLogin]: the client gives the proxy its login itself, on the JVMs. Without
 * it the login comes from the one place a JVM has for the whole process, which
 * [withProxyAuthentication] holds, so two proxies cannot be asked at once.
 */
internal expect fun createProxyHttpClient(
    subscriptionProxy: SubscriptionFetchProxy? = null,
    connectTimeoutMs: Long = 3_000,
    requestTimeoutMs: Long = 8_000,
    socketTimeoutMs: Long = 8_000,
    followRedirects: Boolean = true,
    ownLogin: Boolean = false
): HttpClient

internal expect suspend fun <T> withProxyAuthentication(
    subscriptionProxy: SubscriptionFetchProxy?,
    block: suspend () -> T
): T

class LocationsRepositoryImpl(
    private val dataSource: LocationsDataSource,
    private val httpClient: HttpClient = createProxyHttpClient(),
    private val deviceIdentityProvider: DeviceIdentityProvider = PersistentDeviceIdentityProvider(dataSource),
    private val describeDevice: () -> DeviceDescription = ::deviceDescription,
    private val nowEpochMs: () -> Long = { kotlin.time.Clock.System.now().toEpochMilliseconds() },
    private val cryptCodec: CryptCodec? = CryptCodec.default(),
    private val hiddenLinks: HiddenLinks? = HiddenLinks.default(),
    private val partnerLinkResolver: PartnerLinkResolver? = HttpPartnerLinkResolver(httpClient),
    /** The region a new install takes its starting mode from; see [platformRoutingRegion]. */
    private val routingRegion: () -> String? = ::platformRoutingRegion
) : LocationsRepository {
    private data class ImportSource(
        val content: String,
        val subscriptionUrl: String? = null,
        /** The encrypted link the user pasted, when the import began with one. */
        val originLink: String? = null,
        val updateIntervalHours: Int? = null,
        val profile: SubscriptionProfile? = null,
        val requestMode: SubscriptionRequestMode = SubscriptionRequestMode.Identity
    )

    private data class DownloadedSubscription(
        val content: String,
        val updateIntervalHours: Int?,
        val profile: SubscriptionProfile?,
        /** Whether the answer came over https: only such a one has a say in routing. */
        val secure: Boolean = false
    )

    /**
     * What a subscription says about itself in its response headers.
     *
     * Every provider that matters serves these, and until now only the update
     * interval was read — so the list showed the subscription's *hostname*,
     * which is both the least useful thing to call it and the one thing worth
     * not printing on a shared screen.
     */
    private data class SubscriptionProfile(
        val title: String? = null,
        val usedBytes: Long? = null,
        val totalBytes: Long? = null,
        val expiresAtEpochMs: Long? = null,
        val supportUrl: String? = null,
        val webPageUrl: String? = null,
        /** `announce`: null when absent (the last one stays), "" when the provider sent `0`. */
        val announce: String? = null,
        /** `fallback-url`: null when absent (the last one stays), "" when the provider sent `0`. */
        val fallbackUrl: String? = null,
        /** Where the list lives from now on (`new-url`, or `new-domain` applied to this URL). */
        val movedTo: String? = null,
        /** Set when the host refused this device: the answer is final, and carries no list. */
        val deviceRefusal: DeviceRefusal? = null,
        /** `sub-closed-until`: when a paused list is to be back. */
        val closedUntilEpochMs: Long? = null,
        /** What the seller's own headers say (Happ's `sub-info-*`, `sub-expire*`, `hide-settings`); empty from a plain-http answer. */
        val sellerControls: SellerControls = SellerControls()
    ) {
        fun isEmpty(): Boolean = title.isNullOrBlank() &&
            usedBytes == null && totalBytes == null && expiresAtEpochMs == null &&
            supportUrl.isNullOrBlank() && webPageUrl.isNullOrBlank() &&
            announce == null && fallbackUrl == null && movedTo == null &&
            deviceRefusal == null && sellerControls.isEmpty()
    }

    private data class ParsedImport(
        val bundle: LocationBundleV4,
        val mode: ImportMode
    )

    /** What asking for a list came to, when it came to anything. */
    private sealed interface Resolution {
        /** The list, read. */
        data class Parsed(val source: ImportSource, val parsed: ParsedImport) : Resolution

        /**
         * The host answered this device, and said no: [source] holds what the
         * answer said about the list and none of its body. [originLink] is the
         * encrypted link the import began with, when it did.
         */
        data class Refused(val source: ImportSource, val originLink: String?) : Resolution
    }

    /**
     * A list a refresh asks, with what its download needs from the bundle the
     * refresh was planned on: nothing else of that bundle is kept past the
     * download.
     */
    private data class RefreshTarget(
        val url: String,
        val previousInterval: Int?,
        /** The provider's spare address, asked when the list's own gives nothing. */
        val fallbackUrl: String?
    )

    /**
     * What asking a list's host came to. [resolved] is none when neither the
     * list's address nor its spare gave anything to import, and [lastFailure]
     * is then the reason, when one was reported.
     */
    private data class RefreshAnswer(
        val url: String,
        val resolved: Resolution?,
        val lastFailure: SubscriptionRefreshFailure?,
        val answeredAtEpochMs: Long
    )

    private data class ParsedOlcRtcUri(
        val location: LocationConfig,
        val mimo: String? = null,
        /** What the link asked for, when the room will run over something else. */
        val requestedTransport: String? = null
    )

    private enum class ImportMode {
        Additive,
        Restore
    }

    private enum class SubscriptionRequestMode {
        Identity,
        Compatibility
    }

    /**
     * Every read and every write of the stored bundle, one at a time. Held for
     * the read or the write alone: nothing that asks a host runs under it. An
     * import resolves its link first, and a refresh downloads between its plan
     * and its merge.
     */
    private val mutationMutex = Mutex()

    /**
     * One refresh at a time, from its plan to its merge. Always taken before
     * [mutationMutex] and never while that one is held, so the two cannot
     * wait for each other.
     */
    private val refreshMutex = Mutex()
    private val _changes = MutableStateFlow(0L)
    override val changes: StateFlow<Long> = _changes.asStateFlow()

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
        explicitNulls = false
        prettyPrint = true
    }

    override suspend fun getBundle(): LocationBundleV4 {
        return mutationMutex.withLock {
            getBundleUnlocked()
        }
    }

    private suspend fun getBundleUnlocked(): LocationBundleV4 {
        val stored = dataSource.loadLocationBundle()?.normalized()
        if (stored != null && stored.locations.isNotEmpty()) return stored

        // No locations yet: look for the pre-bundle storage once and adopt what
        // it has. But adopt only the locations. The stored bundle, even with
        // none, is the device's record of everything else — its settings, the
        // routing choice, the accepted disclosure — and replacing it wholesale
        // reset all of that on every fresh install until the first server list
        // arrived, and again whenever the last one was deleted.
        val legacy = migrateLegacyBundle()
        if (legacy.locations.isNotEmpty()) {
            val adopted = stored?.copy(
                activeLocationId = legacy.activeLocationId,
                locations = legacy.locations
            ) ?: legacy
            dataSource.saveLocationBundle(adopted)
            return adopted
        }
        if (stored != null) return stored
        // Only a new install takes its starting mode from the region. A bundle
        // that is there and cannot be read is not one, and neither is storage
        // from before the bundle. Not saved here: the first save keeps it.
        if (dataSource.hasStoredBundle() || dataSource.loadLegacyLocations().isNotEmpty()) return legacy
        return legacy.copy(routing = RoutingSettings(mode = startingRoutingMode(routingRegion())))
    }

    override suspend fun saveBundle(bundle: LocationBundleV4) {
        mutationMutex.withLock {
            saveBundleUnlocked(bundle)
        }
    }

    private suspend fun saveBundleUnlocked(bundle: LocationBundleV4) {
        dataSource.saveLocationBundle(bundle.normalized())
        _changes.value = _changes.value + 1
    }

    override suspend fun exportBundle(): String {
        return json.encodeToString(LocationBundleV4.serializer(), getBundle())
    }

    override suspend fun importText(text: String, subscriptionProxy: SubscriptionFetchProxy?): Boolean =
        importReport(text, subscriptionProxy).imported

    override suspend fun importReport(text: String, subscriptionProxy: SubscriptionFetchProxy?): ImportReport {
        // The last word wins, as in a refresh: the list may be asked twice.
        var failure: SubscriptionRefreshFailure? = null
        val resolved = resolveParsedImport(
            text = text,
            subscriptionProxy = subscriptionProxy,
            onFailure = { error, status ->
                failure = SubscriptionRefreshFailure(text.trim(), error, status)
            }
        ) ?: return ImportReport(imported = false, failure = failure)

        return mutationMutex.withLock {
            val current = getBundleUnlocked()
            when (resolved) {
                is Resolution.Parsed -> {
                    val merged = mergeImportedBundle(
                        current = current,
                        imported = resolved.parsed.bundle.normalized(),
                        replaceMatchingStorageIds = resolved.parsed.mode == ImportMode.Restore
                    )
                    // A list refused before and served now leaves the refused
                    // ones as it is saved (LocationBundleV4.normalized).
                    saveBundleUnlocked(merged)
                    ImportReport(imported = true)
                }

                is Resolution.Refused -> {
                    // The list is kept with what its host said about it and
                    // none of its servers: the ones a paste of a link already
                    // here brought before go too, as a refresh takes them.
                    val listUrl = resolved.source.subscriptionUrl ?: text.trim()
                    val previousEntries = current.locations.filter { it.subscriptionUrl?.trim() == listUrl }
                    val previousRefusal = current.refusedLists.firstOrNull { it.subscriptionUrl == listUrl }
                    val refused = refusedListOf(
                        source = resolved.source,
                        listUrl = listUrl,
                        originLink = resolved.originLink
                            ?: previousEntries.firstNotNullOfOrNull { it.subscriptionOriginLink }
                            ?: previousRefusal?.subscriptionOriginLink,
                        previous = previousEntries.firstNotNullOfOrNull { it.metadata?.subscription }
                            ?: previousRefusal?.subscription
                    )
                    saveBundleUnlocked(current.withRefusal(refused))
                    ImportReport(imported = false, refused = refused.refusalError())
                }
            }
        }
    }

    override suspend fun refreshSubscriptions(
        subscriptionProxy: SubscriptionFetchProxy?
    ): SubscriptionRefreshReport {
        return refresh(subscriptionProxy) { bundle -> refreshTargets(bundle, onlyUrls = null) }
    }

    override suspend fun refreshSubscription(
        subscriptionUrl: String,
        subscriptionProxy: SubscriptionFetchProxy?
    ): SubscriptionRefreshReport {
        val normalizedUrl = subscriptionUrl.trim()
        if (normalizedUrl.isBlank()) return SubscriptionRefreshReport.EMPTY
        return refresh(subscriptionProxy) { bundle -> refreshTargets(bundle, onlyUrls = setOf(normalizedUrl)) }
    }

    /**
     * One refresh, in three steps. With the store's lock held it reads what is
     * stored, and [plan] says which lists to ask. The lock is let go, and each
     * list's host is asked in turn. With the answers in, the lock is taken
     * again and they are merged into the bundle as it is stored by then
     * ([mergeRefreshAnswersUnlocked]).
     *
     * The whole refresh used to run under the store's lock, its downloads
     * included: 16 to 32 seconds a list when the list's host did not answer.
     * The board's read, the Connect press on iOS and every write waited behind
     * it, and a cold start showed the board's empty card for as long.
     *
     * [refreshMutex] keeps refreshes one after another, so two started
     * together do not ask every host twice: the second plans once the first
     * has merged, and asks only what is still to be asked.
     */
    private suspend fun refresh(
        subscriptionProxy: SubscriptionFetchProxy?,
        plan: (LocationBundleV4) -> List<RefreshTarget>
    ): SubscriptionRefreshReport = refreshMutex.withLock {
        val targets = mutationMutex.withLock { plan(getBundleUnlocked()) }
        if (targets.isEmpty()) {
            SubscriptionRefreshReport.EMPTY
        } else {
            val answers = targets.map { target -> askListHost(target, subscriptionProxy) }
            mutationMutex.withLock { mergeRefreshAnswersUnlocked(answers) }
        }
    }

    /**
     * The lists of [bundle] by their address, those with servers and those
     * their host refused: every one of them, or those of [onlyUrls].
     */
    private fun listsByUrl(
        bundle: LocationBundleV4,
        onlyUrls: Set<String>?
    ): Pair<Map<String, List<LocationEntry>>, Map<String, RefusedList>> {
        val groupedByUrl = bundle.locations
            .mapNotNull { entry -> entry.subscriptionUrl?.trim()?.takeIf { it.isNotBlank() }?.let { it to entry } }
            .groupBy({ it.first }, { it.second })
            .filterKeys { url -> onlyUrls == null || url in onlyUrls }
        // A list its host refused has no servers to be found by, and is asked
        // again all the same: the provider may have made room since.
        val refusedByUrl = bundle.refusedLists
            .associateBy { it.subscriptionUrl.trim() }
            .filterKeys { url -> url.isNotBlank() && url !in groupedByUrl && (onlyUrls == null || url in onlyUrls) }
        return groupedByUrl to refusedByUrl
    }

    /**
     * The lists a refresh asks, in the order it asks them: every list of
     * [bundle], or those of [onlyUrls], each with what its download needs from
     * the bundle.
     */
    private fun refreshTargets(bundle: LocationBundleV4, onlyUrls: Set<String>?): List<RefreshTarget> {
        val (groupedByUrl, refusedByUrl) = listsByUrl(bundle, onlyUrls)
        return (groupedByUrl.keys + refusedByUrl.keys).map { url ->
            val previousEntries = groupedByUrl[url].orEmpty()
            val previousRefusal = refusedByUrl[url]
            RefreshTarget(
                url = url,
                previousInterval = previousEntries.subscriptionUpdateIntervalHours()
                    ?: previousRefusal?.subscription?.updateIntervalHours,
                // The provider's own spare, arranged in an earlier answer, when the
                // list's address does not answer now: a blocked domain is the usual
                // reason. The list stays filed under its own address; only `new-url`
                // or `new-domain` moves it.
                fallbackUrl = (
                    previousEntries.firstNotNullOfOrNull { it.metadata?.subscription?.fallbackUrl }
                        ?: previousRefusal?.subscription?.fallbackUrl
                    )
                    ?.takeIf { it != url }
            )
        }
    }

    /**
     * Asks [target]'s host for its list: at the list's address and, when that
     * gives nothing, at the provider's spare. The store's lock is not held
     * here, however long the host takes.
     */
    private suspend fun askListHost(
        target: RefreshTarget,
        subscriptionProxy: SubscriptionFetchProxy?
    ): RefreshAnswer {
        // Keep the last reported reason: it belongs to the attempt that
        // ultimately failed (see askAsThisDevice, and the browser after it).
        var lastFailure: SubscriptionRefreshFailure? = null
        val recordFailure: SubscriptionFailureSink = { error, status ->
            lastFailure = SubscriptionRefreshFailure(target.url, error, status)
        }
        val resolved = resolveParsedImport(
            text = target.url,
            fallbackSubscriptionInterval = target.previousInterval,
            subscriptionProxy = subscriptionProxy,
            onFailure = recordFailure
        ) ?: target.fallbackUrl?.let { spare ->
            resolveParsedImport(
                text = spare,
                fallbackSubscriptionInterval = target.previousInterval,
                subscriptionProxy = subscriptionProxy,
                onFailure = recordFailure
            )
        }
        return RefreshAnswer(
            url = target.url,
            resolved = resolved,
            lastFailure = lastFailure,
            answeredAtEpochMs = nowEpochMs()
        )
    }

    /**
     * Puts [answers] into the store, with its lock held. The bundle is read
     * again here, and is the one the answers are merged into: whatever was
     * done to the store while the hosts were being asked stands. The servers a
     * list held, its refusal, the link it arrived as and the selection are
     * those stored now, not those the refresh was planned on.
     *
     * A list that was asked and is in the store no more, neither with servers
     * nor as a refused list, was removed meanwhile: its answer is dropped, the
     * list is not added again, and no failure is reported for it. Every list
     * that was not asked, one added meanwhile included, stays as it is.
     */
    private suspend fun mergeRefreshAnswersUnlocked(
        answers: List<RefreshAnswer>
    ): SubscriptionRefreshReport {
        val bundle = getBundleUnlocked()
        val answersByUrl = answers.associateBy { it.url }
        val (groupedByUrl, refusedByUrl) = listsByUrl(bundle, onlyUrls = answersByUrl.keys)
        if (groupedByUrl.isEmpty() && refusedByUrl.isEmpty()) return SubscriptionRefreshReport.EMPTY

        val targetUrls = groupedByUrl.keys + refusedByUrl.keys
        val refreshedLocations = bundle.locations
            .filter { entry ->
                val url = entry.subscriptionUrl?.trim()?.takeIf { it.isNotBlank() }
                url == null || url !in targetUrls
            }
            .toMutableList()
        // The refused lists not asked now stay as they are; each one asked is
        // decided below by its answer.
        val refusedLists = bundle.refusedLists
            .filter { it.subscriptionUrl.trim() !in targetUrls }
            .toMutableList()
        val usedStorageIds = refreshedLocations.mapTo(mutableSetOf()) { it.storageId }
        val activeBefore = bundle.activeLocationId
        var activeAfter = activeBefore
        var successfulRefreshes = 0
        var refusals = 0
        var refusedSelection = false
        val failures = mutableListOf<SubscriptionRefreshFailure>()

        fun preservePreviousEntries(entries: List<LocationEntry>) {
            entries.forEach { entry ->
                if (usedStorageIds.add(entry.storageId)) {
                    refreshedLocations += entry
                }
            }
        }

        targetUrls.forEach { url ->
            val answer = answersByUrl.getValue(url)
            val previousEntries = groupedByUrl[url].orEmpty()
            val previousRefusal = refusedByUrl[url]
            val previousInterval = previousEntries.subscriptionUpdateIntervalHours()
                ?: previousRefusal?.subscription?.updateIntervalHours
            // A refresh re-imports from the stored plaintext URL and never sees the
            // encrypted link the subscription arrived as. Without this, the first
            // auto-refresh quietly declassifies it.
            val previousOriginLink = previousEntries.firstNotNullOfOrNull { it.subscriptionOriginLink }
                ?: previousRefusal?.subscriptionOriginLink

            /** A list whose answer changed nothing stays as it was: its servers, or its refusal. */
            fun keepAsItWas() {
                preservePreviousEntries(previousEntries)
                previousRefusal?.let { refusedLists += it }
            }

            val resolved = answer.resolved ?: run {
                keepAsItWas()
                // Downloaded fine but nothing importable ⇒ Empty.
                failures += answer.lastFailure
                    ?: SubscriptionRefreshFailure(url, SubscriptionRefreshError.Empty)
                return@forEach
            }
            val served = when (resolved) {
                is Resolution.Parsed -> resolved
                is Resolution.Refused -> {
                    // The host said no to this device. The list keeps none of
                    // its servers, and is kept itself, with what the host said.
                    // Nothing else moves: not a running tunnel, and not the
                    // server chosen in another list.
                    val refused = refusedListOf(
                        source = resolved.source,
                        listUrl = resolved.source.profile?.movedTo ?: url,
                        originLink = previousOriginLink,
                        previous = previousEntries.firstNotNullOfOrNull { it.metadata?.subscription }
                            ?: previousRefusal?.subscription,
                        answeredAtEpochMs = answer.answeredAtEpochMs
                    )
                    refusedLists += refused
                    refusals += 1
                    // The server chosen was one of the list's, and the list has
                    // none now. Nothing is selected in its place until the
                    // person chooses: the first remaining server, where a
                    // removed list sends the selection, would be another
                    // provider's, and a platform's next start of a running
                    // tunnel would carry the session onto it unasked. The
                    // report says so, and no screen restarts the tunnel for it.
                    if (activeBefore != null && previousEntries.any { it.storageId == activeBefore }) {
                        activeAfter = null
                        refusedSelection = true
                    }
                    failures += SubscriptionRefreshFailure(url, refused.refusalError())
                    return@forEach
                }
            }
            val source = served.source
            // Filed from now on where the provider says the list lives.
            val listUrl = source.profile?.movedTo ?: url
            // A refresh parses fresh entries, which remember nothing: a note the
            // provider put up and has not taken down, and its spare address,
            // carry over from the entries they replace. A refusal's sentence does
            // not: it said why the list was empty, and the list is served now.
            val carriedProfile = (source.profile ?: SubscriptionProfile()).let { profile ->
                profile.copy(
                    announce = profile.announce
                        ?: previousEntries.firstNotNullOfOrNull { it.metadata?.subscription?.announce },
                    fallbackUrl = profile.fallbackUrl
                        ?: previousEntries.firstNotNullOfOrNull { it.metadata?.subscription?.fallbackUrl }
                        ?: previousRefusal?.subscription?.fallbackUrl,
                    // The seller's controls an answer does not say stay as they were.
                    sellerControls = profile.sellerControls.over(
                        previousEntries.firstNotNullOfOrNull { it.metadata?.subscription }
                            ?: previousRefusal?.subscription
                    )
                )
            }.takeUnless { it.isEmpty() }
            val updateInterval = source.updateIntervalHours
                ?: previousInterval
                ?: SubscriptionMetadata.DEFAULT_UPDATE_INTERVAL_HOURS
            val refreshTimestamp = answer.answeredAtEpochMs
            val refreshed = served.parsed.bundle.locations
            if (refreshed.isEmpty()) {
                keepAsItWas()
                failures += SubscriptionRefreshFailure(url, SubscriptionRefreshError.Empty)
                return@forEach
            }

            val reusedBySignature = previousEntries
                .groupBy { subscriptionSignature(it.location) }
                .mapValues { (_, entries) -> entries.toMutableList() }

            // Which previous entry each refreshed line inherits, decided for all of them
            // first, and every inherited id taken before any new line is named. A new
            // line's id comes from its name, and lines can share a name (a partner's
            // list names one origin's carriers alike): named while an inherited id was
            // still free, the new line got that very id, normalized() kept one entry per
            // id, and the new carrier vanished beside the old one.
            val reusedEntries = refreshed.map { entry ->
                val reusedPool = reusedBySignature[subscriptionSignature(entry.location)]
                if (reusedPool.isNullOrEmpty()) null else reusedPool.removeAt(0)
            }
            reusedEntries.forEach { reused -> reused?.let { usedStorageIds.add(it.storageId) } }

            val reassigned = refreshed.mapIndexed { index, entry ->
                val reusedEntry = reusedEntries[index]
                val storageId = reusedEntry?.storageId ?: uniqueStorageId(
                    base = "imported_${entry.location.storageSlug().ifBlank { "location_${index + 1}" }}",
                    used = usedStorageIds
                )
                entry.copy(
                    storageId = storageId,
                    subscriptionUrl = listUrl,
                    subscriptionOriginLink = entry.subscriptionOriginLink ?: previousOriginLink,
                    metadata = entry.metadata.withSubscriptionRefreshState(
                        updateIntervalHours = updateInterval,
                        lastRefreshAtEpochMs = refreshTimestamp,
                        profile = carriedProfile
                    )
                ).normalized()
            }

            // Move the selection only when the server it points at is gone.
            //
            // This asked the opposite. Reuse hands an entry back its own storageId,
            // so `activeAfter == activeBefore` is true exactly when the selection
            // came through the refresh intact — and the branch then threw it away
            // and took the first entry instead. Every refresh of the list holding
            // your server moved you to that list's first one, and because the
            // screen restarts a running tunnel when the active config changes, a
            // refresh re-dialled you onto a server you had not chosen.
            //
            // Refresh updates a list. It is not a command to change servers.
            //
            // A reused line keeps its entry's id, so a selection whose server
            // came through is kept as it stands; nothing here assigns it. A step
            // that "carried" it to the id of the line reusing its entry did
            // nothing but compare: with no selection, `null` matched every new
            // line, and the last of them was chosen unasked.
            if (activeBefore != null &&
                previousEntries.any { it.storageId == activeBefore } &&
                reassigned.none { it.storageId == activeAfter }
            ) {
                activeAfter = reassigned.firstOrNull()?.storageId
            }
            refreshedLocations += reassigned
            successfulRefreshes += 1
        }

        // A refusal updates nothing, and changes the list all the same: its
        // servers are gone, and it says why.
        if (successfulRefreshes == 0 && refusals == 0) {
            return SubscriptionRefreshReport(updatedCount = 0, failures = failures)
        }

        // As it is stored: the selection is settled only there, the first
        // server standing in where none was chosen and none was withdrawn.
        val merged = bundle.copy(
            activeLocationId = activeAfter,
            locations = refreshedLocations,
            refusedLists = refusedLists,
            selectionWithdrawn = bundle.selectionWithdrawn || refusedSelection
        ).normalized()
        saveBundleUnlocked(merged)
        return SubscriptionRefreshReport(
            updatedCount = successfulRefreshes,
            failures = failures,
            refusedSelection = refusedSelection,
            // What this refresh did to the selection, asked of the bundle it
            // read and the one it stored, with the lock held from the one to
            // the other. A screen cannot tell: a server picked during the
            // download is in the bundle read here, and is not this refresh's
            // change.
            selectionChanged = merged.selectedConfig() != bundle.selectedConfig()
        )
    }

    /** The config of the server selected in this bundle, which a tunnel started now is built from; none when nothing is selected. */
    private fun LocationBundleV4.selectedConfig(): LocationConfig? =
        locations.firstOrNull { it.storageId == activeLocationId }?.location

    override suspend fun refreshDueSubscriptions(
        subscriptionProxy: SubscriptionFetchProxy?
    ): SubscriptionRefreshReport {
        return refresh(subscriptionProxy) { bundle ->
            val settings = bundle.settings.normalized()
            if (!settings.autoUpdate) return@refresh emptyList()
            val now = nowEpochMs()
            // A list its host refused is due like any other, by what the host
            // said in its refusal and when that was: the provider may have made
            // room since.
            val lists = bundle.locations.mapNotNull { entry ->
                entry.subscriptionUrl?.trim()?.takeIf { it.isNotBlank() }?.let { it to entry.metadata?.subscription }
            } + bundle.refusedLists.mapNotNull { refused ->
                refused.subscriptionUrl.trim().takeIf { it.isNotBlank() }?.let { it to refused.subscription }
            }
            val dueUrls = lists
                .mapNotNull { (url, metadata) ->
                    val interval = minOf(
                        metadata?.updateIntervalHours ?: SubscriptionMetadata.DEFAULT_UPDATE_INTERVAL_HOURS,
                        settings.updateIntervalHours
                    )
                    val lastRefreshAt = metadata?.lastRefreshAtEpochMs ?: 0L
                    val intervalMs = interval.toLong() * 60L * 60L * 1_000L
                    url.takeIf { lastRefreshAt <= 0L || lastRefreshAt > now || now - lastRefreshAt >= intervalMs }
                }
                .toSet()

            refreshTargets(bundle, onlyUrls = dueUrls)
        }
    }

    override suspend fun setSubscriptionUpdateInterval(subscriptionUrl: String, hours: Int) {
        val normalizedUrl = subscriptionUrl.trim()
        if (normalizedUrl.isBlank()) return

        mutationMutex.withLock {
            val interval = hours.coerceIn(
                SubscriptionMetadata.MIN_UPDATE_INTERVAL_HOURS,
                SubscriptionMetadata.MAX_UPDATE_INTERVAL_HOURS
            )
            val bundle = getBundleUnlocked()
            val updated = bundle.locations.map { entry ->
                if (entry.subscriptionUrl?.trim() != normalizedUrl) {
                    entry
                } else {
                    entry.copy(
                        metadata = entry.metadata.withSubscriptionInterval(interval)
                    ).normalized()
                }
            }

            saveBundleUnlocked(bundle.copy(locations = updated))
        }
    }

    override suspend fun saveLocation(storageId: String, location: LocationConfig) {
        mutationMutex.withLock {
            val normalizedId = storageId.ifBlank { location.storageSlug() }
            val bundle = getBundleUnlocked()
            val current = bundle.locations.firstOrNull { it.storageId == normalizedId }
            val entry = LocationEntry.from(
                storageId = normalizedId,
                location = location,
                subscriptionUrl = current?.subscriptionUrl,
                metadata = current?.metadata
            )
            val locations = bundle.locations
                .filterNot { it.storageId == entry.storageId } + entry

            saveBundleUnlocked(
                bundle.copy(
                    activeLocationId = entry.storageId,
                    locations = locations
                )
            )
        }
    }

    override suspend fun loadLocation(storageId: String): LocationConfig? {
        return mutationMutex.withLock {
            getBundleUnlocked().locations.firstOrNull { it.storageId == storageId }?.location
        }
    }

    override suspend fun deleteSubscription(subscriptionUrl: String): Int {
        val normalizedUrl = subscriptionUrl.trim()
        if (normalizedUrl.isBlank()) return 0
        return mutationMutex.withLock {
            val bundle = getBundleUnlocked()
            val remaining = bundle.locations.filterNot { entry ->
                entry.subscriptionUrl?.trim() == normalizedUrl
            }
            val removed = bundle.locations.size - remaining.size
            // A list its host refused has no locations, and is removed all the same.
            val refusedRemaining = bundle.refusedLists.filterNot { it.subscriptionUrl.trim() == normalizedUrl }
            if (removed > 0 || refusedRemaining.size < bundle.refusedLists.size) {
                // normalized() re-points activeLocationId at a surviving entry when
                // the active one belonged to the deleted subscription.
                saveBundleUnlocked(
                    bundle.copy(
                        activeLocationId = bundle.activeLocationId
                            ?.takeIf { id -> remaining.any { it.storageId == id } },
                        locations = remaining,
                        refusedLists = refusedRemaining,
                        // With the list goes what the settings kept about it.
                        // They know it by its address, which for an encrypted
                        // list is the thing its link was hiding.
                        settings = bundle.settings.withoutSubscription(normalizedUrl)
                    )
                )
            }
            removed
        }
    }

    override suspend fun deleteLocation(storageId: String) {
        mutationMutex.withLock {
            val bundle = getBundleUnlocked()
            saveBundleUnlocked(
                bundle.copy(
                    activeLocationId = bundle.activeLocationId?.takeUnless { it == storageId },
                    locations = bundle.locations.filterNot { it.storageId == storageId }
                )
            )
        }
    }

    override suspend fun getAllLocations(): List<LocationEntry> {
        return mutationMutex.withLock {
            getBundleUnlocked().locations
        }
    }

    override suspend fun getActiveLocationId(): String? {
        return mutationMutex.withLock {
            getBundleUnlocked().activeLocationId
        }
    }

    override suspend fun peekActiveLocationId(): String? {
        val stored = dataSource.loadLocationBundle()?.normalized()?.takeIf { it.locations.isNotEmpty() }
            ?: return getActiveLocationId()
        return stored.activeLocationId
    }

    override suspend fun setActiveLocationId(storageId: String?) {
        mutationMutex.withLock {
            val bundle = getBundleUnlocked()
            val nextActive = storageId?.takeIf { id -> bundle.locations.any { it.storageId == id } }
            saveBundleUnlocked(bundle.copy(activeLocationId = nextActive))
        }
    }

    override suspend fun moveActiveLocation(fromStorageId: String, toStorageId: String, group: String): Boolean {
        return mutationMutex.withLock {
            val bundle = getBundleUnlocked()
            if (bundle.activeLocationId != fromStorageId) return@withLock false
            if (bundle.locations.none { it.storageId == toStorageId }) return@withLock false
            val settings = bundle.settings.normalized()
            saveBundleUnlocked(
                bundle.copy(
                    activeLocationId = toStorageId,
                    settings = settings.copy(
                        lastKnownGoodTransport = settings.lastKnownGoodTransport + (group to toStorageId)
                    )
                )
            )
            true
        }
    }

    override suspend fun getActiveLocation(): LocationEntry? {
        return mutationMutex.withLock {
            val bundle = getBundleUnlocked()
            bundle.locations.firstOrNull { it.storageId == bundle.activeLocationId }
        }
    }

    override suspend fun getDeviceIdentity(): String {
        return deviceIdentityProvider.hwid().orEmpty()
    }

    override suspend fun getSubscriptionSettings(): SubscriptionSettings =
        getBundle().settings.normalized()

    override suspend fun saveSubscriptionSettings(settings: SubscriptionSettings) {
        mutationMutex.withLock {
            val bundle = getBundleUnlocked()
            saveBundleUnlocked(bundle.copy(settings = settings.normalized()))
        }
    }

    override suspend fun changeSubscriptionSettings(
        change: (SubscriptionSettings) -> SubscriptionSettings
    ): SubscriptionSettings = mutationMutex.withLock {
        val bundle = getBundleUnlocked()
        val settings = change(bundle.settings.normalized()).normalized()
        // Stored, and not announced on `changes`: see the interface.
        dataSource.saveLocationBundle(bundle.copy(settings = settings).normalized())
        settings
    }

    override suspend fun getRoutingSettings(): RoutingSettings = getBundle().routing

    override suspend fun saveRoutingSettings(settings: RoutingSettings) {
        mutationMutex.withLock {
            val bundle = getBundleUnlocked()
            saveBundleUnlocked(bundle.copy(routing = settings))
        }
    }

    override suspend fun isVpnDisclosureAccepted(): Boolean =
        getBundle().vpnDisclosureAcceptedAt != null

    override suspend fun acceptVpnDisclosure(atMillis: Long) {
        mutationMutex.withLock {
            val bundle = getBundleUnlocked()
            // Never overwritten once set: the value that matters is when consent
            // was first given, and re-accepting on a later screen would quietly
            // move it forward.
            if (bundle.vpnDisclosureAcceptedAt == null) {
                saveBundleUnlocked(bundle.copy(vpnDisclosureAcceptedAt = atMillis))
            }
        }
    }

    override suspend fun isOnboardingSeen(): Boolean =
        getBundle().onboardingSeenAt != null

    override suspend fun setOnboardingSeen(atMillis: Long?) {
        mutationMutex.withLock {
            val bundle = getBundleUnlocked()
            // Overwritten freely, unlike the disclosure timestamp: this one is a
            // note to the app about what it has shown, not a record of consent.
            saveBundleUnlocked(bundle.copy(onboardingSeenAt = atMillis))
        }
    }

    override suspend fun getRatingRecord(): RatingRecord = getBundle().rating

    override suspend fun setRatingRecord(record: RatingRecord) {
        mutationMutex.withLock {
            val bundle = getBundleUnlocked()
            if (bundle.rating != record) saveBundleUnlocked(bundle.copy(rating = record))
        }
    }

    private suspend fun resolveParsedImport(
        text: String,
        fallbackSubscriptionInterval: Int? = null,
        subscriptionProxy: SubscriptionFetchProxy? = null,
        onFailure: SubscriptionFailureSink? = null
    ): Resolution? {
        // A paste is often a button's link, ours or another app's, around the
        // list's address: what it holds is taken out before anything is asked.
        val input = ImportLink.unwrap(text.normalizedImportText())
        if (input.isBlank()) return null

        // What the user actually pasted, when that was an encrypted link. Everything
        // below sees only plaintext — the resolver and the codec have done their work
        // by then — so this is the last place the origin can still be observed, and
        // the list has to be able to say "Encrypted link" instead of printing the URL
        // we decrypted out of it.
        val originLink = input.takeIf { isPartnerLink(it) || CryptCodec.isCryptLink(it) }

        // A partner's Happ link is opaque to us. Whoever minted it can say what it
        // points at and hands back a crypt1 link, which the next step already knows
        // how to open. Marker-only, so nothing else takes this detour.
        val resolvedInput = if (isPartnerLink(input) && partnerLinkResolver != null) {
            when (val result = partnerLinkResolver.resolve(input)) {
                is PartnerLinkResult.Resolved -> result.link
                PartnerLinkResult.NotFound -> {
                    onFailure?.invoke(SubscriptionRefreshError.Rejected, 404)
                    return null
                }
                PartnerLinkResult.Unavailable -> {
                    onFailure?.invoke(SubscriptionRefreshError.Unreachable, null)
                    return null
                }
            }
        } else {
            input
        }

        // crypt1: a pasted `olcrtc://crypt1/<blob>` link decrypts to either an
        // http(s) subscription URL or inline olcrtc:// lines. Marker-only, so a
        // plain link falls straight through unchanged. So does a link a provider
        // hid by itself, `ghostlane://crypt2/<blob>`.
        val effective = cryptCodec?.decryptLink(resolvedInput) ?: hiddenLinks?.open(resolvedInput) ?: resolvedInput

        // A host that failed said so to this device; what it then says to a
        // browser (often a 403, for being one) is not the reason to tell.
        var hostFailed = false
        val identity = askAsThisDevice(effective, subscriptionProxy) { error, status ->
            hostFailed = error == SubscriptionRefreshError.ServerError || error == SubscriptionRefreshError.Unreachable
            onFailure?.invoke(error, status)
        }
        // The host answered this device, and said no. That is the answer, and
        // the attempt ends on it. Asked again as a browser, without the id, a
        // provider that counts devices softly would serve the list uncounted and
        // a strict one would refuse it again; and the line the answer carries is
        // its reason written as a server, for the apps that read no header.
        if (identity?.profile?.deviceRefusal != null) return Resolution.Refused(identity, originLink)

        var source = identity ?: run {
            if (effective.isHttpUrl()) {
                resolveImportSource(
                    text = effective,
                    requestMode = SubscriptionRequestMode.Compatibility,
                    subscriptionProxy = subscriptionProxy,
                    onFailure = onFailure.takeUnless { hostFailed }
                )?.unlessRefused()
            } else {
                null
            }
        } ?: return null

        var parsed = parseImportSource(source, fallbackSubscriptionInterval, originLink)
        var fallbackFailed = false
        if (parsed == null && effective.isHttpUrl() && source.requestMode != SubscriptionRequestMode.Compatibility) {
            val fallbackSource = resolveImportSource(
                text = effective,
                requestMode = SubscriptionRequestMode.Compatibility,
                subscriptionProxy = subscriptionProxy,
                onFailure = { error, status ->
                    fallbackFailed = true
                    onFailure?.invoke(error, status)
                }
            )?.unlessRefused()
            if (fallbackSource != null) {
                source = fallbackSource
                parsed = parseImportSource(fallbackSource, fallbackSubscriptionInterval, originLink)
            }
        }

        // The host answered and there is no server in what it sent.
        if (parsed == null && effective.isHttpUrl() && !fallbackFailed) {
            onFailure?.invoke(SubscriptionRefreshError.Empty, null)
        }
        return parsed?.let { Resolution.Parsed(source, it) }
    }

    /**
     * The first request, in the app's own name. A host that says when to come
     * back (a 503 with `Retry-After`) is asked the same thing again after that
     * time, up to [MAX_RETRY_AFTER_SECONDS] in all: a list bought a second ago
     * is often not there yet.
     */
    private suspend fun askAsThisDevice(
        text: String,
        subscriptionProxy: SubscriptionFetchProxy?,
        onFailure: SubscriptionFailureSink
    ): ImportSource? {
        var waited = 0
        while (true) {
            var retryAfter: Int? = null
            val source = resolveImportSource(
                text = text,
                requestMode = SubscriptionRequestMode.Identity,
                subscriptionProxy = subscriptionProxy,
                onFailure = onFailure,
                onRetryAfter = { retryAfter = it }
            )
            val pause = retryAfter?.coerceAtLeast(1)
            if (source != null || pause == null || pause > MAX_RETRY_AFTER_SECONDS - waited) return source
            waited += pause
            delay(pause * 1_000L)
        }
    }

    /**
     * This answer, unless its host refused it. Asked of the Compatibility answer
     * alone: that request names no device, so a refusal of it says nothing about
     * this one, and the line it carries is no server either. The attempt then
     * came to nothing, and what the list held stays as it was.
     */
    private fun ImportSource.unlessRefused(): ImportSource? = takeUnless { it.profile?.deviceRefusal != null }

    /**
     * What is kept of a list its host refused: its address, the link it arrived
     * as, and what the host said about it over what was known of it before.
     * The sentence is the refusal's own, or none: a note the provider left on
     * the list earlier is not why it is empty now. Its last refresh is when the
     * answer arrived ([answeredAtEpochMs]): now for an import, which stores it
     * at once, and the end of its download for a refresh, which stores it with
     * the other lists' answers.
     */
    private fun refusedListOf(
        source: ImportSource,
        listUrl: String,
        originLink: String?,
        previous: SubscriptionMetadata?,
        answeredAtEpochMs: Long = nowEpochMs()
    ): RefusedList {
        val subscription = previous.withProfile(source.profile) ?: SubscriptionMetadata()
        return RefusedList(
            subscriptionUrl = listUrl,
            subscriptionOriginLink = originLink,
            subscription = subscription.copy(
                announce = source.profile?.announce?.takeIf { it.isNotEmpty() },
                updateIntervalHours = source.updateIntervalHours
                    ?: previous?.updateIntervalHours
                    ?: SubscriptionMetadata.DEFAULT_UPDATE_INTERVAL_HOURS,
                lastRefreshAtEpochMs = answeredAtEpochMs
            ),
            refusal = source.profile?.deviceRefusal ?: DeviceRefusal.LimitReached,
            closedUntilEpochMs = source.profile?.closedUntilEpochMs
        ).normalized()
    }

    /** The refusal a refused list stands for, in the report's terms. */
    private fun RefusedList.refusalError(): SubscriptionRefreshError.DeviceRefused =
        SubscriptionRefreshError.DeviceRefused(subscription?.announce.orEmpty(), refusal, closedUntilEpochMs)

    /**
     * This bundle with the list at [refused]'s address kept as refused: none of
     * its servers, and its record in place of any before it. When the selected
     * server was one of them, nothing is selected in its place (see
     * [LocationBundleV4.selectionWithdrawn]).
     */
    private fun LocationBundleV4.withRefusal(refused: RefusedList): LocationBundleV4 {
        val (gone, kept) = locations.partition { it.subscriptionUrl?.trim() == refused.subscriptionUrl }
        val selectionGone = activeLocationId != null && gone.any { it.storageId == activeLocationId }
        return copy(
            activeLocationId = if (selectionGone) null else activeLocationId,
            locations = kept,
            refusedLists = refusedLists.filterNot { it.subscriptionUrl.trim() == refused.subscriptionUrl } + refused,
            selectionWithdrawn = selectionWithdrawn || selectionGone
        )
    }

    private fun parseImportSource(
        source: ImportSource,
        fallbackSubscriptionInterval: Int? = null,
        originLink: String? = null
    ): ParsedImport? {
        val initialSubscriptionInterval = source.updateIntervalHours
            ?: fallbackSubscriptionInterval
            ?: source.subscriptionUrl?.let { SubscriptionMetadata.DEFAULT_UPDATE_INTERVAL_HOURS }

        val parsed = parseImport(
            source.content.normalizedImportText(),
            source.subscriptionUrl,
            initialSubscriptionInterval
        )?.let { found ->
            val listUrl = source.subscriptionUrl
            if (listUrl == null) found else found.asFetchedList(listUrl, initialSubscriptionInterval)
        } ?: return null

        // Stamped here rather than only on refresh.
        //
        // The profile was applied in the refresh path alone, so a freshly pasted
        // link showed its own hostname and nothing else until the user pressed
        // the arrows — at which point the name, the quota and the expiry all
        // appeared, which looks like the first fetch simply failed to ask.
        // The first fetch *is* a refresh, and this is the one funnel both take.
        //
        // The origin link rides along for the same reason, and for every server the
        // link brought: a list's, in whatever shape its host wrote the list, and
        // one written inside the link itself. It is what keeps their settings off
        // the screen (`listSettingsHidden`).
        val stampProfile = source.profile != null
        val stampOrigin = originLink != null
        // A host that says nothing about its list in the headers was asked just
        // the same. Without the time of that fetch the list looked never
        // refreshed, so the next due check asked its host again at once: two
        // requests for every list added from a plain file.
        val stampFetch = source.profile == null && source.subscriptionUrl != null
        if (!stampProfile && !stampOrigin && !stampFetch) return parsed
        val stampedAt = nowEpochMs()
        return parsed.copy(
            bundle = parsed.bundle.copy(
                locations = parsed.bundle.locations.map { entry ->
                    entry.copy(
                        metadata = when {
                            stampProfile -> entry.metadata.withSubscriptionProfile(source.profile, stampedAt)
                            stampFetch -> entry.metadata.withFetchedAt(stampedAt)
                            else -> entry.metadata
                        },
                        subscriptionOriginLink = if (stampOrigin) {
                            originLink
                        } else {
                            entry.subscriptionOriginLink
                        }
                    )
                }
            )
        )
    }

    /**
     * What a list fetched from its host may say about its entries: which they
     * are. The ids are the app's own, every entry belongs to the list it came
     * in, and the seller's routing and controls are read from the answer's
     * headers, or from the rules of a Clash config (https only), never from an entry. So an answer cannot name
     * another list's entry, another list's address or a plan of its own.
     */
    private fun ParsedImport.asFetchedList(listUrl: String, intervalHours: Int?): ParsedImport {
        val used = mutableSetOf<String>()
        val entries = bundle.locations.map { entry ->
            entry.copy(
                storageId = uniqueStorageId("imported_${entry.location.storageSlug()}", used),
                subscriptionUrl = listUrl,
                subscriptionOriginLink = null,
                metadata = entry.metadata?.copy(subscription = null).withSubscriptionInterval(intervalHours)
            )
        }
        return ParsedImport(
            bundle = bundle.copy(activeLocationId = entries.firstOrNull()?.storageId, locations = entries),
            mode = ImportMode.Additive
        )
    }

    private fun LocationMetadata?.withSubscriptionProfile(
        profile: SubscriptionProfile?,
        refreshedAtEpochMs: Long
    ): LocationMetadata? {
        if (profile == null) return this
        val base = this ?: LocationMetadata()
        val subscription = (base.subscription.withProfile(profile) ?: SubscriptionMetadata())
            .copy(lastRefreshAtEpochMs = refreshedAtEpochMs)
            .normalized()
        return base.copy(subscription = subscription)
    }

    /** The time a list was fetched, for an answer that carried no profile to stamp it with. */
    private fun LocationMetadata?.withFetchedAt(fetchedAtEpochMs: Long): LocationMetadata {
        val base = this ?: LocationMetadata()
        val subscription = (base.subscription ?: SubscriptionMetadata())
            .copy(lastRefreshAtEpochMs = fetchedAtEpochMs)
            .normalized()
        return base.copy(subscription = subscription)
    }

    private suspend fun resolveImportSource(
        text: String,
        requestMode: SubscriptionRequestMode,
        subscriptionProxy: SubscriptionFetchProxy?,
        onFailure: SubscriptionFailureSink? = null,
        onRetryAfter: ((Int) -> Unit)? = null
    ): ImportSource? {
        if (text.isBlank()) return null

        if (!text.isHttpUrl()) {
            return ImportSource(content = text.normalizedImportText())
        }

        val downloaded = downloadTextFromUrl(
            url = text,
            requestMode = requestMode,
            subscriptionProxy = subscriptionProxy,
            onFailure = onFailure,
            onRetryAfter = onRetryAfter
        ) ?: return null
        // A refusal carries no list, whatever its body holds: the server writes
        // one line there for the apps that read no header, a server named with
        // its sentence. Only what the answer says about the list is kept, and
        // the line is never read, so it can never be taken for a server.
        downloaded.profile?.takeIf { it.deviceRefusal != null }?.let { profile ->
            return ImportSource(
                content = "",
                subscriptionUrl = profile.movedTo ?: text.trim(),
                updateIntervalHours = downloaded.updateIntervalHours,
                profile = profile,
                requestMode = requestMode
            )
        }
        // crypt1: decrypt the body ONLY when the request URL carries ?crypt=1 (and
        // a codec is baked). Never heuristic-guess — a plaintext subscription must
        // never be mis-decrypted. On decrypt failure, fall back to the raw content.
        val rawContent = downloaded.content.normalizedImportText()
        val content = if (CryptCodec.asksEncryptedBody(text) && cryptCodec != null) {
            cryptCodec.decryptBody(rawContent) ?: rawContent
        } else {
            rawContent
        }
        return content
            .takeIf { it.isNotBlank() }
            ?.let {
                ImportSource(
                    content = it,
                    // A list that says it has moved is stored at its new address
                    // from its very first fetch (see subscriptionProfile).
                    subscriptionUrl = downloaded.profile?.movedTo ?: text.trim(),
                    updateIntervalHours = downloaded.updateIntervalHours,
                    profile = if (downloaded.secure) downloaded.profile.withRoutingOf(it) else downloaded.profile,
                    requestMode = requestMode
                )
            }
    }

    /** This profile with the rules of a list that is a Clash config, where the answer's headers say nothing of routing. */
    private fun SubscriptionProfile?.withRoutingOf(list: String): SubscriptionProfile? {
        val controls = this?.sellerControls ?: SellerControls()
        if (controls.routing != SellerRouting.Silent) return this
        val said = clashRouting(list)
        if (said == SellerRouting.Silent) return this
        return (this ?: SubscriptionProfile()).copy(sellerControls = controls.copy(routing = said))
    }

    private suspend fun downloadTextFromUrl(
        url: String,
        requestMode: SubscriptionRequestMode,
        subscriptionProxy: SubscriptionFetchProxy?,
        onFailure: SubscriptionFailureSink? = null,
        onRetryAfter: ((Int) -> Unit)? = null
    ): DownloadedSubscription? {
        val hwid = if (requestMode == SubscriptionRequestMode.Identity) {
            deviceIdentityProvider.hwid()
        } else {
            null
        }
        // Beside the id, the device it is, as Happ names its own: a provider
        // that holds a list to a number of devices shows these on each one.
        val device = if (requestMode == SubscriptionRequestMode.Identity) describeDevice() else null
        val client = if (subscriptionProxy == null) {
            httpClient
        } else {
            createProxyHttpClient(subscriptionProxy)
        }

        return try {
            withProxyAuthentication(subscriptionProxy) {
                val fetched = runCatching {
                    client.prepareGet(url) {
                        headers {
                            append(
                                HttpHeaders.Accept,
                                "text/plain, text/markdown, application/octet-stream, */*"
                            )
                            if (requestMode == SubscriptionRequestMode.Identity) {
                                append(HttpHeaders.UserAgent, CurrentAppInfo.userAgent)
                                // None when the stored id could not be read this
                                // time: no header then, never an empty one or a
                                // new id (PersistentDeviceIdentityProvider).
                                if (hwid != null) append("x-hwid", hwid)
                                if (device != null) {
                                    appendDeviceHeader("x-device-os", device.os)
                                    appendDeviceHeader("x-ver-os", device.osVersion)
                                    appendDeviceHeader("x-device-model", device.model)
                                }
                            } else {
                                append(
                                    HttpHeaders.UserAgent,
                                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                                        "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"
                                )
                            }
                        }
                    }.execute { answer ->
                        // The body is counted as it is read, so a list past the
                        // cap is never held whole in memory.
                        val ok = answer.status.value in 200..299
                        val text = if (ok) answer.textWithin(MAX_LIST_BODY_BYTES) else null
                        FetchedList(response = answer, body = text, tooLarge = ok && text == null)
                    }
                }.onFailure { if (it is CancellationException) throw it }.getOrNull() ?: run {
                    onFailure?.invoke(SubscriptionRefreshError.Unreachable, null)
                    return@withProxyAuthentication null
                }
                val response = fetched.response

                val profile = response.subscriptionProfile()
                if (response.status.value !in 200..299) {
                    // The refusal flags are read whatever the status: a panel
                    // writes them on a 404 with no body. That is the answer, and
                    // not a rejection to be asked again as a browser.
                    if (profile?.deviceRefusal != null) {
                        return@withProxyAuthentication DownloadedSubscription(
                            content = "",
                            updateIntervalHours = response.profileUpdateIntervalHours(),
                            profile = profile
                        )
                    }
                    val status = response.status.value
                    if (status == HttpStatusCode.ServiceUnavailable.value) {
                        response.headers[HttpHeaders.RetryAfter]?.trim()?.toIntOrNull()?.takeIf { it >= 0 }
                            ?.let { onRetryAfter?.invoke(it) }
                    }
                    onFailure?.invoke(
                        if (status >= 500) SubscriptionRefreshError.ServerError
                        else SubscriptionRefreshError.Rejected,
                        status
                    )
                    return@withProxyAuthentication null
                }

                // A refusal is an answer however little it carries: what makes it
                // one is in its headers, and its body is not read at all. Taken
                // for an empty answer, it would be asked again without the id.
                if (profile?.deviceRefusal != null) {
                    return@withProxyAuthentication DownloadedSubscription(
                        content = "",
                        updateIntervalHours = response.profileUpdateIntervalHours(),
                        profile = profile
                    )
                }

                if (fetched.tooLarge) {
                    onFailure?.invoke(SubscriptionRefreshError.TooLarge, null)
                    return@withProxyAuthentication null
                }
                val content = fetched.body?.takeIf { it.isNotBlank() }
                    ?: run {
                        onFailure?.invoke(SubscriptionRefreshError.Empty, null)
                        return@withProxyAuthentication null
                    }

                // A panel that answers a refused device with a line in place of the
                // list says `x-hwid-active` and writes one placeholder line: that
                // too is the answer, with the line's reason, and none of it a server.
                if (response.flag("x-hwid-active")) {
                    placeholderRefusal(content, profile?.announce)?.let { refused ->
                        return@withProxyAuthentication DownloadedSubscription(
                            content = "",
                            updateIntervalHours = response.profileUpdateIntervalHours(),
                            profile = (profile ?: SubscriptionProfile()).copy(
                                announce = refused.reason,
                                deviceRefusal = refused.kind
                            )
                        )
                    }
                }

                DownloadedSubscription(
                    content = content,
                    updateIntervalHours = response.profileUpdateIntervalHours(),
                    profile = profile,
                    secure = response.request.url.protocol == URLProtocol.HTTPS
                )
            }
        } finally {
            if (subscriptionProxy != null) {
                client.close()
            }
        }
    }

    private class FetchedList(val response: HttpResponse, val body: String?, val tooLarge: Boolean = false)

    /** The body as text, or null when it holds more than [limit] bytes (counted while it is read). */
    private suspend fun HttpResponse.textWithin(limit: Int): String? {
        val declared = headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (declared != null && declared > limit) return null
        val channel = bodyAsChannel()
        var buffer = ByteArray(16 * 1024)
        var size = 0
        while (true) {
            if (size == buffer.size) buffer = buffer.copyOf(minOf(buffer.size * 2, limit + 1))
            val read = channel.readAvailable(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
            if (size > limit) return null
        }
        return buffer.decodeToString(0, size)
    }

    /** [value] cut by [asciiHeader]; a header with nothing left in it is not sent at all. */
    private fun HeadersBuilder.appendDeviceHeader(name: String, value: String) {
        val kept = asciiHeader(value)
        if (kept.isNotEmpty()) append(name, kept)
    }

    private fun String.isHttpUrl(): Boolean {
        val value = trim().lowercase()
        return value.startsWith("http://") || value.startsWith("https://")
    }

    private fun String.normalizedImportText(): String {
        return trim().removePrefix(UTF8_BOM).trim()
    }

    private suspend fun migrateLegacyBundle(): LocationBundleV4 {
        val legacy = dataSource.loadLegacyLocations().mapNotNull { (storageId, text) ->
            parseSingleLocation(text, storageId)
        }

        val active = dataSource.loadLegacyActiveLocationId()?.takeIf { id ->
            legacy.any { it.storageId == id }
        }

        return LocationBundleV4(
            activeLocationId = active,
            locations = legacy
        ).normalized()
    }

    private fun outboundToLocation(spec: OutboundSpec, rawLine: String): LocationConfig {
        val kind = when (spec) {
            is OutboundSpec.Vless -> LocationKind.Vless
            is OutboundSpec.Hysteria2 -> LocationKind.Hysteria2
            is OutboundSpec.Trojan -> LocationKind.Trojan
            is OutboundSpec.Shadowsocks -> LocationKind.Shadowsocks
            is OutboundSpec.Vmess -> LocationKind.Vmess
            is OutboundSpec.Socks -> LocationKind.Socks
        }
        return LocationConfig(
            name = spec.tag,
            id = "${spec.host}:${spec.port}", // stable-ish identity for the storage slug
            key = "",
            kind = kind,
            rawLink = rawLine.trim()
        )
    }

    private fun parseSingBoxText(
        text: String,
        subscriptionUrl: String? = null,
        @Suppress("UNUSED_PARAMETER") updateIntervalHours: Int? = null
    ): LocationBundleV4? {
        val usedStorageIds = mutableSetOf<String>()
        val entries = text.lineSequence()
            .map { it.normalizedImportText() }
            .filter { line -> LinkParser.supports(line) }
            // A panel that turns a device away writes its reason as a socks line
            // at an address no server has (PlaceholderRefusal). Where the answer
            // is no refusal by its headers, the line is no server either.
            .filterNot { line -> line.startsWith("socks") && isPlaceholderLine(line) }
            .mapNotNull { line ->
                val spec = LinkParser.parse(line) ?: return@mapNotNull null
                val location = outboundToLocation(spec, line).normalized()
                val base = location.storageSlug().ifBlank { location.name }
                val storageId = uniqueStorageId("imported_$base", usedStorageIds)
                LocationEntry.from(
                    storageId = storageId,
                    location = location,
                    subscriptionUrl = subscriptionUrl,
                    metadata = null
                )
            }.toList()
        if (entries.isEmpty()) return null
        return LocationBundleV4(
            activeLocationId = entries.firstOrNull()?.storageId,
            locations = entries
        )
    }

    private fun parseImport(
        text: String,
        subscriptionUrl: String? = null,
        updateIntervalHours: Int? = null
    ): ParsedImport? {
        // Scheme dispatch: a subscription body may mix olcrtc:// lines with
        // xray-side vless://+hysteria2:// lines. Parse each family and merge so a
        // single import yields all locations (olcrtc entries first).
        run {
            val olc = parseOlcRtcText(text, subscriptionUrl, updateIntervalHours)
            val sb = parseSingBoxText(text, subscriptionUrl, updateIntervalHours)
            val merged = when {
                olc != null && sb != null ->
                    olc.copy(locations = olc.locations + sb.locations)
                olc != null -> olc
                sb != null -> sb
                else -> null
            }
            if (merged != null) return ParsedImport(merged, ImportMode.Additive)
        }

        // Standard subscription format (Happ / v2rayNG): the whole body is base64
        // of the scheme-line list. Only reached when direct parsing found nothing,
        // and the codec only accepts decodes that contain scheme links.
        SubscriptionBodyCodec.decodeBase64(text)?.let { decoded ->
            val olc = parseOlcRtcText(decoded, subscriptionUrl, updateIntervalHours)
            val sb = parseSingBoxText(decoded, subscriptionUrl, updateIntervalHours)
            val merged = when {
                olc != null && sb != null ->
                    olc.copy(locations = olc.locations + sb.locations)
                olc != null -> olc
                sb != null -> sb
                else -> null
            }
            if (merged != null) return ParsedImport(merged, ImportMode.Additive)
        }

        // A list that is whole configs of another client (Xray's JSON, sing-box's):
        // its servers as links.
        ServerConfigs.linksOf(text)?.let { links ->
            return parseSingBoxText(links.joinToString("\n"), subscriptionUrl, updateIntervalHours)
                ?.let { ParsedImport(it, ImportMode.Additive) }
        }

        if (!text.startsWith("{") || !text.endsWith("}")) return null

        val root = runCatching {
            json.parseToJsonElement(text).jsonObject
        }.getOrNull() ?: return null

        parseBundle(root, subscriptionUrl, updateIntervalHours)?.let {
            return ParsedImport(it, ImportMode.Restore)
        }

        return parseSingleLocation(root, null, subscriptionUrl)?.let {
            ParsedImport(
                LocationBundleV4(
                    activeLocationId = it.storageId,
                    locations = listOf(
                        it.copy(
                            metadata = it.metadata.withSubscriptionInterval(updateIntervalHours)
                        ).normalized()
                    )
                ),
                ImportMode.Additive
            )
        }
    }

    private fun mergeImportedBundle(
        current: LocationBundleV4?,
        imported: LocationBundleV4,
        replaceMatchingStorageIds: Boolean
    ): LocationBundleV4 {
        val currentBundle = current?.normalized()
        if (currentBundle == null || currentBundle.locations.isEmpty()) {
            // The imported bundle carries defaults for everything but its
            // locations; the user's are on the one being replaced. Returning
            // `imported` unchanged silently reset every preference the moment
            // someone imported into an empty app, and keeping its settings
            // alone still lost the rest: the routing, when the disclosure was
            // accepted, the first run seen, and a list whose host refused this
            // device, the store's only list until this one. Only the locations
            // and the selection are the import's.
            return currentBundle?.copy(
                activeLocationId = imported.activeLocationId,
                locations = imported.locations
            ) ?: imported
        }

        // Importing a subscription URL that is already here is nearly always
        // someone pasting a link they already have. Two copies of one provider's
        // servers is a list nobody can read, and refreshing the one that exists
        // is what they meant. Off, the old behaviour returns: both are kept.
        val importedUrls = imported.locations
            .mapNotNull { it.subscriptionUrl?.trim()?.takeIf { url -> url.isNotBlank() } }
            .toSet()
        val keptLocations = if (currentBundle.settings.preventDuplicates && importedUrls.isNotEmpty()) {
            currentBundle.locations.filterNot { it.subscriptionUrl?.trim() in importedUrls }
        } else {
            currentBundle.locations
        }

        val currentStorageIds = keptLocations.mapTo(mutableSetOf()) { it.storageId }
        val existingStorageIds = keptLocations.mapTo(mutableSetOf()) { it.storageId }

        val importedByStorageId = if (replaceMatchingStorageIds) {
            imported.locations.associateBy { it.storageId }
        } else {
            emptyMap()
        }
        val replacedStorageIds = importedByStorageId.keys.intersect(currentStorageIds)

        val mergedLocations = keptLocations
            .map { existing ->
                importedByStorageId[existing.storageId]?.also {
                    existingStorageIds.add(it.storageId)
                } ?: existing
            }
            .toMutableList()

        val importedIdMap = mutableMapOf<String, String>()

        imported.locations.forEach { entry ->
            if (replaceMatchingStorageIds && entry.storageId in replacedStorageIds) return@forEach

            val storageId = uniqueStorageId(entry.storageId, existingStorageIds)
            importedIdMap[entry.storageId] = storageId
            mergedLocations += entry.copy(storageId = storageId).normalized()
        }

        val importedActive = imported.activeLocationId
            ?.let { id -> importedIdMap[id] ?: id }
            ?.takeIf { id -> mergedLocations.any { it.storageId == id } }

        // An import never moves a selection the person made: the imported one
        // is only taken when none is left.
        val active = currentBundle.activeLocationId?.takeIf { id -> mergedLocations.any { it.storageId == id } }
            ?: importedActive
            ?: mergedLocations.firstOrNull()?.storageId

        return currentBundle.copy(
            activeLocationId = active,
            locations = mergedLocations
        )
    }

    private fun parseBundle(
        root: JsonObject,
        subscriptionUrl: String? = null,
        updateIntervalHours: Int? = null
    ): LocationBundleV4? {
        val locationsElement = root["locations"] ?: return null

        val locations = runCatching {
            locationsElement.jsonArray
        }.getOrNull()?.mapNotNull { element ->
            val item = element.jsonObjectOrNull() ?: return@mapNotNull null

            decodeLocationEntry(item, subscriptionUrl)?.let {
                return@mapNotNull it.copy(
                    metadata = it.metadata.withSubscriptionInterval(updateIntervalHours)
                ).normalized()
            }

            val storageId = item.string("storage_id")
                ?: item.string("storageId")
                ?: item.string("id")?.let { "imported_${it.storageSlug()}" }

            parseSingleLocation(item, storageId, subscriptionUrl)?.let { entry ->
                entry.copy(
                    metadata = entry.metadata.withSubscriptionInterval(updateIntervalHours)
                ).normalized()
            }
        } ?: return null

        val version = root["version"]?.jsonPrimitive?.intOrNull ?: 3
        if (version < 3 && locations.isEmpty()) return null

        return LocationBundleV4(
            activeLocationId = root.string("active_location_id")
                ?: root.string("activeLocationId"),
            locations = locations
        )
    }

    private fun parseSingleLocation(
        text: String,
        fallbackStorageId: String?,
        subscriptionUrl: String? = null
    ): LocationEntry? {
        val root = runCatching {
            json.parseToJsonElement(text).jsonObject
        }.getOrNull() ?: return null

        parseBundle(root, subscriptionUrl)?.let { bundle ->
            return bundle.normalized().locations.firstOrNull()
        }

        return parseSingleLocation(root, fallbackStorageId, subscriptionUrl)
    }

    private fun parseSingleLocation(
        root: JsonObject,
        fallbackStorageId: String?,
        subscriptionUrl: String? = null
    ): LocationEntry? {
        decodeLocationEntry(root, subscriptionUrl)?.let { return it }

        val source = root["location"]?.jsonObjectOrNull()
            ?: root["hysteria"]?.jsonObjectOrNull()
            ?: root

        val provider = firstNotBlank(
            source.string("auth_provider"),
            source.string("authProvider"),
            source.string("bypass_provider"),
            source.string("bypassProvider"),
            source.string("provider"),
            root["turn"]?.jsonObjectOrNull()?.string("type"),
            root.string("auth_provider"),
            root.string("authProvider"),
            root.string("bypass_provider"),
            root.string("bypassProvider"),
            root.string("provider")
        )

        val transportArgs = firstNotBlank(
            source.string("transport_args"),
            source.string("transportArgs"),
            source.string("args"),
            root.string("transport_args"),
            root.string("transportArgs"),
            root.string("args")
        )

        val vp8Fps = firstInt(
            source.int("vp8_fps"),
            source.int("vp8Fps"),
            root.int("vp8_fps"),
            root.int("vp8Fps"),
            transportArgInt(transportArgs, "-vp8-fps")
        ) ?: LocationConfig.DEFAULT_VP8_FPS

        val vp8Batch = firstInt(
            source.int("vp8_batch"),
            source.int("vp8Batch"),
            root.int("vp8_batch"),
            root.int("vp8Batch"),
            transportArgInt(transportArgs, "-vp8-batch")
        ) ?: LocationConfig.DEFAULT_VP8_BATCH

        val location = LocationConfig(
            name = firstNotBlank(source.string("name"), root.string("name")),
            id = firstNotBlank(
                source.string("id"),
                source.string("room_id"),
                source.string("server"),
                root.string("id")
            ),
            key = firstNotBlank(
                source.string("key"),
                source.string("encryption_key"),
                source.string("password"),
                root.string("key")
            ),
            bypassProvider = provider,
            transport = firstNotBlank(
                source.string("transport"),
                root.string("transport"),
                if (transportArgs.isNotBlank()) LocationConfig.TRANSPORT_VP8CHANNEL else null
            ),
            vp8Fps = vp8Fps,
            vp8Batch = vp8Batch,
            serverKey = firstNotBlank(source.string("server_key"), root.string("server_key"))
        ).normalized()

        if (!location.isComplete()) return null

        val storageId = firstNotBlank(
            fallbackStorageId,
            root.string("storage_id"),
            root.string("storageId"),
            source.string("storage_id"),
            source.string("storageId"),
            "imported_${location.storageSlug()}"
        )

        return LocationEntry.from(storageId, location, subscriptionUrl = subscriptionUrl)
    }

    private fun parseOlcRtcText(
        text: String,
        subscriptionUrl: String? = null,
        updateIntervalHours: Int? = null
    ): LocationBundleV4? {
        if (!text.contains(OLCRTC_URI_PREFIX)) return null

        val subscriptionFields = linkedMapOf<String, String>()
        val locations = mutableListOf<Pair<ParsedOlcRtcUri, MutableMap<String, String>>>()
        var localFields: MutableMap<String, String>? = null

        text.lineSequence()
            .map { it.normalizedImportText() }
            .filter { it.isNotBlank() }
            .forEach { line ->
                when {
                    line.startsWith(OLCRTC_URI_PREFIX) -> {
                        parseOlcRtcUri(line)?.let { parsed ->
                            val fields = linkedMapOf<String, String>()
                            locations += parsed to fields
                            localFields = fields
                        }
                    }

                    line.startsWith("##") && locations.isNotEmpty() -> {
                        val (key, value) = parseSubscriptionField(
                            line.removePrefix("##")
                        ) ?: return@forEach

                        localFields?.set(key, value)
                    }

                    line.startsWith("#") -> {
                        val (key, value) = parseSubscriptionField(
                            line.removePrefix("#")
                        ) ?: return@forEach

                        subscriptionFields[key] = value
                    }
                }
            }

        if (locations.isEmpty()) return null

        val subscriptionMetadata = buildSubscriptionMetadata(subscriptionFields)
            .withSubscriptionInterval(updateIntervalHours)
        val usedStorageIds = mutableSetOf<String>()

        val entries = locations.mapIndexed { index, (parsed, fields) ->
            val metadata = buildLocationMetadata(
                fields = fields,
                mimo = parsed.mimo,
                subscription = subscriptionMetadata,
                requestedTransport = parsed.requestedTransport
            )
            val location = parsed.location.copy(
                name = firstNotBlank(
                    metadata?.name,
                    parsed.mimo,
                    parsed.location.name
                ),
                failoverRoomIds = parseFailoverRooms(fields["rooms"])
            ).normalized()
            val base = location.storageSlug().ifBlank { "location_${index + 1}" }
            val storageId = uniqueStorageId("imported_$base", usedStorageIds)
            LocationEntry.from(
                storageId = storageId,
                location = location,
                subscriptionUrl = subscriptionUrl,
                metadata = metadata
            )
        }

        return LocationBundleV4(
            activeLocationId = entries.firstOrNull()?.storageId,
            locations = entries
        )
    }

    private fun parseOlcRtcUri(line: String): ParsedOlcRtcUri? {
        val payload = line.removePrefix(OLCRTC_URI_PREFIX)

        val transportMarker = payload.indexOf('?')
        val roomMarker = payload.indexOf('@', startIndex = transportMarker + 1)
        val keyMarker = payload.indexOf('#', startIndex = roomMarker + 1)

        if (transportMarker <= 0 || roomMarker <= transportMarker || keyMarker <= roomMarker) {
            return null
        }

        val clientMarker = payload
            .indexOf('%', startIndex = keyMarker + 1)
            .takeIf { it >= 0 }

        val mimoMarker = payload
            .indexOf('$', startIndex = keyMarker + 1)
            .takeIf { it >= 0 }

        val keyEnd = listOfNotNull(clientMarker, mimoMarker).minOrNull() ?: payload.length

        val provider = payload.substring(0, transportMarker).trim()
        val transportToken = payload.substring(transportMarker + 1, roomMarker).trim()
        val (transport, transportOptions) = parseTransportToken(transportToken)
        val serverKey = OlcrtcServerKey.afterKey(payload.substring(keyMarker + 1))
            ?: transportOptions[OlcrtcServerKey.NAME].orEmpty()
        val roomId = payload.substring(roomMarker + 1, keyMarker).trim()
        val key = payload.substring(keyMarker + 1, keyEnd).trim()

        val mimo = mimoMarker
            ?.let { payload.substring(it + 1) }
            .orEmpty()
            .trim()

        val location = LocationConfig(
            name = mimo.ifBlank { roomId },
            id = roomId,
            key = key,
            serverKey = serverKey,
            bypassProvider = provider,
            transport = transport,
            vp8Fps = transportOptions["vp8-fps"]?.toIntOrNull()
                ?: transportOptions["fps"]?.toIntOrNull()
                ?: LocationConfig.DEFAULT_VP8_FPS,
            vp8Batch = transportOptions["vp8-batch"]?.toIntOrNull()
                ?: transportOptions["batch"]?.toIntOrNull()
                ?: LocationConfig.DEFAULT_VP8_BATCH
        ).normalized()

        // A provider that cannot carry what the link asked for runs the room
        // over what it can; the request is kept so the app can say so, rather
        // than showing DataChannel for a link that plainly said vp8channel and
        // leaving the server to wait for a peer that never comes (olcbox#15).
        val requestedTransport = LocationConfig.transportOrNull(transport)
            ?.takeIf { it != location.transport }

        return location
            .takeIf { it.isComplete() }
            ?.let { ParsedOlcRtcUri(it, mimo.takeIf { value -> value.isNotBlank() }, requestedTransport) }
    }

    private fun buildSubscriptionMetadata(fields: Map<String, String>): SubscriptionMetadata? {
        return SubscriptionMetadata(
            name = fields["name"],
            update = fields["update"],
            refresh = fields["refresh"],
            color = fields["color"],
            icon = fields["icon"],
            used = fields["used"],
            available = fields["available"]
        ).normalized().takeUnless { it.isEmpty() }
    }

    private fun buildLocationMetadata(
        fields: Map<String, String>,
        mimo: String?,
        subscription: SubscriptionMetadata?,
        requestedTransport: String? = null
    ): LocationMetadata? {
        return LocationMetadata(
            name = fields["name"],
            color = fields["color"],
            icon = fields["icon"],
            used = fields["used"],
            available = fields["available"],
            ip = fields["ip"],
            comment = fields["comment"],
            mimo = mimo,
            subscription = subscription,
            requestedTransport = requestedTransport
        ).normalized().takeUnless { it.isEmpty() }
    }

    /** `transport<k=v&k=v>`, as the app writes it, or `transport&k=v&k=v`, as the console reads it. */
    private fun parseTransportToken(token: String): Pair<String, Map<String, String>> {
        val optionsStart = token.indexOf('<')
        val optionsEnd = token.lastIndexOf('>')
        val (transport, listed) = if (optionsStart >= 0 && optionsEnd > optionsStart) {
            token.substring(0, optionsStart).trim() to token.substring(optionsStart + 1, optionsEnd)
        } else if ('&' in token) {
            token.substringBefore('&').trim() to token.substringAfter('&')
        } else {
            return token to emptyMap()
        }

        val options = listed
            .split('&')
            .mapNotNull { part ->
                val separator = part.indexOf('=')
                if (separator <= 0) return@mapNotNull null
                val key = part.substring(0, separator).trim().lowercase()
                key to part.substring(separator + 1).trim()
            }
            .toMap()

        return transport to options
    }

    /**
     * The `##rooms:` header under a location line: extra room ids, comma or
     * whitespace separated, that share the line's key, carrier and transport.
     * A client that does not know the header ignores it and keeps the primary.
     */
    private fun parseFailoverRooms(value: String?): List<String> {
        if (value.isNullOrBlank()) return emptyList()
        return value.split(',', ' ', '\t')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun parseSubscriptionField(value: String): Pair<String, String>? {
        val separator = value.indexOf(':')
        if (separator <= 0) return null

        val key = value.substring(0, separator).trim().lowercase()
        val fieldValue = value.substring(separator + 1).trim()

        return key to fieldValue
    }

    private fun uniqueStorageId(base: String, used: MutableSet<String>): String {
        val normalizedBase = base.storageSlug()
        var candidate = normalizedBase
        var suffix = 2

        while (!used.add(candidate)) {
            candidate = "${normalizedBase}_$suffix"
            suffix += 1
        }

        return candidate
    }

    private fun decodeLocationEntry(root: JsonObject, subscriptionUrl: String? = null): LocationEntry? {
        return runCatching {
            json.decodeFromJsonElement(LocationEntry.serializer(), root)
                .let { entry ->
                    if (entry.subscriptionUrl.isNullOrBlank() && !subscriptionUrl.isNullOrBlank()) {
                        entry.copy(subscriptionUrl = subscriptionUrl)
                    } else {
                        entry
                    }
                }
                .normalized()
                .takeIf { it.location.isComplete() }
        }.getOrNull()
    }

    private fun subscriptionSignature(location: LocationConfig): String {
        val normalized = location.normalized()
        return listOf(
            normalized.bypassProvider,
            normalized.transport,
            normalized.id,
            normalized.key
        ).joinToString("|")
    }

    private fun LocationConfig.storageSlug(): String {
        return displayName().ifBlank { id }.storageSlug()
    }

    private fun String.storageSlug(): String {
        return lowercase()
            .replace(Regex("[^a-z0-9_-]+"), "_")
            .trim('_')
            .take(32)
            .ifBlank { "location" }
    }

    private fun JsonObject.string(name: String): String? {
        return (this[name] as? JsonPrimitive)?.contentOrNull
    }

    private fun JsonObject.int(name: String): Int? {
        return (this[name] as? JsonPrimitive)?.intOrNull
    }

    private fun JsonElement.jsonObjectOrNull(): JsonObject? {
        return runCatching { jsonObject }.getOrNull()
    }

    private fun firstNotBlank(vararg values: String?): String {
        return values.firstOrNull { !it.isNullOrBlank() } ?: ""
    }

    private fun firstInt(vararg values: Int?): Int? {
        return values.firstOrNull { it != null }
    }

    private fun transportArgInt(args: String, name: String): Int? {
        if (args.isBlank()) return null

        val parts = args.split(Regex("\\s+")).filter { it.isNotBlank() }
        val index = parts.indexOf(name)

        return parts.getOrNull(index + 1)?.toIntOrNull()
    }

    /**
     * `profile-title`, `subscription-userinfo`, `support-url` and
     * `profile-web-page-url`, as every client that shows a subscription reads
     * them. The title is often base64, which the prefix announces.
     *
     * Then the headers a provider uses to keep its users when its domain is
     * blocked, spelled as Happ reads them (happ.su dev-docs, app-management):
     * `fallback-url`, asked when the list's own address does not answer, `0`
     * to take it back;
     * `new-url` or `new-domain`, where the list lives from now on; and
     * `announce`, a note of at most 200 characters, `0` to take it down.
     * An address is taken only from an answer that came over https and only
     * if it is https itself: over plain http anyone on the path could write
     * these headers, and a moved list never comes back by itself.
     *
     * And the three flags with which a host that holds its list to a number of
     * devices refuses one, as Happ reads them, read first to last in this order:
     * `x-hwid-blocked`, the owner blocked this device; `x-hwid-max-devices-reached`,
     * the list in use on as many devices as it may be or this one removed from
     * it, and `x-hwid-not-supported`, a provider that lets in only an app that
     * names its device. Its reason is in `announce`. The flags are read whatever
     * the status. Before them `sub-closed`, a header of ours: the list is closed
     * whatever the device, see [DeviceRefusal.ofClosed]. `x-hwid-active` and `x-hwid-limit` come with them, and on a
     * served list too, and say nothing more; one answer line at a placeholder
     * address is read from the body, see [placeholderRefusal]. A refusal over plain
     * http is believed. It takes the list's servers, which a later answer
     * gives back, and when one of them was selected it takes the selection
     * too, which no answer gives back: the person picks a server again.
     */
    private fun HttpResponse.subscriptionProfile(): SubscriptionProfile? {
        val closed = DeviceRefusal.ofClosed(headers["sub-closed"])
        val deviceRefusal = when {
            closed != null -> closed
            flag("x-hwid-blocked") -> DeviceRefusal.Blocked
            flag("x-hwid-max-devices-reached") -> DeviceRefusal.LimitReached
            flag("x-hwid-not-supported") -> DeviceRefusal.NotSupported
            else -> null
        }

        val title = headers["profile-title"]?.trim()?.let(::headerText)?.takeIf { it.isNotBlank() }

        // `upload=..; download=..; total=..; expire=..` — used is what the two
        // directions add up to, and total 0 means unmetered rather than empty.
        val info = headers["subscription-userinfo"]
            ?.split(';')
            ?.mapNotNull { part ->
                val (k, v) = part.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                k.trim().lowercase() to (v.trim().toLongOrNull() ?: return@mapNotNull null)
            }
            ?.toMap()
            .orEmpty()

        val used = listOfNotNull(info["upload"], info["download"])
            .takeIf { it.isNotEmpty() }
            ?.sum()

        val announce = headers["announce"]?.trim()?.let { raw ->
            if (raw == "0") {
                ""
            } else {
                headerText(raw)?.trim()?.take(SubscriptionMetadata.ANNOUNCE_MAX_CHARS)?.takeIf { it.isNotBlank() }
            }
        }

        val here = request.url
        val secure = here.protocol == URLProtocol.HTTPS
        val movedTo = if (!secure) {
            null
        } else {
            (headers["new-url"]?.trim()?.let(::httpsUrlOrNull)
                ?: headers["new-domain"]?.trim()?.let { domain -> onDomain(here, domain) })
                ?.takeIf { it != here.toString() }
        }

        val profile = SubscriptionProfile(
            title = title,
            usedBytes = used,
            totalBytes = info["total"]?.takeIf { it > 0 },
            // The header is in seconds, and 0 is the documented "never".
            expiresAtEpochMs = info["expire"]?.takeIf { it > 0 }?.let { it * 1000 },
            supportUrl = headers["support-url"]?.trim()?.takeIf { it.isNotBlank() },
            webPageUrl = headers["profile-web-page-url"]?.trim()?.takeIf { it.isNotBlank() },
            announce = announce,
            fallbackUrl = if (secure) {
                headers["fallback-url"]?.trim()?.let { raw -> if (raw == "0") "" else httpsUrlOrNull(raw) }
            } else {
                null
            },
            movedTo = movedTo,
            deviceRefusal = deviceRefusal,
            closedUntilEpochMs = headers["sub-closed-until"]?.trim()?.toLongOrNull()
                ?.takeIf { closed == DeviceRefusal.Paused && it in 1..MAX_UNIX_SECONDS }
                ?.let { it * 1000 },
            // Believed from an https answer only, as `new-url` is.
            sellerControls = sellerControls({ name -> headers[name]?.trim() }, secure)
        )
        return profile.takeUnless { it.isEmpty() }
    }

    /** Whether the header [name] says `true`, as the `x-hwid-*` flags are written. */
    private fun HttpResponse.flag(name: String): Boolean =
        headers[name]?.trim()?.equals("true", ignoreCase = true) == true

    /** A header's text, plain or behind the `base64:` prefix providers use for anything non-ASCII. */
    @OptIn(ExperimentalEncodingApi::class)
    private fun headerText(raw: String): String? =
        if (raw.startsWith("base64:", ignoreCase = true)) {
            runCatching {
                Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
                    .decode(raw.substringAfter(':').trim())
                    .decodeToString()
            }.getOrNull()
        } else {
            raw
        }

    private fun httpsUrlOrNull(raw: String): String? = runCatching { Url(raw) }.getOrNull()
        ?.takeIf { it.protocol == URLProtocol.HTTPS && it.host.isNotBlank() && raw.startsWith("https://", ignoreCase = true) }
        ?.toString()

    /** [url] with its host replaced by [domain], path and query kept; null for anything that is not a bare host. */
    private fun onDomain(url: Url, domain: String): String? {
        val host = domain.trim().trimEnd('.').lowercase()
        if (host.isEmpty() || host.length > 253 || !host.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }) return null
        if (host.startsWith('.') || host.startsWith('-') || ".." in host) return null
        return URLBuilder(url).apply { this.host = host }.buildString()
    }

    private fun HttpResponse.profileUpdateIntervalHours(): Int? {
        return headers["profile-update-interval"]
            ?.trim()
            ?.toIntOrNull()
            ?.coerceIn(
                SubscriptionMetadata.MIN_UPDATE_INTERVAL_HOURS,
                SubscriptionMetadata.MAX_UPDATE_INTERVAL_HOURS
            )
    }

    private fun List<LocationEntry>.subscriptionUpdateIntervalHours(): Int? {
        return firstNotNullOfOrNull { entry ->
            entry.metadata?.subscription?.updateIntervalHours
        }
    }

    private fun SubscriptionMetadata?.withSubscriptionInterval(hours: Int?): SubscriptionMetadata? {
        if (hours == null) return this
        return (this ?: SubscriptionMetadata()).copy(
            updateIntervalHours = hours
        ).normalized()
    }

    /**
     * Merges what the subscription said about itself. Absent fields leave what
     * is stored alone: a provider that stops sending a header has not withdrawn
     * the fact, and blanking the name would put the hostname back on screen.
     */
    private fun SubscriptionMetadata?.withProfile(
        profile: SubscriptionProfile?
    ): SubscriptionMetadata? {
        if (profile == null) return this
        val base = this ?: SubscriptionMetadata()
        return base.copy(
            name = profile.title ?: base.name,
            used = profile.usedBytes?.let(::formatByteSize) ?: base.used,
            available = profile.totalBytes?.let(::formatByteSize) ?: base.available,
            expiresAtEpochMs = profile.expiresAtEpochMs ?: base.expiresAtEpochMs,
            supportUrl = profile.supportUrl ?: base.supportUrl,
            webPageUrl = profile.webPageUrl ?: base.webPageUrl,
            announce = when (profile.announce) {
                null -> base.announce
                "" -> null
                else -> profile.announce
            },
            fallbackUrl = when (profile.fallbackUrl) {
                null -> base.fallbackUrl
                "" -> null
                else -> profile.fallbackUrl
            }
        ).withSellerControls(profile.sellerControls).normalized()
    }

    /**
     * What the seller's headers say over what the list kept. A control the
     * answer did not say stays; `sub-info-text` brings the whole block (an
     * older button never goes with a new text) and `sub-expire` its link with
     * it; a flag that says off is stored as nothing.
     */
    private fun SubscriptionMetadata.withSellerControls(controls: SellerControls): SubscriptionMetadata {
        val info = controls.info
        val expire = controls.expire
        return copy(
            infoText = if (info != null) info.text.ifEmpty { null } else infoText,
            infoColor = if (info != null) info.color else infoColor,
            infoButtonText = if (info != null) info.buttonText else infoButtonText,
            infoButtonLink = if (info != null) info.buttonLink else infoButtonLink,
            expireNotice = if (expire != null) expire.on.takeIf { it } else expireNotice,
            expireButtonLink = if (expire != null) expire.buttonLink else expireButtonLink,
            expireNotification = controls.expireNotifications?.takeIf { it } ?: if (controls.expireNotifications != null) null else expireNotification,
            hideSettings = controls.hideSettings?.takeIf { it } ?: if (controls.hideSettings != null) null else hideSettings,
            routing = when (val said = controls.routing) {
                SellerRouting.Silent -> routing
                SellerRouting.TakenDown -> null
                is SellerRouting.Plan -> said.plan
            }
        )
    }

    private fun LocationMetadata?.withSubscriptionInterval(hours: Int?): LocationMetadata? {
        if (hours == null) return this
        return withSubscriptionRefreshState(
            updateIntervalHours = hours,
            lastRefreshAtEpochMs = this?.subscription?.lastRefreshAtEpochMs
        )
    }

    private fun LocationMetadata?.withSubscriptionRefreshState(
        updateIntervalHours: Int,
        lastRefreshAtEpochMs: Long?,
        profile: SubscriptionProfile? = null
    ): LocationMetadata {
        val subscription = (this?.subscription).withProfile(profile) ?: SubscriptionMetadata()
        return (this ?: LocationMetadata()).copy(
            subscription = subscription.copy(
                updateIntervalHours = updateIntervalHours,
                lastRefreshAtEpochMs = lastRefreshAtEpochMs
            )
        ).normalized()
    }

    private companion object {
        const val OLCRTC_URI_PREFIX = "olcrtc://"
        const val VLESS_URI_PREFIX = "vless://"
        val HY2_URI_PREFIXES = listOf("hysteria2://", "hy2://")
        const val UTF8_BOM = "\uFEFF"
    }
}
