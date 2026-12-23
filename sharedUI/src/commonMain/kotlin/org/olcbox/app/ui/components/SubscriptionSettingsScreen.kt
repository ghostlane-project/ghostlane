package org.olcbox.app.ui.components

import multiplatform_app.sharedui.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.action_back
import multiplatform_app.sharedui.generated.resources.settings_server_lists
import multiplatform_app.sharedui.generated.resources.sort_alphabetical
import multiplatform_app.sharedui.generated.resources.sort_none
import multiplatform_app.sharedui.generated.resources.sort_ping
import multiplatform_app.sharedui.generated.resources.sub_auto_update
import multiplatform_app.sharedui.generated.resources.sub_collapsible
import multiplatform_app.sharedui.generated.resources.sub_collapsible_note
import multiplatform_app.sharedui.generated.resources.sub_connect_on_launch
import multiplatform_app.sharedui.generated.resources.sub_every_hours
import multiplatform_app.sharedui.generated.resources.sub_interval_note
import multiplatform_app.sharedui.generated.resources.sub_launch_note
import multiplatform_app.sharedui.generated.resources.sub_manual
import multiplatform_app.sharedui.generated.resources.sub_notify
import multiplatform_app.sharedui.generated.resources.sub_ping_on_launch
import multiplatform_app.sharedui.generated.resources.sub_prevent_duplicates
import multiplatform_app.sharedui.generated.resources.sub_prevent_duplicates_note
import multiplatform_app.sharedui.generated.resources.sub_server_list
import multiplatform_app.sharedui.generated.resources.sub_smart_connect
import multiplatform_app.sharedui.generated.resources.sub_smart_connect_note
import multiplatform_app.sharedui.generated.resources.sub_smart_connect_session_note
import multiplatform_app.sharedui.generated.resources.sub_update_interval
import multiplatform_app.sharedui.generated.resources.sub_update_on_open
import multiplatform_app.sharedui.generated.resources.sub_updating
import org.olcbox.app.update.currentUpdatePlatform
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import org.olcbox.app.ui.components.kit.PkSwitch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.model.SubscriptionSort
import org.olcbox.app.ui.components.kit.PkGroup
import org.olcbox.app.ui.components.kit.PkSectionLabel
import org.olcbox.app.ui.icons.PkIcons

/**
 * One subscriptions screen for every platform.
 *
 * It lives here, public, rather than inside the iOS settings sheet, because the
 * point of the request was that the platforms match: Android and desktop keep
 * their own settings — they have split tunneling and a connection mode that iOS
 * does not — and reach *this* composable for the part that is common. Two
 * hand-written copies of a screen with eleven controls stay identical for about
 * a week.
 */
@Composable
fun SubscriptionSettingsScreen(
    settings: SubscriptionSettings,
    onChanged: (SubscriptionSettings) -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(top = 16.dp, bottom = 32.dp)
    ) {
        SubscriptionSettingsHeader(
            title = stringResource(Res.string.settings_server_lists),
            subtitle = settings.hubSummary(),
            onBack = onBack
        )

        Spacer(Modifier.height(16.dp))
        PkSectionLabel(stringResource(Res.string.sub_updating))
        Spacer(Modifier.height(8.dp))

        PkGroup(
            {
                SubscriptionToggleRow(
                    title = stringResource(Res.string.sub_auto_update),
                    checked = settings.autoUpdate,
                    onCheckedChange = { onChanged(settings.copy(autoUpdate = it)) }
                )
            },
            {
                // Tapping cycles rather than opening a dialog: seven choices do not
                // earn a screen of their own, and the current one is on the row.
                SubscriptionValueRow(
                    title = stringResource(Res.string.sub_update_interval),
                    value = settings.updateIntervalHours.toString(),
                    enabled = settings.autoUpdate,
                    onClick = {
                        val choices = SubscriptionSettings.INTERVAL_CHOICES
                        val next = choices[
                            (choices.indexOf(settings.updateIntervalHours) + 1) % choices.size
                        ]
                        onChanged(settings.copy(updateIntervalHours = next))
                    }
                )
            },
            {
                SubscriptionToggleRow(
                    title = stringResource(Res.string.sub_notify),
                    checked = settings.notifyOnUpdate,
                    onCheckedChange = { onChanged(settings.copy(notifyOnUpdate = it)) }
                )
            }
        )
        SubscriptionSettingsNote(stringResource(Res.string.sub_interval_note))

        Spacer(Modifier.height(16.dp))

        PkGroup(
            {
                SubscriptionToggleRow(
                    title = stringResource(Res.string.sub_update_on_open),
                    checked = settings.refreshOnOpen,
                    onCheckedChange = { onChanged(settings.copy(refreshOnOpen = it)) }
                )
            },
            {
                SubscriptionToggleRow(
                    title = stringResource(Res.string.sub_ping_on_launch),
                    checked = settings.pingOnLaunch,
                    onCheckedChange = { onChanged(settings.copy(pingOnLaunch = it)) }
                )
            },
            {
                SubscriptionToggleRow(
                    title = stringResource(Res.string.sub_connect_on_launch),
                    checked = settings.connectOnLaunch,
                    onCheckedChange = { onChanged(settings.copy(connectOnLaunch = it)) }
                )
            }
        )
        SubscriptionSettingsNote(stringResource(Res.string.sub_launch_note))

        // Smart connect runs where the app can start a transport's core on its own
        // to check it (Android and computers), so the switch is shown only there.
        if (currentUpdatePlatform().os != "ios") {
            Spacer(Modifier.height(16.dp))
            // The second note says the app moves when the server stops answering, and
            // only Android can keep that word: its service watches the tunnel's
            // traffic and notices a server that has gone quiet. A desktop
            // session moves too, but only from a line the app is already
            // retrying (a core or an engine that died, a server chosen while
            // connected that never answered); a server that goes quiet under a
            // running core it does not notice. iOS makes no move at all.
            val moves = currentUpdatePlatform().os == "android"
            PkGroup({
                SubscriptionToggleRow(
                    title = stringResource(Res.string.sub_smart_connect),
                    note = stringResource(Res.string.sub_smart_connect_note) +
                        if (moves) " " + stringResource(Res.string.sub_smart_connect_session_note) else "",
                    checked = settings.smartConnect,
                    onCheckedChange = { onChanged(settings.copy(smartConnect = it)) }
                )
            })
        }

        Spacer(Modifier.height(20.dp))
        PkSectionLabel(stringResource(Res.string.sub_server_list))
        Spacer(Modifier.height(8.dp))

        PkGroup(SubscriptionSort.entries.map { option ->
            @Composable {
                SubscriptionChoiceRow(
                    title = option.localizedLabel(),
                    selected = settings.sort == option,
                    onClick = { onChanged(settings.copy(sort = option)) }
                )
            }
        })

        Spacer(Modifier.height(16.dp))

        PkGroup(
            {
                SubscriptionToggleRow(
                    title = stringResource(Res.string.sub_prevent_duplicates),
                    note = stringResource(Res.string.sub_prevent_duplicates_note),
                    checked = settings.preventDuplicates,
                    onCheckedChange = { onChanged(settings.copy(preventDuplicates = it)) }
                )
            },
            {
                SubscriptionToggleRow(
                    title = stringResource(Res.string.sub_collapsible),
                    note = stringResource(Res.string.sub_collapsible_note),
                    checked = settings.collapsible,
                    onCheckedChange = { onChanged(settings.copy(collapsible = it)) }
                )
            }
        )
    }
}

/** The explanatory line Happ puts under a block of switches. */
@Composable
private fun SubscriptionSettingsNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, end = 4.dp)
    )
}

/** A switch of a group. [note] says what it does, under its name, where the name alone does not. */
@Composable
private fun SubscriptionToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    note: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (note != null) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        PkSwitch(checked = checked)
    }
}

/** One of a set. A tick rather than a radio, to match the rest of this sheet. */
@Composable
private fun SubscriptionChoiceRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (selected) {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** What the hub row says without opening anything. */
@Composable
fun SubscriptionSettings.hubSummary(): String = listOfNotNull(
    if (autoUpdate) stringResource(Res.string.sub_every_hours, updateIntervalHours) else stringResource(Res.string.sub_manual),
    sort.takeIf { it != SubscriptionSort.None }?.localizedLabel()
).joinToString(" · ")

/** The sort's name on screen; the model's own label() stays English for logs and tests. */
@Composable
fun SubscriptionSort.localizedLabel(): String = when (this) {
    SubscriptionSort.None -> stringResource(Res.string.sort_none)
    SubscriptionSort.Ping -> stringResource(Res.string.sort_ping)
    SubscriptionSort.Alphabetical -> stringResource(Res.string.sort_alphabetical)
}

/** Back arrow and title, so the screen is self-contained wherever it is shown. */
@Composable
private fun SubscriptionSettingsHeader(
    title: String,
    subtitle: String,
    onBack: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack, modifier = Modifier.size(40.dp)) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = stringResource(Res.string.action_back),
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
        Spacer(Modifier.width(6.dp))
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * A row that shows a value and changes it when tapped.
 *
 * Its own rather than the settings sheet's, which is private to that file — and
 * rightly so: this screen is shown by Android's sheet too, and a shared screen
 * that reaches into one platform's internals is shared in name only.
 */
@Composable
private fun SubscriptionValueRow(
    title: String,
    value: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val alpha = if (enabled) 1f else 0.4f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.primary.copy(alpha = alpha),
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.width(8.dp))
        Icon(
            imageVector = PkIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
            modifier = Modifier.size(18.dp)
        )
    }
}
