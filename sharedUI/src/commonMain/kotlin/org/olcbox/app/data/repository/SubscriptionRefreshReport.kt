package org.olcbox.app.data.repository

import org.olcbox.app.data.model.DeviceRefusal
import org.olcbox.app.util.formatDateTime

/**
 * Why a subscription could not be refreshed. Kept as a closed set so the UI can
 * phrase it without the datasource owning user-facing copy.
 */
sealed interface SubscriptionRefreshError {
    /** The server answered, but said the subscription is gone or not allowed. */
    data object Rejected : SubscriptionRefreshError

    /** The server answered with a server-side error. */
    data object ServerError : SubscriptionRefreshError

    /** The request never got an answer (offline, DNS, timeout, blocked). */
    data object Unreachable : SubscriptionRefreshError

    /** The body came through but held no locations we could import. */
    data object Empty : SubscriptionRefreshError

    /** The address asks for an encrypted answer, and what came could not be decrypted. */
    data object Undecryptable : SubscriptionRefreshError

    /** The body is larger than the app reads, so none of it was used. */
    data object TooLarge : SubscriptionRefreshError

    /**
     * The host answered this device, and the answer was no: the list is in use
     * on as many devices as it may be, this one was removed from it, or its
     * provider lets in only an app that names its device ([refusal]). Or the
     * list is closed whatever the device: ended, out of traffic, paused (to
     * [untilEpochMs], where the host said) or suspended. Final:
     * the list keeps no server, and nothing is asked again without the
     * device's id.
     *
     * [message] is the provider's own sentence (`announce`), at most 200
     * characters, and empty when it sent none: the phrasing then falls back to
     * ours for the [refusal] ([DEVICE_LIMIT_REACHED_MESSAGE] or
     * [DEVICE_NOT_SUPPORTED_MESSAGE] or [DEVICE_BLOCKED_MESSAGE] in English).
     */
    data class DeviceRefused(
        val message: String,
        val refusal: DeviceRefusal = DeviceRefusal.LimitReached,
        val untilEpochMs: Long? = null
    ) : SubscriptionRefreshError
}

/**
 * What a refusal at the list's device limit says when the provider said
 * nothing, and on iOS, where the provider's words are never shown, always. The
 * host sends the same flag for a device the provider removed from the list, so
 * the words fit both: no place, whichever the reason.
 */
const val DEVICE_LIMIT_REACHED_MESSAGE = "This list has no place for this device. Ask your provider."

/** What a refusal of a request whose device the provider could not read says when it said nothing. */
const val DEVICE_NOT_SUPPORTED_MESSAGE =
    "The provider could not read this device's id. Refresh the list; if it stays so, ask your provider."

/** What a refusal of a device the provider blocked says when it said nothing. */
const val DEVICE_BLOCKED_MESSAGE = "Your provider has blocked this device. Ask your provider."

/** What a list that is closed whatever the device says when its provider said nothing. */
const val LIST_ENDED_MESSAGE = "This list has ended. Ask your provider."
const val LIST_TRAFFIC_USED_MESSAGE = "This list's traffic is used up. Ask your provider."
const val LIST_PAUSED_MESSAGE = "Your provider has paused this list."
const val LIST_SUSPENDED_MESSAGE = "Your provider has closed access to this list. Ask your provider."

data class SubscriptionRefreshFailure(
    val url: String,
    val error: SubscriptionRefreshError,
    /** HTTP status when there was one — sharpens "Rejected"/"ServerError". */
    val statusCode: Int? = null
) {
    /** One line for a toast/snackbar. */
    fun message(): String = when (error) {
        SubscriptionRefreshError.Rejected ->
            "Your provider's server refused the list${statusCode?.let { " ($it)" }.orEmpty()}. Ask your provider if it is still valid."
        SubscriptionRefreshError.ServerError ->
            "The server that holds your list has a problem${statusCode?.let { " ($it)" }.orEmpty()}. Try again later."
        SubscriptionRefreshError.Unreachable ->
            "Could not reach the server that holds your list. Check your internet connection and try again."
        SubscriptionRefreshError.Empty ->
            "This list has no servers. Ask your provider."
        SubscriptionRefreshError.TooLarge ->
            "This list is too large to load. Ask your provider."
        SubscriptionRefreshError.Undecryptable ->
            "This list should come encrypted and does not. It was not used. Try another network, or ask your provider."
        is SubscriptionRefreshError.DeviceRefused -> error.message.ifBlank {
            when (error.refusal) {
                DeviceRefusal.LimitReached -> DEVICE_LIMIT_REACHED_MESSAGE
                DeviceRefusal.NotSupported -> DEVICE_NOT_SUPPORTED_MESSAGE
                DeviceRefusal.Blocked -> DEVICE_BLOCKED_MESSAGE
                DeviceRefusal.Ended -> LIST_ENDED_MESSAGE
                DeviceRefusal.TrafficUsed -> LIST_TRAFFIC_USED_MESSAGE
                DeviceRefusal.Paused ->
                    error.untilEpochMs?.let { "Your provider has paused this list until ${formatDateTime(it)}." }
                        ?: LIST_PAUSED_MESSAGE
                DeviceRefusal.Suspended -> LIST_SUSPENDED_MESSAGE
            }
        }
    }
}

/**
 * Outcome of a refresh run.
 *
 * The old API returned a bare count, so "nothing changed" and "the token was
 * revoked" produced the same message and users read both as the app being broken.
 */
data class SubscriptionRefreshReport(
    val updatedCount: Int = 0,
    val failures: List<SubscriptionRefreshFailure> = emptyList(),
    /**
     * Whether the selected server was one of a list whose host refused this
     * device in this run. The refusal took it away with the rest of its list,
     * and nothing is selected in its place until the person chooses (the
     * bundle's `selectionWithdrawn`). A tunnel running on that server is not
     * stopped or started again for it, and keeps the server only until the
     * platform next starts it, on a network change, a reconnect or a new line:
     * that start then finds no location and says so, where it would otherwise
     * have carried the session onto a server nobody chose. See
     * [restartsRunningTunnel].
     */
    val refusedSelection: Boolean = false,
    /**
     * Whether this refresh changed what is selected: the selected server's
     * config as the refresh stored it against the one selected in the store
     * when the answers were merged into it, both read with the store's lock
     * held. So when the selected server came back with its config changed,
     * when it was gone from its list and the selection moved to another, and
     * when a refusal of its list left nothing selected. False for a refresh
     * that stored nothing.
     *
     * It is the refresh that says it and not a screen, because a refresh does
     * not keep the store while it downloads: a server picked meanwhile is
     * between a screen's look before the refresh and its look after, and is
     * not the refresh's doing. Whoever picked it starts the tunnel again for
     * it. See [restartsRunningTunnel].
     */
    val selectionChanged: Boolean = false
) {
    val hasFailures: Boolean get() = failures.isNotEmpty()

    /**
     * Whether this refresh is a reason to start a running tunnel again: the one
     * rule every screen that refreshes the lists asks, the home screen and the
     * settings screens on Android, iOS and the desktop.
     *
     * Never while nothing is selected ([hasSelection], the selection as the
     * refresh left it): a start would find no location and take down a
     * session the host still carries, for nothing: on Android the transports
     * stop and the tunnel holds, on iOS and the desktop the session ends. That
     * is so after the refusal that withdrew the selection ([refusedSelection])
     * and after every refresh until the person chooses again, a refresh of
     * another list included. Otherwise when the selected location's own config
     * moved in the refresh ([selectionMoved]): the home screen passes what the
     * refresh says of itself ([selectionChanged]); a screen that does not ask
     * passes null and starts the tunnel again after every refresh, as the
     * settings screens always have.
     */
    fun restartsRunningTunnel(hasSelection: Boolean, selectionMoved: Boolean? = null): Boolean =
        hasSelection && !refusedSelection && (selectionMoved ?: true)

    /** Message for refreshing one server list. */
    fun singleMessage(): String = when {
        failures.isNotEmpty() -> failures.first().message()
        updatedCount > 0 -> "Server list updated"
        else -> "Server list unchanged"
    }

    /** Message for refreshing everything at once. */
    fun bulkMessage(): String = when {
        failures.isNotEmpty() && updatedCount == 0 ->
            if (failures.size == 1) failures.first().message()
            else "${failures.size} server lists were not updated. ${failures.first().message()}"
        failures.isNotEmpty() ->
            "Updated $updatedCount, ${failures.size} not updated. ${failures.first().message()}"
        updatedCount > 0 -> "Server lists updated: $updatedCount"
        else -> "No server lists to update"
    }

    companion object {
        val EMPTY = SubscriptionRefreshReport()
    }
}

/**
 * What an import came to.
 *
 * [imported] is what [LocationsRepository.importText] answers: whether locations
 * were stored. [refused] is set when the list's host refused this device; the
 * list is then stored with no servers (see `RefusedList`) and [imported] is
 * false, for nothing that can be connected to was added.
 */
data class ImportReport(
    val imported: Boolean,
    val refused: SubscriptionRefreshError.DeviceRefused? = null,
    /** Why a link that was asked for gave no list, when the answer says. Null for a text that holds no link. */
    val failure: SubscriptionRefreshFailure? = null,
    /** The list named more servers than one list may bring, and the rest were left out. */
    val leftOut: Boolean = false,
    /** Lines with a link that brought no server, by why. */
    val refusedLines: RefusedLines = RefusedLines(),
    /** How many servers the import brought, where [refusedLines] counts any. */
    val added: Int = 0
)

/** Lines of an import that are links and brought no server: counts only, never what a line says. */
data class RefusedLines(
    /** A kind of link the app does not read. */
    val notSupported: Int = 0,
    /** A kind it reads, written so that it cannot be read. */
    val damaged: Int = 0,
    /** A server on this device, which a list may not name. */
    val thisDevice: Int = 0
) {
    val total: Int get() = notSupported + damaged + thisDevice
}
