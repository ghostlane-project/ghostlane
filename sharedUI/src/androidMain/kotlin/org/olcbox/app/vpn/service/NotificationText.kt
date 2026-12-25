package org.olcbox.app.vpn.service

import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.blocked_no_location
import multiplatform_app.sharedui.generated.resources.blocked_no_server_picked
import multiplatform_app.sharedui.generated.resources.notification_channel_description
import multiplatform_app.sharedui.generated.resources.notification_connected_to
import multiplatform_app.sharedui.generated.resources.notification_connecting
import multiplatform_app.sharedui.generated.resources.notification_connection_failed
import multiplatform_app.sharedui.generated.resources.notification_holding
import multiplatform_app.sharedui.generated.resources.notification_lists_not_applied
import multiplatform_app.sharedui.generated.resources.notification_proxy_connected
import multiplatform_app.sharedui.generated.resources.notification_reconnecting
import multiplatform_app.sharedui.generated.resources.notification_split_error
import multiplatform_app.sharedui.generated.resources.notification_stop
import multiplatform_app.sharedui.generated.resources.notification_title_proxy
import multiplatform_app.sharedui.generated.resources.notification_verifying
import multiplatform_app.sharedui.generated.resources.notification_vpn_connected
import multiplatform_app.sharedui.generated.resources.notification_waiting_network
import multiplatform_app.sharedui.generated.resources.notification_waiting_transport
import org.jetbrains.compose.resources.StringResource

/**
 * Every sentence the service's notification can show, so that none can be said
 * without a translation: a text that is not here does not compile. [english] is
 * what is shown until the words of the user's language have been read.
 */
internal enum class NotificationText(val resource: StringResource, val english: String) {
    Connecting(Res.string.notification_connecting, "Connecting…"),
    Reconnecting(Res.string.notification_reconnecting, "Reconnecting…"),
    Holding(Res.string.notification_holding, "Reconnecting. Apps on the VPN wait. Press Stop to use them without it."),
    WaitingForNetwork(Res.string.notification_waiting_network, "Waiting for network…"),
    LookingForRoute(Res.string.notification_waiting_transport, "Looking for a working route…"),
    Checking(Res.string.notification_verifying, "Checking the connection…"),
    VpnConnected(Res.string.notification_vpn_connected, "VPN connected"),
    ProxyConnected(Res.string.notification_proxy_connected, "Proxy connected"),
    ConnectedTo(Res.string.notification_connected_to, "Connected to %1\$s"),
    ListsNotApplied(
        Res.string.notification_lists_not_applied,
        "Connected. The new app list could not be applied; the VPN keeps the previous one."
    ),
    ConnectionFailed(Res.string.notification_connection_failed, "Could not connect. Open Ghostlane."),
    AppListFailed(Res.string.notification_split_error, "Could not use your app list. Open Ghostlane."),
    NoLocation(Res.string.blocked_no_location, "Add a server first"),
    NoServerPicked(Res.string.blocked_no_server_picked, "Pick a server"),
    ProxyTitle(Res.string.notification_title_proxy, "Ghostlane proxy"),
    Stop(Res.string.notification_stop, "Stop"),
    ChannelDescription(
        Res.string.notification_channel_description,
        "Shows whether the VPN is connected, with a Stop button."
    )
}
