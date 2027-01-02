package org.olcbox.app.ui.features.home.rules

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.group_no_answer
import multiplatform_app.sharedui.generated.resources.own_title
import multiplatform_app.sharedui.generated.resources.rules_own_lost
import multiplatform_app.sharedui.generated.resources.rules_auto
import multiplatform_app.sharedui.generated.resources.rules_blocked
import multiplatform_app.sharedui.generated.resources.rules_chosen
import multiplatform_app.sharedui.generated.resources.rules_connections
import multiplatform_app.sharedui.generated.resources.rules_directly
import multiplatform_app.sharedui.generated.resources.rules_more
import multiplatform_app.sharedui.generated.resources.rules_on
import multiplatform_app.sharedui.generated.resources.rules_several
import multiplatform_app.sharedui.generated.resources.rules_sets_coming
import multiplatform_app.sharedui.generated.resources.rules_subtitle
import multiplatform_app.sharedui.generated.resources.rules_title
import multiplatform_app.sharedui.generated.resources.rules_what_goes_where
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.net.serverName
import org.olcbox.app.ui.components.kit.PkNameLine
import org.olcbox.app.ui.components.kit.boardWords
import org.olcbox.app.ui.components.kit.fill
import org.olcbox.app.ui.components.kit.pkHighlight
import org.olcbox.app.ui.components.kit.pkMono
import org.olcbox.app.ui.components.kit.pkPingColor
import org.olcbox.app.ui.components.kit.pkTied
import org.olcbox.app.ui.components.marks.MarkTile
import org.olcbox.app.ui.components.marks.Marks
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette

/** The card over a list's servers: the way by the list's rules. */
@Immutable
data class RulesCardState(
    /** The list goes by its rules: the card is open on its groups. */
    val chosen: Boolean,
    val rows: List<GroupRow>,
    /** Open connections of the running session, read only in the line that says them; null where there is none to count. */
    val connections: State<Int?>? = null,
    /** A session is up: the card then says the rules are at work, and not only picked. */
    val running: Boolean = false,
    /** How many sites of their own the person keeps in this list. */
    val sites: Int = 0,
    /** The running session was started before those were changed. */
    val pending: Pending? = null,
    /** The running session was written without some of the list's sets. */
    val waiting: Boolean = false,
    /** A site of the person's own has lost its server or group. */
    val lost: Boolean = false,
    /** "What goes where" can be opened: not while a session runs that cannot be asked. */
    val where: Boolean = true
)

/** How many groups stand in the card before the rest are asked for. */
internal const val GROUPS_SHOWN = 8

@Composable
fun RulesCard(
    state: RulesCardState,
    onChoose: () -> Unit,
    onGroup: (String) -> Unit,
    /** Opens "What goes where"; null where there is no such page to offer. */
    onWhere: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** Opens "Your sites"; null where there is no such page to offer. */
    onOwn: (() -> Unit)? = null,
    onApply: () -> Unit = {}
) {
    val palette = LocalPkPalette.current
    val shape = RoundedCornerShape(14.dp)
    val line = if (state.chosen) palette.accent.copy(alpha = 0.16f) else MaterialTheme.colorScheme.outlineVariant
    var all by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            // Over the card's own surface: on the page's bare ground the tint is grey in the light look.
            .background(if (state.chosen) palette.accent.copy(alpha = 0.06f) else Color.Transparent)
            .border(1.dp, if (state.chosen) palette.accent else MaterialTheme.colorScheme.outlineVariant, shape)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .selectable(
                    selected = state.chosen,
                    interactionSource = null,
                    indication = pkHighlight(shape),
                    role = Role.RadioButton,
                    onClick = { if (!state.chosen) onChoose() }
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = PkIcons.AltRoute,
                contentDescription = null,
                tint = if (state.chosen) palette.accent else palette.textDim,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(10.dp))
            PkNameLine(
                modifier = Modifier.weight(1f),
                nameLines = 3,
                name = {
                    Column {
                        Text(
                            text = stringResource(Res.string.rules_title),
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontSize = 16.sp,
                                lineHeight = 21.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = if (state.chosen) palette.accent else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(Res.string.rules_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textDim
                        )
                    }
                },
                // The word as well as the colour says which way the list goes.
                end = if (!state.chosen) null else {
                    {
                        Text(
                            text = stringResource(
                                if (state.running) Res.string.rules_on else Res.string.rules_chosen
                            ).uppercase(),
                            style = pkMono(10, 0.8),
                            color = palette.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.accent.copy(alpha = 0.16f))
                                .padding(horizontal = 7.dp, vertical = 5.dp)
                        )
                    }
                }
            )
        }
        if (!state.chosen) return@Column

        // One more than the limit is shown as it is: "1 more" takes the row the group would.
        val fold = !all && state.rows.size > GROUPS_SHOWN + 1
        val rows = if (fold) state.rows.take(GROUPS_SHOWN) else state.rows
        rows.forEach { row ->
            Hairline(line)
            GroupLine(row, onClick = { onGroup(row.name) })
        }
        if (fold) {
            Hairline(line)
            CardLink(
                text = stringResource(Res.string.rules_more, state.rows.size - GROUPS_SHOWN),
                onClick = { all = true }
            )
        }
        if (onWhere != null) {
            Hairline(line)
            // Kept in its place while the session cannot be asked, so that nothing moves under a finger
            // when it can: the iPhone's app, opened again, waits some seconds for the extension.
            CardLink(
                enabled = state.where,
                text = stringResource(Res.string.rules_what_goes_where),
                note = state.connections?.value?.let { pluralStringResource(Res.plurals.rules_connections, it, it) },
                chevron = true,
                onClick = onWhere
            )
        }
        if (onOwn != null) {
            Hairline(line)
            CardLink(
                text = stringResource(Res.string.own_title),
                note = state.sites.takeIf { it > 0 }?.toString(),
                warning = if (state.lost) stringResource(Res.string.rules_own_lost) else null,
                chevron = true,
                onClick = onOwn
            )
        }
        if (state.waiting) {
            Hairline(line)
            Text(
                text = stringResource(Res.string.rules_sets_coming),
                style = MaterialTheme.typography.bodySmall,
                color = palette.textDim,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
            )
        }
        if (state.pending != null) {
            Hairline(line)
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = pendingWords(state.pending),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textDim
                )
                ApplyButton(onApply)
            }
        }
    }
}

@Composable
internal fun Hairline(color: Color) {
    Box(Modifier.fillMaxWidth().height(1.dp).background(color))
}

@Composable
private fun GroupLine(row: GroupRow, onClick: () -> Unit) {
    val palette = LocalPkPalette.current
    val named = remember(row.name) { Marks.ofGroup(row.name) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = null,
                indication = pkHighlight(RoundedCornerShape(8.dp)),
                role = Role.Button,
                onClick = onClick
            )
            .heightIn(min = 50.dp)
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MarkTile(named.mark, 34.dp)
        Spacer(Modifier.width(11.dp))
        PkNameLine(
            modifier = Modifier.weight(1f),
            nameLines = 2,
            notesAtEnd = true,
            lineGap = 3.dp,
            name = {
                Text(
                    text = pkTied(named.name),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            notes = if (!row.auto) null else {
                {
                    Text(
                        text = stringResource(Res.string.rules_auto).uppercase(),
                        style = pkMono(10, 0.6),
                        color = palette.textDim
                    )
                }
            },
            end = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = pkTied(wayName(row.end)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = wayColor(row.end),
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Delay(row.delayMs, row.silent)
                }
            }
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
internal fun CardLink(
    text: String,
    onClick: () -> Unit,
    note: String? = null,
    chevron: Boolean = false,
    warning: String? = null,
    /** Not to be pressed: dim, and with no chevron, in the room it has when it is. */
    enabled: Boolean = true
) {
    val palette = LocalPkPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                enabled = enabled,
                interactionSource = null,
                indication = pkHighlight(RoundedCornerShape(8.dp)),
                role = Role.Button,
                onClick = onClick
            )
            .heightIn(min = 48.dp)
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PkNameLine(
            modifier = Modifier.weight(1f),
            nameLines = 2,
            lineGap = 3.dp,
            name = {
                Column {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (enabled) palette.link else palette.textDim
                    )
                    if (warning != null) {
                        Text(text = warning, style = MaterialTheme.typography.bodySmall, color = palette.accent2)
                    }
                }
            },
            end = note?.let {
                { Text(text = it, style = pkMono(11, 0.4), color = palette.link) }
            }
        )
        if (chevron) {
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = PkIcons.ChevronRight,
                contentDescription = null,
                tint = if (enabled) palette.link else Color.Transparent,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/** A server's name for the groups may hold the caption its list wrote behind it, which no row of theirs has a place for. */
internal fun shownServer(name: String): String = serverName(name).name

/** Where a way comes out, in words. */
@Composable
internal fun wayName(end: WayEnd): String = when (end) {
    is WayEnd.Server -> shownServer(end.name)
    WayEnd.Direct -> stringResource(Res.string.rules_directly)
    WayEnd.Block -> stringResource(Res.string.rules_blocked)
    WayEnd.Several -> stringResource(Res.string.rules_several)
}

/** The colours the app has for what is not through a server. */
@Composable
internal fun wayColor(end: WayEnd) = when (end) {
    WayEnd.Direct -> LocalPkPalette.current.accent2
    WayEnd.Block -> LocalPkPalette.current.danger
    else -> MaterialTheme.colorScheme.onSurface
}

/** What a server answered; nothing where nobody asked it. */
@Composable
internal fun Delay(delayMs: Int?, silent: Boolean) {
    val palette = LocalPkPalette.current
    val text = when {
        silent -> stringResource(Res.string.group_no_answer)
        delayMs != null -> boardWords().pingMs.fill(delayMs)
        else -> return
    }
    Text(
        text = text,
        style = pkMono(11, 0.2),
        color = if (silent || delayMs == null) palette.danger else pkPingColor(delayMs),
        textAlign = TextAlign.End,
        modifier = Modifier.widthIn(min = 40.dp)
    )
}
