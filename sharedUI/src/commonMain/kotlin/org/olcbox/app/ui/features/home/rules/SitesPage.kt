package org.olcbox.app.ui.features.home.rules

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_clear
import multiplatform_app.sharedui.generated.resources.flows_all
import multiplatform_app.sharedui.generated.resources.flows_blocked
import multiplatform_app.sharedui.generated.resources.flows_direct
import multiplatform_app.sharedui.generated.resources.flows_empty_filter
import multiplatform_app.sharedui.generated.resources.flows_empty_off
import multiplatform_app.sharedui.generated.resources.flows_empty_yet
import multiplatform_app.sharedui.generated.resources.flows_new
import multiplatform_app.sharedui.generated.resources.flows_search
import multiplatform_app.sharedui.generated.resources.flows_search_hint
import multiplatform_app.sharedui.generated.resources.flows_stopped
import multiplatform_app.sharedui.generated.resources.flows_title
import multiplatform_app.sharedui.generated.resources.flows_vpn
import multiplatform_app.sharedui.generated.resources.own_title
import multiplatform_app.sharedui.generated.resources.rules_apply
import multiplatform_app.sharedui.generated.resources.rules_list_changed
import multiplatform_app.sharedui.generated.resources.rules_pending
import multiplatform_app.sharedui.generated.resources.search_nothing
import multiplatform_app.sharedui.generated.resources.why_address
import multiplatform_app.sharedui.generated.resources.why_country
import multiplatform_app.sharedui.generated.resources.why_kind
import multiplatform_app.sharedui.generated.resources.why_list
import multiplatform_app.sharedui.generated.resources.why_local
import multiplatform_app.sharedui.generated.resources.why_named
import multiplatform_app.sharedui.generated.resources.why_own
import multiplatform_app.sharedui.generated.resources.why_port
import multiplatform_app.sharedui.generated.resources.why_program
import multiplatform_app.sharedui.generated.resources.why_rest
import multiplatform_app.sharedui.generated.resources.why_set
import multiplatform_app.sharedui.generated.resources.why_word
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.ui.components.kit.PkFilterChip
import org.olcbox.app.ui.components.kit.PkNameLine
import org.olcbox.app.ui.components.kit.PkPageList
import org.olcbox.app.ui.components.kit.PkScreenHeader
import org.olcbox.app.ui.components.kit.PkSearchField
import org.olcbox.app.ui.components.kit.pkHighlight
import org.olcbox.app.ui.components.kit.pkMono
import org.olcbox.app.ui.components.kit.pkPageMargins
import org.olcbox.app.ui.components.kit.pkScreenBackground
import org.olcbox.app.ui.components.kit.pkTied
import org.olcbox.app.ui.components.marks.MarkTile
import org.olcbox.app.ui.components.marks.Marks
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette
import org.olcbox.app.util.formatByteSize

/**
 * A page of this kind: the header, the list of it, and under the list the press that applies what
 * was changed, while there is something to apply.
 */
@Composable
internal fun RulesPage(
    title: String,
    pending: Pending?,
    onBack: () -> Unit,
    onApply: () -> Unit,
    content: @Composable (Modifier) -> Unit
) {
    Box(Modifier.fillMaxSize().then(pkScreenBackground())) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                PkScreenHeader(
                    title = title,
                    onBack = onBack,
                    modifier = Modifier.statusBarsPadding().pkPageMargins(0.dp)
                )
            },
            bottomBar = {
                if (pending != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .navigationBarsPadding()
                            .pkPageMargins(16.dp)
                            .padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = pendingWords(pending),
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalPkPalette.current.textDim
                        )
                        ApplyButton(onApply)
                    }
                }
            }
        ) { padding ->
            content(Modifier.fillMaxSize().padding(padding))
        }
    }
}

/** What is said over "Apply". */
@Composable
internal fun pendingWords(pending: Pending): String = stringResource(
    when (pending) {
        Pending.SITES -> Res.string.rules_pending
        Pending.LIST -> Res.string.rules_list_changed
    }
)

@Composable
internal fun ApplyButton(onApply: () -> Unit) {
    val palette = LocalPkPalette.current
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.accent.copy(alpha = 0.16f))
            .clickable(
                interactionSource = null,
                indication = pkHighlight(shape),
                role = Role.Button,
                onClick = onApply
            )
            .heightIn(min = 48.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(Res.string.rules_apply).uppercase(),
            style = pkMono(13, 0.8),
            color = palette.accent,
            textAlign = TextAlign.Center
        )
    }
}

/** "What goes where". */
@Composable
fun SitesPage(
    /** The newest site first. */
    rows: List<SiteRow>,
    /** A session runs and its connections are asked for. */
    running: Boolean,
    why: (SiteRow) -> Why,
    pending: Pending?,
    onBack: () -> Unit,
    onOwnSites: () -> Unit,
    onSite: (String) -> Unit,
    onApply: () -> Unit,
    /** How many sites of their own the list has. */
    ownSites: Int = 0,
    /** What stands over the sites in place of the link to "Your sites". */
    head: (@Composable () -> Unit)? = null,
    /** A row in words of its own, where a list's rules are not what decides. */
    line: (@Composable (SiteRow) -> Unit)? = null
) {
    var filter by rememberSaveable { mutableStateOf(SiteFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val atTop by remember {
        derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0 }
    }
    // Rows come in on top only while the list is at its top: lower down, one that came in would
    // push the row under the finger away. Those that came since wait behind a button.
    var heldAt by remember { mutableStateOf<Long?>(null) }
    val latest by rememberUpdatedState(rows.firstOrNull()?.seq)
    LaunchedEffect(list) {
        snapshotFlow { atTop }.collect { top -> heldAt = if (top) null else latest }
    }
    val shown = shownSites(rows, filter, query)
    val visible = heldAt?.let { at -> shown.filter { it.seq <= at } } ?: shown
    val waiting = shown.size - visible.size

    RulesPage(stringResource(Res.string.flows_title), pending, onBack, onApply) { modifier ->
        Box(modifier) {
            PkPageList(
                margin = 16.dp,
                modifier = Modifier.fillMaxSize(),
                state = list,
                below = 16.dp,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "\u0000own") {
                    if (head != null) head() else OwnSitesLink(ownSites, onOwnSites)
                }
                if (rows.isNotEmpty()) {
                    item(key = "\u0000filters") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            SiteFilter.entries.forEach { of ->
                                PkFilterChip(
                                    label = stringResource(
                                        when (of) {
                                            SiteFilter.ALL -> Res.string.flows_all
                                            SiteFilter.VPN -> Res.string.flows_vpn
                                            SiteFilter.DIRECT -> Res.string.flows_direct
                                            SiteFilter.BLOCKED -> Res.string.flows_blocked
                                        }
                                    ),
                                    selected = filter == of,
                                    onClick = { filter = of }
                                )
                            }
                        }
                    }
                    item(key = "\u0000search") {
                        val field = remember { FocusRequester() }
                        val focus = LocalFocusManager.current
                        PkSearchField(
                            query = query,
                            onQueryChange = { query = it },
                            label = stringResource(Res.string.flows_search),
                            placeholder = stringResource(Res.string.flows_search_hint),
                            clearLabel = stringResource(Res.string.action_clear),
                            focusRequester = field,
                            onEscape = {
                                query = ""
                                focus.clearFocus()
                            }
                        )
                    }
                }
                if (shown.isEmpty()) {
                    item(key = "\u0000empty") {
                        Empty(
                            when {
                                rows.isEmpty() && !running -> stringResource(Res.string.flows_empty_off)
                                rows.isEmpty() -> stringResource(Res.string.flows_empty_yet)
                                query.isNotBlank() -> stringResource(Res.string.search_nothing, query.trim())
                                else -> stringResource(Res.string.flows_empty_filter)
                            }
                        )
                    }
                }
                items(visible, key = { it.site }) { row ->
                    if (line != null) line(row) else SiteLine(row, whyWords(why(row)), onSite)
                }
            }
            if (waiting > 0) {
                val shape = RoundedCornerShape(999.dp)
                Text(
                    text = pluralStringResource(Res.plurals.flows_new, waiting, waiting),
                    style = pkMono(12, 0.4),
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp)
                        .clip(shape)
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable(
                            interactionSource = null,
                            indication = pkHighlight(shape),
                            role = Role.Button
                        ) {
                            heldAt = null
                            scope.launch { list.scrollToItem(0) }
                        }
                        .heightIn(min = 40.dp)
                        .padding(horizontal = 16.dp, vertical = 11.dp)
                )
            }
        }
    }
}

@Composable
internal fun Empty(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = LocalPkPalette.current.textDim,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 28.dp)
    )
}

@Composable
private fun OwnSitesLink(count: Int, onClick: () -> Unit) {
    val palette = LocalPkPalette.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(
                interactionSource = null,
                indication = pkHighlight(shape),
                role = Role.Button,
                onClick = onClick
            )
            .heightIn(min = 48.dp)
            .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PkNameLine(
            modifier = Modifier.weight(1f),
            name = {
                Text(
                    text = stringResource(Res.string.own_title),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = palette.link
                )
            },
            end = if (count == 0) null else {
                { Text(text = count.toString(), style = pkMono(11, 0.4), color = palette.link) }
            }
        )
        Spacer(Modifier.width(6.dp))
        Icon(PkIcons.ChevronRight, contentDescription = null, tint = palette.link, modifier = Modifier.size(16.dp))
    }
}

/** One site: its mark and name, by what it went, how much came, and why it went so. */
@Composable
internal fun SiteLine(
    row: SiteRow,
    /** Null where [SiteRow.group] says it already. */
    why: String?,
    onSite: (String) -> Unit,
    /** Where it went; the name of the server with none. */
    place: (@Composable () -> Unit)? = null
) {
    val palette = LocalPkPalette.current
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            // A row nobody can send elsewhere is read, not pressed.
            .then(
                if (!canChoose(row.site)) Modifier else Modifier.clickable(
                    interactionSource = null,
                    indication = pkHighlight(shape),
                    role = Role.Button
                ) { onSite(row.site) }
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MarkTile(Marks.ofSite(row.site), 36.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            PkNameLine(
                modifier = Modifier.fillMaxWidth(),
                nameLines = 3,
                name = {
                    Text(
                        text = row.site,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                end = place ?: {
                    Text(
                        text = if (row.end == WayEnd.Block) stringResource(Res.string.flows_stopped)
                        else pkTied(wayName(row.end)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = wayColor(row.end)
                    )
                }
            )
            val by = listOfNotNull(row.group, row.program).joinToString(" · ")
            if (by.isNotEmpty() || row.end != WayEnd.Block) {
                PkNameLine(
                    modifier = Modifier.fillMaxWidth(),
                    nameLines = 2,
                    name = { Text(text = pkTied(by), style = pkMono(11, 0.2), color = palette.textMuted) },
                    end = if (row.end == WayEnd.Block) null else {
                        {
                            // Figure then unit in Persian too: on its own the line would turn them round.
                            Text(
                                text = "\u2066${formatByteSize(row.received)}\u2069",
                                style = pkMono(11, 0.2),
                                color = palette.textMuted
                            )
                        }
                    }
                )
            }
            if (why != null) Text(text = why, style = MaterialTheme.typography.bodySmall, color = palette.textDim)
        }
    }
}

/** [why] in words. */
@Composable
internal fun whyWords(why: Why): String = when (why) {
    Why.Own -> stringResource(Res.string.why_own)
    Why.Local -> stringResource(Res.string.why_local)
    Why.Rest -> stringResource(Res.string.why_rest)
    is Why.Named -> stringResource(Res.string.why_named, why.name)
    is Why.Word -> stringResource(Res.string.why_word, why.word)
    is Why.InSet -> stringResource(Res.string.why_set, why.name)
    is Why.Country -> stringResource(Res.string.why_country, why.code)
    Why.Address -> stringResource(Res.string.why_address)
    Why.Program -> stringResource(Res.string.why_program)
    Why.Port -> stringResource(Res.string.why_port)
    Why.Kind -> stringResource(Res.string.why_kind)
    Why.Listed -> stringResource(Res.string.why_list)
}
