package org.olcbox.app.ui.features.home.rules

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.backhandler.BackHandler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import org.olcbox.app.data.model.OwnSite
import org.olcbox.app.net.ListAddress
import org.olcbox.app.net.services.ServicesPlan
import org.olcbox.app.ui.features.home.HomeScreenViewModel
import org.olcbox.app.ui.features.home.services.ServicesSitesScreen

/** What both pages of a list's rules stand on. */
private class PageOfList(
    val list: RulesList,
    val view: RulesView,
    val own: List<OwnSite>,
    val running: Boolean,
    val pending: RulesPending
)

/** Follows the running session while the screen that calls it is seen, and never else. */
@Composable
internal fun FollowSession(viewModel: HomeScreenViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch { viewModel.rules.watch() }
            launch { viewModel.rules.watchConnections() }
        }
    }
}

@Composable
private fun pageOfList(viewModel: HomeScreenViewModel, address: String, onGone: () -> Unit): PageOfList? {
    FollowSession(viewModel)
    val lists by viewModel.rules.lists.collectAsState()
    val live by viewModel.rules.live.collectAsState()
    val settings by viewModel.subscriptionSettings.collectAsState()
    val state by viewModel.state.collectAsState()
    val pending by viewModel.rulesPending.collectAsState()
    val list = lists?.get(address)
    // The list was removed or lost its groups meanwhile. Not before the lists have been read.
    val gone = lists != null && list == null
    LaunchedEffect(gone) {
        if (gone) onGone()
    }
    if (list == null) return null
    val running = state.isVpnConnected
    val view = RulesView(list, settings.groupChoicesOf(address), live.takeIf { running })
    return PageOfList(list, view, settings.ownSitesOf(address), running, pending)
}

/** The sheet of [host], over either page. */
@Composable
private fun SheetOfSite(
    viewModel: HomeScreenViewModel,
    address: String,
    page: PageOfList,
    host: String,
    /** As typed by the person, and not a host a connection went to. */
    typed: Boolean,
    row: SiteRow?,
    onDismiss: () -> Unit
) {
    val (site, existing) = sheetSite(host, typed, page.own)
    val (groups, servers) = page.view.targets(existing?.to)
    // A row an entry of the person's covers says their way, not the list's.
    val asList = row?.takeIf { ownFor(host, page.own) == null }?.let { it.group ?: wayName(it.end) }
    val state by viewModel.state.collectAsState()
    val inUse = state.byListsRules && state.selectedLocation?.subscriptionUrl?.let { ListAddress.of(it.trim()).address } == address
    SiteSheet(
        state = SiteSheetState(site, existing?.to, asList, groups, servers),
        actions = SiteSheetActions(
            onChoose = { viewModel.setOwnSite(address, site, it) },
            running = page.running && inUse
        ),
        onDismiss = onDismiss
    )
}

/** "What goes where" of the list at [address], or of the person's services. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SitesScreen(viewModel: HomeScreenViewModel, address: String, onBack: () -> Unit, onOwnSites: () -> Unit) {
    if (address == ServicesPlan.ADDRESS) return ServicesSitesScreen(viewModel, onBack)
    // Escape on a computer, the swipe from the edge on an iPhone: as the arrow.
    BackHandler(onBack = onBack)
    val page = pageOfList(viewModel, address, onBack) ?: return
    val rows by viewModel.rules.sites.collectAsState()
    val shown = rows.takeIf { page.running }.orEmpty()
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    SitesPage(
        rows = shown,
        running = page.running,
        why = { why(it, page.list.groups, page.own, sameList = !page.pending.list) },
        pending = page.pending.shown,
        onBack = onBack,
        onOwnSites = onOwnSites,
        onSite = { open = it },
        onApply = viewModel::applyRules,
        ownSites = page.own.size
    )
    open?.let { host ->
        SheetOfSite(viewModel, address, page, host, false, shown.firstOrNull { it.site == host }) { open = null }
    }
}

/** "Your sites" of the list at [address]. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun OwnSitesScreen(viewModel: HomeScreenViewModel, address: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val page = pageOfList(viewModel, address, onBack) ?: return
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    OwnSitesPage(
        sites = page.own.map { OwnSiteRow(it.site, it.to, gone = !page.view.has(it.to)) },
        pending = page.pending.shown,
        onBack = onBack,
        onAdd = { typed ->
            val (site, refusal) = typedSite(typed, page.own)
            if (site != null) open = site
            refusal
        },
        onSite = { open = it },
        onRemove = { viewModel.setOwnSite(address, it, null) },
        onApply = viewModel::applyRules
    )
    open?.let { host -> SheetOfSite(viewModel, address, page, host, true, null) { open = null } }
}
