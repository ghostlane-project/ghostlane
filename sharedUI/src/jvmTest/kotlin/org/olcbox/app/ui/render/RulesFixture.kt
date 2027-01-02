package org.olcbox.app.ui.render

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.datasource.ListGroupsKeepingTest
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.sets.ListGroupsKeeper
import org.olcbox.app.net.core.BuiltFrom
import org.olcbox.app.net.core.FlowKind
import org.olcbox.app.net.core.FlowState
import org.olcbox.app.net.core.GroupState
import org.olcbox.app.net.core.GroupsControl
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.MemberState
import org.olcbox.app.net.core.groupsLaunch
import org.olcbox.app.vpn.TrafficCounters
import org.olcbox.app.vpn.VpnManager
import org.olcbox.app.vpn.VpnStatus
import org.olcbox.app.util.nowMillis
import kotlin.io.encoding.Base64

/**
 * A Clash list with groups, read and kept by the app's own repository: the groups of the picture
 * the screens were drawn from, in English or Russian.
 */
internal class RulesFixture(
    val language: String = "en",
    /** More servers than the four of the picture, all of them members of the first group. */
    private val moreServers: Int = 0,
    /** More groups than the six of the picture. */
    private val moreGroups: Int = 0,
    /** The list also names a set, which nothing has downloaded yet. */
    private val withSet: Boolean = false,
    /** Other words for the names and sites below, by the ones written here. */
    private val reworded: Map<String, String> = emptyMap(),
    /** What the list calls itself. */
    private val listName: String? = null
) {
    private fun said(word: String) = reworded[word] ?: word

    private val ru = language == "ru"
    val germany = said(if (ru) "🇩🇪 Германия" else "🇩🇪 Germany")
    val finland = said(if (ru) "🇫🇮 Финляндия" else "🇫🇮 Finland")
    val netherlands = said(if (ru) "🇳🇱 Нидерланды" else "🇳🇱 Netherlands")
    val states = said(if (ru) "🇺🇸 США" else "🇺🇸 United States")
    val fastest = said(if (ru) "⚡ Самый быстрый" else "⚡ Fastest")
    val youtube = said("YouTube")
    val telegram = said("Telegram")
    val games = said(if (ru) "Игры" else "Games")
    val local = said(if (ru) "Российские сайты" else "Russian sites")
    val ads = said(if (ru) "Реклама" else "Ads")
    val rest = said(if (ru) "Всё остальное" else "Everything else")

    private val servers = listOf(finland, germany, netherlands, states) + List(moreServers) { "Server ${it + 1}" }

    private fun yaml(renamed: Map<String, String> = emptyMap()): String {
        fun q(name: String) = "\"${renamed[name] ?: name}\""
        val proxies = servers.mapIndexed { index, name ->
            "  - {name: ${q(name)}, type: trojan, server: s$index.example.com, port: 443, password: made-up}"
        }
        fun group(name: String, type: String, members: List<String>, extra: String = "") =
            "  - {name: ${q(name)}, type: $type, proxies: [${members.joinToString { if (it == "DIRECT" || it == "REJECT") it else q(it) }}]$extra}"
        val all = servers
        val groups = listOf(
            group(youtube, "select", listOf(germany, fastest) + (all - germany) + "DIRECT"),
            group(telegram, "select", listOf(netherlands, germany, finland)),
            group(games, "url-test", listOf(finland, germany)),
            group(local, "select", listOf("DIRECT", germany)),
            group(ads, "select", listOf("REJECT", "DIRECT")),
            group(rest, "fallback", listOf(finland, germany, netherlands)),
            group(fastest, "url-test", listOf(finland, germany, netherlands, states), ", hidden: true")
        ) + List(moreGroups) { group("Group ${it + 1}", "select", listOf(germany, finland)) }
        val providers = if (!withSet) "" else "\nrule-providers:\n  blocked: {type: http, behavior: domain, " +
            "format: text, url: \"https://sets.example.org/blocked.txt\", interval: 86400}"
        return "proxies:\n" + proxies.joinToString("\n") + "\nproxy-groups:\n" + groups.joinToString("\n") + providers +
            "\nrules:\n  - DOMAIN,${said("direct.example.com")},DIRECT\n" +
            (if (withSet) "  - RULE-SET,blocked,${youtube}\n" else "") +
            "  - DOMAIN-SUFFIX,${said("youtube.com")},${youtube}\n  - DOMAIN-SUFFIX,${said("googlevideo.com")},${youtube}\n" +
            "  - DOMAIN-SUFFIX,${said("telegram.org")},$telegram\n  - DOMAIN-KEYWORD,banner,${ads}\n  - MATCH,${rest}\n"
    }

    var answer = yaml()
        private set

    /** What a session started now would be written from. */
    fun builtNow(): BuiltFrom = runBlocking { repository.groupsLaunch(repository.getBundle())!!.built }

    /** The list as its host serves it next: its servers, with no group and no rule. */
    fun dropGroups() {
        answer = answer.substringBefore("proxy-groups:")
    }

    /** The list as its host serves it next: the server [from] under another name. */
    fun rename(from: String, to: String) {
        answer = yaml(mapOf(from to to))
    }

    /** The list as its host serves it next: the server at [from] behind another address. */
    fun move(from: String, to: String) {
        check(from in answer)
        answer = answer.replace(from, to)
    }

    val source = Memory(
        LocationBundleV4(
            settings = SubscriptionSettings(autoUpdate = false),
            onboardingSeenAt = 1L,
            vpnDisclosureAcceptedAt = 1L
        )
    )
    val address = "https://lists.example.org/rules"
    private val disk = ListGroupsKeepingTest.Disk()

    private class Identity : DeviceIdentityProvider {
        override suspend fun hwid(): String = "0123456789abcdef"
    }

    val repository = LocationsRepositoryImpl(
        dataSource = source,
        httpClient = HttpClient(MockEngine { respond(answer, headers = listName?.let { headersOf("profile-title", "base64:" + Base64.encode(it.encodeToByteArray())) } ?: headersOf()) }),
        deviceIdentityProvider = Identity(),
        listGroups = ListGroupsKeeper(disk, Dispatchers.Unconfined)
    )

    init {
        runBlocking { check(repository.importText(address)) { "the fixture's list was not read" } }
    }

    val control = FakeControl(running()).also { it.flows.value = flowing() }

    /** What goes where while the picture is taken. */
    fun flowing(): List<FlowState> {
        fun flow(
            id: Long, site: String, group: String?, server: String?, received: Long,
            rule: Int? = null, kind: FlowKind = FlowKind.SERVER, program: String? = null
        ) = FlowState(id, site, 443, "tcp", rule, group, server, program, 1_000, received, false, kind)
        return listOf(
            flow(1, "api.bank.example", null, "DIRECT", 84_000, kind = FlowKind.DIRECT),
            flow(2, "banner.ads.example", ads, "REJECT", 0, rule = 3, kind = FlowKind.BLOCKED),
            flow(3, "direct.example.com", null, "DIRECT", 2_400_000, rule = 0, kind = FlowKind.DIRECT),
            flow(4, "web.telegram.org", telegram, netherlands, 640_000, rule = 2, program = "Telegram"),
            flow(5, "news.example.net", rest, finland, 310_000),
            flow(6, "rr3---sn-4g5e6nsz.googlevideo.com", youtube, germany, 48_500_000, rule = 1),
            flow(7, "www.youtube.com", youtube, germany, 3_100_000, rule = 1)
        )
    }

    /** The groups as a running session tells them. */
    fun running(): List<GroupState> {
        val delays = mapOf(finland to 38, germany to 43, netherlands to 51, states to 142)
        fun of(name: String, kind: GroupKind, current: String, server: String, vararg members: String, hidden: Boolean = false) =
            GroupState(name, kind, hidden, null, current, server, members.map { MemberState(it, delays[it], false) })
        return listOf(
            of(youtube, GroupKind.SELECT, germany, germany, germany, fastest, finland, netherlands, states, "DIRECT"),
            of(telegram, GroupKind.SELECT, netherlands, netherlands, netherlands, germany, finland),
            of(games, GroupKind.FASTEST, finland, finland, finland, germany),
            of(local, GroupKind.SELECT, "DIRECT", "DIRECT", "DIRECT", germany),
            of(ads, GroupKind.SELECT, "REJECT", "REJECT", "REJECT", "DIRECT"),
            of(rest, GroupKind.FIRST_ALIVE, finland, finland, finland, germany, netherlands),
            of(fastest, GroupKind.FASTEST, finland, finland, finland, germany, netherlands, states, hidden = true)
        )
    }
}

/** A session's groups as a test sets them. */
internal class FakeControl(initial: List<GroupState>) : GroupsControl {
    val state = MutableStateFlow(initial)
    val chosen = mutableListOf<Pair<String, String?>>()
    val tested = mutableListOf<String>()

    /** What a measure waits for; completed already, unless a test holds it. */
    var measured = CompletableDeferred(Unit)

    override fun groups(): Flow<List<GroupState>> = state.filterNotNull()
    val flows = MutableStateFlow<List<FlowState>>(emptyList())

    /** How many times somebody started asking for the connections. */
    var askedForConnections = 0
        private set

    override fun connections(): Flow<List<FlowState>> = flows.onStart { askedForConnections++ }
    override var built = BuiltFrom.UNKNOWN
    override var missing: Set<String> = emptySet()
    override var byServices = false

    /** What [choose] answers: false is a session written before the list had what was chosen. */
    var takes = true

    override suspend fun choose(group: String, member: String?): Boolean {
        chosen += group to member
        if (!takes) return false
        if (member != null) state.update { all -> all.map { if (it.name == group) it.copy(member = member) else it } }
        return true
    }
    override suspend fun test(group: String) {
        tested += group
        measured.await()
    }

    /** The rules the session was given while it ran, and whether its core takes them. */
    val taken = mutableListOf<GroupsLaunch>()
    var takesRules = false

    override suspend fun take(launch: GroupsLaunch): Boolean {
        if (!takesRules) return false
        taken += launch
        built = launch.built
        return true
    }
    override suspend fun close(connection: Long) = Unit

    /** [server] stops answering, in every group that asks it. */
    fun silence(server: String) = state.update { all ->
        all.map { group ->
            group.copy(members = group.members.map { if (it.name == server) MemberState(server, null, true) else it })
        }
    }
}

/** A tunnel that takes groups: up or down as a test says, with the control it is given. */
internal class RulesTunnel(
    up: Boolean,
    control: GroupsControl? = null,
    override val takesGroups: Boolean = true
) : VpnManager {
    var starts = 0
        private set

    override val logs: StateFlow<List<String>> = MutableStateFlow(emptyList())
    override val status = MutableStateFlow(if (up) VpnStatus.Connected else VpnStatus.Disconnected)
    override val isConnected: StateFlow<Boolean> = MutableStateFlow(up)
    override val connectedSince = MutableStateFlow(if (up) nowMillis() - (6 * 3600 + 51 * 60 + 24) * 1_000L else null)
    override val groupsControl = MutableStateFlow(control)
    override val adopted = MutableSharedFlow<Unit>(replay = 1)
    override val countsTraffic: Boolean get() = true
    override suspend fun readTraffic() = traffic()
    override fun needsPermission(): Boolean = false
    /** What a start does to the session, where a test says. */
    var onStart: () -> Unit = {}

    /** What the session has carried so far. */
    var traffic: () -> TrafficCounters = { TrafficCounters(2_600_000_000L, 516_000_000L) }

    override fun startVpn() {
        starts++
        onStart()
    }
    override fun stopVpn() {}
    override suspend fun ping(locationConfig: LocationConfig): Long? = null
    override suspend fun checkConnection(locationConfig: LocationConfig): Long? = null
}
