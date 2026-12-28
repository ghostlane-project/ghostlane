package org.olcbox.app.data.model

import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.transportKind

/**
 * Whether a list's settings are hidden from the person: its server detail, its
 * share and QR, its router export. One rule for every reason a list is hidden.
 *
 * An encrypted list is (it arrived as an [originLink], or its [url] asks for an
 * encrypted body: `crypt=1`, the mark of lists imported before the link was
 * kept), and so is a list whose host sent `hide-settings` ([hideSettings], from
 * `SubscriptionMetadata`). The screens ask this and nothing else, so a new
 * reason is added here once. It hides from the screen; it is no secret: the
 * list is on the person's own device.
 */
fun listSettingsHidden(url: String?, originLink: String?, hideSettings: Boolean): Boolean =
    !originLink.isNullOrBlank() || url?.contains("crypt=1") == true || hideSettings

/** [listSettingsHidden] for a list's server, as stored. */
fun LocationEntry.settingsHidden(): Boolean =
    listSettingsHidden(subscriptionUrl, subscriptionOriginLink, metadata?.subscription?.hideSettings == true)

/** [listSettingsHidden] for a list whose host refused this device. */
fun RefusedList.settingsHidden(): Boolean =
    listSettingsHidden(subscriptionUrl, subscriptionOriginLink, subscription?.hideSettings == true)

/**
 * The name to say of a server: on its card, in the status strip, in the tray and
 * in a notification, which others can read over the person's shoulder or on a
 * locked screen. A line that came without a name is called by its address, and a
 * hidden list's address is what is hidden: such a server is called by what it
 * speaks ("VLESS · Reality").
 */
fun LocationConfig.shownName(hidden: Boolean): String {
    val name = relayName(displayName().trim())
    if (!hidden) return name
    val addresses = failoverRooms() + id.trim() + id.trim().substringBeforeLast(':')
    return if (addresses.none { it.equals(name, ignoreCase = true) }) name
    else protocolLabels().joinToString(" · ")
}

/**
 * A list names a relay line after the route it stands beside, `ES Direct · Relay`, and that name joins the two
 * (TransportGroup). A person reads `ES · Relay`: the line goes through a relay, so it is not a direct one.
 */
private fun LocationConfig.relayName(name: String): String =
    if (name.endsWith(" Direct · Relay") && transportKind() == TransportKind.Relay) {
        name.removeSuffix(" Direct · Relay") + " · Relay"
    } else {
        name
    }

/** [shownName] for a server as stored. */
fun LocationEntry.shownName(): String =
    location.copy(name = name.ifBlank { location.name }).shownName(settingsHidden())
