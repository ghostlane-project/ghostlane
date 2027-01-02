package org.olcbox.app.ui.features.home.services

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.rules_connections
import multiplatform_app.sharedui.generated.resources.rules_more
import multiplatform_app.sharedui.generated.resources.rules_what_goes_where
import multiplatform_app.sharedui.generated.resources.services_about
import multiplatform_app.sharedui.generated.resources.services_add
import multiplatform_app.sharedui.generated.resources.services_each
import multiplatform_app.sharedui.generated.resources.services_only_blocked
import multiplatform_app.sharedui.generated.resources.services_only_listed
import multiplatform_app.sharedui.generated.resources.services_title
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.data.model.Routed
import org.olcbox.app.ui.components.kit.PkNameLine
import org.olcbox.app.ui.components.kit.PkSwitch
import org.olcbox.app.ui.components.kit.pkHighlight
import org.olcbox.app.ui.components.kit.pkTied
import org.olcbox.app.ui.components.marks.MarkTile
import org.olcbox.app.ui.features.home.rules.CardLink
import org.olcbox.app.ui.features.home.rules.Hairline
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette

/** The card over all lists: the person's services, each by a country of its own. */
@Immutable
data class ServicesCardState(
    val on: Boolean,
    val rows: List<ServiceRow>,
    val rest: ServiceRow,
    /** Open connections of the running session, read only in the line that says them; null where there is none to count. */
    val connections: State<Int?>? = null,
    /** The mode in force sends only blocked sites through the tunnel: the last row is of those alone. */
    val onlyBlocked: Boolean = false,
    /** So with what the picked server's list names, where its provider tunnels nothing else. */
    val onlyListed: Boolean = false,
    /** "What goes where" can be opened: not while a session runs that cannot be asked. */
    val where: Boolean = true
)

/** What a press on the card does. */
data class ServicesCardActions(
    val onTurn: (Boolean) -> Unit,
    /** A press on a service, or with none on everything else. */
    val onService: (Routed?) -> Unit,
    val onAdd: () -> Unit,
    /** Opens "What goes where"; null where there is no such page to offer. */
    val onWhere: (() -> Unit)?
)

/** How many services stand in the card before the rest are asked for. */
internal const val SERVICES_SHOWN = 10

/** The side of a mark in a row. */
private val MARK = 38.dp

@Composable
fun ServicesCard(state: ServicesCardState, actions: ServicesCardActions, modifier: Modifier = Modifier) {
    val palette = LocalPkPalette.current
    val shape = RoundedCornerShape(14.dp)
    val line = if (state.on) palette.accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.outlineVariant
    var all by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .background(if (state.on) palette.accent.copy(alpha = 0.06f) else Color.Transparent)
            .border(1.dp, if (state.on) palette.accent else MaterialTheme.colorScheme.outlineVariant, shape)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(
                    value = state.on,
                    interactionSource = null,
                    indication = pkHighlight(shape),
                    role = Role.Switch,
                    onValueChange = actions.onTurn
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = PkIcons.AltRoute,
                contentDescription = null,
                tint = if (state.on) palette.accent else palette.textDim,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.services_title),
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 16.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = if (state.on) palette.accent else MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = stringResource(if (state.on) Res.string.services_each else Res.string.services_about),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textDim
                )
            }
            Spacer(Modifier.width(10.dp))
            PkSwitch(checked = state.on)
        }
        if (!state.on) return@Column

        // One more than the limit is shown as it is: "1 more" takes the row the service would.
        val fold = !all && state.rows.size > SERVICES_SHOWN + 1
        for (row in if (fold) state.rows.take(SERVICES_SHOWN) else state.rows) {
            Hairline(line)
            ServiceLine(row, noteOf(row.way, row.now), onClick = { actions.onService(row.what) })
        }
        if (fold) {
            Hairline(line)
            CardLink(text = stringResource(Res.string.rules_more, state.rows.size - SERVICES_SHOWN), onClick = { all = true })
        }
        Hairline(line)
        val through = when {
            state.onlyListed -> stringResource(Res.string.services_only_listed)
            state.onlyBlocked -> stringResource(Res.string.services_only_blocked)
            else -> null
        }
        ServiceLine(
            row = state.rest,
            note = listOfNotNull(through, noteOfRest(state.rest)).joinToString(" · "),
            onClick = { actions.onService(null) }
        )
        Hairline(line)
        AddLine(actions.onAdd)
        if (actions.onWhere != null) {
            Hairline(line)
            CardLink(
                enabled = state.where,
                text = stringResource(Res.string.rules_what_goes_where),
                note = state.connections?.value?.let { pluralStringResource(Res.plurals.rules_connections, it, it) },
                chevron = true,
                onClick = actions.onWhere
            )
        }
    }
}

@Composable
private fun ServiceLine(row: ServiceRow, note: String, onClick: () -> Unit) {
    val palette = LocalPkPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = null,
                indication = pkHighlight(RoundedCornerShape(8.dp)),
                role = Role.Button,
                onClick = onClick
            )
            .heightIn(min = 56.dp)
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MarkTile(routedMark(row.what), MARK)
        Spacer(Modifier.width(12.dp))
        PkNameLine(
            modifier = Modifier.weight(1f),
            nameLines = 2,
            lineGap = 3.dp,
            name = {
                Column {
                    Text(
                        text = pkTied(routedName(row.what)),
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = pkTied(note),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (row.now.state == WayState.GOES && row.gone == null) palette.textDim else palette.danger
                    )
                }
            },
            end = { WayPlace(row.way, row.now) }
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = PkIcons.ChevronRight,
            contentDescription = null,
            tint = palette.textMuted,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun AddLine(onClick: () -> Unit) {
    val palette = LocalPkPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = null,
                indication = pkHighlight(RoundedCornerShape(8.dp)),
                role = Role.Button,
                onClick = onClick
            )
            .heightIn(min = 56.dp)
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(MARK)
                .clip(RoundedCornerShape(MARK * 0.3f))
                .background(palette.link.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null, tint = palette.link, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = stringResource(Res.string.services_add),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            color = palette.link,
            modifier = Modifier.weight(1f)
        )
    }
}
