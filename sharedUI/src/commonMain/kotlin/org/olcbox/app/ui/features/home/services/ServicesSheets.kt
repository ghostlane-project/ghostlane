package org.olcbox.app.ui.features.home.services

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.action_back
import multiplatform_app.sharedui.generated.resources.services_add_title
import multiplatform_app.sharedui.generated.resources.services_add_what
import multiplatform_app.sharedui.generated.resources.services_address_covers
import multiplatform_app.sharedui.generated.resources.services_site_covers
import multiplatform_app.sharedui.generated.resources.services_which
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.data.model.Road
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.services.LineFilter
import org.olcbox.app.net.services.lines
import org.olcbox.app.ui.components.kit.PkBottomSheet
import org.olcbox.app.ui.components.kit.PkSheetSurface
import org.olcbox.app.ui.components.kit.pkHighlight
import org.olcbox.app.ui.components.marks.MarkTile
import org.olcbox.app.ui.features.home.rules.MeasureButton
import org.olcbox.app.ui.icons.PkIcons

/** Which of the services' sheets is up. */
sealed interface ServicesSheet {
    data object Add : ServicesSheet

    /** The ways of [what], or with none of everything else. */
    data class Ways(
        val what: Routed?,
        /** Opened by a press in [Add], and so with a way back there. */
        val fromAdd: Boolean = false,
        /** The one site it was opened from, where that is a part of [what]. */
        val site: String? = null
    ) : ServicesSheet

    companion object {
        /** Keeps the sheet over a turn of the phone. */
        val Saver: Saver<ServicesSheet?, List<String>> = Saver(
            save = { sheet ->
                when (sheet) {
                    null -> emptyList()
                    Add -> listOf("add")
                    is Ways -> listOf("ways", sheet.what?.key.orEmpty(), sheet.fromAdd.toString(), sheet.site.orEmpty())
                }
            },
            restore = { kept ->
                when (kept.firstOrNull()) {
                    "add" -> Add
                    "ways" -> Ways(kept[1].takeIf(String::isNotEmpty)?.let(Routed::of), kept[2] == "true", kept[3].takeIf(String::isNotEmpty))
                    else -> null
                }
            }
        )
    }
}

/** What the sheets need to know, and what they do. */
class ServicesSheetsHost(
    val view: ServicesView,
    val wayOf: (Routed?) -> ServiceWay?,
    val recent: List<String>,
    val onSheet: (ServicesSheet?) -> Unit,
    /** Sends a thing by a way, or with none by no way of its own. */
    val onWay: (Routed?, ServiceWay?) -> Unit,
    /** As [onWay], with nothing to take back: the sheet is still open. */
    val onKind: (Routed?, ServiceWay) -> Unit,
    /** Asks the servers how far they are, by the lines that are meant; null where nobody can be asked now. */
    val onMeasure: ((LineFilter) -> Unit)? = null,
    val measuring: Boolean = false
)

@Composable
fun ServicesSheets(sheet: ServicesSheet, host: ServicesSheetsHost) {
    val chosen = chosenLines(sheet, host)
    if (sheet is ServicesSheet.Ways) {
        // Each time the ways are looked at, by each kind and road: a figure of an hour ago is no reason to choose by.
        LaunchedEffect(chosen.value) { host.onMeasure?.invoke(host.view.known(chosen.value)) }
    }
    PkBottomSheet(
        title = titleOf(sheet),
        subtitle = subtitleOf(sheet),
        onDismiss = { host.onSheet(null) },
        action = measureOf(sheet, host, chosen.value),
        lead = leadOf(sheet, host)
    ) { ServicesSheetContent(sheet, host, chosen) }
}

/** The lines that are chosen in the chips, by which the head of the sheet measures. */
@Composable
private fun chosenLines(sheet: ServicesSheet, host: ServicesSheetsHost): MutableState<LineFilter> {
    val what = (sheet as? ServicesSheet.Ways)?.what
    return rememberSaveable(what?.key, stateSaver = LinesSaver) { mutableStateOf((host.wayOf(what) as? ServiceWay.Country)?.lines ?: LineFilter()) }
}

private val LinesSaver = Saver<LineFilter, List<String>>(
    save = { listOf(it.kind?.name.orEmpty(), it.road?.key.orEmpty()) },
    restore = { (kind, road) -> LineFilter(TransportKind.entries.firstOrNull { it.name == kind }, Road.of(road)) }
)

/** [ServicesSheets] without the window it opens in, which a picture can be taken of. */
@Composable
fun ServicesSheetSurface(sheet: ServicesSheet, host: ServicesSheetsHost, modifier: Modifier = Modifier) {
    val chosen = chosenLines(sheet, host)
    PkSheetSurface(
        title = titleOf(sheet),
        subtitle = subtitleOf(sheet),
        modifier = modifier,
        action = measureOf(sheet, host, chosen.value),
        lead = leadOf(sheet, host)
    ) { ServicesSheetContent(sheet, host, chosen) }
}

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.ServicesSheetContent(
    sheet: ServicesSheet,
    host: ServicesSheetsHost,
    chosen: MutableState<LineFilter>
) {
    when (sheet) {
        ServicesSheet.Add -> AddService(AddServiceState(host.view.rows, host.recent)) { what ->
            host.onSheet(ServicesSheet.Ways(what, fromAdd = true))
        }
        is ServicesSheet.Ways -> Ways(
            WaySheetState(sheet.what, host.wayOf(sheet.what), host.view, sheet.site),
            chosen,
            WaySheetActions(
                onWay = { host.onWay(sheet.what, it) },
                onKind = { host.onKind(sheet.what, it) },
                onRemove = { host.onWay(sheet.what, null) },
                onOnlySite = { sheet.site?.let { host.onSheet(ServicesSheet.Ways(Routed.Site(it))) } }
            )
        )
    }
}

@Composable
private fun titleOf(sheet: ServicesSheet): String = when (sheet) {
    ServicesSheet.Add -> stringResource(Res.string.services_add_title)
    is ServicesSheet.Ways -> routedName(sheet.what)
}

@Composable
private fun subtitleOf(sheet: ServicesSheet): String = when (sheet) {
    ServicesSheet.Add -> stringResource(Res.string.services_add_what)
    is ServicesSheet.Ways -> when (val what = sheet.what) {
        is Routed.Site -> stringResource(
            if (RoutingRule.parse(what.site) is RoutingRule.Cidr) Res.string.services_address_covers else Res.string.services_site_covers
        )
        else -> stringResource(Res.string.services_which)
    }
}

private fun measureOf(sheet: ServicesSheet, host: ServicesSheetsHost, chosen: LineFilter): (@Composable () -> Unit)? {
    val measure = host.onMeasure.takeIf { sheet is ServicesSheet.Ways } ?: return null
    return { MeasureButton({ measure(host.view.known(chosen)) }, host.measuring) }
}

private fun leadOf(sheet: ServicesSheet, host: ServicesSheetsHost): (@Composable () -> Unit)? {
    if (sheet !is ServicesSheet.Ways) return null
    return {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (sheet.fromAdd) BackButton { host.onSheet(ServicesSheet.Add) }
            // Where the text is set large, both would leave its name no room.
            if (!sheet.fromAdd || LocalDensity.current.fontScale <= LARGE_TEXT) MarkTile(routedMark(sheet.what), 44.dp)
        }
    }
}

/** From this text size on, what stands beside each other on a phone stands under each other. */
internal const val LARGE_TEXT = 1.3f

@Composable
private fun BackButton(onClick: () -> Unit) {
    val words = stringResource(Res.string.action_back)
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = null,
                indication = pkHighlight(CircleShape),
                role = Role.Button,
                onClickLabel = words,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(PkIcons.ArrowBack, contentDescription = words, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(20.dp))
    }
}
