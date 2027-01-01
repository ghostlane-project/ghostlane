package org.olcbox.app.data.sets

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.olcbox.app.crypt.PlatformCrypto
import org.olcbox.app.data.datasource.classicalRules
import org.olcbox.app.data.model.GroupRule
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.ProviderSets
import org.olcbox.app.data.model.RuleSet
import org.olcbox.app.data.model.SetBehavior
import org.olcbox.app.data.repository.SubscriptionFetchProxy
import org.olcbox.app.net.ListAddress
import org.olcbox.app.net.core.SetEntry
import org.olcbox.app.util.nowMillis

/** The engine's converter of Clash rule sets into one geodata file. */
fun interface SetsConverter {
    /** [request] as `xray_sets_convert` takes it; false where no report was written. */
    suspend fun convert(request: String): Boolean
}

/** What of a list's sets and country lists a session can name, and where the core reads them. */
class ListSetsReady(
    val sets: Map<String, SetEntry> = emptyMap(),
    val geo: Map<String, String> = emptyMap(),
    val geodataDir: String? = null
)

/**
 * Keeps what the rules of a list that goes by them name: its `rule-providers`,
 * turned into one file by the engine's converter, and its `geosite:`/`geoip:`
 * entries, cut out of the files it names.
 *
 * A start never waits for this: [ready] says what is here, and what is not is
 * left out of that session and counted by the builder.
 */
class ListSetsKeeper internal constructor(
    private val store: ProviderSetsStore,
    private val converter: SetsConverter,
    private val files: GeoFiles,
    private val fetch: SetFetch,
    private val room: SetsRoom = SetsRoom(),
    private val nowEpochMs: () -> Long = ::nowMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    constructor(store: ProviderSetsStore, converter: SetsConverter, room: SetsRoom = SetsRoom()) :
        this(store, converter, HttpGeoFiles(), HttpSetFetch(), room)

    private val working = Mutex()
    /** Held while the files of a list are put in place and while they are read. */
    private val publishing = Mutex()

    /** What is here for [groups] of the list at [url], handed to the core's folder. */
    suspend fun ready(url: String, groups: ListGroups): ListSetsReady = withContext(dispatcher) {
        publishing.withLock {
            val key = key(url)
            val state = stateOf(key)
            var dir: String? = null
            fun handed(file: String, target: String): Boolean =
                store.handToCore(file, target)?.also { dir = it } != null

            val setsHere = state.converted.values.any { it.names || it.addresses } && handed(key + SETS_DATA, SETS_FILE)
            val sets = buildMap {
                for (set in groups.sets) {
                    val made = state.converted[set.name]?.takeIf { it.source == sourceKey(set) } ?: continue
                    val read = classicalRules(made.rest)
                    put(
                        set.name,
                        SetEntry(
                            names = "$SETS_FILE:${made.code}".takeIf { made.names && setsHere },
                            addresses = "$SETS_FILE:${made.code}-ip".takeIf { made.addresses && setsHere },
                            rest = read.rules,
                            leftOut = read.leftOut + made.dropped,
                            // Only a classical set has lines that say `no-resolve` for themselves.
                            resolve = set.behavior != SetBehavior.CLASSICAL || !made.addresses || made.resolve
                        )
                    )
                }
            }
            val geo = state.geo?.codes.orEmpty()
            val geoHere = geo.isNotEmpty() && handed(key + GEO_DATA, GEO_FILE)
            ListSetsReady(sets, if (geoHere) geo.mapValues { "$GEO_FILE:${it.value}" } else emptyMap(), dir)
        }
    }

    /**
     * Brings what is kept for the list at [url] in line with [groups]: what is
     * not here or is older than the list allows is downloaded, over [proxy] when
     * a tunnel is up. A failure is told to nobody and tried again later.
     */
    suspend fun keep(url: String, groups: ListGroups, proxy: SubscriptionFetchProxy? = null): Unit =
        withContext(dispatcher) {
            working.withLock {
                val key = key(url)
                keepSets(key, groups.sets.take(MAX_SETS), proxy)
                keepGeo(key, groups, proxy)
            }
        }

    /** Takes away what is kept for lists that are not among [urls]. */
    suspend fun retain(urls: Collection<String>): Unit = withContext(dispatcher) {
        working.withLock {
            val kept = urls.mapTo(mutableSetOf()) { key(it) }
            for (name in store.names()) {
                if (MARK in name && name.substringBefore('.') !in kept) store.delete(name)
            }
        }
    }

    // Rule sets

    private suspend fun keepSets(key: String, sets: List<RuleSet>, proxy: SubscriptionFetchProxy?) {
        var state = stateOf(key)
        val wanted = sets.associateBy { sourceKey(it) }
        // The sources of sets the list no longer names go first: their room is wanted.
        for (source in state.sources.keys - wanted.keys) store.delete("$key.$source$SOURCE")
        state = state.copy(sources = state.sources.filterKeys { it in wanted })
        var changed = false
        var onDisk = state.sources.entries.sumOf { (source, _) -> store.size("$key.$source$SOURCE") ?: 0 }
        for ((source, set) in wanted) {
            val file = "$key.$source$SOURCE"
            val had = state.sources[source]
            val size = store.size(file)
            val now = nowEpochMs()
            val every = (if (set.interval > 0) set.interval else DAY_SECONDS).coerceAtLeast(HOUR_SECONDS) * 1000L
            if (size != null && had != null && now - had.at in 0 until every) continue
            if (had?.waits(now, proxy != null) == true) continue
            val limit = minOf(MAX_SOURCE, room.disk - onDisk + (size ?: 0))
            val next = "$file$NEXT"
            try {
                val got = fetch.fetch(set.url, had?.tag?.takeIf { size != null }, proxy, limit) {
                    SetItems.kept { checkNotNull(store.sink(next)) }
                }
                if (got.changed) {
                    SetItems.kept { check(store.move(next, file)) }
                    onDisk += got.size - (size ?: 0)
                    changed = true
                }
                state = state.copy(sources = state.sources + (source to Source(at = now, tag = got.tag ?: had?.tag.takeUnless { got.changed })))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failed = (had ?: Source()).failed(now, e, proxy != null)
                state = state.copy(sources = state.sources + (source to failed))
            } finally {
                store.delete(next)
            }
        }
        val present = wanted.filterKeys { store.size("$key.$it$SOURCE") != null }.entries.toList()
        val made = present.map { "${it.value.name}\n${it.key}" }
        if (changed || made != state.made) {
            state = convert(key, present.map { it.key to it.value }, state) ?: state
        }
        publishing.withLock { save(key, state) }
    }

    /** One file out of all the sources that are here; null where the converter or the disk failed. */
    private suspend fun convert(key: String, sets: List<Pair<String, RuleSet>>, state: State): State? {
        val out = "$key$SETS_DATA$NEXT"
        val report = "$key$REPORT"
        store.delete(out)
        store.delete(report)
        val asked = sets.mapIndexed { at, set -> "SET$at" to set }
        if (asked.isNotEmpty()) {
            val request = request(key, out, report, asked) ?: return null
            val done = try {
                converter.convert(request)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // An engine without the converter must not take the app down.
                false
            }
            if (!done) return null
        }
        val said = store.read(report)?.let { runCatching { JSON.decodeFromString(Report.serializer(), it.decodeToString()) }.getOrNull() }
        store.delete(report)
        if (said == null && asked.isNotEmpty()) return null
        val byCode = said?.sets.orEmpty().associateBy { it.code }
        val converted = asked.mapNotNull { (code, set) ->
            val entry = byCode[code]?.takeIf { it.error == null } ?: return@mapNotNull null
            set.second.name to Converted(
                source = set.first,
                code = code,
                names = entry.names > 0,
                addresses = entry.ranges > 0,
                rest = entry.rest.take(MAX_REST),
                // What the converter or the app had no room for.
                dropped = entry.restDropped + (entry.rest.size - MAX_REST).coerceAtLeast(0),
                resolve = entry.resolve
            )
        }.toMap()
        val next = state.copy(converted = converted, made = sets.map { "${it.second.name}\n${it.first}" })
        return publishing.withLock {
            if (store.size(out) == null) {
                store.delete(key + SETS_DATA)
            } else if (!store.move(out, key + SETS_DATA)) {
                return@withLock null
            }
            save(key, next)
            next
        }
    }

    private fun request(key: String, out: String, report: String, sets: List<Pair<String, Pair<String, RuleSet>>>): String? {
        val outPath = store.path(out) ?: return null
        val reportPath = store.path(report) ?: return null
        val paths = sets.map { (_, set) -> store.path("$key.${set.first}$SOURCE") ?: return null }
        return buildJsonObject {
            put("out", outPath)
            put("report", reportPath)
            // Half of the room for one set.
            for ((field, part) in listOf("setRoom" to 2, "fileRoom" to 1)) {
                putJsonObject(field) {
                    put("unpacked", room.disk / part)
                    put("names", room.names / part)
                    put("ranges", room.addresses / part)
                    put("patterns", room.patterns / part)
                }
            }
            putJsonArray("sets") {
                sets.forEachIndexed { at, (code, set) ->
                    addJsonObject {
                        put("code", code)
                        put("behavior", set.second.behavior.name.lowercase())
                        put("format", set.second.format.name.lowercase())
                        put("file", paths[at])
                    }
                }
            }
        }.toString()
    }

    // `geosite:` and `geoip:` entries

    private suspend fun keepGeo(key: String, groups: ListGroups, proxy: SubscriptionFetchProxy?) {
        val state = stateOf(key)
        val rules = groups.rules + state.converted.values.flatMap { classicalRules(it.rest).rules }
        val sites = rules.flatMap { it.names }.filter { it.startsWith("geosite:") }.distinct()
        // The private ranges are in the config itself.
        val ranges = rules.flatMap { it.addresses }.filter { it.startsWith("geoip:") && it != "geoip:private" }.distinct()
        val asked = (sites + ranges).sorted().take(MAX_GEO)
        val namesUrl = groups.namesUrl ?: ProviderSets.DEFAULT_NAMES_URL
        val addressesUrl = groups.addressesUrl ?: ProviderSets.DEFAULT_ADDRESSES_URL
        if (asked.isEmpty()) {
            if (state.geo != null) {
                publishing.withLock {
                    store.delete(key + GEO_DATA)
                    save(key, state.copy(geo = null))
                }
            }
            return
        }
        val now = nowEpochMs()
        val same = state.geo?.takeIf {
            it.asked == asked && it.namesUrl == namesUrl && it.addressesUrl == addressesUrl && store.size(key + GEO_DATA) != null
        }
        if (same != null && now - same.at in 0 until RENEW_GEO_MS) return
        if (state.geoWait?.waits(now, proxy != null) == true) return
        val cut = GeoItems(key, asked, rules)
        try {
            val names = cut.asked(namesUrl, "geosite:", same?.namesTag, proxy, cut.names)
            val addresses = cut.asked(addressesUrl, "geoip:", same?.addressesTag, proxy, cut.addresses)
            if (same != null && names !is GeoAnswer.Entries && addresses !is GeoAnswer.Entries) {
                publishing.withLock { save(key, stateOf(key).copy(geo = same.copy(at = now), geoWait = null)) }
                return
            }
            // One file changed: the entries of both go into the one file kept, so both are needed.
            val allNames = names as? GeoAnswer.Entries ?: cut.asked(namesUrl, "geosite:", null, proxy, cut.names) as? GeoAnswer.Entries
            val allAddresses = addresses as? GeoAnswer.Entries
                ?: cut.asked(addressesUrl, "geoip:", null, proxy, cut.addresses) as? GeoAnswer.Entries
            val next = "$key$GEO_DATA$NEXT"
            val codes = cut.write(next)
            publishing.withLock {
                if (codes.isEmpty()) store.delete(key + GEO_DATA) else SetItems.kept { check(store.move(next, key + GEO_DATA)) }
                val geo = Geo(namesUrl, addressesUrl, asked, allNames?.tag, allAddresses?.tag, now, codes)
                save(key, stateOf(key).copy(geo = geo, geoWait = null))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            publishing.withLock {
                save(key, stateOf(key).copy(geoWait = (state.geoWait ?: Source()).failed(now, e, proxy != null)))
            }
        } finally {
            cut.discard()
        }
    }

    /** The records of the entries [asked] while they come, each in a scratch file of its own. */
    private inner class GeoItems(private val key: String, asked: List<String>, private val rules: List<GroupRule>) {
        private inner class Item(at: Int, val entry: String) {
            val address = entry.startsWith("geoip:")
            val code = if (address) "C$at-IP" else "C$at"
            val scratch = "$key.$at$PART"
            val names = if (address) null else NameRecords(entry.substringAfter(':').split('@').drop(1))
            // Straight out, a range that is much of the network would leave little of a tunnel.
            val ranges = if (address) {
                AddressRecords(narrow = rules.any { entry in it.addresses && it.to is GroupTarget.Direct })
            } else {
                null
            }
            val waiting = ProtoWriter(256)
            var count = 0
            var written = 0L
            var over = false
        }

        private val items = asked.mapIndexed { at, entry -> Item(at, entry) }
        private var namesTaken = 0
        private var rangesTaken = 0

        private fun file(item: Item) = item.entry.substringAfter(':').substringBefore('@').uppercase()

        suspend fun asked(
            url: String,
            kind: String,
            tag: String?,
            proxy: SubscriptionFetchProxy?,
            into: GeoRecordSink
        ): GeoAnswer? {
            val codes = items.filter { it.entry.startsWith(kind) }.mapTo(mutableSetOf()) { file(it) }
            return if (codes.isEmpty()) null else files.entries(url, codes, tag, proxy, into)
        }

        val names: GeoRecordSink = sink(items.filter { !it.address })
        val addresses: GeoRecordSink = sink(items.filter { it.address })

        private fun sink(those: List<Item>) = object : GeoRecordSink {
            private val byCode = those.groupBy { file(it) }

            override fun record(code: String, bytes: ByteArray, from: Int, to: Int) {
                for (item in byCode[code] ?: return) take(item, bytes, from, to)
            }

            override fun reversed(code: String) {
                byCode[code]?.forEach { it.over = true }
            }

            override fun broken(code: String) {
                byCode[code]?.forEach { it.over = true }
            }
        }

        private fun take(item: Item, bytes: ByteArray, from: Int, to: Int) {
            if (item.over) return
            val taken = item.names?.take(bytes, from, to, item.waiting)
                ?: item.ranges?.take(bytes, from, to, item.waiting)
                ?: false
            if (!taken) return
            item.count++
            // No room for all of an entry: none of it, as a part of a list is another list.
            if (if (item.address) ++rangesTaken > room.addresses else ++namesTaken > room.names) item.over = true
            if (item.waiting.length >= WAITING) flush(item)
        }

        private fun flush(item: Item) {
            val length = item.waiting.length
            if (length == 0) return
            SetItems.kept {
                checkNotNull(store.sink(item.scratch, append = item.written > 0)).buffered().use { item.waiting.drain(it) }
            }
            item.written += length
        }

        /** Writes the entries that have something to [target]; their codes by the entry as a rule writes it. */
        fun write(target: String): Map<String, String> {
            val full = items.filter { !it.over && it.count > 0 }
            for (item in full) flush(item)
            if (full.isEmpty()) return emptyMap()
            SetItems.kept {
                checkNotNull(store.sink(target)).buffered().use { out ->
                    for (item in full) {
                        val name = item.code.encodeToByteArray()
                        val head = ProtoWriter(name.size + 8).apply { field(1, name, 0, name.size) }.bytes()
                        ProtoWriter(16).apply { head(1, (head.size + item.written).toInt()) }.drain(out)
                        out.write(head)
                        checkNotNull(store.source(item.scratch)).buffered().use { out.transferFrom(it) }
                    }
                }
            }
            return full.associate { it.entry to it.code }
        }

        fun discard() {
            for (item in items) store.delete(item.scratch)
            store.delete("$key$GEO_DATA$NEXT")
        }
    }

    // What is kept

    private fun stateOf(key: String): State = store.read(key + STATE)
        ?.let { runCatching { JSON.decodeFromString(State.serializer(), it.decodeToString()) }.getOrNull() }
        ?: State()

    private fun save(key: String, state: State) {
        store.write(key + STATE, JSON.encodeToString(State.serializer(), state).encodeToByteArray())
    }

    private fun key(url: String): String = hash(ListAddress.of(url.trim()).address, 16)

    private fun sourceKey(set: RuleSet): String = hash("${set.url}\n${set.behavior}\n${set.format}", 8)

    private fun hash(text: String, bytes: Int): String =
        PlatformCrypto.sha256(text.encodeToByteArray()).take(bytes)
            .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    @Serializable
    private data class State(
        val sources: Map<String, Source> = emptyMap(),
        /** By the set's name. */
        val converted: Map<String, Converted> = emptyMap(),
        /** The sets the converted file was made of. */
        val made: List<String> = emptyList(),
        val geo: Geo? = null,
        val geoWait: Source? = null
    )

    /** A file of the list's: when it was last asked for, and what stands in the way. */
    @Serializable
    private data class Source(
        val at: Long = 0,
        val tag: String? = null,
        val failedAt: Long = 0,
        val times: Int = 0,
        val answered: Boolean = false,
        val tunnelled: Boolean = false
    ) {
        fun failed(now: Long, e: Exception, tunnelled: Boolean) = copy(
            failedAt = now,
            times = times + 1,
            answered = e is GeoFileException && e.lasting,
            tunnelled = tunnelled
        )

        /** As the providers' sets wait: ten minutes, then twice that, up to an hour or a day. */
        fun waits(now: Long, tunnelled: Boolean): Boolean {
            if (times == 0) return false
            if (!answered && tunnelled != this.tunnelled) return false
            val longest = if (answered) DAY_SECONDS * 1000L else HOUR_SECONDS * 1000L
            return now - failedAt in 0 until minOf(RETRY_AFTER_MS shl (times - 1).coerceIn(0, 10), longest)
        }
    }

    @Serializable
    private data class Converted(
        val source: String,
        val code: String,
        val names: Boolean,
        val addresses: Boolean,
        val rest: List<String> = emptyList(),
        val resolve: Boolean = true,
        val dropped: Int = 0
    )

    @Serializable
    private data class Geo(
        val namesUrl: String,
        val addressesUrl: String,
        val asked: List<String>,
        val namesTag: String?,
        val addressesTag: String?,
        val at: Long,
        val codes: Map<String, String>
    )

    /** The converter's report. */
    @Serializable
    private data class Report(val sets: List<SetReport> = emptyList())

    @Serializable
    private data class SetReport(
        val code: String,
        val names: Int = 0,
        val ranges: Int = 0,
        val rest: List<String> = emptyList(),
        val restDropped: Int = 0,
        val resolve: Boolean = false,
        val error: String? = null
    )

    companion object {
        /** What marks the files of this keeper: the keeper of providers' sets leaves them alone. */
        const val MARK = ".lsets"

        /** The two files as the core's folder and a rule name them. */
        const val SETS_FILE = "list-sets.dat"
        const val GEO_FILE = "list-geo.dat"

        const val MAX_SETS = 64
        const val MAX_SOURCE = 20L * 1024 * 1024

        private const val MAX_GEO = 200
        private const val MAX_REST = 2_000
        private const val SOURCE = "$MARK.source"
        private const val SETS_DATA = "$MARK.sets"
        private const val GEO_DATA = "$MARK.geo"
        private const val REPORT = "$MARK.report"
        private const val STATE = "$MARK.json"
        private const val PART = "$MARK.part"
        private const val NEXT = ".new"
        private const val HOUR_SECONDS = 60 * 60
        private const val DAY_SECONDS = 24 * HOUR_SECONDS
        private const val RETRY_AFTER_MS = 10L * 60 * 1000
        private const val RENEW_GEO_MS = 7L * DAY_SECONDS * 1000
        private const val WAITING = 16 * 1024

        private val JSON = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
    }
}
