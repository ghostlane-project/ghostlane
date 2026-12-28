package org.olcbox.app.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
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
     * picked: that one is connected as it is), and when [active] is the only
     * transport of its exit and is [lastKnownGood].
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
        // Alone in its exit and working last time: there is no other way to it to
        // compare, and a check would only hold the connect up. Forgotten when a
        // session on it fails, and then the next connect looks around.
        if (cores.size == 1 && lastKnownGood == active.storageId) return emptyList()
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
     * the other countries' after them. Lines on an address not asked yet go before
     * all the others, the country's and then the rest's, because one dead or
     * blocked address often carries many lines and could take every place.
     */
    private fun otherLines(active: LocationEntry, all: List<LocationEntry>, withRest: Boolean): List<LocationEntry> {
        val country = TransportGroup.countryOf(TransportGroup.keyOf(active).baseName)
        val exits = TransportGroup.otherExits(active, all).mapNotNull { (key, lines) ->
            val best = TransportSelector.orderCandidates(lines.filter { TransportGroup.dialledHost(it) != null }).firstOrNull()
            best?.let { (country != null && TransportGroup.countryOf(key.baseName) == country) to it }
        }
        val own = exits.filter { it.first }.map { it.second }
        val rest = if (withRest) exits.filterNot { it.first }.map { it.second } else emptyList()

        val asked = TransportGroup.siblings(active, all).mapNotNullTo(mutableSetOf()) { TransportGroup.dialledHost(it) }
        val (newOwn, seenOwn) = TransportGroup.byNewAddress(own, asked)
        val (newRest, seenRest) = TransportGroup.byNewAddress(rest, asked)
        return (newOwn + newRest + seenOwn + seenRest)
            .sortedBy { it.location.transportKind() == TransportKind.Relay }
            .take(MAX_BEYOND)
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
    suspend fun firstThrough(
        transports: List<LocationEntry>,
        asking: suspend (entry: LocationEntry, failed: LocationEntry?) -> Unit,
        ask: suspend (LocationEntry) -> Boolean?
    ): Asked = firstThroughBeyond(transports, emptyList(), { false }, asking, ask)

    /**
     * [firstThrough] of the tapped exit's [own] transports, with the lines
     * [beyond] it asked beside them once it has had its turn: when the last of
     * its own has run [OWN_ALONE_MS] without an answer, or all have failed, and
     * [mayGoBeyond] says so then. A check lasts ten seconds, and waiting every
     * one of them out before looking elsewhere is twenty seconds of nothing.
     *
     * The tapped exit keeps its right of way: it wins whenever it answers before
     * a line beyond, and after one has, what is still running of its own has
     * [OWN_GRACE_MS] more. The lines beyond race by the same rule, share the
     * [MAX_AT_ONCE] places, and are given up together after [BEYOND_LIMIT_MS].
     * [asking] names as failed only a line of the same side as the one asked.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun firstThroughBeyond(
        own: List<LocationEntry>,
        beyond: List<LocationEntry>,
        mayGoBeyond: suspend () -> Boolean,
        asking: suspend (entry: LocationEntry, failed: LocationEntry?) -> Unit,
        ask: suspend (LocationEntry) -> Boolean?
    ): Asked = coroutineScope {
        val events = Channel<Event>(Channel.UNLIMITED)
        val timers = mutableListOf<Job>()
        fun after(ms: Long, event: Event) {
            timers += launch {
                delay(ms)
                events.send(event)
            }
        }

        val far = beyond.toSet()
        val waiting = ArrayDeque(own)
        val running = mutableMapOf<LocationEntry, Job>()
        var starts = 0
        var limited = false
        var ownFailed = 0
        var failedOwn: LocationEntry? = null
        var failedFar: LocationEntry? = null
        var failed: LocationEntry? = null
        // A line beyond that got through while the tapped exit was still being asked.
        var found: LocationEntry? = null
        var looked = far.isEmpty()
        var deciding = false
        var outcome: Asked? = null

        suspend fun askNext() {
            if (running.size >= MAX_AT_ONCE) return
            val entry = waiting.removeFirstOrNull() ?: return
            asking(entry, if (entry in far) failedFar else failedOwn)
            running[entry] = launch {
                val through = try {
                    ask(entry)
                } catch (e: CancellationException) {
                    // One that was not this race's end is an answer too: a
                    // child that ends without a word would be waited for.
                    currentCoroutineContext().ensureActive()
                    false
                }
                events.send(Event.Answer(entry, through))
            }
            after(HEAD_START_MS, Event.HeadStartOver(++starts))
            if (entry === own.lastOrNull() && !looked) after(OWN_ALONE_MS, Event.OwnHadItsTurn)
            if (entry in far && !limited) {
                limited = true
                after(BEYOND_LIMIT_MS, Event.BeyondOver)
            }
        }

        fun lookBeyond() {
            if (looked) return
            looked = true
            deciding = true
            timers += launch {
                // A question that ends without a word would be waited for.
                val allowed = try {
                    mayGoBeyond()
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    false
                } catch (_: Exception) {
                    false
                }
                events.send(Event.MayGoBeyond(allowed))
            }
        }

        fun giveUpBeyond() {
            waiting.removeAll { it in far }
            running.keys.filter { it in far }.forEach { running.remove(it)?.cancel() }
        }

        fun ownStillRunning() = running.keys.any { it !in far }

        askNext()
        while (outcome == null && (running.isNotEmpty() || deciding)) {
            when (val event = events.receive()) {
                is Event.Answer -> {
                    val (entry, through) = event
                    // One given up already may have answered all the same.
                    if (running.remove(entry) == null) continue
                    // A line beyond that cannot be asked says nothing of the
                    // others; for the tapped exit's own, no answer stands.
                    when (if (entry in far) through == true else through) {
                        true -> if (entry in far && ownStillRunning()) {
                            found = entry
                            giveUpBeyond()
                            after(OWN_GRACE_MS, Event.GraceOver)
                        } else {
                            outcome = Asked.Through(entry)
                        }
                        null -> outcome = found?.let { Asked.Through(it) } ?: Asked.CannotAsk
                        false -> {
                            failed = entry
                            if (entry in far) {
                                failedFar = entry
                            } else {
                                failedOwn = entry
                                if (++ownFailed == own.size) lookBeyond()
                            }
                            val winner = found
                            if (winner != null && !ownStillRunning()) outcome = Asked.Through(winner)
                            else askNext()
                        }
                    }
                }
                is Event.HeadStartOver -> if (event.start == starts) askNext()
                Event.OwnHadItsTurn -> lookBeyond()
                is Event.MayGoBeyond -> {
                    deciding = false
                    if (event.allowed) {
                        waiting.addAll(beyond)
                        askNext()
                    }
                }
                Event.BeyondOver -> giveUpBeyond()
                Event.GraceOver -> outcome = found?.let { Asked.Through(it) }
            }
        }
        running.values.forEach { it.cancel() }
        timers.forEach { it.cancel() }
        outcome ?: Asked.NoneThrough(failed)
    }

    /** What the race above waits for. */
    private sealed interface Event {
        data class Answer(val entry: LocationEntry, val through: Boolean?) : Event

        /** The [start]th one asked has had its head start. */
        data class HeadStartOver(val start: Int) : Event
        data object OwnHadItsTurn : Event
        data class MayGoBeyond(val allowed: Boolean) : Event
        data object BeyondOver : Event
        data object GraceOver : Event
    }

    /** How long a transport is asked alone. One that works has answered by then on most networks. */
    const val HEAD_START_MS = 2_500L

    /** The most transports asked at once: each runs a core of its own. */
    const val MAX_AT_ONCE = 3

    /** How long the last of the tapped exit's transports runs before the lines beyond are asked beside it. */
    const val OWN_ALONE_MS = 5_000L

    /** How much longer the tapped exit's checks have once a line beyond got through. */
    const val OWN_GRACE_MS = 1_500L

    /** The most lines asked outside the tapped exit. */
    const val MAX_BEYOND = 8

    /** How long the lines outside the tapped exit are asked for, all together. */
    const val BEYOND_LIMIT_MS = 25_000L
}
