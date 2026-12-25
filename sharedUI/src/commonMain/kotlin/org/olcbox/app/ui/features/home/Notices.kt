package org.olcbox.app.ui.features.home

import androidx.compose.runtime.Composable
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.admin_password_ahead
import multiplatform_app.sharedui.generated.resources.admin_rights_refused
import multiplatform_app.sharedui.generated.resources.admin_rights_refused_no_proxy
import multiplatform_app.sharedui.generated.resources.kill_switch_blocked
import multiplatform_app.sharedui.generated.resources.kill_switch_blocked_mac
import multiplatform_app.sharedui.generated.resources.line_carries_nothing
import multiplatform_app.sharedui.generated.resources.olcrtc_failure_key
import multiplatform_app.sharedui.generated.resources.olcrtc_failure_key_gone
import multiplatform_app.sharedui.generated.resources.olcrtc_failure_no_peer
import multiplatform_app.sharedui.generated.resources.olcrtc_failure_protocol
import multiplatform_app.sharedui.generated.resources.olcrtc_failure_silent
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.vpn.ADMIN_PASSWORD_AHEAD
import org.olcbox.app.vpn.ADMIN_RIGHTS_REFUSED
import org.olcbox.app.vpn.ADMIN_RIGHTS_REFUSED_NO_PROXY
import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC
import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC_MAC
import org.olcbox.app.vpn.OlcrtcFailure

/**
 * A notice in the user's language.
 *
 * The failures the app classifies itself ([OlcrtcFailure]) are fixed English
 * sentences that the state logic compares against, so they stay the identity and
 * are translated here, where they are shown. Anything else — a platform's own
 * message, an exception's — is shown as it came.
 */
@Composable
internal fun localizedNotice(text: String): String = NOTICES[text]?.let { stringResource(it) } ?: text

internal val NOTICES: Map<String, StringResource> = mapOf(
    OlcrtcFailure.PROTOCOL to Res.string.olcrtc_failure_protocol,
    OlcrtcFailure.KEY to Res.string.olcrtc_failure_key,
    OlcrtcFailure.SILENT to Res.string.olcrtc_failure_silent,
    OlcrtcFailure.KEY_GONE to Res.string.olcrtc_failure_key_gone,
    OlcrtcFailure.NO_PEER to Res.string.olcrtc_failure_no_peer,
    OlcrtcFailure.NOTHING_BACK to Res.string.line_carries_nothing,
    // A desktop's No to the administrator question, and the word before Linux asks.
    ADMIN_RIGHTS_REFUSED to Res.string.admin_rights_refused,
    ADMIN_RIGHTS_REFUSED_NO_PROXY to Res.string.admin_rights_refused_no_proxy,
    ADMIN_PASSWORD_AHEAD to Res.string.admin_password_ahead,
    // A desktop's kill switch, holding traffic with no tunnel up: Linux's, and the Mac's.
    KILL_SWITCH_HOLDS_TRAFFIC to Res.string.kill_switch_blocked,
    KILL_SWITCH_HOLDS_TRAFFIC_MAC to Res.string.kill_switch_blocked_mac
)
