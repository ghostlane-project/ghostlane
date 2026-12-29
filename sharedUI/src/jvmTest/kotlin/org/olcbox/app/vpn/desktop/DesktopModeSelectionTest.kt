package org.olcbox.app.vpn.desktop

import org.olcbox.app.vpn.DesktopMode
import org.olcbox.app.vpn.desktop.engine.DesktopRulesHome
import org.olcbox.app.vpn.desktop.engine.desktopRulesHome
import org.olcbox.app.vpn.desktop.engine.loginNeedsFront
import org.olcbox.app.vpn.macOsModeFor
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopModeSelectionTest {

    @Test
    fun onlyAnApprovedDaemonEarnsTunMode() {
        assertEquals(DesktopMode.MacTun, macOsModeFor(MacOsTunnelDaemon.Registration.Enabled))
    }

    @Test
    fun everyOtherDaemonStateKeepsTodaysProxyBehaviour() {
        // A user who never installs the daemon must see no change at all — not a
        // failure on connect, not a prompt, nothing.
        for (state in listOf(
            MacOsTunnelDaemon.Registration.NotRegistered,
            MacOsTunnelDaemon.Registration.RequiresApproval,
            MacOsTunnelDaemon.Registration.NotFound,
            MacOsTunnelDaemon.Registration.Unsupported,
        )) {
            assertEquals(DesktopMode.SystemProxy, macOsModeFor(state), "state $state")
        }
    }

    @Test
    fun withNoRulesAskedForNothingRoutes() {
        assertEquals(DesktopRulesHome.Nowhere, desktopRulesHome(needsRules = false))
    }

    /** Chrome and Edge go past a proxy whose entry carries a login, every site by the real address. */
    @Test
    fun aRoomThatAsksForALoginStandsBehindAFrontInProxyMode() {
        assertTrue(loginNeedsFront(isRoom = true, byProxy = true, username = "user"))
        assertFalse(loginNeedsFront(isRoom = true, byProxy = true, username = " "), "a blank name is no login")
        assertFalse(loginNeedsFront(isRoom = true, byProxy = false, username = "user"), "a tunnel signs in itself")
        assertFalse(loginNeedsFront(isRoom = false, byProxy = true, username = "user"), "a line's core asks for none")
        // The manager cannot be started in a test: what it does with the answer is read.
        val manager = File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText()
        assertTrue("loginNeedsFront(isOlcrtc, desktopMode == DesktopMode.SystemProxy, socksSettings.username)" in manager)
        assertTrue("|| frontForLogin" in manager)
    }

    @Test
    fun theRulesAskedForAreTheEnginesCoresInEveryMode() {
        assertEquals(DesktopRulesHome.Core, desktopRulesHome(needsRules = true))
    }
}
