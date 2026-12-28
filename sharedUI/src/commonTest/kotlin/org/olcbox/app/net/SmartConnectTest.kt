package org.olcbox.app.net

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/**
 * Smart connect's plan and its two checks. Names are the coordinator's own:
 * core lines `US via RU | price`, `… · Hysteria2`, `… · XHTTP`; olcRTC lines by
 * country, `US · olcRTC`, `US · olcRTC · WB`.
 */
class SmartConnectTest {
    private val sub = "https://proofkit.org/sub/aaa"
    private val flagDe = "\uD83C\uDDE9\uD83C\uDDEA"
    private val flagNl = "\uD83C\uDDF3\uD83C\uDDF1"

    private fun reality(name: String, id: String, url: String = sub) = entry(
        id, name, LocationKind.Vless, url,
        "vless://d67b1637-4fee-4e0d-bc96-000000000000@1.2.3.4:443?type=tcp&security=reality&sni=www.zoom.us" +
            "&fp=chrome&pbk=abc&sid=14090023&flow=xtls-rprx-vision#$name"
    )

    private fun xhttp(name: String, id: String) = entry(
        id, name, LocationKind.Vless, sub,
        "vless://d67b1637-4fee-4e0d-bc96-000000000000@1.2.3.4:40023?type=xhttp&security=reality&encryption=none" +
            "&pbk=abc&sid=14090023&fp=chrome&sni=www.zoom.us&path=%2Fxhttp&host=www.zoom.us&mode=packet-up#$name"
    )

    private fun hy2(name: String, id: String) = entry(
        id, name, LocationKind.Hysteria2, sub,
        "hysteria2://pass@1.2.3.4:30023?sni=www.zoom.us&obfs=salamander&obfs-password=secret&insecure=0#$name"
    )

    private fun socks(name: String, id: String) = entry(id, name, LocationKind.Socks, sub, "socks5://1.2.3.4:1080#$name")

    /** A SOCKS5 proxy is not encrypted: it is connected when it is picked, and nobody is moved to it. */
    @Test fun aSocks5ProxyIsNeverChosenForTheUser() {
        val proxy = socks("US via RU | 0.1320TON/GB · SOCKS5", "us-socks")
        val all = listOf(proxy, usReality, usHy2, deReality)
        assertEquals(emptyList(), SmartConnect.plan(proxy, all))
        assertFalse(SmartConnect.plan(usReality, all, lastKnownGood = proxy.storageId).any { it.entry == proxy })
        assertFalse(SessionFailover.candidates(usReality, all, lastKnownGood = proxy.storageId).any { it.entry == proxy })
    }

    private fun room(
        name: String,
        id: String,
        url: String = sub,
        provider: String = LocationConfig.DEFAULT_BYPASS_PROVIDER
    ) = LocationEntry.from(
        storageId = id,
        location = LocationConfig(name = name, id = "room-$id", key = "k".repeat(64), bypassProvider = provider),
        subscriptionUrl = url
    )

    private fun entry(id: String, name: String, kind: LocationKind, url: String, link: String) = LocationEntry.from(
        storageId = id,
        location = LocationConfig(name = name, id = "x", kind = kind, rawLink = link),
        subscriptionUrl = url
    )

    private val usReality = reality("US via RU | 0.1320TON/GB", "us-reality")
    private val usHy2 = hy2("US via RU | 0.1320TON/GB · Hysteria2", "us-hy2")
    private val usXhttp = xhttp("US via RU | 0.1320TON/GB · XHTTP", "us-xhttp")
    private val usRoom = room("US · olcRTC", "us-room")
    private val usWb = room("US · olcRTC · WB", "us-wb")
    private val deReality = reality("DE Direct | 0.0720TON/GB", "de-reality")
    private val deRoom = room("DE · olcRTC", "de-room")
    private val jpReality = reality("JP via RU | 0.1200TON/GB", "jp-reality")
    private val otherSubRoom = room("US · olcRTC", "us-room-other", url = "https://other.example/sub")

    private val all = listOf(usReality, usHy2, usXhttp, usRoom, usWb, deReality, deRoom, jpReality, otherSubRoom)

    private fun List<SmartConnect.Step>.shape() = map {
        (if (it is SmartConnect.Step.Probe) "probe " else "connect ") + it.entry.storageId
    }

    @Test fun theCountryIsTheNamesLeadingCode() {
        assertEquals("US", TransportGroup.countryOf("US via RU | 0.1320TON/GB"))
        assertEquals("DE", TransportGroup.countryOf("DE Direct | 0.0720TON/GB"))
        assertEquals("DE", TransportGroup.countryOf("DE · olcRTC · WB"))
        assertEquals("NL", TransportGroup.countryOf("NL|0.1TON/GB"))
        assertNull(TransportGroup.countryOf("Germany"))
        assertNull(TransportGroup.countryOf("us via RU"))
        assertNull(TransportGroup.countryOf(""))
    }

    // Most lists say the country with a flag and no letters.
    @Test fun theCountryIsAlsoReadFromAFlagAnywhereInTheName() {
        assertEquals("DE", TransportGroup.countryOf("$flagDe Frankfurt"))
        assertEquals("DE", TransportGroup.countryOf("Frankfurt $flagDe | 3x"))
        assertEquals("US", TransportGroup.countryOf("US via $flagDe"), "the letters win")
        assertEquals("US", TransportGroup.countryOf("US $flagNl \u2192 $flagDe"), "the letters win over a route")
        assertNull(TransportGroup.countryOf("\uD83D\uDE80 Fast"))
        assertNull(TransportGroup.countryOf("\uD83C\uDDE9 half a flag \uD83C\uDDEA"))
    }

    // Two flags are a route, and which end of it is the country cannot be told.
    @Test fun twoDifferentFlagsSayNoCountry() {
        assertNull(TransportGroup.countryOf("$flagNl \u2192 $flagDe"))
        assertNull(TransportGroup.countryOf("\u26A1$flagNl$flagDe"))
        assertNull(TransportGroup.countryOf("$flagDe $flagDe $flagNl"))
        assertEquals("DE", TransportGroup.countryOf("$flagDe Frankfurt $flagDe"), "one flag twice is that country")
    }

    // Neither is a country a session could stay inside.
    @Test fun theFlagsOfTheEuropeanUnionAndTheUnitedNationsAreNoCountry() {
        assertNull(TransportGroup.countryOf("\uD83C\uDDEA\uD83C\uDDFA Fast"))
        assertNull(TransportGroup.countryOf("\uD83C\uDDFA\uD83C\uDDF3 Fast"))
        assertNull(TransportGroup.countryOf("$flagDe \u2192 \uD83C\uDDEA\uD83C\uDDFA"), "still a route")
        assertEquals("EU", TransportGroup.countryOf("EU Direct"), "the letters stay as they are")
    }

    // A list named with flags gets what one named with letters gets.
    @Test fun aListNamedWithFlagsHasItsCountrysRoomsAndExits() {
        val first = reality("$flagDe Frankfurt", "a")
        val second = reality("$flagDe Berlin", "b")
        val other = reality("$flagNl Amsterdam", "c")
        val de = room("$flagDe Room", "d")
        val list = listOf(first, second, other, de)
        assertEquals(listOf("d"), TransportGroup.olcrtcFallbacks(first, list).map { it.storageId })
        assertEquals(listOf("b"), TransportGroup.sameCountryExits(first, list).map { it.storageId })
    }

    // The same country, the same subscription, in the order it lists them.
    @Test fun olcrtcFallbacksAreTheSameCountrysRoomsOnly() {
        assertEquals(listOf("us-room", "us-wb"), TransportGroup.olcrtcFallbacks(usReality, all).map { it.storageId })
        assertEquals(listOf("de-room"), TransportGroup.olcrtcFallbacks(deReality, all).map { it.storageId })
        assertEquals(emptyList(), TransportGroup.olcrtcFallbacks(jpReality, all))
        assertEquals(emptyList(), TransportGroup.olcrtcFallbacks(usRoom, all))
    }

    // Connected last, such a room is refused, and the one after it is never reached.
    @Test fun aRoomThisAppCannotJoinIsNoLastResort() {
        val telemost = room("US · olcRTC", "us-telemost", provider = LocationConfig.PROVIDER_TELEMOST)
        val newer = room("US · olcRTC · New", "us-newer", provider = "a-carrier-of-a-newer-app")
        val withRefused = listOf(usReality, usHy2, telemost, newer, usWb)
        assertEquals(listOf("us-wb"), TransportGroup.olcrtcFallbacks(usReality, withRefused).map { it.storageId })
        assertEquals("connect us-wb", SmartConnect.plan(usReality, withRefused, whitelist = true).shape().first())
        assertEquals(emptyList(), TransportGroup.otherRooms(usWb, withRefused))
        assertEquals(listOf("us-room"), TransportGroup.otherRooms(usWb, withRefused + usRoom).map { it.storageId })
    }

    @Test fun normallyTheCoresComeFirstAndTheSameCountrysOlcrtcLast() {
        assertEquals(
            listOf("probe us-reality", "probe us-hy2", "probe us-xhttp", "connect us-room", "connect us-wb"),
            SmartConnect.plan(usReality, all).shape()
        )
    }

    @Test fun theRowTheUserPickedIsTriedFirst() {
        assertEquals(
            listOf("probe us-xhttp", "probe us-reality", "probe us-hy2", "connect us-room", "connect us-wb"),
            SmartConnect.plan(usXhttp, all).shape()
        )
    }

    @Test fun theGroupsLastWinnerLeadsEvenTheUsersRow() {
        assertEquals(
            listOf("probe us-hy2", "probe us-reality", "probe us-xhttp", "connect us-room", "connect us-wb"),
            SmartConnect.plan(usReality, all, lastKnownGood = "us-hy2").shape()
        )
    }

    @Test fun inWhitelistModeOlcrtcLeadsAndTheCoresStillFollow() {
        assertEquals(
            listOf("connect us-room", "connect us-wb", "probe us-reality", "probe us-hy2", "probe us-xhttp"),
            SmartConnect.plan(usReality, all, whitelist = true).shape()
        )
        assertEquals(
            listOf("connect us-wb", "connect us-room", "probe us-reality", "probe us-hy2", "probe us-xhttp"),
            SmartConnect.plan(usReality, all, lastKnownGood = "us-wb", whitelist = true).shape()
        )
    }

    // One fallback to the slowest path must not keep the user there once the
    // cores get through again: outside whitelist mode an olcRTC winner waits.
    @Test fun anOlcrtcWinnerLeadsOnlyInWhitelistMode() {
        assertEquals(
            listOf("probe us-reality", "probe us-hy2", "probe us-xhttp", "connect us-wb", "connect us-room"),
            SmartConnect.plan(usReality, all, lastKnownGood = "us-wb").shape()
        )
    }

    // ---- beyond the tapped exit ----------------------------------------------

    /** A core line on an address of its own. */
    private fun at(host: String, name: String, id: String, url: String = sub) = entry(
        id, name, LocationKind.Vless, url,
        "vless://d67b1637-4fee-4e0d-bc96-000000000000@$host:443?type=tcp&security=reality&sni=www.zoom.us" +
            "&fp=chrome&pbk=abc&sid=14090023&flow=xtls-rprx-vision#line"
    )

    /** The shape, with the steps outside the tapped exit marked. */
    private fun List<SmartConnect.Step>.marked() = map {
        val far = if (it.beyond) "far " else ""
        far + (if (it is SmartConnect.Step.Probe) "probe " else "connect ") + it.entry.storageId
    }

    private val de1 = at("10.0.0.1", "DE one", "de1")
    private val nl1 = at("10.0.0.2", "NL one", "nl1")
    private val de2 = at("10.0.0.3", "DE two", "de2")
    private val de2Hy = hy2("DE two · Hysteria2", "de2-hy")
    private val fr1 = at("10.0.0.4", "FR one", "fr1")
    private val frRoom = room("FR · olcRTC", "fr-room")
    private val nlRoom = room("NL · olcRTC", "nl-room")

    @Test fun theCountrysOtherExitsFollowTheTappedOnesAndThenItsRoom() {
        val list = listOf(nl1, de2Hy, de1, de2, frRoom, deRoom)
        // One line per exit, its best transport, and no other country while this one has a room.
        assertEquals(
            listOf("probe de1", "far probe de2", "connect de-room"),
            SmartConnect.plan(de1, list).marked()
        )
        assertEquals(
            listOf("connect de-room", "probe de1", "far probe de2"),
            SmartConnect.plan(de1, list, whitelist = true).marked()
        )
    }

    @Test fun aCountryWithNoRoomGoesOnToTheRestOfTheListAndThenAnyRoom() {
        val list = listOf(nl1, frRoom, de1, fr1, de2, nlRoom)
        assertEquals(
            listOf("probe de1", "far probe de2", "far probe nl1", "far probe fr1", "far connect fr-room", "far connect nl-room"),
            SmartConnect.plan(de1, list).marked()
        )
        assertEquals(
            listOf("far connect fr-room", "far connect nl-room", "probe de1", "far probe de2", "far probe nl1", "far probe fr1"),
            SmartConnect.plan(de1, list, whitelist = true).marked()
        )
    }

    @Test fun aLineThatSaysNoCountryGoesOnToTheRestOfItsList() {
        val mine = at("10.0.0.9", "Fast one", "fast")
        assertEquals(
            listOf("probe fast", "far probe nl1", "far probe de1", "far connect de-room"),
            SmartConnect.plan(mine, listOf(nl1, mine, deRoom, de1)).marked()
        )
    }

    // One dead address carries many lines: an exit on another one is the better question.
    @Test fun linesOnAddressesNotAskedYetGoFirst() {
        val same = at("10.0.0.1", "DE same", "same")
        val twin = at("10.0.0.3", "DE twin", "twin")
        assertEquals(
            listOf("probe de1", "far probe de2", "far probe same", "far probe twin"),
            SmartConnect.plan(de1, listOf(de1, same, de2, twin, deRoom)).marked().dropLast(1)
        )
    }

    // Many lists name each protocol of a server as a line of its own: the places
    // go to addresses not asked yet, whatever their country, before a dead one again.
    @Test fun anotherCountrysAddressComesBeforeTheDeadOneAgain() {
        val sameServer = (1..9).map { at("10.0.0.1", "DE $it", "same$it") }
        val deElsewhere = at("10.0.0.7", "DE elsewhere", "de7")
        val plan = SmartConnect.plan(de1, listOf(de1) + sameServer + deElsewhere + nl1)
        assertEquals(
            listOf("de7", "nl1") + (1..6).map { "same$it" },
            plan.filter { it.beyond }.map { it.entry.storageId }
        )
    }

    // A check each connect would pay for a line that has no other way to it anyway.
    @Test fun aLineAloneInItsExitThatWorkedLastTimeIsConnectedAtOnce() {
        val list = listOf(de1, de2, nl1)
        assertEquals(emptyList(), SmartConnect.plan(de1, list, lastKnownGood = "de1"))
        assertTrue(SmartConnect.plan(de1, list, lastKnownGood = "de2").isNotEmpty())
        assertTrue(SmartConnect.plan(de1, list).isNotEmpty())
        assertTrue(SmartConnect.plan(usReality, all, lastKnownGood = "us-reality").isNotEmpty(), "it has other transports")
    }

    @Test fun atMostEightExitsAreAskedOutsideTheTappedOne() {
        val others = (1..12).map { at("10.1.0.$it", "DE $it", "x$it") }
        val plan = SmartConnect.plan(de1, listOf(de1) + others)
        assertEquals((1..SmartConnect.MAX_BEYOND).map { "x$it" }, plan.filter { it.beyond }.map { it.entry.storageId })
        assertEquals(8, SmartConnect.MAX_BEYOND)
    }

    @Test fun whatIsNeverAsked() {
        val elsewhere = at("10.0.0.5", "DE elsewhere", "elsewhere", url = "https://other.example/sub")
        val proxy = socks("DE proxy", "proxy")
        val texts = listOf("127.0.0.1", "127.8.8.8", "localhost", "0.0.0.0", "[::1]", "[::]")
            .mapIndexed { i, host -> at(host, "DE text $i", "text$i") }
        val empty = entry("empty", "DE empty", LocationKind.Vless, sub, "vless://nobody")
        val list = listOf(de1, elsewhere, proxy, empty, otherSubRoom) + texts
        assertEquals(emptyList(), SmartConnect.plan(de1, list))
        // A line added by hand is in no list: nothing to go on with.
        val byHand = LocationEntry.from("hand", de1.location, subscriptionUrl = null)
        assertEquals(emptyList(), SmartConnect.plan(byHand, listOf(byHand, LocationEntry.from("hand2", de2.location, null))))
    }

    @Test fun nothingToChooseBetweenIsNoPlan() {
        assertEquals(emptyList(), SmartConnect.plan(usRoom, all), "a room the user picked is connected as it is")
        assertEquals(emptyList(), SmartConnect.plan(jpReality, listOf(jpReality)), "a list of one line")
        assertEquals(listOf("probe de-reality", "connect de-room"), SmartConnect.plan(deReality, all).shape())
    }

    @Test fun theGroupKeyIsTheSubscriptionAndTheExit() {
        assertEquals(SmartConnect.groupKey(usReality), SmartConnect.groupKey(usXhttp))
        assertTrue(SmartConnect.groupKey(usReality) != SmartConnect.groupKey(jpReality))
    }

    // ---- the order they are asked in, on the test's own clock --------------

    /** What a transport answers, and after how long. */
    private class Answer(val afterMs: Long, val through: Boolean?)

    private class Run(val asked: SmartConnect.Asked, val starts: List<Pair<String, Long>>, val cancelled: List<String>, val tookMs: Long)

    private suspend fun TestScope.asked(vararg answers: Pair<LocationEntry, Answer>): Run {
        val starts = mutableListOf<Pair<String, Long>>()
        val cancelled = mutableListOf<String>()
        val asked = SmartConnect.firstThrough(
            answers.map { it.first },
            asking = { entry, _ -> starts += entry.storageId to currentTime },
            ask = { entry ->
                val answer = answers.first { it.first == entry }.second
                try {
                    delay(answer.afterMs)
                } catch (e: CancellationException) {
                    cancelled += entry.storageId
                    throw e
                }
                answer.through
            }
        )
        return Run(asked, starts, cancelled, currentTime)
    }

    @Test fun aTransportThatAnswersInTimeIsTheOnlyOneAsked() = runTest {
        val run = asked(usReality to Answer(900, true), usXhttp to Answer(100, true))
        assertEquals(SmartConnect.Asked.Through(usReality), run.asked)
        assertEquals(listOf(usReality.storageId to 0L), run.starts)
        assertEquals(900L, run.tookMs)
    }

    // A blocked transport is silent until its check gives up, ten seconds later.
    @Test fun aSilentTransportHoldsTheNextUpForItsHeadStartAlone() = runTest {
        val run = asked(usReality to Answer(10_000, false), usXhttp to Answer(700, true))
        assertEquals(SmartConnect.Asked.Through(usXhttp), run.asked)
        assertEquals(listOf(usReality.storageId to 0L, usXhttp.storageId to SmartConnect.HEAD_START_MS), run.starts)
        assertEquals(SmartConnect.HEAD_START_MS + 700, run.tookMs)
        assertEquals(listOf(usReality.storageId), run.cancelled)
    }

    // A slow network is not a blocked one: the first may still win.
    @Test fun aSlowTransportStillWinsWhenItAnswersFirst() = runTest {
        val run = asked(usReality to Answer(3_000, true), usXhttp to Answer(3_000, true))
        assertEquals(SmartConnect.Asked.Through(usReality), run.asked)
        assertEquals(listOf(usXhttp.storageId), run.cancelled)
    }

    @Test fun oneThatFailsIsFollowedAtOnceAndNoneThroughSaysSo() = runTest {
        val run = asked(usReality to Answer(200, false), usXhttp to Answer(300, false))
        assertEquals(listOf(usReality.storageId to 0L, usXhttp.storageId to 200L), run.starts)
        assertEquals(SmartConnect.Asked.NoneThrough(usXhttp), run.asked)
        assertEquals(500L, run.tookMs)
        assertEquals(SmartConnect.Asked.NoneThrough(null), asked().asked)
        assertEquals(SmartConnect.Asked.CannotAsk, asked(usReality to Answer(0, null)).asked)
    }

    @Test fun aQuestionCutShortFromInsideIsAnAnswer() = runTest {
        val asked = SmartConnect.firstThrough(listOf(usReality, usXhttp), { _, _ -> }) {
            if (it == usReality) throw CancellationException("the client was closed") else true
        }
        assertEquals(SmartConnect.Asked.Through(usXhttp), asked)
    }

    @Test fun noMoreThanThreeAreAskedAtOnce() = runTest {
        val silent = (1..5).map { entry("t$it", "US", LocationKind.Vless, sub, usReality.location.rawLink!!) to Answer(10_000, false) }
        val run = asked(*silent.toTypedArray())
        assertEquals(listOf(0L, 2_500L, 5_000L, 10_000L, 12_500L), run.starts.map { it.second })
        assertEquals(22_500L, run.tookMs)
    }

    // ---- beside the tapped exit, the lines beyond it ------------------------

    private fun line(id: String) = entry(id, id, LocationKind.Vless, sub, usReality.location.rawLink!!)

    private fun silent(id: String) = line(id) to Answer(10_000, false)

    private suspend fun TestScope.askedBeyond(
        own: List<Pair<LocationEntry, Answer>>,
        beyond: List<Pair<LocationEntry, Answer>>,
        mayGoBeyond: Boolean = true
    ): Run {
        val starts = mutableListOf<Pair<String, Long>>()
        val cancelled = mutableListOf<String>()
        val from = currentTime
        val asked = SmartConnect.firstThroughBeyond(
            own = own.map { it.first },
            beyond = beyond.map { it.first },
            mayGoBeyond = { mayGoBeyond },
            asking = { entry, _ -> starts += entry.storageId to currentTime - from },
            ask = { entry ->
                val answer = (own + beyond).first { it.first == entry }.second
                try {
                    delay(answer.afterMs)
                } catch (e: CancellationException) {
                    cancelled += entry.storageId
                    throw e
                }
                answer.through
            }
        )
        return Run(asked, starts, cancelled, currentTime - from)
    }

    private fun through(run: Run) = (run.asked as SmartConnect.Asked.Through).entry.storageId

    // The tapped exit keeps its right of way; the app does not sit idle for its whole timeout.
    @Test fun theLinesBeyondStartOnceTheLastOfTheExitsOwnHasHadFiveSeconds() = runTest {
        val run = askedBeyond(listOf(silent("own")), listOf(line("far") to Answer(100, true)))
        assertEquals(listOf("own" to 0L, "far" to 5_000L), run.starts)
        assertEquals("far", through(run))
        assertEquals(6_600L, run.tookMs, "the tapped exit is given a moment more")
        assertEquals(listOf("own"), run.cancelled)
    }

    @Test fun theTappedExitWinsWhenItAnswersBeforeALineBeyond() = runTest {
        val run = askedBeyond(listOf(line("own") to Answer(5_500, true)), listOf(line("far") to Answer(1_000, true)))
        assertEquals("own", through(run))
        assertEquals(5_500L, run.tookMs)
        assertEquals(listOf("far"), run.cancelled)
    }

    @Test fun andWithinTheMomentAfterALineBeyondAnswered() = runTest {
        val run = askedBeyond(listOf(line("own") to Answer(6_000, true)), listOf(line("far") to Answer(100, true)))
        assertEquals("own", through(run))
        assertEquals(6_000L, run.tookMs)
    }

    @Test fun butNotAfterThatMoment() = runTest {
        val run = askedBeyond(listOf(line("own") to Answer(7_000, true)), listOf(line("far") to Answer(100, true)))
        assertEquals("far", through(run))
        assertEquals(6_600L, run.tookMs)
    }

    @Test fun whenTheExitsOwnHaveAllFailedNothingIsWaitedFor() = runTest {
        val run = askedBeyond(listOf(line("own") to Answer(200, false)), listOf(line("far") to Answer(100, true)))
        assertEquals(listOf("own" to 0L, "far" to 200L), run.starts)
        assertEquals("far", through(run))
        assertEquals(300L, run.tookMs)
    }

    @Test fun theLinesBeyondShareTheThreePlacesWithTheExitsOwn() = runTest {
        val run = askedBeyond(listOf(silent("a"), silent("b")), listOf(silent("x"), silent("y"), silent("z")))
        assertEquals(listOf("a" to 0L, "b" to 2_500L, "x" to 7_500L, "y" to 10_000L, "z" to 12_500L), run.starts)
        assertEquals(22_500L, run.tookMs)
    }

    @Test fun theLinesBeyondHaveALimitTogether() = runTest {
        val forever = (1..3).map { line("x$it") to Answer(3_600_000, true) }
        val run = askedBeyond(listOf(line("own") to Answer(200, false)), forever)
        assertEquals(200 + SmartConnect.BEYOND_LIMIT_MS, run.tookMs)
        assertTrue(run.asked is SmartConnect.Asked.NoneThrough)
        assertEquals(listOf("x1", "x2", "x3"), run.cancelled)
    }

    // One line that cannot be asked says nothing of the others.
    @Test fun aLineBeyondThatCannotBeAskedCountsAsFailed() = runTest {
        val run = askedBeyond(
            listOf(line("own") to Answer(200, false)),
            listOf(line("x") to Answer(100, null), line("y") to Answer(100, true))
        )
        assertEquals("y", through(run))
    }

    @Test fun aQuestionWhetherToGoBeyondThatIsCutShortMeansNo() = runTest {
        val asked = SmartConnect.firstThroughBeyond(
            own = listOf(line("own")),
            beyond = listOf(line("far")),
            mayGoBeyond = { throw CancellationException("the client was closed") },
            asking = { _, _ -> },
            ask = { false }
        )
        assertEquals(SmartConnect.Asked.NoneThrough(line("own")), asked)
    }

    @Test fun whereTheyMayNotBeAskedOnlyTheExitsOwnAre() = runTest {
        val run = askedBeyond(listOf(silent("own")), listOf(line("far") to Answer(100, true)), mayGoBeyond = false)
        assertEquals(listOf("own" to 0L), run.starts)
        assertEquals(10_000L, run.tookMs)
        assertTrue(run.asked is SmartConnect.Asked.NoneThrough)
    }

    // ---- the checks ------------------------------------------------------
    // In real time, as ChannelLatencyTest runs: under runTest's virtual clock the
    // checks' own deadlines would pass before MockEngine answers on its thread.

    private fun client(
        bulkBytes: Int = TransportCheck.BULK_BYTES,
        headStatus: HttpStatusCode = HttpStatusCode.NoContent,
        bulkStatus: HttpStatusCode = HttpStatusCode.OK,
        spareBytes: Int = 87_533,
        spareStatus: HttpStatusCode = HttpStatusCode.OK
    ) =
        HttpClient(MockEngine { request ->
            when (request.url.host) {
                "www.gstatic.com" -> respond("", headStatus)
                "speed.cloudflare.com" -> respond(ByteArray(bulkBytes), bulkStatus)
                "ajax.googleapis.com" -> respond(ByteArray(spareBytes), spareStatus)
                else -> respond("", HttpStatusCode.NotFound)
            }
        })

    @Test fun aTransportPassesWithA204AndSixtyFourKilobytesWhole() = runTest { withContext(Dispatchers.Default) {
        assertTrue(TransportCheck.passes(client()))
    } }

    // What the DPI freeze looks like from here: the small request is answered,
    // the transfer stops after the first kilobytes.
    @Test fun aTransferThatStopsShortFails() = runTest { withContext(Dispatchers.Default) {
        assertFalse(TransportCheck.passes(client(bulkBytes = 16 * 1024)))
    } }

    @Test fun anythingButA204Fails() = runTest { withContext(Dispatchers.Default) {
        assertFalse(TransportCheck.passes(client(headStatus = HttpStatusCode.OK)))
    } }

    @Test fun aMissSaysWhichQuestionFailedAndHow() = runTest { withContext(Dispatchers.Default) {
        assertNull(TransportCheck.miss(client()))
        assertEquals("the small request was answered 200", TransportCheck.miss(client(headStatus = HttpStatusCode.OK)))
        assertEquals("the 64 KB request brought 16384 of 65536 bytes", TransportCheck.miss(client(bulkBytes = 16 * 1024)))
        assertEquals(
            "the small request: IllegalStateException: refused",
            TransportCheck.miss(HttpClient(MockEngine { throw IllegalStateException("refused") }))
        )
    } }

    // A line's address the first site turns away: the line carried that answer.
    @Test fun aSiteThatRefusesTheAddressIsNotTheLinesFault() = runTest { withContext(Dispatchers.Default) {
        val refused = HttpStatusCode.Forbidden
        assertNull(TransportCheck.miss(client(bulkBytes = 100, bulkStatus = refused)))
        assertEquals(
            "the 64 KB request to the spare site brought 16384 of 65536 bytes",
            TransportCheck.miss(client(bulkStatus = refused, spareBytes = 16 * 1024))
        )
        assertEquals(
            "the 64 KB request to the spare site was answered 429",
            TransportCheck.miss(client(bulkStatus = refused, spareStatus = HttpStatusCode.TooManyRequests))
        )
    } }

    // The freeze is the line's: no other site is asked after it.
    @Test fun aTransferThatStopsShortIsNotAskedAgain() = runTest { withContext(Dispatchers.Default) {
        assertEquals(
            "the 64 KB request brought 16384 of 65536 bytes",
            TransportCheck.miss(client(bulkBytes = 16 * 1024))
        )
    } }

    @Test fun aFailingProxyFails() = runTest { withContext(Dispatchers.Default) {
        assertFalse(TransportCheck.passes(HttpClient(MockEngine { throw IllegalStateException("refused") })))
    } }

    @Test fun whitelistModeIsForeignSilentAndDomesticAnswering() = runTest { withContext(Dispatchers.Default) {
        fun direct(foreignUp: Boolean, domesticUp: Boolean) = HttpClient(MockEngine { request ->
            val up = if (request.url.host == "ya.ru") domesticUp else foreignUp
            if (up) respond("", HttpStatusCode.OK) else throw IllegalStateException("dropped")
        })
        assertTrue(WhitelistCheck.detect(direct(foreignUp = false, domesticUp = true)))
        assertFalse(WhitelistCheck.detect(direct(foreignUp = true, domesticUp = true)))
        assertFalse(WhitelistCheck.detect(direct(foreignUp = false, domesticUp = false)), "offline is not a whitelist")
        assertFalse(WhitelistCheck.detect(direct(foreignUp = true, domesticUp = false)))
    } }

    // Abroad the domestic site may be slow or closed, and it settles nothing
    // once the foreign one has answered.
    @Test fun aForeignAnswerIsNotHeldUpByTheDomesticOne() = runTest { withContext(Dispatchers.Default) {
        val client = HttpClient(MockEngine { request ->
            if (request.url.host == "ya.ru") awaitCancellation() else respond("", HttpStatusCode.NoContent)
        })
        val asked = TimeSource.Monotonic.markNow()
        assertFalse(WhitelistCheck.detect(client))
        assertTrue(asked.elapsedNow().inWholeMilliseconds < WhitelistCheck.TIMEOUT_MS / 2)
    } }
}
