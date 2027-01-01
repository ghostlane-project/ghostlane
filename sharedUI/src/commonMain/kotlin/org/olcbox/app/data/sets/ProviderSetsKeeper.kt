package org.olcbox.app.data.sets

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.olcbox.app.data.model.providerRoutingPlan
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.RouteStep
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.net.ListedSets
import org.olcbox.app.net.ReadySets
import org.olcbox.app.util.nowMillis

/**
 * A folder of the app's own, for what can be downloaded again. Every call may
 * fail; none throws, though writing to a [sink] or reading a [source] may.
 */
interface ProviderSetsStore {
    fun names(): List<String>
    /** The size of [name], or null when there is none. */
    fun size(name: String): Long?
    fun read(name: String): ByteArray?
    /** Writes [bytes] in one step: a reader sees the old file or the new one. False when it could not. */
    fun write(name: String, bytes: ByteArray): Boolean
    fun delete(name: String)
    /** [name] to be written piece by piece, from its beginning or behind what it has; null when it cannot be. */
    fun sink(name: String, append: Boolean = false): RawSink?
    /** [name] to be read piece by piece, or null when there is none. */
    fun source(name: String): RawSource?
    /** Puts the finished file [from] in the place of [to] in one step; false when it could not. */
    fun move(from: String, to: String): Boolean
    /** Puts a copy of [name] into the folder the core reads geodata from, as [target], in one step; the folder's path, or null. */
    fun handToCore(name: String, target: String): String?
    /** Where [name] is on the disk, for the engine's converter; null where the store has no paths. */
    fun path(name: String): String? = null
}

/**
 * Downloads the sets providers' routing profiles name, and keeps them for the
 * tunnel's core.
 *
 * Only the sets a profile names are taken from its files, and what is kept is
 * one file per profile with at most six entries under names of the app's own
 * (what is blocked, tunnelled and sent direct, by name and by address). So the
 * core's configuration, its log and the app's say nothing of which sets they
 * were or where they came from: a list that hides its settings hides these.
 *
 * A start never waits for this. Until the sets are here a tunnel starts
 * without them, and they apply from the next start on.
 */
class ProviderSetsKeeper internal constructor(
    private val store: ProviderSetsStore,
    private val files: GeoFiles,
    private val nowEpochMs: () -> Long = ::nowMillis,
    private val room: SetsRoom = SetsRoom(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    /** Keeps the sets in [store], at most [room] for one profile. */
    constructor(store: ProviderSetsStore, room: SetsRoom = SetsRoom()) :
        this(store, HttpGeoFiles(), ::nowMillis, room)

    private val working = Mutex()
    private val failures = mutableMapOf<String, Failure>()
    private val _version = MutableStateFlow(0L)

    /** Counts the changes of what is kept, for a screen that shows it. */
    val version: StateFlow<Long> = _version.asStateFlow()

    /** What is kept for [sets], or null when they are not here (yet). */
    fun ready(sets: ProviderSets?): ReadySets? {
        if (sets == null || sets.isEmpty()) return null
        val key = sets.key()
        val cut = cutOf(key) ?: return null
        return ReadySets(
            key = key,
            names = cut.names.filterValues { it > 0 }.keys,
            addresses = cut.addresses.filterValues { it > 0 }.keys,
            carried = cut.carried,
            missing = cut.missing,
            wholeTunnel = cut.missingTunnel == 0
        )
    }

    /** Puts the sets kept under [key] where the core reads them, as [ListedSets.FILE]; the folder's path, or null. */
    fun handToCore(key: String): String? = store.handToCore(key + DATA, ListedSets.FILE)

    /**
     * Brings what is kept in line with the lists of [bundle]: what a profile
     * names and is not here is downloaded, over [proxy] when a tunnel is up;
     * what no list names any more, or only one whose routing the user switched
     * off, is deleted. What is here is asked for again
     * after a week when [renew], and at once when the profile says its files
     * are newer. A failure is told to nobody and tried again ten minutes later,
     * then after twice that and on: up to an hour while the files cannot be
     * reached, up to a day when what is there is no use.
     */
    suspend fun keep(bundle: LocationBundleV4, proxy: SubscriptionFetchProxy? = null, renew: Boolean = true) {
        val wanted = bundle.locations
            .filter { bundle.settings.providerRoutingOn(it.subscriptionUrl) }
            .mapNotNull { it.providerRoutingPlan()?.sets }
            .filterNot { it.isEmpty() }
            .distinct()
            .associateBy { it.key() }
        withContext(dispatcher) {
            working.withLock {
                for (name in store.names()) {
                    // The groups of lists and their sets stand in the same folder, and have keepers of their own.
                    val ofLists = ListGroupsKeeper.SUFFIX in name || ListSetsKeeper.MARK in name
                    if (!ofLists && name.substringBeforeLast('.') !in wanted) store.delete(name)
                }
                failures.keys.retainAll(wanted.keys)
                for ((key, sets) in wanted) {
                    val now = nowEpochMs()
                    val here = cutOf(key)
                    val stale = here == null ||
                        (sets.updated ?: 0) > (here.updated ?: 0) ||
                        (renew && (now - here.cutAt !in 0 until RENEW_AFTER_MS || here.isOutgrown))
                    if (!stale) continue
                    val failed = failureOf(key)
                    if (failed?.waits(now, proxy != null, sets.updated) == true) continue
                    try {
                        cut(key, sets, here, proxy)
                        failures.remove(key)
                        store.delete(key + FAILURE)
                        _version.value += 1
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val failure = Failure(
                            at = nowEpochMs(),
                            times = (failed?.times ?: 0) + 1,
                            answered = e is GeoFileException && e.lasting,
                            tunnelled = proxy != null,
                            updated = sets.updated
                        )
                        failures[key] = failure
                        // Kept over a restart too: the same megabytes would be read for nothing each time.
                        store.write(key + FAILURE, JSON.encodeToString(Failure.serializer(), failure).encodeToByteArray())
                    }
                }
            }
        }
    }

    private fun failureOf(key: String): Failure? = failures[key] ?: store.read(key + FAILURE)
        ?.let { runCatching { JSON.decodeFromString(Failure.serializer(), it.decodeToString()) }.getOrNull() }

    private fun cutOf(key: String): Cut? {
        val cut = store.read(key + INFO)
            ?.let { runCatching { JSON.decodeFromString(Cut.serializer(), it.decodeToString()) }.getOrNull() }
            ?: return null
        return cut.takeIf { store.size(key + DATA) == it.bytes }
    }

    private suspend fun cut(key: String, sets: ProviderSets, here: Cut?, proxy: SubscriptionFetchProxy?) {
        val items = RouteStep.entries.flatMap { sets.of(it) }
        val pieces = SetItems(sets, store, key, room)
        // The same file is worth another look where there was no room for all that was wanted of it.
        val known = here?.takeUnless { it.isOutgrown }
        try {
            val names = files.asked(sets.namesUrl, items.codes("geosite:"), known?.namesTag, proxy, pieces.names)
            val addresses = files.asked(sets.addressesUrl, items.codes("geoip:"), known?.addressesTag, proxy, pieces.addresses)
            if (known != null && names !is GeoAnswer.Entries && addresses !is GeoAnswer.Entries) {
                // Neither file is another one than it was.
                SetItems.kept { check(store.write(key + INFO, known.copy(cutAt = nowEpochMs(), updated = sets.updated).encoded())) }
                return
            }
            // One file changed: the sets of both go into the one file kept, so both are needed.
            val allNames = names.entries()
                ?: files.asked(sets.namesUrl, items.codes("geosite:"), null, proxy, pieces.names).entries()
            val allAddresses = addresses.entries()
                ?: files.asked(sets.addressesUrl, items.codes("geoip:"), null, proxy, pieces.addresses).entries()
            val built = pieces.write(key + NEW)
            val cut = built.copy(
                cutAt = nowEpochMs(),
                updated = sets.updated,
                namesTag = allNames?.tag,
                addressesTag = allAddresses?.tag,
                roomAge = ROOM_AGE
            )
            SetItems.kept {
                // What describes the file goes last: without it the file is not there.
                store.delete(key + INFO)
                if (!store.move(key + NEW, key + DATA)) {
                    // Something holds the file of before, which is as good as it was.
                    here?.let { store.write(key + INFO, it.encoded()) }
                    error("the file cannot be replaced")
                }
                check(store.write(key + INFO, cut.encoded()))
            }
        } finally {
            pieces.discard()
            store.delete(key + NEW)
        }
    }

    private suspend fun GeoFiles.asked(
        url: String,
        codes: Set<String>,
        tag: String?,
        proxy: SubscriptionFetchProxy?,
        into: GeoRecordSink
    ): GeoAnswer? = if (codes.isEmpty()) null else entries(url, codes, tag, proxy, into)

    private fun GeoAnswer?.entries(): GeoAnswer.Entries? = this as? GeoAnswer.Entries

    private fun List<String>.codes(kind: String): Set<String> =
        filter { it.startsWith(kind) }.mapTo(mutableSetOf()) { it.removePrefix(kind).substringBefore('@').uppercase() }

    private fun Cut.encoded(): ByteArray = JSON.encodeToString(Cut.serializer(), this).encodeToByteArray()

    /** What the file kept for one profile holds, and what it was made of. */
    @Serializable
    internal data class Cut(
        @SerialName("cut_at") val cutAt: Long = 0,
        @SerialName("bytes") val bytes: Long = 0,
        @SerialName("updated") val updated: Long? = null,
        @SerialName("names_tag") val namesTag: String? = null,
        @SerialName("addresses_tag") val addressesTag: String? = null,
        @SerialName("names") val names: Map<RouteStep, Int> = emptyMap(),
        @SerialName("addresses") val addresses: Map<RouteStep, Int> = emptyMap(),
        /** Items of the profile that are in the file, and ones that are not: no such set, or no room for it. */
        @SerialName("carried") val carried: Int = 0,
        @SerialName("missing") val missing: Int = 0,
        /** The missing ones among those that go through the tunnel. */
        @SerialName("missing_tunnel") val missingTunnel: Int = 0,
        /** The [ROOM_AGE] it was made under. */
        @SerialName("room") val roomAge: Int = 1
    ) {
        /** Something found no room in it, and there may be more room now. */
        val isOutgrown: Boolean get() = missing > 0 && roomAge < ROOM_AGE
    }

    /** What stood in the way of a download, and since when. */
    @Serializable
    internal data class Failure(
        @SerialName("at") val at: Long,
        @SerialName("times") val times: Int = 1,
        /** The server answered, with nothing the app can use: another try soon is the same answer. */
        @SerialName("answered") val answered: Boolean = false,
        /** Tried through a tunnel. */
        @SerialName("tunnelled") val tunnelled: Boolean = false,
        /** The profile's `LastUpdated` then: a later one is another file. */
        @SerialName("updated") val updated: Long? = null
    ) {
        /** Whether to leave the files alone at [now]; a tunnel that has come up or gone is another way to a server not reached. */
        fun waits(now: Long, tunnelled: Boolean, updated: Long?): Boolean {
            if (!answered && tunnelled != this.tunnelled) return false
            if ((updated ?: 0) > (this.updated ?: 0)) return false
            val longest = if (answered) RETRY_ANSWERED_MS else RETRY_UNREACHED_MS
            val wait = minOf(RETRY_AFTER_MS shl (times - 1).coerceIn(0, 10), longest)
            return now - at in 0 until wait
        }
    }

    companion object {
        private const val DATA = ".dat"
        /** The next file while it is being written. */
        private const val NEW = ".dat.new"
        private const val INFO = ".json"
        private const val RENEW_AFTER_MS = 7L * 24 * 60 * 60 * 1000
        private const val FAILURE = ".wait"

        /** The first wait after a failure. Each one more doubles it, up to the longest of its kind. */
        private const val RETRY_AFTER_MS = 10L * 60 * 1000
        private const val RETRY_UNREACHED_MS = 60L * 60 * 1000
        private const val RETRY_ANSWERED_MS = 24L * 60 * 60 * 1000

        /**
         * The most names and ranges kept for one profile; an iPhone has less,
         * [SetsRoom.IPHONE]. The largest public site list has 1,774,040 names,
         * and the core takes 4,000,000 held this way in one configuration.
         */
        const val MAX_NAMES = 2_000_000
        const val MAX_ADDRESSES = 300_000

        /**
         * The most keywords and patterns among those names. The core keeps at
         * most 500,000 names of a configuration as text: these, and every kind
         * of name an entry has fewer than 65,536 of, which the three entries
         * of names a profile's file has can bring 393,210 of.
         */
        const val MAX_TEXTS = 80_000

        /** The most patterns among those: the core makes a program of each, 16 KB by its own reckoning. */
        const val MAX_PATTERNS = 2_000

        /** The most the scratch files of one profile take on the disk; the core reads a file of 128 MiB at most. */
        const val MAX_DISK = 120_000_000L

        /** Counts the changes of what a profile has room for; 1 was 300,000 names at most. */
        private const val ROOM_AGE = 2

        private val JSON = Json { ignoreUnknownKeys = true }
    }
}
