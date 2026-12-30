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

/** The local hour a notice planned ahead comes at: in the day, whatever hour the list ends at. */
internal const val EXPIRY_NOTICE_HOUR = 11

/** The most notices planned at once. iOS keeps an app's next 64 and drops the rest without a word. */
internal const val EXPIRY_NOTICES_PLANNED_MAX = 60

/** A [notice] for a system that is told ahead and shows it by itself at [atEpochMs]. */
internal data class PlannedExpiryNotice(val notice: ExpiryNotice, val atEpochMs: Long)

/**
 * The notices to hand to a system that shows them by itself, the app closed or not
 * (the iPhone): those [expiryNoticesDue] would post in a list's last three days, each
 * at the time [noticeTime] gives for a day so many days before the end date's own.
 *
 * The same lists as there, but for the answer's age: a notice is planned from the date
 * the provider gave last, weeks ahead, and an app that is not opened asks for no newer
 * one. So the caller plans anew after each change of the lists, and the notice itself
 * asks to open the app. The day count is the one the board shows at the time the notice
 * comes. What is past, or would come once the list has ended, is not planned.
 */
internal fun expiryNoticesPlanned(
    lists: List<ExpiryCandidate>,
    nowEpochMs: Long,
    noticeTime: (expiresAtEpochMs: Long, daysBefore: Int) -> Long
): List<PlannedExpiryNotice> {
    val seen = HashSet<String>()
    val planned = ArrayList<PlannedExpiryNotice>()
    for (list in lists) {
        val url = list.listUrl.trim()
        if (url.isEmpty() || !seen.add(url)) continue
        val subscription = list.subscription ?: continue
        if (subscription.expireNotification != true) continue
        val expiresAt = subscription.expiresAtEpochMs ?: continue
        val title = list.title?.trim()?.ifBlank { null }
        val said = HashSet<Int>()
        // A list that ends before the hour has its first notice three dates earlier.
        for (daysBefore in EXPIRY_NOTICE_DAYS downTo 0) {
            val at = noticeTime(expiresAt, daysBefore)
            val left = expiresAt - at
            if (at <= nowEpochMs || left <= 0 || left >= EXPIRY_NOTICE_DAYS * EXPIRY_NOTICE_DAY_MILLIS) continue
            val daysLeft = (left / EXPIRY_NOTICE_DAY_MILLIS).toInt()
            // Two dates an hour's change of the clock apart may count the same.
            if (said.add(daysLeft)) planned += PlannedExpiryNotice(ExpiryNotice(url, title, expiresAt, daysLeft), at)
        }
    }
    return planned.sortedBy { it.atEpochMs }.take(EXPIRY_NOTICES_PLANNED_MAX)
}

/**
 * The lists of a store as the rules above see them, each address once: by what its
 * servers' entries say of it, or by what is kept of a list its host refused.
 */
internal fun LocationBundleV4.expiryCandidates(): List<ExpiryCandidate> {
    val subscriptions = LinkedHashMap<String, SubscriptionMetadata?>()
    fun note(url: String?, subscription: SubscriptionMetadata?) {
        val key = url?.trim().orEmpty()
        if (key.isEmpty()) return
        if (subscriptions[key] == null) subscriptions[key] = subscription
    }
    locations.forEach { note(it.subscriptionUrl, it.metadata?.subscription) }
    refusedLists.forEach { note(it.subscriptionUrl, it.subscription) }
    return subscriptions.map { (url, subscription) -> ExpiryCandidate(url, subscription?.name, subscription) }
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
