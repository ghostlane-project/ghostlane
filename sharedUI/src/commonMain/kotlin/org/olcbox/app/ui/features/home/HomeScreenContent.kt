package org.olcbox.app.ui.features.home

import multiplatform_app.sharedui.generated.resources.Res
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.add_connection
import multiplatform_app.sharedui.generated.resources.app_settings
import multiplatform_app.sharedui.generated.resources.lock_admin
import multiplatform_app.sharedui.generated.resources.settings_diagnostics
import multiplatform_app.sharedui.generated.resources.split_tunneling
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.net.OlcrtcSlots
import org.olcbox.app.ui.components.kit.PkAction
import org.olcbox.app.ui.components.kit.PkActionBar
import org.olcbox.app.ui.components.kit.PkBoardHead
import org.olcbox.app.ui.components.kit.PkHairline
import org.olcbox.app.ui.components.kit.PkHeaderAction
import org.olcbox.app.ui.components.kit.PkHeaderRow
import org.olcbox.app.ui.components.kit.PkStatusStrip
import org.olcbox.app.ui.components.kit.PkVersionFooter
import org.olcbox.app.ui.components.kit.ThroughputWindow
import org.olcbox.app.ui.components.kit.pkScreenBackground
import org.olcbox.app.ui.components.kit.pkTopBarsPadding
import org.olcbox.app.ui.features.home.components.BoardFilterChips
import org.olcbox.app.ui.features.home.components.BoardModel
import org.olcbox.app.ui.features.home.components.RelayNotice
import org.olcbox.app.ui.features.home.components.RoomBoard
import org.olcbox.app.ui.features.locations.PingsState
import org.olcbox.app.ui.icons.PkIcons

/**
 * The home screen with no view models in it.
 *
 * Split out so the layout can be rendered from a test with fabricated data — a
 * redesign that cannot be looked at until it is on a phone is a redesign built
 * blind — and so the two-pane layout has one body to rearrange rather than two
 * to keep in step.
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
    val heading: String,
    val sortLabel: String,
    val action: PkAction,
    val showAppSettingsButton: Boolean,
    val showSplitTunnelingButton: Boolean,
    val showLock: Boolean,
    /** A second button beside [action]: Disconnect, while the tunnel holds for a server to be picked. */
    val secondaryAction: PkAction? = null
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
    val query: String = ""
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
    val onSortClick: () -> Unit,
    val onFilterSelected: (String?) -> Unit,
    val onActionClick: () -> Unit,
    val onDismissNotice: () -> Unit,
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
    val onShowAll: () -> Unit = {}
)

/**
 * The search field's own state, which outlives the head that shows it: the head
 * is built in two places (pinned over the list, or scrolling with it) and a
 * rotation can move it from one layout to the other.
 */
@Stable
internal class HomeSearch {
    /** On a phone: whether the field is shown above the chips. */
    var open by mutableStateOf(false)
    /** Whether the field has the keyboard, so that `/` is a letter while one types. */
    var focused by mutableStateOf(false)
    /** Set when the field has just closed: the magnifier takes the focus the field held. */
    var returnFocus by mutableStateOf(false)
    val field = FocusRequester()
    val magnifier = FocusRequester()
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
    modifier: Modifier = Modifier
) {
    val search = remember { HomeSearch() }
    val desktopSystem = remember { currentUpdatePlatform().os }
    val onDesktop = desktopSystem in DESKTOP_SYSTEMS
    val searchAvailable = !board.model.isEmpty
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .then(pkScreenBackground())
            .onPreviewKeyEvent { event ->
                // Ctrl+F (Cmd+F on a Mac) and `/` go to the search, on the desktop.
                if (!onDesktop || !searchAvailable || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val find = event.key == Key.F &&
                    if (desktopSystem == "macos") event.isMetaPressed else event.isCtrlPressed
                val slash = event.key == Key.Slash && !search.focused &&
                    !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed
                if (!find && !slash) return@onPreviewKeyEvent false
                search.open = true
                runCatching { search.field.requestFocus() }
                true
            }
    ) {
        // App Review ran on an iPad Air. A phone layout stretched across it reads
        // as a template on its own, whatever is drawn inside — the seat pips grow
        // to a foot wide and the names float alone on the left.
        //
        // A width breakpoint rather than material3-window-size-class: the question
        // is "is there room for two panes", the answer is a number, and the
        // desktop gets the same layout for free without a new dependency.
        val twoPane = maxWidth >= TWO_PANE_BREAKPOINT
        val boardWidth = maxWidth * (BOARD_PANE_WEIGHT / (BOARD_PANE_WEIGHT + DETAIL_PANE_WEIGHT))
        val searchBelow = twoPane && boardWidth < SEARCH_BESIDE_HEADING * LocalDensity.current.fontScale
        // The status strip and the board's head stay over the list where the
        // screen has the height for them and a list besides. Where it does not —
        // a small phone, or any phone with the text set large — they scroll away
        // with the list they head, and what is pinned is the brand and its buttons.
        val headPinned = twoPane || headStaysPinned(maxHeight, LocalDensity.current.fontScale)
        // Back, as a person leaves a search on a phone: the field closes and its
        // text goes with it.
        BackHandler(enabled = !twoPane && (search.open || board.query.isNotEmpty())) {
            search.closeSearch(callbacks)
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                Column(modifier = Modifier.pkTopBarsPadding()) {
                    HomeHeader(chrome, callbacks)
                    if (headPinned) {
                        HomeStatus(chrome, callbacks)
                        HomeBoardHead(
                            chrome,
                            board,
                            callbacks,
                            search,
                            twoPane = twoPane,
                            searchBelow = searchBelow,
                            onDesktop = onDesktop,
                            desktopSystem = desktopSystem
                        )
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
                // On one pane the bar spans the screen. On two it belongs under
                // the room it acts on, which is the right one.
                if (!twoPane) {
                    PkActionBar(
                        action = chrome.action,
                        onClick = callbacks.onActionClick,
                        secondary = chrome.secondaryAction,
                        onSecondaryClick = callbacks.onSecondaryActionClick
                    )
                }
            }
        ) { innerPadding ->
            if (twoPane) {
                // The edge under them is each pane's own: the bar paints down to it
                // and keeps its button off the home indicator, the list scrolls to it.
                val direction = LocalLayoutDirection.current
                Row(
                    modifier = Modifier.fillMaxSize().padding(
                        start = innerPadding.calculateStartPadding(direction),
                        top = innerPadding.calculateTopPadding(),
                        end = innerPadding.calculateEndPadding(direction)
                    )
                ) {
                    HomeBoardColumn(
                        board = board,
                        callbacks = callbacks,
                        scrollState = scrollState,
                        modifier = Modifier.weight(BOARD_PANE_WEIGHT),
                        below = innerPadding.calculateBottomPadding()
                    )
                    Column(modifier = Modifier.weight(DETAIL_PANE_WEIGHT).fillMaxHeight()) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .verticalScroll(rememberScrollState())
                                .padding(top = 6.dp)
                        ) {
                            RoomDetailPane(board = board, callbacks = callbacks)
                        }
                        PkActionBar(
                            action = chrome.action,
                            onClick = callbacks.onActionClick,
                            secondary = chrome.secondaryAction,
                            onSecondaryClick = callbacks.onSecondaryActionClick
                        )
                    }
                }
            } else {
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
                            HomeBoardHead(chrome, board, callbacks, search, twoPane = false, searchBelow = false, onDesktop = onDesktop, desktopSystem = desktopSystem)
                        }
                    }
                )
            }
        }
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

/**
 * The board's own column, with pull-to-refresh over it.
 *
 * One function so the phone layout and the wide layout's left pane cannot drift
 * apart — they are the same list, at two widths.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeBoardColumn(
    board: HomeBoard,
    callbacks: HomeCallbacks,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    /** Room under the last line, where the column runs to the screen's own edge. */
    below: Dp = 0.dp,
    /** The status strip and the board's head, where they scroll with the list rather than over it. */
    head: (@Composable () -> Unit)? = null
) {
    // Pull down on the list to fetch the server lists again. It was reachable
    // only from a menu item inside the "+" sheet, which is not where anyone
    // looks for it on a list of servers.
    PullToRefreshBox(
        isRefreshing = board.isRefreshingSubscriptions,
        onRefresh = callbacks.onPullToRefresh,
        modifier = modifier
    ) {
        Column(modifier = Modifier.fillMaxSize().verticalScroll(scrollState)) {
            // Outside the board's own margins: the head carries its own, and its
            // rule runs the width of the screen.
            head?.invoke()
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(Modifier.height(14.dp))
                HomeRoomBoard(board, callbacks)
                Spacer(Modifier.height(20.dp))
                PkVersionFooter()
                Spacer(Modifier.height(16.dp + below))
            }
        }
    }
}

/** Wide enough for a board and a room side by side. An iPad in either rotation. */
private val TWO_PANE_BREAKPOINT = 720.dp

/**
 * The narrowest board that holds the heading, a search field whose words can be
 * read and the sort button in one row, at the default text size.
 */
private val SEARCH_BESIDE_HEADING = 540.dp

/** The board earns the larger share: it is the thing being read. */
private const val BOARD_PANE_WEIGHT = 1.25f
private const val DETAIL_PANE_WEIGHT = 1f

/** The brand and its buttons: the band that is pinned on every screen. */
@Composable
private fun HomeHeader(chrome: HomeChrome, callbacks: HomeCallbacks) {
    PkHeaderRow(
        tag = chrome.tag,
        onBrandTap = callbacks.onBrandTap,
        actions = buildList {
            add(
                PkHeaderAction(
                    icon = PkIcons.History,
                    label = stringResource(Res.string.settings_diagnostics),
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
                        label = stringResource(Res.string.split_tunneling),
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
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        PkStatusStrip(
            label = chrome.statusLabel,
            isActive = chrome.isActive,
            isBusy = chrome.isBusy,
            meta = chrome.statusMeta,
            value = chrome.statusValue,
            traffic = chrome.traffic
        )
        if (withNotice) {
            chrome.notice?.let { notice ->
                Spacer(Modifier.height(11.dp))
                RelayNotice(
                    text = notice,
                    onDismiss = callbacks.onDismissNotice.takeIf { chrome.noticeDismissible }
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
    Column(modifier = Modifier.padding(horizontal = 16.dp)) {
        if (below) Spacer(Modifier.height(11.dp))
        RelayNotice(
            text = notice,
            onDismiss = callbacks.onDismissNotice.takeIf { chrome.noticeDismissible }
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun HomeBoardHead(
    chrome: HomeChrome,
    board: HomeBoard,
    callbacks: HomeCallbacks,
    search: HomeSearch,
    twoPane: Boolean,
    searchBelow: Boolean,
    onDesktop: Boolean,
    desktopSystem: String
) {
    val focusManager = LocalFocusManager.current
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
    val showField = !twoPane && (search.open || board.query.isNotEmpty())
    val canSearch = !board.model.isEmpty
    // The magnifier stands first among the chips, and beside the sort button
    // over a list that has none.
    val magnifierInHead = !twoPane && canSearch && !showField && !board.model.showChips
    // The desktop's hint names the key the platform uses. Where the board is too
    // narrow for the heading and the field in one row, the field's own words need
    // the hint's room.
    val hint = if (onDesktop && !searchBelow) (if (desktopSystem == "macos") "\u2318F" else "Ctrl F") else null
    // The head sits over the board, so on two panes it is only as wide as the
    // board is — a heading centred over a room detail it does not describe is
    // the stretched-phone problem in miniature.
    PkBoardHead(
        heading = chrome.heading,
        sortLabel = chrome.sortLabel,
        onSortClick = callbacks.onSortClick,
        showSort = !board.model.isEmpty,
        searchBelow = searchBelow,
        search = if (twoPane && canSearch) {
            {
                PkSearchField(
                    query = board.query,
                    onQueryChange = callbacks.onQueryChange,
                    label = searchLabel,
                    placeholder = searchPlaceholder,
                    clearLabel = clearLabel,
                    focusRequester = search.field,
                    onEscape = {
                        callbacks.onQueryChange("")
                        focusManager.clearFocus()
                    },
                    hint = hint,
                    onFocusedChange = { search.focused = it }
                )
            }
        } else {
            null
        },
        modifier = if (twoPane) {
            Modifier.fillMaxWidth(BOARD_PANE_WEIGHT / (BOARD_PANE_WEIGHT + DETAIL_PANE_WEIGHT))
        } else {
            Modifier
        },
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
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
                            onSearchClick = if (!twoPane && !showField) ({ search.open = true }) else null,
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

/** Closes the phone's search: the text goes, the field goes, the magnifier returns. */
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
        onShowAll = callbacks.onShowAll
    )
}
