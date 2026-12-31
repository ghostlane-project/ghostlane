package org.olcbox.app.vpn.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** hev's login names each flow's program-side source only when the plan asks; runs on every OS. */
class WindowsTunSourceTest {
    private val login = WindowsTunPlan(socksPort = 4321, username = "gl", password = "pw")

    @Test fun theKeyIsWrittenOnlyWithTheLoginAndOnlyWhenAsked() {
        val on = WindowsTunController.hevConfig(login.copy(sourceInUsername = true))
        assertTrue("  source-in-username: true" in on)
        val lines = on.lines()
        val at = lines.indexOf("  source-in-username: true")
        assertEquals("  password: 'pw'", lines[at - 1], "right after the password line")
        assertTrue(at < lines.indexOf("mapdns:"), "inside the socks5 block")
    }

    /**
     * A source test: the manager cannot be started in a test. Where another program takes the engine's
     * connections over, what it dials for a line has to get past the tunnel, whenever that line came.
     */
    @Test fun aLaterLinesServerIsLetPastTheTunnelToo() {
        val manager = File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText().replace("\r\n", "\n") // Windows checks it out with both
        fun part(from: String, to: String) = manager.substringAfter(from).substringBefore(to).also { assertTrue(it.length < 6_000, from) }

        assertTrue("beforeLaunch = { server, second -> spareServersPastTun(heldServers(location.rawLink, server, second)) }" in part("            LineRequest(", "\n        )\n"), "before the line's program runs")
        assertTrue(
            "spareServersPastTun(windowsSpared(line.location))" in
                part("private suspend fun startDeadProcesses(", "\n    }\n"),
            "a line that runs already, when that program was heard of later"
        )
        val spare = part("private suspend fun spareServersPastTun(", "\n    }\n")
        assertTrue("if (!takeoverKnown || servers.isEmpty()) return" in spare, "nobody else waits for a route")
        assertTrue("windowsTunController.spare(servers.map { it.address })" in spare, "in one call, or the second takes the first one's place")
        assertTrue("windowsTunController.permitServers(servers)" in spare)

        val look = part("for (step in toTry.steps) {", "when (tryBehindTun(")
        assertTrue("!(line.desktopMode == DesktopMode.WindowsTun && takenOver != null)" in look, "a probe has no route past the tunnel")
        assertTrue("roomTakenOver = takenOver != null && location.kind == LocationKind.Olcrtc" in manager)
    }

    /**
     * A source test, as the one above. A core line dials for the first time in the check of its tunnel, so that
     * is when the program is first heard of: the check is made again with the server let past, and what was heard
     * outlives the session, or no connect after it would come up either.
     */
    @Test fun aFirstConnectIsCheckedAgainOnceThatProgramIsHeardOf() {
        val manager = File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText().replace("\r\n", "\n")
        val start = manager.substringAfter("private suspend fun startDesktopMode(").substringBefore("private suspend fun startLinuxTun(")
        val check = start.substringAfter("var exit = verify()").substringBefore("val transport = when (desktopMode)")
        assertTrue("exit == null && desktopMode == DesktopMode.WindowsTun && takeoverKnown && !spareAtStart" in check)
        val spared = check.indexOf("spareServersPastTun(windowsSpared(location))")
        assertTrue(spared in 0 until check.indexOf("exit = verify()"), "the way first, then the check")
        assertTrue("takeoverKnown = false" !in manager.substringAfter("private var takeoverKnown = false"), "a new session forgets nothing")
        assertTrue("if (!takeoverKnown) return emptyList()" in manager, "the next tunnel is made with the way from the start")
    }

    /**
     * A source test, as the one above. A tunnel that started in a room came up without the guard, so
     * Windows went on asking the network's own resolver for every name (ghostlane-project/ghostlane#413).
     */
    @Test fun namesAreGuardedInTheTunnelWhateverTheFirstLineIs() {
        assertTrue(WindowsTunPlan(socksPort = 1).dnsGuard, "a plan guards the names unless it is told not to")
        val manager = File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText()
        assertTrue("WindowsTunPlan(" in manager)
        assertTrue("dnsGuard" !in manager, "and the app never tells it not to")
    }

    /** hev.yml as the version before the key wrote it, for the same plan: fixed text. */
    private val withLoginAsBefore = """tunnel:
  name: Ghostlane-Tun
  mtu: 1500
  ipv4: 198.18.0.1

socks5:
  address: 127.0.0.1
  port: 4321
  username: 'gl'
  password: 'pw'
  udp: 'tcp'
  pipeline: false

mapdns:
  address: 1.1.1.1
  port: 53
  network: 100.64.0.0
  netmask: 255.192.0.0
  cache-size: 10000

misc:
  task-stack-size: 24576
  tcp-buffer-size: 4096
  max-session-count: 1200
  connect-timeout: 10000
  tcp-read-write-timeout: 300000
  udp-read-write-timeout: 60000
  log-file: stderr
  log-level: warn
"""

    private val withoutLoginAsBefore = """tunnel:
  name: Ghostlane-Tun
  mtu: 1500
  ipv4: 198.18.0.1

socks5:
  address: 127.0.0.1
  port: 4321
  udp: 'tcp'
  pipeline: false

mapdns:
  address: 1.1.1.1
  port: 53
  network: 100.64.0.0
  netmask: 255.192.0.0
  cache-size: 10000

misc:
  task-stack-size: 24576
  tcp-buffer-size: 4096
  max-session-count: 1200
  connect-timeout: 10000
  tcp-read-write-timeout: 300000
  udp-read-write-timeout: 60000
  log-file: stderr
  log-level: warn
"""

    @Test fun withoutItTheConfigIsWhatItWas() {
        assertEquals(withLoginAsBefore, WindowsTunController.hevConfig(login))
        assertEquals(withLoginAsBefore, WindowsTunController.hevConfig(login.copy(sourceInUsername = false)))
        // No login, no key: the key has nothing to ride on.
        val bare = WindowsTunController.hevConfig(WindowsTunPlan(socksPort = 4321, sourceInUsername = true))
        assertEquals(withoutLoginAsBefore, bare)
    }
}
