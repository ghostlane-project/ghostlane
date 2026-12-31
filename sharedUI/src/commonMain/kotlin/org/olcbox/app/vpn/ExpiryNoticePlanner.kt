package org.olcbox.app.vpn

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.expiry_notice_check_date
import multiplatform_app.sharedui.generated.resources.seller_expires_in_days
import multiplatform_app.sharedui.generated.resources.seller_expires_today
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.olcbox.app.data.model.EXPIRY_NOTICE_HOUR
import org.olcbox.app.data.model.ExpiryNotice
import org.olcbox.app.data.model.PlannedExpiryNotice
import org.olcbox.app.data.model.expiryCandidates
import org.olcbox.app.data.model.expiryNoticesPlanned
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.ui.components.kit.PkBrand
import org.olcbox.app.util.nowMillis

/**
 * What the system answers about this app's notices.
 *
 * In capitals, because Swift takes its names from these: `NOT_ASKED` is its `.notAsked`.
 */
enum class NoticePermission { NOT_ASKED, ALLOWED, REFUSED }

/** A notice handed to the system ahead, which shows it by itself at [atEpochMs]. */
data class NoticeAhead(val atEpochMs: Long, val title: String, val subtitle: String, val text: String)

/** The system's side of notices planned ahead: the iPhone's, through Swift. */
internal interface NoticeBoard {
    /** Asks nobody. */
    suspend fun permission(): NoticePermission

    /** The system's own question, which it puts once in the app's life. Answers when it is answered. */
    suspend fun ask()

    /** From now on [notices] are all the app has planned; one planned before and not among them does not come. */
    fun plan(notices: List<NoticeAhead>)

    /** [hour] o'clock by the phone's clock, on the date so many days before the one [epochMs] falls on. */
    fun hourOfDate(epochMs: Long, daysBefore: Int, hour: Int): Long
}

/**
 * A list's last days on a system that does not let the app run to count them (the
 * iPhone): the notices its provider asked for with `notification-subs-expire` are
 * planned ahead, and planned anew after every change of the lists. Which ones is
 * [expiryNoticesPlanned]'s rule; Android posts its own as the days come (ExpiryNotifier).
 *
 * The words are the app's: the list's name, the line the board shows under it, and
 * a request to open the app. A date moved while the app was closed is not known to
 * it, so a customer who has renewed learns that there. Nothing of the provider's but
 * the name, no link, and never the list's address, which its provider may have hidden.
 */
internal class ExpiryNoticePlanner(
    private val lists: suspend () -> LocationBundleV4,
    private val board: NoticeBoard,
    private val now: () -> Long = ::nowMillis
) {
    private val lock = Mutex()
    private val _toAsk = MutableStateFlow(false)

    /**
     * Whether the person is to be told what the system will ask next: a list has a
     * notice to come, and the system has never been asked for this app. No list that
     * wants one, no question.
     */
    val toAsk: StateFlow<Boolean> = _toAsk.asStateFlow()

    /** Plans from the lists as they are now. Never throws, but a cancellation. */
    suspend fun update() = quietly {
        lock.withLock {
            val planned = expiryNoticesPlanned(lists().expiryCandidates(), now()) { expiresAt, daysBefore ->
                board.hourOfDate(expiresAt, daysBefore, EXPIRY_NOTICE_HOUR)
            }
            val permission = board.permission()
            _toAsk.value = planned.isNotEmpty() && permission == NoticePermission.NOT_ASKED
            board.plan(if (permission == NoticePermission.ALLOWED) planned.map { it.inWords() } else emptyList())
        }
    }

    /**
     * Has the system put its question, and plans if the answer is yes. A change of
     * the lists meanwhile waits for that answer: planned before it, it would find
     * nobody asked yet, and have the person told again.
     */
    suspend fun ask() {
        _toAsk.value = false
        quietly { lock.withLock { board.ask() } }
        update()
    }

    private suspend fun PlannedExpiryNotice.inWords() = NoticeAhead(
        atEpochMs = atEpochMs,
        title = notice.title ?: PkBrand.name,
        subtitle = expiryLine(notice),
        text = getString(Res.string.expiry_notice_check_date)
    )

    // A notice that could not be planned is no reason to lose the screen.
    private suspend fun quietly(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }
}

/** What a notice says of its list: the line the board shows under it on that day. */
internal suspend fun expiryLine(notice: ExpiryNotice): String =
    if (notice.daysLeft == 0) {
        getString(Res.string.seller_expires_today)
    } else {
        getPluralString(Res.plurals.seller_expires_in_days, notice.daysLeft, notice.daysLeft)
    }
