package org.olcbox.app.ui.components

import multiplatform_app.sharedui.generated.resources.region_blocked_only
import multiplatform_app.sharedui.generated.resources.remove_named
import multiplatform_app.sharedui.generated.resources.routing_blocked_hub
import multiplatform_app.sharedui.generated.resources.routing_blocked_note
import multiplatform_app.sharedui.generated.resources.routing_blocked_summary
import multiplatform_app.sharedui.generated.resources.routing_blocked_title
import multiplatform_app.sharedui.generated.resources.routing_china_hub
import multiplatform_app.sharedui.generated.resources.routing_china_summary
import multiplatform_app.sharedui.generated.resources.routing_china_title
import multiplatform_app.sharedui.generated.resources.routing_global_hub
import multiplatform_app.sharedui.generated.resources.routing_global_summary
import multiplatform_app.sharedui.generated.resources.routing_global_title
import multiplatform_app.sharedui.generated.resources.routing_iran_hub
import multiplatform_app.sharedui.generated.resources.routing_iran_summary
import multiplatform_app.sharedui.generated.resources.routing_iran_title
import multiplatform_app.sharedui.generated.resources.routing_russia_hub
import multiplatform_app.sharedui.generated.resources.routing_russia_summary
import multiplatform_app.sharedui.generated.resources.routing_russia_title
import multiplatform_app.sharedui.generated.resources.routing_rules_about_direct
import multiplatform_app.sharedui.generated.resources.routing_rules_about_tunnel
import multiplatform_app.sharedui.generated.resources.routing_rules_add
import multiplatform_app.sharedui.generated.resources.routing_rules_add_direct
import multiplatform_app.sharedui.generated.resources.routing_rules_add_hint
import multiplatform_app.sharedui.generated.resources.routing_rules_add_placeholder
import multiplatform_app.sharedui.generated.resources.routing_rules_add_tunnel
import multiplatform_app.sharedui.generated.resources.routing_rules_added
import multiplatform_app.sharedui.generated.resources.routing_rules_already
import multiplatform_app.sharedui.generated.resources.routing_rules_choice
import multiplatform_app.sharedui.generated.resources.routing_rules_clear
import multiplatform_app.sharedui.generated.resources.routing_rules_clear_confirm
import multiplatform_app.sharedui.generated.resources.routing_rules_direct
import multiplatform_app.sharedui.generated.resources.routing_rules_empty_direct
import multiplatform_app.sharedui.generated.resources.routing_rules_empty_tunnel
import multiplatform_app.sharedui.generated.resources.routing_rules_filter
import multiplatform_app.sharedui.generated.resources.routing_rules_filter_hint
import multiplatform_app.sharedui.generated.resources.routing_rules_kind_address
import multiplatform_app.sharedui.generated.resources.routing_rules_kind_site
import multiplatform_app.sharedui.generated.resources.routing_rules_move_direct
import multiplatform_app.sharedui.generated.resources.routing_rules_move_tunnel
import multiplatform_app.sharedui.generated.resources.routing_rules_moved
import multiplatform_app.sharedui.generated.resources.routing_rules_no_match
import multiplatform_app.sharedui.generated.resources.routing_rules_note
import multiplatform_app.sharedui.generated.resources.routing_rules_rooms
import multiplatform_app.sharedui.generated.resources.routing_rules_title
import multiplatform_app.sharedui.generated.resources.routing_rules_tunnel
import multiplatform_app.sharedui.generated.resources.routing_rules_unclear
import multiplatform_app.sharedui.generated.resources.action_cancel
import multiplatform_app.sharedui.generated.resources.action_clear
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.Button
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import org.olcbox.app.net.RuleKind
import org.olcbox.app.net.RuleSide
import org.olcbox.app.net.RulesAdded
import org.olcbox.app.net.RulesInput
import org.olcbox.app.ui.components.kit.PkIconButton
import org.olcbox.app.ui.components.kit.PkSearchField
import org.olcbox.app.update.currentUpdatePlatform
import org.jetbrains.compose.resources.StringResource
import multiplatform_app.sharedui.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.action_close
import multiplatform_app.sharedui.generated.resources.region_china
import multiplatform_app.sharedui.generated.resources.region_global
import multiplatform_app.sharedui.generated.resources.region_iran
import multiplatform_app.sharedui.generated.resources.region_russia
import multiplatform_app.sharedui.generated.resources.routing_lists_note
import multiplatform_app.sharedui.generated.resources.routing_provider_blocked
import multiplatform_app.sharedui.generated.resources.routing_provider_direct
import multiplatform_app.sharedui.generated.resources.routing_provider_dropped
import multiplatform_app.sharedui.generated.resources.routing_provider_mode
import multiplatform_app.sharedui.generated.resources.routing_provider_mode_applies
import multiplatform_app.sharedui.generated.resources.routing_provider_mode_not_offered
import multiplatform_app.sharedui.generated.resources.routing_provider_off
import multiplatform_app.sharedui.generated.resources.routing_provider_only_listed
import multiplatform_app.sharedui.generated.resources.routing_provider_only_listed_hub
import multiplatform_app.sharedui.generated.resources.routing_provider_sets
import multiplatform_app.sharedui.generated.resources.routing_provider_sets_missing
import multiplatform_app.sharedui.generated.resources.routing_provider_sets_waiting
import multiplatform_app.sharedui.generated.resources.routing_provider_switch
import multiplatform_app.sharedui.generated.resources.routing_provider_title
import multiplatform_app.sharedui.generated.resources.routing_provider_tunnel
import multiplatform_app.sharedui.generated.resources.routing_region
import multiplatform_app.sharedui.generated.resources.routing_region_subtitle
import multiplatform_app.sharedui.generated.resources.settings_routing
import androidx.compose.foundation.BorderStroke
import org.olcbox.app.net.RoutingRule
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.IconButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.ui.components.kit.PkScreenHeader
import org.olcbox.app.ui.components.kit.PkEvenRow
import org.olcbox.app.ui.components.kit.PkNameLine
import org.olcbox.app.ui.components.kit.PkSwitch
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette

/** The one routing editor used by Android, desktop and Apple clients. */
@Composable
fun RoutingSettingsScreen(
    settings: RoutingSettings,
    enabled: Boolean,
    availableModes: List<RoutingMode> = RoutingMode.entries,
    unavailableReason: String? = null,
    /** What the choice means on this platform, where that differs; shown while it applies. */
    note: String? = null,
    onChanged: (RoutingSettings) -> Unit,
    onBack: () -> Unit,
    /**
     * What the provider of the active server's list asks of routing, where this
     * platform follows it; null draws nothing. The screen still shows and saves
     * the user's own [settings]: the provider's plan is only added at a start.
     */
    providerCard: ProviderRoutingCard? = null,
    onProviderRoutingChanged: (Boolean) -> Unit = {},
    /** Whether the sentence about rooms is true here; it is on the systems whose rooms keep a rule only in part. */
    roomsNote: Boolean = roomsTakeRulesInPart()
) {
    var selectingRegion by remember { mutableStateOf(false) }
    if (selectingRegion) {
        AlertDialog(
            onDismissRequest = { selectingRegion = false },
            title = { Text(stringResource(Res.string.routing_region)) },
            text = {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column {
                        availableModes.forEachIndexed { index, mode ->
                            RoutingChoiceRow(
                                selected = settings.mode == mode,
                                icon = if (mode == RoutingMode.Global) PkIcons.Public else PkIcons.SwapVert,
                                title = mode.localizedTitle(),
                                subtitle = mode.localizedSummary(),
                                enabled = enabled,
                                onClick = {
                                    onChanged(settings.copy(mode = mode))
                                    selectingRegion = false
                                }
                            )
                            if (index != availableModes.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { selectingRegion = false }) { Text(stringResource(Res.string.action_close)) } }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp)
    ) {
        PkScreenHeader(title = stringResource(Res.string.settings_routing), subtitle = providerCard.summaryInForce(settings.mode), onBack = onBack)
        Spacer(Modifier.height(20.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column {
                RoutingValueRow(
                    icon = PkIcons.SwapVert,
                    title = stringResource(Res.string.routing_region),
                    subtitle = stringResource(Res.string.routing_region_subtitle),
                    value = settings.mode.regionLabel(),
                    enabled = enabled,
                    onClick = { selectingRegion = true }
                )
            }
        }
        if (providerCard?.on == true && providerCard.mode != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(Res.string.routing_provider_mode_applies),
                style = MaterialTheme.typography.bodySmall,
                color = LocalPkPalette.current.textDim
            )
        }
        if (providerCard != null) {
            Spacer(Modifier.height(16.dp))
            ProviderRoutingCardView(card = providerCard, enabled = enabled, onChanged = onProviderRoutingChanged)
        }
        Spacer(Modifier.height(16.dp))
        CustomRulesCard(settings = settings, enabled = enabled, roomsNote = roomsNote, onChanged = onChanged)
        Spacer(Modifier.height(16.dp))
        if (unavailableReason == null && note != null) {
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = LocalPkPalette.current.textDim
            )
            Spacer(Modifier.height(8.dp))
        }
        Text(
            text = unavailableReason
                ?: stringResource(
                    if (settings.mode == RoutingMode.BlockedOnly) Res.string.routing_blocked_note
                    else Res.string.routing_lists_note
                ),
            style = MaterialTheme.typography.bodySmall,
            color = LocalPkPalette.current.textDim
        )
    }
}

/**
 * What the provider of the active server's list asks of routing: its name, the
 * user's own switch for the list, and, while it is on, what the plan adds. The
 * switch is the person's: off, the list's routing is not part of any start.
 */
@Composable
private fun ProviderRoutingCardView(card: ProviderRoutingCard, enabled: Boolean, onChanged: (Boolean) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = card.on, enabled = enabled, role = Role.Switch, onValueChange = onChanged),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(Res.string.routing_provider_title),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        card.listName,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = LocalPkPalette.current.textDim
                    )
                    Text(
                        stringResource(Res.string.routing_provider_switch),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(12.dp))
                PkSwitch(checked = card.on, enabled = enabled)
            }
            if (!card.on) {
                ProviderRoutingLine(stringResource(Res.string.routing_provider_off))
            } else {
                if (card.onlyListed) ProviderRoutingLine(stringResource(Res.string.routing_provider_only_listed))
                card.mode?.let { ProviderRoutingLine(stringResource(Res.string.routing_provider_mode, it.localizedTitle())) }
                if (card.modeNotOffered) ProviderRoutingLine(stringResource(Res.string.routing_provider_mode_not_offered))
                if (card.direct > 0) ProviderRoutingLine(stringResource(Res.string.routing_provider_direct, card.direct))
                if (card.tunnel > 0) ProviderRoutingLine(stringResource(Res.string.routing_provider_tunnel, card.tunnel))
                if (card.blocked > 0) ProviderRoutingLine(stringResource(Res.string.routing_provider_blocked, card.blocked))
                when (val sets = card.sets) {
                    null -> Unit
                    is ProviderRoutingCard.Sets.Waiting -> ProviderRoutingLine(stringResource(Res.string.routing_provider_sets_waiting, sets.count))
                    is ProviderRoutingCard.Sets.Ready -> {
                        if (sets.carried > 0) ProviderRoutingLine(stringResource(Res.string.routing_provider_sets, sets.carried))
                        if (sets.missing > 0) ProviderRoutingLine(stringResource(Res.string.routing_provider_sets_missing, sets.missing))
                    }
                }
                if (card.dropped > 0) ProviderRoutingLine(stringResource(Res.string.routing_provider_dropped, card.dropped))
            }
        }
    }
}

@Composable
private fun ProviderRoutingLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = LocalPkPalette.current.textDim)
}

@Composable
private fun RoutingChoiceRow(selected: Boolean, icon: ImageVector, title: String, subtitle: String, enabled: Boolean, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else 0.42f
    Row(
        modifier = Modifier.fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = (if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant).copy(alpha = alpha), modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha), fontSize = 12.sp, maxLines = 6, overflow = TextOverflow.Ellipsis)
        }
        if (selected) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary.copy(alpha = alpha), modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun RoutingValueRow(icon: ImageVector, title: String, subtitle: String, value: String, enabled: Boolean, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else 0.42f
    Row(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha), modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            // The setting's name first, and what it is set to beside it only while
            // the name is whole. The value used to take what it wanted and leave
            // the name the rest: "Mode" beside "All traffic through VPN" on a
            // narrow phone was one letter to a line.
            PkNameLine(
                modifier = Modifier.fillMaxWidth(),
                gap = 10.dp,
                lineGap = 2.dp,
                name = {
                    Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
                },
                end = {
                    Text(value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary.copy(alpha = alpha))
                }
            )
            Text(subtitle, fontSize = 12.sp, maxLines = 6, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
        }
        Spacer(Modifier.width(5.dp))
        Icon(PkIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha), modifier = Modifier.size(18.dp))
    }
}

/**
 * The systems on which an olcRTC room takes a tunnel rule only as far as the room's own
 * routing allows: it can take a site out of a region's direct list and nothing more.
 */
internal fun roomsTakeRulesInPart(): Boolean = currentUpdatePlatform().os in setOf("android", "ios", "linux")

/**
 * The user's own rules. One field takes a site, an address or a whole pasted list and a
 * choice of where it goes; under it each list is a block of its own, with what is in it,
 * a way to move an entry to the other list and to remove it.
 *
 * [initialInput], [initialSide] and [initialReport] only start the card in a state the
 * screen renders and tests look at; the screen never sets them.
 */
@Composable
internal fun CustomRulesCard(
    settings: RoutingSettings,
    enabled: Boolean,
    roomsNote: Boolean,
    onChanged: (RoutingSettings) -> Unit,
    initialInput: String = "",
    initialSide: RuleSide = RuleSide.Direct,
    initialReport: RulesAdded? = null
) {
    val pk = LocalPkPalette.current
    var input by rememberSaveable { mutableStateOf(initialInput) }
    var sideName by rememberSaveable { mutableStateOf(initialSide.name) }
    var report by remember { mutableStateOf(initialReport) }
    val side = RuleSide.valueOf(sideName)
    fun submit() {
        if (!enabled || input.isBlank()) return
        val result = RulesInput.add(settings, side, input)
        if (result.understood > 0) onChanged(result.settings)
        input = result.remainder
        report = result
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(Res.string.routing_rules_title),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    stringResource(Res.string.routing_rules_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = pk.textDim
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        report = null
                    },
                    enabled = enabled,
                    singleLine = false,
                    minLines = 1,
                    maxLines = 5,
                    isError = report?.unclear?.isNotEmpty() == true && input.isNotEmpty(),
                    label = { Text(stringResource(Res.string.routing_rules_add_hint)) },
                    placeholder = { Text(stringResource(Res.string.routing_rules_add_placeholder)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onPreviewKeyEvent { event ->
                            // Enter adds; Shift+Enter is a new line, for a list typed by hand.
                            val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
                            if (enter && !event.isShiftPressed) {
                                if (event.type == KeyEventType.KeyDown) submit()
                                true
                            } else {
                                false
                            }
                        }
                )
                RuleSideChoice(selected = side, enabled = enabled, onSelected = { sideName = it.name })
                Button(
                    onClick = { submit() },
                    enabled = enabled && input.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(stringResource(Res.string.routing_rules_add), textAlign = TextAlign.Center) }
                report?.let { RulesReport(it) }
            }
            RuleListBlock(
                title = stringResource(Res.string.routing_rules_direct),
                about = stringResource(Res.string.routing_rules_about_direct),
                empty = stringResource(Res.string.routing_rules_empty_direct),
                entries = settings.directRules,
                enabled = enabled,
                moveLabel = { stringResource(Res.string.routing_rules_move_tunnel, it) },
                onMove = { onChanged(RulesInput.move(settings, it)) },
                onRemove = { onChanged(settings.withoutRule(it)) },
                onClear = { onChanged(RulesInput.clear(settings, RuleSide.Direct)) }
            )
            RuleListBlock(
                title = stringResource(Res.string.routing_rules_tunnel),
                about = stringResource(Res.string.routing_rules_about_tunnel),
                empty = stringResource(Res.string.routing_rules_empty_tunnel),
                entries = settings.tunnelRules,
                enabled = enabled,
                moveLabel = { stringResource(Res.string.routing_rules_move_direct, it) },
                onMove = { onChanged(RulesInput.move(settings, it)) },
                onRemove = { onChanged(settings.withoutRule(it)) },
                onClear = { onChanged(RulesInput.clear(settings, RuleSide.Tunnel)) }
            )
            if (roomsNote) {
                Text(
                    stringResource(Res.string.routing_rules_rooms),
                    style = MaterialTheme.typography.bodySmall,
                    color = pk.textDim
                )
            }
        }
    }
}

/** Two choices, one of them always selected: where what is typed goes. */
@Composable
private fun RuleSideChoice(selected: RuleSide, enabled: Boolean, onSelected: (RuleSide) -> Unit) {
    val pk = LocalPkPalette.current
    val shape = RoundedCornerShape(12.dp)
    val group = stringResource(Res.string.routing_rules_choice)
    val choices = listOf(
        RuleSide.Direct to stringResource(Res.string.routing_rules_add_direct),
        RuleSide.Tunnel to stringResource(Res.string.routing_rules_add_tunnel)
    )
    val alpha = if (enabled) 1f else 0.42f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(3.dp)
            .selectableGroup()
            .semantics { contentDescription = group },
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        choices.forEach { (side, label) ->
            val on = side == selected
            val inner = RoundedCornerShape(9.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(inner)
                    .background(if (on) pk.accentSoft else Color.Transparent)
                    .border(1.dp, if (on) pk.accent.copy(alpha = alpha) else Color.Transparent, inner)
                    .selectable(selected = on, enabled = enabled, role = Role.RadioButton, onClick = { onSelected(side) })
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (on) {
                        Icon(Icons.Rounded.Check, null, tint = pk.accent.copy(alpha = alpha), modifier = Modifier.size(16.dp))
                    }
                    Text(
                        label,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        color = (if (on) pk.accent else MaterialTheme.colorScheme.onSurfaceVariant).copy(alpha = alpha)
                    )
                }
            }
        }
    }
}

/** What one press of Add did, in one line, and the pieces that were not understood under it. */
@Composable
private fun RulesReport(report: RulesAdded) {
    val pk = LocalPkPalette.current
    val said = mutableListOf<String>()
    if (report.added > 0) said += stringResource(Res.string.routing_rules_added, report.added)
    if (report.moved > 0) said += stringResource(Res.string.routing_rules_moved, report.moved)
    if (report.already > 0) said += stringResource(Res.string.routing_rules_already, report.already)
    val shown = report.unclear.take(UNCLEAR_SHOWN).joinToString(", ") + if (report.unclear.size > UNCLEAR_SHOWN) ", …" else ""
    Column(
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (said.isNotEmpty()) {
            Text(said.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall, color = pk.success)
        }
        if (report.unclear.isNotEmpty()) {
            Text(stringResource(Res.string.routing_rules_unclear, shown), style = MaterialTheme.typography.bodySmall, color = pk.danger)
        }
    }
}

private const val UNCLEAR_SHOWN = 5

/**
 * One list of the user's rules as a block of its own: its name and how many it holds, what
 * it is for, its entries as rows, and for a long list a filter and Remove all behind a confirm.
 */
@Composable
private fun RuleListBlock(
    title: String,
    about: String,
    empty: String,
    entries: List<String>,
    enabled: Boolean,
    moveLabel: @Composable (String) -> String,
    onMove: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit
) {
    val pk = LocalPkPalette.current
    var query by rememberSaveable(title) { mutableStateOf("") }
    var confirming by remember { mutableStateOf(false) }
    val shown = RulesInput.filter(entries, query)
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(Res.string.routing_rules_clear_confirm, title)) },
            confirmButton = {
                TextButton(onClick = { confirming = false; onClear() }) { Text(stringResource(Res.string.routing_rules_clear)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(Res.string.action_cancel)) }
            }
        )
    }
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                modifier = Modifier.weight(1f),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (entries.isEmpty()) Color.Transparent else pk.accentSoft,
                border = BorderStroke(1.dp, if (entries.isEmpty()) MaterialTheme.colorScheme.outlineVariant else pk.accent)
            ) {
                Text(
                    entries.size.toString(),
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (entries.isEmpty()) pk.textDim else pk.accent
                )
            }
        }
        Text(about, style = MaterialTheme.typography.bodySmall, color = pk.textDim)
        if (entries.isEmpty()) {
            Text(empty, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            if (entries.size > RulesInput.FILTER_FROM) {
                val label = stringResource(Res.string.routing_rules_filter)
                PkSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    label = label,
                    placeholder = stringResource(Res.string.routing_rules_filter_hint),
                    clearLabel = stringResource(Res.string.action_clear),
                    focusRequester = remember { FocusRequester() },
                    onEscape = { query = "" }
                )
            }
            if (shown.isEmpty()) {
                Text(
                    stringResource(Res.string.routing_rules_no_match),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            shown.forEachIndexed { index, entry ->
                if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                RuleRow(
                    entry = entry,
                    enabled = enabled,
                    moveLabel = moveLabel(entry),
                    onMove = { onMove(entry) },
                    onRemove = { onRemove(entry) }
                )
            }
            TextButton(onClick = { confirming = true }, enabled = enabled) {
                Text(stringResource(Res.string.routing_rules_clear), color = pk.danger.copy(alpha = if (enabled) 1f else 0.42f))
            }
        }
    }
}

@Composable
private fun RuleRow(entry: String, enabled: Boolean, moveLabel: String, onMove: () -> Unit, onRemove: () -> Unit) {
    val pk = LocalPkPalette.current
    val kind = when (RulesInput.kindOf(entry)) {
        RuleKind.Site -> stringResource(Res.string.routing_rules_kind_site)
        RuleKind.Address -> stringResource(Res.string.routing_rules_kind_address)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(entry, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurface)
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = Color.Transparent,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Text(
                    kind,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = pk.textDim
                )
            }
        }
        PkIconButton(
            icon = PkIcons.SwapVert,
            contentDescription = moveLabel,
            onClick = onMove,
            size = 32,
            corner = 10,
            enabled = enabled,
            touch = 44
        )
        PkIconButton(
            icon = PkIcons.Close,
            contentDescription = stringResource(Res.string.remove_named, entry),
            onClick = onRemove,
            size = 32,
            corner = 10,
            enabled = enabled,
            touch = 44
        )
    }
}

@Composable
private fun RoutingMode.regionLabel(): String = when (this) {
    RoutingMode.Global -> stringResource(Res.string.region_global)
    RoutingMode.BypassRussia -> stringResource(Res.string.region_russia)
    RoutingMode.BypassIran -> stringResource(Res.string.region_iran)
    RoutingMode.BypassChina -> stringResource(Res.string.region_china)
    RoutingMode.BlockedOnly -> stringResource(Res.string.region_blocked_only)
}

/**
 * A routing mode's name, description and one-line hub summary on screen. The
 * model's own title(), summary() and hubSummary() stay English, for logs and tests.
 */
@Composable
fun RoutingMode.localizedTitle(): String = stringResource(titleRes())

@Composable
fun RoutingMode.localizedSummary(): String = stringResource(summaryRes())

@Composable
fun RoutingMode.localizedHubSummary(): String = stringResource(hubSummaryRes())

/** What the settings say of routing while this list is in use: [modeInForce]'s words, or that only what the list names is tunnelled. */
@Composable
fun ProviderRoutingCard?.summaryInForce(own: RoutingMode): String =
    if (tunnelsOnlyListed()) stringResource(Res.string.routing_provider_only_listed_hub) else modeInForce(own).localizedHubSummary()

internal fun RoutingMode.titleRes(): StringResource = when (this) {
    RoutingMode.Global -> Res.string.routing_global_title
    RoutingMode.BypassRussia -> Res.string.routing_russia_title
    RoutingMode.BypassIran -> Res.string.routing_iran_title
    RoutingMode.BypassChina -> Res.string.routing_china_title
    RoutingMode.BlockedOnly -> Res.string.routing_blocked_title
}

internal fun RoutingMode.summaryRes(): StringResource = when (this) {
    RoutingMode.Global -> Res.string.routing_global_summary
    RoutingMode.BypassRussia -> Res.string.routing_russia_summary
    RoutingMode.BypassIran -> Res.string.routing_iran_summary
    RoutingMode.BypassChina -> Res.string.routing_china_summary
    RoutingMode.BlockedOnly -> Res.string.routing_blocked_summary
}

internal fun RoutingMode.hubSummaryRes(): StringResource = when (this) {
    RoutingMode.Global -> Res.string.routing_global_hub
    RoutingMode.BypassRussia -> Res.string.routing_russia_hub
    RoutingMode.BypassIran -> Res.string.routing_iran_hub
    RoutingMode.BypassChina -> Res.string.routing_china_hub
    RoutingMode.BlockedOnly -> Res.string.routing_blocked_hub
}
