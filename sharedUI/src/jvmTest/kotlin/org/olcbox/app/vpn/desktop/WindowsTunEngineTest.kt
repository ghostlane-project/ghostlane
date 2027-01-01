package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import org.olcbox.app.vpn.desktop.engine.host.HostEvent
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Windows tunnel served by the session's core, in the order the controller
 * takes its steps. The engine that keeps the adapter is a shell script and
 * PowerShell a stand-in that writes down what it was asked, so it runs where
 * there are POSIX files; the real adapter is WindowsHostEngineRealTest's.
 */
class WindowsTunEngineTest {
    private val scratch: Path = Files.createTempDirectory("windows-tun-engine-test")
    private val steps: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val said: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val tunnel = EngineTunnel(WindowsTunController.ADAPTER)
    private val journal = WindowsTunJournal(scratch.resolve("windows-tun.json")) { PROGRAMS }
    private val scripts: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** What the stand-in says when asked for the adapter's routes. */
    private var routes = "0.0.0.0/1\n128.0.0.0/1"

    /** Called as the hold or the routes are reached, to say what the engine under test says then. */
    private var beforeRoutes: () -> Unit = {}

    private val posix = "posix" in FileSystems.getDefault().supportedFileAttributeViews()

    private val controller = WindowsTunController(
        addLog = { said += it },
        journal = journal,
        shell = { script, _ ->
            scripts += script
            when {
                "Find-NetRoute" in script -> "Ethernet|5|192.0.2.1|25|Connected|False"
                "Select-Object -ExpandProperty DestinationPrefix" in script -> routes
                "New-NetRoute -DestinationPrefix '0.0.0.0/1'" in script -> "".also { steps += "routes"; beforeRoutes() }
                "Set-DnsClientServerAddress" in script -> "".also { steps += "guard" }
                "Get-NetAdapter -Name" in script -> "0"
                else -> "".also { steps += "sweep" }
            }
        },
    )

    @AfterTest
    fun clean() {
        runBlocking { controller.stopTunnel() }
        scratch.toFile().deleteRecursively()
    }

    /** A program that does what `ghostlane-engine interface` does, or [body] in its place. */
    private fun holder(
        body: String = """
            echo '{"event":"ready","inbounds":[]}'
            cat > /dev/null
            echo '{"event":"ended","reason":"stdin_closed","code":null,"message":null}'
        """.trimIndent(),
    ): Path {
        val program = scratch.resolve("ghostlane-engine.exe")
        val at = scratch.toAbsolutePath()
        Files.writeString(program, "#!/bin/sh\necho \"\$1\" > '$at/command'\ncp \"\$3\" '$at/interface.json'\n$body\necho ended > '$at/ended'\n")
        program.toFile().setExecutable(true)
        return program
    }

    private fun plan() = WindowsTunPlan(socksPort = 1080, engine = tunnel)

    private fun serve() = tunnel.newRun()(HostEvent.Tunnel(WindowsTunController.ADAPTER, taken = true))

    @Test
    fun theHolderIsAskedForTheAdapterAndTheRoutesWaitUntilTheCoreHasTakenIt() = runBlocking {
        if (!posix) return@runBlocking
        val say = tunnel.newRun()
        val program = holder()
        val up = async(kotlinx.coroutines.Dispatchers.IO) { controller.startTunnel(program, plan()) }
        val deadline = System.nanoTime() + 20_000_000_000L
        while (!Files.exists(scratch.resolve("interface.json")) && System.nanoTime() < deadline) Thread.sleep(20)
        Thread.sleep(500)
        assertFalse("routes" in steps, "routes went in before the adapter was taken: $steps")
        say(HostEvent.Tunnel(WindowsTunController.ADAPTER, taken = true))
        val process = up.await()

        assertTrue(process.isAlive, "the adapter lasts as long as its program")
        assertEquals("interface", Files.readString(scratch.resolve("command")).trim())
        val asked = Json.parseToJsonElement(Files.readString(scratch.resolve("interface.json"))).jsonObject
        assertEquals(1, asked.getValue("version").jsonPrimitive.int)
        assertEquals("Ghostlane-Tun", asked.getValue("interface").jsonPrimitive.content)
        assertEquals(65535, asked.getValue("mtu").jsonPrimitive.int)
        assertEquals(
            listOf("198.18.0.1", "fd67:686c:6e00::1"),
            asked.getValue("addresses").jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(listOf("sweep", "routes", "guard"), steps.toList())
        assertTrue(scripts.none { "New-NetIPAddress" in it }, "the adapter comes with its addresses")
        assertFalse(Files.exists(scratch.resolve("hev.yml")), "hev is told nothing")
    }

    @Test
    fun theStopClosesTheHoldersInputAndForgetsThatTheAdapterWasTaken() = runBlocking {
        if (!posix) return@runBlocking
        val program = holder()
        serve()
        val process = controller.startTunnel(program, plan())
        controller.stopTunnel()
        assertFalse(process.isAlive)
        assertTrue(Files.exists(scratch.resolve("ended")), "it ended by itself, on its closed input, and was not killed")
        assertFalse(tunnel.taken, "what was said of the adapter that is gone is not believed of the next")
    }

    @Test
    fun aHolderThatEndsBeforeTheAdapterFailsTheStartWithWhatItSaid() = runBlocking {
        if (!posix) return@runBlocking
        val program = holder(
            """echo '{"event":"ended","reason":"failed","code":"start","message":"no wintun.dll beside"}'; exit 1"""
        )
        val failure = assertFailsWith<IllegalStateException> { controller.startTunnel(program, plan()) }
        assertTrue("no wintun.dll beside" in failure.message.orEmpty(), failure.message)
        assertFalse("routes" in steps, "$steps")
    }

    @Test
    fun aHolderThatEndsWhileTheAdapterIsUpIsSeenByTheProcessTheStartReturned() = runBlocking {
        if (!posix) return@runBlocking
        val program = holder("""echo '{"event":"ready","inbounds":[]}'; sleep 1""")
        serve()
        val process = controller.startTunnel(program, plan())
        assertTrue(process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS), "the holder's end is the tunnel's")
    }

    @Test
    fun anEngineThatEndsBeforeItTakesTheAdapterFailsTheStartAndTakesItDown() = runBlocking {
        if (!posix) return@runBlocking
        val say = tunnel.newRun()
        val program = holder()
        say(HostEvent.Ended(org.olcbox.app.vpn.desktop.engine.host.HostEndReason.Failed, null, "gone"))
        val failure = assertFailsWith<IllegalStateException> { controller.startTunnel(program, plan()) }
        assertTrue("did not take the adapter" in failure.message.orEmpty(), failure.message)
        assertFalse("routes" in steps, "$steps")
        assertTrue(Files.exists(scratch.resolve("ended")), "the holder was stopped")
    }

    @Test
    fun aStartSweepsWhatAnEarlierRunLeftBeforeItMakesAnything() = runBlocking {
        if (!posix) return@runBlocking
        journal.write(
            WindowsTunRecord(
                adapter = WindowsTunController.ADAPTER,
                program = "$PROGRAMS\\ghostlane-engine.exe",
                programPid = Long.MAX_VALUE,
                routes = listOf(WindowsRouteRecord("203.0.113.9/32", 5, "192.0.2.1")),
                guard = true,
            )
        )
        val program = holder()
        serve()
        controller.startTunnel(program, plan())
        val swept = scripts.indexOfFirst { "Remove-NetRoute" in it && "203.0.113.9/32" in it }
        val laid = scripts.indexOfFirst { "New-NetRoute -DestinationPrefix '0.0.0.0/1'" in it }
        assertTrue(swept in 0 until laid, "swept at $swept, routes laid at $laid")
    }

    private companion object {
        const val PROGRAMS = "C:\\Program Files\\Ghostlane Runtime"
    }
}
