package org.olcbox.app.vpn.desktop

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.olcbox.app.vpn.ADMIN_RIGHTS_REFUSED_NO_PROXY
import org.olcbox.app.vpn.AdminRightsRefused
import org.olcbox.app.vpn.desktop.engine.EngineTunnel
import org.olcbox.app.vpn.desktop.engine.host.HostEvent
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * One connection asks for the password once, and a No is told apart from a
 * fault. The controller runs root's real program, with stand-ins for what makes
 * a command root, for hev, for the scripts and for `ip`, so nothing of the
 * machine's own network is touched.
 */
class LinuxTunSessionTest {
    private val work: Path = Files.createTempDirectory("linux-tun-session")
    private val up = work.resolve("tun-up")
    private val ran = work.resolve("scripts-ran")
    private val asked = mutableListOf<String>()
    private val asking = mutableListOf<Boolean>()
    private val log = mutableListOf<String>()

    private fun linux() = assumeTrue(System.getProperty("os.name").lowercase().contains("linux"))

    /** Stands until SIGINT, as hev does; the tun is there for as long as it is. */
    private val hev: Path = work.resolve("hev").also {
        Files.writeString(
            it,
            "#!/usr/bin/env python3\nimport os, signal, sys, time\n" +
                "def stop(*a):\n    os.remove('$up')\n    sys.exit(0)\n" +
                "signal.signal(signal.SIGINT, stop)\nopen('$up', 'w').close()\nprint('ghostlane: up', flush=True)\n" +
                "while True:\n    time.sleep(0.05)\n"
        )
    }
    private val sha = java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(hev))
        .joinToString("") { "%02x".format(it) }

    /** pkexec's stand-in: the command itself, its directory moved and its scripts only leaving their names. */
    private fun granted(before: String = ""): (List<String>) -> List<String> = { command ->
        val mode = command[4]
        asked += mode
        val program = LinuxRootTest().testProgram(work.resolve("root"))
        val args = command.drop(5).toMutableList()
        var run = program
        if (mode == "tun") {
            // uid, clear, up, gone, stop: the up script stands the interface's routes in, the last two take them out.
            args[1] = "echo clear >> $ran"
            args[2] = "echo up >> $ran; : > $up; echo 'ghostlane: up'"
            args[3] = "echo gone >> $ran; rm -f $up"
            args[4] = "echo stop >> $ran; rm -f $up"
            run = program.replace("PATH=/usr/local/sbin", "PATH=${stubs()}:/usr/local/sbin")
        } else if (mode == "hev") {
            listOf("up", "down", "gone", "stop").forEachIndexed { at, name -> args[2 + at] = "echo $name >> $ran" }
        } else {
            args[1] = "#!/bin/sh\necho cleanup >> $ran"
        }
        listOf("/bin/sh", "-c", "$before exec /bin/sh -c \"\$0\" \"\$@\"", run, "ghostlane-root", mode) + args
    }

    /** An `ip` for root's program: it keeps whether the interface was made, and touches nothing. */
    private fun stubs(): Path = work.resolve("stubs").also { dir ->
        Files.createDirectories(dir)
        val ip = dir.resolve("ip")
        Files.writeString(
            ip,
            "#!/bin/sh\ncase \"\$*\" in\n  'link show'*) [ -e $made ] ;;\n" +
                "  'tuntap add '*) : > $made ;;\n  'link del '*) rm -f $made ;;\nesac\n"
        )
        ip.toFile().setExecutable(true)
    }

    private val made = work.resolve("interface-made")

    private fun engineController(privilege: (List<String>) -> List<String> = granted(), readyTimeoutMs: Long = 10_000) =
        controller(privilege, readyTimeoutMs, present = { if (Files.exists(made)) setOf("ghostlane-app0") else emptySet() })

    @Test
    fun theEnginesTunnelIsUpOnceTheEngineHasTheInterfaceAndAsksForOnePassword(): Unit = runBlocking {
        linux()
        val controller = engineController()
        val tunnel = EngineTunnel(LinuxTunController.TUN_NAME)
        val says = tunnel.newRun()
        val start = async(Dispatchers.Default) { controller.startForEngine(tunnel, 1080, uid = "1000") }
        val routed = System.currentTimeMillis() + 10_000
        while ("up" !in scripts() && System.currentTimeMillis() < routed) delay(20)
        delay(300)
        assertFalse(start.isCompleted, "up before the engine had the interface")
        says(HostEvent.Tunnel(LinuxTunController.TUN_NAME, taken = true))
        val process = start.await()
        controller.stop(process)
        assertEquals(listOf("tun"), asked)
        assertEquals(listOf("up", "stop"), scripts())
        assertFalse(Files.exists(made), "the interface outlived the stop")
    }

    @Test
    fun anEngineThatDoesNotTakeTheInterfaceIsAFailedConnect(): Unit = runBlocking {
        linux()
        val controller = engineController(readyTimeoutMs = 700)
        val failed = assertFailsWith<IllegalStateException> {
            controller.startForEngine(EngineTunnel(LinuxTunController.TUN_NAME), 1080, uid = "1000")
        }
        assertEquals("the engine did not take ghostlane-app0", failed.message)
        assertEquals(listOf("up", "stop"), scripts())
    }

    @Test
    fun anInterfaceTheEngineLostEndsTheTunnelAsHevsDeathDoes(): Unit = runBlocking {
        linux()
        val controller = engineController()
        val tunnel = EngineTunnel(LinuxTunController.TUN_NAME)
        tunnel.newRun()(HostEvent.Tunnel(LinuxTunController.TUN_NAME, taken = true))
        val process = controller.startForEngine(tunnel, 1080, uid = "1000")
        // said by an engine on its way out while the interface stands: nothing happens
        assertFalse(controller.engineLost(process))
        assertTrue(process.isAlive)
        Files.delete(made)
        assertTrue(controller.engineLost(process))
        assertTrue(process.waitFor(15, java.util.concurrent.TimeUnit.SECONDS), "root's program did not end")
        assertEquals(listOf("up", "gone"), scripts())
        controller.stop(process)
        assertEquals(listOf("tun"), asked, "the stop after it asked again")
    }

    private fun refusing(exit: Int): (List<String>) -> List<String> = { command ->
        asked += command[4]
        listOf("/bin/sh", "-c", "echo 'Error executing command as another user: Request dismissed'; exit $exit")
    }

    private fun ip(present: () -> Set<String>): (List<String>) -> String? = { args ->
        val names = present()
        when {
            args.take(2) == listOf("link", "show") -> "found".takeIf { args[2] in names }
            args.first() == "rule" -> if (Files.exists(up)) "20:\tfrom all lookup 51820" else ""
            else -> if (Files.exists(up)) "default dev ghostlane-app0 scope link" else ""
        }
    }

    private fun controller(
        privilege: (List<String>) -> List<String>,
        readyTimeoutMs: Long = 10_000,
        present: () -> Set<String> = { if (Files.exists(up)) setOf("ghostlane-app0") else emptySet() }
    ) = LinuxTunController(
        addLog = { log += it },
        askingForPassword = { asking += it },
        privilege = privilege,
        ip = ip(present),
        appDir = { work },
        readyTimeoutMs = readyTimeoutMs
    )

    private fun scripts(): List<String> = if (Files.exists(ran)) Files.readAllLines(ran) else emptyList()

    @Test
    fun connectAndDisconnectAskForThePasswordOnce(): Unit = runBlocking {
        linux()
        val controller = controller(granted())
        val process = controller.start(hev, sha)
        controller.stop(process)

        assertEquals(listOf("hev"), asked, "the disconnect asked again")
        assertEquals(listOf("stop"), scripts())
        assertFalse(process.isAlive)
        assertEquals(listOf(true, false), asking, "the screen is told while the password is asked for, and no longer")
    }

    // The tunnel's own time limit starts when root's program has started, not when the question is put.
    @Test
    fun aSlowPasswordIsNotATunnelThatDidNotComeUp(): Unit = runBlocking {
        linux()
        val controller = controller(granted(before = "sleep 1.5;"), readyTimeoutMs = 1_000)
        val process = controller.start(hev, sha)
        controller.stop(process)
    }

    @Test
    fun aClosedPasswordQuestionIsARefusalAskedOnce(): Unit = runBlocking {
        linux()
        for (exit in listOf(126, 127)) {
            asked.clear()
            val controller = controller(refusing(exit))
            val refused = assertFailsWith<AdminRightsRefused> { controller.start(hev, sha) }

            assertEquals(ADMIN_RIGHTS_REFUSED_NO_PROXY, refused.message)
            assertTrue("Request dismissed" in refused.said, refused.said)
            assertEquals(listOf("hev"), asked)
            // the manager's own teardown of the failed start asks nothing either
            controller.stop(null)
            assertEquals(listOf("hev"), asked)
        }
    }

    // The same numbers from a program that did start as root are its own fault.
    @Test
    fun anExitOfThatNumberFromRootsOwnProgramIsNotARefusal() {
        assertEquals(null, refusalOf(127, "${LinuxRoot.ROOT}\nsh: sha256sum: not found"))
        assertEquals(null, refusalOf(1, "anything"))
        assertTrue(refusalOf(126, "") != null)
    }

    @Test
    fun aStartGivenUpWhileThePasswordIsAskedForEndsTheQuestion(): Unit = runBlocking {
        linux()
        var given = false
        val controller = controller(granted(before = "sleep 60;"))
        val started = System.currentTimeMillis()
        assertFailsWith<CancellationException> {
            controller.start(hev, sha, abandoned = { given.also { given = true } })
        }
        assertTrue(System.currentTimeMillis() - started < 15_000, "the wait was not given up")
        assertEquals(emptyList(), scripts())
        assertEquals(listOf("hev"), asked)
    }

    // What the previous version left, under its old names, is ended before the new tun.
    @Test
    fun aTunUnderTheOldNameIsEndedFirst(): Unit = runBlocking {
        linux()
        var old = true
        val privilege = granted()
        val controller = controller({ command ->
            if (command[4] == "cleanup") {
                old = false
                assertTrue("(ghostlane-app0|olcbox0)" in command.last() && "ip link del olcboxks0" in command.last())
            }
            privilege(command)
        }, present = {
            buildSet {
                if (old) addAll(listOf("olcbox0", "olcboxks0"))
                if (Files.exists(up)) add("ghostlane-app0")
            }
        })
        val process = controller.start(hev, sha)
        controller.stop(process)
        assertEquals(listOf("cleanup", "hev"), asked)
    }
}
