package org.olcbox.app.ui.features.home.rules

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.repository.LocationsRepository
import org.olcbox.app.net.LinkParser
import org.olcbox.app.net.ListAddress
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.core.FlowState
import org.olcbox.app.net.core.GroupState
import org.olcbox.app.net.core.GroupsControl
import org.olcbox.app.net.transportKind
import org.olcbox.app.vpn.VpnManager

/** What the home screen's model holds of the lists that have groups of their own. */
class HomeRules(
    private val scope: CoroutineScope,
    private val vpnManager: VpnManager,
    private val repository: LocationsRepository
) {
    /** What the running session is asked and steered by; null while there is none. */
    val control: StateFlow<GroupsControl?> get() = vpnManager.groupsControl

    private val _lists = MutableStateFlow<Map<String, RulesList>?>(null)
    /**
     * By the list's address; null until they have been read. Empty where no list has groups, or no
     * session can go by rules, so that nothing offers it there.
     */
    val lists: StateFlow<Map<String, RulesList>?> = _lists.asStateFlow()

    private val _live = MutableStateFlow<List<GroupState>?>(null)
    /** The running session's groups; null while there is none to ask. */
    val live: StateFlow<List<GroupState>?> = _live.asStateFlow()

    private val _hasNetwork = MutableStateFlow(true)
    /** Whether the device has a network, as the running session says with [live]. */
    val hasNetwork: StateFlow<Boolean> = _hasNetwork.asStateFlow()

    private val _connections = MutableStateFlow<List<FlowState>?>(null)
    /** The running session's connections, the ended among them; null while there is none to ask. */
    val connections: StateFlow<List<FlowState>?> = _connections.asStateFlow()

    private val _open = MutableStateFlow<Int?>(null)
    /**
     * How many of [connections] are open. A flow of its own: each of them counts its bytes, so the list
     * is another every second, and a screen that only says their number would be drawn again with it.
     */
    val open: StateFlow<Int?> = _open.asStateFlow()

    private val _sites = MutableStateFlow<List<SiteRow>>(emptyList())
    /** [connections] gathered by site, for as long as the session is the same one. */
    val sites: StateFlow<List<SiteRow>> = _sites.asStateFlow()

    private var logOf: GroupsControl? = null
    private var log = SiteLog()
    private val gathering = Mutex()

    private val _testing = MutableStateFlow<Set<String>>(emptySet())
    /** The groups whose members are being asked, by name. */
    val testing: StateFlow<Set<String>> = _testing.asStateFlow()

    /** Reads again which lists have groups: whenever the stored lists change. */
    suspend fun load() {
        if (!vpnManager.takesGroups) {
            _lists.value = emptyMap()
            return
        }
        val bundle = repository.getBundle()
        val found = LinkedHashMap<String, RulesList>()
        for (url in bundle.locations.mapNotNull { it.subscriptionUrl?.trim()?.takeIf(String::isNotEmpty) }.distinct()) {
            val address = ListAddress.of(url).address
            if (address in found) continue
            val groups = repository.getListGroups(url)?.takeIf { it.groups.isNotEmpty() } ?: continue
            found[address] = RulesList(address, groups, lines(bundle, address))
        }
        _lists.value = found
    }

    /** The servers of the list that can be members, as `groupsLaunch` takes them. */
    private fun lines(bundle: LocationBundleV4, address: String): Map<String, String> {
        val lines = LinkedHashMap<String, String>()
        for (entry in bundle.locations) {
            val url = entry.subscriptionUrl?.trim() ?: continue
            if (ListAddress.of(url).address != address) continue
            val name = entry.listName ?: continue
            if (entry.kind == LocationKind.Olcrtc || entry.rawLink?.let(LinkParser::parse) == null) continue
            lines[name] = entry.location.transportKind().label()
        }
        return lines
    }

    /**
     * Follows the running session for as long as it is collected: the core is
     * asked once a second meanwhile and never else, so the screen collects this
     * only while somebody looks at it.
     */
    suspend fun watch() {
        vpnManager.groupsControl.collectLatest { control ->
            _live.value = null
            _hasNetwork.value = true
            control?.groups()?.collect {
                _hasNetwork.value = control.hasNetwork
                _live.value = it
            }
        }
    }

    /** As [watch], for the connections: the card's count and the page of what goes where. */
    suspend fun watchConnections() {
        vpnManager.groupsControl.collectLatest { control ->
            // Only another session's list starts again: one that is looked at again keeps its rows.
            if (control !== logOf || control == null) {
                logOf = control
                log = SiteLog()
                _connections.value = null
                _open.value = null
                _sites.value = emptyList()
            }
            control?.connections()?.collect {
                _connections.value = it
                _open.value = it.count { flow -> !flow.ended }
                // Hundreds of connections gone through every second, and not where the screen is drawn.
                _sites.value = gathering.withLock { withContext(Dispatchers.Default) { log.take(it) } }
            }
        }
    }

    /** Asks every member of [group] whether it answers; the answers arrive through [watch]. */
    fun test(group: String) = test(listOf(group))

    /** As [test] of one: a few of [groups] at a time, for each opens connections of its own. */
    fun test(groups: List<String>) {
        val control = vpnManager.groupsControl.value ?: return
        val asked = groups - _testing.value
        _testing.update { it + asked }
        val turn = Semaphore(AT_ONCE)
        for (group in asked) scope.launch {
            try {
                turn.withPermit { control.test(group) }
            } finally {
                _testing.update { it - group }
            }
        }
    }

    private companion object {
        const val AT_ONCE = 3
    }
}
