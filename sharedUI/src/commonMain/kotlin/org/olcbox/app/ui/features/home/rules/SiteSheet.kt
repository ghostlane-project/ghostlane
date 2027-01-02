package org.olcbox.app.ui.features.home.rules

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_clear
import multiplatform_app.sharedui.generated.resources.group_block
import multiplatform_app.sharedui.generated.resources.group_directly
import multiplatform_app.sharedui.generated.resources.rules_auto
import multiplatform_app.sharedui.generated.resources.search_placeholder
import multiplatform_app.sharedui.generated.resources.search_rooms
import multiplatform_app.sharedui.generated.resources.site_at_once
import multiplatform_app.sharedui.generated.resources.site_as_list
import multiplatform_app.sharedui.generated.resources.site_as_list_now
import multiplatform_app.sharedui.generated.resources.site_covers
import multiplatform_app.sharedui.generated.resources.site_covers_address
import multiplatform_app.sharedui.generated.resources.site_next_start
import multiplatform_app.sharedui.generated.resources.site_which
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.ui.components.kit.LocalCloseSheet
import org.olcbox.app.ui.components.kit.PkBottomSheet
import org.olcbox.app.ui.components.kit.PkSearchField
import org.olcbox.app.ui.components.kit.PkSheetSurface
import org.olcbox.app.ui.components.marks.MarkTile
import org.olcbox.app.ui.components.marks.Marks
import org.olcbox.app.ui.theme.LocalPkPalette

/** What the sheet of one site does. */
data class SiteSheetActions(
    /** A press on a way; with none, as in the list. The sheet then goes. */
    val onChoose: (GroupTarget?) -> Unit,
    /** A session goes by this list's rules: a choice takes effect at once, else at the next start. */
    val running: Boolean = false
)

@Composable
fun SiteSheet(state: SiteSheetState, actions: SiteSheetActions, onDismiss: () -> Unit) {
    PkBottomSheet(
        title = state.site,
        subtitle = stringResource(Res.string.site_which),
        onDismiss = onDismiss,
        lead = { MarkTile(Marks.ofSite(state.site), 44.dp) }
    ) {
        SiteWays(state, actions)
    }
}

/** [SiteSheet] without the window it opens in, which a picture can be taken of. */
@Composable
fun SiteSheetSurface(state: SiteSheetState, actions: SiteSheetActions, modifier: Modifier = Modifier) {
    PkSheetSurface(
        title = state.site,
        subtitle = stringResource(Res.string.site_which),
        modifier = modifier,
        lead = { MarkTile(Marks.ofSite(state.site), 44.dp) }
    ) {
        SiteWays(state, actions)
    }
}

@Composable
private fun ColumnScope.SiteWays(state: SiteSheetState, actions: SiteSheetActions) {
    val close = LocalCloseSheet.current
    fun choose(way: GroupTarget?) {
        actions.onChoose(way)
        close()
    }
    var query by rememberSaveable(state.site) { mutableStateOf("") }
    // The sheet is whole while somebody looks for a server, however few are found.
    var searching by remember { mutableStateOf(false) }
    val searchable = state.groups.size + state.servers.size >= SEARCH_FROM
    val typed = query.trim().takeIf { searchable }.orEmpty()
    fun found(rows: List<MemberRow>) =
        if (typed.isEmpty()) rows else rows.filter { it.name.contains(typed, ignoreCase = true) }
    val groups = found(state.groups)
    val servers = found(state.servers)
    val auto = stringResource(Res.string.rules_auto).uppercase()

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
    LazyColumn(
        modifier = Modifier.weight(1f, fill = searching || typed.isNotEmpty()).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // First, so that it is read before a press and not under the last way of a long list.
        item(key = "covers") {
            val address = RoutingRule.parse(state.site) is RoutingRule.Cidr
            val covers = stringResource(
                if (address) Res.string.site_covers_address else Res.string.site_covers,
                state.site
            )
            val when_ = stringResource(
                if (actions.running) Res.string.site_at_once else Res.string.site_next_start
            )
            Text(
                text = "$covers $when_",
                style = MaterialTheme.typography.bodySmall,
                color = LocalPkPalette.current.textDim,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }
        if (typed.isEmpty()) {
            item(key = "list") {
                Choice(
                    name = state.asList?.let { stringResource(Res.string.site_as_list_now, it) }
                        ?: stringResource(Res.string.site_as_list),
                    selected = state.choice == null,
                    onClick = { choose(null) }
                )
            }
        }
        items(groups, key = { "g:" + it.name }) { group ->
            val standsOn = group.standsOn?.let { wayName(it) }
            Choice(
                name = group.name,
                selected = group.inUse,
                note = if (group.auto) listOfNotNull(auto, standsOn).joinToString(" · ") else standsOn,
                delayMs = group.delayMs,
                silent = group.silent,
                onClick = { choose(group.target) }
            )
        }
        items(servers, key = { "s:" + it.name }) { server ->
            Choice(
                name = shownServer(server.name),
                selected = server.inUse,
                note = server.line,
                delayMs = server.delayMs,
                silent = server.silent,
                onClick = { choose(server.target) }
            )
        }
        if (typed.isEmpty()) {
            item(key = "direct") {
                Choice(
                    name = stringResource(Res.string.group_directly),
                    selected = state.choice is GroupTarget.Direct,
                    onClick = { choose(GroupTarget.Direct()) }
                )
            }
            item(key = "block") {
                Choice(
                    name = stringResource(Res.string.group_block),
                    selected = state.choice is GroupTarget.Block,
                    onClick = { choose(GroupTarget.Block()) }
                )
            }
        }
    }
}
