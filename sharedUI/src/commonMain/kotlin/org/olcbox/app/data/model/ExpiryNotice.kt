package org.olcbox.app.data.model

private const val EXPIRY_NOTICE_DAY_MILLIS = 24 * 60 * 60 * 1000L

/** The last days of a list a notice speaks of: 2 days left, 1 day left, today. */
internal const val EXPIRY_NOTICE_DAYS = 3

/** A list's end date is announced only from an answer this fresh. */
internal const val EXPIRY_NOTICE_FRESH_MILLIS = 24 * 60 * 60 * 1000L

/** A list as the rule sees it: its address, its stored title and what its provider said. */
internal data class ExpiryCandidate(val listUrl: String, val title: String?, val subscription: SubscriptionMetadata?)

/** The last notice posted for a list: for which end date, and at how many days left. */
internal data class ExpiryMark(val expiresAtEpochMs: Long, val daysLeft: Int)

/** A notice to post now. [daysLeft] is 0 (today), 1 or 2. */
internal data class ExpiryNotice(val listUrl: String, val title: String?, val expiresAtEpochMs: Long, val daysLeft: Int)

/**
 * The notices to post now, from the lists the app holds and the marks of what it
 * posted before, keyed by the list's trimmed address.
 *
 * A list is announced only when its provider asked for it (`notification-subs-expire`),
 * its end date is known and ahead, fewer than [EXPIRY_NOTICE_DAYS] whole days away
 * (counted as `renewalBlock` counts them), and its answer is at most
 * [EXPIRY_NOTICE_FRESH_MILLIS] old: a stale date is not announced, the customer may
 * have renewed since. One notice for each day count of one end date, so at most
 * three; a new end date starts afresh.
 */
internal fun expiryNoticesDue(
    lists: List<ExpiryCandidate>,
    marks: Map<String, ExpiryMark>,
    nowEpochMs: Long
): List<ExpiryNotice> {
    val seen = HashSet<String>()
    val due = ArrayList<ExpiryNotice>()
    for (list in lists) {
        val url = list.listUrl.trim()
        if (url.isEmpty() || !seen.add(url)) continue
        val subscription = list.subscription ?: continue
        if (subscription.expireNotification != true) continue
        val expiresAt = subscription.expiresAtEpochMs ?: continue
        val refreshedAt = subscription.lastRefreshAtEpochMs ?: continue
        val age = nowEpochMs - refreshedAt
        if (age < 0 || age > EXPIRY_NOTICE_FRESH_MILLIS) continue
        val left = expiresAt - nowEpochMs
        if (left <= 0 || left >= EXPIRY_NOTICE_DAYS * EXPIRY_NOTICE_DAY_MILLIS) continue
        val daysLeft = (left / EXPIRY_NOTICE_DAY_MILLIS).toInt()
        val mark = marks[url]
        if (mark != null && mark.expiresAtEpochMs == expiresAt && mark.daysLeft <= daysLeft) continue
        due += ExpiryNotice(url, list.title?.trim()?.ifBlank { null }, expiresAt, daysLeft)
    }
    return due
}

/** `expiresAtEpochMs|daysLeft|listUrl`: the address last, as it may hold a `|`. */
internal fun ExpiryMark.encode(listUrl: String): String = "$expiresAtEpochMs|$daysLeft|$listUrl"

/** The list's address and mark of a line [encode] wrote, or null for anything else. */
internal fun decodeExpiryMark(line: String): Pair<String, ExpiryMark>? {
    val parts = line.split('|', limit = 3)
    if (parts.size != 3) return null
    val expiresAt = parts[0].toLongOrNull() ?: return null
    val daysLeft = parts[1].toIntOrNull() ?: return null
    val url = parts[2].takeIf { it.isNotBlank() } ?: return null
    return url to ExpiryMark(expiresAt, daysLeft)
}
