package org.olcbox.app.ui.features.home

import org.olcbox.app.ui.components.kit.LocalPkComputer
import org.olcbox.app.ui.components.kit.LocalTelevision
import androidx.compose.foundation.layout.fillMaxHeight
import org.olcbox.app.ui.components.kit.PkVerticalScrollbar
import org.olcbox.app.data.model.SubscriptionSort
import multiplatform_app.sharedui.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.add_connection
import multiplatform_app.sharedui.generated.resources.app_settings
import multiplatform_app.sharedui.generated.resources.lock_admin
import multiplatform_app.sharedui.generated.resources.settings_app_log
import multiplatform_app.sharedui.generated.resources.outside_apps_title
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.backhandler.BackHandler
import multiplatform_app.sharedui.generated.resources.action_cancel
import multiplatform_app.sharedui.generated.resources.action_clear
import multiplatform_app.sharedui.generated.resources.search_placeholder
import multiplatform_app.sharedui.generated.resources.search_rooms
import org.olcbox.app.ui.components.kit.PkSearchButton
import org.olcbox.app.ui.components.kit.PkSearchField
import org.olcbox.app.update.currentUpdatePlatform
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.net.OlcrtcSlots
import org.olcbox.app.ui.components.kit.LocalPkActionFocus
import org.olcbox.app.ui.components.kit.PK_COLUMN_WIDTH
import org.olcbox.app.ui.components.kit.PkAction
import org.olcbox.app.ui.components.kit.PkActionBar
import org.olcbox.app.ui.components.kit.PkBoardHead
import org.olcbox.app.ui.components.kit.PkHairline
import org.olcbox.app.ui.components.kit.PkHeaderAction
import org.olcbox.app.ui.components.kit.PkHeaderRow
import org.olcbox.app.ui.components.kit.PkStatusStrip
import org.olcbox.app.ui.components.kit.PkModeNote
import org.olcbox.app.ui.components.kit.PkVersionFooter
import org.olcbox.app.ui.components.kit.ThroughputWindow
import org.olcbox.app.ui.components.kit.pkNoPullByWheel
import org.olcbox.app.ui.components.kit.pkPageMargins
import org.olcbox.app.ui.components.kit.pkScreenBackground
import org.olcbox.app.ui.components.kit.pkTopBarsPadding
import org.olcbox.app.ui.features.home.components.BoardFilterChips
import org.olcbox.app.ui.features.home.components.BoardModel
import org.olcbox.app.ui.features.home.components.RelayNotice
import org.olcbox.app.ui.features.home.components.RoomBoard
import org.olcbox.app.ui.features.home.rules.RulesCardState
import org.olcbox.app.ui.features.home.services.ServicesCardActions
import org.olcbox.app.ui.features.home.services.ServicesCardState
import org.olcbox.app.ui.features.locations.PingsState
import org.olcbox.app.ui.icons.PkIcons

/**
 * The home screen with no view models in it.
 *
 * Split out so the layout can be rendered from a test with fabricated data — a
 * redesign that cannot be looked at until it is on a phone is a redesign built
 * blind.
 *
 * One column, whatever the window: as wide as the window up to [PK_COLUMN_WIDTH],
 * and that wide in the middle of a wider one. What scrolls is as wide as the
 * window all the same, and the column's margins are inside it.
 */

/** The pinned bands: what the header, the status strip and the board head show. */
@Immutable
data class HomeChrome(
    val tag: String,
    val statusLabel: String,
    /** Deferred: these move every second — see PkStatusStrip. */
    val statusMeta: () -> String,
    val statusValue: () -> String,
    val isActive: Boolean,
    val isBusy: Boolean,
    /**
     * The session's traffic by the second, or null where nothing counts it and
     * the strip has no chart. One object for the model's life; its readers are
     * told when it moves.
     */
    val traffic: ThroughputWindow?,
    val notice: String?,
    /** Whether [notice] is a failure the user may wave away, rather than a block. */
    val noticeDismissible: Boolean,
    /** The guide on this very [notice]; null where the guide has nothing on it. */
    val noticeGuideUrl: String? = null,
    /** The provider's support, beside a [notice] of a failed connection; null where there is none. */
    val noticeContactUrl: String? = null,
    val heading: String,
    /** The order of the lists, and its name as the sort button says it. */
    val sort: SubscriptionSort,
    val sortLabel: String,
    val action: PkAction,
    val showAppSettingsButton: Boolean,
    val showSplitTunnelingButton: Boolean,
    val showLock: Boolean,
    /** A second button beside [action]: Disconnect, while the tunnel holds for a server to be picked. */
    val secondaryAction: PkAction? = null,
    /** A calm line under the strip about how this session covers the computer, or null. */
    val modeNote: String? = null,
    /** A calm line that the server list sends some traffic past the tunnel, or null. */
    val routeNote: String? = null
)

/** Everything the scrolling list needs to draw itself. */
@Immutable
data class HomeBoard(
    val model: BoardModel,
    val selectedLocationId: String?,
    val isConnected: Boolean,
    val pingsState: PingsState,
    val pingsStale: Boolean = false,
    val olcrtcSlots: Map<String, OlcrtcSlots>,
    val occupancyHistory: Map<String, List<Float>>,
    /** Storage ids whose room key the coordinator no longer recognises. */
    val revokedKeys: Set<String>,
    val transportFilter: String?,
    val isRefreshingSubscriptions: Boolean,
    val refreshingSubscriptionUrl: String?,
    /** Server lists whose first row is the virtual Lowest selector. */
    val lowestSubscriptionUrls: Set<String>,
    /** Server lists whose rows are folded away. The settings', so that it outlasts the process. */
    val foldedSubscriptionUrls: Set<String>,
    val collapsible: Boolean,
    val showSettings: Boolean,
    val showCustomLocation: Boolean,
    val showGetSubscription: Boolean,
    /** What the search field holds. Not kept across launches. */
    val query: String = "",
    /** Whether this device can read a QR code. */
    val canScanQr: Boolean = false,
    /** The lists that can go by their own rules, by address. */
    val rules: Map<String, RulesCardState> = emptyMap(),
    /** The person's services; null where there is nothing to divide among countries. */
    val services: ServicesCardState? = null
)

/** One place for every callback, so the signature below stays readable. */
@Immutable
data class HomeCallbacks(
    val onBrandTap: () -> Unit,
    val onDiagnosticsClick: () -> Unit,
    val onLockClick: () -> Unit,
    val onSplitTunnelingClick: () -> Unit,
    val onAddClick: () -> Unit,
    val onSettingsClick: () -> Unit,
    val onSortSelected: (SubscriptionSort) -> Unit,
    val onFilterSelected: (String?) -> Unit,
    val onActionClick: () -> Unit,
    val onDismissNotice: () -> Unit,
    val onModeNoteClick: () -> Unit = {},
    val onRouteNoteClick: () -> Unit = {},
    val onPullToRefresh: () -> Unit,
    val onLocationSelected: (String) -> Unit,
    val onLowestSelected: (subscriptionUrl: String, fallbackLocationId: String) -> Unit,
    val onFoldToggle: (subscriptionUrl: String) -> Unit,
    val onPinToggle: (locationId: String) -> Unit,
    val onLocationSettingsClick: (String) -> Unit,
    val onMeasure: (List<String>) -> Unit,
    val onRefreshSubscriptionClick: (String) -> Unit,
    val onDeleteLocationClick: (String) -> Unit,
    val onDeleteSubscriptionClick: (String) -> Unit,
    val onOpenUrl: (String) -> Unit,
    val onAddLocationClick: () -> Unit,
    val onGetSubscriptionClick: () -> Unit,
    val canPing: (LocationConfig) -> Boolean,
    /** The press of [HomeChrome.secondaryAction]. */
    val onSecondaryActionClick: () -> Unit = {},
    /** The search field's text changed; an empty one is no search. */
    val onQueryChange: (String) -> Unit = {},
    /** Clears the search and the chip, for a board they leave empty. */
    val onShowAll: () -> Unit = {},
    /** A press on a full room, which does not choose it. */
    val onFullRoom: () -> Unit = {},
    /** The person's pick of a list's rules, by the list's URL. */
    val onRulesChosen: (String) -> Unit = {},
    /** A press on a group of the chosen list. */
    val onRulesGroup: (String) -> Unit = {},
    /** "What goes where", by the list's URL; null where there is no such page. */
    val onRulesWhere: ((String) -> Unit)? = null,
    /** "Your sites", by the list's URL. */
    val onRulesOwn: ((String) -> Unit)? = null,
    /** Starts the running session again by what was changed. */
    val onRulesApply: () -> Unit = {},
    val services: ServicesCardActions = ServicesCardActions({}, {}, {}, null)
)

/**
 * The search field's own state, which outlives the head that shows it: the head
 * is built in two places (pinned over the list, or scrolling with it) and a
 * rotation can move it from one to the other.
 */
@Stable
internal class HomeSearch {
    /** Whether the field is shown above the chips. */
    var open by mutableStateOf(false)
    /** Whether the field has the keyboard, so that `/` is a letter while one types. */
    var focused by mutableStateOf(false)
    /** Set when the field has just closed: the magnifier takes the focus the field held. */
    var returnFocus by mutableStateOf(false)
    val field = FocusRequester()
    val magnifier = FocusRequester()
    /** How many times a key has asked for the search: each one shows it, wherever the list has been scrolled to. */
    var asked by mutableIntStateOf(0)
    val place = BringIntoViewRequester()
}

private val DESKTOP_SYSTEMS = setOf("windows", "linux", "macos")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun HomeScreenContent(
    chrome: HomeChrome,
    board: HomeBoard,
    callbacks: HomeCallbacks,
    scrollState: ScrollState,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    /** Another page of the app is drawn over this one, so what is typed is not for the board. */
    covered: Boolean = false,
    /** The system the app runs on, by its name in [currentUpdatePlatform]: a test names another. */
    system: String = remember { currentUpdatePlatform().os }
) {
    val search = remember { HomeSearch() }
    val onDesktop = system in DESKTOP_SYSTEMS
    val searchAvailable = !board.model.isEmpty
    val action = remember { FocusRequester() }
    // Ctrl+F (Cmd+F on a Mac) and `/` go to the search.
    val keys = if (onDesktop) {
        Modifier.hearsKeys(covered) { event ->
            if (!searchAvailable || event.type != KeyEventType.KeyDown) return@hearsKeys false
            val find = event.key == Key.F &&
                if (system == "macos") event.isMetaPressed else event.isCtrlPressed
            val slash = event.key == Key.Slash && !search.focused &&
                !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed
            if (!find && !slash) return@hearsKeys false
            search.open = true
            search.asked++
            runCatching { search.field.requestFocus() }
            true
        }
    } else {
        Modifier
    }
    BoxWithConstraints(modifier = modifier.fillMaxSize().then(pkScreenBackground()).then(keys)) {
        // The status strip and the board's head stay over the list where the
        // screen has the height for them and a list besides. Where it does not —
        // a small phone, or any phone with the text set large — they scroll away
        // with the list they head, and what is pinned is the brand and its buttons.
        val headPinned = headStaysPinned(maxHeight, LocalDensity.current.fontScale)
        // Back, as a person leaves a search on a phone: the field closes and its
        // text goes with it.
        BackHandler(enabled = search.open || board.query.isNotEmpty()) {
            search.closeSearch(callbacks)
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                Column(
                    modifier = Modifier
                        .pkTopBarsPadding()
                        // The system's buttons down the side of a phone held
                        // sideways. The list and the bar keep clear of them, and
                        // the head over them stands on the same middle.
                        .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
                ) {
                    HomeHeader(chrome, callbacks)
                    if (headPinned) {
                        HomeStatus(chrome, callbacks)
                        HomeBoardHead(chrome, board, callbacks, search)
                    } else {
                        // What went wrong stays in sight wherever the list has
                        // been scrolled to; a failure nobody sees is one nobody
                        // can act on.
                        HomeNotice(chrome, callbacks, below = false)
                        PkHairline()
                    }
                }
            },
            bottomBar = {
                PkActionBar(
                    action = chrome.action,
                    onClick = callbacks.onActionClick,
                    secondary = chrome.secondaryAction,
                    onSecondaryClick = callbacks.onSecondaryActionClick,
                    focusRequester = action
                )
            }
        ) { innerPadding ->
            CompositionLocalProvider(LocalPkActionFocus provides action) {
                HomeBoardColumn(
                    board = board,
                    callbacks = callbacks,
                    scrollState = scrollState,
                    modifier = Modifier.fillMaxSize().padding(innerPadding),
                    head = if (headPinned) {
                        null
                    } else {
                        {
                            Spacer(Modifier.height(12.dp))
                            HomeStatus(chrome, callbacks, withNotice = false)
                            HomeBoardHead(chrome, board, callbacks, search)
                        }
                    }
                )
            }
        }
    }
}

/**
 * Hands [onKey] the keys pressed over a page of the desktop's window, before anything
 * on the page has them. A page that is [covered] by another hears none.
 *
 * A window hears its keys through what has the focus, and often nothing has it: the
 * window has just been opened, a page over this one has closed with the control that
 * was clicked on it, a search was ended with Enter. The page takes it then.
 *
 * For the desktop alone. On a television and on a phone a page that can hold the focus
 * is a trap for it: the arrows of a remote end there, and a press of Back goes there.
 */
@Composable
private fun Modifier.hearsKeys(covered: Boolean, onKey: (KeyEvent) -> Boolean): Modifier {
    val hold = remember { FocusHold() }
    var focusInside by remember { mutableStateOf(false) }
    // One of the reasons to ask again: a window that is not in front gives nothing the focus.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(covered, focusInside, windowFocused) {
        // As it is now, not as it was composed: what took the place of a control that
        // had the focus may have taken the focus as well.
        if (!covered && !focusInside) hold.take()
    }
    return this
        .onFocusChanged {
            focusInside = it.hasFocus
            hold.held = it.isFocused
        }
        .onPreviewKeyEvent { event -> !covered && onKey(event) }
        .focusRequester(hold.requester)
        // Nothing is drawn for it, so Tab is not to stop here on its way round.
        .focusProperties { canFocus = hold.asking || hold.held }
        .focusTarget()
}

/** The focus of a page itself, which it has only when it asks. */
private class FocusHold {
    val requester = FocusRequester()
    var asking = false
        private set
    var held = false

    fun take() {
        asking = true
        requester.requestFocus()
        asking = false
    }
}

/**
 * Whether a screen this tall, read at this text size, has room for the pinned
 * head and still shows a list under it.
 *
 * The head is the status strip, the heading and the filter chips: about two
 * hundred points at the default text size, growing with the text. What counts is
 * the height measured in the reader's own text — a tall phone at twice the size
 * is a short phone — so the height is divided by the scale before it is compared.
 * On the phone this was reported from, the pinned head and the button left the
 * list one card.
 */
internal fun headStaysPinned(height: Dp, fontScale: Float): Boolean =
    height / fontScale.coerceAtLeast(0.5f) >= PINNED_HEAD_LEAST_HEIGHT

/**
 * A 4.7-inch iPhone at the default text size keeps its head, with two and a half
 * cards under it; anything shorter in its own text does not.
 */
internal val PINNED_HEAD_LEAST_HEIGHT = 620.dp

/** The board's own column, with pull-to-refresh over it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeBoardColumn(
    board: HomeBoard,
    callbacks: HomeCallbacks,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    /** The status strip and the board's head, where they scroll with the list rather than over it. */
    head: (@Composable () -> Unit)? = null
) {
    // Pull down on the list to fetch the server lists again. It was reachable
    // only from a menu item inside the "+" sheet, which is not where anyone
    // looks for it on a list of servers. By a finger only: a wheel has the
    // button beside each list.
    //
    // Not on a television: nobody pulls there, and its system keeps what a
    // remote stands on a third of the way down, which near the top of the list
    // pulled the circle half out and left it there.
    val pull = rememberPullToRefreshState()
    Box(
        modifier = modifier.pullToRefresh(
            isRefreshing = board.isRefreshingSubscriptions,
            state = pull,
            enabled = !LocalTelevision.current,
            onRefresh = callbacks.onPullToRefresh
        )
    ) {
        Column(modifier = Modifier.fillMaxSize().pkNoPullByWheel().verticalScroll(scrollState)) {
            // Outside the board's own margins: the head carries its own, and its
            // rule runs the width of the screen.
            head?.invoke()
            Column(
                modifier = Modifier.pkPageMargins(16.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(14.dp))
                HomeRoomBoard(board, callbacks)
                Spacer(Modifier.height(20.dp))
                PkVersionFooter()
                Spacer(Modifier.height(16.dp))
            }
        }
        // At the edge of the window, not of the column: where one looks for it.
        if (LocalPkComputer.current) {
            PkVerticalScrollbar(scrollState, Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
        PullToRefreshDefaults.Indicator(
            state = pull,
            isRefreshing = board.isRefreshingSubscriptions,
            modifier = Modifier.align(Alignment.TopCenter)
        )
    }
}

/** The brand and its buttons: the band that is pinned on every screen. */
@Composable
private fun HomeHeader(chrome: HomeChrome, callbacks: HomeCallbacks) {
    PkHeaderRow(
        modifier = Modifier.pkPageMargins(0.dp),
        tag = chrome.tag,
        onBrandTap = callbacks.onBrandTap,
        actions = buildList {
            add(
                PkHeaderAction(
                    icon = PkIcons.History,
                    label = stringResource(Res.string.settings_app_log),
                    onClick = callbacks.onDiagnosticsClick
                )
            )
            if (chrome.showLock) {
                add(
                    PkHeaderAction(
                        icon = Icons.Outlined.Lock,
                        label = stringResource(Res.string.lock_admin),
                        onClick = callbacks.onLockClick
                    )
                )
            }
            if (chrome.showSplitTunnelingButton) {
                add(
                    PkHeaderAction(
                        icon = PkIcons.Shield,
                        label = stringResource(Res.string.outside_apps_title),
                        onClick = callbacks.onSplitTunnelingClick
                    )
                )
            }
            add(
                PkHeaderAction(
                    icon = Icons.Outlined.Add,
                    label = stringResource(Res.string.add_connection),
                    onClick = callbacks.onAddClick,
                    strong = true
                )
            )
            if (chrome.showAppSettingsButton) {
                add(
                    PkHeaderAction(
                        icon = Icons.Outlined.Settings,
                        label = stringResource(Res.string.app_settings),
                        onClick = callbacks.onSettingsClick
                    )
                )
            }
        }
    )
}

/** The status strip, and under it whatever has gone wrong. */
@Composable
private fun HomeStatus(chrome: HomeChrome, callbacks: HomeCallbacks, withNotice: Boolean = true) {
    Column(modifier = Modifier.pkPageMargins(16.dp)) {
        PkStatusStrip(
            label = chrome.statusLabel,
            isActive = chrome.isActive,
            isBusy = chrome.isBusy,
            meta = chrome.statusMeta,
            value = chrome.statusValue,
            traffic = chrome.traffic
        )
        chrome.modeNote?.let { PkModeNote(it, callbacks.onModeNoteClick) }
        chrome.routeNote?.let { PkModeNote(it, callbacks.onRouteNoteClick) }
        if (withNotice) {
            chrome.notice?.let { notice ->
                Spacer(Modifier.height(11.dp))
                RelayNotice(
                    text = notice,
                    onDismiss = callbacks.onDismissNotice.takeIf { chrome.noticeDismissible },
                    onGuide = chrome.noticeGuideUrl?.let { url -> { callbacks.onOpenUrl(url) } },
                    onContact = chrome.noticeContactUrl?.let { url -> { callbacks.onOpenUrl(url) } }
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

/** The notice alone, for the screen whose status strip is not pinned. */
@Composable
private fun HomeNotice(chrome: HomeChrome, callbacks: HomeCallbacks, below: Boolean) {
    val notice = chrome.notice ?: return
    Column(modifier = Modifier.pkPageMargins(16.dp)) {
        if (below) Spacer(Modifier.height(11.dp))
        RelayNotice(
            text = notice,
            onDismiss = callbacks.onDismissNotice.takeIf { chrome.noticeDismissible },
            onGuide = chrome.noticeGuideUrl?.let { url -> { callbacks.onOpenUrl(url) } },
            onContact = chrome.noticeContactUrl?.let { url -> { callbacks.onOpenUrl(url) } }
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun HomeBoardHead(
    chrome: HomeChrome,
    board: HomeBoard,
    callbacks: HomeCallbacks,
    search: HomeSearch
) {
    // After the field closes the keyboard focus goes to the magnifier that
    // takes its place, so that a keyboard or a screen reader is not left nowhere.
    LaunchedEffect(search.returnFocus) {
        if (search.returnFocus) {
            search.returnFocus = false
            runCatching { search.magnifier.requestFocus() }
        }
    }
    val searchLabel = stringResource(Res.string.search_rooms)
    val searchPlaceholder = stringResource(Res.string.search_placeholder)
    val clearLabel = stringResource(Res.string.action_clear)
    val showField = search.open || board.query.isNotEmpty()
    val canSearch = !board.model.isEmpty
    // The magnifier stands first among the chips, and beside the sort button
    // over a list that has none.
    val magnifierInHead = canSearch && !showField && !board.model.showChips
    PkBoardHead(
        modifier = Modifier.pkPageMargins(0.dp),
        heading = chrome.heading,
        sort = chrome.sort,
        sortLabel = chrome.sortLabel,
        onSortSelected = callbacks.onSortSelected,
        showSort = !board.model.isEmpty,
        searchButton = if (magnifierInHead) {
            {
                PkSearchButton(
                    label = searchLabel,
                    onClick = { search.open = true },
                    modifier = Modifier.focusRequester(search.magnifier)
                )
            }
        } else {
            null
        },
        chips = if (board.model.showChips || (showField && canSearch)) {
            {
                Column {
                    if (showField) {
                        LaunchedEffect(search.asked) {
                            if (search.asked > 0) {
                                // The key that asks is the key that makes the field:
                                // it has no place to scroll to before its first frame.
                                withFrameNanos { }
                                search.place.bringIntoView()
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .bringIntoViewRequester(search.place),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                PkSearchField(
                                    query = board.query,
                                    onQueryChange = callbacks.onQueryChange,
                                    label = searchLabel,
                                    placeholder = searchPlaceholder,
                                    clearLabel = clearLabel,
                                    focusRequester = search.field,
                                    onEscape = { search.closeSearch(callbacks) },
                                    autoFocus = true,
                                    onFocusedChange = { search.focused = it }
                                )
                            }
                            Text(
                                text = stringResource(Res.string.action_cancel),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(role = Role.Button) { search.closeSearch(callbacks) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                        if (board.model.showChips) Spacer(Modifier.height(9.dp))
                    }
                    if (board.model.showChips) {
                        BoardFilterChips(
                            model = board.model,
                            activeFilterKey = board.transportFilter,
                            onFilterSelected = callbacks.onFilterSelected,
                            onSearchClick = if (!showField) ({ search.open = true }) else null,
                            searchFocus = search.magnifier
                        )
                    }
                }
            }
        } else {
            null
        }
    )
    PkHairline()
}

/** Closes the search: the text goes, the field goes, the magnifier returns. */
internal fun HomeSearch.closeSearch(callbacks: HomeCallbacks) {
    callbacks.onQueryChange("")
    open = false
    focused = false
    returnFocus = true
}

@Composable
private fun HomeRoomBoard(board: HomeBoard, callbacks: HomeCallbacks) {
    RoomBoard(
        model = board.model,
        selectedLocationId = board.selectedLocationId,
        isConnected = board.isConnected,
        pingsState = board.pingsState,
        pingsStale = board.pingsStale,
        olcrtcSlots = board.olcrtcSlots,
        occupancyHistory = board.occupancyHistory,
        revokedKeys = board.revokedKeys,
        canPing = callbacks.canPing,
        collapsible = board.collapsible,
        showSettings = board.showSettings,
        showCustomLocation = board.showCustomLocation,
        showGetSubscription = board.showGetSubscription,
        refreshingSubscriptionUrl = board.refreshingSubscriptionUrl,
        lowestSubscriptionUrls = board.lowestSubscriptionUrls,
        foldedSubscriptionUrls = board.foldedSubscriptionUrls,
        onLocationSelected = callbacks.onLocationSelected,
        onLowestSelected = callbacks.onLowestSelected,
        onFoldToggle = callbacks.onFoldToggle,
        onPinToggle = callbacks.onPinToggle,
        onLocationSettingsClick = callbacks.onLocationSettingsClick,
        onMeasure = callbacks.onMeasure,
        onRefreshSubscriptionClick = callbacks.onRefreshSubscriptionClick,
        onDeleteLocationClick = callbacks.onDeleteLocationClick,
        onDeleteSubscriptionClick = callbacks.onDeleteSubscriptionClick,
        onOpenUrl = callbacks.onOpenUrl,
        onAddSubscriptionClick = callbacks.onAddClick,
        onAddLocationClick = callbacks.onAddLocationClick,
        onGetSubscriptionClick = callbacks.onGetSubscriptionClick,
        onShowAll = callbacks.onShowAll,
        onFullRoom = callbacks.onFullRoom,
        canScanQr = board.canScanQr,
        rules = board.rules,
        onRulesChosen = callbacks.onRulesChosen,
        onRulesGroup = callbacks.onRulesGroup,
        onRulesWhere = callbacks.onRulesWhere,
        onRulesOwn = callbacks.onRulesOwn,
        onRulesApply = callbacks.onRulesApply,
        services = board.services,
        onServices = callbacks.services
    )
}
