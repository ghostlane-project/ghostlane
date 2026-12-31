package org.olcbox.app.vpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.notification_channel_list_expiry
import org.jetbrains.compose.resources.getString
import org.olcbox.app.data.model.ExpiryMark
import org.olcbox.app.data.model.ExpiryNotice
import org.olcbox.app.data.model.decodeExpiryMark
import org.olcbox.app.data.model.encode
import org.olcbox.app.data.model.expiryCandidates
import org.olcbox.app.data.model.expiryNoticesDue
import org.olcbox.app.data.repository.LocationsRepository
import org.olcbox.app.sharedui.R
import org.olcbox.app.ui.components.kit.PkBrand
import org.olcbox.app.ui.tv.isTelevision
import org.olcbox.app.vpn.data.KEY_EXPIRY_NOTICE_MARKS
import org.olcbox.app.vpn.data.vpnPrefDataStore

/**
 * A notice in a list's last three days, when its provider asked for one
 * (`notification-subs-expire`). The iPhone's are planned ahead instead
 * ([ExpiryNoticePlanner]). Local and unscheduled: it is posted by whoever
 * calls [check] while the app's process lives, its screen or its VPN service.
 * What was posted is kept as marks, so a list gets one notice for each day
 * count of its end date; the rule is [expiryNoticesDue].
 */
internal object ExpiryNotifier {
    private const val TAG = "ExpiryNotifier"
    private const val CHANNEL_ID = "olcbox_list_expiry"
    private const val NOTIFICATION_ID_BASE = 20_000

    private val lock = Mutex()

    /** Posts what is due now. Never throws, but a cancellation. */
    suspend fun check(
        context: Context,
        repository: LocationsRepository,
        nowEpochMs: Long = System.currentTimeMillis()
    ) {
        try {
            lock.withLock { checkLocked(context.applicationContext, repository, nowEpochMs) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Expiry notices failed", e)
        }
    }

    private suspend fun checkLocked(context: Context, repository: LocationsRepository, nowEpochMs: Long) {
        // No notification shade on a television; and when the person turned the
        // app's notices off nothing is posted and no mark is written.
        if (context.isTelevision()) return
        val notifications = NotificationManagerCompat.from(context)
        if (!notifications.areNotificationsEnabled()) return

        val candidates = repository.getBundle().expiryCandidates()

        val stored = context.vpnPrefDataStore.data.first()[KEY_EXPIRY_NOTICE_MARKS].orEmpty()
        val marks: Map<String, ExpiryMark> = stored.mapNotNull(::decodeExpiryMark).toMap()
        val due = expiryNoticesDue(candidates, marks, nowEpochMs)

        val posted = LinkedHashMap<String, ExpiryMark>()
        if (due.isNotEmpty()) {
            ensureChannel(context)
            for (notice in due) {
                if (post(context, notifications, notice)) {
                    posted[notice.listUrl] = ExpiryMark(notice.expiresAtEpochMs, notice.daysLeft)
                }
            }
        }

        // The marks of lists that are gone are dropped; what was posted replaces its list's mark.
        val lists = candidates.mapTo(HashSet()) { it.listUrl }
        val kept = marks.filterKeys { it in lists } + posted
        val lines = kept.map { (url, mark) -> mark.encode(url) }.toSet()
        if (lines != stored) {
            context.vpnPrefDataStore.edit { preferences ->
                if (lines.isEmpty()) {
                    preferences.remove(KEY_EXPIRY_NOTICE_MARKS)
                } else {
                    preferences[KEY_EXPIRY_NOTICE_MARKS] = lines
                }
            }
        }
    }

    private suspend fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(Res.string.notification_channel_list_expiry),
            NotificationManager.IMPORTANCE_DEFAULT
        )
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .createNotificationChannel(channel)
    }

    /** True when the notice was handed to the system. */
    private suspend fun post(context: Context, notifications: NotificationManagerCompat, notice: ExpiryNotice): Boolean {
        // The list's own name, else the app's: never its address or host, which its seller may have hidden.
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setContentTitle(notice.title ?: PkBrand.name)
            .setContentText(expiryLine(notice))
            .setSmallIcon(R.drawable.ic_stat_ghostlane)
            .setAutoCancel(true)
            .setOngoing(false)
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            builder.setContentIntent(
                PendingIntent.getActivity(
                    context,
                    0,
                    launch,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        }
        return try {
            notifications.notify(NOTIFICATION_ID_BASE + (notice.listUrl.hashCode() and 0xFFFF), builder.build())
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Expiry notice refused", e)
            false
        }
    }
}
