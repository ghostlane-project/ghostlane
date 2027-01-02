package org.olcbox.app.ui.render

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.olcbox.app.data.datasource.ListGroupsKeepingTest
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.data.model.ServicesChoice
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.data.sets.ListGroupsKeeper
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.core.FlowKind
import org.olcbox.app.net.core.FlowState
import org.olcbox.app.net.core.GroupState
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.GroupsSession
import org.olcbox.app.net.core.MemberState
import org.olcbox.app.net.core.linesForServices
import org.olcbox.app.net.core.groupsLaunch
import org.olcbox.app.net.services.ServiceLines
import org.olcbox.app.ui.features.home.services.ServiceRow
import org.olcbox.app.ui.features.home.services.ServicesCardState
import org.olcbox.app.ui.features.home.services.ServicesSheetsHost
import org.olcbox.app.ui.features.home.services.ServicesView
import org.olcbox.app.ui.features.home.services.WayNow

/**
 * An ordinary list of links with no group in it, and a person who sends each service by a country of
 * its own: what the screens of the services are drawn from.
 */
internal class ServicesFixture(
    val routes: ServiceRoutes = ServicesFixture.routes,
    private val mode: RoutingMode = RoutingMode.BypassRussia,
    private val servers: List<Server> = SERVERS,
    /** What the list calls the place of this code. */
    private val named: (String) -> String = PLACES::getValue,
    /** What of the list's is in the person's language. */
    listName: String? = null
) {
    /**
     * One server: the country, the kind of line its name says, and how long it answers in, null for one that
     * does not; and with [through] what its name says of a server on the way.
     */
    class Server(val code: String, val kind: String?, val delayMs: Int?, val through: String? = null)

    private fun nameOf(server: Server) =
        (server.through?.let { "$it → " } ?: "") + named(server.code) + (server.kind?.let { " · $it" } ?: "")
    private fun name(code: String, kind: String?) = nameOf(servers.first { it.code == code && it.kind == kind && it.through == null })
    private val delays: Map<String, Int?> = servers.associate { nameOf(it) to it.delayMs }

    private class Identity : DeviceIdentityProvider {
        override suspend fun hwid(): String = "0123456789abcdef"
    }

    private val links = listOfNotNull(listName?.let { "#profile-title: $it" })
        .plus(servers.mapIndexed { at, server -> link("s$at.example.com", nameOf(server)) }).joinToString("\n")

    val source = Memory(
        LocationBundleV4(
            settings = SubscriptionSettings(autoUpdate = false, services = routes),
            onboardingSeenAt = 1L,
            vpnDisclosureAcceptedAt = 1L
        )
    )
    val repository = LocationsRepositoryImpl(
        dataSource = source,
        httpClient = HttpClient(MockEngine { respond(links) }),
        deviceIdentityProvider = Identity(),
        listGroups = ListGroupsKeeper(ListGroupsKeepingTest.Disk(), Dispatchers.Unconfined)
    )

    init {
        runBlocking {
            check(repository.importText("https://lists.example.org/mine")) { "the fixture's list was not read" }
            repository.saveRoutingSettings(RoutingSettings(mode = mode))
        }
    }

    fun launch(): GroupsLaunch = runBlocking { repository.groupsLaunch(repository.getBundle())!! }

    /** A session by the services as they are stored, each group where the core would have it. */
    fun control(): FakeControl {
        val launch = launch()
        return FakeControl(states(launch)).also {
            it.built = launch.built
            it.takesRules = true
            it.flows.value = flowing()
        }
    }

    /** The groups of [launch] after everybody was asked. */
    fun states(launch: GroupsLaunch): List<GroupState> {
        val groups = launch.groups.groups.associateBy { it.name }
        class End(val server: String?, val delayMs: Int?)
        val ends = HashMap<String, End>()
        fun end(name: String): End = ends.getOrPut(name) {
            val group = groups[name] ?: return@getOrPut End(name, if (name == "DIRECT") 0 else delays[name])
            val members = group.members.map { end(it.name) }
            when (group.kind) {
                GroupKind.SELECT -> end(launch.choices[name] ?: group.first)
                GroupKind.FASTEST -> members.minBy { it.delayMs ?: Int.MAX_VALUE }
                else -> members.firstOrNull { it.delayMs != null } ?: members.first()
            }
        }
        return launch.groups.groups.map { group ->
            val chosen = when (group.kind) {
                GroupKind.SELECT -> launch.choices[group.name] ?: group.first
                GroupKind.FASTEST -> group.members.minBy { end(it.name).delayMs ?: Int.MAX_VALUE }.name
                else -> (group.members.firstOrNull { end(it.name).delayMs != null } ?: group.members.first()).name
            }
            GroupState(
                group.name, group.kind, hidden = true, icon = null, member = chosen, server = end(chosen).server,
                members = group.members.map { member -> end(member.name).let { MemberState(member.name, it.delayMs, it.delayMs == null) } }
            )
        }
    }

    /** The servers as the card knows them. */
    val lines: ServiceLines by lazy { runBlocking { linesForServices(repository.getBundle()) } }

    val choice = ServicesChoice(routes, mode)

    /** What the card and the sheets are drawn from, over a running session or with none. */
    fun view(running: Boolean = true) = ServicesView(choice, lines, states(launch()).takeIf { running })

    /** The sheets with nothing behind a press. */
    fun host(running: Boolean = true) = ServicesSheetsHost(
        view(running), { if (it == null) choice.routes.restWay else choice.wayOf(it) }, recent = listOf("news.example", "forum.example"),
        onSheet = {}, onWay = { _, _ -> }, onKind = { _, _ -> }, onMeasure = {}
    )

    /** What goes where while the picture is taken: sites of the services and of nobody, and one of the country the mode sends directly. */
    fun flowing(): List<FlowState> {
        val home = mode.region?.let { "bank.example.$it" }
        var id = 0L
        fun flow(site: String, said: String?, server: String, received: Long, kind: FlowKind = FlowKind.SERVER) =
            FlowState(++id, site, 443, "tcp", null, null, server, null, 1_000, received, false, kind, said)
        fun service(id: String) = Routed.Service(id).key
        return listOfNotNull(
            flow("en.wikipedia.org", null, name("FI", "Hysteria2"), 1_800_000),
            flow("github.com", null, name("FI", "Hysteria2"), 2_200_000),
            home?.let { flow(it, GroupsSession.RULES_OF_THE_MODE, "DIRECT", 6_400_000, FlowKind.DIRECT) },
            flow("web.telegram.org", service("telegram"), name("DE", "TUIC"), 18_000_000),
            flow("claude.ai", service("claude"), name("NL", "TUIC"), 3_100_000),
            flow("rr3---sn-4g5e6nsz.googlevideo.com", service("youtube"), name("FI", "Hysteria2"), 214_000_000)
        )
    }

    companion object {
        /** The card as it stands before anybody has turned it on. */
        val OFF = ServicesCardState(on = false, rows = emptyList(), rest = ServiceRow(null, ServiceWay.Fastest, WayNow()))

        val youtube = Routed.Service("youtube")
        val claude = Routed.Service("claude")
        val telegram = Routed.Service("telegram")
        val netflix = Routed.Service("netflix")

        val routes = ServiceRoutes(on = true, rest = ServiceWay.Fastest.key)
            .with(youtube, ServiceWay.Country("FI", TransportKind.Hysteria2))
            .with(claude, ServiceWay.Country("NL", TransportKind.Tuic))
            .with(telegram, ServiceWay.Country("DE"))
            .with(netflix, ServiceWay.Country("US"))

        val PLACES = mapOf(
            "FI" to "FI Helsinki", "NL" to "NL Amsterdam", "DE" to "DE Frankfurt", "SE" to "SE Stockholm", "FR" to "FR Paris",
            "GB" to "GB London", "PL" to "PL Warsaw", "US" to "US New York", "ES" to "ES Madrid"
        )

        val SERVERS = listOf(
            Server("FI", null, 58), Server("FI", "Hysteria2", 41), Server("NL", null, 62), Server("NL", "TUIC", 49),
            Server("DE", null, 66), Server("DE", "TUIC", 52), Server("SE", null, 47), Server("FR", null, 71),
            Server("GB", "Hysteria2", 78), Server("PL", null, 55), Server("US", null, null), Server("US", "Hysteria2", null)
        )

        /** A second road to three of the countries. */
        val THROUGH = listOf(
            Server("FI", null, 69, "🇷🇺 Moscow"), Server("FI", "Hysteria2", 63, "🇷🇺 Moscow"),
            Server("NL", "TUIC", 74, "🇷🇺 Moscow"), Server("DE", null, 81, "🇷🇺 Moscow")
        )
        val TWO_ROADS = SERVERS + THROUGH

        /** For a picture of how it is when all is well: every country answers, and every line says itself in one line. */
        val pictured = routes.with(netflix, ServiceWay.Country("US", TransportKind.Hysteria2))
        val ALL_WELL = SERVERS.map { if (it.code == "US") Server(it.code, it.kind, if (it.kind == null) 138 else 117) else it }

        private fun link(host: String, name: String): String {
            val said = name.replace(" ", "%20").replace("·", "%C2%B7")
            val id = "11111111-2222-3333-4444-555555555555"
            return when {
                "Hysteria2" in name -> "hysteria2://made-up@$host:443?sni=a.example.com#$said"
                "TUIC" in name -> "tuic://$id:made-up@$host:443?sni=a.example.com&alpn=h3#$said"
                else -> "trojan://made-up@$host:443?sni=a.example.com#$said"
            }
        }
    }
}
