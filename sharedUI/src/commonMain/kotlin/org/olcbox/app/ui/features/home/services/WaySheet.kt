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
import multiplatform_app.sharedui.generated.resources.services_kind
import multiplatform_app.sharedui.generated.resources.services_road
import multiplatform_app.sharedui.generated.resources.services_road_any
import multiplatform_app.sharedui.generated.resources.services_road_any_is
import multiplatform_app.sharedui.generated.resources.services_road_straight
import multiplatform_app.sharedui.generated.resources.services_road_straight_is
import multiplatform_app.sharedui.generated.resources.services_road_via
import multiplatform_app.sharedui.generated.resources.services_road_via_is
import multiplatform_app.sharedui.generated.resources.services_kind_auto
import multiplatform_app.sharedui.generated.resources.services_only_site
import multiplatform_app.sharedui.generated.resources.services_picked
import multiplatform_app.sharedui.generated.resources.services_quiet
import multiplatform_app.sharedui.generated.resources.services_remove
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.data.model.Road
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.net.services.Countries
import org.olcbox.app.net.services.LineFilter
import org.olcbox.app.net.services.lines
import org.olcbox.app.ui.components.kit.LocalCloseSheet
import org.olcbox.app.ui.components.kit.PkFilterChip
import org.olcbox.app.ui.components.kit.PkSearchField
import org.olcbox.app.ui.components.kit.PkSectionEyebrow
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
    /** Another kind of line or another road to the country that is chosen already; the sheet stays. */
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
internal fun ColumnScope.Ways(state: WaySheetState, chosen: MutableState<LineFilter>, actions: WaySheetActions) {
    val close = LocalCloseSheet.current
    fun choose(way: ServiceWay) {
        actions.onWay(way)
        close()
    }
    val language = Locale.current.language
    val key = state.what?.key
    val country = state.way as? ServiceWay.Country
    var filter by chosen
    val lines = state.view.known(filter)
    var query by rememberSaveable(key) { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    val cells = state.view.countries(lines).associateBy { it.code }
    // In the order of the moment the sheet opened, or the lines were changed: an answer that comes in
    // later changes its figure, and moves no country from under a finger. The one in use is the first.
    val order = remember(key, lines) {
        cells.values.sortedWith(
            compareBy<CountryCell> { it.code != country?.code }.thenBy { !it.offered }
                .thenBy { it.delayMs ?: Int.MAX_VALUE }.thenBy { Countries.name(it.code, language) }
        ).map { it.code }
    }
    val searchable = order.size >= SEARCH_FROM
    val typed = query.trim().takeIf { searchable }.orEmpty()
    val shown = order.filter { it in cells && (typed.isEmpty() || Countries.name(it, language).contains(typed, ignoreCase = true)) }

    /** [next] is what stands in the chips with [pressed], which is the chip's own part of it. */
    fun pick(pressed: LineFilter, next: LineFilter) {
        // It counts for the country that is chosen already, where that one has it: together with the other
        // row of chips, or else by itself, and that row goes back to any.
        val taken = if (country == null) null else listOf(next, pressed).firstOrNull { state.view.has(country.code, it) == it }
        filter = taken ?: next
        if (country == null || taken == null || country.lines == taken) return
        actions.onKind(ServiceWay.Country(country.code, taken.kind, taken.road))
    }

    val scale = LocalDensity.current.fontScale.coerceIn(1f, 2f)
    val whole: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(CELL * scale),
        // Whole while somebody looks for a country: a sheet that shrank with what is found went from under their eyes.
        modifier = Modifier.weight(1f, fill = searching || typed.isNotEmpty()).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (country != null && state.view.now(country).state == WayState.SILENT) {
            item(key = "quiet", span = whole) {
                Quiet(stringResource(Res.string.services_quiet, countryName(country.code), routedName(state.what)))
            }
        }
        val roads = state.view.roads
        if (roads.isNotEmpty()) {
            item(key = "roads", span = whole) {
                Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PkSectionEyebrow(stringResource(Res.string.services_road))
                    Chips {
                        PkFilterChip(stringResource(Res.string.services_road_any), selected = lines.road == null, onClick = { pick(LineFilter(), lines.copy(road = null)) })
                        for (road in roads) PkFilterChip(roadName(road), selected = lines.road == road, onClick = { pick(LineFilter(road = road), lines.copy(road = road)) })
                    }
                    Text(
                        text = roadMeans(lines.road),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalPkPalette.current.textDim
                    )
                }
            }
        }
        if (state.view.kinds.size > 1) {
            item(key = "kinds", span = whole) {
                Column(Modifier.padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Alone the chips say what they are; under those of the roads they have to be told apart.
                    if (roads.isNotEmpty()) PkSectionEyebrow(stringResource(Res.string.services_kind))
                    Chips {
                        PkFilterChip(stringResource(Res.string.services_kind_auto), selected = lines.kind == null, onClick = { pick(LineFilter(), lines.copy(kind = null)) })
                        for (of in state.view.kinds) PkFilterChip(of.label(), selected = lines.kind == of, onClick = { pick(LineFilter(kind = of), lines.copy(kind = of)) })
                    }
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
                    },
                    onFocusedChange = { searching = it }
                )
            }
        }
        // Neither of the two keeps to a road: with one chosen they are nothing to choose.
        if (typed.isEmpty() && lines.road == null) {
            if (state.what == null) {
                item(key = "picked", span = whole) {
                    val now = state.view.now(ServiceWay.Picked)
                    WayCell(
                        flag = now.country?.let(::flagOf).orEmpty(),
                        name = stringResource(Res.string.services_picked),
                        notes = listOfNotNull(now.server ?: now.country?.let { countryName(it) }),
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
                    notes = listOf(
                        now.country?.let { stringResource(Res.string.services_fastest_is, countryName(it)) }
                            ?: stringResource(Res.string.services_fastest_may)
                    ),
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
                notes = notesOf(cell, lines),
                delayMs = cell.delayMs,
                silent = cell.silent,
                selected = country?.code == code,
                faint = !cell.offered,
                onClick = { state.view.has(code, lines).let { choose(ServiceWay.Country(code, it.kind, it.road)) } }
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

@Composable
private fun Chips(content: @Composable () -> Unit) = FlowRow(
    horizontalArrangement = Arrangement.spacedBy(7.dp),
    verticalArrangement = Arrangement.spacedBy(7.dp)
) { content() }

/** What is said of a country beside its answer: what stands in a chosen chip already is not, and one without it says what it has. */
@Composable
private fun notesOf(cell: CountryCell, lines: LineFilter): List<String> {
    val road = cell.road?.takeIf { lines.road == null || it != lines.road }?.let { roadWords(it) }
    val kind = cell.kind?.takeIf { lines.kind == null || it != lines.kind }?.label()
    // Where its road is what keeps a country back, that alone is said.
    return if (road != null && lines.road != null) listOf(road) else listOfNotNull(road, kind)
}

/** A road as its chip says it. */
@Composable
private fun roadName(road: Road): String = when (road) {
    Road.Straight -> stringResource(Res.string.services_road_straight)
    is Road.Via -> stringResource(Res.string.services_road_via, Countries.nameThrough(road.code, Locale.current.language))
}

/** What a road is, for who has never heard of one. */
@Composable
private fun roadMeans(road: Road?): String = when (road) {
    null -> stringResource(Res.string.services_road_any_is)
    Road.Straight -> stringResource(Res.string.services_road_straight_is)
    is Road.Via -> stringResource(Res.string.services_road_via_is, countryName(road.code))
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
    notes: List<String>,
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
                if (!silent) for (note in notes) Text(note, style = small, color = palette.textDim)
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
