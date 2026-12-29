package org.olcbox.app.ui.activities

import multiplatform_app.sharedui.generated.resources.socks_open_on_phone
import org.olcbox.app.ui.components.limeTextButton
import multiplatform_app.sharedui.generated.resources.logs_scrubbed
import multiplatform_app.sharedui.generated.resources.settings_app_updates
import multiplatform_app.sharedui.generated.resources.settings_app_log
import org.olcbox.app.ui.components.ConnectionSwitchRow
import org.olcbox.app.ui.components.SettingsFrame
import org.olcbox.app.ui.components.SettingsHub
import org.olcbox.app.ui.components.SettingsPage
import org.olcbox.app.ui.components.SettingsPages
import org.olcbox.app.ui.components.SETTINGS_MARGIN
import org.olcbox.app.ui.components.SharedEmptyState
import org.olcbox.app.ui.components.SharedLogsSettingsContent
import org.olcbox.app.ui.components.SharedNavigationRow
import org.olcbox.app.ui.components.SharedSectionLabel
import org.olcbox.app.ui.components.SharedSelectableSettingsCard
import org.olcbox.app.ui.components.SharedSubscriptionsSettingsContent
import org.olcbox.app.ui.components.SharedUpdatesSettingsContent
import org.olcbox.app.ui.components.everyHoursText
import org.olcbox.app.ui.components.subscriptionSummary
import org.olcbox.app.ui.features.home.components.PkSheetButton
import multiplatform_app.sharedui.generated.resources.action_save
import multiplatform_app.sharedui.generated.resources.always_on_vpn
import multiplatform_app.sharedui.generated.resources.automation_control
import multiplatform_app.sharedui.generated.resources.automation_control_note
import multiplatform_app.sharedui.generated.resources.always_on_vpn_value
import multiplatform_app.sharedui.generated.resources.always_on_vpn_value_blocking
import multiplatform_app.sharedui.generated.resources.always_on_vpn_value_off
import multiplatform_app.sharedui.generated.resources.always_on_vpn_value_on
import multiplatform_app.sharedui.generated.resources.lockdown_bypass_note
import multiplatform_app.sharedui.generated.resources.lockdown_offer
import multiplatform_app.sharedui.generated.resources.lockdown_unselected_note
import multiplatform_app.sharedui.generated.resources.apps_count
import multiplatform_app.sharedui.generated.resources.apps_no_match
import multiplatform_app.sharedui.generated.resources.apps_no_match_hint
import multiplatform_app.sharedui.generated.resources.apps_none_found
import multiplatform_app.sharedui.generated.resources.apps_none_found_hint
import multiplatform_app.sharedui.generated.resources.connection_mode
import multiplatform_app.sharedui.generated.resources.connection_mode_local_socks
import multiplatform_app.sharedui.generated.resources.connection_mode_proxy
import multiplatform_app.sharedui.generated.resources.connection_settings_title
import multiplatform_app.sharedui.generated.resources.field_generated_password
import multiplatform_app.sharedui.generated.resources.field_listen_address
import multiplatform_app.sharedui.generated.resources.field_password
import multiplatform_app.sharedui.generated.resources.field_port
import multiplatform_app.sharedui.generated.resources.field_username
import multiplatform_app.sharedui.generated.resources.lan_endpoint
import multiplatform_app.sharedui.generated.resources.listen_address_required
import multiplatform_app.sharedui.generated.resources.mode_full_tunnel
import multiplatform_app.sharedui.generated.resources.mode_proxy_description
import multiplatform_app.sharedui.generated.resources.mode_proxy_summary
import multiplatform_app.sharedui.generated.resources.mode_tun_description
import multiplatform_app.sharedui.generated.resources.mode_tun_summary
import multiplatform_app.sharedui.generated.resources.password_required
import multiplatform_app.sharedui.generated.resources.port_range_hint
import multiplatform_app.sharedui.generated.resources.port_required
import multiplatform_app.sharedui.generated.resources.proxy_credentials_section
import multiplatform_app.sharedui.generated.resources.regenerate_password
import multiplatform_app.sharedui.generated.resources.ru_bypass_accuracy
import multiplatform_app.sharedui.generated.resources.ru_bypass_already
import multiplatform_app.sharedui.generated.resources.ru_bypass_apps
import multiplatform_app.sharedui.generated.resources.ru_bypass_auto
import multiplatform_app.sharedui.generated.resources.ru_bypass_auto_manual
import multiplatform_app.sharedui.generated.resources.ru_bypass_matched
import multiplatform_app.sharedui.generated.resources.ru_bypass_no_match
import multiplatform_app.sharedui.generated.resources.ru_bypass_none_selected
import multiplatform_app.sharedui.generated.resources.ru_bypass_on
import multiplatform_app.sharedui.generated.resources.saving_restarts_connection
import multiplatform_app.sharedui.generated.resources.search_apps
import multiplatform_app.sharedui.generated.resources.server_lists_sharing_title
import multiplatform_app.sharedui.generated.resources.settings_routing
import multiplatform_app.sharedui.generated.resources.settings_server_list_updates
import multiplatform_app.sharedui.generated.resources.settings_title
import multiplatform_app.sharedui.generated.resources.show_system_apps
import multiplatform_app.sharedui.generated.resources.socks_proxy
import multiplatform_app.sharedui.generated.resources.split_all_apps
import multiplatform_app.sharedui.generated.resources.split_all_use
import multiplatform_app.sharedui.generated.resources.split_app_list
import multiplatform_app.sharedui.generated.resources.split_applies_on_close
import multiplatform_app.sharedui.generated.resources.split_apps_using
import multiplatform_app.sharedui.generated.resources.split_bypass_selected_apps
import multiplatform_app.sharedui.generated.resources.split_bypassed_apps
import multiplatform_app.sharedui.generated.resources.split_choose_bypassing
import multiplatform_app.sharedui.generated.resources.split_choose_using
import multiplatform_app.sharedui.generated.resources.split_every_app_uses
import multiplatform_app.sharedui.generated.resources.split_mode_all
import multiplatform_app.sharedui.generated.resources.split_mode_bypass
import multiplatform_app.sharedui.generated.resources.split_mode_selected
import multiplatform_app.sharedui.generated.resources.split_n_bypass
import multiplatform_app.sharedui.generated.resources.split_n_bypassed
import multiplatform_app.sharedui.generated.resources.split_n_use
import multiplatform_app.sharedui.generated.resources.split_no_bypassed
import multiplatform_app.sharedui.generated.resources.split_no_list_needed
import multiplatform_app.sharedui.generated.resources.split_none_bypass
import multiplatform_app.sharedui.generated.resources.split_none_selected
import multiplatform_app.sharedui.generated.resources.split_only_n
import multiplatform_app.sharedui.generated.resources.split_only_n_use
import multiplatform_app.sharedui.generated.resources.split_required
import multiplatform_app.sharedui.generated.resources.split_routing_behavior
import multiplatform_app.sharedui.generated.resources.split_same_route
import multiplatform_app.sharedui.generated.resources.split_saved_for_tun
import multiplatform_app.sharedui.generated.resources.split_selected_only
import multiplatform_app.sharedui.generated.resources.split_tun_rule
import multiplatform_app.sharedui.generated.resources.split_tunneling_title
import multiplatform_app.sharedui.generated.resources.system_apps_hidden
import multiplatform_app.sharedui.generated.resources.system_apps_included
import multiplatform_app.sharedui.generated.resources.system_apps_none
import multiplatform_app.sharedui.generated.resources.unsaved_change
import multiplatform_app.sharedui.generated.resources.updates_current_version
import multiplatform_app.sharedui.generated.resources.username_required
import org.jetbrains.compose.resources.pluralStringResource
import org.olcbox.app.ui.components.ProviderRoutingCard
import org.olcbox.app.ui.components.summaryInForce
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.Res
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.olcbox.app.ui.components.kit.PkPageList
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette
import org.olcbox.app.CurrentAppInfo
import org.olcbox.app.admin.AdminState
import org.olcbox.app.data.share.SubscriptionShareItem
import org.olcbox.app.update.AppUpdateSettings
import org.olcbox.app.vpn.AndroidConnectionMode
import org.olcbox.app.vpn.AndroidInstalledApp
import org.olcbox.app.vpn.AndroidSocksProxySettings
import org.olcbox.app.vpn.AndroidSplitTunnelList
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.ui.components.SubscriptionSettingsScreen
import org.olcbox.app.ui.components.RoutingSettingsScreen
import org.olcbox.app.ui.components.hubSummary
import org.olcbox.app.vpn.AndroidSplitTunnelMode
import org.olcbox.app.vpn.AndroidSplitTunnelSettings
import org.olcbox.app.vpn.LockdownNote
import org.olcbox.app.vpn.AutomationSettings
import org.olcbox.app.vpn.SystemKillSwitch
import org.olcbox.app.vpn.killSwitch
import org.olcbox.app.vpn.lockdownNote
import org.olcbox.app.vpn.service.OlcboxVpnState
import org.olcbox.app.ui.components.kit.pkTvFocus

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppSettingsSheet(
    initialRoute: AppSettingsInitialRoute = AppSettingsInitialRoute.Hub,
    selectedMode: AndroidConnectionMode,
    proxySettings: AndroidSocksProxySettings,
    splitTunnelSettings: AndroidSplitTunnelSettings,
    installedApps: List<AndroidInstalledApp>,
    logs: List<String>,
    updateSettings: AppUpdateSettings,
    updateStatusText: String?,
    updateDownloadProgress: Float?,
    /**
     * False where the store owns updates (the `play` flavor has no
     * AppUpdateService): the hub then draws no Update Settings row, the way
     * the App Store build already behaves through ApplicationSettingsSheet.
     */
    showUpdates: Boolean = true,
    subscriptions: List<SubscriptionShareItem>,
    subscriptionSettings: SubscriptionSettings = SubscriptionSettings(),
    onSubscriptionSettingsChanged: (SubscriptionSettings) -> Unit = {},
    routingSettings: RoutingSettings = RoutingSettings(),
    onRoutingSettingsChanged: (RoutingSettings) -> Unit = {},
    /** What the provider of the selected server's list asks of routing; null draws nothing. */
    providerRoutingCard: ProviderRoutingCard? = null,
    onProviderRoutingChanged: (Boolean) -> Unit = {},
    enabled: Boolean,
    isConnectionActive: Boolean,
    onDismiss: () -> Unit,
    onSaveLogsClick: () -> Unit,
    onShareLogsClick: () -> Unit,
    onUpdateIntervalSelected: (Int) -> Unit,
    onCheckUpdatesClick: () -> Unit,
    onSubscriptionShareClick: (String) -> Unit,
    onSubscriptionRouterClick: ((String) -> Unit)? = null,
    onSubscriptionRefreshClick: (String) -> Unit,
    onSubscriptionDeleteClick: (String) -> Unit = {},
    onModeSelected: (AndroidConnectionMode) -> Unit,
    onProxySettingsSaved: (String, String, String, Int) -> Unit,
    onProxyPasswordRegenerated: () -> Unit,
    onSplitTunnelModeSelected: (AndroidSplitTunnelMode) -> Unit,
    onSplitTunnelAppToggled: (AndroidSplitTunnelList, String) -> Unit,
    onSplitTunnelAppsSelected: (AndroidSplitTunnelList, Set<String>) -> Unit,
    onOpenUrl: (String) -> Unit,
    onReplayOnboarding: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var route by rememberSaveable(initialRoute, stateSaver = AppSettingsRouteSaver) { mutableStateOf(initialRoute.toRoute()) }
    var autoBypassPackages by remember { mutableStateOf<Set<String>>(emptySet()) }
    var russianBypassPresetEnabled by remember { mutableStateOf(false) }

    // Still a coroutine, still ordered: several call sites hand it work to run
    // after the screen is gone, and doing that on the spot would run it under a
    // screen that is still on top.
    fun closeSheet(afterClose: () -> Unit = {}) {
        scope.launch {
            onDismiss()
            afterClose()
        }
    }

    // The hub's place in its list is kept here, above the pages, so that coming
    // back from one does not start the list from the top again.
    val hubScroll = rememberScrollState()

    val back: () -> Unit = {
        val up = route.parent
        if (up == null) closeSheet() else route = up
    }
    BackHandler(onBack = back)

    val presetInForce = russianBypassPresetEnabled &&
        installedApps.any { it.packageName.matchesRussianBypassPackage() }

    // Android's settings are their own file because split tunnelling, the app
    // list and the connection modes exist only here; the hub and every page the
    // other platforms have too are theirs.
    SettingsFrame(
        title = when (val page = route) {
            AppSettingsRoute.Hub -> stringResource(Res.string.settings_title)
            AppSettingsRoute.ConnectionSettings -> stringResource(Res.string.connection_settings_title)
            AppSettingsRoute.ConnectionMode -> stringResource(Res.string.connection_mode)
            AppSettingsRoute.SocksProxy -> stringResource(Res.string.socks_proxy)
            AppSettingsRoute.Routing -> stringResource(Res.string.settings_routing)
            AppSettingsRoute.SplitTunneling -> stringResource(Res.string.split_tunneling_title)
            AppSettingsRoute.SubscriptionsSharing -> stringResource(Res.string.server_lists_sharing_title)
            AppSettingsRoute.SubscriptionOptions -> stringResource(Res.string.settings_server_list_updates)
            AppSettingsRoute.Updates -> stringResource(Res.string.settings_app_updates)
            AppSettingsRoute.ApplicationLogs -> stringResource(Res.string.settings_app_log)
            is AppSettingsRoute.AppList -> page.list.title()
        },
        subtitle = when (val page = route) {
            AppSettingsRoute.Hub, AppSettingsRoute.Routing -> null
            AppSettingsRoute.ConnectionSettings -> selectedMode.settingsSummary()
            AppSettingsRoute.ConnectionMode -> selectedMode.subtitle()
            AppSettingsRoute.SocksProxy -> proxySettings.host
            AppSettingsRoute.SplitTunneling -> splitTunnelSettings.mode.statusTitle(splitTunnelSettings)
            AppSettingsRoute.SubscriptionsSharing -> subscriptions.size.subscriptionSummary()
            AppSettingsRoute.SubscriptionOptions -> subscriptionSettings.hubSummary()
            AppSettingsRoute.Updates -> stringResource(Res.string.updates_current_version, CurrentAppInfo.value.version)
            AppSettingsRoute.ApplicationLogs -> stringResource(Res.string.logs_scrubbed)
            is AppSettingsRoute.AppList -> if (page.list == AndroidSplitTunnelList.Bypass && presetInForce) {
                stringResource(Res.string.ru_bypass_accuracy)
            } else {
                page.list.selectionSubtitle(splitTunnelSettings.packagesFor(page.list).size)
            }
        },
        onBack = back
    ) {
        SettingsPages(route) { currentRoute ->
            when (currentRoute) {
                AppSettingsRoute.Hub -> SettingsHub(
                    scrollState = hubScroll,
                    subscriptionSettings = subscriptionSettings,
                    onSubscriptionSettingsChanged = onSubscriptionSettingsChanged,
                    localProxyOnly = selectedMode != AndroidConnectionMode.Tun,
                    appUpdatesSummary = if (showUpdates) everyHoursText(updateSettings.intervalHours) else null,
                    onUpdatesClick = { route = AppSettingsRoute.Updates },
                    hideDockWhenClosed = null,
                    onHideDockWhenClosedChanged = {},
                    connectionRows = {
                        SharedNavigationRow(
                            title = stringResource(Res.string.connection_mode),
                            value = selectedMode.settingsSummary(),
                            icon = selectedMode.icon(),
                            enabled = enabled,
                            onClick = { route = AppSettingsRoute.ConnectionMode }
                        )
                        SharedNavigationRow(
                            title = stringResource(Res.string.settings_routing),
                            value = providerRoutingCard.summaryInForce(routingSettings.mode),
                            icon = PkIcons.SwapVert,
                            enabled = enabled,
                            onClick = { route = AppSettingsRoute.Routing }
                        )
                        SharedNavigationRow(
                            title = stringResource(Res.string.split_tunneling_title),
                            value = splitTunnelSettings.settingsSummary(),
                            icon = PkIcons.Apps,
                            enabled = enabled,
                            onClick = { route = AppSettingsRoute.SplitTunneling }
                        )
                        SharedNavigationRow(
                            title = stringResource(Res.string.connection_settings_title),
                            value = null,
                            icon = Icons.Outlined.Settings,
                            onClick = { route = AppSettingsRoute.ConnectionSettings }
                        )
                    },
                    listsCount = subscriptions.size,
                    onListsClick = { route = AppSettingsRoute.SubscriptionsSharing },
                    onListUpdatesClick = { route = AppSettingsRoute.SubscriptionOptions },
                    onLogClick = { route = AppSettingsRoute.ApplicationLogs },
                    onOpenUrl = onOpenUrl,
                    onReplayOnboarding = onReplayOnboarding
                )

                AppSettingsRoute.SubscriptionOptions -> SubscriptionSettingsScreen(
                    settings = subscriptionSettings,
                    onChanged = onSubscriptionSettingsChanged
                )

                AppSettingsRoute.ConnectionSettings -> ConnectionSettingsContent(
                    proxySettings = proxySettings,
                    splitTunnelSettings = splitTunnelSettings,
                    enabled = enabled,
                    onProxySettingsClick = { route = AppSettingsRoute.SocksProxy }
                )

                AppSettingsRoute.ConnectionMode -> ConnectionModeSettingsContent(
                    selectedMode = selectedMode,
                    enabled = enabled,
                    onModeSelected = onModeSelected
                )

                AppSettingsRoute.SocksProxy -> SocksProxySettingsContent(
                    proxySettings = proxySettings,
                    enabled = enabled,
                    isConnectionActive = isConnectionActive,
                    onProxySettingsSaved = onProxySettingsSaved,
                    onProxyPasswordRegenerated = onProxyPasswordRegenerated
                )

                AppSettingsRoute.Routing -> RoutingSettingsScreen(
                    settings = routingSettings,
                    enabled = enabled,
                    onBack = back,
                    onChanged = onRoutingSettingsChanged,
                    providerCard = providerRoutingCard,
                    onProviderRoutingChanged = onProviderRoutingChanged,
                    showHeader = false
                )

                AppSettingsRoute.SplitTunneling -> SplitTunnelingSettingsContent(
                    settings = splitTunnelSettings,
                    enabled = enabled,
                    isConnectionActive = isConnectionActive,
                    selectedMode = selectedMode,
                    onModeSelected = onSplitTunnelModeSelected,
                    onAppListClick = { list -> route = AppSettingsRoute.AppList(list) }
                )

                is AppSettingsRoute.AppList -> SplitTunnelingAppListContent(
                    list = currentRoute.list,
                    settings = splitTunnelSettings,
                    installedApps = installedApps,
                    enabled = enabled,
                    onAppToggled = onSplitTunnelAppToggled,
                    onAppsSelected = onSplitTunnelAppsSelected,
                    autoBypassPackages = autoBypassPackages,
                    onAutoBypassPackagesChanged = { autoBypassPackages = it },
                    russianBypassPresetEnabled = russianBypassPresetEnabled,
                    onRussianBypassPresetEnabledChanged = { russianBypassPresetEnabled = it }
                )

                AppSettingsRoute.ApplicationLogs -> SharedLogsSettingsContent(
                    logs = logs,
                    verboseDebugLogs = routingSettings.verboseDebugLogs,
                    onVerboseDebugLogsChanged = {
                        onRoutingSettingsChanged(routingSettings.copy(verboseDebugLogs = it))
                    },
                    chromeDtls = routingSettings.olcrtcChromeDtls,
                    onChromeDtlsChanged = { onRoutingSettingsChanged(routingSettings.copy(olcrtcChromeDtls = it)) },
                    onSaveClick = onSaveLogsClick,
                    onShareClick = onShareLogsClick
                )

                AppSettingsRoute.SubscriptionsSharing -> SharedSubscriptionsSettingsContent(
                    subscriptions = subscriptions,
                    onShareClick = onSubscriptionShareClick,
                    onRouterClick = onSubscriptionRouterClick,
                    onRefreshClick = onSubscriptionRefreshClick,
                    onDeleteClick = onSubscriptionDeleteClick
                )

                AppSettingsRoute.Updates -> SharedUpdatesSettingsContent(
                    settings = updateSettings,
                    statusText = updateStatusText,
                    downloadProgress = updateDownloadProgress,
                    onIntervalSelected = onUpdateIntervalSelected,
                    onCheckUpdatesClick = onCheckUpdatesClick
                )
            }
        }
    }
}

internal enum class AppSettingsInitialRoute {
    Hub,
    SplitTunneling,
    Routing
}

@Composable
private fun ConnectionSettingsContent(
    proxySettings: AndroidSocksProxySettings,
    splitTunnelSettings: AndroidSplitTunnelSettings,
    enabled: Boolean,
    onProxySettingsClick: () -> Unit
) {
    SettingsPage {
        // Android's own always-on: the system starts the VPN at boot and
        // brings it back when it drops, and "Block connections without VPN"
        // sits beside it. Both are the system's to set, on its VPN screen;
        // what the row can do is say what a running service read there.
        val context = LocalContext.current
        val systemVpnMode by OlcboxVpnState.systemVpnMode.collectAsState()
        SharedNavigationRow(
            title = stringResource(Res.string.always_on_vpn),
            value = stringResource(
                when (systemVpnMode.killSwitch()) {
                    SystemKillSwitch.Unknown -> Res.string.always_on_vpn_value
                    SystemKillSwitch.Off -> Res.string.always_on_vpn_value_off
                    SystemKillSwitch.On -> Res.string.always_on_vpn_value_on
                    SystemKillSwitch.Blocking -> Res.string.always_on_vpn_value_blocking
                }
            ),
            icon = PkIcons.PowerSettingsNew,
            enabled = enabled,
            onClick = { openSystemVpnSettings(context) }
        )
        // Said once, beside the row that leads there, to whoever has not got
        // Android's own block: it holds when the app is not there to.
        val offer = remember { !context.lockdownWasOffered() }
        val without = systemVpnMode.killSwitch().let { it == SystemKillSwitch.Off || it == SystemKillSwitch.On }
        if (offer && without) {
            LaunchedEffect(Unit) { context.rememberLockdownOffer() }
            Text(
                text = stringResource(Res.string.lockdown_offer),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        val offlineNote = lockdownNote(
            mode = systemVpnMode,
            proxySelected = splitTunnelSettings.mode == AndroidSplitTunnelMode.ProxySelected,
            bypassedApps = if (splitTunnelSettings.mode == AndroidSplitTunnelMode.BypassSelected) {
                splitTunnelSettings.bypassPackages.size
            } else {
                0
            }
        )
        if (offlineNote != LockdownNote.None) {
            Text(
                text = stringResource(
                    if (offlineNote == LockdownNote.UnselectedAppsOffline) {
                        Res.string.lockdown_unselected_note
                    } else {
                        Res.string.lockdown_bypass_note
                    }
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        // Editing the local proxy credentials/port is plumbing: admin-only.
        if (AdminState.configuratorVisible) {
            SharedNavigationRow(
                title = stringResource(Res.string.socks_proxy),
                value = "${proxySettings.host}:${proxySettings.port}",
                icon = PkIcons.Public,
                enabled = enabled,
                onClick = onProxySettingsClick
            )
        }
        // Start, stop and toggle by intent for automation apps. Android only,
        // off until turned on; the receiver reads the same small store.
        val automationSettings = remember { AutomationSettings(context) }
        var controlFromOtherApps by remember { mutableStateOf(automationSettings.isEnabled()) }
        ConnectionSwitchRow(
            title = stringResource(Res.string.automation_control),
            note = stringResource(Res.string.automation_control_note),
            checked = controlFromOtherApps,
            onCheckedChange = { checked ->
                controlFromOtherApps = checked
                automationSettings.setEnabled(checked)
            }
        )
    }
}

@Composable
private fun ConnectionModeSettingsContent(
    selectedMode: AndroidConnectionMode,
    enabled: Boolean,
    onModeSelected: (AndroidConnectionMode) -> Unit
) {
    SettingsPage {
        listOf(AndroidConnectionMode.Tun, AndroidConnectionMode.Proxy).forEach { mode ->
            SharedSelectableSettingsCard(
                selected = selectedMode == mode,
                enabled = enabled,
                icon = mode.icon(),
                title = mode.label(),
                subtitle = mode.description(),
                onClick = { onModeSelected(mode) }
            )
        }
    }
}

@Composable
private fun SocksProxySettingsContent(
    proxySettings: AndroidSocksProxySettings,
    enabled: Boolean,
    isConnectionActive: Boolean,
    onProxySettingsSaved: (String, String, String, Int) -> Unit,
    onProxyPasswordRegenerated: () -> Unit
) {
    var editedHost by remember(proxySettings.host) { mutableStateOf(proxySettings.host) }
    var editedPort by remember(proxySettings.port) { mutableStateOf(proxySettings.port.toString()) }
    var editedUsername by remember(proxySettings.username) { mutableStateOf(proxySettings.username) }
    var editedPassword by remember(proxySettings.password) { mutableStateOf(proxySettings.password) }
    val parsedPort = editedPort.toIntOrNull()
    val hostValid = editedHost.isNotBlank()
    val portValid = parsedPort != null && AndroidSocksProxySettings.isValidPort(parsedPort)
    val hostChanged = editedHost != proxySettings.host
    val portChanged = parsedPort != null && parsedPort != proxySettings.port
    val usernameChanged = editedUsername != proxySettings.username
    val passwordChanged = editedPassword != proxySettings.password
    val settingsChanged = hostChanged || portChanged || usernameChanged || passwordChanged
    val canSave = hostValid &&
            portValid &&
            editedUsername.isNotBlank() &&
            editedPassword.isNotBlank() &&
            settingsChanged &&
            enabled

    SettingsPage {
        Text(
            stringResource(Res.string.socks_open_on_phone),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        SocksProxySettingsForm(
            host = editedHost,
            port = editedPort,
            username = editedUsername,
            password = editedPassword,
            hostValid = hostValid,
            portValid = portValid,
            hostChanged = hostChanged,
            portChanged = portChanged,
            usernameChanged = usernameChanged,
            passwordChanged = passwordChanged,
            canSave = canSave,
            enabled = enabled,
            isConnectionActive = isConnectionActive,
            onHostChanged = { value ->
                editedHost = value
                    .replace("\r", "")
                    .replace("\n", "")
                    .take(AndroidSocksProxySettings.MAX_HOST_LENGTH)
            },
            onPortChanged = { value ->
                editedPort = value.filter { it.isDigit() }.take(MAX_PROXY_PORT_LENGTH)
            },
            onUsernameChanged = { value -> editedUsername = value.take(MAX_PROXY_USERNAME_LENGTH) },
            onPasswordChanged = { value -> editedPassword = value.take(MAX_PROXY_PASSWORD_LENGTH) },
            onSaveSettings = {
                onProxySettingsSaved(
                    editedHost,
                    editedUsername,
                    editedPassword,
                    parsedPort ?: proxySettings.port
                )
            },
            onRegeneratePassword = onProxyPasswordRegenerated
        )
    }
}

@Composable
private fun SplitTunnelingSettingsContent(
    settings: AndroidSplitTunnelSettings,
    enabled: Boolean,
    isConnectionActive: Boolean,
    selectedMode: AndroidConnectionMode,
    onModeSelected: (AndroidSplitTunnelMode) -> Unit,
    onAppListClick: (AndroidSplitTunnelList) -> Unit
) {
    SettingsPage(gap = 0.dp) {
        SplitTunnelStatusCard(
            settings = settings,
            selectedMode = selectedMode,
            isConnectionActive = isConnectionActive
        )

        Spacer(Modifier.height(18.dp))

        SharedSectionLabel(stringResource(Res.string.split_routing_behavior))

        Spacer(Modifier.height(8.dp))

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AndroidSplitTunnelMode.entries.forEach { mode ->
                SharedSelectableSettingsCard(
                    selected = settings.mode == mode,
                    enabled = enabled,
                    icon = mode.icon(),
                    title = mode.title(),
                    subtitle = mode.subtitle(settings),
                    onClick = { onModeSelected(mode) }
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        when (settings.mode) {
            AndroidSplitTunnelMode.AllApps -> SplitTunnelNoListCard()
            AndroidSplitTunnelMode.ProxySelected -> SplitTunnelAppListAction(
                title = stringResource(Res.string.split_apps_using),
                value = settings.proxyPackages.activeListValue(requireSelection = true),
                icon = PkIcons.Shield,
                enabled = enabled,
                onClick = { onAppListClick(AndroidSplitTunnelList.Proxy) }
            )

            AndroidSplitTunnelMode.BypassSelected -> SplitTunnelAppListAction(
                title = stringResource(Res.string.split_bypassed_apps),
                value = settings.bypassPackages.activeListValue(requireSelection = false),
                icon = PkIcons.Apps,
                enabled = enabled,
                onClick = { onAppListClick(AndroidSplitTunnelList.Bypass) }
            )
        }

    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SplitTunnelingAppListContent(
    list: AndroidSplitTunnelList,
    settings: AndroidSplitTunnelSettings,
    installedApps: List<AndroidInstalledApp>,
    enabled: Boolean,
    onAppToggled: (AndroidSplitTunnelList, String) -> Unit,
    onAppsSelected: (AndroidSplitTunnelList, Set<String>) -> Unit,
    autoBypassPackages: Set<String>,
    onAutoBypassPackagesChanged: (Set<String>) -> Unit,
    russianBypassPresetEnabled: Boolean,
    onRussianBypassPresetEnabledChanged: (Boolean) -> Unit
) {
    var query by remember(list) { mutableStateOf("") }
    var showSystemApps by remember(list) { mutableStateOf(false) }

    val listScrollState = key(list) { rememberLazyListState() }
    val focusManager = LocalFocusManager.current

    // Asked of the next layout rather than scrolled to: a keyed list would
    // otherwise follow the row it showed first to wherever that row moved.
    fun resetListScrollToTop() {
        listScrollState.requestScrollToItem(0)
    }

    val selectedPackages = settings.packagesFor(list)

    val russianBypassPackages = remember(installedApps) {
        installedApps
            .map { it.packageName }
            .filter { it.matchesRussianBypassPackage() }
            .toSet()
    }

    val russianBypassActive = list == AndroidSplitTunnelList.Bypass &&
            russianBypassPresetEnabled &&
            russianBypassPackages.isNotEmpty()

    val activeAutoBypassPackages = autoBypassPackages
        .intersect(russianBypassPackages)
        .intersect(selectedPackages)

    val selectedRussianBypassPackagesCount = selectedPackages
        .count { it in russianBypassPackages }

    // Это snapshot порядка, а не всегда актуальное состояние selection.
    // Ручной toggle не должен мгновенно двигать строку вверх/вниз — иначе UX ощущается как jump.
    var sortAutoBypassPackages by remember(list) {
        mutableStateOf(activeAutoBypassPackages)
    }

    var sortSelectedPackages by remember(list) {
        mutableStateOf(selectedPackages)
    }

    val normalizedQuery = query.trim().lowercase()
    val appListEntries = remember(installedApps) {
        installedApps.map { app ->
            AndroidAppListEntry(
                app = app,
                labelSortKey = app.label.lowercase(),
                packageSortKey = app.packageName.lowercase()
            )
        }
    }
    val systemAppsCount = remember(installedApps) {
        installedApps.count { it.isSystem }
    }
    val filteredApps = remember(
        appListEntries,
        normalizedQuery,
        selectedPackages,
        showSystemApps,
        sortSelectedPackages,
        sortAutoBypassPackages
    ) {
        appListEntries
            .asSequence()
            .filter { entry ->
                showSystemApps ||
                        !entry.app.isSystem ||
                        entry.app.packageName in selectedPackages
            }
            .filter { entry ->
                normalizedQuery.isBlank() ||
                        entry.labelSortKey.contains(normalizedQuery) ||
                        entry.packageSortKey.contains(normalizedQuery)
            }
            .sortedWith(
                compareBy<AndroidAppListEntry> {
                    when (it.app.packageName) {
                        in sortAutoBypassPackages -> 0
                        in sortSelectedPackages -> 1
                        else -> 2
                    }
                }.thenBy { it.labelSortKey }.thenBy { it.packageSortKey }
            )
            .map { it.app }
            .toList()
    }

    @Composable
    fun showSystemAppsValue(): String {
        return if (systemAppsCount == 0) {
            stringResource(Res.string.system_apps_none)
        } else if (showSystemApps) {
            stringResource(Res.string.system_apps_included, appCount(systemAppsCount))
        } else {
            stringResource(Res.string.system_apps_hidden, appCount(systemAppsCount))
        }
    }

    LaunchedEffect(list, russianBypassPackages, autoBypassPackages, russianBypassPresetEnabled) {
        if (list == AndroidSplitTunnelList.Bypass) {
            val cleanedAutoPackages = autoBypassPackages.intersect(russianBypassPackages)

            if (cleanedAutoPackages != autoBypassPackages) {
                onAutoBypassPackagesChanged(cleanedAutoPackages)
                sortAutoBypassPackages = sortAutoBypassPackages.intersect(cleanedAutoPackages)
            }

            if (russianBypassPackages.isEmpty() && russianBypassPresetEnabled) {
                onRussianBypassPresetEnabledChanged(false)
            }
        }
    }

    // One scroll for the page: on a phone on its side the search, the switch and
    // the chip alone are taller than the window, and nothing may be out of reach.
    PkPageList(
        margin = SETTINGS_MARGIN,
        modifier = Modifier.fillMaxSize(),
        state = listScrollState,
        above = 4.dp,
        below = 16.dp,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "search") {
        OutlinedTextField(
            value = query,
            onValueChange = { value ->
                if (value != query) {
                    resetListScrollToTop()
                    query = value
                }
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            singleLine = true,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null
                )
            },
            label = { Text(stringResource(Res.string.search_apps)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
        )
        }

        if (systemAppsCount > 0) {
            item(key = "system") {
            ConnectionSwitchRow(
                title = stringResource(Res.string.show_system_apps),
                note = showSystemAppsValue(),
                checked = showSystemApps,
                enabled = enabled,
                onCheckedChange = { checked ->
                    focusManager.clearFocus()
                    showSystemApps = checked
                    resetListScrollToTop()
                }
            )
            }
        }

        if (list == AndroidSplitTunnelList.Bypass) {
            item(key = "preset") {
            RussianBypassPresetChips(
                active = russianBypassActive,
                enabled = enabled && russianBypassPackages.isNotEmpty(),
                value = russianBypassPackages.russianBypassPresetValue(
                    autoCount = activeAutoBypassPackages.size,
                    selectedMatchedCount = selectedRussianBypassPackagesCount,
                    presetActive = russianBypassActive
                ),
                onClick = {
                    focusManager.clearFocus()

                    val activatingRussianBypass = !russianBypassActive

                    val nextAutoPackages = if (activatingRussianBypass) {
                        russianBypassPackages - selectedPackages
                    } else {
                        emptySet()
                    }

                    val nextPackages = if (activatingRussianBypass) {
                        selectedPackages + nextAutoPackages
                    } else {
                        selectedPackages - activeAutoBypassPackages
                    }

                    onRussianBypassPresetEnabledChanged(activatingRussianBypass)
                    onAutoBypassPackagesChanged(nextAutoPackages)

                    sortAutoBypassPackages = nextAutoPackages
                    sortSelectedPackages = nextPackages

                    query = ""
                    resetListScrollToTop()

                    onAppsSelected(list, nextPackages)
                }
            )
            }
        }

        if (filteredApps.isEmpty()) {
            item(key = "empty") {
            SharedEmptyState(
                title = stringResource(if (installedApps.isEmpty()) Res.string.apps_none_found else Res.string.apps_no_match),
                subtitle = stringResource(
                    if (installedApps.isEmpty()) Res.string.apps_none_found_hint else Res.string.apps_no_match_hint
                )
            )
            }
        } else {
                items(
                    items = filteredApps,
                    key = { app -> app.packageName }
                ) { app ->
                    val packageName = app.packageName
                    val selected = packageName in selectedPackages
                    val autoAdded = list == AndroidSplitTunnelList.Bypass &&
                            packageName in activeAutoBypassPackages

                    val russianPresetMatched = list == AndroidSplitTunnelList.Bypass &&
                            russianBypassActive &&
                            selected &&
                            packageName in russianBypassPackages

                    SplitTunnelAppRow(
                        app = app,
                        selected = selected,
                        autoSelected = russianPresetMatched,
                        enabled = enabled,
                        onClick = {
                            focusManager.clearFocus()

                            val removing = packageName in selectedPackages
                            val nextSelectedPackages = if (removing) {
                                selectedPackages - packageName
                            } else {
                                selectedPackages + packageName
                            }
                            val nextSelectedRussianPackages = nextSelectedPackages.intersect(russianBypassPackages)

                            val nextAutoPackages = when {
                                list == AndroidSplitTunnelList.Bypass &&
                                        russianBypassActive &&
                                        nextSelectedRussianPackages.isEmpty() -> {
                                    emptySet()
                                }

                                autoAdded -> autoBypassPackages - packageName

                                !removing &&
                                        russianBypassActive &&
                                        packageName in russianBypassPackages -> {
                                    autoBypassPackages + packageName
                                }

                                else -> autoBypassPackages
                            }

                            if (list == AndroidSplitTunnelList.Bypass &&
                                russianBypassActive &&
                                nextSelectedRussianPackages.isEmpty()
                            ) {
                                onRussianBypassPresetEnabledChanged(false)
                            }

                            if (nextAutoPackages != autoBypassPackages) {
                                onAutoBypassPackagesChanged(nextAutoPackages)
                            }

                            // Важно: не меняем sortSelectedPackages/sortAutoBypassPackages на одиночный toggle.
                            // Иначе строка сразу переезжает между группами, а LazyColumn сохраняет её key
                            // как first visible item — отсюда микроскролл к package, который пользователь убрал.
                            onAppToggled(list, packageName)
                        }
                    )
                }
        }
    }
}

@Composable
private fun SplitTunnelStatusCard(
    settings: AndroidSplitTunnelSettings,
    selectedMode: AndroidConnectionMode,
    isConnectionActive: Boolean
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = settings.mode.icon(),
                contentDescription = null,
                tint = LocalPkPalette.current.textDim,
                modifier = Modifier.size(20.dp)
            )

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = settings.mode.statusTitle(settings),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = splitTunnelStatusSubtitle(selectedMode, isConnectionActive),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SplitTunnelNoListCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = LocalPkPalette.current.accent,
                modifier = Modifier.size(20.dp)
            )

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.split_no_list_needed),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stringResource(Res.string.split_same_route),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun SplitTunnelAppListAction(
    title: String,
    value: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit
) {
    SharedSectionLabel(stringResource(Res.string.split_app_list))

    Spacer(Modifier.height(8.dp))

    SharedNavigationRow(
        title = title,
        value = value,
        icon = icon,
        enabled = enabled,
        onClick = onClick
    )
}

@Composable
private fun SocksProxySettingsForm(
    host: String,
    port: String,
    username: String,
    password: String,
    hostValid: Boolean,
    portValid: Boolean,
    hostChanged: Boolean,
    portChanged: Boolean,
    usernameChanged: Boolean,
    passwordChanged: Boolean,
    canSave: Boolean,
    enabled: Boolean,
    isConnectionActive: Boolean,
    onHostChanged: (String) -> Unit,
    onPortChanged: (String) -> Unit,
    onUsernameChanged: (String) -> Unit,
    onPasswordChanged: (String) -> Unit,
    onSaveSettings: () -> Unit,
    onRegeneratePassword: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SharedSectionLabel(stringResource(Res.string.lan_endpoint))

            SocksProxyTextField(
                value = host,
                onValueChange = onHostChanged,
                label = stringResource(Res.string.field_listen_address),
                placeholder = AndroidSocksProxySettings.DEFAULT_HOST,
                enabled = enabled,
                isError = !hostValid,
                leadingIcon = PkIcons.Public,
                supportingText = when {
                    !hostValid -> stringResource(Res.string.listen_address_required)
                    hostChanged && isConnectionActive -> stringResource(Res.string.saving_restarts_connection)
                    hostChanged -> stringResource(Res.string.unsaved_change)
                    else -> null
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
            )

            SocksProxyTextField(
                value = port,
                onValueChange = onPortChanged,
                label = stringResource(Res.string.field_port),
                placeholder = AndroidSocksProxySettings.DEFAULT_PORT.toString(),
                enabled = enabled,
                isError = port.isBlank() || !portValid,
                leadingIcon = PkIcons.Public,
                supportingText = when {
                    port.isBlank() -> stringResource(Res.string.port_required)
                    !portValid -> stringResource(Res.string.port_range_hint, AndroidSocksProxySettings.MIN_PORT, AndroidSocksProxySettings.MAX_PORT)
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
            SharedSectionLabel(stringResource(Res.string.proxy_credentials_section))

            SocksProxyTextField(
                value = username,
                onValueChange = onUsernameChanged,
                label = stringResource(Res.string.field_username),
                placeholder = "olcbox...",
                enabled = enabled,
                isError = username.isBlank(),
                leadingIcon = Icons.Rounded.Person,
                supportingText = when {
                    username.isBlank() -> stringResource(Res.string.username_required)
                    usernameChanged && isConnectionActive -> stringResource(Res.string.saving_restarts_connection)
                    usernameChanged -> stringResource(Res.string.unsaved_change)
                    else -> null
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
            )

            SocksProxyTextField(
                value = password,
                onValueChange = onPasswordChanged,
                label = stringResource(Res.string.field_password),
                placeholder = stringResource(Res.string.field_generated_password),
                enabled = enabled,
                isError = password.isBlank(),
                leadingIcon = PkIcons.Key,
                supportingText = when {
                    password.isBlank() -> stringResource(Res.string.password_required)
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
            TextButton(
                colors = limeTextButton(),
                modifier = Modifier.pkTvFocus(),
                enabled = enabled,
                onClick = onRegeneratePassword
            ) {
                Text(stringResource(Res.string.regenerate_password))
            }

            Spacer(Modifier.width(8.dp))

            PkSheetButton(
                label = stringResource(Res.string.action_save),
                onClick = onSaveSettings,
                modifier = Modifier.weight(1f),
                primary = canSave,
                enabled = canSave
            )
        }
    }
}

@Composable
private fun SocksProxyTextField(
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
private fun RussianBypassPresetChips(
    active: Boolean,
    enabled: Boolean,
    value: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        FilterChip(
            modifier = Modifier.pkTvFocus(),
            selected = active,
            enabled = enabled,
            onClick = onClick,
            label = {
                Text(stringResource(if (active) Res.string.ru_bypass_on else Res.string.ru_bypass_apps))
            },
            leadingIcon = {
                Icon(
                    imageVector = if (active) Icons.Rounded.Check else PkIcons.Apps,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            }
        )

        RussianBypassInfoPill(value = value)
    }
}

@Composable
private fun RussianBypassInfoPill(value: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Text(
            text = value,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SplitTunnelAppRow(
    app: AndroidInstalledApp,
    selected: Boolean,
    autoSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val iconBitmap = rememberAppIcon(app.packageName)
    val colors = MaterialTheme.colorScheme
    val accent = LocalPkPalette.current.accent
    val accentFill = LocalPkPalette.current.accentFill

    val containerColor by animateColorAsState(
        targetValue = when {
            autoSelected -> colors.surfaceContainerHigh
            selected -> colors.secondaryContainer
            else -> colors.surfaceContainer
        },
        label = "splitTunnelAppRowContainer"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            autoSelected -> accent.copy(alpha = 0.72f)
            selected -> accent
            else -> colors.outlineVariant
        },
        label = "splitTunnelAppRowBorder"
    )
    val iconContainerColor by animateColorAsState(
        targetValue = when {
            autoSelected -> colors.surfaceContainerHighest
            selected -> accentFill
            else -> colors.surfaceVariant
        },
        label = "splitTunnelAppRowIconContainer"
    )
    val iconContentColor by animateColorAsState(
        targetValue = when {
            autoSelected -> accent
            selected -> colors.onTertiary
            else -> colors.onSurfaceVariant
        },
        label = "splitTunnelAppRowIconContent"
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            // At least this: a row as tall as its text, not a text cut to its row.
            .heightIn(min = 76.dp)
            .clip(RoundedCornerShape(18.dp))
            // One stop for a remote: the row is the checkbox.
            .toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = { onClick() }),
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                modifier = Modifier.size(42.dp),
                shape = CircleShape,
                color = iconContainerColor,
                contentColor = iconContentColor
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (iconBitmap != null) {
                        Image(
                            bitmap = iconBitmap,
                            contentDescription = null,
                            modifier = Modifier.size(30.dp),
                            contentScale = ContentScale.Fit
                        )
                    } else {
                        Text(
                            text = app.label.initials(),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    color = colors.onSurface,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = app.packageName,
                    color = colors.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (autoSelected) {
                Spacer(Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = colors.surfaceContainerHighest,
                    contentColor = accent
                ) {
                    Text(
                        text = "RU",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }

            Spacer(Modifier.width(8.dp))

            // The row is the checkbox; this is only its mark.
            Box(Modifier.padding(12.dp).size(24.dp)) {
                if (selected) {
                    Icon(imageVector = Icons.Rounded.Check, contentDescription = null, tint = accent)
                }
            }
        }
    }
}

@Composable
private fun rememberAppIcon(packageName: String): ImageBitmap? {
    val context = LocalContext.current.applicationContext
    val iconState = produceState<ImageBitmap?>(initialValue = null, packageName, context) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                context.packageManager
                    .getApplicationIcon(packageName)
                    .toImageBitmap(sizePx = 96)
            }.getOrNull()
        }
    }
    return iconState.value
}

private fun Drawable.toImageBitmap(sizePx: Int): ImageBitmap {
    val width = intrinsicWidth.takeIf { it > 0 } ?: sizePx
    val height = intrinsicHeight.takeIf { it > 0 } ?: sizePx
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    setBounds(0, 0, canvas.width, canvas.height)
    draw(canvas)
    return bitmap.asImageBitmap()
}

private sealed class AppSettingsRoute(val depth: Int) {
    object Hub : AppSettingsRoute(0)
    object ConnectionSettings : AppSettingsRoute(1)
    object ConnectionMode : AppSettingsRoute(1)
    object SocksProxy : AppSettingsRoute(1)
    object Routing : AppSettingsRoute(1)
    object SplitTunneling : AppSettingsRoute(1)
    object SubscriptionsSharing : AppSettingsRoute(1)
    object SubscriptionOptions : AppSettingsRoute(1)
    object Updates : AppSettingsRoute(1)
    object ApplicationLogs : AppSettingsRoute(1)
    data class AppList(val list: AndroidSplitTunnelList) : AppSettingsRoute(2)

    /** Where Back goes from here; null closes the settings. */
    val parent: AppSettingsRoute?
        get() = when (this) {
            Hub -> null
            is AppList -> SplitTunneling
            SocksProxy -> ConnectionSettings
            else -> Hub
        }
}

/** The open page by name, so that a screen built again opens on it. */
private val AppSettingsRouteSaver: Saver<AppSettingsRoute, String> = Saver(
    save = { route ->
        when (route) {
            is AppSettingsRoute.AppList -> "AppList:${route.list.name}"
            else -> route::class.simpleName
        }
    },
    restore = { saved ->
        if (saved.startsWith("AppList:")) {
            AppSettingsRoute.AppList(AndroidSplitTunnelList.valueOf(saved.removePrefix("AppList:")))
        } else {
            listOf(
                AppSettingsRoute.Hub, AppSettingsRoute.ConnectionSettings, AppSettingsRoute.ConnectionMode,
                AppSettingsRoute.SocksProxy, AppSettingsRoute.Routing, AppSettingsRoute.SplitTunneling,
                AppSettingsRoute.SubscriptionsSharing, AppSettingsRoute.SubscriptionOptions,
                AppSettingsRoute.Updates, AppSettingsRoute.ApplicationLogs
            ).firstOrNull { it::class.simpleName == saved }
        }
    }
)

private fun AppSettingsInitialRoute.toRoute(): AppSettingsRoute {
    return when (this) {
        AppSettingsInitialRoute.Hub -> AppSettingsRoute.Hub
        AppSettingsInitialRoute.SplitTunneling -> AppSettingsRoute.SplitTunneling
        AppSettingsInitialRoute.Routing -> AppSettingsRoute.Routing
    }
}

@Composable
private fun AndroidConnectionMode.label(): String {
    return when (this) {
        AndroidConnectionMode.Tun -> "TUN"
        AndroidConnectionMode.Proxy -> stringResource(Res.string.connection_mode_proxy)
    }
}

private fun AndroidConnectionMode.shortLabel(): String {
    return when (this) {
        AndroidConnectionMode.Tun -> "TUN"
        AndroidConnectionMode.Proxy -> "SOCKS"
    }
}

@Composable
private fun AndroidConnectionMode.subtitle(): String {
    return when (this) {
        AndroidConnectionMode.Tun -> stringResource(Res.string.mode_full_tunnel)
        AndroidConnectionMode.Proxy -> stringResource(Res.string.connection_mode_local_socks)
    }
}

@Composable
private fun AndroidConnectionMode.settingsSummary(): String {
    return when (this) {
        AndroidConnectionMode.Tun -> stringResource(Res.string.mode_tun_summary)
        AndroidConnectionMode.Proxy -> stringResource(Res.string.mode_proxy_summary)
    }
}

@Composable
private fun AndroidConnectionMode.description(): String {
    return when (this) {
        AndroidConnectionMode.Tun -> stringResource(Res.string.mode_tun_description)
        AndroidConnectionMode.Proxy -> stringResource(Res.string.mode_proxy_description)
    }
}

private fun AndroidConnectionMode.icon() = when (this) {
    AndroidConnectionMode.Tun -> PkIcons.Shield
    AndroidConnectionMode.Proxy -> PkIcons.Public
}

@Composable
private fun AndroidSplitTunnelSettings.settingsSummary(): String {
    return when (mode) {
        AndroidSplitTunnelMode.AllApps -> stringResource(Res.string.split_all_apps)
        AndroidSplitTunnelMode.ProxySelected -> if (proxyPackages.isEmpty()) {
            stringResource(Res.string.split_selected_only)
        } else {
            stringResource(Res.string.split_only_n, appCount(proxyPackages.size))
        }

        AndroidSplitTunnelMode.BypassSelected -> if (bypassPackages.isEmpty()) {
            stringResource(Res.string.split_bypass_selected_apps)
        } else {
            stringResource(Res.string.split_n_bypassed, appCount(bypassPackages.size))
        }
    }
}

private fun AndroidSplitTunnelSettings.packagesFor(list: AndroidSplitTunnelList): Set<String> {
    return when (list) {
        AndroidSplitTunnelList.Proxy -> proxyPackages
        AndroidSplitTunnelList.Bypass -> bypassPackages
    }
}

@Composable
private fun AndroidSplitTunnelMode.title(): String {
    return when (this) {
        AndroidSplitTunnelMode.AllApps -> stringResource(Res.string.split_mode_all)
        AndroidSplitTunnelMode.ProxySelected -> stringResource(Res.string.split_mode_selected)
        AndroidSplitTunnelMode.BypassSelected -> stringResource(Res.string.split_mode_bypass)
    }
}

@Composable
private fun AndroidSplitTunnelMode.subtitle(settings: AndroidSplitTunnelSettings): String {
    return when (this) {
        AndroidSplitTunnelMode.AllApps -> stringResource(Res.string.split_every_app_uses)
        AndroidSplitTunnelMode.ProxySelected -> if (settings.proxyPackages.isEmpty()) {
            stringResource(Res.string.split_choose_using)
        } else {
            stringResource(Res.string.split_n_use, appCount(settings.proxyPackages.size))
        }

        AndroidSplitTunnelMode.BypassSelected -> if (settings.bypassPackages.isEmpty()) {
            stringResource(Res.string.split_choose_bypassing)
        } else {
            stringResource(Res.string.split_n_bypass, appCount(settings.bypassPackages.size))
        }
    }
}

@Composable
private fun AndroidSplitTunnelMode.statusTitle(settings: AndroidSplitTunnelSettings): String {
    return when (this) {
        AndroidSplitTunnelMode.AllApps -> stringResource(Res.string.split_all_use)
        AndroidSplitTunnelMode.ProxySelected -> if (settings.proxyPackages.isEmpty()) {
            stringResource(Res.string.split_none_selected)
        } else {
            stringResource(Res.string.split_only_n_use, appCount(settings.proxyPackages.size))
        }

        AndroidSplitTunnelMode.BypassSelected -> if (settings.bypassPackages.isEmpty()) {
            stringResource(Res.string.split_none_bypass)
        } else {
            stringResource(Res.string.split_n_bypass, appCount(settings.bypassPackages.size))
        }
    }
}

private fun AndroidSplitTunnelMode.icon() = when (this) {
    AndroidSplitTunnelMode.AllApps -> PkIcons.Shield
    AndroidSplitTunnelMode.ProxySelected -> PkIcons.Shield
    AndroidSplitTunnelMode.BypassSelected -> PkIcons.Apps
}

@Composable
private fun AndroidSplitTunnelList.title(): String {
    return when (this) {
        AndroidSplitTunnelList.Proxy -> stringResource(Res.string.split_apps_using)
        AndroidSplitTunnelList.Bypass -> stringResource(Res.string.split_bypassed_apps)
    }
}

@Composable
private fun AndroidSplitTunnelList.selectionSubtitle(count: Int): String {
    return when (this) {
        AndroidSplitTunnelList.Proxy -> stringResource(Res.string.split_n_use, appCount(count))
        AndroidSplitTunnelList.Bypass -> stringResource(Res.string.split_n_bypassed, appCount(count))
    }
}

@Composable
private fun Set<String>.russianBypassPresetValue(
    autoCount: Int,
    selectedMatchedCount: Int,
    presetActive: Boolean
): String {
    return when {
        isEmpty() -> stringResource(Res.string.ru_bypass_no_match)
        !presetActive -> stringResource(Res.string.ru_bypass_matched, appCount(size))
        selectedMatchedCount == 0 -> stringResource(Res.string.ru_bypass_none_selected)
        autoCount == 0 -> stringResource(Res.string.ru_bypass_already, appCount(selectedMatchedCount))
        autoCount == selectedMatchedCount -> stringResource(Res.string.ru_bypass_auto, appCount(autoCount))
        else -> stringResource(Res.string.ru_bypass_auto_manual, autoCount, selectedMatchedCount - autoCount)
    }
}

private fun String.matchesRussianBypassPackage(): Boolean {
    val packageName = lowercase()
    return packageName in RUSSIAN_BYPASS_PACKAGE_NAMES ||
            RUSSIAN_BYPASS_PACKAGE_PREFIXES.any { packageName.startsWith(it) }
}

@Composable
private fun Set<String>.activeListValue(requireSelection: Boolean): String {
    return when {
        isNotEmpty() -> appCount(size)
        requireSelection -> stringResource(Res.string.split_required)
        else -> stringResource(Res.string.split_no_bypassed)
    }
}

@Composable
private fun splitTunnelStatusSubtitle(
    selectedMode: AndroidConnectionMode,
    isConnectionActive: Boolean
): String {
    return when {
        selectedMode == AndroidConnectionMode.Proxy -> stringResource(Res.string.split_saved_for_tun)
        isConnectionActive -> stringResource(Res.string.split_applies_on_close)
        else -> stringResource(Res.string.split_tun_rule)
    }
}

private fun String.initials(): String {
    val words = trim()
        .split(Regex("\\s+"))
        .filter { it.isNotBlank() }
    return when {
        words.isEmpty() -> "?"
        words.size == 1 -> words.first().take(2).uppercase()
        else -> (words[0].take(1) + words[1].take(1)).uppercase()
    }
}

@Composable
private fun appCount(count: Int): String = pluralStringResource(Res.plurals.apps_count, count, count)

private data class AndroidAppListEntry(
    val app: AndroidInstalledApp,
    val labelSortKey: String,
    val packageSortKey: String
)

private const val MAX_PROXY_USERNAME_LENGTH = 64
private const val MAX_PROXY_PASSWORD_LENGTH = 64
private const val MAX_PROXY_PORT_LENGTH = 5
private val RUSSIAN_BYPASS_PACKAGE_PREFIXES = listOf(
    "ru.",
    "com.yandex."
)
// The prefixes above catch most Russian apps (ru.sberbankmobile, ru.rostel for
// Gosuslugi, ru.oneme.app for MAX, ru.nspk.mirpay...). These are the ones they
// miss, under their real package names: T-Bank is com.idamob.tinkoff.android,
// not "ru.tinkoff.mb", and Avito is com.avito.android, not "ru.avito", so the
// preset used to leave the biggest bank and the biggest classifieds app on the
// VPN. Checked against Google Play and RuStore on 2026-09-25 where they list
// the app. A name that is not installed matches nothing.
private val RUSSIAN_BYPASS_PACKAGE_NAMES = setOf(
    "com.idamob.tinkoff.android",
    "com.avito.android",
    "com.wildberries.ru",
    "com.vkontakte.android",
)

/**
 * The system's VPN screen, where Android keeps always-on and "Block connections
 * without VPN" per app. A phone whose settings app has no such screen gets the
 * general wireless settings instead of nothing.
 */
private fun openSystemVpnSettings(context: android.content.Context) {
    val attempts = listOf(android.provider.Settings.ACTION_VPN_SETTINGS, android.provider.Settings.ACTION_WIRELESS_SETTINGS)
    for (action in attempts) {
        val opened = runCatching {
            context.startActivity(android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (opened) return
    }
}

private const val OFFERS = "offers"
private const val LOCKDOWN_OFFERED = "lockdown_offered"

private fun android.content.Context.lockdownWasOffered(): Boolean =
    getSharedPreferences(OFFERS, android.content.Context.MODE_PRIVATE).getBoolean(LOCKDOWN_OFFERED, false)

private fun android.content.Context.rememberLockdownOffer() {
    getSharedPreferences(OFFERS, android.content.Context.MODE_PRIVATE).edit().putBoolean(LOCKDOWN_OFFERED, true).apply()
}
