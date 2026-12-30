package org.olcbox.app.ui.features.home

import androidx.compose.runtime.Composable
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.failure_generic
import multiplatform_app.sharedui.generated.resources.failure_no_network
import multiplatform_app.sharedui.generated.resources.failure_too_slow
import multiplatform_app.sharedui.generated.resources.failure_port_taken
import multiplatform_app.sharedui.generated.resources.failure_no_server
import multiplatform_app.sharedui.generated.resources.failure_android_not_allowed
import multiplatform_app.sharedui.generated.resources.failure_apps_not_picked
import multiplatform_app.sharedui.generated.resources.failure_apps_gone
import multiplatform_app.sharedui.generated.resources.failure_still_closing
import multiplatform_app.sharedui.generated.resources.failure_taken_over
import multiplatform_app.sharedui.generated.resources.failure_app_incomplete
import multiplatform_app.sharedui.generated.resources.failure_proxy_address
import multiplatform_app.sharedui.generated.resources.failure_vpn_mode_only
import multiplatform_app.sharedui.generated.resources.failure_ios_not_allowed
import multiplatform_app.sharedui.generated.resources.failure_ios_stopped
import multiplatform_app.sharedui.generated.resources.failure_ios_not_started
import multiplatform_app.sharedui.generated.resources.failure_not_prepared
import multiplatform_app.sharedui.generated.resources.admin_password_ahead
import multiplatform_app.sharedui.generated.resources.admin_rights_refused
import multiplatform_app.sharedui.generated.resources.admin_rights_refused_no_proxy
import multiplatform_app.sharedui.generated.resources.kill_switch_blocked
import multiplatform_app.sharedui.generated.resources.kill_switch_blocked_mac
import multiplatform_app.sharedui.generated.resources.kill_switch_blocked_windows
import multiplatform_app.sharedui.generated.resources.guide_url
import multiplatform_app.sharedui.generated.resources.java_options_refused
import multiplatform_app.sharedui.generated.resources.windows_hold_refused
import multiplatform_app.sharedui.generated.resources.line_carries_nothing
import multiplatform_app.sharedui.generated.resources.olcrtc_failure_key
import multiplatform_app.sharedui.generated.resources.olcrtc_failure_key_gone
import multiplatform_app.sharedui.generated.resources.olcrtc_failure_no_peer
import multiplatform_app.sharedui.generated.resources.olcrtc_failure_not_the_server
import multiplatform_app.sharedui.generated.resources.olcrtc_failure_protocol
import multiplatform_app.sharedui.generated.resources.olcrtc_failure_silent
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.vpn.ADMIN_PASSWORD_AHEAD
import org.olcbox.app.vpn.ADMIN_RIGHTS_REFUSED
import org.olcbox.app.vpn.ADMIN_RIGHTS_REFUSED_NO_PROXY
import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC
import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC_MAC
import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC_WINDOWS
import org.olcbox.app.vpn.JAVA_OPTIONS_REFUSED
import org.olcbox.app.vpn.WINDOWS_HOLD_REFUSED
import org.olcbox.app.vpn.OlcrtcFailure

/**
 * A notice in the user's language.
 *
 * The failures the app classifies itself ([OlcrtcFailure]) are fixed English
 * sentences that the state logic compares against, so they stay the identity and
 * are translated here, where they are shown. What the platform reports is mapped
 * to one of them before it gets here ([OlcrtcFailure.describe]); any other text
 * was written for the person where it was made, and is shown as it came.
 */
@Composable
internal fun localizedNotice(text: String): String = NOTICES[text]?.let { stringResource(it) } ?: text

/** [localizedNotice] for what is said outside a composition. */
internal suspend fun noticeText(text: String): String = NOTICES[text]?.let { getString(it) } ?: text

/**
 * Messages with nothing to read further: the network they speak of is the one a page would come over, or the next step
 * is on the screen already.
 */
private val WITHOUT_GUIDE = setOf(
    OlcrtcFailure.NO_NETWORK,
    KILL_SWITCH_HOLDS_TRAFFIC,
    KILL_SWITCH_HOLDS_TRAFFIC_MAC,
    KILL_SWITCH_HOLDS_TRAFFIC_WINDOWS,
    ADMIN_PASSWORD_AHEAD
)

/**
 * Where the guide's page on the app's messages explains [text]: the anchor above that message's heading, the name of its
 * string with hyphens. It stays when the sentence is worded anew, so an older app still lands on it. Null for a text the
 * app did not write itself. scripts/check-docs.py holds the page to these names in every language.
 */
internal fun noticeAnchor(text: String): String? =
    NOTICES[text]?.takeIf { text !in WITHOUT_GUIDE }?.key?.replace('_', '-')

/** The address of [noticeAnchor] in the language of the app, or in English where the guide has none. */
@Composable
internal fun noticeGuideUrl(text: String): String? = noticeAnchor(text)?.let { anchor ->
    stringResource(Res.string.guide_url) + "guide/troubleshooting/#" + anchor
}

internal val NOTICES: Map<String, StringResource> = mapOf(
    OlcrtcFailure.PROTOCOL to Res.string.olcrtc_failure_protocol,
    OlcrtcFailure.KEY to Res.string.olcrtc_failure_key,
    OlcrtcFailure.SILENT to Res.string.olcrtc_failure_silent,
    OlcrtcFailure.KEY_GONE to Res.string.olcrtc_failure_key_gone,
    OlcrtcFailure.NO_PEER to Res.string.olcrtc_failure_no_peer,
    OlcrtcFailure.NOT_THE_SERVER to Res.string.olcrtc_failure_not_the_server,
    OlcrtcFailure.NOTHING_BACK to Res.string.line_carries_nothing,
    OlcrtcFailure.TAKEN_OVER to Res.string.failure_taken_over,
    OlcrtcFailure.GENERIC to Res.string.failure_generic,
    OlcrtcFailure.NO_NETWORK to Res.string.failure_no_network,
    OlcrtcFailure.TOO_SLOW to Res.string.failure_too_slow,
    OlcrtcFailure.PORT_TAKEN to Res.string.failure_port_taken,
    OlcrtcFailure.NO_SERVER to Res.string.failure_no_server,
    OlcrtcFailure.ANDROID_NOT_ALLOWED to Res.string.failure_android_not_allowed,
    OlcrtcFailure.APPS_NOT_PICKED to Res.string.failure_apps_not_picked,
    OlcrtcFailure.APPS_GONE to Res.string.failure_apps_gone,
    OlcrtcFailure.STILL_CLOSING to Res.string.failure_still_closing,
    OlcrtcFailure.APP_INCOMPLETE to Res.string.failure_app_incomplete,
    OlcrtcFailure.PROXY_ADDRESS to Res.string.failure_proxy_address,
    OlcrtcFailure.VPN_MODE_ONLY to Res.string.failure_vpn_mode_only,
    OlcrtcFailure.IOS_NOT_ALLOWED to Res.string.failure_ios_not_allowed,
    OlcrtcFailure.IOS_STOPPED to Res.string.failure_ios_stopped,
    OlcrtcFailure.IOS_NOT_STARTED to Res.string.failure_ios_not_started,
    OlcrtcFailure.NOT_PREPARED to Res.string.failure_not_prepared,
    // A desktop's No to the administrator question, and the word before Linux asks.
    ADMIN_RIGHTS_REFUSED to Res.string.admin_rights_refused,
    ADMIN_RIGHTS_REFUSED_NO_PROXY to Res.string.admin_rights_refused_no_proxy,
    ADMIN_PASSWORD_AHEAD to Res.string.admin_password_ahead,
    // A desktop's kill switch, holding traffic with no tunnel up: Linux's, and the Mac's.
    KILL_SWITCH_HOLDS_TRAFFIC to Res.string.kill_switch_blocked,
    KILL_SWITCH_HOLDS_TRAFFIC_MAC to Res.string.kill_switch_blocked_mac,
    KILL_SWITCH_HOLDS_TRAFFIC_WINDOWS to Res.string.kill_switch_blocked_windows,
    // Windows: what stops an elevated start, and a tunnel that came up without its block.
    JAVA_OPTIONS_REFUSED to Res.string.java_options_refused,
    WINDOWS_HOLD_REFUSED to Res.string.windows_hold_refused
)
