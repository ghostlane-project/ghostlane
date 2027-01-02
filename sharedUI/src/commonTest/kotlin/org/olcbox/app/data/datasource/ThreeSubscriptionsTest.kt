package org.olcbox.app.data.datasource

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.olcbox.app.data.identity.DeviceIdentityProvider
import org.olcbox.app.data.model.GroupCheck
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.sets.ListGroupsKeeper
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A config as people put one together by hand: their own rules and groups, one server of their own and
 * the addresses of three subscriptions, each of which comes in a form of its own.
 */
class ThreeSubscriptionsTest {
    private class Source : LocationsDataSource {
        var stored: LocationBundleV4? = null
        override suspend fun loadLocationBundle(): LocationBundleV4? = stored
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) { stored = bundle }
        override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
        override suspend fun loadLegacyActiveLocationId(): String? = null
    }

    private class Identity : DeviceIdentityProvider {
        override suspend fun hwid(): String = "0123456789abcdef"
    }

    private val address = "https://git.example.org/me/config/raw/main/clash.yaml"
    private val home = "https://home.example.com/api/v1/client/subscribe?token=6f1d0c9a7b3e4d52"
    private val work = "https://work.example.net/sub/9b8a7c6d5e4f3a21"
    private val spare = "https://spare.example.org/s/c0ffee00c0ffee00"

    private val config = """
        |# The rules are mine, the servers come from three subscriptions.
        |mixed-port: 7890
        |allow-lan: false
        |mode: rule
        |log-level: warning
        |ipv6: false
        |tcp-concurrent: true
        |profile:
        |  store-selected: true
        |dns:
        |  enable: true
        |  enhanced-mode: fake-ip
        |  fake-ip-range: 198.18.0.1/16
        |  nameserver:
        |    - https://dns.example.org/dns-query
        |
        |x-subscription: &subscription
        |  type: http
        |  interval: 43200
        |  health-check:
        |    enable: true
        |    url: https://check.example.com/generate_204
        |    interval: 300
        |  exclude-filter: "(?i)traffic|expire|website|剩余|到期"
        |
        |proxy-providers:
        |  🏠 Home:
        |    <<: *subscription
        |    url: "$home"
        |    path: ./providers/home.yaml
        |  Work:
        |    <<: *subscription
        |    url: "$work"
        |    path: ./providers/work.yaml
        |    override:
        |      additional-prefix: "W "
        |      udp: true
        |  Spare:
        |    <<: *subscription
        |    interval: 86400
        |    url: "$spare"
        |    path: ./providers/spare.yaml
        |    filter: "(?i)germany|netherlands"
        |
        |proxies:
        |  - name: My server
        |    type: vless
        |    server: me.example.org
        |    port: 443
        |    uuid: 55555555-5555-5555-5555-555555555555
        |    flow: xtls-rprx-vision
        |    tls: true
        |    servername: www.example.org
        |    client-fingerprint: chrome
        |    reality-opts:
        |      public-key: xyzAB0123456789abcdefghijklmnopqrstuvwxyzAB
        |      short-id: "0123abcd"
        |
        |x-land: &land
        |  type: url-test
        |  include-all-providers: true
        |  tolerance: 50
        |
        |proxy-groups:
        |  - name: Proxy
        |    type: select
        |    proxies: [Auto, Germany, Netherlands, Finland, By hand, My server]
        |  - name: Video
        |    type: select
        |    proxies: [Netherlands, Germany, Proxy]
        |  - name: Office
        |    type: fallback
        |    use: [Work]
        |  - {name: Auto, <<: *land}
        |  - {name: Germany, <<: *land, filter: "(?i)🇩🇪|germany"}
        |  - {name: Netherlands, <<: *land, filter: "(?i)🇳🇱|netherlands"}
        |  - {name: Finland, <<: *land, filter: "(?i)🇫🇮|finland"}
        |  - name: By hand
        |    type: select
        |    include-all: true
        |
        |rules:
        |  - GEOIP,LAN,DIRECT,no-resolve
        |  - DOMAIN-SUFFIX,corp.example.net,Office
        |  - DOMAIN-SUFFIX,video.example,Video
        |  - DOMAIN-SUFFIX,bank.example,DIRECT
        |  - DOMAIN-KEYWORD,tracker,REJECT
        |  - MATCH,Proxy
    """.trimMargin()

    /** A whole config, as a panel gives to what calls itself Clash, with a line that tells of the traffic. */
    private val homeAnswer = """
        |port: 7890
        |proxies:
        |  - {name: "Traffic left: 41.5 GB", type: ss, server: info.example.com, port: 1, cipher: aes-128-gcm, password: made-up}
        |  - {name: "🇩🇪 Germany", type: trojan, server: de.home.example.com, port: 443, password: made-up, sni: de.home.example.com}
        |  - name: "🇩🇪 Germany · Hysteria2"
        |    type: hysteria2
        |    server: de.home.example.com
        |    port: 8443
        |    password: made-up
        |    sni: de.home.example.com
        |  - {name: "🇳🇱 Netherlands", type: trojan, server: nl.home.example.com, port: 443, password: made-up}
        |proxy-groups:
        |  - {name: Home, type: select, proxies: ["🇩🇪 Germany", "🇳🇱 Netherlands"]}
        |rules:
        |  - MATCH,Home
    """.trimMargin()

    private val workAnswer = Base64.Default.encode(
        """
            |trojan://made-up@nl.work.example.net:443?sni=nl.work.example.net#%F0%9F%87%B3%F0%9F%87%B1%20Netherlands
            |vless://55555555-5555-5555-5555-555555555555@fi.work.example.net:443?security=tls&type=ws&path=%2Fa#%F0%9F%87%AB%F0%9F%87%AE%20Finland
            |ss://YWVzLTEyOC1nY206bWFkZS11cA@info.work.example.net:1#Expire%3A%202027-05-01
        """.trimMargin().encodeToByteArray()
    )

    private val spareAnswer = """
        |trojan://made-up@de.spare.example.org:443#%F0%9F%87%A9%F0%9F%87%AA%20Germany
        |hysteria2://made-up@nl.spare.example.org:443#Netherlands%202
        |trojan://made-up@us.spare.example.org:443#United%20States
    """.trimMargin()

    private val web = mutableMapOf(address to config, home to homeAnswer, work to workAnswer, spare to spareAnswer)
    private val asked = mutableListOf<String>()
    private val log = mutableListOf<String>()
    private val source = Source()
    private val repo = LocationsRepositoryImpl(
        source,
        HttpClient(
            MockEngine { request ->
                asked += request.url.toString()
                web[request.url.toString()]?.let { respond(it) } ?: respondError(HttpStatusCode.ServiceUnavailable)
            }
        ),
        deviceIdentityProvider = Identity(),
        listGroups = ListGroupsKeeper(ListGroupsKeepingTest.Disk(), Dispatchers.Unconfined),
        log = { log += it }
    )

    private val ofHome = listOf("🇩🇪 Germany", "🇩🇪 Germany · Hysteria2", "🇳🇱 Netherlands")
    private val ofWork = listOf("W 🇳🇱 Netherlands", "W 🇫🇮 Finland")
    private val ofSpare = listOf("🇩🇪 Germany (Spare)", "Netherlands 2")

    private fun names() = source.stored!!.locations.map { it.listName }
    private suspend fun groups(): ListGroups = assertNotNull(repo.getListGroups(address))
    private fun ListGroups.members(name: String) = group(name)!!.members.map { it.name }

    @Test fun itWorksAsItDoesInClash() = runTest {
        assertTrue(repo.importText(address))
        assertEquals(address, asked.first())
        assertEquals(listOf(home, spare, work).sorted(), asked.drop(1).sorted())
        assertEquals(listOf("My server") + ofHome + ofWork + ofSpare, names())
        assertEquals(emptyList(), log)

        val groups = groups()
        assertEquals(listOf("Proxy", "Video", "Office", "Auto", "Germany", "Netherlands", "Finland", "By hand"), groups.groups.map { it.name })
        assertEquals(listOf("Auto", "Germany", "Netherlands", "Finland", "By hand", "My server"), groups.members("Proxy"))
        assertEquals(ofWork, groups.members("Office"))
        // By the names of the lists: a letter sorts before a picture.
        assertEquals(ofSpare + ofWork + ofHome, groups.members("Auto"))
        assertEquals(listOf("🇩🇪 Germany (Spare)", "🇩🇪 Germany", "🇩🇪 Germany · Hysteria2"), groups.members("Germany"))
        assertEquals(listOf("Netherlands 2", "W 🇳🇱 Netherlands", "🇳🇱 Netherlands"), groups.members("Netherlands"))
        assertEquals(listOf("W 🇫🇮 Finland"), groups.members("Finland"))
        assertEquals(listOf("My server") + ofSpare + ofWork + ofHome, groups.members("By hand"))
        assertEquals(GroupKind.FASTEST, groups.group("Auto")!!.kind)
        assertEquals(GroupCheck(url = "https://check.example.com/generate_204", interval = 300, tolerance = 50), groups.group("Auto")!!.check)
        assertEquals(listOf("DIRECT", "Office", "Video", "DIRECT", "REJECT"), groups.rules.map { it.to.name })
        assertEquals(GroupTarget.Group("Proxy"), groups.rest)
        assertEquals(emptyMap(), groups.leftOut)
        assertSound(groups, names().filterNotNull().toSet())
        // Twice a day, as the config asks for its lists.
        assertEquals(setOf<Int?>(12), source.stored!!.locations.map { it.metadata?.subscription?.updateIntervalHours }.toSet())
    }

    @Test fun oneOfThemDownChangesNothing() = runTest {
        repo.importText(address)
        val before = source.stored!!.locations.map { it.storageId to it.listName }
        val groups = groups()
        for (silent in listOf(home, work, spare)) {
            val body = web.remove(silent)!!
            log.clear()
            assertEquals(1, repo.refreshSubscription(address).updatedCount)
            assertEquals(before, source.stored!!.locations.map { it.storageId to it.listName }, silent)
            assertEquals(groups, groups(), silent)
            assertEquals(1, log.size, silent)
            web[silent] = body
        }
    }

    @Test fun oneThatHasNeverAnsweredHoldsOnlyItsOwnSites() = runTest {
        web.remove(work)
        assertTrue(repo.importText(address))
        assertEquals(listOf("Nested list \"Work\": its host answered 503, nothing of it is here yet"), log)
        val groups = groups()
        // The office's sites go nowhere until its servers are here, and not by another subscription's.
        assertEquals(listOf<GroupTarget>(GroupTarget.Block()), groups.group("Office")!!.members)
        assertEquals(listOf<GroupTarget>(GroupTarget.Block()), groups.group("Finland")!!.members)
        assertEquals(5, groups.rules.size)
        assertEquals(ofSpare + ofHome, groups.members("Auto"))
        web[work] = workAnswer
        repo.refreshSubscription(address)
        assertEquals(ofWork, groups().members("Office"))
    }
}
