package org.olcbox.app.data

import org.olcbox.app.data.model.EXPIRY_NOTICES_PLANNED_MAX
import org.olcbox.app.data.model.EXPIRY_NOTICE_FRESH_MILLIS
import org.olcbox.app.data.model.ExpiryCandidate
import org.olcbox.app.data.model.ExpiryMark
import org.olcbox.app.data.model.ExpiryNotice
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.PlannedExpiryNotice
import org.olcbox.app.data.model.RefusedList
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.decodeExpiryMark
import org.olcbox.app.data.model.encode
import org.olcbox.app.data.model.expiryCandidates
import org.olcbox.app.data.model.expiryNoticesDue
import org.olcbox.app.data.model.expiryNoticesPlanned
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * When a list's last days get a notice: only when its provider asked, from a
 * fresh answer, once for each day count of one end date. And which notices are
 * planned ahead where the system shows them by itself.
 */
class ExpiryNoticeTest {
    private val now = 1_775_000_000_000L
    private val day = 24 * 60 * 60 * 1000L
    private val url = "https://seller.example/list"

    private fun meta(
        expiresIn: Long? = day,
        flag: Boolean? = true,
        refreshedAgo: Long? = 1000L
    ) = SubscriptionMetadata(
        expiresAtEpochMs = expiresIn?.let { now + it },
        expireNotification = flag,
        lastRefreshAtEpochMs = refreshedAgo?.let { now - it }
    )

    private fun due(
        m: SubscriptionMetadata?,
        marks: Map<String, ExpiryMark> = emptyMap(),
        address: String = url,
        title: String? = "Seller"
    ) = expiryNoticesDue(listOf(ExpiryCandidate(address, title, m)), marks, now)

    @Test fun aListWithoutTheFlagOrWithItOffGetsNothing() {
        assertTrue(due(meta(flag = null)).isEmpty())
        assertTrue(due(meta(flag = false)).isEmpty())
        assertTrue(due(null).isEmpty())
    }

    @Test fun aListWithoutAnEndDateGetsNothing() {
        assertTrue(due(meta(expiresIn = null)).isEmpty())
    }

    @Test fun aListThatEndedOrEndsNowGetsNothing() {
        assertTrue(due(meta(expiresIn = 0)).isEmpty())
        assertTrue(due(meta(expiresIn = -1)).isEmpty())
        assertTrue(due(meta(expiresIn = -5 * day)).isEmpty())
    }

    @Test fun threeDaysOrMoreAheadGetsNothing() {
        assertTrue(due(meta(expiresIn = 3 * day)).isEmpty())
        assertTrue(due(meta(expiresIn = 30 * day)).isEmpty())
    }

    @Test fun justUnderThreeDaysIsTwoThenOneThenToday() {
        assertEquals(2, due(meta(expiresIn = 3 * day - 1)).single().daysLeft)
        assertEquals(2, due(meta(expiresIn = 2 * day)).single().daysLeft)
        assertEquals(1, due(meta(expiresIn = 2 * day - 1)).single().daysLeft)
        assertEquals(1, due(meta(expiresIn = day)).single().daysLeft)
        assertEquals(0, due(meta(expiresIn = day - 1)).single().daysLeft)
        assertEquals(0, due(meta(expiresIn = 1)).single().daysLeft)
    }

    @Test fun theNoticeNamesTheListAndItsEndDate() {
        assertEquals(
            ExpiryNotice(url, "Seller", now + day, 1),
            due(meta(expiresIn = day)).single()
        )
    }

    @Test fun aStaleOrMissingAnswerGetsNothing() {
        assertTrue(due(meta(refreshedAgo = null)).isEmpty())
        assertTrue(due(meta(refreshedAgo = EXPIRY_NOTICE_FRESH_MILLIS + 1)).isEmpty())
        assertEquals(1, due(meta(refreshedAgo = EXPIRY_NOTICE_FRESH_MILLIS)).size)
        assertEquals(1, due(meta(refreshedAgo = 0)).size)
    }

    @Test fun anAnswerFromTheFutureGetsNothing() {
        assertTrue(due(meta(refreshedAgo = -1)).isEmpty())
        assertTrue(due(meta(refreshedAgo = -day)).isEmpty())
    }

    @Test fun aMarkForTheSameDayGetsNothing() {
        val end = now + day
        assertTrue(due(meta(expiresIn = day), mapOf(url to ExpiryMark(end, 1))).isEmpty())
        // A mark for a day closer than this one has said more than this notice would.
        assertTrue(due(meta(expiresIn = day), mapOf(url to ExpiryMark(end, 0))).isEmpty())
    }

    @Test fun aMarkForAnEarlierDayGetsTheNotice() {
        val end = now + day
        assertEquals(1, due(meta(expiresIn = day), mapOf(url to ExpiryMark(end, 2))).single().daysLeft)
    }

    @Test fun aMarkForAnotherEndDateGetsTheNotice() {
        val renewed = ExpiryMark(now + 40 * day, 0)
        assertEquals(1, due(meta(expiresIn = day), mapOf(url to renewed)).single().daysLeft)
    }

    @Test fun aMarkOfAnotherListChangesNothing() {
        val other = mapOf("https://other.example/list" to ExpiryMark(now + day, 1))
        assertEquals(1, due(meta(expiresIn = day), other).size)
    }

    @Test fun aBlankAddressIsSkippedAndARepeatedOneCountsOnce() {
        assertTrue(due(meta(), address = "  ").isEmpty())
        val twice = expiryNoticesDue(
            listOf(
                ExpiryCandidate(" $url ", "First", meta()),
                ExpiryCandidate(url, "Second", meta())
            ),
            emptyMap(),
            now
        )
        assertEquals(listOf(ExpiryNotice(url, "First", now + day, 1)), twice)
        // The first one counts even when it asks for nothing.
        val firstQuiet = expiryNoticesDue(
            listOf(
                ExpiryCandidate(url, "First", meta(flag = false)),
                ExpiryCandidate(url, "Second", meta())
            ),
            emptyMap(),
            now
        )
        assertTrue(firstQuiet.isEmpty())
    }

    @Test fun theTitleIsTrimmedAndBlankIsNull() {
        assertEquals("Seller", due(meta(), title = "  Seller ").single().title)
        assertNull(due(meta(), title = "   ").single().title)
        assertNull(due(meta(), title = null).single().title)
    }

    @Test fun eachListIsJudgedOnItsOwn() {
        val lists = listOf(
            ExpiryCandidate("https://a.example/l", "A", meta(expiresIn = day)),
            ExpiryCandidate("https://b.example/l", "B", meta(expiresIn = 10 * day)),
            ExpiryCandidate("https://c.example/l", null, meta(expiresIn = day - 1))
        )
        assertEquals(
            listOf("https://a.example/l" to 1, "https://c.example/l" to 0),
            expiryNoticesDue(lists, emptyMap(), now).map { it.listUrl to it.daysLeft }
        )
    }

    @Test fun aMarkSurvivesEncodingWithAnAddressThatHoldsABar() {
        val address = "https://seller.example/list?a=1|b=2|"
        val mark = ExpiryMark(now + day, 1)
        val line = mark.encode(address)
        assertEquals("${now + day}|1|$address", line)
        assertEquals(address to mark, decodeExpiryMark(line))
    }

    @Test fun garbageDecodesToNull() {
        assertNull(decodeExpiryMark(""))
        assertNull(decodeExpiryMark("hello"))
        assertNull(decodeExpiryMark("1|2"))
        assertNull(decodeExpiryMark("x|1|https://a.example"))
        assertNull(decodeExpiryMark("1|y|https://a.example"))
        assertNull(decodeExpiryMark("1|2|"))
        assertNull(decodeExpiryMark("1|2|   "))
    }

    /** Eleven o'clock on a phone whose zone is [zone] hours ahead of UTC. */
    private fun elevenAt(zone: Int): (Long, Int) -> Long = { ends, daysBefore ->
        val shift = zone * hour
        (ends + shift).floorDiv(day) * day - daysBefore * day + 11 * hour - shift
    }

    private val hour = 60 * 60 * 1000L

    /** 2026-04-01 00:00 UTC. */
    private val midnight = 1_775_001_600_000L

    private fun planned(ends: Long, at: Long = midnight, zone: Int = 0, flag: Boolean? = true) = expiryNoticesPlanned(
        listOf(ExpiryCandidate(url, " Seller ", SubscriptionMetadata(expiresAtEpochMs = ends, expireNotification = flag))),
        at,
        elevenAt(zone)
    )

    @Test fun threeNoticesArePlannedForTheLastDaysEachAtElevenInTheMorning() {
        // Ends on the 11th at 18:00: the 9th, the 10th and the 11th at 11:00, 55, 31 and 7 hours before.
        val ends = midnight + 10 * day + 18 * hour
        assertEquals(
            listOf(
                PlannedExpiryNotice(ExpiryNotice(url, "Seller", ends, 2), midnight + 8 * day + 11 * hour),
                PlannedExpiryNotice(ExpiryNotice(url, "Seller", ends, 1), midnight + 9 * day + 11 * hour),
                PlannedExpiryNotice(ExpiryNotice(url, "Seller", ends, 0), midnight + 10 * day + 11 * hour)
            ),
            planned(ends)
        )
    }

    @Test fun aListThatEndsBeforeElevenIsToldOfItTheDayBefore() {
        // Ends on the 11th at 00:00: nothing can be said on that date, so the three stand a date earlier.
        val ends = midnight + 10 * day
        assertEquals(
            listOf(7 * day to 2, 8 * day to 1, 9 * day to 0),
            planned(ends).map { (it.atEpochMs - midnight - 11 * hour) to it.notice.daysLeft }
        )
    }

    @Test fun theHourIsThePhonesOwn() {
        val ends = midnight + 10 * day + 18 * hour
        // Tehran's half hours aside: 11:00 three hours ahead of UTC is 08:00 there.
        assertEquals(midnight + 10 * day + 8 * hour, planned(ends, zone = 3).last().atEpochMs)
        // Seven behind, 18:00 UTC is 11:00: the end itself, when nothing is left to say.
        assertEquals(listOf(2, 1, 0), planned(ends + 1, zone = -7).map { it.notice.daysLeft })
        assertEquals(midnight + 9 * day + 18 * hour, planned(ends, zone = -7).last().atEpochMs)
    }

    @Test fun aChangeOfTheClockInTheLastDaysSaysNoCountTwice() {
        // Ends at 11:30, half an hour after its last notice would come.
        val ends = midnight + 10 * day + 11 * hour + hour / 2
        fun counted(earlierDatesBy: Long) = expiryNoticesPlanned(
            listOf(ExpiryCandidate(url, null, SubscriptionMetadata(expiresAtEpochMs = ends, expireNotification = true))), midnight
        ) { end, daysBefore -> elevenAt(0)(end, daysBefore) + if (daysBefore > 0) earlierDatesBy else 0 }
            .map { it.notice.daysLeft to it.atEpochMs - midnight }

        // An hour forward in the last night: 23 hours from one eleven to the next, and less than
        // a day is left at both. The first of them says so, as the board does that morning.
        assertEquals(
            listOf(2 to 7 * day + 12 * hour, 1 to 8 * day + 12 * hour, 0 to 9 * day + 12 * hour),
            counted(earlierDatesBy = hour)
        )
        // An hour back: 25 hours between them.
        assertEquals(
            listOf(2 to 8 * day + 10 * hour, 1 to 9 * day + 10 * hour, 0 to 10 * day + 11 * hour),
            counted(earlierDatesBy = -hour)
        )
    }

    @Test fun whatIsPastIsNotPlannedAndWhatIsLeftIs() {
        val ends = midnight + 10 * day + 18 * hour
        assertEquals(listOf(1, 0), planned(ends, at = midnight + 8 * day + 12 * hour).map { it.notice.daysLeft })
        assertEquals(listOf(0), planned(ends, at = midnight + 9 * day + 11 * hour).map { it.notice.daysLeft })
        assertTrue(planned(ends, at = midnight + 10 * day + 11 * hour).isEmpty())
        assertTrue(planned(ends, at = ends + day).isEmpty())
    }

    @Test fun aListWithoutTheSwitchOrADateIsNotPlanned() {
        val ends = midnight + 10 * day
        assertTrue(planned(ends, flag = null).isEmpty())
        assertTrue(planned(ends, flag = false).isEmpty())
        val undated = ExpiryCandidate(url, null, SubscriptionMetadata(expireNotification = true))
        assertTrue(expiryNoticesPlanned(listOf(undated, ExpiryCandidate(url + "2", null, null)), midnight, elevenAt(0)).isEmpty())
    }

    @Test fun aDateIsPlannedFromAnAnswerOfAnyAge() {
        // Unlike a notice posted now: the phone asks for no newer answer while the app is closed.
        val old = SubscriptionMetadata(
            expiresAtEpochMs = midnight + 10 * day, expireNotification = true, lastRefreshAtEpochMs = midnight - 20 * day
        )
        assertEquals(3, expiryNoticesPlanned(listOf(ExpiryCandidate(url, null, old)), midnight, elevenAt(0)).size)
        assertTrue(expiryNoticesDue(listOf(ExpiryCandidate(url, null, old)), emptyMap(), midnight + 9 * day).isEmpty())
    }

    @Test fun thePlanIsInTheOrderOfTheDaysAndHoldsNoMoreThanThePhoneKeeps() {
        val many = (0 until 40).map { n ->
            ExpiryCandidate("https://s$n.example/l", "S$n", SubscriptionMetadata(expiresAtEpochMs = midnight + (50 - n) * day, expireNotification = true))
        }
        val plan = expiryNoticesPlanned(many + many, midnight, elevenAt(0))
        assertEquals(EXPIRY_NOTICES_PLANNED_MAX, plan.size)
        assertEquals(plan.map { it.atEpochMs }.sorted(), plan.map { it.atEpochMs })
        assertEquals("S39", plan.first().notice.title)
        assertEquals(plan.size, plan.toSet().size)
    }

    private fun server(id: String, list: String?, said: SubscriptionMetadata? = null) =
        LocationEntry(storageId = id, subscriptionUrl = list, metadata = LocationMetadata(subscription = said))

    @Test fun aStoreGivesEachListOnceByItsServersOrByWhatIsKeptOfARefusedOne() {
        val said = SubscriptionMetadata(name = "Seller", expiresAtEpochMs = midnight, expireNotification = true)
        val kept = SubscriptionMetadata(name = "Closed", expireNotification = true)
        val bundle = LocationBundleV4(
            locations = listOf(
                server("1", null),
                server("2", " $url "),
                server("3", url, said),
                server("4", url, said.copy(name = "Later"))
            ),
            refusedLists = listOf(RefusedList(subscriptionUrl = "https://closed.example/l", subscription = kept))
        )
        assertEquals(
            listOf(ExpiryCandidate(url, "Seller", said), ExpiryCandidate("https://closed.example/l", "Closed", kept)),
            bundle.expiryCandidates()
        )
    }
}
