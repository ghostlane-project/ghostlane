package org.olcbox.app.data.model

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
