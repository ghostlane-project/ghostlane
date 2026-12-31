package org.olcbox.app.ui.components

import multiplatform_app.sharedui.generated.resources.socks_open_on_computer
import multiplatform_app.sharedui.generated.resources.theme_system
import multiplatform_app.sharedui.generated.resources.theme_light
import multiplatform_app.sharedui.generated.resources.theme_dark
import multiplatform_app.sharedui.generated.resources.settings_theme
import org.olcbox.app.ui.components.kit.PkSecretScreen
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.ui.theme.AppLook
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.draw.rotate
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import org.olcbox.app.ui.components.kit.PkDialogText
import org.olcbox.app.ui.components.kit.PkDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import multiplatform_app.sharedui.generated.resources.settings_general
import multiplatform_app.sharedui.generated.resources.settings_help
import multiplatform_app.sharedui.generated.resources.help_feedback
import multiplatform_app.sharedui.generated.resources.help_url
import multiplatform_app.sharedui.generated.resources.guide
import multiplatform_app.sharedui.generated.resources.guide_note
import multiplatform_app.sharedui.generated.resources.guide_url
import multiplatform_app.sharedui.generated.resources.privacy_policy
import multiplatform_app.sharedui.generated.resources.source_code
import multiplatform_app.sharedui.generated.resources.sub_connect_on_launch
import multiplatform_app.sharedui.generated.resources.sub_ping_on_launch
import multiplatform_app.sharedui.generated.resources.sub_smart_connect
import multiplatform_app.sharedui.generated.resources.sub_smart_connect_note
import multiplatform_app.sharedui.generated.resources.sub_smart_connect_session_note
import multiplatform_app.sharedui.generated.resources.sub_smart_connect_session_note_ios
import multiplatform_app.sharedui.generated.resources.logs_scrubbed
import multiplatform_app.sharedui.generated.resources.lan_health_checking
import multiplatform_app.sharedui.generated.resources.lan_health_healthy
import multiplatform_app.sharedui.generated.resources.lan_health_stopped
import multiplatform_app.sharedui.generated.resources.lan_health_unavailable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.outlined.Home
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.unit.Dp
import org.olcbox.app.ui.components.kit.pkTvFocus
import org.olcbox.app.ui.features.home.components.LogsContent
import org.olcbox.app.ui.features.home.components.PkSheetButton
import org.olcbox.app.util.formatDateTime
import org.olcbox.app.vpn.LanHealth
import androidx.compose.foundation.layout.FlowRow
import multiplatform_app.sharedui.generated.resources.router_export
import multiplatform_app.sharedui.generated.resources.encrypted_link
import multiplatform_app.sharedui.generated.resources.list_hidden_by_provider
import multiplatform_app.sharedui.generated.resources.Res
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.action_cancel
import multiplatform_app.sharedui.generated.resources.action_check_now
import multiplatform_app.sharedui.generated.resources.action_qr_share
import multiplatform_app.sharedui.generated.resources.action_refresh
import multiplatform_app.sharedui.generated.resources.action_remove
import multiplatform_app.sharedui.generated.resources.action_save
import multiplatform_app.sharedui.generated.resources.action_share
import multiplatform_app.sharedui.generated.resources.connection_mode
import multiplatform_app.sharedui.generated.resources.connection_mode_local_socks
import multiplatform_app.sharedui.generated.resources.connection_mode_proxy
import multiplatform_app.sharedui.generated.resources.connection_settings_title
import multiplatform_app.sharedui.generated.resources.connection_system_tunnel
import multiplatform_app.sharedui.generated.resources.default_interval
import multiplatform_app.sharedui.generated.resources.field_generated_password
import multiplatform_app.sharedui.generated.resources.field_listen_address
import multiplatform_app.sharedui.generated.resources.field_password
import multiplatform_app.sharedui.generated.resources.field_port
import multiplatform_app.sharedui.generated.resources.field_username
import multiplatform_app.sharedui.generated.resources.hide_password
import multiplatform_app.sharedui.generated.resources.hours_short
import multiplatform_app.sharedui.generated.resources.https_sources
import multiplatform_app.sharedui.generated.resources.kill_switch
import multiplatform_app.sharedui.generated.resources.kill_switch_note
import multiplatform_app.sharedui.generated.resources.kill_switch_note_ios
import multiplatform_app.sharedui.generated.resources.kill_switch_note_mac
import multiplatform_app.sharedui.generated.resources.kill_switch_note_windows
import multiplatform_app.sharedui.generated.resources.lan_choose_interface
import multiplatform_app.sharedui.generated.resources.lan_connect_first
import multiplatform_app.sharedui.generated.resources.lan_endpoint
import multiplatform_app.sharedui.generated.resources.lan_regenerate
import multiplatform_app.sharedui.generated.resources.lan_selected_interface
import multiplatform_app.sharedui.generated.resources.lan_share_off_by_default
import multiplatform_app.sharedui.generated.resources.lan_share_title
import multiplatform_app.sharedui.generated.resources.lan_sharing
import multiplatform_app.sharedui.generated.resources.lan_socks_warning
import multiplatform_app.sharedui.generated.resources.lan_use_interface
import multiplatform_app.sharedui.generated.resources.last_refresh_at
import multiplatform_app.sharedui.generated.resources.listen_address_required
import multiplatform_app.sharedui.generated.resources.locations_count
import multiplatform_app.sharedui.generated.resources.no_server_lists
import multiplatform_app.sharedui.generated.resources.no_server_lists_hint
import multiplatform_app.sharedui.generated.resources.not_refreshed_yet
import multiplatform_app.sharedui.generated.resources.password_required
import multiplatform_app.sharedui.generated.resources.port_range_hint
import multiplatform_app.sharedui.generated.resources.port_required
import multiplatform_app.sharedui.generated.resources.proxy_credentials
import multiplatform_app.sharedui.generated.resources.proxy_endpoint
import multiplatform_app.sharedui.generated.resources.regenerate_password
import multiplatform_app.sharedui.generated.resources.remove_server_list_question
import multiplatform_app.sharedui.generated.resources.remove_list_body
import multiplatform_app.sharedui.generated.resources.remove_server_list_body
import multiplatform_app.sharedui.generated.resources.saving_restarts_connection
import multiplatform_app.sharedui.generated.resources.server_lists_sharing_title
import multiplatform_app.sharedui.generated.resources.settings_app_log
import multiplatform_app.sharedui.generated.resources.settings_app_log_value
import multiplatform_app.sharedui.generated.resources.settings_app_updates
import multiplatform_app.sharedui.generated.resources.settings_connection
import multiplatform_app.sharedui.generated.resources.settings_hide_dock
import multiplatform_app.sharedui.generated.resources.settings_hide_dock_note
import multiplatform_app.sharedui.generated.resources.settings_replay_first_run
import multiplatform_app.sharedui.generated.resources.settings_routing
import multiplatform_app.sharedui.generated.resources.settings_server_list_updates
import multiplatform_app.sharedui.generated.resources.settings_server_lists
import multiplatform_app.sharedui.generated.resources.outside_apps_title
import multiplatform_app.sharedui.generated.resources.settings_title
import multiplatform_app.sharedui.generated.resources.settings_quit_note
import multiplatform_app.sharedui.generated.resources.tray_quit
import multiplatform_app.sharedui.generated.resources.show_password
import multiplatform_app.sharedui.generated.resources.socks_lan_sharing
import multiplatform_app.sharedui.generated.resources.socks_proxy
import multiplatform_app.sharedui.generated.resources.unsaved_change
import multiplatform_app.sharedui.generated.resources.updates_check_interval
import multiplatform_app.sharedui.generated.resources.updates_current_version
import multiplatform_app.sharedui.generated.resources.updates_last_check
import multiplatform_app.sharedui.generated.resources.updates_not_checked
import multiplatform_app.sharedui.generated.resources.username_required
import org.jetbrains.compose.resources.pluralStringResource
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.CurrentAppInfo
import org.olcbox.app.admin.AdminState
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.share.SubscriptionShareItem
import org.olcbox.app.ui.components.kit.pkSubscriptionSourceLine
import org.olcbox.app.ui.components.kit.PkBrand
import org.olcbox.app.ui.components.kit.PkScreenHeader
import org.olcbox.app.ui.components.kit.PkSectionEyebrow
import org.olcbox.app.ui.components.kit.PkSectionLabel
import org.olcbox.app.ui.components.kit.pkMono
import org.olcbox.app.ui.components.kit.pkTied
import org.olcbox.app.ui.components.kit.pkPageMargins
import org.olcbox.app.ui.components.kit.pkScreenBackground
import org.olcbox.app.ui.components.kit.pkTopBarsPadding
import org.olcbox.app.ui.components.kit.pkVersionLine
import org.olcbox.app.ui.theme.LocalPkPalette
import org.olcbox.app.update.AppUpdateInfo
import org.olcbox.app.update.currentUpdatePlatform
import org.olcbox.app.update.AppUpdateSettings

/**
 * One way this platform can carry traffic, for the Connection Mode chooser.
 *
 * Platform-neutral on purpose: Android already has `AndroidConnectionMode` and
 * the desktop now has `DesktopConnectionMode`, and both mean the same two
 * things. This is the shape the shared screen renders, so one explanation and
 * one set of words cover every platform that has a choice to offer.
 */
data class ApplicationConnectionModeOption(
    val id: String,
    val title: String,
    val summary: String,
    val enabled: Boolean = true,
    /** Shown in place of [summary] when the option cannot be picked yet. */
    val disabledReason: String? = null,
    /**
     * Set where pressing the disabled card does what makes it pickable (the
     * Mac's tunnel helper): the card says this and starts it, so nobody is sent
     * to look for the row that does.
     */
    val installSummary: String? = null
)

data class ApplicationSocksProxySettings(
    val host: String = "127.0.0.1",
    val port: Int = DEFAULT_PORT,
    val username: String = "",
    val password: String = "",
    val lanSharingSupported: Boolean = false,
    val shareOnLan: Boolean = false,
    val lanAddress: String = "",
    val lanPort: Int = 10818,
    val lanUsername: String = "",
    val lanPassword: String = "",
    val lanAddresses: List<String> = emptyList(),
    val lanEndpoint: String? = null,
    val lanHealth: LanHealth? = null,
    val lanSecurityNotice: String? = null,
    /**
     * The port local programs reach the line on right now, where that is not
     * [port]: the row names it while it is set. Never saved.
     */
    val livePort: Int? = null
) {
    companion object {
        const val DEFAULT_PORT = 10808
        const val MIN_PORT = 1024
        const val MAX_PORT = 65535
        const val MAX_CREDENTIAL_LENGTH = 64

        fun isValidPort(port: Int): Boolean = port in MIN_PORT..MAX_PORT
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun ApplicationSettingsSheet(
    updateSettings: AppUpdateSettings,
    updateStatusText: String?,
    updateDownloadProgress: Float?,
    updateOffer: AppUpdateInfo?,
    subscriptions: List<SubscriptionShareItem>,
    // A flow, not a list: the page that shows the lines is the only reader, so
    // a line arriving does not redraw the caller's whole screen.
    logs: StateFlow<List<String>>,
    connectionSummary: String,
    connectionDetails: List<Pair<String, String>>,
    socksProxySettings: ApplicationSocksProxySettings? = null,
    isConnectionActive: Boolean = false,
    /**
     * How this platform actually carries traffic. The defaults describe the
     * in-app SOCKS endpoint the desktop build still uses; a platform that
     * carries the whole device through a tun says so instead, rather than
     * inheriting copy that stopped being true for it.
     */
    connectionModeTitle: String = stringResource(Res.string.connection_mode_proxy),
    connectionModeSummary: String = stringResource(Res.string.connection_mode_local_socks),
    /**
     * The ways this platform can carry traffic, when it has more than one.
     *
     * Empty on a platform with a single mode, and the screen then shows what is
     * in force rather than a choice of one — which is what it always showed,
     * including on machines that had two modes and no way to say which.
     */
    connectionModeOptions: List<ApplicationConnectionModeOption> = emptyList(),
    selectedConnectionModeId: String? = null,
    onConnectionModeSelected: (String) -> Unit = {},
    /**
     * What the "Apps outside the VPN" row says (how many programs), where this platform has the
     * feature: Windows. Null everywhere else, and the row is then absent.
     */
    outsideAppsSummary: String? = null,
    onOutsideAppsClick: () -> Unit = {},
    /**
     * How the platform's own tunnel component is doing, when it has one — today
     * the macOS root daemon, which the user installs and approves rather than
     * receiving with the app. Null everywhere else, and the row is then absent
     * rather than disabled: a platform with no such component has nothing to say
     * about it.
     */
    tunnelDaemonSummary: String? = null,
    onTunnelDaemonClick: () -> Unit = {},
    /**
     * The platform's own kill switch, where the caller has one to offer: the
     * Linux desktop's tunnel and the Mac's. Null everywhere else. iOS has a kill switch
     * too and hands in nothing here: its switch is the VPN profile's and is
     * carried by [routingSettings] ([RoutingSettings.killSwitch]). With
     * neither, the row is absent, as the tunnel component's is.
     */
    killSwitch: Boolean? = null,
    onKillSwitchChanged: (Boolean) -> Unit = {},
    /**
     * Whether the Mac app leaves the Dock while its window is closed. Null
     * everywhere else, and the row is then absent: on the other desktops there is
     * nothing for it to do.
     */
    hideDockWhenClosed: Boolean? = null,
    onHideDockWhenClosedChanged: (Boolean) -> Unit = {},
    /** How subscriptions behave. See [SubscriptionSettings]. */
    subscriptionSettings: SubscriptionSettings = SubscriptionSettings(),
    onSubscriptionSettingsChanged: (SubscriptionSettings) -> Unit = {},
    /** What leaves through the tunnel. See [RoutingSettings]. */
    routingSettings: RoutingSettings = RoutingSettings(),
    onRoutingSettingsChanged: (RoutingSettings) -> Unit = {},
    routingModes: List<RoutingMode> = RoutingMode.entries,
    /**
     * Why the choice cannot be made on this platform, when it cannot. Shown
     * under the cards, which are then not selectable. Null where it applies.
     */
    routingUnavailableReason: String? = null,
    /** What the choice means on this platform, where that differs; shown while it applies. */
    routingNote: String? = null,
    /** The selected list's routing profile, if its provider supplied one. */
    providerRoutingCard: ProviderRoutingCard? = null,
    onProviderRoutingChanged: (Boolean) -> Unit = {},
    /**
     * False where the store owns updates.
     *
     * An App Store build must not check a release feed, must not offer an
     * "Update available" sheet, and must not point anyone at a download page:
     * the version numbers do not even correspond, and telling users to install
     * the app from somewhere else is grounds for rejection.
     */
    showUpdates: Boolean = true,
    onDismiss: () -> Unit,
    onSaveLogsClick: () -> Unit,
    onShareLogsClick: () -> Unit,
    onUpdateIntervalSelected: (Int) -> Unit,
    onCheckUpdatesClick: () -> Unit,
    onDownloadUpdateClick: (AppUpdateInfo) -> Unit,
    onLaterUpdateClick: (AppUpdateInfo) -> Unit,
    onSubscriptionShareClick: (String) -> Unit,
    /** "Router" on each server list that offers it ([offersRouterExport]); null leaves it out. */
    onSubscriptionRouterClick: ((String) -> Unit)? = null,
    onSubscriptionRefreshClick: (String) -> Unit,
    onSubscriptionDeleteClick: (String) -> Unit = {},
    onSocksProxySettingsSaved: (String, String, Int) -> Unit = { _, _, _ -> },
    onSocksProxyPasswordRegenerated: () -> Unit = {},
    onLanSharingChanged: (Boolean) -> Unit = {},
    onLanAddressSelected: (String) -> Unit = {},
    onLanCredentialsRegenerated: () -> Unit = {},
    /**
     * Clears the note that the first-run walkthrough has been shown.
     *
     * Defaulted so a platform that has not wired it compiles; every platform does
     * wire it, and one that stops will show a button that does nothing, which is
     * the failure mode to watch for rather than a compile error.
     */
    onReplayOnboarding: () -> Unit = {},
    /** Opened from a line that is about the connection mode: straight to it, with Back going up as ever. */
    startAtConnectionMode: Boolean = false,
    /** Opened from the home screen's line about where a list sends traffic. */
    startAtRouting: Boolean = false,
    /** Opens a web page in the system's browser: the help, the privacy policy, the source. */
    onOpenUrl: (String) -> Unit = {},
    /**
     * Ends the app: given by a desktop session with no tray, where nothing else
     * does. Null everywhere else, and the row is then absent.
     */
    onQuit: (() -> Unit)? = null,
    /** A desktop session in proxy mode ([smartConnectSessionNote]). */
    localProxyOnly: Boolean = false
) {
    var route by remember {
        mutableStateOf(
            when {
                startAtConnectionMode -> SharedSettingsRoute.ConnectionMode
                startAtRouting -> SharedSettingsRoute.Routing
                else -> SharedSettingsRoute.Hub
            }
        )
    }

    // The hub's place in its list is kept here, above the pages, so that coming
    // back from one does not start the list from the top again.
    val hubScroll = rememberScrollState()

    val back: () -> Unit = {
        val up = route.parent
        if (up == null) onDismiss() else route = up
    }
    // Escape on a computer, the swipe from the edge on an iPhone.
    BackHandler(onBack = back)

    SettingsFrame(
        title = when (route) {
            SharedSettingsRoute.Hub -> stringResource(Res.string.settings_title)
            SharedSettingsRoute.Connection -> stringResource(Res.string.connection_settings_title)
            SharedSettingsRoute.ConnectionMode -> stringResource(Res.string.connection_mode)
            SharedSettingsRoute.Routing -> stringResource(Res.string.settings_routing)
            SharedSettingsRoute.Subscriptions -> stringResource(Res.string.server_lists_sharing_title)
            SharedSettingsRoute.SubscriptionOptions -> stringResource(Res.string.settings_server_list_updates)
            SharedSettingsRoute.Updates -> stringResource(Res.string.settings_app_updates)
            SharedSettingsRoute.Logs -> stringResource(Res.string.settings_app_log)
            SharedSettingsRoute.SocksProxy -> if (socksProxySettings?.lanSharingSupported == true) {
                stringResource(Res.string.lan_sharing)
            } else {
                stringResource(Res.string.socks_proxy)
            }
        },
        subtitle = when (route) {
            SharedSettingsRoute.Hub, SharedSettingsRoute.Routing -> null
            SharedSettingsRoute.Connection -> connectionSummary
            SharedSettingsRoute.ConnectionMode -> connectionModeSummary
            SharedSettingsRoute.Subscriptions -> subscriptions.size.subscriptionSummary()
            SharedSettingsRoute.SubscriptionOptions -> subscriptionSettings.hubSummary()
            SharedSettingsRoute.Updates -> stringResource(Res.string.updates_current_version, CurrentAppInfo.value.version)
            SharedSettingsRoute.Logs -> stringResource(Res.string.logs_scrubbed)
            SharedSettingsRoute.SocksProxy -> socksProxySettings?.let { it.lanEndpoint ?: it.lanAddress.ifBlank { it.host } }
        },
        onBack = back
    ) {
        SettingsPages(route) { currentRoute ->
            when (currentRoute) {
                SharedSettingsRoute.Hub -> SettingsHub(
                    scrollState = hubScroll,
                    subscriptionSettings = subscriptionSettings,
                    onSubscriptionSettingsChanged = onSubscriptionSettingsChanged,
                    appUpdatesSummary = if (showUpdates) everyHoursText(updateSettings.intervalHours) else null,
                    onUpdatesClick = { route = SharedSettingsRoute.Updates },
                    hideDockWhenClosed = hideDockWhenClosed,
                    onHideDockWhenClosedChanged = onHideDockWhenClosedChanged,
                    localProxyOnly = localProxyOnly,
                    connectionRows = {
                        // With one way to carry traffic there is nothing to open.
                        if (connectionModeOptions.size < 2) {
                            SharedInfoRow(stringResource(Res.string.connection_mode), connectionModeSummary)
                        } else {
                            SharedNavigationRow(
                                title = stringResource(Res.string.connection_mode),
                                value = connectionModeSummary,
                                icon = PkIcons.Public,
                                onClick = { route = SharedSettingsRoute.ConnectionMode }
                            )
                        }
                        SharedNavigationRow(
                            title = stringResource(Res.string.settings_routing),
                            value = providerRoutingCard.summaryInForce(routingSettings.mode),
                            icon = PkIcons.SwapVert,
                            onClick = { route = SharedSettingsRoute.Routing }
                        )
                        // The list works in the Windows tunnel. Where the platform has no
                        // such list the caller hands in nothing and the row is absent.
                        if (outsideAppsSummary != null) {
                            SharedNavigationRow(
                                title = stringResource(Res.string.outside_apps_title),
                                value = outsideAppsSummary,
                                icon = PkIcons.Apps,
                                onClick = onOutsideAppsClick
                            )
                        }
                        SharedNavigationRow(
                            title = stringResource(Res.string.connection_settings_title),
                            value = null,
                            icon = Icons.Outlined.Settings,
                            onClick = { route = SharedSettingsRoute.Connection }
                        )
                    },
                    listsCount = subscriptions.size,
                    onListsClick = { route = SharedSettingsRoute.Subscriptions },
                    onListUpdatesClick = { route = SharedSettingsRoute.SubscriptionOptions },
                    onLogClick = { route = SharedSettingsRoute.Logs },
                    onOpenUrl = onOpenUrl,
                    onReplayOnboarding = onReplayOnboarding,
                    onQuit = onQuit
                )

                SharedSettingsRoute.Connection -> SharedConnectionSettingsContent(
                    details = connectionDetails,
                    socksProxySettings = socksProxySettings,
                    tunnelDaemonSummary = tunnelDaemonSummary,
                    // One row, and two platforms that have a kill switch to
                    // put in it, never both at once. The Linux desktop's is
                    // its tunnel's and comes from the caller. iOS's is the VPN
                    // profile's and lives in the routing settings.
                    killSwitch = killSwitch
                        ?: routingSettings.killSwitch.takeIf { currentUpdatePlatform().os == "ios" },
                    onSocksProxyClick = { route = SharedSettingsRoute.SocksProxy },
                    onTunnelDaemonClick = onTunnelDaemonClick,
                    onKillSwitchChanged = { enabled ->
                        if (killSwitch != null) {
                            onKillSwitchChanged(enabled)
                        } else {
                            onRoutingSettingsChanged(routingSettings.copy(killSwitch = enabled))
                        }
                    }
                )

                SharedSettingsRoute.ConnectionMode -> SharedConnectionModeSettingsContent(
                    title = connectionModeTitle,
                    summary = connectionModeSummary,
                    options = connectionModeOptions,
                    selectedId = selectedConnectionModeId,
                    onSelected = onConnectionModeSelected,
                    onInstall = onTunnelDaemonClick
                )

                SharedSettingsRoute.Routing -> RoutingSettingsScreen(
                    settings = routingSettings,
                    enabled = routingUnavailableReason == null,
                    availableModes = routingModes,
                    unavailableReason = routingUnavailableReason,
                    note = routingNote,
                    onChanged = onRoutingSettingsChanged,
                    onBack = back,
                    providerCard = providerRoutingCard,
                    onProviderRoutingChanged = onProviderRoutingChanged,
                    showHeader = false
                )

                SharedSettingsRoute.SocksProxy -> if (socksProxySettings != null) {
                    SharedSocksProxySettingsContent(
                        settings = socksProxySettings,
                        isConnectionActive = isConnectionActive,
                        onProxySettingsSaved = onSocksProxySettingsSaved,
                        onProxyPasswordRegenerated = onSocksProxyPasswordRegenerated,
                        onLanSharingChanged = onLanSharingChanged,
                        onLanAddressSelected = onLanAddressSelected,
                        onLanCredentialsRegenerated = onLanCredentialsRegenerated
                    )
                }

                SharedSettingsRoute.Subscriptions -> SharedSubscriptionsSettingsContent(
                    subscriptions = subscriptions,
                    onShareClick = onSubscriptionShareClick,
                    onRouterClick = onSubscriptionRouterClick,
                    onRefreshClick = onSubscriptionRefreshClick,
                    onDeleteClick = onSubscriptionDeleteClick
                )

                SharedSettingsRoute.SubscriptionOptions -> SubscriptionSettingsScreen(
                    settings = subscriptionSettings,
                    onChanged = onSubscriptionSettingsChanged
                )

                SharedSettingsRoute.Updates -> SharedUpdatesSettingsContent(
                    settings = updateSettings,
                    statusText = updateStatusText,
                    downloadProgress = updateDownloadProgress,
                    onIntervalSelected = onUpdateIntervalSelected,
                    onCheckUpdatesClick = onCheckUpdatesClick
                )

                // Collected here: this page is the only reader, so a line arriving
                // does not redraw the caller's whole screen.
                SharedSettingsRoute.Logs -> SharedLogsSettingsContent(
                    logs = logs.collectAsState().value,
                    verboseDebugLogs = routingSettings.verboseDebugLogs,
                    onVerboseDebugLogsChanged = {
                        onRoutingSettingsChanged(routingSettings.copy(verboseDebugLogs = it))
                    },
                    chromeDtls = routingSettings.olcrtcChromeDtls,
                    onChromeDtlsChanged = { onRoutingSettingsChanged(routingSettings.copy(olcrtcChromeDtls = it)) },
                    onSaveClick = onSaveLogsClick,
                    onShareClick = onShareLogsClick
                )
            }
        }
    }
}

/**
 * A settings screen: its one header over its pages. A screen, not a sheet, so
 * that the longest content in the app does not live inside something whose
 * natural gesture is "dismiss".
 */
@Composable
internal fun SettingsFrame(
    title: String,
    subtitle: String?,
    onBack: () -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize().then(pkScreenBackground()),
        color = Color.Transparent
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .pkTopBarsPadding()
                // The room a page leaves at its own bottom is not the home
                // indicator, and on an iPhone it is a few points short of it.
                .navigationBarsPadding()
        ) {
            // Drawn once, here: the arrow stays under the thumb from one page to
            // the next.
            PkScreenHeader(
                modifier = Modifier.pkPageMargins(0.dp),
                title = title,
                subtitle = subtitle,
                onBack = onBack
            )
            Box(Modifier.fillMaxWidth().weight(1f)) { content() }
        }
    }
}

/** The change from one page of the settings to the next. */
@Composable
internal fun <T> SettingsPages(route: T, page: @Composable (T) -> Unit) {
    AnimatedContent(
        targetState = route,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            fadeIn(
                animationSpec = tween(durationMillis = 180, delayMillis = 60, easing = LinearOutSlowInEasing)
            ).togetherWith(
                fadeOut(animationSpec = tween(durationMillis = 90, easing = FastOutLinearInEasing))
            ).using(
                SizeTransform(
                    clip = false,
                    sizeAnimationSpec = { _, _ -> tween(durationMillis = 320, easing = FastOutSlowInEasing) }
                )
            )
        },
        label = "settingsRoute"
    ) { page(it) }
}

/** A page of the settings: one scroll over the whole height, one margin, the app's column. */
@Composable
internal fun SettingsPage(
    scrollState: ScrollState = rememberScrollState(),
    gap: Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .pkPageMargins(SETTINGS_MARGIN)
            .padding(top = 4.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(gap),
        content = content
    )
}

internal val SETTINGS_MARGIN = 20.dp

/**
 * What smart connect's note adds about a session that is up, or null where the
 * session does not go to another server when its own stops answering: a local
 * proxy counts no traffic, so a quiet server goes unnoticed there
 * ([org.olcbox.app.net.SilentLine]). On an iPhone the tunnel moves by itself,
 * mostly with the app asleep, and the app says so when it is next opened.
 */
internal fun smartConnectSessionNote(os: String, localProxyOnly: Boolean): StringResource? = when {
    os == "ios" -> Res.string.sub_smart_connect_session_note_ios
    localProxyOnly -> null
    else -> Res.string.sub_smart_connect_session_note
}

/**
 * The first page of the settings, the same on every platform and grouped by what
 * a person looks for. [connectionRows] are the platform's own.
 */
@Composable
internal fun SettingsHub(
    scrollState: ScrollState,
    subscriptionSettings: SubscriptionSettings,
    onSubscriptionSettingsChanged: (SubscriptionSettings) -> Unit,
    /** Null where the store owns updates: the row is then absent. */
    appUpdatesSummary: String?,
    onUpdatesClick: () -> Unit,
    hideDockWhenClosed: Boolean?,
    onHideDockWhenClosedChanged: (Boolean) -> Unit,
    /** The session is a local proxy and no tunnel: nothing counts what it carries. */
    localProxyOnly: Boolean = false,
    connectionRows: @Composable ColumnScope.() -> Unit,
    listsCount: Int,
    onListsClick: () -> Unit,
    onListUpdatesClick: () -> Unit,
    onLogClick: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onReplayOnboarding: () -> Unit,
    onQuit: (() -> Unit)? = null
) {
    SettingsPage(scrollState = scrollState, gap = 10.dp) {
        PkSectionEyebrow(stringResource(Res.string.settings_general))
        ConnectionSwitchRow(
            title = stringResource(Res.string.sub_connect_on_launch),
            note = null,
            checked = subscriptionSettings.connectOnLaunch,
            onCheckedChange = { onSubscriptionSettingsChanged(subscriptionSettings.copy(connectOnLaunch = it)) }
        )
        ConnectionSwitchRow(
            title = stringResource(Res.string.sub_ping_on_launch),
            note = null,
            checked = subscriptionSettings.pingOnLaunch,
            onCheckedChange = { onSubscriptionSettingsChanged(subscriptionSettings.copy(pingOnLaunch = it)) }
        )
        val sessionNote = smartConnectSessionNote(currentUpdatePlatform().os, localProxyOnly)
        ConnectionSwitchRow(
            title = stringResource(Res.string.sub_smart_connect),
            note = stringResource(Res.string.sub_smart_connect_note) +
                if (sessionNote != null) " " + stringResource(sessionNote) else "",
            checked = subscriptionSettings.smartConnect,
            onCheckedChange = { onSubscriptionSettingsChanged(subscriptionSettings.copy(smartConnect = it)) }
        )
        if (appUpdatesSummary != null) {
            SharedNavigationRow(
                title = stringResource(Res.string.settings_app_updates),
                value = appUpdatesSummary,
                icon = PkIcons.Bolt,
                onClick = onUpdatesClick
            )
        }
        if (hideDockWhenClosed != null) {
            ConnectionSwitchRow(
                title = stringResource(Res.string.settings_hide_dock),
                note = stringResource(Res.string.settings_hide_dock_note),
                checked = hideDockWhenClosed,
                onCheckedChange = onHideDockWhenClosedChanged
            )
        }
        ThemeRow()

        Spacer(Modifier.height(8.dp))
        PkSectionEyebrow(stringResource(Res.string.settings_connection))
        connectionRows()

        Spacer(Modifier.height(8.dp))
        PkSectionEyebrow(stringResource(Res.string.settings_server_lists))
        SharedNavigationRow(
            title = stringResource(Res.string.server_lists_sharing_title),
            value = listsCount.subscriptionSummary(),
            icon = Icons.Outlined.Share,
            onClick = onListsClick
        )
        SharedNavigationRow(
            title = stringResource(Res.string.settings_server_list_updates),
            value = subscriptionSettings.hubSummary(),
            icon = Icons.Outlined.Refresh,
            onClick = onListUpdatesClick
        )

        Spacer(Modifier.height(8.dp))
        PkSectionEyebrow(stringResource(Res.string.settings_help))
        // First, because it is what most people come here for. Each of these
        // pages is in the app's language, or in English where there is none.
        val guideUrl = stringResource(Res.string.guide_url)
        SharedNavigationRow(
            title = stringResource(Res.string.guide),
            value = stringResource(Res.string.guide_note),
            icon = PkIcons.Info,
            onClick = { onOpenUrl(guideUrl) }
        )
        SharedNavigationRow(
            title = stringResource(Res.string.settings_app_log),
            value = stringResource(Res.string.settings_app_log_value),
            icon = PkIcons.History,
            onClick = onLogClick
        )
        val helpUrl = stringResource(Res.string.help_url)
        SharedNavigationRow(
            title = stringResource(Res.string.help_feedback),
            value = null,
            icon = PkIcons.Send,
            onClick = { onOpenUrl(helpUrl) }
        )
        SharedNavigationRow(
            title = stringResource(Res.string.privacy_policy),
            value = null,
            icon = PkIcons.Shield,
            onClick = { onOpenUrl(PkBrand.privacyUrl) }
        )
        SharedNavigationRow(
            title = stringResource(Res.string.source_code),
            value = null,
            icon = PkIcons.OpenInNew,
            onClick = { onOpenUrl(PkBrand.sourceUrl) }
        )
        SharedNavigationRow(
            title = stringResource(Res.string.settings_replay_first_run),
            value = null,
            icon = Icons.Outlined.Home,
            showChevron = false,
            onClick = onReplayOnboarding
        )
        if (onQuit != null) {
            SharedNavigationRow(
                title = stringResource(Res.string.tray_quit),
                value = stringResource(Res.string.settings_quit_note),
                icon = Icons.Outlined.Close,
                showChevron = false,
                onClick = onQuit
            )
        }

        Text(
            text = pkVersionLine(CurrentAppInfo.value),
            style = MaterialTheme.typography.labelSmall,
            color = LocalPkPalette.current.textMuted,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)
        )
    }
}

@Composable
private fun SharedConnectionSettingsContent(
    details: List<Pair<String, String>>,
    socksProxySettings: ApplicationSocksProxySettings?,
    tunnelDaemonSummary: String?,
    killSwitch: Boolean?,
    onSocksProxyClick: () -> Unit,
    onTunnelDaemonClick: () -> Unit,
    onKillSwitchChanged: (Boolean) -> Unit
) {
    SettingsPage {
        // Not behind the admin gate. macOS asks *the user* to approve this in
        // System Settings, so hiding the only way to start that behind seven
        // taps would hide the app's own instructions from the one person who
        // can follow them.
        if (tunnelDaemonSummary != null) {
            SharedNavigationRow(
                title = stringResource(Res.string.connection_system_tunnel),
                value = tunnelDaemonSummary,
                icon = PkIcons.Public,
                onClick = onTunnelDaemonClick
            )
        }

        // LAN sharing is a user-facing connection feature. The old local
        // proxy editor remains on the same page, but hiding the whole route
        // behind the configurator gate would make sharing impossible to use.
        if (socksProxySettings != null &&
            (AdminState.configuratorVisible || socksProxySettings.lanSharingSupported)
        ) {
            SharedNavigationRow(
                title = if (socksProxySettings.lanSharingSupported) stringResource(Res.string.socks_lan_sharing) else stringResource(Res.string.socks_proxy),
                value = "${socksProxySettings.host}:${socksProxySettings.livePort ?: socksProxySettings.port}",
                icon = PkIcons.Public,
                onClick = onSocksProxyClick
            )
        }

        // Here, beside the other things that decide how traffic leaves, and
        // not behind the admin gate: it is the user's own choice, and its
        // note is where they learn what the choice costs. The cost is the
        // platform's: what iOS does with a tunnel that cannot come back is
        // not what the Linux tunnel's block does, nor the Mac's.
        if (killSwitch != null) {
            ConnectionSwitchRow(
                title = stringResource(Res.string.kill_switch),
                note = stringResource(killSwitchNote(currentUpdatePlatform().os)),
                checked = killSwitch,
                onCheckedChange = onKillSwitchChanged
            )
        }

        details
            .filterNot { (title, _) -> title.equals("Mode", ignoreCase = true) }
            .forEach { (title, value) ->
                SharedInfoRow(title = title, value = value)
            }
    }
}

@Composable
private fun SharedConnectionModeSettingsContent(
    title: String,
    summary: String,
    options: List<ApplicationConnectionModeOption>,
    selectedId: String?,
    onSelected: (String) -> Unit,
    onInstall: () -> Unit
) {
    SettingsPage {
        if (options.isEmpty()) {
            // One mode, so nothing to choose. Shown selected because it is what is
            // in force, not because it won a comparison.
            SharedSelectableSettingsCard(
                selected = true,
                icon = PkIcons.Public,
                title = title,
                subtitle = summary
            )
        } else {
            options.forEach { option ->
                val install = option.installSummary.takeIf { !option.enabled }
                SharedSelectableSettingsCard(
                    selected = option.id == selectedId,
                    icon = PkIcons.Public,
                    title = option.title,
                    // An option that cannot be picked says why instead of
                    // describing a thing the person cannot have.
                    subtitle = when {
                        option.enabled -> option.summary
                        install != null -> install
                        else -> option.disabledReason ?: option.summary
                    },
                    enabled = option.enabled || install != null,
                    onClick = { if (install != null) onInstall() else onSelected(option.id) }
                )
            }
        }
    }
}

@Composable
private fun SharedSocksProxySettingsContent(
    settings: ApplicationSocksProxySettings,
    isConnectionActive: Boolean,
    onProxySettingsSaved: (String, String, Int) -> Unit,
    onProxyPasswordRegenerated: () -> Unit,
    onLanSharingChanged: (Boolean) -> Unit,
    onLanAddressSelected: (String) -> Unit,
    onLanCredentialsRegenerated: () -> Unit
) {
    var editedHost by remember(settings.host) { mutableStateOf(settings.host) }
    var editedPort by remember(settings.port) { mutableStateOf(settings.port.toString()) }
    var editedUsername by remember(settings.username) { mutableStateOf(settings.username) }
    var editedPassword by remember(settings.password) { mutableStateOf(settings.password) }
    var revealLanPassword by remember(settings.lanPassword) { mutableStateOf(false) }
    val parsedPort = editedPort.toIntOrNull()
    val hostValid = editedHost.isNotBlank()
    val portValid = parsedPort != null && ApplicationSocksProxySettings.isValidPort(parsedPort)
    val portChanged = parsedPort != null && parsedPort != settings.port
    val usernameChanged = editedUsername != settings.username
    val passwordChanged = editedPassword != settings.password
    val settingsChanged = portChanged || usernameChanged || passwordChanged
    val canSave = hostValid &&
            portValid &&
            editedUsername.isNotBlank() &&
            editedPassword.isNotBlank() &&
            settingsChanged

    SettingsPage {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Text(
                stringResource(Res.string.socks_open_on_computer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (settings.lanSharingSupported) {
                SharedSectionLabel(stringResource(Res.string.lan_sharing))
                ConnectionSwitchRow(
                    title = stringResource(Res.string.lan_share_title),
                    note = settings.lanHealth?.text() ?: stringResource(Res.string.lan_share_off_by_default),
                    checked = settings.shareOnLan,
                    enabled = settings.lanAddresses.isNotEmpty(),
                    onCheckedChange = onLanSharingChanged
                )

                if (settings.lanAddresses.isEmpty()) {
                    Text(
                        stringResource(Res.string.lan_connect_first),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalPkPalette.current.textDim
                    )
                } else {
                    Text(
                        stringResource(Res.string.lan_choose_interface),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalPkPalette.current.textDim
                    )
                    settings.lanAddresses.forEach { address ->
                        SharedSelectableSettingsCard(
                            selected = address == settings.lanAddress,
                            icon = PkIcons.Public,
                            title = address,
                            subtitle = if (address == settings.lanAddress) stringResource(Res.string.lan_selected_interface) else stringResource(Res.string.lan_use_interface),
                            enabled = true,
                            onClick = { onLanAddressSelected(address) }
                        )
                    }
                }

                if (settings.lanUsername.isNotBlank() && settings.lanPassword.isNotBlank()) {
                    SharedInfoRow(stringResource(Res.string.lan_endpoint), settings.lanEndpoint ?: "${settings.lanAddress}:${settings.lanPort}")
                    SharedInfoRow(stringResource(Res.string.field_username), settings.lanUsername)
                    SharedInfoRow(
                        stringResource(Res.string.field_password),
                        if (revealLanPassword) settings.lanPassword else "•".repeat(settings.lanPassword.length)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(colors = limeTextButton(), onClick = { revealLanPassword = !revealLanPassword }) {
                            Text(if (revealLanPassword) stringResource(Res.string.hide_password) else stringResource(Res.string.show_password))
                        }
                        TextButton(colors = limeTextButton(), onClick = onLanCredentialsRegenerated) {
                            Text(stringResource(Res.string.lan_regenerate))
                        }
                    }
                }

                if (revealLanPassword) PkSecretScreen()

                Text(
                    buildString {
                        append(stringResource(Res.string.lan_socks_warning))
                        settings.lanSecurityNotice?.let { append(' ').append(it) }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalPkPalette.current.textDim
                )
                Spacer(Modifier.height(4.dp))
            }

            if (AdminState.configuratorVisible) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SharedSectionLabel(stringResource(Res.string.proxy_endpoint))

                SharedSocksProxyTextField(
                    value = editedHost,
                    onValueChange = { value ->
                        editedHost = value
                            .replace("\r", "")
                            .replace("\n", "")
                            .trim()
                    },
                    label = stringResource(Res.string.field_listen_address),
                    placeholder = "127.0.0.1",
                    enabled = false,
                    isError = !hostValid,
                    leadingIcon = PkIcons.Public,
                    supportingText = if (!hostValid) stringResource(Res.string.listen_address_required) else null,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                )

                SharedSocksProxyTextField(
                    value = editedPort,
                    onValueChange = { value ->
                        editedPort = value.filter { it.isDigit() }.take(5)
                    },
                    label = stringResource(Res.string.field_port),
                    placeholder = ApplicationSocksProxySettings.DEFAULT_PORT.toString(),
                    enabled = true,
                    isError = editedPort.isBlank() || !portValid,
                    leadingIcon = PkIcons.Public,
                    supportingText = when {
                        editedPort.isBlank() -> stringResource(Res.string.port_required)
                        !portValid -> stringResource(Res.string.port_range_hint, ApplicationSocksProxySettings.MIN_PORT, ApplicationSocksProxySettings.MAX_PORT)
                        portChanged && isConnectionActive -> stringResource(Res.string.saving_restarts_connection)
                        portChanged -> stringResource(Res.string.unsaved_change)
                        else -> null
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next
                    )
                )
                }

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SharedSectionLabel(stringResource(Res.string.proxy_credentials))

                SharedSocksProxyTextField(
                    value = editedUsername,
                    onValueChange = { editedUsername = it.take(ApplicationSocksProxySettings.MAX_CREDENTIAL_LENGTH) },
                    label = stringResource(Res.string.field_username),
                    placeholder = "ghostlane...",
                    enabled = true,
                    isError = editedUsername.isBlank(),
                    leadingIcon = Icons.Rounded.Person,
                    supportingText = when {
                        editedUsername.isBlank() -> stringResource(Res.string.username_required)
                        usernameChanged && isConnectionActive -> stringResource(Res.string.saving_restarts_connection)
                        usernameChanged -> stringResource(Res.string.unsaved_change)
                        else -> null
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                )
                SharedSocksProxyTextField(
                    value = editedPassword,
                    onValueChange = { editedPassword = it.take(ApplicationSocksProxySettings.MAX_CREDENTIAL_LENGTH) },
                    label = stringResource(Res.string.field_password),
                    placeholder = stringResource(Res.string.field_generated_password),
                    enabled = true,
                    isError = editedPassword.isBlank(),
                    leadingIcon = PkIcons.Key,
                    supportingText = when {
                        editedPassword.isBlank() -> stringResource(Res.string.password_required)
                        passwordChanged && isConnectionActive -> stringResource(Res.string.saving_restarts_connection)
                        passwordChanged -> stringResource(Res.string.unsaved_change)
                        else -> null
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done)
                )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(colors = limeTextButton(), onClick = onProxyPasswordRegenerated) {
                        Text(stringResource(Res.string.regenerate_password))
                    }
                    Spacer(Modifier.width(8.dp))
                    PkSheetButton(
                        label = stringResource(Res.string.action_save),
                        onClick = {
                            onProxySettingsSaved(
                                editedUsername,
                                editedPassword,
                                parsedPort ?: settings.port
                            )
                        },
                        modifier = Modifier.weight(1f),
                        primary = canSave,
                        enabled = canSave
                    )
                }
            }
        }
    }
}

@Composable
private fun SharedSocksProxyTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    enabled: Boolean,
    isError: Boolean,
    leadingIcon: ImageVector,
    supportingText: String?,
    keyboardOptions: KeyboardOptions
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(label) },
        placeholder = { Text(placeholder) },
        singleLine = true,
        isError = isError,
        leadingIcon = { Icon(leadingIcon, contentDescription = null) },
        supportingText = supportingText?.let { { Text(it) } },
        keyboardOptions = keyboardOptions
    )
}

@Composable
internal fun SharedUpdatesSettingsContent(
    settings: AppUpdateSettings,
    statusText: String?,
    downloadProgress: Float?,
    onIntervalSelected: (Int) -> Unit,
    onCheckUpdatesClick: () -> Unit
) {
    SettingsPage {
        SharedSectionLabel(stringResource(Res.string.updates_check_interval))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppUpdateSettings.INTERVAL_PRESETS.forEach { hours ->
                val pk = LocalPkPalette.current
                val chosen = settings.intervalHours == hours
                FilterChip(
                    modifier = Modifier.pkTvFocus(),
                    selected = chosen,
                    // Marked like the board's filters. Material's own fill is all
                    // but the pale ground, and the choice read as switched off.
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = pk.accentSoft,
                        selectedLabelColor = pk.accent
                    ),
                    border = FilterChipDefaults.filterChipBorder(
                        enabled = true,
                        selected = chosen,
                        selectedBorderColor = pk.accent,
                        selectedBorderWidth = 1.dp
                    ),
                    onClick = { onIntervalSelected(hours) },
                    label = { Text(stringResource(Res.string.hours_short, hours)) }
                )
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = stringResource(Res.string.updates_last_check),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = settings.lastCheckAtEpochMs?.let(::formatDateTime) ?: stringResource(Res.string.updates_not_checked),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!statusText.isNullOrBlank()) {
                    Text(
                        text = statusText,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (downloadProgress != null) {
                    LinearProgressIndicator(
                        progress = { downloadProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        PkSheetButton(
            label = stringResource(Res.string.action_check_now),
            onClick = onCheckUpdatesClick,
            primary = true
        )
    }
}

@Composable
internal fun SharedSubscriptionsSettingsContent(
    subscriptions: List<SubscriptionShareItem>,
    onShareClick: (String) -> Unit,
    onRouterClick: ((String) -> Unit)?,
    onRefreshClick: (String) -> Unit,
    onDeleteClick: (String) -> Unit
) {
    // Each row says its list's address.
    if (subscriptions.isNotEmpty()) PkSecretScreen()

    SettingsPage(gap = 10.dp) {
        if (subscriptions.isEmpty()) {
            SharedEmptyState(
                title = stringResource(Res.string.no_server_lists),
                subtitle = stringResource(Res.string.no_server_lists_hint)
            )
        } else {
            subscriptions.forEach { item ->
                SharedSubscriptionRow(
                    item = item,
                    // The encrypted link when there is one; url stays the key
                    // Refresh and Remove use.
                    // Null for a hidden list: no share, no QR (sharePayload).
                    onShareClick = item.sharePayload()?.let { text -> { onShareClick(text) } },
                    onRouterClick = onRouterClick?.takeIf { offersRouterExport(item) }?.let { open -> { open(item.url) } },
                    onRefreshClick = { onRefreshClick(item.url) },
                    onDeleteClick = { onDeleteClick(item.url) }
                )
            }
        }
    }
}

/** The log as a page of the settings: the same content the Diagnostics button of the board opens. */
@Composable
internal fun SharedLogsSettingsContent(
    logs: List<String>,
    verboseDebugLogs: Boolean,
    onVerboseDebugLogsChanged: (Boolean) -> Unit,
    chromeDtls: Boolean,
    onChromeDtlsChanged: (Boolean) -> Unit,
    onSaveClick: () -> Unit,
    onShareClick: () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        LogsContent(
            logs = logs,
            verboseDebugLogs = verboseDebugLogs,
            onVerboseDebugLogsChanged = onVerboseDebugLogsChanged,
            chromeDtls = chromeDtls,
            onChromeDtlsChanged = onChromeDtlsChanged,
            onSaveClick = onSaveClick,
            onShareClick = onShareClick,
            // What the page leaves under the two switches, the note and the buttons,
            // and never less than a few lines.
            logHeight = (maxHeight - LOG_PAGE_REST).coerceAtLeast(180.dp),
            modifier = Modifier.fillMaxSize().pkPageMargins(SETTINGS_MARGIN).padding(top = 4.dp, bottom = 16.dp)
        )
    }
}

private val LOG_PAGE_REST = 372.dp

@Composable
private fun SharedSubscriptionRow(
    item: SubscriptionShareItem,
    onShareClick: (() -> Unit)?,
    onRouterClick: (() -> Unit)?,
    onRefreshClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    var confirmDelete by remember { mutableStateOf(false) }

    if (confirmDelete) {
        PkDialog(
            title = stringResource(Res.string.remove_server_list_question),
            onDismiss = { confirmDelete = false },
            confirmLabel = stringResource(Res.string.action_remove),
            onConfirm = {
                confirmDelete = false
                onDeleteClick()
            },
            dismissLabel = stringResource(Res.string.action_cancel)
        ) {
            PkDialogText(
                if (item.locationCount == 0) {
                    stringResource(Res.string.remove_list_body, item.name)
                } else {
                    pluralStringResource(Res.plurals.remove_server_list_body, item.locationCount, item.name, item.locationCount)
                }
            )
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = item.name,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = pkSubscriptionSourceLine(
                    url = item.url,
                    originLink = item.originLink,
                    // Fails closed: a build with no admin hash must not start
                    // printing credentials again.
                    revealed = AdminState.plumbingVisible,
                    encrypted = stringResource(Res.string.encrypted_link),
                    hidden = item.hidden,
                    hiddenText = stringResource(Res.string.list_hidden_by_provider)
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = item.subscriptionSummary(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 6,
                overflow = TextOverflow.Ellipsis
            )
            // Wraps: four buttons in a language with long words do not fit one line.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                onShareClick?.let { onClick ->
                    TextButton(colors = limeTextButton(), onClick = onClick, modifier = Modifier.pkTvFocus()) {
                        Text(stringResource(Res.string.action_qr_share))
                    }
                }
                onRouterClick?.let { onClick ->
                    TextButton(colors = limeTextButton(), onClick = onClick, modifier = Modifier.pkTvFocus()) {
                        Text(stringResource(Res.string.router_export))
                    }
                }
                TextButton(colors = limeTextButton(), onClick = onRefreshClick, modifier = Modifier.pkTvFocus()) {
                    Text(stringResource(Res.string.action_refresh))
                }
                TextButton(colors = limeTextButton(), onClick = { confirmDelete = true }, modifier = Modifier.pkTvFocus()) {
                    Text(stringResource(Res.string.action_remove), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
internal fun SharedNavigationRow(
    title: String,
    value: String?,
    icon: ImageVector,
    enabled: Boolean = true,
    showChevron: Boolean = true,
    /** A row whose press opens a list of choices here, and no page: its arrow points down. */
    opensList: Boolean = false,
    onClick: () -> Unit
) {
    // No round icon chip. A column of filled circles down the left of a settings
    // list is the Material signature this redesign is trying not to wear; the icon
    // stays, small and plain, because it is what makes a row findable at a glance.
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, role = if (opensList) Role.DropdownList else null, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .defaultMinSize(minHeight = 60.dp)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = LocalPkPalette.current.textDim,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(13.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    // A row's name is what the row is for. On a narrow phone
                    // "Server list updates" was cut at one line in the language it
                    // is longest in, and at any larger text size in all of them.
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                if (!value.isNullOrBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = pkTied(value),
                        style = pkMono(10, 0.5),
                        color = LocalPkPalette.current.textDim,
                        maxLines = 5,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (showChevron) {
                Spacer(Modifier.width(10.dp))
                Icon(
                    imageVector = PkIcons.ChevronRight,
                    contentDescription = null,
                    tint = LocalPkPalette.current.textMuted,
                    modifier = Modifier.size(17.dp).rotate(if (opensList) 90f else 0f)
                )
            }
        }
    }
}

/**
 * The look, and the three it can be. In the hub itself, so every platform's
 * settings have it, and it reads [AppLook] rather than being handed it: a choice
 * of the app's own, which no caller has anything to do with.
 */
@Composable
private fun ThemeRow() {
    var open by remember { mutableStateOf(false) }
    val chosen = AppLook.choice
    Box {
        SharedNavigationRow(
            title = stringResource(Res.string.settings_theme),
            value = chosen.label(),
            icon = PkIcons.Contrast,
            opensList = true,
            onClick = { open = true }
        )
        // Under the row's start, where the value it changes is: from the far end
        // it would run out of the page's column on a wide window.
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Look.entries.forEach { look ->
                DropdownMenuItem(
                    // A television's remote: Material's own item only tints.
                    modifier = Modifier.pkTvFocus().semantics { selected = look == chosen },
                    text = { Text(look.label()) },
                    trailingIcon = if (look == chosen) {
                        { Icon(Icons.Rounded.Check, contentDescription = null, tint = LocalPkPalette.current.accent) }
                    } else {
                        null
                    },
                    onClick = {
                        open = false
                        AppLook.choose(look)
                    }
                )
            }
        }
    }
}

@Composable
private fun Look.label(): String = stringResource(
    when (this) {
        Look.Dark -> Res.string.theme_dark
        Look.Light -> Res.string.theme_light
        Look.System -> Res.string.theme_system
    }
)

@Composable
internal fun SharedInfoRow(
    title: String,
    value: String
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = value,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
            )
        }
    }
}

@Composable
internal fun SharedSelectableSettingsCard(
    selected: Boolean,
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null
) {
    val palette = LocalPkPalette.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 82.dp)
            // Before the press, or its highlight is a square on a rounded card.
            .clip(RoundedCornerShape(18.dp))
            .then(
                if (onClick != null) {
                    // One of a set, and one stop for a remote: the card is the choice.
                    Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
                } else {
                    Modifier
                }
            ),
        shape = RoundedCornerShape(18.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            1.dp,
            if (selected) palette.accent else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.size(40.dp),
                shape = CircleShape,
                color = if (selected) {
                    palette.accentFill
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                contentColor = if (selected) {
                    MaterialTheme.colorScheme.onTertiary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.padding(10.dp)
                )
            }

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    // As many lines as it takes, within reason: the routing cards
                    // say what a list contains, and a subtitle that ends in "…"
                    // says nothing.
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@Composable
internal fun SharedSectionLabel(text: String) {
    Box(modifier = Modifier.padding(start = 2.dp)) {
        PkSectionLabel(text)
    }
}

@Composable
internal fun SharedEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            // At least this; a fixed height held two lines of text at one size.
            .heightIn(min = 128.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp
            )
        }
    }
}

private enum class SharedSettingsRoute {
    Hub,
    Connection,
    ConnectionMode,
    Routing,
    Subscriptions,
    SubscriptionOptions,
    Updates,
    Logs,
    SocksProxy;

    /** Where Back goes from here; null closes the settings. */
    val parent: SharedSettingsRoute?
        get() = when (this) {
            Hub -> null
            SocksProxy -> Connection
            else -> Hub
        }
}

/** How LAN sharing is doing, in the person's language. */
@Composable
private fun LanHealth.text(): String = when (this) {
    LanHealth.Checking -> stringResource(Res.string.lan_health_checking)
    is LanHealth.Healthy -> stringResource(Res.string.lan_health_healthy, exit)
    LanHealth.Stopped -> stringResource(Res.string.lan_health_stopped)
    LanHealth.Unavailable -> stringResource(Res.string.lan_health_unavailable)
}

@Composable
internal fun Int.subscriptionSummary(): String =
    if (this == 0) stringResource(Res.string.no_server_lists) else pluralStringResource(Res.plurals.https_sources, this, this)

@Composable
private fun SubscriptionShareItem.subscriptionSummary(): String {
    val interval = updateIntervalHours?.let { everyHoursText(it) }
        ?: stringResource(Res.string.default_interval)
    val count = pluralStringResource(Res.plurals.locations_count, locationCount, locationCount)
    val refresh = lastRefreshAtEpochMs?.let { stringResource(Res.string.last_refresh_at, formatDateTime(it)) }
        ?: stringResource(Res.string.not_refreshed_yet)
    return "$interval · $count · $refresh"
}

/**
 * The note under the kill switch, by the platform's name as
 * [currentUpdatePlatform] has it. What the switch does, what it leaves
 * reachable and what turning it off takes differ on each.
 */
internal fun killSwitchNote(os: String): StringResource = when (os) {
    "ios" -> Res.string.kill_switch_note_ios
    "macos" -> Res.string.kill_switch_note_mac
    "windows" -> Res.string.kill_switch_note_windows
    else -> Res.string.kill_switch_note
}

/** A button of words alone in the app's accent, not the theme's indigo. */
@Composable
internal fun limeTextButton() = ButtonDefaults.textButtonColors(contentColor = LocalPkPalette.current.accent)
