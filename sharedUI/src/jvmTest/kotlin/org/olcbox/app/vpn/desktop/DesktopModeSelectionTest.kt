package org.olcbox.app.vpn.desktop

import org.olcbox.app.vpn.DesktopMode
import org.olcbox.app.vpn.desktop.engine.DesktopRulesHome
import org.olcbox.app.vpn.desktop.engine.desktopRulesHome
import org.olcbox.app.vpn.desktop.engine.roomNeedsFront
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

    /**
     * In proxy mode every room stands behind a front: a room's listener speaks SOCKS5 alone, and Chrome
     * and Edge go past a proxy whose entry carries a login.
     */
    @Test
    fun aRoomStandsBehindAFrontInProxyMode() {
        assertTrue(roomNeedsFront(isRoom = true, byProxy = true))
        assertFalse(roomNeedsFront(isRoom = true, byProxy = false), "a tunnel signs in itself")
        assertFalse(roomNeedsFront(isRoom = false, byProxy = true), "a line's core speaks both")
        // The manager cannot be started in a test: what it does with the answer is read.
        val manager = File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText()
        assertTrue("roomNeedsFront(isOlcrtc, desktopMode == DesktopMode.SystemProxy)" in manager)
        assertTrue("|| roomFront" in manager)
    }

    @Test
    fun theRulesAskedForAreTheEnginesCoresInEveryMode() {
        assertEquals(DesktopRulesHome.Core, desktopRulesHome(needsRules = true))
    }
}
