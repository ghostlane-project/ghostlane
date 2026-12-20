package org.olcbox.app.vpn.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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

    @Test fun withoutItTheConfigIsWhatItWas() {
        val off = WindowsTunController.hevConfig(login)
        assertFalse("source-in-username" in off)
        assertEquals(off, WindowsTunController.hevConfig(login.copy(sourceInUsername = false)))
        // No login, no key: the key has nothing to ride on.
        val bare = WindowsTunController.hevConfig(WindowsTunPlan(socksPort = 4321, sourceInUsername = true))
        assertFalse("source-in-username" in bare)
    }
}
