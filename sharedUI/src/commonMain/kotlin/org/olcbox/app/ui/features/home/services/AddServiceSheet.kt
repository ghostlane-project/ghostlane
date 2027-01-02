package org.olcbox.app.ui.features.home.services

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_clear
import multiplatform_app.sharedui.generated.resources.own_bad
import multiplatform_app.sharedui.generated.resources.own_local
import multiplatform_app.sharedui.generated.resources.rules_more
import multiplatform_app.sharedui.generated.resources.services_add_example
import multiplatform_app.sharedui.generated.resources.services_add_hint
import multiplatform_app.sharedui.generated.resources.services_add_title
import multiplatform_app.sharedui.generated.resources.services_add_what
import multiplatform_app.sharedui.generated.resources.services_already
import multiplatform_app.sharedui.generated.resources.services_maybe
import multiplatform_app.sharedui.generated.resources.services_popular
import multiplatform_app.sharedui.generated.resources.services_recent
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.net.services.Service
import org.olcbox.app.net.services.ServicePart
import org.olcbox.app.net.services.Services
import org.olcbox.app.ui.components.kit.PkSearchField
import org.olcbox.app.ui.components.kit.PkSectionEyebrow
import org.olcbox.app.ui.components.kit.pkHighlight
import org.olcbox.app.ui.components.marks.MarkTile
import org.olcbox.app.ui.components.marks.Marks
import org.olcbox.app.ui.features.home.rules.isLocal
import org.olcbox.app.ui.theme.LocalPkPalette

/** What the sheet "Add" offers. */
@Immutable
data class AddServiceState(
    /** What has a way of its own already, and where that leads: it is not offered again. */
    val rows: List<ServiceRow>,
    /** Sites the running session has just had open, by the names a person would call them by. */
    val recent: List<String> = emptyList()
)

/** How many services of the world stand in the sheet before the rest are asked for: four rows on a phone. */
internal const val POPULAR_SHOWN = 16

private val TILE = 76.dp

/** The endings by which a site is a country's own, whatever it is called. */
private val COUNTRY_ENDINGS = mapOf("ru" to listOf(".ru", ".su", ".рф", ".xn--p1ai"), "ir" to listOf(".ir"), "cn" to listOf(".cn"))

@Composable
internal fun ColumnScope.AddService(state: AddServiceState, onPick: (Routed) -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    var refusal by remember { mutableStateOf<String?>(null) }
    var all by rememberSaveable { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    val bad = stringResource(Res.string.own_bad)
    val local = stringResource(Res.string.own_local)
    val taken = state.rows.mapNotNull { it.what }.toSet()
    fun isFree(service: Service) = Routed.Service(service.id) !in taken

    fun add() {
        val text = typed.trim()
        if (text.isEmpty()) return
        val rule = RoutingRule.parse(text)
        when {
            rule == null -> calledService(text)?.let { onPick(Routed.Service(it.id)) } ?: run { refusal = bad }
            isLocal(rule.text) -> refusal = local
            // The name of a service is the service; any other site is itself, as it was typed.
            else -> onPick(Services.ofSite(rule.text)?.let { Routed.Service(it.id) } ?: Routed.Site(rule.text))
        }
    }

    val large = LocalDensity.current.fontScale > LARGE_TEXT
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        val field = remember { FocusRequester() }
        val focus = LocalFocusManager.current
        PkSearchField(
            query = typed,
            onQueryChange = {
                typed = it
                refusal = null
            },
            label = stringResource(Res.string.services_add_what),
            // The whole phrase where there is room for it, and the site alone where the text is set large.
            placeholder = stringResource(Res.string.services_add_example).let { site ->
                if (large) site else stringResource(Res.string.services_add_hint, site)
            },
            clearLabel = stringResource(Res.string.action_clear),
            focusRequester = field,
            onEscape = {
                typed = ""
                focus.clearFocus()
            },
            modifier = if (large) Modifier else Modifier.weight(1f),
            keyboard = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Done
            ),
            onDone = ::add,
            onFocusedChange = { searching = it }
        )
        AddButton(::add)
    }
    Spacer(Modifier.height(8.dp))

    val text = typed.trim()
    val found = if (text.isEmpty()) emptyList() else Services.all.filter { it.isCalled(text) && isFree(it) }
    val near = remember(text) { nearSite(text) }
    val covering = text.takeIf { refusal == null }?.let { site -> covering(site, state.rows) }
    val scale = LocalDensity.current.fontScale.coerceIn(1f, 2f)
    val whole: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    val parts = partsFor(Locale.current.language)
    LazyVerticalGrid(
        columns = GridCells.Adaptive(TILE * scale),
        // Whole while somebody looks for a service: a sheet that shrank with what is found sank behind the keyboard.
        modifier = Modifier.weight(1f, fill = searching || text.isNotEmpty()).fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        refusal?.let { why ->
            item(key = "refusal", span = whole) { Said(why, LocalPkPalette.current.danger) }
        }
        near?.let { site ->
            item(key = "near", span = whole) {
                Press(stringResource(Res.string.services_maybe, site), LocalPkPalette.current.link) { onPick(routedOf(site) ?: Routed.Site(site)) }
            }
        }
        covering?.let { row ->
            item(key = "covering", span = whole) {
                Said(
                    stringResource(Res.string.services_already, routedName(row.what), placeOf(row.way, row.now)),
                    LocalPkPalette.current.textDim
                )
            }
        }
        if (text.isNotEmpty()) {
            tiles(found.map { Routed.Service(it.id) }, onPick)
            return@LazyVerticalGrid
        }
        if (state.recent.isNotEmpty()) {
            item(key = "recent", span = whole) {
                Column(Modifier.padding(top = 4.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PkSectionEyebrow(stringResource(Res.string.services_recent))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        for (site in state.recent) SiteChip(site) { onPick(Routed.Site(site)) }
                    }
                }
            }
        }
        for (part in parts) {
            val region = regionOf(part)?.takeIf { it !in taken }
            val services = Services.all.filter { it.part == part && isFree(it) }
            if (region == null && services.isEmpty()) continue
            item(key = "part:$part", span = whole) {
                PkSectionEyebrow(
                    regionOf(part)?.let { countryName(it.code.uppercase()) } ?: stringResource(Res.string.services_popular),
                    Modifier.padding(top = 10.dp, bottom = 4.dp)
                )
            }
            val fold = part == ServicePart.World && !all && services.size > POPULAR_SHOWN
            tiles(listOfNotNull(region) + (if (fold) services.take(POPULAR_SHOWN) else services).map { Routed.Service(it.id) }, onPick)
            if (fold) item(key = "more", span = whole) {
                Press(stringResource(Res.string.rules_more, services.size - POPULAR_SHOWN), LocalPkPalette.current.link) { all = true }
            }
        }
    }
}

/** The world's first, then the country's whose language the app speaks. */
private fun partsFor(language: String): List<ServicePart> {
    val own = when (language) {
        "ru" -> ServicePart.Russia
        "fa" -> ServicePart.Iran
        "zh" -> ServicePart.China
        else -> null
    }
    return listOfNotNull(ServicePart.World, own) + ServicePart.entries.filter { it != ServicePart.World && it != own }
}

private fun regionOf(part: ServicePart): Routed.Region? = when (part) {
    ServicePart.World -> null
    ServicePart.Russia -> RoutingMode.BypassRussia
    ServicePart.Iran -> RoutingMode.BypassIran
    ServicePart.China -> RoutingMode.BypassChina
}?.region?.let(Routed::Region)

/** What takes the typed [site] already: a country's own sites, as far as their ending says it. */
private fun covering(site: String, rows: List<ServiceRow>): ServiceRow? {
    val name = (RoutingRule.parse(site) as? RoutingRule.Domain)?.name ?: return null
    return rows.firstOrNull { row ->
        (row.what as? Routed.Region)?.let { region -> COUNTRY_ENDINGS[region.code].orEmpty().any(name::endsWith) } == true
    }
}

private fun LazyGridScope.tiles(what: List<Routed>, onPick: (Routed) -> Unit) = items(what, key = { it.key }) { Tile(it, onPick) }

@Composable
private fun Tile(what: Routed, onPick: (Routed) -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .clip(shape)
            .clickable(interactionSource = null, indication = pkHighlight(shape), role = Role.Button) { onPick(what) }
            .heightIn(min = 88.dp)
            .padding(horizontal = 2.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        MarkTile(routedMark(what), 50.dp)
        Text(
            text = routedName(what),
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SiteChip(site: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(interactionSource = null, indication = pkHighlight(CircleShape), role = Role.Button, onClick = onClick)
            .heightIn(min = 40.dp)
            .padding(start = 8.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MarkTile(Marks.ofSite(site), 24.dp)
        Text(site, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun Said(text: String, color: Color) = Text(
    text = text,
    style = MaterialTheme.typography.bodySmall,
    color = color,
    modifier = Modifier.padding(horizontal = 2.dp, vertical = 6.dp)
)

@Composable
private fun AddButton(onClick: () -> Unit) {
    val palette = LocalPkPalette.current
    val shape = RoundedCornerShape(12.dp)
    val words = stringResource(Res.string.services_add_title)
    Row(
        modifier = Modifier
            .size(44.dp)
            .clip(shape)
            .background(palette.accent.copy(alpha = 0.16f))
            .clickable(
                interactionSource = null,
                indication = pkHighlight(shape),
                role = Role.Button,
                onClickLabel = words,
                onClick = onClick
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Rounded.Add, contentDescription = words, tint = palette.accent, modifier = Modifier.size(22.dp))
    }
}
