package org.olcbox.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * What the app remembers to choose the moment it asks for a rating in the store.
 *
 * It asks the people it works for and seldom: after [GOOD_DAYS] days on which a
 * session held, and not again for [ASK_AGAIN_MILLIS]. It stays on the device.
 */
@Serializable
data class RatingRecord(
    /** Days with a session that held, since the last asking. */
    @SerialName("good_days")
    val goodDays: Int = 0,
    /** The last of them, in days since the epoch: a day counts once. */
    @SerialName("last_good_day")
    val lastGoodDay: Long? = null,
    @SerialName("asked_at")
    val askedAt: Long? = null
) {
    fun afterGoodSession(atMillis: Long): RatingRecord {
        val day = atMillis / DAY_MILLIS
        return if (day == lastGoodDay) this else copy(goodDays = goodDays + 1, lastGoodDay = day)
    }

    fun mayAsk(atMillis: Long): Boolean =
        goodDays >= GOOD_DAYS && (askedAt == null || atMillis - askedAt >= ASK_AGAIN_MILLIS)

    fun asked(atMillis: Long): RatingRecord = copy(goodDays = 0, askedAt = atMillis)

    companion object {
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
        const val GOOD_DAYS = 5
        const val ASK_AGAIN_MILLIS = 120 * DAY_MILLIS

        /** How long a session has to hold to count. */
        const val GOOD_SESSION_MILLIS = 60_000L
    }
}
