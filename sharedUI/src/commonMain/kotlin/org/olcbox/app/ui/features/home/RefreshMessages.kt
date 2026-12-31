package org.olcbox.app.ui.features.home

import multiplatform_app.sharedui.generated.resources.refresh_list_ended
import multiplatform_app.sharedui.generated.resources.refresh_list_paused
import multiplatform_app.sharedui.generated.resources.refresh_list_paused_until
import multiplatform_app.sharedui.generated.resources.refresh_list_suspended
import multiplatform_app.sharedui.generated.resources.refresh_list_traffic_used
import org.olcbox.app.util.formatDateTime
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.refresh_bulk_failed
import multiplatform_app.sharedui.generated.resources.refresh_bulk_none
import multiplatform_app.sharedui.generated.resources.refresh_bulk_partial
import multiplatform_app.sharedui.generated.resources.refresh_bulk_updated
import multiplatform_app.sharedui.generated.resources.refresh_device_blocked
import multiplatform_app.sharedui.generated.resources.refresh_device_limit_reached
import multiplatform_app.sharedui.generated.resources.refresh_device_not_supported
import multiplatform_app.sharedui.generated.resources.refresh_empty
import multiplatform_app.sharedui.generated.resources.refresh_too_large
import multiplatform_app.sharedui.generated.resources.refresh_not_encrypted
import multiplatform_app.sharedui.generated.resources.refresh_rejected
import multiplatform_app.sharedui.generated.resources.refresh_server_error
import multiplatform_app.sharedui.generated.resources.refresh_unchanged
import multiplatform_app.sharedui.generated.resources.refresh_unreachable
import multiplatform_app.sharedui.generated.resources.refresh_updated
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.olcbox.app.data.model.DeviceRefusal
import org.olcbox.app.data.repository.SubscriptionRefreshError
import org.olcbox.app.data.repository.SubscriptionRefreshFailure
import org.olcbox.app.data.repository.SubscriptionRefreshReport
import org.olcbox.app.update.currentUpdatePlatform

/**
 * A refresh's outcome in the user's language. The report keeps a closed set of
 * errors so that the UI phrases them; its own `singleMessage()`, `bulkMessage()`
 * and `message()` are the English phrasing, and these say the same.
 */
suspend fun SubscriptionRefreshReport.localizedSingleMessage(): String = when {
    failures.isNotEmpty() -> failures.first().localizedMessage()
    updatedCount > 0 -> getString(Res.string.refresh_updated)
    else -> getString(Res.string.refresh_unchanged)
}

/** [SubscriptionRefreshReport.bulkMessage] in the user's language. */
suspend fun SubscriptionRefreshReport.localizedBulkMessage(): String = when {
    failures.isNotEmpty() && updatedCount == 0 ->
        if (failures.size == 1) failures.first().localizedMessage()
        else getString(Res.string.refresh_bulk_failed, failures.size, failures.first().localizedMessage())
    failures.isNotEmpty() ->
        getString(Res.string.refresh_bulk_partial, updatedCount, failures.size, failures.first().localizedMessage())
    updatedCount > 0 -> getString(Res.string.refresh_bulk_updated, updatedCount)
    else -> getString(Res.string.refresh_bulk_none)
}

/** [SubscriptionRefreshFailure.message] in the user's language. */
suspend fun SubscriptionRefreshFailure.localizedMessage(): String {
    val status = statusCode?.let { " ($it)" }.orEmpty()
    return when (error) {
        SubscriptionRefreshError.Rejected -> getString(Res.string.refresh_rejected, status)
        SubscriptionRefreshError.ServerError -> getString(Res.string.refresh_server_error, status)
        SubscriptionRefreshError.Unreachable -> getString(Res.string.refresh_unreachable)
        SubscriptionRefreshError.Empty -> getString(Res.string.refresh_empty)
        SubscriptionRefreshError.TooLarge -> getString(Res.string.refresh_too_large)
        SubscriptionRefreshError.Undecryptable -> getString(Res.string.refresh_not_encrypted)
        is SubscriptionRefreshError.DeviceRefused -> error.localizedText()
    }
}

/**
 * Why a list's host refused this device, as the screen says it: the provider's
 * own sentence, in whatever language the provider wrote it, or ours for the
 * kind of refusal in the user's where it sent none.
 *
 * Never the provider's on the iPhone ([providerTextShown]). Ours says the same
 * thing without whatever else a provider's text may say.
 */
suspend fun SubscriptionRefreshError.DeviceRefused.localizedText(): String =
    message.takeIf { it.isNotBlank() && providerTextShown() }
        ?: untilEpochMs?.takeIf { refusal == DeviceRefusal.Paused }
            ?.let { getString(Res.string.refresh_list_paused_until, formatDateTime(it)) }
        ?: getString(refusal.fallbackText())

/** What the app says for a refusal of this kind when the provider said nothing. */
internal fun DeviceRefusal.fallbackText(): StringResource = when (this) {
    DeviceRefusal.LimitReached -> Res.string.refresh_device_limit_reached
    DeviceRefusal.NotSupported -> Res.string.refresh_device_not_supported
    DeviceRefusal.Blocked -> Res.string.refresh_device_blocked
    DeviceRefusal.Ended -> Res.string.refresh_list_ended
    DeviceRefusal.TrafficUsed -> Res.string.refresh_list_traffic_used
    DeviceRefusal.Paused -> Res.string.refresh_list_paused
    DeviceRefusal.Suspended -> Res.string.refresh_list_suspended
}

/**
 * Whether a provider's own text may stand on this platform's screens: its note
 * under a list (`announce`), its block (`sub-info-*`) with any button, and its
 * reason for refusing this device. Not on the iPhone: a provider's text is as
 * often "renew here", and App Review reads a purchase pointer shown in the app as
 * the app's (3.1.1). The one rule both the board and the messages ask.
 *
 * What the app says itself stands everywhere: that a list ends in so many days,
 * and why its host closed it.
 *
 * A server's name and the caption under it stand everywhere: they say which
 * server is which, and with neither a list is a column of protocols.
 */
internal fun providerTextShown(): Boolean = currentUpdatePlatform().os != "ios"
