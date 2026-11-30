package org.olcbox.app.data

import org.olcbox.app.data.model.EXPIRY_NOTICE_FRESH_MILLIS
import org.olcbox.app.data.model.ExpiryCandidate
import org.olcbox.app.data.model.ExpiryMark
import org.olcbox.app.data.model.ExpiryNotice
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.decodeExpiryMark
import org.olcbox.app.data.model.encode
import org.olcbox.app.data.model.expiryNoticesDue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * When a list's last days get a notice: only when its provider asked, from a
 * fresh answer, once for each day count of one end date.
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
}
