package org.olcbox.app.ui.components

import multiplatform_app.sharedui.generated.resources.every_hour
import multiplatform_app.sharedui.generated.resources.every_day
import multiplatform_app.sharedui.generated.resources.every_week
import multiplatform_app.sharedui.generated.resources.every_n_hours
import org.jetbrains.compose.resources.pluralStringResource
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.rotate
import org.olcbox.app.ui.theme.LocalPkPalette
import multiplatform_app.sharedui.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.sort_alphabetical
import multiplatform_app.sharedui.generated.resources.sort_none
import multiplatform_app.sharedui.generated.resources.sort_ping
import multiplatform_app.sharedui.generated.resources.sub_auto_update
import multiplatform_app.sharedui.generated.resources.sub_collapsible
import multiplatform_app.sharedui.generated.resources.sub_collapsible_note
import multiplatform_app.sharedui.generated.resources.sub_interval_note
import multiplatform_app.sharedui.generated.resources.sub_manual
import multiplatform_app.sharedui.generated.resources.sub_notify
import multiplatform_app.sharedui.generated.resources.sub_prevent_duplicates
import multiplatform_app.sharedui.generated.resources.sub_prevent_duplicates_note
import multiplatform_app.sharedui.generated.resources.sub_server_list
import multiplatform_app.sharedui.generated.resources.sub_update_interval
import multiplatform_app.sharedui.generated.resources.sub_update_on_open
import multiplatform_app.sharedui.generated.resources.sub_updating
import org.olcbox.app.ui.components.kit.pkTvFocus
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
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
    onChanged: (SubscriptionSettings) -> Unit
) {
    SettingsPage(gap = 0.dp) {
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
                SubscriptionIntervalRow(
                    hours = settings.updateIntervalHours,
                    enabled = settings.autoUpdate,
                    onSelected = { onChanged(settings.copy(updateIntervalHours = it)) }
                )
            },
            {
                SubscriptionToggleRow(
                    title = stringResource(Res.string.sub_notify),
                    checked = settings.notifyOnUpdate,
                    onCheckedChange = { onChanged(settings.copy(notifyOnUpdate = it)) }
                )
            },
            {
                SubscriptionToggleRow(
                    title = stringResource(Res.string.sub_update_on_open),
                    checked = settings.refreshOnOpen,
                    onCheckedChange = { onChanged(settings.copy(refreshOnOpen = it)) }
                )
            }
        )
        SubscriptionSettingsNote(stringResource(Res.string.sub_interval_note))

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
                tint = LocalPkPalette.current.accent,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

/** What the hub row says without opening anything. */
@Composable
fun SubscriptionSettings.hubSummary(): String = listOfNotNull(
    if (autoUpdate) everyHoursText(updateIntervalHours) else stringResource(Res.string.sub_manual),
    sort.takeIf { it != SubscriptionSort.None }?.localizedLabel()
).joinToString(" · ")

/** "Every hour", "Every 6 hours", "Every day": an interval as a person says it. */
@Composable
fun everyHoursText(hours: Int): String = when (hours) {
    1 -> stringResource(Res.string.every_hour)
    24 -> stringResource(Res.string.every_day)
    168 -> stringResource(Res.string.every_week)
    else -> pluralStringResource(Res.plurals.every_n_hours, hours, hours)
}

/** The sort's name on screen; the model's own label() stays English for logs and tests. */
@Composable
fun SubscriptionSort.localizedLabel(): String = when (this) {
    SubscriptionSort.None -> stringResource(Res.string.sort_none)
    SubscriptionSort.Ping -> stringResource(Res.string.sort_ping)
    SubscriptionSort.Alphabetical -> stringResource(Res.string.sort_alphabetical)
}

/** How often the lists refresh: the value on the row, and the seven choices in a menu under it. */
@Composable
private fun SubscriptionIntervalRow(
    hours: Int,
    enabled: Boolean,
    onSelected: (Int) -> Unit
) {
    val alpha = if (enabled) 1f else 0.4f
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pkTvFocus()
                .clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                .heightIn(min = 52.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(Res.string.sub_update_interval),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            // The list opens under the value it changes, at the far end of the row.
            Box {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = everyHoursText(hours),
                        style = MaterialTheme.typography.bodyLarge,
                        color = LocalPkPalette.current.accent.copy(alpha = alpha),
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.width(8.dp))
                    // Points down: a list opens here, no page.
                    Icon(
                        imageVector = PkIcons.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
                        modifier = Modifier.size(18.dp).rotate(90f)
                    )
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    SubscriptionSettings.INTERVAL_CHOICES.forEach { choice ->
                        DropdownMenuItem(
                            text = { Text(everyHoursText(choice)) },
                            trailingIcon = if (choice == hours) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, tint = LocalPkPalette.current.accent) }
                            } else {
                                null
                            },
                            onClick = {
                                open = false
                                onSelected(choice)
                            }
                        )
                    }
                }
            }
        }
    }
}
