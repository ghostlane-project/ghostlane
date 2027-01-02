package org.olcbox.app.ui.features.home.components

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.FlowRow
import org.olcbox.app.net.ServerAddress
import org.olcbox.app.net.ServerNote
import org.olcbox.app.ui.components.kit.pkHighlight
import org.olcbox.app.ui.components.kit.PkTooltip
import org.olcbox.app.ui.components.kit.LocalPkComputer
import multiplatform_app.sharedui.generated.resources.empty_board_body_no_qr
import multiplatform_app.sharedui.generated.resources.empty_board_body
import multiplatform_app.sharedui.generated.resources.empty_board_guide
import multiplatform_app.sharedui.generated.resources.empty_board_guide_url
import multiplatform_app.sharedui.generated.resources.empty_board_title
import multiplatform_app.sharedui.generated.resources.refresh_list_paused_until
import org.olcbox.app.util.formatDateTime
import multiplatform_app.sharedui.generated.resources.mismatch_caption_caps
import org.olcbox.app.ui.components.kit.boardWords
import org.olcbox.app.ui.components.kit.fill
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.server_note_local
import multiplatform_app.sharedui.generated.resources.server_note_not_encrypted
import multiplatform_app.sharedui.generated.resources.server_note_unverified
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import multiplatform_app.sharedui.generated.resources.add_custom
import multiplatform_app.sharedui.generated.resources.add_server_list
import multiplatform_app.sharedui.generated.resources.age_days
import multiplatform_app.sharedui.generated.resources.age_hours
import multiplatform_app.sharedui.generated.resources.age_minutes
import multiplatform_app.sharedui.generated.resources.age_now
import multiplatform_app.sharedui.generated.resources.board_rooms_note
import multiplatform_app.sharedui.generated.resources.custom_locations
import multiplatform_app.sharedui.generated.resources.filter_all
import multiplatform_app.sharedui.generated.resources.list_encrypted
import multiplatform_app.sharedui.generated.resources.list_expires
import multiplatform_app.sharedui.generated.resources.list_updated
import multiplatform_app.sharedui.generated.resources.lowest_connected_via_caps
import multiplatform_app.sharedui.generated.resources.lowest_fastest_caps
import multiplatform_app.sharedui.generated.resources.lowest_latency
import multiplatform_app.sharedui.generated.resources.lowest_tag_caps
import multiplatform_app.sharedui.generated.resources.pings_stale
import multiplatform_app.sharedui.generated.resources.plan_ends_in_days
import multiplatform_app.sharedui.generated.resources.plan_ends_today
import multiplatform_app.sharedui.generated.resources.plan_traffic
import multiplatform_app.sharedui.generated.resources.provider_site
import multiplatform_app.sharedui.generated.resources.seller_expired
import multiplatform_app.sharedui.generated.resources.seller_expires_in_days
import multiplatform_app.sharedui.generated.resources.seller_expires_today
import multiplatform_app.sharedui.generated.resources.seller_renew
import multiplatform_app.sharedui.generated.resources.provider_support
import multiplatform_app.sharedui.generated.resources.quota_available
import multiplatform_app.sharedui.generated.resources.quota_used
import multiplatform_app.sharedui.generated.resources.remove_named
import multiplatform_app.sharedui.generated.resources.remove_server_list
import multiplatform_app.sharedui.generated.resources.sub_server_list
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.PinnedLocation
import org.olcbox.app.data.model.RefusedList
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.shownName
import org.olcbox.app.net.ListAddress
import org.olcbox.app.ui.features.home.rules.RulesCard
import org.olcbox.app.ui.features.home.rules.RulesCardState
import org.olcbox.app.ui.features.home.services.ServicesCard
import org.olcbox.app.ui.features.home.services.ServicesCardActions
import org.olcbox.app.ui.features.home.services.ServicesCardState
import multiplatform_app.sharedui.generated.resources.rules_or_one_server
import org.olcbox.app.ui.features.home.LocalSellerButtons
import org.olcbox.app.ui.features.home.RenewalBlock
import org.olcbox.app.ui.features.home.RenewalKind
import org.olcbox.app.ui.features.home.SellerTone
import org.olcbox.app.ui.features.home.TransportMismatch
import org.olcbox.app.ui.features.home.fallbackText
import org.olcbox.app.ui.features.home.providerTextShown
import org.olcbox.app.ui.features.home.renewalBlock
import org.olcbox.app.data.model.SubscriptionSort
import org.olcbox.app.net.OlcrtcSlots
import org.olcbox.app.net.TransportGroup
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.transportKind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import multiplatform_app.sharedui.generated.resources.search_rooms
import org.olcbox.app.ui.components.kit.PkSearchButton
import androidx.compose.ui.text.style.TextAlign
import multiplatform_app.sharedui.generated.resources.search_nothing
import multiplatform_app.sharedui.generated.resources.search_show_all
import org.olcbox.app.vpn.olc.RustCarriers
import androidx.compose.ui.text.intl.Locale
import multiplatform_app.sharedui.generated.resources.filter_other
import org.olcbox.app.ui.components.kit.PkDashedAction
import org.olcbox.app.ui.components.kit.LocalPkBoardColumns
import org.olcbox.app.ui.components.kit.PK_GROUP_BUTTON_OVERHANG
import org.olcbox.app.ui.components.kit.PkFilterChip
import org.olcbox.app.ui.components.kit.PkGroupHeader
import org.olcbox.app.ui.components.kit.PkIconButton
import org.olcbox.app.ui.components.kit.PkPlanBar
import org.olcbox.app.ui.components.kit.PkProviderNote
import org.olcbox.app.ui.components.kit.PkSellerBlock
import org.olcbox.app.ui.components.kit.PkRoomCard
import org.olcbox.app.ui.components.kit.SeatDisplay
import org.olcbox.app.ui.components.kit.pkSubscriptionHost
import org.olcbox.app.ui.components.kit.pkSubscriptionIsSecret
import org.olcbox.app.ui.components.kit.planFraction
import org.olcbox.app.ui.components.kit.rememberBoardColumns
import org.olcbox.app.ui.components.kit.roomIsBlocked
import org.olcbox.app.ui.components.kit.seatDisplay
import org.olcbox.app.ui.components.kit.seatFreeText
import org.olcbox.app.ui.components.kit.transportTag
import org.olcbox.app.ui.components.kit.wireShape
import org.olcbox.app.ui.features.locations.LocationItem
import org.olcbox.app.ui.features.locations.PingsState
import org.olcbox.app.ui.features.locations.offersServerDetail
import org.olcbox.app.ui.features.locations.components.LatencyButton
import org.olcbox.app.ui.features.locations.components.SubscriptionRefreshButton
import org.olcbox.app.ui.features.locations.settingsHidden
import org.olcbox.app.ui.components.kit.pkTvFocus
import org.olcbox.app.ui.icons.PkIcons
import org.olcbox.app.ui.theme.LocalPkPalette
import org.olcbox.app.util.flagOf
import org.olcbox.app.util.formatDate
import org.olcbox.app.util.nowMillis
import org.olcbox.app.util.parseEmojiAndName

/**
 * The board: what is on it, and how it is drawn.
 *
 * Split in two on purpose. The filter chips and the heading are pinned above the
 * list while the rows scroll under them, so what the list *is* has to be computed
 * once, up in the screen, and handed to both halves — otherwise the chip counts
 * and the rows can disagree about the same list.
 */

// ── what is on the board ───────────────────────────────────────────────────

/**
 * A chip in the transport filter. [order] keeps chips in protocol order (Reality,
 * Hysteria2, XHTTP, …) rather than whatever order locations happen to arrive in.
 */
@Immutable
data class TransportFilterOption(
    val key: String,
    val label: String,
    val order: Int
)

/** One server list, with the rows it contributed after filtering and sorting. */
@Immutable
data class BoardGroup(
    val key: String,
    val locations: List<LocationItem>,
    /**
     * Set for a list whose host refused this device. It has no rows; its head
     * is made from what the host said, and under it stands why.
     */
    val refused: RefusedList? = null
)

@Immutable
data class BoardModel(
    val filterOptions: List<TransportFilterOption>,
    val filterCounts: Map<String, Int>,
    val totalCount: Int,
    val subscriptionGroups: List<BoardGroup>,
    val customLocations: List<LocationItem>,
    /** Whether anything on the board has seats, which decides what it is called. */
    val allRooms: Boolean,
    val isEmpty: Boolean,
    /**
     * The storage ids of the rows that are pinned. They stand first in their
     * list, in the order they were pinned, and stay on the board when the list
     * is folded away.
     */
    val pinnedIds: Set<String> = emptySet(),
    /**
     * How many kinds of line the whole list has, searched or not. The chips
     * stand for kinds, and a search that leaves one kind must not take them away.
     */
    val kindCount: Int = filterOptions.size,
    /** What is typed in the search field, as typed; blank when nobody searches. */
    val query: String = "",
    /** Whether the search (and the chip, if any) leaves nothing to show. */
    val noMatches: Boolean = false
) {
    /** Chips earn their row only from two kinds up; one chip is noise. */
    val showChips: Boolean get() = kindCount > 1

    /** Whether a search is in force: its rows are shown whatever is folded. */
    val searching: Boolean get() = query.isNotBlank()
}

/**
 * [buildBoardModel], kept until its inputs actually move.
 *
 * It filters, sorts and groups the whole location list, and it ran on every
 * recomposition of the home screen — which, while a session is up, was every
 * second. Nothing about the board changes when a clock ticks.
 */
@Composable
fun rememberBoardModel(
    locations: List<LocationItem>,
    activeFilterKey: String?,
    sort: SubscriptionSort,
    lowestSubscriptionUrls: Set<String> = emptySet(),
    pinned: List<PinnedLocation> = emptyList(),
    refused: List<RefusedList> = emptyList(),
    pingsState: PingsState,
    query: String = ""
): BoardModel {
    val languageTag = Locale.current.language
    val words = listWords()
    val otherLabel = stringResource(Res.string.filter_other)
    return remember(locations, activeFilterKey, sort, lowestSubscriptionUrls, pinned, refused, pingsState, query, languageTag, words, otherLabel) {
    // Keyed on the ping state itself, not on a `(String) -> Int?` built at the call
    // site: that lambda is a fresh object every composition, so remembering on it
    // would never hit and this would be memoisation in name only.
    buildBoardModel(
        locations, activeFilterKey, sort, lowestSubscriptionUrls, pinned, refused,
        query = query, languageTag = languageTag, listWords = words, otherLabel = otherLabel
    ) { id -> pingsState.pingFor(id) }
    }
}

/**
 * Filters, sorts and groups in one pass.
 *
 * [activeFilterKey] is resolved rather than repaired: a filter left over from a
 * server list that no longer serves that transport simply reads as "All". Writing
 * the state back here would be a write during composition.
 */
fun buildBoardModel(
    locations: List<LocationItem>,
    activeFilterKey: String?,
    sort: SubscriptionSort,
    lowestSubscriptionUrls: Set<String> = emptySet(),
    pinned: List<PinnedLocation> = emptyList(),
    /** The lists whose host refused this device: each a group of no rows, after the rest. */
    refused: List<RefusedList> = emptyList(),
    /** What the search field holds; every term must begin a word of a row (see [matchesQuery]). */
    query: String = "",
    /** The app's language, for the country names a row answers to. */
    languageTag: String = "en",
    listWords: ListWords = ListWords(),
    /** The chip's name for a line of the external module that has no name of its own. */
    otherLabel: String = "Other",
    pingFor: (String) -> Int?
): BoardModel {
    // olcRTC's own carriers (VP8 / SEI / DataChannel) sit one level below the
    // protocol — they describe how data rides inside the call, not how the tunnel
    // is reached. They earn their own chips only when a user actually has more
    // than one, so the usual single olcRTC entry stays one chip.
    val splitOlcrtcCarriers = locations
        .mapNotNull { it.config }
        .filter { it.transportKind() == TransportKind.Olcrtc && !RustCarriers.external(it) }
        .map { it.transport }
        .distinct()
        .size > 1

    fun LocationItem.option() = transportFilterOption(splitOlcrtcCarriers, otherLabel)

    // The chips stand for the kinds of line the whole list has; what a search
    // leaves is counted under them.
    val allOptions = locations.mapNotNull { it.option() }.distinctBy { it.key }
    val searching = query.isNotBlank()
    val searched = if (searching) {
        locations.filter { matchesQuery(query, it.searchableWords(languageTag, listWords)) }
    } else {
        locations
    }
    val optionPerLocation = searched.mapNotNull { it.option() }
    val counts = optionPerLocation.groupingBy { it.key }.eachCount()
    // A chip with nothing under it is hidden, unless it is the one in force: it
    // stays so that the person can see what hides their rows, and turn it off.
    val active = activeFilterKey?.let { key -> allOptions.firstOrNull { it.key == key } }
    val options = (optionPerLocation.distinctBy { it.key } + listOfNotNull(active))
        .distinctBy { it.key }
        .sortedBy { it.order }

    val visible = active
        ?.let { option -> searched.filter { it.option()?.key == option.key } }
        ?: searched

    // Sorted within a group, never across: the grouping is what tells a user which
    // provider a row came from, and ordering the whole list by ping would shuffle
    // two server lists into each other.
    fun List<LocationItem>.sorted(effectiveSort: SubscriptionSort = sort): List<LocationItem> = when (effectiveSort) {
        SubscriptionSort.None -> this
        SubscriptionSort.Alphabetical -> sortedBy { item ->
            (item.metadata?.name?.takeIf { it.isNotBlank() } ?: item.fullName).lowercase()
        }
        // Unmeasured sinks rather than sorting as zero, which would put every row
        // nobody has probed yet at the top as if it were the fastest.
        SubscriptionSort.Ping -> sortedBy { item -> pingFor(item.storageId) ?: Int.MAX_VALUE }
    }

    // Which of the rows on the board are pinned, and where each stands among
    // the pins. A pin names a room the way a person would — see PinnedLocation
    // — so it is matched to rows here, each time the list is drawn from what
    // was fetched, rather than kept as an id a fetch can change.
    val pinPlace: Map<String, Int> = if (pinned.isEmpty()) {
        emptyMap()
    } else {
        val places = pinned.withIndex().associate { (place, pin) -> pin.normalized() to place }
        visible.mapNotNull { item -> places[item.pin()]?.let { item.storageId to it } }.toMap()
    }

    // After the sort, and stable: the pinned rows in the order they were
    // pinned, and under them the rest exactly as the sort left them.
    fun List<LocationItem>.pinnedFirst(): List<LocationItem> =
        if (pinPlace.isEmpty()) this else sortedBy { pinPlace[it.storageId] ?: Int.MAX_VALUE }

    val fromSubscriptions = visible.filter { !it.subscriptionUrl.isNullOrBlank() }
    val groups = fromSubscriptions
        .groupBy { it.subscriptionGroupKey() }
        .map { (key, items) ->
            val url = items.firstOrNull()?.subscriptionUrl?.trim()
            val groupSort = if (!url.isNullOrEmpty() && url in lowestSubscriptionUrls) {
                SubscriptionSort.Ping
            } else {
                sort
            }
            BoardGroup(key, items.sorted(groupSort).pinnedFirst())
        }

    // A list its host refused stands on the board with no rows, whatever the
    // filter: it has none of any transport, and what it says is about the list.
    // After the lists that have rows, which are what a board is for.
    val refusedGroups = if (searching) emptyList() else refused.map { list ->
        BoardGroup(
            key = listOfNotNull(list.subscription?.name?.takeIf { it.isNotBlank() }, list.subscriptionUrl).joinToString("|"),
            locations = emptyList(),
            refused = list
        )
    }

    return BoardModel(
        filterOptions = options,
        filterCounts = counts,
        totalCount = searched.size,
        subscriptionGroups = groups + refusedGroups,
        customLocations = visible.filter { it.subscriptionUrl.isNullOrBlank() }.sorted().pinnedFirst(),
        allRooms = locations.isNotEmpty() && locations.all { it.config?.transportKind() == TransportKind.Olcrtc },
        isEmpty = locations.isEmpty() && refused.isEmpty(),
        pinnedIds = pinPlace.keys,
        kindCount = allOptions.size,
        query = query,
        noMatches = locations.isNotEmpty() && visible.isEmpty() && (searching || active != null)
    )
}

/**
 * Whether a folded list's head has to say that the exit in use is inside it.
 *
 * It does when nothing left on the board says so: "otherwise the screen shows
 * no selection at all". A folded list keeps its pinned rooms, though, and when
 * the exit in use is one of [shown] its own card is there, drawn as chosen — a
 * mark on the head beside it is the same thing said twice. Where the list picks
 * its fastest no card is drawn as chosen, and the row that is, is folded away.
 */
internal fun headMarksSelection(
    rows: List<LocationItem>,
    shown: List<LocationItem>,
    selectedLocationId: String?,
    lowestSelected: Boolean
): Boolean {
    if (selectedLocationId == null || rows.none { it.storageId == selectedLocationId }) return false
    return lowestSelected || shown.none { it.storageId == selectedLocationId }
}

/**
 * The name and flag a row and the action bar both print for one location.
 *
 * The picture is the one the name opens with, or the line's own icon, or its
 * list's. A line that brings none of them and is named by its country's code
 * (`DE Direct`, `GB · olcRTC · VK`) gets the country's flag: a list whose
 * server puts no flag into its names stood beside one whose server does, as
 * letters beside pictures.
 */
fun locationDisplayParts(item: LocationItem): Pair<String, String> {
    val metadata = item.metadata
    val raw = metadata?.name?.takeIf { it.isNotBlank() } ?: item.fullName
    val fallbackIcon = metadata?.icon?.takeIf { it.isNotBlank() }
        ?: metadata?.subscription?.icon?.takeIf { it.isNotBlank() }
        ?: ""
    val (emoji, parsed) = parseEmojiAndName(raw, fallbackIcon)
    val name = parsed.ifBlank { item.config?.shownName(item.settingsHidden()).orEmpty() }
    val picture = emoji.ifBlank { TransportGroup.leadingCodeOf(name)?.let(::flagOf).orEmpty() }
    return picture to name
}

/** What a card says of the server's own line: on this network, in the clear, unchecked; or nothing. */
@Composable
private fun serverNoteLine(config: LocationConfig?): String? {
    val notes = remember(config) { config?.let(ServerAddress::notes).orEmpty() }
    if (notes.isEmpty()) return null
    return notes.map { note ->
        stringResource(
            when (note) {
                ServerNote.LocalNetwork -> Res.string.server_note_local
                ServerNote.NotEncrypted -> Res.string.server_note_not_encrypted
                ServerNote.Unverified -> Res.string.server_note_unverified
            }
        )
    }.joinToString(" · ")
}

// ── the pinned chips ───────────────────────────────────────────────────────

@Composable
fun BoardFilterChips(
    model: BoardModel,
    activeFilterKey: String?,
    onFilterSelected: (String?) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Where the search begins: a round button first in the row, which adds no
     * height. Null while the field itself is shown.
     */
    onSearchClick: (() -> Unit)? = null,
    searchFocus: FocusRequester? = null
) {
    val active = model.filterOptions.firstOrNull { it.key == activeFilterKey }
    val chips: @Composable () -> Unit = {
        if (onSearchClick != null) {
            PkSearchButton(
                label = stringResource(Res.string.search_rooms),
                onClick = onSearchClick,
                modifier = if (searchFocus != null) Modifier.focusRequester(searchFocus) else Modifier
            )
        }
        if (model.showChips) PkFilterChip(
            label = stringResource(Res.string.filter_all),
            selected = active == null,
            count = model.totalCount,
            onClick = { onFilterSelected(null) }
        )
        if (model.showChips) model.filterOptions.forEach { option ->
            PkFilterChip(
                label = option.label,
                selected = active?.key == option.key,
                count = model.filterCounts[option.key],
                onClick = {
                    onFilterSelected(if (active?.key == option.key) null else option.key)
                }
            )
        }
    }
    if (LocalPkComputer.current) {
        // All of them in sight: a mouse wheel does not scroll sideways, and a
        // chip past the edge of the window is a filter nobody has.
        FlowRow(
            modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) { chips() }
    } else {
        // The margins scroll with the chips, so that they slide out under the
        // edge of the screen and are not sliced short of it.
        Row(
            modifier = modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) { chips() }
    }
}

// ── the scrolling board ────────────────────────────────────────────────────

@Composable
fun RoomBoard(
    model: BoardModel,
    selectedLocationId: String?,
    isConnected: Boolean,
    pingsState: PingsState,
    pingsStale: Boolean = false,
    /** olcRTC occupancy by storage id; a missing entry renders no seats at all. */
    olcrtcSlots: Map<String, OlcrtcSlots>,
    /** How full each room has been, by storage id. Empty until a second poll lands. */
    occupancyHistory: Map<String, List<Float>>,
    /** Storage ids whose room key the coordinator no longer recognises. */
    revokedKeys: Set<String>,
    canPing: (LocationConfig) -> Boolean,
    collapsible: Boolean,
    showSettings: Boolean,
    showCustomLocation: Boolean,
    showGetSubscription: Boolean,
    refreshingSubscriptionUrl: String?,
    lowestSubscriptionUrls: Set<String>,
    /**
     * The server lists that are folded away, by address: the settings' to say,
     * which is what makes a folded list still folded the next time the app
     * opens. A press on a list's head asks through [onFoldToggle], and the list
     * folds when this says so.
     */
    foldedSubscriptionUrls: Set<String>,
    onLocationSelected: (String) -> Unit,
    onLowestSelected: (subscriptionUrl: String, fallbackLocationId: String) -> Unit,
    onFoldToggle: (subscriptionUrl: String) -> Unit,
    /** Asks for the room with this storage id to be pinned to the top of its list, or unpinned. */
    onPinToggle: (locationId: String) -> Unit,
    onLocationSettingsClick: (String) -> Unit,
    onMeasure: (List<String>) -> Unit,
    onRefreshSubscriptionClick: (String) -> Unit,
    onDeleteLocationClick: (String) -> Unit,
    onDeleteSubscriptionClick: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onAddSubscriptionClick: () -> Unit,
    onAddLocationClick: () -> Unit,
    onGetSubscriptionClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Clears the search and the chip: the way out of a board that shows nothing. */
    onShowAll: () -> Unit = {},
    /** A press on a full room, which does not choose it. */
    onFullRoom: () -> Unit = {},
    /** Whether this device can read a QR code, which is what the empty board offers. */
    canScanQr: Boolean = false,
    /** The lists that can go by their own rules, by address: each gets a card over its servers. */
    rules: Map<String, RulesCardState> = emptyMap(),
    onRulesChosen: (subscriptionUrl: String) -> Unit = {},
    onRulesGroup: (String) -> Unit = {},
    /** "What goes where"; null where there is no such page. */
    onRulesWhere: ((subscriptionUrl: String) -> Unit)? = null,
    onRulesOwn: ((subscriptionUrl: String) -> Unit)? = null,
    onRulesApply: () -> Unit = {},
    /** The card of the person's services over all lists. */
    services: ServicesCardState? = null,
    onServices: ServicesCardActions = ServicesCardActions({}, {}, {}, null)
) {
    if (model.isEmpty) {
        RelaySetupCard(
            modifier = modifier,
            canScanQr = canScanQr,
            onAddLocationClick = onAddLocationClick,
            onOpenUrl = onOpenUrl,
            showCustomLocation = showCustomLocation
        )
        return
    }

    val words = listWords()

    // One measurement for the whole board, so the columns at the ends of the
    // cards' lines are the same width on every card.
    CompositionLocalProvider(LocalPkBoardColumns provides rememberBoardColumns()) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (pingsStale) {
            Text(
                stringResource(Res.string.pings_stale),
                style = MaterialTheme.typography.labelSmall,
                // Named, or it is the default: black, on a ground a shade off black.
                color = LocalPkPalette.current.textDim
            )
        }
        // Not under a search, which looks for a server.
        if (services != null && !model.searching) {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                ServicesCard(services, onServices)
                if (services.on) Text(
                    text = stringResource(Res.string.rules_or_one_server),
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalPkPalette.current.textDim
                )
            }
        }
        // What a seat is, said once, beside the first list that shows any.
        val seatsNoteAt = model.subscriptionGroups.firstOrNull { group ->
            group.locations.any { it.storageId in olcrtcSlots }
        }?.key
        model.subscriptionGroups.forEach { group ->
            val ids = group.locations.map { it.storageId }
            // A group comes from groupBy over at least one location, or is a
            // list its host refused, which has none: its head is made from what
            // the host said instead.
            val first = group.locations.firstOrNull()
            val refused = group.refused
            val groupUrl = (first?.subscriptionUrl ?: refused?.subscriptionUrl)?.trim()
            // Two server lists of a dozen exits each is most of a phone screen
            // before a user has scrolled at all, and the one they are not using
            // is pure noise. Not a list whose host refused this device: it has
            // no rows to hide, and folded it would hide the one thing it says,
            // why. Folded before the refusal, it stands open; the fold is kept
            // for when the list is served again.
            // A search shows its rows whatever is folded: a match behind a fold
            // would be a search that cannot find.
            val foldable = collapsible && refused == null && !model.searching
            val isCollapsed = foldable && !groupUrl.isNullOrBlank() && groupUrl in foldedSubscriptionUrls
            val lowestEnabled = !groupUrl.isNullOrBlank() && groupUrl in lowestSubscriptionUrls
            // Lowest is stored per subscription, but only the list containing
            // the active location is the current selection. Highlighting every
            // enabled preference looked like several live VPN connections.
            val lowestSelected = lowestEnabled &&
                group.locations.any { it.storageId == selectedLocationId }
            // Not under a search, which looks for a server.
            val rulesCard = groupUrl?.takeIf { !model.searching && rules.isNotEmpty() }
                ?.let { rules[ListAddress.of(it).address] }
            val isPinging = pingsState is PingsState.Loading &&
                pingsState.pendingLocationIds.any { it in ids }

            // Folded, a list keeps the rooms that are pinned in it. That is
            // what a pin is for — the room somebody uses stays in reach — and
            // it makes a board of a hundred rooms a board of three.
            val rows = if (isCollapsed) group.locations.filter { it.storageId in model.pinnedIds } else group.locations

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                val subscription = first?.metadata?.subscription ?: refused?.subscription
                val fraction = planFraction(subscription?.used, subscription?.available)
                val quota = quotaText(subscription?.used, subscription?.available, words)

                PkGroupHeader(
                    title = (first?.subscriptionTitle(words) ?: refused?.subscriptionTitle(words))
                        .orEmpty()
                        .ifBlank { words.serverList },
                    // Both the quota and the expiry move into the bar where there
                    // is one, rather than being printed twice in two shapes. What
                    // is left on this line is how stale the list is, which is
                    // short enough to survive four buttons beside it.
                    meta = subscriptionMetaLine(
                        quota = if (fraction == null) quota else null,
                        expiresAtEpochMs = subscription?.expiresAtEpochMs
                            ?.takeIf { fraction == null },
                        lastRefreshAtEpochMs = subscription?.lastRefreshAtEpochMs,
                        nowEpochMs = nowMillis(),
                        formatDate = ::formatDate,
                        words = words
                    ),
                    collapsed = isCollapsed,
                    collapsible = foldable,
                    holdsSelection = headMarksSelection(group.locations, rows, selectedLocationId, lowestSelected) ||
                        (isCollapsed && rulesCard?.chosen == true),
                    onToggle = { if (!groupUrl.isNullOrBlank()) onFoldToggle(groupUrl) }
                ) {
                    // Every control the group has, on the title's line: an i in a
                    // circle for the provider's page, a paper plane for its
                    // support, a bolt that measures and circling arrows that fetch
                    // the list again.
                    subscription?.webPageUrl?.takeIf { it.isNotBlank() }?.let { url ->
                        PkIconButton(
                            icon = PkIcons.Info,
                            contentDescription = stringResource(Res.string.provider_site),
                            onClick = { onOpenUrl(url) },
                            size = 32,
                            corner = 9,
                            touch = 40
                        )
                    }
                    subscription?.supportUrl?.takeIf { it.isNotBlank() }?.let { url ->
                        PkIconButton(
                            icon = PkIcons.Send,
                            contentDescription = stringResource(Res.string.provider_support),
                            onClick = { onOpenUrl(url) },
                            size = 32,
                            corner = 9,
                            touch = 40
                        )
                    }
                    if (group.locations.any { it.config?.let(canPing) == true }) {
                        LatencyButton(isRunning = isPinging, onClick = { onMeasure(ids) })
                    }
                    if (!groupUrl.isNullOrBlank()) {
                        SubscriptionRefreshButton(
                            isRefreshing = groupUrl == refreshingSubscriptionUrl,
                            onClick = { onRefreshSubscriptionClick(groupUrl) }
                        )
                        // Beside the arrows that fetch the list, the one that
                        // drops it. Removing a list used to live in application
                        // settings, two screens from the list it removes.
                        PkIconButton(
                            icon = PkIcons.Delete,
                            contentDescription = stringResource(Res.string.remove_server_list),
                            onClick = { onDeleteSubscriptionClick(groupUrl) },
                            // The size of the four beside it. It was the header's
                            // forty points, by the default, and stood a head taller
                            // than the row it closes.
                            size = 32,
                            corner = 9,
                            touch = 40
                        )
                    }
                }

                if (group.key == seatsNoteAt && !isCollapsed) {
                    Text(
                        text = stringResource(Res.string.board_rooms_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalPkPalette.current.textDim
                    )
                }

                if (fraction != null && !isCollapsed) {
                    PkPlanBar(
                        label = planLabel(subscription?.expiresAtEpochMs, nowMillis()),
                        value = quota.orEmpty(),
                        fraction = fraction
                    )
                }

                if (refused != null) {
                    // Where the rows of a list its host refused would be: why
                    // there are none. The provider's own sentence, or ours for
                    // the kind of refusal where it sent none, and ours on the
                    // iPhone (providerTextShown). Never folded away (above).
                    val until = refused.closedUntilEpochMs?.takeIf { it > nowMillis() }
                    val ours = if (until != null) stringResource(Res.string.refresh_list_paused_until, formatDateTime(until))
                    else stringResource(refused.refusal.fallbackText())
                    PkProviderNote(refusalNote(refused.subscription?.announce, ours))
                } else {
                    // The provider's own note (`announce`), under its list. Not on the
                    // iPhone (providerTextShown).
                    val announce = subscription?.announce?.takeIf { it.isNotBlank() }
                    if (announce != null && !isCollapsed && providerTextShown()) {
                        PkProviderNote(announce)
                    }
                }

                // The seller's own block, or the app's expiry line in its place:
                // on the iPhone the expiry line alone, with no button (renewalBlock
                // asks providerTextShown). Like the note above, not on a folded
                // list. A refused list has one too. Without its button in the build
                // Google Play distributes (LocalSellerButtons).
                if (!isCollapsed) {
                    SellerBlockUnderList(
                        block = renewalBlock(subscription, nowMillis(), providerTextShown(), LocalSellerButtons.current),
                        onOpenUrl = onOpenUrl
                    )
                }

                if (rulesCard != null && !isCollapsed && !groupUrl.isNullOrBlank()) {
                    RulesCard(
                        state = rulesCard,
                        onChoose = { onRulesChosen(groupUrl) },
                        onGroup = onRulesGroup,
                        onWhere = onRulesWhere?.let { open -> { open(groupUrl) } },
                        onOwn = onRulesOwn?.let { open -> { open(groupUrl) } },
                        onApply = onRulesApply
                    )
                    Text(
                        text = stringResource(Res.string.rules_or_one_server),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalPkPalette.current.textDim
                    )
                }

                if (rows.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        if (!isCollapsed && !groupUrl.isNullOrBlank()) {
                            val measurable = group.locations.filter { it.config?.let(canPing) == true }
                            val measuredPings = group.locations.mapNotNull { pingsState.pingFor(it.storageId) }
                            val selectedServer = group.locations
                                .firstOrNull { it.storageId == selectedLocationId }
                                ?.let { locationDisplayParts(it).second }
                            if (measurable.isNotEmpty()) PkRoomCard(
                                title = stringResource(Res.string.lowest_latency),
                                tag = stringResource(Res.string.lowest_tag_caps),
                                emoji = "⚡",
                                selected = lowestSelected,
                                connectedHere = lowestSelected && isConnected,
                                blocked = false,
                                seats = SeatDisplay.None,
                                freeText = null,
                                freeIsFull = false,
                                freeIsTight = false,
                                history = emptyList(),
                                pingMs = measuredPings.minOrNull(),
                                isMeasuring = isPinging,
                                isOffline = measurable.isNotEmpty() && measurable.all {
                                    pingsState.isOffline(it.storageId)
                                },
                                keyGone = false,
                                wire = if (lowestSelected && isConnected && !selectedServer.isNullOrBlank()) {
                                    stringResource(Res.string.lowest_connected_via_caps, selectedServer)
                                } else {
                                    stringResource(Res.string.lowest_fastest_caps)
                                },
                                // A list with rows to measure has a first one.
                                onClick = { onLowestSelected(groupUrl, group.locations.first().storageId) },
                                onMeasure = if (measurable.isNotEmpty()) ({ onMeasure(ids) }) else null
                            )
                        }
                        rows.forEach { location ->
                            BoardRoomCard(
                                location = location,
                                selected = !lowestSelected && location.storageId == selectedLocationId,
                                isConnected = isConnected,
                                pingsState = pingsState,
                                slots = olcrtcSlots[location.storageId],
                                history = occupancyHistory[location.storageId].orEmpty(),
                                keyGone = location.storageId in revokedKeys,
                                canPing = canPing,
                                pinned = location.storageId in model.pinnedIds,
                                onPinToggle = { onPinToggle(location.storageId) },
                                onClick = { onLocationSelected(location.storageId) },
                                // Never on a server whose list's host sent `hide-settings`
                                // (offersServerDetail):
                                // the editor shows its room and key and shares them.
                                onLongClick = if (location.offersServerDetail(showSettings)) {
                                    { onLocationSettingsClick(location.storageId) }
                                } else {
                                    null
                                },
                                onMeasure = { onMeasure(listOf(location.storageId)) },
                                onFullRoom = onFullRoom
                            )
                        }
                    }
                }
            }
        }

        if (model.noMatches) {
            NothingMatches(query = model.query, onShowAll = onShowAll)
        }

        if (model.customLocations.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                val customIds = model.customLocations.map { it.storageId }
                val isCustomPinging = pingsState is PingsState.Loading &&
                    pingsState.pendingLocationIds.any { it in customIds }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Set like the name of a list, which is what it stands beside.
                    Text(
                        text = stringResource(Res.string.custom_locations),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    if (model.customLocations.any { it.config?.let(canPing) == true }) {
                        LatencyButton(
                            isRunning = isCustomPinging,
                            onClick = { onMeasure(customIds) },
                            modifier = Modifier.offset(x = PK_GROUP_BUTTON_OVERHANG)
                        )
                    }
                }
                model.customLocations.forEach { location ->
                    BoardRoomCard(
                        location = location,
                        selected = location.storageId == selectedLocationId,
                        isConnected = isConnected,
                        pingsState = pingsState,
                        slots = olcrtcSlots[location.storageId],
                        history = occupancyHistory[location.storageId].orEmpty(),
                        keyGone = location.storageId in revokedKeys,
                        canPing = canPing,
                        pinned = location.storageId in model.pinnedIds,
                        onPinToggle = { onPinToggle(location.storageId) },
                        onClick = { onLocationSelected(location.storageId) },
                        // Behind the same gate as the rows above: without it the
                        // page this opens sends the person straight back, which
                        // looked like a crash. The bin removes the server.
                        onLongClick = if (location.offersServerDetail(showSettings)) {
                            { onLocationSettingsClick(location.storageId) }
                        } else {
                            null
                        },
                        onMeasure = { onMeasure(listOf(location.storageId)) },
                        // Shown, not hidden behind a long press: this row exists
                        // because the user typed it in, and until now the only way
                        // to take it back out was a gesture nothing announces and
                        // a settings screen the admin gate can hide entirely.
                        onDelete = { onDeleteLocationClick(location.storageId) },
                        onFullRoom = onFullRoom
                    )
                }
            }
        }

        if (showCustomLocation) {
            PkDashedAction(
                label = stringResource(Res.string.add_custom),
                icon = Icons.Outlined.Add,
                onClick = onAddLocationClick
            )
        }

        PkDashedAction(
            label = stringResource(Res.string.add_server_list),
            icon = Icons.Outlined.Add,
            onClick = onAddSubscriptionClick
        )
    }
    }
}

/** What stands where the rows would be when the search and the chip leave none. */
@Composable
private fun NothingMatches(query: String, onShowAll: () -> Unit) {
    val palette = LocalPkPalette.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = stringResource(Res.string.search_nothing, query.trim()),
            style = MaterialTheme.typography.bodyMedium,
            color = palette.textDim,
            textAlign = TextAlign.Center
        )
        PkDashedAction(
            label = stringResource(Res.string.search_show_all),
            icon = PkIcons.Search,
            onClick = onShowAll
        )
    }
}

/** The trash on a custom card: the row's own affordance, not a button on it. */
@Composable
private fun RemoveAffordance(label: String, onClick: () -> Unit) {
    val palette = LocalPkPalette.current
    PkTooltip(label) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = null,
                    indication = pkHighlight(CircleShape),
                    onClickLabel = label,
                    role = Role.Button,
                    onClick = onClick
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = PkIcons.Delete,
                contentDescription = label,
                tint = palette.textMuted,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
private fun BoardRoomCard(
    location: LocationItem,
    selected: Boolean,
    isConnected: Boolean,
    pingsState: PingsState,
    slots: OlcrtcSlots?,
    history: List<Float>,
    keyGone: Boolean,
    canPing: (LocationConfig) -> Boolean,
    pinned: Boolean,
    onPinToggle: () -> Unit,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    onMeasure: () -> Unit,
    onDelete: (() -> Unit)? = null,
    onFullRoom: () -> Unit = {}
) {
    val (emoji, name) = locationDisplayParts(location)
    // The one thing the app is certain of: it is connected, and to this location.
    val connectedHere = selected && isConnected
    val seats = seatDisplay(slots, mine = connectedHere)
    val config = location.config
    // A seller's caption stands where the protocol's name would; the server's
    // own page still says the protocol.
    val caption = config?.caption?.takeIf { it.isNotEmpty() }
    PkRoomCard(
        title = name,
        tag = transportTag(config).takeIf { caption == null },
        caption = caption,
        emoji = emoji,
        selected = selected,
        connectedHere = connectedHere,
        blocked = roomIsBlocked(slots, mine = connectedHere),
        seats = seats,
        freeText = seatFreeText(slots, boardWords()),
        freeIsFull = slots != null && slots.slots_free <= 0,
        freeIsTight = slots != null && slots.slots_free in 1..2,
        history = history,
        pingMs = pingsState.pingFor(location.storageId),
        isMeasuring = pingsState.isChecking(location.storageId),
        isOffline = pingsState.isOffline(location.storageId),
        keyGone = keyGone,
        notice = TransportMismatch.caption(config, location.metadata, stringResource(Res.string.mismatch_caption_caps))
            ?: serverNoteLine(config),
        wire = wireShape(config, boardWords()),
        pinned = pinned,
        onPinToggle = onPinToggle,
        onClick = onClick,
        onBlockedClick = onFullRoom,
        onLongClick = onLongClick,
        // No MEASURE where the platform says nothing can be measured — a button
        // whose only outcome is a snackbar explaining that it cannot work is
        // worse than no button.
        onMeasure = if (config?.let(canPing) == true) onMeasure else null,
        trailing = onDelete?.let { remove ->
            {
                // Flat, not a PkIconButton: the boxed variant belongs on the group
                // header, where it sits with three others on a line of its own. On
                // a card it read as a widget dropped into the name, between the
                // protocol tag and the latency column.
                RemoveAffordance(label = stringResource(Res.string.remove_named, name), onClick = remove)
            }
        }
    )
}

/** A leap year: the furthest end that is counted down to. */
private const val LONGEST_COUNTED_DAYS = 366L

/**
 * The whole days until a list's end, or null where there is no end to count to
 * and once it is past.
 *
 * No list is sold for more than a year at a time. A provider that means "never"
 * sends a date many years away, and it is not counted down to.
 */
internal fun planDaysLeft(expiresAtEpochMs: Long?, nowEpochMs: Long): Int? =
    expiresAtEpochMs
        ?.takeIf { it >= nowEpochMs }
        ?.let { (it - nowEpochMs) / DAY_MILLIS }
        ?.takeIf { it <= LONGEST_COUNTED_DAYS }
        ?.toInt()

/**
 * `ENDS IN 12 DAYS`, or just `TRAFFIC` where no end was reported.
 *
 * The date of `subscription-userinfo` is where the list ends. Whether its
 * allowance starts again then, no provider can say, so the bar does not.
 *
 * The word is "traffic" and not "plan" on purpose. The figure comes from the
 * list's own header and says how much of an allowance the provider reports;
 * "plan" reads as something bought, and App Review has twice taken a screen of
 * this row as evidence that the app unlocks a purchase made elsewhere
 * (Guideline 3.1.1).
 */
@Composable
private fun planLabel(expiresAtEpochMs: Long?, nowEpochMs: Long): String =
    when (val days = planDaysLeft(expiresAtEpochMs, nowEpochMs)) {
        null -> stringResource(Res.string.plan_traffic)
        0 -> stringResource(Res.string.plan_ends_today)
        else -> pluralStringResource(Res.plurals.plan_ends_in_days, days, days)
    }

/**
 * [PkSellerBlock] for what [renewalBlock] decided; nothing for null. The tone is
 * a tone of the palette, never a colour of the seller's. The button hands its
 * link to [onOpenUrl], the one the list's header buttons use.
 */
@Composable
private fun SellerBlockUnderList(block: RenewalBlock?, onOpenUrl: (String) -> Unit) {
    if (block == null) return
    val palette = LocalPkPalette.current
    val text = when (val kind = block.kind) {
        is RenewalKind.SellerText -> kind.text
        RenewalKind.Expired -> stringResource(Res.string.seller_expired)
        is RenewalKind.Expiring ->
            if (kind.days == 0) stringResource(Res.string.seller_expires_today)
            else pluralStringResource(Res.plurals.seller_expires_in_days, kind.days, kind.days)
    }
    val tone = when (block.tone) {
        SellerTone.Blue -> palette.link
        SellerTone.Green -> palette.success
        SellerTone.Red -> palette.danger
        SellerTone.Warning -> palette.warning
    }
    val button = block.button
    PkSellerBlock(
        text = text,
        tone = tone,
        buttonText = button?.let { it.text ?: stringResource(Res.string.seller_renew) },
        onButtonClick = button?.let { shown -> { onOpenUrl(shown.link) } }
    )
}

// ── the empty board ────────────────────────────────────────────────────────

/**
 * What a board with nothing on it offers.
 *
 * There is no row here that points at a purchase. It was removed rather than
 * hidden: App Review read the app as a front end for a paid plan, and a control
 * that only a flag stands between us and shipping is not an answer to that.
 * `RoomBoard`'s `showGetSubscription` stays as the guard against one being added
 * back, which is why it is still a parameter nothing reads.
 */
@Composable
private fun RelaySetupCard(
    onAddLocationClick: () -> Unit,
    onOpenUrl: (String) -> Unit,
    showCustomLocation: Boolean,
    canScanQr: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = LocalPkPalette.current
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // What to do, and nothing else: the person on this screen has no server
        // yet, and may never see a room with seats.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .border(1.dp, palette.hairline, RoundedCornerShape(16.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(Res.string.empty_board_title),
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(
                    if (canScanQr) Res.string.empty_board_body else Res.string.empty_board_body_no_qr
                ),
                style = MaterialTheme.typography.bodySmall,
                color = palette.textDim
            )
            // The guide's page on it, with pictures: who got here from a store
            // may not know what a server list is.
            val guideUrl = stringResource(Res.string.empty_board_guide_url)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .pkTvFocus()
                    .clickable(role = Role.Button) { onOpenUrl(guideUrl) }
                    .heightIn(min = 44.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = stringResource(Res.string.empty_board_guide),
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.link,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Icon(PkIcons.OpenInNew, contentDescription = null, tint = palette.link, modifier = Modifier.size(14.dp))
            }
        }

        // No "add a server list" affordance here: the action bar at the bottom of
        // this screen already is one, in lime, full width. Two of them a thumb
        // apart is one control too many, not a choice.
        if (showCustomLocation) {
            Spacer(Modifier.height(2.dp))
            PkDashedAction(
                label = stringResource(Res.string.add_custom),
                icon = Icons.Outlined.Add,
                onClick = onAddLocationClick
            )
        }
    }
}

// ── ping state readers ─────────────────────────────────────────────────────

internal fun PingsState.pingFor(locationId: String): Int? = when (this) {
    PingsState.Idle -> null
    is PingsState.Loading ->
        if (currentPings.containsKey(locationId)) currentPings[locationId]
        else lastPings?.get(locationId)
    is PingsState.Success -> pings[locationId]
    is PingsState.Error -> lastPings?.get(locationId)
}

internal fun PingsState.isChecking(locationId: String): Boolean =
    this is PingsState.Loading && locationId in pendingLocationIds

internal fun PingsState.isOffline(locationId: String): Boolean = when (this) {
    PingsState.Idle -> false
    is PingsState.Loading ->
        currentPings.containsKey(locationId) && currentPings[locationId] == null
    is PingsState.Success -> pings.containsKey(locationId) && pings[locationId] == null
    is PingsState.Error -> false
}

// ── naming and metadata ────────────────────────────────────────────────────

internal fun LocationItem.transportFilterOption(
    splitOlcrtcCarriers: Boolean,
    otherLabel: String = "Other"
): TransportFilterOption? {
    val config = config ?: return null
    val kind = config.transportKind()
    // A line of the external module is neither an olcRTC room the app carries
    // nor one to count among its carriers: it has a chip of its own, named by
    // what the server calls the line, right after olcRTC's.
    if (kind == TransportKind.Olcrtc && RustCarriers.external(config)) {
        val label = externalLineLabel(locationDisplayParts(this).second)
        return TransportFilterOption(
            key = "External:$label",
            label = label.ifEmpty { otherLabel },
            order = kind.ordinal + 1
        )
    }
    if (kind == TransportKind.Olcrtc && splitOlcrtcCarriers) {
        return TransportFilterOption(
            key = "${kind.name}:${config.transport}",
            label = "${kind.label()} · ${config.transportName()}",
            order = kind.ordinal
        )
    }
    return TransportFilterOption(key = kind.name, label = kind.label(), order = kind.ordinal)
}

/**
 * What a line is called after its country: `IT · Spare` is `Spare`. A name that
 * does not open with a country is the whole name; an empty name, or a country
 * alone, is empty, and the chip says "Other".
 */
internal fun externalLineLabel(name: String): String {
    val trimmed = name.trim()
    if (TransportGroup.leadingCodeOf(trimmed) == null) return trimmed
    return trimmed.substring(2).trimStart { it.isWhitespace() || it in "·-|/,:" }.trim()
}

/**
 * What a pin knows this row by: its list, how it is reached, and its name.
 *
 * The wire is the protocol and, for a room, the meeting service and the
 * transport inside the call: a list names one exit's rooms alike, one to a
 * service, and they are pinned one at a time.
 */
internal fun LocationItem.pin(): PinnedLocation {
    val config = config
    val wire = when {
        config == null -> ""
        config.transportKind() == TransportKind.Olcrtc -> "olcrtc:${config.bypassProvider}:${config.transport}"
        // Kept under the word it had before WebTunnel was a kind of its own, so
        // that a line pinned then is still pinned.
        config.transportKind() == TransportKind.WebTunnel -> TransportKind.Tls.name.lowercase()
        else -> config.transportKind().name.lowercase()
    }
    return PinnedLocation(
        subscriptionUrl = subscriptionUrl.orEmpty(),
        wire = wire,
        name = metadata?.name?.takeIf { it.isNotBlank() } ?: fullName
    ).normalized()
}

private fun LocationItem.subscriptionGroupKey(): String = listOfNotNull(
    metadata?.subscription?.name?.takeIf { it.isNotBlank() },
    subscriptionUrl?.trim()?.takeIf { it.isNotBlank() }
).joinToString("|").ifBlank { storageId }

internal fun LocationItem.subscriptionTitle(words: ListWords = ListWords()): String =
    listTitle(metadata?.subscription, subscriptionUrl, subscriptionOriginLink, words)

/** [LocationItem.subscriptionTitle] for a list whose host refused this device, which has no rows to ask. */
internal fun RefusedList.subscriptionTitle(words: ListWords = ListWords()): String =
    listTitle(subscription, subscriptionUrl, subscriptionOriginLink, words)

internal fun listTitle(
    subscription: SubscriptionMetadata?,
    subscriptionUrl: String?,
    originLink: String?,
    words: ListWords
): String {
    // Falling back to a literal labelled every unnamed server list identically, so
    // two of them read as the same heading twice. Identify by host instead —
    // except for an encrypted one, whose host is a thing its link was hiding, and
    // for one its seller hid (`hide-settings`): its host stays unsaid too. That
    // one is a plain "Server list": it is not "encrypted", which would be untrue.
    val encrypted = subscriptionUrl?.let { pkSubscriptionIsSecret(it, originLink) } == true
    val hiddenBySeller = !encrypted && subscription?.hideSettings == true
    val name = subscription?.name?.takeIf { it.isNotBlank() }
        ?: subscriptionUrl?.takeUnless { encrypted || hiddenBySeller }?.let { pkSubscriptionHost(it) }
        ?: if (encrypted) words.encryptedList else words.serverList

    return listOfNotNull(subscription?.icon?.takeIf { it.isNotBlank() }, name).joinToString(" ")
}

/**
 * What stands under a list whose host refused this device, where its rows
 * would be: the provider's own sentence ([announce]), or [ours] where it sent
 * none. Ours on the iPhone always, for the reason a provider's note is not
 * shown there: [providersOwnText] is false on it.
 */
internal fun refusalNote(announce: String?, ours: String, providersOwnText: Boolean = providerTextShown()): String =
    announce?.takeIf { it.isNotBlank() && providersOwnText } ?: ours

/**
 * The one line a server list gets under its name: what is left of the plan, when
 * it runs out, and how stale the list is.
 *
 * All of it comes from the provider's own response headers. It used to be two
 * lines *inside* the title's own column, which is why it truncated — four icon
 * buttons sat beside it and left it about half the width. Compacting it is the
 * other half of that fix: `Auto-update 12h` is gone because it is a setting
 * rather than a status and the Server lists screen states it, and the last
 * refresh became an age because "2h" is both shorter and the actual question.
 *
 * Pure, so it can be tested without a device clock or a platform formatter.
 */
internal fun subscriptionMetaLine(
    quota: String?,
    expiresAtEpochMs: Long?,
    lastRefreshAtEpochMs: Long?,
    nowEpochMs: Long,
    formatDate: (Long) -> String,
    words: ListWords = ListWords()
): String? = listOfNotNull(
    quota?.takeIf { it.isNotBlank() },
    // The year stays. "exp 09.09" reads as expired for a plan that runs to 2027,
    // and four characters are not worth a wrong answer.
    expiresAtEpochMs?.let { words.expires.fill(formatDate(it)) },
    lastRefreshAtEpochMs?.let { words.updated.fill(subscriptionAge(it, nowEpochMs, words)) }
).joinToString(" · ").takeIf { it.isNotBlank() }

/** `now` / `12m` / `2h` / `3d`. A device whose clock ran backwards reads as `now`. */
internal fun subscriptionAge(lastRefreshAtEpochMs: Long, nowEpochMs: Long, words: ListWords = ListWords()): String {
    val delta = (nowEpochMs - lastRefreshAtEpochMs).coerceAtLeast(0L)
    return when {
        delta < MINUTE_MILLIS -> words.now
        delta < HOUR_MILLIS -> words.minutes.fill(delta / MINUTE_MILLIS)
        delta < DAY_MILLIS -> words.hours.fill(delta / HOUR_MILLIS)
        else -> words.days.fill(delta / DAY_MILLIS)
    }
}

internal fun quotaText(used: String?, available: String?, words: ListWords = ListWords()): String? = when {
    // "6.3/300 GB" when both sides are in the same unit, "9.4 MB / 300 GB" when
    // they are not. Saying GB twice costs five characters on a line that has to
    // fit a phone, and says nothing the once did not.
    !used.isNullOrBlank() && !available.isNullOrBlank() -> compactQuota(used, available)
    !used.isNullOrBlank() -> words.used.fill(used)
    !available.isNullOrBlank() -> words.available.fill(available)
    else -> null
}

private fun compactQuota(used: String, available: String): String {
    val usedUnit = used.trim().substringAfterLast(' ', missingDelimiterValue = "")
    val availableUnit = available.trim().substringAfterLast(' ', missingDelimiterValue = "")
    if (usedUnit.isBlank() || !usedUnit.equals(availableUnit, ignoreCase = true)) {
        return "$used / $available"
    }
    return "${used.trim().substringBeforeLast(' ')}/${available.trim().substringBeforeLast(' ')} " +
        availableUnit
}

private const val MINUTE_MILLIS = 60_000L
private const val HOUR_MILLIS = 60 * MINUTE_MILLIS
private const val DAY_MILLIS = 24 * HOUR_MILLIS

/**
 * The words the server-list lines above are made of. English by default, which
 * keeps those helpers pure and testable; a screen passes [listWords], read from
 * string resources. A pattern's `%1$s` / `%1$d` is its one value.
 */
data class ListWords(
    val serverList: String = "Server list",
    val encryptedList: String = "Encrypted list",
    val used: String = "%1\$s used",
    val available: String = "%1\$s available",
    val expires: String = "exp %1\$s",
    val updated: String = "upd %1\$s",
    val now: String = "now",
    val minutes: String = "%1\$dm",
    val hours: String = "%1\$dh",
    val days: String = "%1\$dd"
)

/** [ListWords] in the user's language. */
@Composable
internal fun listWords(): ListWords = ListWords(
    serverList = stringResource(Res.string.sub_server_list),
    encryptedList = stringResource(Res.string.list_encrypted),
    used = stringResource(Res.string.quota_used),
    available = stringResource(Res.string.quota_available),
    expires = stringResource(Res.string.list_expires),
    updated = stringResource(Res.string.list_updated),
    now = stringResource(Res.string.age_now),
    minutes = stringResource(Res.string.age_minutes),
    hours = stringResource(Res.string.age_hours),
    days = stringResource(Res.string.age_days)
)
