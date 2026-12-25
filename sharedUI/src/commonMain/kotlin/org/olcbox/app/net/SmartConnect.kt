package org.olcbox.app.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import org.olcbox.app.data.model.LocationEntry

/**
 * What smart connect tries, in order, when the user connects an exit that a
 * subscription publishes over several transports (see
 * docs/superpowers/specs/2026-09-25-smart-connect-design.md). Pure: the probing
 * and the connecting are the caller's.
 */
object SmartConnect {

    sealed interface Step {
        val entry: LocationEntry

        /** Outside the tapped exit and its country's room: asked only when those gave nothing. */
        val beyond: Boolean

        /** A core transport: probed through its own core before anything is connected. */
        data class Probe(override val entry: LocationEntry, override val beyond: Boolean = false) : Step

        /** An olcRTC room: joining takes seconds and is itself the test, so it is connected. */
        data class Connect(override val entry: LocationEntry, override val beyond: Boolean = false) : Step
    }

    /** Where the group's last winner is remembered: one key per exit of a subscription. */
    fun groupKey(active: LocationEntry): String {
        val key = TransportGroup.keyOf(active)
        return "${key.subscriptionUrl.orEmpty()}\n${key.baseName}"
    }

    /**
     * The steps for connecting [active], best first; empty when there is nothing to
     * choose between (a lone line, or an olcRTC room or a SOCKS5 proxy the user
     * picked: that one is connected as it is).
     *
     * Normal order: the group's last winner, then the row the user picked, then the
     * other transports Reality → Hysteria2 → gRPC → XHTTP → TLS; then, beyond the
     * tapped exit ([otherLines]), the country's other exits; then olcRTC of the
     * same country as the subscription lists it. When the country has no room (or
     * the name says no country) the rest of the list follows the country's exits,
     * and after them a room of any country.
     *
     * In [whitelist] mode, when only domestic addresses answer, no core can get
     * out: olcRTC goes first (a last winner that is olcRTC first of all), the
     * country's and then any, and the cores follow, in case the check was wrong.
     * See docs/superpowers/specs/2026-12-25-first-connect-design.md.
     */
    fun plan(
        active: LocationEntry,
        all: List<LocationEntry>,
        lastKnownGood: String? = null,
        whitelist: Boolean = false
    ): List<Step> {
        if (active.location.kind == LocationKind.Olcrtc || active.location.kind == LocationKind.Socks) return emptyList()
        val cores = TransportSelector.orderCandidates(TransportGroup.siblings(active, all))
        val rooms = TransportGroup.olcrtcFallbacks(active, all)
        val others = otherLines(active, all, withRest = rooms.isEmpty())
        val anyRooms = if (rooms.isEmpty()) TransportGroup.listRooms(active, all) else emptyList()
        if (cores.size + rooms.size + others.size + anyRooms.size <= 1) return emptyList()

        val winner = (cores + rooms).firstOrNull { it.storageId == lastKnownGood }
        val coreSteps = buildList {
            if (!whitelist && winner != null && winner in cores) add(winner)
            if (active in cores) add(active)
            addAll(cores)
        }.distinctBy { it.storageId }.map { Step.Probe(it) } + others.map { Step.Probe(it, beyond = true) }
        val roomSteps = buildList {
            if (winner != null && winner in rooms) add(winner)
            addAll(rooms)
        }.distinctBy { it.storageId }.map { Step.Connect(it) } + anyRooms.map { Step.Connect(it, beyond = true) }
        return if (whitelist) roomSteps + coreSteps else coreSteps + roomSteps
    }

    /**
     * The lines asked outside [active]'s exit: one per exit of the same list, its
     * best transport, at most [MAX_BEYOND]. The country's exits first and, [withRest],
     * the other countries' after them; within each, lines on an address not asked
     * yet go first, because one dead or blocked address often carries many lines.
     */
    private fun otherLines(active: LocationEntry, all: List<LocationEntry>, withRest: Boolean): List<LocationEntry> {
        val country = TransportGroup.countryOf(TransportGroup.keyOf(active).baseName)
        val exits = TransportGroup.otherExits(active, all).mapNotNull { (key, lines) ->
            val best = TransportSelector.orderCandidates(lines.filter { hostOf(it) != null }).firstOrNull()
            best?.let { (country != null && TransportGroup.countryOf(key.baseName) == country) to it }
        }
        val own = exits.filter { it.first }.map { it.second }
        val rest = if (withRest) exits.filterNot { it.first }.map { it.second } else emptyList()

        val asked = TransportGroup.siblings(active, all).mapNotNullTo(mutableSetOf()) { hostOf(it) }
        fun newAddressesFirst(lines: List<LocationEntry>): List<LocationEntry> {
            val (fresh, seen) = lines.partition { asked.add(hostOf(it).orEmpty()) }
            return fresh + seen
        }
        return (newAddressesFirst(own) + newAddressesFirst(rest)).take(MAX_BEYOND)
    }

    /**
     * The server a line dials, or null where there is none to ask: a link that
     * does not parse, or a loopback, unspecified or empty address, which lists
     * use for a line that only shows a text.
     */
    private fun hostOf(line: LocationEntry): String? {
        val host = line.location.rawLink?.let { LinkParser.parse(it) }?.host
            ?.trim()?.removePrefix("[")?.removeSuffix("]")?.removeSuffix(".")?.lowercase()
            ?: return null
        val nowhere = host.isEmpty() || host == "localhost" || host == "0.0.0.0" ||
            (host.startsWith("127.") && host.all { it.isDigit() || it == '.' }) ||
            // `::` and `::1`, however many of their zeros are written out.
            (':' in host && host.filterNot { it == ':' || it == '0' }.let { it == "" || it == "1" })
        return host.takeUnless { nowhere }
    }

    /** What came of asking a server's transports. */
    sealed interface Asked {
        data class Through(val entry: LocationEntry) : Asked

        /** None got through; [last] is the one that failed last, null when there was none to ask. */
        data class NoneThrough(val last: LocationEntry?) : Asked

        /** This platform cannot ask. */
        data object CannotAsk : Asked
    }

    /**
     * The first of [transports] that gets through. They are asked in their
     * order: the next one when one before it failed, or beside it once that one
     * has had [HEAD_START_MS] to itself, up to [MAX_AT_ONCE] at a time. A
     * blocked transport says nothing until the check gives up on it, and the
     * wait for that used to be the wait for a connection. The others are
     * cancelled when one gets through.
     *
     * [asking] is told of each before it is asked, with the last one that
     * failed; [ask] answers null where the platform cannot.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun firstThrough(
        transports: List<LocationEntry>,
        asking: suspend (entry: LocationEntry, failed: LocationEntry?) -> Unit,
        ask: suspend (LocationEntry) -> Boolean?
    ): Asked = coroutineScope {
        val answers = Channel<Pair<LocationEntry, Boolean?>>(Channel.UNLIMITED)
        val waiting = ArrayDeque(transports)
        val running = mutableMapOf<LocationEntry, Job>()
        var failed: LocationEntry? = null

        suspend fun askNext() {
            val entry = waiting.removeFirstOrNull() ?: return
            asking(entry, failed)
            running[entry] = launch {
                val through = try {
                    ask(entry)
                } catch (e: CancellationException) {
                    // One that was not this race's end is an answer too: a
                    // child that ends without a word would be waited for.
                    currentCoroutineContext().ensureActive()
                    false
                }
                answers.send(entry to through)
            }
        }

        askNext()
        var outcome: Asked? = null
        while (outcome == null && running.isNotEmpty()) {
            val answer = select<Pair<LocationEntry, Boolean?>?> {
                answers.onReceive { it }
                if (waiting.isNotEmpty() && running.size < MAX_AT_ONCE) onTimeout(HEAD_START_MS) { null }
            }
            if (answer == null) {
                askNext()
                continue
            }
            val (entry, through) = answer
            running.remove(entry)
            when (through) {
                true -> outcome = Asked.Through(entry)
                null -> outcome = Asked.CannotAsk
                false -> {
                    failed = entry
                    askNext()
                }
            }
        }
        running.values.forEach { it.cancel() }
        outcome ?: Asked.NoneThrough(failed)
    }

    /** How long a transport is asked alone. One that works has answered by then on most networks. */
    const val HEAD_START_MS = 2_500L

    /** The most transports asked at once: each runs a core of its own. */
    const val MAX_AT_ONCE = 3

    /** The most lines asked outside the tapped exit. */
    const val MAX_BEYOND = 8

    /** How long the lines outside the tapped exit are asked for, all together. */
    const val BEYOND_LIMIT_MS = 25_000L
}
