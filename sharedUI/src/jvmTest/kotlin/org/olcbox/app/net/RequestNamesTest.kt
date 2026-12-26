package org.olcbox.app.net

import com.sun.net.httpserver.HttpServer
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.runBlocking
import org.olcbox.app.data.datasource.createProxyHttpClient
import org.olcbox.app.data.datasource.requestNames
import org.olcbox.app.data.sets.createGeoFilesHttpClient
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** A list is downloaded where the network's resolver does not know its host, or keeps silent. */
class RequestNamesTest {
    private val asked = ConcurrentLinkedQueue<String>()
    private val release = CountDownLatch(1)
    private val before = requestNames

    @AfterTest fun restore() {
        requestNames = before
        release.countDown()
    }

    private fun names(
        others: () -> List<String> = { listOf("9.9.9.9", "1.1.1.1") },
        public: (String) -> List<String> = { listOf("192.0.2.44") },
        system: (String) -> List<String>
    ) = RequestNames(others, system, { server, host -> asked += server; public(host) }, slowMs = 100)

    private fun texts(found: List<InetAddress>) = found.map { it.hostAddress }

    @Test fun theSystemIsAskedAloneWhileItKnows() {
        val names = names { listOf("192.0.2.1", "2001:db8:0:0:0:0:0:1") }
        val found = names.lookup("list.example")
        assertEquals(listOf("192.0.2.1", "2001:db8:0:0:0:0:0:1"), texts(found), "every address, in the system's order")
        // Printed or compared, an address that came without its name asks the system for one.
        assertEquals(listOf("list.example", "list.example"), found.map { it.hostName })
        assertEquals(emptyList(), asked.toList())
    }

    @Test fun theOthersAreAskedWhenItDoesNotKnowIsLateOrSaysAStub() {
        val since = TimeSource.Monotonic.markNow()
        val systems = listOf<(String) -> List<String>>(
            { throw UnknownHostException(it) },
            { listOf("0.0.0.0") },
            { release.await(30, TimeUnit.SECONDS); emptyList() }
        )
        for (system in systems) {
            asked.clear()
            assertEquals(listOf("192.0.2.44"), texts(names(system = system).lookup("list.example")))
            assertTrue(asked.isNotEmpty())
        }
        assertTrue(since.elapsedNow() < 15.seconds, "somebody's silence was waited out: ${since.elapsedNow()}")
    }

    @Test fun aHostNobodyKnowsIsUnknown() {
        val names = names(public = { emptyList() }) { throw UnknownHostException(it) }
        assertEquals("list.example", assertFailsWith<UnknownHostException> { names.lookup("list.example") }.message)
        assertEquals(setOf("9.9.9.9", "1.1.1.1"), asked.toSet())
        // Nobody else to ask, or nobody can say who: the system's answer stands alone.
        for (others in listOf<() -> List<String>>({ emptyList() }, { error("no such service") })) {
            assertFailsWith<UnknownHostException> { names(others) { throw UnknownHostException(it) }.lookup("list.example") }
            assertEquals(listOf("192.0.2.1"), texts(names(others) { listOf("192.0.2.1") }.lookup("list.example")))
        }
    }

    /** The clients that go out beside any proxy, over a real socket: the list's, and the site lists' a list names. */
    @Test fun aListIsDownloadedFromAHostOnlyTheOthersKnow() = runBlocking {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/") { exchange ->
            val body = "from ${exchange.requestHeaders.getFirst("Host").substringBefore(':')}".encodeToByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        requestNames = names(public = { listOf("127.0.0.1") }) { throw UnknownHostException(it) }
        try {
            for (client in listOf(createProxyHttpClient(), createGeoFilesHttpClient(null))) {
                asked.clear()
                client.use { assertEquals("from list.example", it.get("http://list.example:${server.address.port}/").bodyAsText()) }
                assertTrue(asked.isNotEmpty(), "the client asked by itself")
            }
        } finally {
            server.stop(0)
        }
    }

    /** What a phone alone can run, held by its source: its clients ask the same way, and nobody past the owner's private DNS. */
    @Test fun aPhoneAsksTheSameWayButNotPastTheOwnersPrivateDns() {
        val data = "src/androidMain/kotlin/org/olcbox/app/data"
        val client = File("$data/datasource/LocationsHttpClient.android.kt").readText()
        assertTrue(Regex("""\} else \{\s*config \{ ownNames\(\) \}""").containsMatchIn(client))
        assertTrue("AndroidRequestNames.names.lookup(hostname)" in client)
        assertTrue("if (proxy != null) ownSocks5(proxy) else ownNames()" in File("$data/sets/GeoFilesHttpClient.android.kt").readText())
        val phone = File("src/androidMain/kotlin/org/olcbox/app/net/AndroidRequestNames.kt").readText()
        assertTrue("private var others: () -> List<String> = { emptyList() }" in phone, "until it is known, the system alone")
        assertTrue("if (hasPrivateDnsProvider(app, null)) emptyList() else RoutingDefaults.PUBLIC_DNS" in phone)
        val app = File("../androidApp/src/main/kotlin/org/olcbox/app/App.kt").readText().substringAfter("override fun onCreate()")
        assertTrue("AndroidRequestNames.install(this)" in app)
        assertFalse("AndroidRequestNames.install" in app.substringAfter("ExternalModuleHost.install()"), "before anything can ask")
    }
}
