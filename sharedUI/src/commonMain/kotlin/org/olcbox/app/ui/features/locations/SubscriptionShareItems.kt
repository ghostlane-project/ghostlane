package org.olcbox.app.ui.features.locations

import org.olcbox.app.data.model.listSettingsHidden
import org.olcbox.app.data.share.SubscriptionShareItem

/**
 * The Server lists rows, built from what the UI already holds.
 *
 * One function rather than the three hand-written copies it replaces — desktop
 * `main.kt`, `iosMain/MainViewController.kt` and `androidMain/AndroidMainScreen.kt`
 * each had their own. They now have to agree about which subscriptions arrived
 * encrypted, and three copies of a privacy rule do not stay in agreement.
 */
fun subscriptionShareItems(items: List<LocationItem>): List<SubscriptionShareItem> {
    return items
        .mapNotNull { item ->
            val url = item.subscriptionUrl
                ?.trim()
                ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                ?: return@mapNotNull null
            url to item
        }
        .groupBy({ it.first }, { it.second })
        .entries
        .sortedBy { it.key }
        .map { (url, grouped) ->
            val metadata = grouped.firstNotNullOfOrNull { it.metadata?.subscription }
            SubscriptionShareItem(
                url = url,
                name = metadata?.name?.takeIf { it.isNotBlank() } ?: grouped.first().fullName,
                updateIntervalHours = metadata?.updateIntervalHours,
                lastRefreshAtEpochMs = metadata?.lastRefreshAtEpochMs,
                locationCount = grouped.size,
                originLink = grouped.firstNotNullOfOrNull { it.subscriptionOriginLink },
                hidden = grouped.any { it.metadata?.subscription?.hideSettings == true }
            )
        }
}

/**
 * Whether this list's settings are hidden from the person (it is encrypted, or
 * its host sent `hide-settings`): the one switch the screens ask before they
 * draw a server's detail, a share, a QR code or a router export.
 */
fun LocationItem.settingsHidden(): Boolean =
    listSettingsHidden(subscriptionUrl, subscriptionOriginLink, metadata?.subscription?.hideSettings == true)

/**
 * Whether the host of this server's list asked for its details to stay off the
 * screen (`hide-settings`). An encrypted list is not this: what the admin gate
 * opens of it, it opens as before.
 */
fun LocationItem.hiddenBySeller(): Boolean = metadata?.subscription?.hideSettings == true

/**
 * Whether a server's detail may be opened (the per-server editor, with its room,
 * key and its share): only where the admin gate is open ([admin], what
 * `AdminState.plumbingVisible` says), and never for a server whose list's host
 * sent `hide-settings`. A server that is not there offers none.
 */
fun LocationItem?.offersServerDetail(admin: Boolean): Boolean =
    admin && this != null && !hiddenBySeller()
