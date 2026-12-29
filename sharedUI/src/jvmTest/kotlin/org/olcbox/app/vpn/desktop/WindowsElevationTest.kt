package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.test.runTest
import org.olcbox.app.vpn.JAVA_OPTIONS_REFUSED
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What the elevated Windows app takes from a person's environment, and what it leaves. */
class WindowsElevationTest {
    @Test fun aJavaOptionsVariableOfThePersonsIsNamedAndOneOfTheMachinesIsNot() {
        assertEquals(emptyList(), JavaOptionVariables.offending(emptyMap(), emptyMap(), emptyMap()))
        assertEquals(
            listOf("JAVA_TOOL_OPTIONS"),
            JavaOptionVariables.offending(emptyMap(), mapOf("JAVA_TOOL_OPTIONS" to "-javaagent:x.jar"), emptyMap()),
        )
        assertEquals(
            listOf("_JAVA_OPTIONS"),
            JavaOptionVariables.offending(mapOf("_java_options" to "-Xmx1g"), emptyMap(), emptyMap()),
        )
        val machine = mapOf("JDK_JAVA_OPTIONS" to "-Dfile.encoding=UTF-8")
        assertEquals(emptyList(), JavaOptionVariables.offending(machine, emptyMap(), machine))
        for (name in JavaOptionVariables.NAMES) assertTrue(name in JAVA_OPTIONS_REFUSED, name)
    }

    @Test fun theRegistryIsAskedForThePersonsAndTheMachinesVariables() = runTest {
        val asked = mutableListOf<List<String>>()
        val found = JavaOptionVariables.offendingNow { command ->
            asked += command
            if (command[2] == "HKCU\\Environment" && command.last() == "JAVA_TOOL_OPTIONS") {
                "\r\nHKEY_CURRENT_USER\\Environment\r\n    JAVA_TOOL_OPTIONS    REG_SZ    -javaagent:x.jar\r\n"
            } else error("not found")
        }
        assertEquals(listOf("JAVA_TOOL_OPTIONS"), found)
        assertEquals(6, asked.size)
    }

    // With a line up, the question of how full a room is goes through it, as the other requests do.
    @Test fun occupancyIsAskedThroughTheLine() {
        val model = java.io.File("src/commonMain/kotlin/org/olcbox/app/ui/features/locations/LocationViewModel.kt").readText()
        assertTrue("withProxyAuthentication(proxy) { asking.statusFor(key) }" in model)
        val screen = java.io.File("src/commonMain/kotlin/org/olcbox/app/ui/features/home/HomeScreen.kt").readText()
        assertTrue("locationViewModel.statusProxy = viewModel::lineProxy" in screen)
    }

    @Test fun systemProgramsAreNamedByTheirFullPaths() {
        val system = "C:\\Windows\\System32"
        assertEquals("$system\\WindowsPowerShell\\v1.0\\powershell.exe", WindowsSystem.program("powershell.exe", system))
        assertEquals("$system\\reg.exe", WindowsSystem.program("reg", system))
        assertEquals("C:\\a\\hev.exe", WindowsSystem.program("C:\\a\\hev.exe", system))
    }

    @Test fun theWatcherWaitsForTheAppAndRunsTheRestoreOnlyWhileTheJournalIsThere() {
        val journal = Path.of("/tmp/it's/proxy.json")
        val script = ProxyWatcher.script(
            4242, listOf(listOf("reg", "delete", WindowsSystemProxy.KEY, "/v", "AutoConfigURL", "/f")), journal, "C:\\W\\System32",
        )
        assertTrue(script.startsWith("Wait-Process -Id 4242 "), script)
        assertTrue("if (Test-Path -LiteralPath '" in script && "it''s" in script, script)
        assertTrue("& 'C:\\W\\System32\\reg.exe' 'delete'" in script, script)
    }

    @Test fun theConnectionIsSetToOurScriptAloneAndGivenItsOwnSettingsBack() = runTest {
        val values = mutableMapOf<String, RegistryValue>()
        val connection = object : WinInetConnection {
            var now = ConnectionOptions(1 or 2 or 8, null)
            override fun read() = now
            override fun write(options: ConnectionOptions) { now = options }
        }
        var restore = emptyList<List<String>>()
        var watching = false
        val run: suspend (List<String>) -> String = { command ->
            if (command.first() == "reg" && command[1] == "add") {
                values[command[command.indexOf("/v") + 1]] = RegistryValue("REG_SZ", command[command.indexOf("/d") + 1])
            }
            if (command.first() == "reg" && command[1] == "delete") values.remove(command[command.indexOf("/v") + 1])
            if (command.first() == "reg" && command[1] == "query") error("not found")
            ""
        }
        val proxy = WindowsSystemProxy(run, connection) { commands, _ ->
            restore = commands
            watching = true
            AutoCloseable { watching = false }
        }
        proxy.journal = Files.createTempDirectory("proxy").resolve("proxy.json")
        proxy.enable("http://127.0.0.1:10809/proxy.pac")
        assertEquals(ConnectionOptions(5, "http://127.0.0.1:10809/proxy.pac"), connection.now)
        assertTrue(watching && restore.any { "AutoConfigURL" in it }, "$restore")
        assertFalse(restore.any { it.any { word -> word.startsWith("Connection:") } })
        proxy.restore()
        assertEquals(ConnectionOptions(1 or 2 or 8, null), connection.now)
        assertFalse(watching)
    }

    @Test fun theSweepKeepsInItsJournalWhatASecondLookStillSees() = runTest {
        val dir = Files.createTempDirectory("sweep")
        val journal = WindowsTunJournal(dir.resolve("j.json")) { "C:\\x" }
        val record = WindowsTunRecord(
            "Ghostlane-Tun",
            routes = listOf(WindowsRouteRecord("203.0.113.7/32", 3), WindowsRouteRecord("203.0.113.8/32", 3)),
            guard = true,
        )
        journal.write(record)
        val log = mutableListOf<String>()
        WindowsSweeper(journal, { log += it }, run = { "left route 203.0.113.8/32\nroute 203.0.113.7/32\n" }).sweep()
        assertEquals(record.copy(routes = listOf(record.routes[1]), guard = false), journal.read())
        assertTrue(log.any { "administrator" in it }, "$log")
        WindowsSweeper(journal, {}, run = { error("Access is denied") }).sweep()
        assertEquals(record.copy(routes = listOf(record.routes[1]), guard = false), journal.read(), "nothing is known gone")
        WindowsSweeper(journal, {}, run = { "" }).sweep()
        assertEquals(null, journal.read())
    }
}
