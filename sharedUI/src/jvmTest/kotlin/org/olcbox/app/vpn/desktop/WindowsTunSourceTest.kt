package org.olcbox.app.vpn.desktop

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
