package org.olcbox.app.ui.features.home.rules

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_clear
import multiplatform_app.sharedui.generated.resources.group_as_list
import multiplatform_app.sharedui.generated.resources.group_block
import multiplatform_app.sharedui.generated.resources.group_changes_at_once
import multiplatform_app.sharedui.generated.resources.group_directly
import multiplatform_app.sharedui.generated.resources.group_in_use
import multiplatform_app.sharedui.generated.resources.group_measure
import multiplatform_app.sharedui.generated.resources.group_which_server
import multiplatform_app.sharedui.generated.resources.rules_auto
import multiplatform_app.sharedui.generated.resources.search_nothing
import multiplatform_app.sharedui.generated.resources.search_placeholder
import multiplatform_app.sharedui.generated.resources.search_rooms
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.ui.components.kit.LocalCloseSheet
import org.olcbox.app.ui.components.kit.PkBottomSheet
import org.olcbox.app.ui.components.kit.PkNameLine
import org.olcbox.app.ui.components.kit.PkSearchField
import org.olcbox.app.ui.components.kit.PkSheetSurface
import org.olcbox.app.ui.components.kit.PkTooltip
import org.olcbox.app.ui.components.kit.pkHighlight
import org.olcbox.app.ui.components.kit.pkMono
import org.olcbox.app.ui.components.kit.pkTied
import org.olcbox.app.ui.components.marks.MarkTile
import org.olcbox.app.ui.components.marks.Marks
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette

/** From this many members up the sheet has a search field. */
internal const val SEARCH_FROM = 20

/** What the sheet of a group does. */
data class GroupSheetActions(
    /** Null where nothing can be asked now: no session to ask through. */
    val onMeasure: (() -> Unit)?,
    /** A press on a member, or on "As the list decides" with none; the sheet then goes. */
    val onChoose: (String?) -> Unit,
    val testing: Boolean = false,
    /** Whether a press takes effect with no new start, which the last line then says. */
    val atOnce: Boolean = true
)

@Composable
fun GroupSheet(state: GroupSheetState, actions: GroupSheetActions, onDismiss: () -> Unit) {
    val named = remember(state.name) { Marks.ofGroup(state.name) }
    PkBottomSheet(
        title = named.name,
        subtitle = stringResource(Res.string.group_which_server),
        onDismiss = onDismiss,
        action = measureButton(actions),
        lead = { MarkTile(named.mark, 44.dp) }
    ) {
        GroupMembers(state, actions)
    }
}

/** [GroupSheet] without the window it opens in, which a picture can be taken of. */
@Composable
fun GroupSheetSurface(state: GroupSheetState, actions: GroupSheetActions, modifier: Modifier = Modifier) {
    val named = remember(state.name) { Marks.ofGroup(state.name) }
    PkSheetSurface(
        title = named.name,
        subtitle = stringResource(Res.string.group_which_server),
        modifier = modifier,
        action = measureButton(actions),
        lead = { MarkTile(named.mark, 44.dp) }
    ) {
        GroupMembers(state, actions)
    }
}

private fun measureButton(actions: GroupSheetActions): (@Composable () -> Unit)? {
    val measure = actions.onMeasure ?: return null
    return { MeasureButton(measure, actions.testing) }
}

/** Asks how far the servers of a sheet are, and turns while they are asked. */
@Composable
internal fun MeasureButton(onClick: () -> Unit, testing: Boolean) {
    val palette = LocalPkPalette.current
    val words = stringResource(Res.string.group_measure)
    PkTooltip(words) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable(
                    enabled = !testing,
                    interactionSource = null,
                    indication = pkHighlight(CircleShape),
                    role = Role.Button,
                    onClickLabel = words,
                    onClick = onClick
                )
                .semantics { contentDescription = words },
            contentAlignment = Alignment.Center
        ) {
            if (testing) CircularProgressIndicator(Modifier.size(18.dp), color = palette.link, strokeWidth = 2.dp)
            else Icon(PkIcons.Speed, contentDescription = null, tint = palette.link, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.GroupMembers(
    state: GroupSheetState,
    actions: GroupSheetActions
) {
    val close = LocalCloseSheet.current
    fun choose(member: String?) {
        actions.onChoose(member)
        close()
    }
    var query by rememberSaveable(state.name) { mutableStateOf("") }
    // The sheet is whole while somebody looks for a server, however few are found.
    var searching by remember { mutableStateOf(false) }
    val searchable = state.members.size >= SEARCH_FROM
    val direct = stringResource(Res.string.group_directly)
    val block = stringResource(Res.string.group_block)
    fun shownName(member: MemberRow) = when (member.target) {
        is GroupTarget.Direct -> direct
        is GroupTarget.Block -> block
        else -> shownServer(member.name)
    }
    val typed = query.trim().takeIf { searchable }.orEmpty()
    val members = if (typed.isEmpty()) state.members
    else state.members.filter { shownName(it).contains(typed, ignoreCase = true) }

    if (searchable) {
        val field = remember { FocusRequester() }
        val focus = LocalFocusManager.current
        PkSearchField(
            query = query,
            onQueryChange = { query = it },
            label = stringResource(Res.string.search_rooms),
            placeholder = stringResource(Res.string.search_placeholder),
            clearLabel = stringResource(Res.string.action_clear),
            focusRequester = field,
            onEscape = {
                query = ""
                focus.clearFocus()
            },
            onFocusedChange = { searching = it }
        )
        Spacer(Modifier.height(10.dp))
    }
    // Lazy: a group may hold every server of a list, and a list hundreds.
    LazyColumn(
        modifier = Modifier.weight(1f, fill = searching || typed.isNotEmpty()).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (state.offersList && typed.isEmpty()) {
            item(key = "list") {
                Choice(
                    name = stringResource(Res.string.group_as_list),
                    selected = state.listDecides,
                    onClick = { choose(null) }
                )
            }
        }
        items(members, key = { "m:" + it.name }) { member ->
            val standsOn = member.standsOn?.let { wayName(it) }
            val auto = stringResource(Res.string.rules_auto).uppercase()
            Choice(
                name = shownName(member),
                // Where the list decides, the border stays on that row: one row is the
                // person's choice, and the word alone says which server it came to.
                selected = member.inUse && !(state.offersList && state.listDecides),
                mark = stringResource(Res.string.group_in_use).takeIf { member.inUse },
                note = when {
                    member.auto -> listOfNotNull(auto, standsOn).joinToString(" · ")
                    standsOn != null -> standsOn
                    else -> member.line
                },
                delayMs = member.delayMs,
                silent = member.silent,
                onClick = { choose(member.name) }
            )
        }
        if (typed.isNotEmpty() && members.isEmpty()) {
            item(key = "nothing") {
                Text(
                    text = stringResource(Res.string.search_nothing, typed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalPkPalette.current.textDim,
                    modifier = Modifier.padding(vertical = 10.dp)
                )
            }
        }
        if (actions.atOnce) {
            item(key = "footer") {
                Text(
                    text = stringResource(Res.string.group_changes_at_once),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalPkPalette.current.textDim,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }
}

/** One way to choose in a sheet, the one in force bordered. */
@Composable
internal fun Choice(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    /** Said in words beside the border, so that which is in use is not told by colour alone. */
    mark: String? = null,
    note: String? = null,
    delayMs: Int? = null,
    silent: Boolean = false
) {
    val palette = LocalPkPalette.current
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) palette.accent.copy(alpha = 0.06f) else Color.Transparent)
            .border(1.5.dp, if (selected) palette.accent else Color.Transparent, shape)
            .selectable(
                selected = selected,
                interactionSource = null,
                indication = pkHighlight(shape),
                role = Role.RadioButton,
                onClick = onClick
            )
            .heightIn(min = 50.dp)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PkNameLine(
            modifier = Modifier.weight(1f),
            nameLines = 2,
            notesAtEnd = true,
            lineGap = 3.dp,
            name = {
                Text(
                    text = pkTied(name),
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = if (selected) palette.accent else MaterialTheme.colorScheme.onSurface
                )
            },
            notes = if (note == null && mark == null) null else {
                {
                    Text(
                        text = pkTied(listOfNotNull(mark?.uppercase(), note).joinToString(" · ")),
                        style = pkMono(11, 0.2),
                        color = palette.textMuted
                    )
                }
            },
            end = if (delayMs == null && !silent) null else {
                { Delay(delayMs, silent) }
            }
        )
    }
}
