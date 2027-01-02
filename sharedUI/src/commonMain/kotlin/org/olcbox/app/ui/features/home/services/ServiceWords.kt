package org.olcbox.app.ui.features.home.services

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.unit.dp
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.rules_blocked
import multiplatform_app.sharedui.generated.resources.rules_directly
import multiplatform_app.sharedui.generated.resources.services_by_straight
import multiplatform_app.sharedui.generated.resources.services_by_via
import multiplatform_app.sharedui.generated.resources.services_auto
import multiplatform_app.sharedui.generated.resources.services_auto_kind
import multiplatform_app.sharedui.generated.resources.services_fastest
import multiplatform_app.sharedui.generated.resources.services_fastest_now
import multiplatform_app.sharedui.generated.resources.services_gone
import multiplatform_app.sharedui.generated.resources.services_rest_gone
import multiplatform_app.sharedui.generated.resources.services_no_network
import multiplatform_app.sharedui.generated.resources.services_past_vpn
import multiplatform_app.sharedui.generated.resources.services_picked
import multiplatform_app.sharedui.generated.resources.services_picked_now
import multiplatform_app.sharedui.generated.resources.services_rest
import multiplatform_app.sharedui.generated.resources.services_sites_cn
import multiplatform_app.sharedui.generated.resources.services_sites_ir
import multiplatform_app.sharedui.generated.resources.services_sites_ru
import multiplatform_app.sharedui.generated.resources.services_stopped
import multiplatform_app.sharedui.generated.resources.services_waiting
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.data.model.Road
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.net.services.Countries
import org.olcbox.app.net.services.Services
import org.olcbox.app.ui.components.kit.boardWords
import org.olcbox.app.ui.components.kit.fill
import org.olcbox.app.ui.components.kit.pkTied
import org.olcbox.app.ui.components.marks.Mark
import org.olcbox.app.ui.components.marks.Marks
import org.olcbox.app.ui.theme.LocalPkPalette
import org.olcbox.app.util.flagOf

/** What the screens call a thing that has a way; with none, everything else. */
@Composable
internal fun routedName(what: Routed?): String = when (what) {
    null -> stringResource(Res.string.services_rest)
    is Routed.Service -> Services.of(what.id)?.name(Locale.current.language) ?: what.id
    is Routed.Region -> stringResource(regionWords(what.code))
    is Routed.Site -> what.site
}

internal fun regionWords(code: String): StringResource = when (code) {
    "ru" -> Res.string.services_sites_ru
    "ir" -> Res.string.services_sites_ir
    else -> Res.string.services_sites_cn
}

internal fun routedMark(what: Routed?): Mark = when (what) {
    null -> Marks.Rest
    is Routed.Service -> Marks.ofService(what.id)
    is Routed.Region -> Marks.ofCountry(what.code.uppercase())
    is Routed.Site -> Marks.ofSite(what.site)
}

@Composable
internal fun countryName(code: String): String = Countries.name(code, Locale.current.language)

/** A road as a word behind a server's, which a line is not broken after the first word of: `via Russia`. */
@Composable
internal fun roadWords(road: Road): String = when (road) {
    Road.Straight -> stringResource(Res.string.services_by_straight)
    is Road.Via -> stringResource(Res.string.services_by_via, Countries.nameThrough(road.code, Locale.current.language))
}.replaceFirst(' ', '\u00A0')

/** Where [way] comes out, in a word or two. */
@Composable
internal fun placeOf(way: ServiceWay, now: WayNow): String = when (way) {
    ServiceWay.Direct -> stringResource(Res.string.rules_directly)
    ServiceWay.Block -> stringResource(Res.string.rules_blocked)
    is ServiceWay.Country -> countryName(way.code)
    ServiceWay.Fastest -> now.country?.let { countryName(it) } ?: stringResource(Res.string.services_fastest)
    ServiceWay.Picked -> now.country?.let { countryName(it) } ?: now.server ?: stringResource(Res.string.services_picked)
}

/** "41 ms", which a line is not broken inside of. */
@Composable
internal fun millis(delayMs: Int): String = boardWords().pingMs.fill(delayMs).replace(' ', '\u00A0')

/** [noteOf] everything else, whose country may have left the lists. */
@Composable
internal fun noteOfRest(row: ServiceRow): String =
    row.gone?.let { stringResource(Res.string.services_rest_gone, countryName(it)) } ?: noteOf(row.way, row.now)

/** How it gets there, or why it does not. */
@Composable
internal fun noteOf(way: ServiceWay, now: WayNow): String {
    val said = when (way) {
        ServiceWay.Direct -> return stringResource(Res.string.services_past_vpn)
        ServiceWay.Block -> return stringResource(Res.string.services_stopped)
        is ServiceWay.Country -> if (way.kind != null) (now.kind ?: way.kind).label() else
            now.kind?.let { stringResource(Res.string.services_auto_kind, it.label()) } ?: stringResource(Res.string.services_auto)
        ServiceWay.Fastest -> stringResource(Res.string.services_fastest_now)
        ServiceWay.Picked -> stringResource(Res.string.services_picked_now)
    }
    return when (now.state) {
        WayState.SILENT -> stringResource(Res.string.services_waiting)
        WayState.NO_NETWORK -> stringResource(Res.string.services_no_network)
        WayState.GONE -> stringResource(Res.string.services_gone)
        WayState.GOES -> listOfNotNull(said, now.road?.let { roadWords(it) }, now.delayMs?.let { millis(it) }).joinToString(" · ")
    }
}

/** The flag and the name of the place [way] comes out in, or the word for none. */
@Composable
internal fun WayPlace(way: ServiceWay, now: WayNow) {
    val palette = LocalPkPalette.current
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        val flag = now.country?.takeIf { way != ServiceWay.Direct && way != ServiceWay.Block }?.let(::flagOf).orEmpty()
        if (flag.isNotEmpty()) Text(text = flag, style = MaterialTheme.typography.bodyLarge)
        Text(
            text = pkTied(placeOf(way, now)),
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            color = placeColor(way, MaterialTheme.colorScheme.onSurface, palette.accent2, palette.danger)
        )
    }
}

private fun placeColor(way: ServiceWay, through: Color, direct: Color, stopped: Color) = when (way) {
    ServiceWay.Direct -> direct
    ServiceWay.Block -> stopped
    else -> through
}
