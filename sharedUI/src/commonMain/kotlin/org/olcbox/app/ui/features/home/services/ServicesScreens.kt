package org.olcbox.app.ui.features.home.services

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.text.intl.Locale
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.flows_services_about
import multiplatform_app.sharedui.generated.resources.rules_blocked
import multiplatform_app.sharedui.generated.resources.rules_directly
import multiplatform_app.sharedui.generated.resources.services_by_straight
import multiplatform_app.sharedui.generated.resources.services_by_via
import multiplatform_app.sharedui.generated.resources.services_changed
import multiplatform_app.sharedui.generated.resources.services_fastest
import multiplatform_app.sharedui.generated.resources.services_picked
import multiplatform_app.sharedui.generated.resources.services_removed
import multiplatform_app.sharedui.generated.resources.services_rest
import multiplatform_app.sharedui.generated.resources.why_local
import multiplatform_app.sharedui.generated.resources.why_mode
import multiplatform_app.sharedui.generated.resources.why_rules
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import org.olcbox.app.data.model.Road
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.data.model.ServicesChoice
import org.olcbox.app.net.core.GroupState
import org.olcbox.app.net.core.GroupsSession
import org.olcbox.app.net.services.Countries
import org.olcbox.app.net.services.LineFilter
import org.olcbox.app.net.services.ServiceLines
import org.olcbox.app.net.services.Services
import org.olcbox.app.ui.features.home.HomeScreenViewModel
import org.olcbox.app.ui.features.home.rules.FollowSession
import org.olcbox.app.ui.features.home.rules.SiteLine
import org.olcbox.app.ui.features.home.rules.SiteRow
import org.olcbox.app.ui.features.home.rules.SitesPage
import org.olcbox.app.ui.features.home.rules.Why
import org.olcbox.app.ui.features.home.rules.WayEnd
import org.olcbox.app.ui.features.home.rules.isLocal
import org.olcbox.app.ui.features.home.rules.registrable
import org.olcbox.app.ui.theme.LocalPkPalette

/** How many sites the sheet "Add" offers of those that were open last. */
private const val RECENT = 6

/** The sites among [rows] that go by nothing of their own, by the names a person would call them by. */
internal fun recentSites(rows: List<SiteRow>, choice: ServicesChoice): List<String> = rows.asSequence()
    .mapNotNull { (routedOf(it.site) as? Routed.Site)?.site }
    .distinct()
    .filter { it.any(Char::isLetter) && choice.wayOf(Routed.Site(it)) == null }
    .take(RECENT).toList()

/** What the sheets do over [viewModel]; [say] tells what was done, and takes it back at a press. */
@Composable
internal fun servicesSheetsHost(
    viewModel: HomeScreenViewModel,
    choice: ServicesChoice,
    view: ServicesView,
    sites: List<SiteRow>,
    onSheet: (ServicesSheet?) -> Unit,
    say: (what: Routed?, way: ServiceWay?, before: ServicesChoice) -> Unit,
    onMeasure: ((LineFilter) -> Unit)?,
    measuring: Boolean
): ServicesSheetsHost {
    fun send(what: Routed?, way: ServiceWay?) = viewModel.changeServices { now ->
        if (what == null) now.withRest(way ?: ServiceWay.Picked) else now.with(what, way)
    }
    return ServicesSheetsHost(
        view = view,
        wayOf = { what -> if (what == null) choice.routes.restWay else choice.wayOf(what) },
        recent = remember(sites, choice) { recentSites(sites, choice) },
        onSheet = onSheet,
        onWay = { what, way ->
            send(what, way)
            say(what, way, choice)
        },
        onKind = ::send,
        onMeasure = onMeasure,
        measuring = measuring
    )
}

/** One line of what was just done. */
internal suspend fun servicesSaid(what: Routed?, way: ServiceWay?): String {
    val language = Locale.current.language
    val name = when (what) {
        null -> getString(Res.string.services_rest)
        is Routed.Service -> Services.of(what.id)?.name(language) ?: what.id
        is Routed.Region -> getString(regionWords(what.code))
        is Routed.Site -> what.site
    }
    val place = when (way) {
        null -> return getString(Res.string.services_removed, name)
        is ServiceWay.Country -> listOfNotNull(
            Countries.name(way.code, language),
            when (val road = way.road) {
                null -> null
                Road.Straight -> getString(Res.string.services_by_straight)
                is Road.Via -> getString(Res.string.services_by_via, Countries.nameThrough(road.code, language))
            },
            way.kind?.label()
        ).joinToString(" · ")
        ServiceWay.Direct -> getString(Res.string.rules_directly)
        ServiceWay.Block -> getString(Res.string.rules_blocked)
        ServiceWay.Fastest -> getString(Res.string.services_fastest)
        ServiceWay.Picked -> getString(Res.string.services_picked)
    }
    return getString(Res.string.services_changed, name, place)
}

/** "What goes where" of a session by the person's services. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ServicesSitesScreen(viewModel: HomeScreenViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    FollowSession(viewModel)
    val settings by viewModel.subscriptionSettings.collectAsState()
    val routing by viewModel.routingSettings.collectAsState()
    val lines by viewModel.serviceLines.collectAsState()
    val live by viewModel.rules.live.collectAsState()
    val testing by viewModel.rules.testing.collectAsState()
    val hasNetwork by viewModel.rules.hasNetwork.collectAsState()
    val state by viewModel.state.collectAsState()
    val rows by viewModel.rules.sites.collectAsState()
    val of = lines ?: return
    val running = state.isVpnConnected
    val choice = ServicesChoice(settings.services, routing.mode)
    val groups: List<GroupState>? = live.takeIf { running }
    val view = remember(choice, of, groups, hasNetwork) { ServicesView(choice, of, groups, hasNetwork = hasNetwork) }
    var sheet by rememberSaveable(stateSaver = ServicesSheet.Saver) { mutableStateOf<ServicesSheet?>(null) }
    val shown = rows.takeIf { running }.orEmpty()
    ServicesSitesPage(
        rows = shown, lines = of, choice = choice, running = running, onBack = onBack,
        onSite = { host ->
            val what = routedOf(host)
            // Of a service the whole goes together; the one site of it is a press further.
            sheet = ServicesSheet.Ways(what, site = host.takeIf { what is Routed.Service }?.let(::registrable))
        }
    )
    sheet?.let { up ->
        ServicesSheets(
            up,
            servicesSheetsHost(
                viewModel, choice, view, shown, onSheet = { sheet = it }, say = { _, _, _ -> },
                onMeasure = if (groups == null) null else ({ lines -> viewModel.rules.test(view.groupsToMeasure(lines)) }),
                measuring = testing.isNotEmpty()
            )
        )
    }
}

/** The page by itself, which a picture can be taken of. */
@Composable
fun ServicesSitesPage(
    rows: List<SiteRow>,
    lines: ServiceLines,
    choice: ServicesChoice,
    running: Boolean,
    onBack: () -> Unit,
    onSite: (String) -> Unit
) {
    val rest = routedName(null)
    val mode = choice.mode.region?.let { routedName(Routed.Region(it)) } ?: stringResource(Res.string.why_mode)
    val own = stringResource(Res.string.why_rules)
    val local = stringResource(Res.string.why_local)
    val names = HashMap<String, String>()
    for (said in rows.mapNotNull { it.said }.distinct()) {
        names[said] = when (said) {
            GroupsSession.RULES_OF_THE_MODE -> mode
            GroupsSession.RULES_OF_THE_PERSON -> own
            else -> Routed.of(said)?.let { routedName(it) } ?: rest
        }
    }
    val byName = remember(lines) { (lines.all + listOfNotNull(lines.picked)).associateBy { it.name } }
    SitesPage(
        // Under the name of what took each, which the search of the page looks in too.
        rows = rows.map { row -> row.copy(group = row.said?.let(names::getValue) ?: if (isLocal(row.site)) local else rest) },
        running = running,
        why = { Why.Listed },
        pending = null,
        onBack = onBack,
        onOwnSites = {},
        onSite = onSite,
        onApply = {},
        head = {
            Text(
                text = stringResource(Res.string.flows_services_about),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalPkPalette.current.textDim
            )
        },
        line = { row ->
            val (way, now) = when (val end = row.end) {
                WayEnd.Direct -> ServiceWay.Direct to WayNow()
                WayEnd.Block -> ServiceWay.Block to WayNow()
                is WayEnd.Server -> ServiceWay.Picked to WayNow(byName[end.name]?.country, end.name)
                WayEnd.Several -> ServiceWay.Fastest to WayNow()
            }
            SiteLine(row, why = null, onSite = onSite, place = { WayPlace(way, now) })
        }
    )
}
