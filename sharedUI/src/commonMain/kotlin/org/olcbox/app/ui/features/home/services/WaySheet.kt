package org.olcbox.app.ui.features.home.services

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_clear
import multiplatform_app.sharedui.generated.resources.group_block
import multiplatform_app.sharedui.generated.resources.group_directly
import multiplatform_app.sharedui.generated.resources.group_no_answer
import multiplatform_app.sharedui.generated.resources.search_nothing
import multiplatform_app.sharedui.generated.resources.services_fastest
import multiplatform_app.sharedui.generated.resources.services_fastest_is
import multiplatform_app.sharedui.generated.resources.services_fastest_may
import multiplatform_app.sharedui.generated.resources.services_find_country
import multiplatform_app.sharedui.generated.resources.services_kind_auto
import multiplatform_app.sharedui.generated.resources.services_only_site
import multiplatform_app.sharedui.generated.resources.services_picked
import multiplatform_app.sharedui.generated.resources.services_quiet
import multiplatform_app.sharedui.generated.resources.services_remove
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.services.Countries
import org.olcbox.app.ui.components.kit.LocalCloseSheet
import org.olcbox.app.ui.components.kit.PkFilterChip
import org.olcbox.app.ui.components.kit.PkSearchField
import org.olcbox.app.ui.components.kit.pkHighlight
import org.olcbox.app.ui.components.kit.pkPingColor
import org.olcbox.app.ui.features.home.rules.SEARCH_FROM
import org.olcbox.app.ui.theme.LocalPkPalette
import org.olcbox.app.util.flagOf

/** What the sheet of one service shows: the ways it can go. */
@Immutable
data class WaySheetState(
    /** Null is everything no service takes. */
    val what: Routed?,
    /** How it goes now; null for one that has no way of its own yet. */
    val way: ServiceWay?,
    val view: ServicesView,
    /** The one site the sheet was opened from, where it is a part of the service. */
    val site: String? = null
)

data class WaySheetActions(
    /** A press on a way; the sheet then goes. */
    val onWay: (ServiceWay) -> Unit,
    /** Another kind of line to the country that is chosen already; the sheet stays. */
    val onKind: (ServiceWay) -> Unit,
    val onRemove: () -> Unit,
    /** From the service to the one site of it ([WaySheetState.site]). */
    val onOnlySite: () -> Unit = {}
)

/** The least width of a country: two to a row on most phones, and one on a narrow one or where the text is set large. */
private val CELL = 140.dp

/** From this many letters a name that is one word is set a little smaller: it cannot be broken. */
private const val LONG_WORD = 12

@Composable
internal fun ColumnScope.Ways(state: WaySheetState, chosen: MutableState<String?>, actions: WaySheetActions) {
    val close = LocalCloseSheet.current
    fun choose(way: ServiceWay) {
        actions.onWay(way)
        close()
    }
    val language = Locale.current.language
    val key = state.what?.key
    val country = state.way as? ServiceWay.Country
    var chosenKind by chosen
    val kind = state.view.kinds.firstOrNull { it.name == chosenKind }
    var query by rememberSaveable(key) { mutableStateOf("") }
    val cells = state.view.countries(kind).associateBy { it.code }
    // In the order of the moment the sheet opened, or the kind was changed: an answer that comes in
    // later changes its figure, and moves no country from under a finger. The one in use is the first.
    val order = remember(key, kind) {
        cells.values.sortedWith(
            compareBy<CountryCell> { it.code != country?.code }.thenBy { !it.offered }
                .thenBy { it.delayMs ?: Int.MAX_VALUE }.thenBy { Countries.name(it.code, language) }
        ).map { it.code }
    }
    val searchable = order.size >= SEARCH_FROM
    val typed = query.trim().takeIf { searchable }.orEmpty()
    val shown = order.filter { it in cells && (typed.isEmpty() || Countries.name(it, language).contains(typed, ignoreCase = true)) }

    fun pick(next: TransportKind?) {
        chosenKind = next?.name
        // It counts for the country that is chosen already, where that one has it.
        if (country == null || country.kind == next) return
        if (next == null || state.view.countries(next).any { it.code == country.code && it.offered }) {
            actions.onKind(ServiceWay.Country(country.code, next))
        }
    }

    val scale = LocalDensity.current.fontScale.coerceIn(1f, 2f)
    val whole: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(CELL * scale),
        modifier = Modifier.weight(1f, fill = false).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (country != null && state.view.now(country).state == WayState.SILENT) {
            item(key = "quiet", span = whole) {
                Quiet(stringResource(Res.string.services_quiet, countryName(country.code), routedName(state.what)))
            }
        }
        if (state.view.kinds.size > 1) {
            item(key = "kinds", span = whole) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.padding(bottom = 4.dp)
                ) {
                    PkFilterChip(stringResource(Res.string.services_kind_auto), selected = kind == null, onClick = { pick(null) })
                    for (of in state.view.kinds) PkFilterChip(of.label(), selected = kind == of, onClick = { pick(of) })
                }
            }
        }
        if (searchable) {
            item(key = "search", span = whole) {
                val field = remember { FocusRequester() }
                val focus = LocalFocusManager.current
                PkSearchField(
                    query = query,
                    onQueryChange = { query = it },
                    label = stringResource(Res.string.services_find_country),
                    placeholder = stringResource(Res.string.services_find_country),
                    clearLabel = stringResource(Res.string.action_clear),
                    focusRequester = field,
                    onEscape = {
                        query = ""
                        focus.clearFocus()
                    }
                )
            }
        }
        if (typed.isEmpty()) {
            if (state.what == null) {
                item(key = "picked", span = whole) {
                    val now = state.view.now(ServiceWay.Picked)
                    WayCell(
                        flag = now.country?.let(::flagOf).orEmpty(),
                        name = stringResource(Res.string.services_picked),
                        note = now.server ?: now.country?.let { countryName(it) },
                        selected = state.way == ServiceWay.Picked,
                        onClick = { choose(ServiceWay.Picked) }
                    )
                }
            }
            item(key = "fastest", span = whole) {
                val now = state.view.now(ServiceWay.Fastest)
                WayCell(
                    flag = now.country?.let(::flagOf).orEmpty(),
                    name = stringResource(Res.string.services_fastest),
                    note = now.country?.let { stringResource(Res.string.services_fastest_is, countryName(it)) }
                        ?: stringResource(Res.string.services_fastest_may),
                    selected = state.way == ServiceWay.Fastest,
                    onClick = { choose(ServiceWay.Fastest) }
                )
            }
        }
        items(shown, key = { it }) { code ->
            val cell = cells.getValue(code)
            WayCell(
                flag = flagOf(code),
                name = countryName(code),
                // The kind that was asked for stands in its chip already; a country without it says what it has.
                note = cell.kind?.label().takeIf { kind == null || !cell.offered },
                delayMs = cell.delayMs,
                silent = cell.silent,
                selected = country?.code == code,
                faint = !cell.offered,
                onClick = { choose(ServiceWay.Country(code, kind.takeIf { cell.offered })) }
            )
        }
        if (typed.isNotEmpty()) {
            if (shown.isEmpty()) item(key = "nothing", span = whole) {
                Text(
                    text = stringResource(Res.string.search_nothing, typed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalPkPalette.current.textDim,
                    modifier = Modifier.padding(vertical = 10.dp)
                )
            }
            return@LazyVerticalGrid
        }
        item(key = "direct") {
            WordCell(
                stringResource(Res.string.group_directly), LocalPkPalette.current.accent2,
                selected = state.way == ServiceWay.Direct, onClick = { choose(ServiceWay.Direct) }
            )
        }
        if (state.what != null) {
            item(key = "block") {
                WordCell(
                    stringResource(Res.string.group_block), LocalPkPalette.current.danger,
                    selected = state.way == ServiceWay.Block, onClick = { choose(ServiceWay.Block) }
                )
            }
        }
        if (state.site != null) {
            item(key = "site", span = whole) {
                Press(stringResource(Res.string.services_only_site, state.site), LocalPkPalette.current.link, actions.onOnlySite)
            }
        }
        if (state.what != null && state.way != null) {
            item(key = "remove", span = whole) {
                Press(stringResource(Res.string.services_remove), LocalPkPalette.current.danger) {
                    actions.onRemove()
                    close()
                }
            }
        }
    }
}

/** What is wrong with the country that is chosen, over everything else there is to choose. */
@Composable
private fun Quiet(text: String) {
    val danger = LocalPkPalette.current.danger
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(danger.copy(alpha = 0.12f))
            .border(1.dp, danger.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp)
    )
}

@Composable
private fun cellModifier(selected: Boolean, onClick: () -> Unit, faint: Boolean = false): Modifier {
    val palette = LocalPkPalette.current
    val shape = RoundedCornerShape(14.dp)
    return Modifier
        .fillMaxWidth()
        .alpha(if (faint) 0.55f else 1f)
        .clip(shape)
        .background(if (selected) palette.accent.copy(alpha = 0.06f) else MaterialTheme.colorScheme.surfaceVariant)
        .border(1.5.dp, if (selected) palette.accent else Color.Transparent, shape)
        .selectable(
            selected = selected,
            interactionSource = null,
            indication = pkHighlight(shape),
            role = Role.RadioButton,
            onClick = onClick
        )
        .heightIn(min = 54.dp)
        .padding(horizontal = 11.dp, vertical = 8.dp)
}

@Composable
private fun WayCell(
    flag: String,
    name: String,
    note: String?,
    selected: Boolean,
    onClick: () -> Unit,
    delayMs: Int? = null,
    silent: Boolean = false,
    /** Not what was asked for, and there to be chosen all the same. */
    faint: Boolean = false
) {
    val palette = LocalPkPalette.current
    Row(
        modifier = cellModifier(selected, onClick, faint),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (flag.isNotEmpty()) Text(text = flag, fontSize = 22.sp, lineHeight = 26.sp)
        Column(Modifier.weight(1f)) {
            val long = name.split(' ').maxOf { it.length } > LONG_WORD
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = if (long) 13.sp else 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = if (long) (-0.3).sp else 0.sp
                ),
                color = if (selected) palette.accent else MaterialTheme.colorScheme.onSurface
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val small = MaterialTheme.typography.bodySmall
                if (silent) Text(stringResource(Res.string.group_no_answer), style = small, color = palette.danger)
                else if (delayMs != null) Text(millis(delayMs), style = small, color = pkPingColor(delayMs))
                if (note != null && !silent) Text(note, style = small, color = palette.textDim)
            }
        }
    }
}

/** A way that is no country: said in one word, in the colour it has everywhere. */
@Composable
private fun WordCell(text: String, color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(cellModifier(selected, onClick), contentAlignment = Alignment.Center) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
            color = color,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
internal fun Press(text: String, color: Color, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(interactionSource = null, indication = pkHighlight(shape), role = Role.Button, onClick = onClick)
            .heightIn(min = 46.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = color,
            textAlign = TextAlign.Center
        )
    }
}
