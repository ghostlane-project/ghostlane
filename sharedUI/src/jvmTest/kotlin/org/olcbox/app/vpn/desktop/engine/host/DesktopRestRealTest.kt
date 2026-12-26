package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume
import org.olcbox.app.data.datasource.LocationsDataSource
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.net.LocationKind
import org.olcbox.app.vpn.DesktopVpnManager
import org.olcbox.app.vpn.VpnStatus
import org.olcbox.app.vpn.desktop.AtRest
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * E2E: what sessions that have ended still cost. The app's own manager
 * ([DesktopVpnManager]) connects a VLESS REALITY Vision line and disconnects it,
 * [SESSIONS] times, a page fetched through the tunnel of each; and then nothing is
 * asked of it, and it has to do nothing: its processor time, its threads, its
 * files and the processes it started are what they were ([AtRest]).
 *
 * Run by scripts/desktop-checks/manager.sh (Linux, in a network namespace) and
 * scripts/desktop-checks/windows-engine.sh (Windows, as an administrator), which make
 * the far side and write what this test reads into the file [CHECK_ENV] names.
 * Anywhere else the test is skipped, and the scripts fail a run in which it was.
 * The Mac's own part, the helper that runs as root, is held to the same by
 * scripts/macos-helper-check/hev-tunnel.sh.
 */
class DesktopRestRealTest {
    private class Check(val link: String, val appData: String, val host: String, val port: Int, val page: String, val outcomes: File) {
        companion object {
            fun read(file: File): Check {
                val o = Json.parseToJsonElement(file.readText()).jsonObject
                fun s(name: String) = o.getValue(name).jsonPrimitive.content
                return Check(
                    link = s("link"),
                    appData = s("app_data"),
                    host = s("page_host"),
                    port = o.getValue("page_port").jsonPrimitive.int,
                    page = s("page"),
                    outcomes = File(s("outcomes")),
                )
            }
        }
    }

    /** What a session of the lab leaves behind, and what takes it away again. */
    private val left = mutableListOf<java.io.Closeable>()

    private fun caught(words: String, leave: () -> java.io.Closeable) {
        Assume.assumeTrue("set by the desktop checks", !System.getenv(CHECK_ENV).isNullOrBlank())
        try {
            val said = kotlin.test.assertFailsWith<AssertionError> { sessions { left += leave() } }.message.orEmpty()
            println("CAUGHT: ${said.lineSequence().first()}")
            assertTrue(words in said, "caught by another line: $said")
        } finally {
            left.forEach { it.close() }
        }
    }

    @Test
    fun aThreadThatNeverRestsIsCaught() = caught("the app still works") {
        val on = java.util.concurrent.atomic.AtomicBoolean(true)
        Thread({ while (on.get()) Thread.onSpinWait() }, "left spinning").apply { isDaemon = true; start() }
        java.io.Closeable { on.set(false) }
    }

    @Test
    fun aThreadThatOnlyWaitsIsCaught() = caught("a thread was left") {
        val thread = Thread({ runCatching { Thread.sleep(Long.MAX_VALUE) } }, "left waiting").apply { isDaemon = true; start() }
        java.io.Closeable { thread.interrupt() }
    }

    @Test
    fun anOpenFileIsCaught() = caught("a file was left open") { java.io.FileInputStream("/dev/null") }

    private fun sessions(leave: () -> Unit): Unit = runBlocking {
        val file = System.getenv(CHECK_ENV)
        Assume.assumeTrue("set by the desktop checks", !file.isNullOrBlank())
        val check = Check.read(File(requireNotNull(file)))
        System.setProperty("olcbox.appDataDir", check.appData)

        val store = object : LocationsDataSource {
            private var bundle = LocationBundleV4()
            override suspend fun loadLocationBundle(): LocationBundleV4 = bundle
            override suspend fun saveLocationBundle(bundle: LocationBundleV4) { this.bundle = bundle }
            override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
            override suspend fun loadLegacyActiveLocationId(): String? = null
        }
        val repository = LocationsRepositoryImpl(store)
        repository.saveLocation(
            "e2e-rest",
            LocationConfig(name = "e2e line", kind = LocationKind.Vless, rawLink = check.link),
        )

        val manager = DesktopVpnManager(repository)
        try {
            val children = children()
            val fresh = AtRest.look()
            say(check, "at rest before the first session: $fresh")

            var first: AtRest? = null
            repeat(SESSIONS) { session ->
                manager.startVpn()
                val reached = waitUntil(CONNECT_MS) {
                    manager.status.value is VpnStatus.Connected || manager.status.value is VpnStatus.Error
                }
                assertTrue(
                    reached && manager.status.value is VpnStatus.Connected,
                    "session ${session + 1} connected: ${manager.status.value}\n${logs(manager)}"
                )
                val got = fetchPage(check)
                assertTrue(got.endsWith(check.page), "session ${session + 1}, a page through the tunnel: $got\n${logs(manager)}")
                manager.stopVpn()
                assertTrue(
                    waitUntil(STOP_MS) { manager.status.value is VpnStatus.Disconnected },
                    "session ${session + 1} ended: ${manager.status.value}\n${logs(manager)}"
                )
                assertTrue(
                    waitUntil(10_000) { (children() - children.keys).isEmpty() },
                    "session ${session + 1} left no process: ${(children() - children.keys).values}\n${logs(manager)}"
                )
                leave()
                if (session == 0) first = AtRest.look().also { say(check, "after the first session: $it") }
            }

            val rest = AtRest.look()
            say(check, "after $SESSIONS sessions: $rest" + rest.busiest.takeIf { it.isNotEmpty() }?.let { " (the busiest: $it)" }.orEmpty())
            assertTrue(
                rest.share < BUSY,
                "with every session ended the app still works: $rest, the busiest threads: ${rest.busiest}\n${logs(manager)}"
            )
            val since = requireNotNull(first)
            assertEquals(
                emptyMap(), rest.threadsGrownSince(since, by = SESSIONS - 1),
                "a thread was left by every session since the first"
            )
            val files = (rest.files ?: 0) - (since.files ?: 0)
            assertTrue(files < SESSIONS - 1, "a file was left open by every session since the first: ${since.files}, then ${rest.files}")
        } finally {
            runCatching { manager.close() }
            println(logs(manager))
        }
    }

    private fun say(check: Check, line: String) {
        println(line)
        check.outcomes.appendText("$line\n")
    }

    private fun logs(manager: DesktopVpnManager): String = manager.logs.value.takeLast(60).joinToString("\n")

    /** The processes this one started and theirs, by number: hev's sudo and the engine among them. */
    private fun children(): Map<Long, String> =
        ProcessHandle.current().descendants().filter { it.isAlive }.toList()
            .associate { it.pid() to (it.info().command().orElse("?")) }

    /** The page, as a program that knows of no proxy fetches it: by the tunnel, or not at all. */
    private fun fetch(check: Check): String = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(check.host, check.port), 8_000)
            socket.soTimeout = 8_000
            socket.getOutputStream().write("GET /rest HTTP/1.0\r\nHost: ${check.host}\r\nConnection: close\r\n\r\n".toByteArray())
            socket.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
        }
    }.getOrElse { "${it::class.simpleName}: ${it.message}" }

    private suspend fun fetchPage(check: Check, withinMs: Long = 20_000): String {
        val deadline = System.currentTimeMillis() + withinMs
        while (true) {
            val got = fetch(check)
            if (got.endsWith(check.page) || System.currentTimeMillis() > deadline) return got
            delay(500)
        }
    }

    private suspend fun waitUntil(withinMs: Long, what: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + withinMs
        while (System.currentTimeMillis() < deadline) {
            if (what()) return true
            delay(100)
        }
        return what()
    }

    private companion object {
        const val CHECK_ENV = "REST_CHECK"
        const val SESSIONS = 4

        /** Of one processor core. A thread that never rests uses a whole one. */
        const val BUSY = 0.05
        const val CONNECT_MS = 120_000L
        const val STOP_MS = 60_000L
    }
}
