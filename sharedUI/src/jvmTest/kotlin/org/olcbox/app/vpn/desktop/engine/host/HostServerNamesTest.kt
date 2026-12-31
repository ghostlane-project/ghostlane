package org.olcbox.app.vpn.desktop.engine.host

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.RoutingDefaults
import org.olcbox.app.vpn.desktop.engine.LineRunner
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertFalse
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * A server's name is asked for the way its line will leave: beside a tunnel,
 * whose resolver makes an address up for every name, a line is never pinned to
 * one of those. And the program that asks there, against a stand-in for it
 * that speaks the engine's contract (on a system with a POSIX shell).
 */
class HostServerNamesTest {
    private data class Beside(val host: String, val servers: List<String>, val bind: String)

    private val scratch: Path = Files.createTempDirectory("host-names-test")
    private val own = DirectDns.Servers(listOf("10.0.0.1", "10.0.0.2", "10.0.0.3"))
    private val besides = ConcurrentLinkedQueue<Beside>()
    private val asked = ConcurrentLinkedQueue<String>()

    /** An engine that is gone takes its own folder away beside this walk, which throws where one goes from under it. */
    @AfterTest
    fun clean() {
        repeat(20) {
            if (runCatching { scratch.toFile().deleteRecursively() }.getOrDefault(false)) return
            Thread.sleep(50)
        }
    }

    /** By itself the first asked is waited for as long as a slow machine takes to start a thread. */
    private fun names(
        os: DesktopOs = DesktopOs.Linux,
        slowMs: Long = 20_000,
        beside: () -> List<String> = { emptyList() },
        ask: (String) -> List<String> = { emptyList() },
        system: () -> List<String> = { emptyList() },
    ) = HostServerNames(
        beside = { host, servers, bind -> besides += Beside(host, servers, bind); beside() },
        ask = { server, _ -> asked += server; ask(server) },
        system = { system() },
        madeUp = { HostServerNames.madeUpBy(os, it) },
        slowMs = slowMs,
    )

    // Linux before 5.13: nothing the app asks passes beside its tunnel, and once the old line is stopped
    // nothing passes in it. The address learned before that is what the new line is given.
    @Test
    fun aNameLearnedThroughTheTunnelIsThereWhenNobodyAnswersAnyMore(): Unit = runBlocking {
        var lineUp = true
        val names = names(
            ask = { server -> if (!lineUp) emptyList() else if (server == "1.1.1.1") listOf("100.64.0.9") else listOf("192.0.2.44") },
            system = { listOf("100.64.0.9") },
        )
        names.learnThroughTunnel("next.example")
        lineUp = false
        names.learnThroughTunnel("next.example")
        assertEquals("192.0.2.44", names.address("next.example", own, "eth0"))
        assertFailsWith<IllegalStateException> { names.address("never-asked.example", own, "eth0") }
    }

    @Test
    fun aBoundLineIsNotGivenAnAddressTheTunnelMadeUp(): Unit = runBlocking {
        for ((os, made) in listOf(DesktopOs.Linux to "100.64.0.5", DesktopOs.Windows to "100.127.3.4", DesktopOs.MacOS to "198.19.0.7")) {
            besides.clear()
            val names = names(os, beside = { listOf("192.0.2.44") }, system = { listOf(made) })
            assertEquals("192.0.2.44", names.address("server.example", own, "eth7"), "$os")
            assertEquals(
                listOf(Beside("server.example", listOf("10.0.0.1", "10.0.0.2") + RoutingDefaults.PUBLIC_DNS, "eth7")),
                besides.toList(), "$os: beside the tunnel, on the line's interface, of the session's resolvers and the public ones"
            )
            assertEquals("192.0.2.44", names.lastKnown("server.example"))
        }
        assertEquals(emptyList(), asked.toList(), "the app's own sockets would have asked inside the tunnel")
    }

    /** Outside any tunnel the system's resolver is the network's: its answer costs no program. */
    @Test
    fun aBoundLineTakesTheSystemsWordWhereThatIsAnAddress(): Unit = runBlocking {
        val names = names(system = { listOf("2001:db8::1", "192.0.2.1") })
        assertEquals("192.0.2.1", names.address("server.example", own, "eth7"))
        assertEquals(emptyList(), besides.toList())
        assertEquals("192.0.2.1", names.lastKnown("server.example"))
    }

    /** The network's resolver keeps silent, and there is no tunnel: the public ones are asked without waiting for a program. */
    @Test
    fun aSilentSystemIsAnsweredForWithoutAProgram(): Unit = runBlocking {
        val release = CountDownLatch(1)
        val hangs = { release.await(30, TimeUnit.SECONDS); emptyList<String>() }
        try {
            val started = TimeSource.Monotonic.markNow()
            val quad9 = { server: String -> if (server == "9.9.9.9") listOf("192.0.2.9") else emptyList() }
            val names = names(slowMs = 100, beside = hangs, ask = quad9, system = hangs)
            assertEquals("192.0.2.9", names.address("server.example", own, "eth7"))
            assertTrue(started.elapsedNow() < 15.seconds, "waited for the silent ones: ${started.elapsedNow()}")
        } finally {
            release.countDown()
        }
        // One of them is the address the tunnel answers for: what it says there is no answer either.
        val inside = names(DesktopOs.Linux, ask = { if (it == "1.1.1.1") listOf("100.64.0.5") else emptyList() })
        assertFailsWith<IllegalStateException> { inside.address("server.example", own, "eth7") }
    }

    /** A gateway that answers from the range of another system's tunnel is the network's own word, there and asked beside. */
    @Test
    fun aRouterThatMakesItsAddressesUpIsBelieved(): Unit = runBlocking {
        assertEquals("198.18.0.9", names(DesktopOs.Linux, system = { listOf("198.18.0.9") }).address("server.example", own, "eth7"))
        assertEquals(emptyList(), besides.toList())
        // Windows's core answers from that range, so there it is the tunnel's own.
        assertTrue(HostServerNames.madeUpBy(DesktopOs.Windows, "198.18.0.9"))
        assertFalse(HostServerNames.madeUpBy(DesktopOs.Linux, "198.18.0.9"))
        val mac = names(DesktopOs.MacOS, beside = { listOf("198.18.0.9") }, system = { listOf("198.18.0.9") })
        assertEquals("198.18.0.9", mac.address("server.example", own, "en0"))
        assertEquals(1, besides.size)
        assertNull(mac.lastKnown("server.example"), "an address of no tunnel's or another's is not kept")
    }

    /** The resolvers the session names first, and the public ones behind them. */
    @Test
    fun aLineBoundToNothingAsksTheNamedResolversFirst(): Unit = runBlocking {
        val system = { error("the system was asked") }
        assertEquals("192.0.2.44", names(ask = { listOf("192.0.2.44") }, system = system).address("server.example", own, null))
        assertEquals(listOf("10.0.0.1"), asked.toList(), "it answered: nobody else is asked")
        asked.clear()
        assertFailsWith<IllegalStateException> { names(system = system).address("server.example", own, null) }
        assertEquals((listOf("10.0.0.1", "10.0.0.2") + RoutingDefaults.PUBLIC_DNS).toSet(), asked.toSet())
        assertEquals(emptyList(), besides.toList())
        // The machine has no way out, and the tunnel that stands answers at one of these addresses itself.
        val inside = names(ask = { if (it == "1.1.1.1") listOf("100.64.0.5") else emptyList() }, system = system)
        assertFailsWith<IllegalStateException> { inside.address("server.example", own, null) }
    }

    @Test
    fun aLineBoundToNothingAsksTheSystemFirstWhereNoneIsNamed(): Unit = runBlocking {
        val onlyQuad9 = { server: String -> if (server == "9.9.9.9") listOf("192.0.2.9") else emptyList() }
        assertEquals("192.0.2.1", names(ask = onlyQuad9, system = { listOf("192.0.2.1") }).address("server.example", null, null))
        assertEquals(emptyList(), asked.toList(), "it answered: nobody else is asked")
        assertEquals("192.0.2.9", names(ask = onlyQuad9, system = { error("no such host") }).address("server.example", null, null))
        // Such a line goes where the app's own sockets go: into the tunnel, where the tunnel's address is the one to dial.
        val inside = names(system = { listOf("100.64.0.5") })
        assertEquals("100.64.0.5", inside.address("server.example", null, null))
        assertNull(inside.lastKnown("server.example"), "it means nothing outside that tunnel")
    }

    @Test
    fun theLastAddressServesWhenNobodyAnswers(): Unit = runBlocking {
        val release = CountDownLatch(1)
        var silent = false
        val names = names(
            beside = { release.await(30, TimeUnit.SECONDS); emptyList() },
            system = { if (silent) { release.await(30, TimeUnit.SECONDS); emptyList() } else listOf("192.0.2.1") },
        )
        try {
            assertEquals("192.0.2.1", names.address("server.example", own, "en0"))
            silent = true
            val started = TimeSource.Monotonic.markNow()
            assertEquals("192.0.2.1", names.address("server.example", own, "en0"))
            assertTrue(started.elapsedNow() < 15.seconds, "waited for the silent ones: ${started.elapsedNow()}")
            assertNull(names.lastKnown("other.example"))
        } finally {
            release.countDown()
        }
    }

    /** The Mac's block lets out the address that was used, and a line that starts again behind it is given what is kept. */
    @Test
    fun aSlowerAnswerDoesNotReplaceTheOneInUse(): Unit = runBlocking {
        val slow = CountDownLatch(1)
        val names = names(
            slowMs = 50,
            ask = { server ->
                when (server) {
                    "9.9.9.9" -> listOf("192.0.2.1")
                    "1.1.1.1" -> { slow.await(30, TimeUnit.SECONDS); listOf("192.0.2.2") }
                    else -> emptyList()
                }
            },
            system = { slow.await(30, TimeUnit.SECONDS); listOf("192.0.2.3") },
        )
        assertEquals("192.0.2.1", names.address("server.example", own, "en0"))
        slow.countDown()
        Thread.sleep(300)
        assertEquals("192.0.2.1", names.lastKnown("server.example"))
    }

    /** A machine that takes long to start a program would otherwise go on dialling an address its server has left. */
    @Test
    fun anAnswerThatCameTooLateServesTheNextTime(): Unit = runBlocking {
        val release = CountDownLatch(1)
        var moved = false
        val names = names(
            beside = { release.await(30, TimeUnit.SECONDS); listOf("192.0.2.77") },
            system = { listOf(if (moved) "100.64.0.5" else "192.0.2.1") },
        )
        assertEquals("192.0.2.1", names.address("server.example", own, "eth7"))
        moved = true
        try {
            assertEquals("192.0.2.1", names.address("server.example", own, "eth7"))
        } finally {
            release.countDown()
        }
        val until = TimeSource.Monotonic.markNow() + 15.seconds
        while (until.hasNotPassedNow() && names.lastKnown("server.example") != "192.0.2.77") Thread.sleep(10)
        assertEquals("192.0.2.77", names.lastKnown("server.example"))
    }

    @Test
    fun aNameNobodyKnowsIsRefused(): Unit = runBlocking {
        val failed = assertFailsWith<IllegalStateException> { names().address("server.example", own, "eth7") }
        assertEquals("the server's name did not resolve", failed.message)
    }

    /** Behind a Mac's block the system and the app's own sockets are refused or answered by the tunnel: the helper's program is asked alone. */
    @Test
    fun behindABlockOnlyTheHelpersProgramIsAsked(): Unit = runBlocking {
        val helper = StandInHelper()
        var known = listOf("2001:db8::9", "192.0.2.9")
        val runners = mutableListOf<LineRunner>()
        val names = HostServerNames(
            beside = { _, _, _ -> error("the app's own program is refused there") },
            behindBlock = { runner, host, servers, bind ->
                runners += runner
                besides += Beside(host, servers, bind)
                known
            },
            ask = { server, _ -> error("the app asked $server itself") },
            system = { error("the system was asked") },
            madeUp = { HostServerNames.madeUpBy(DesktopOs.MacOS, it) },
        )
        assertEquals("192.0.2.9", names.addressBehindBlock(helper, "server.example", own, "en0"))
        assertEquals(listOf<LineRunner>(helper), runners)
        val asked = besides.single()
        assertEquals("server.example" to "en0", asked.host to asked.bind)
        assertEquals(listOf("10.0.0.1", "10.0.0.2"), asked.servers.take(2), "the network's own resolvers are not the first asked")
        assertTrue(RoutingDefaults.PUBLIC_DNS.all { it in asked.servers })

        // Nobody answers, the tunnel does, the machine has no way out: the address the name had.
        known = emptyList()
        assertEquals("192.0.2.9", names.addressBehindBlock(helper, "server.example", own, "en0"))
        known = listOf("198.18.0.7")
        assertEquals("192.0.2.9", names.addressBehindBlock(helper, "server.example", own, "en0"))
        assertEquals("192.0.2.9", names.addressBehindBlock(helper, "server.example", null, null))
        val failed = assertFailsWith<IllegalStateException> { names.addressBehindBlock(helper, "another.example", own, "en0") }
        assertEquals("the server's name did not resolve", failed.message)
    }

    // ---- the program that asks beside the tunnel ----

    /**
     * One client of a SOCKS5 port that demands a login (RFC 1928, RFC 1929),
     * and a resolver behind it that answers every question for an A record
     * with 192.0.2.44: what the program's core is to the asker.
     */
    private inner class Core : AutoCloseable {
        private val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val logins = ConcurrentLinkedQueue<Pair<String, String>>()
        val targets = ConcurrentLinkedQueue<String>()

        init {
            Thread { runCatching { socket.accept().use(::serve) } }.apply { isDaemon = true }.start()
        }

        private fun serve(client: Socket) {
            val input = DataInputStream(client.getInputStream())
            val output = client.getOutputStream()
            fun bytes(count: Int) = ByteArray(count).also(input::readFully)
            input.readByte(); bytes(input.readUnsignedByte())
            output.write(byteArrayOf(5, 2))
            input.readByte()
            logins += String(bytes(input.readUnsignedByte())) to String(bytes(input.readUnsignedByte()))
            output.write(byteArrayOf(1, 0))
            bytes(4)
            targets += InetAddress.getByAddress(bytes(4)).hostAddress + ":" + input.readUnsignedShort()
            output.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
            while (true) {
                val query = bytes(input.readUnsignedShort())
                val answer = query.copyOf(2) + byteArrayOf(0x81.toByte(), 0x80.toByte(), 0, 1, 0, 1, 0, 0, 0, 0) +
                    query.copyOfRange(12, query.size) +
                    byteArrayOf(0xc0.toByte(), 12, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 192.toByte(), 0, 2, 44)
                output.write(byteArrayOf(0, answer.size.toByte()) + answer)
            }
        }

        override fun close() = socket.close()
    }

    /** A program whose `run` keeps the session it was given and says [event], then serves until its stdin closes, or ends. */
    private fun program(event: String, serves: Boolean): Path {
        val file = scratch.resolve("stand-in").toFile()
        file.writeText(
            """
            #!/bin/sh
            [ "${'$'}1" = run ] && [ "${'$'}2" = --session ] || exit 2
            cp "${'$'}3" "$scratch/session.json"
            echo '$event'
            ${if (serves) "cat > /dev/null" else "exit 1"}
            : > "$scratch/stopped"
            """.trimIndent() + "\n"
        )
        file.setExecutable(true, true)
        return file.toPath()
    }

    private fun posix(): Boolean = "posix" in FileSystems.getDefault().supportedFileAttributeViews()

    @Test
    fun theProgramThatRunsTheLinesAsksOnTheLinesInterface() {
        if (!posix()) return
        val sessions = Files.createDirectories(scratch.resolve("sessions"))
        Core().use { core ->
            val program = program("""{"event":"ready","inbounds":[{"tag":"in","address":"127.0.0.1:${core.port}"}]}""", serves = true)
            val asker = HostNameAsker({ program }, sessions) { error("said: $it") }
            assertEquals(listOf("192.0.2.44"), asker.ask("server.example", listOf("10.0.0.1", "9.9.9.9"), "eth7"))

            val session = Json.parseToJsonElement(scratch.resolve("session.json").toFile().readText()).jsonObject
            assertEquals("eth7", session.getValue("bind").jsonObject.getValue("interface").jsonPrimitive.content)
            val inbound = session.getValue("core").jsonObject.getValue("inbounds").jsonArray.single().jsonObject
            val account = inbound.getValue("settings").jsonObject.getValue("accounts").jsonArray.single().jsonObject
            fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content
            assertEquals(listOf(account.text("user") to account.text("pass")), core.logins.toList())
            assertTrue(account.text("pass").length >= 32, "a port any program can reach is not left with a login to guess")
            assertEquals(listOf("77.88.8.8:53"), core.targets.toList())
        }
        // Its end is waited for by nobody, and still comes, its session file with it.
        val until = TimeSource.Monotonic.markNow() + 15.seconds
        while (until.hasNotPassedNow() && (sessions.toFile().list().orEmpty().isNotEmpty() || !Files.exists(scratch.resolve("stopped")))) {
            Thread.sleep(20)
        }
        assertTrue(Files.exists(scratch.resolve("stopped")), "the program outlived the question")
        assertEquals(emptyList(), sessions.toFile().list().orEmpty().toList(), "a session file outlived its run")
    }

    /** Run by the helper, it is gone when the answer is there: the helper runs one program, and the line's is the next. */
    @Test
    fun theHelpersProgramIsGoneBeforeItsAnswerIsUsed(): Unit = runBlocking {
        if (!posix()) return@runBlocking
        val sessions = Files.createDirectories(scratch.resolve("sessions"))
        val helper = StandInHelper()
        repeat(2) {
            Core().use { core ->
                val program = program("""{"event":"ready","inbounds":[{"tag":"in","address":"127.0.0.1:${core.port}"}]}""", serves = true)
                val asker = HostNameAsker({ program }, sessions) { said -> error("said: $said") }
                assertEquals(listOf("192.0.2.44"), asker.askBy(helper, "server.example", listOf("10.0.0.1"), "en0"))
            }
            assertTrue(helper.ran.none { it.isAlive }, "the program outlived the question")
            assertEquals(emptyList(), sessions.toFile().list().orEmpty().toList(), "a session file outlived its run")
        }
        assertEquals(listOf(0, 0), helper.stillThere.toList())
    }

    /** Given up while the program still starts: it is ended all the same, before anything else is asked of the helper. */
    @Test
    fun aQuestionThatIsGivenUpLeavesNoProgramWithTheHelper(): Unit = runBlocking {
        if (!posix()) return@runBlocking
        val helper = StandInHelper()
        val silent = program("""{"event":"log","source":"core","level":"info","line":"starting"}""", serves = true)
        val asked = launch(Dispatchers.Default) {
            HostNameAsker({ silent }, scratch).askBy(helper, "server.example", listOf("10.0.0.1"), "en0")
        }
        withTimeout(10.seconds) { while (helper.ran.isEmpty()) delay(10) }
        asked.cancelAndJoin()
        assertTrue(helper.ran.none { it.isAlive }, "a question nobody waits for left its program in the line's place")
    }

    @Test
    fun aHelperThatRunsNoneKnowsNothingAndSaysWhy(): Unit = runBlocking {
        val said = mutableListOf<String>()
        val refuses = object : LineRunner {
            override val blockStands = true
            override suspend fun startLine(binary: Path, arguments: List<String>, said: Path): Process = error("no helper")
        }
        assertEquals(emptyList(), HostNameAsker({ scratch }, scratch, said::add).askBy(refuses, "server.example", listOf("10.0.0.1"), "en0"))
        assertEquals(listOf("the server's name could not be asked for behind the kill switch: no helper"), said)
    }

    @Test
    fun aProgramThatDoesNotStartKnowsNothingAndSaysWhy() {
        if (!posix()) return
        val said = mutableListOf<String>()
        val ended = """{"event":"ended","reason":"failed","code":"start","message":"no such interface"}"""
        assertEquals(emptyList(), HostNameAsker({ program(ended, serves = false) }, scratch, said::add).ask("server.example", listOf("10.0.0.1"), "eth7"))
        assertEquals(listOf("ghostlane-engine did not start to ask for the server's name: no such interface"), said)
    }
}
