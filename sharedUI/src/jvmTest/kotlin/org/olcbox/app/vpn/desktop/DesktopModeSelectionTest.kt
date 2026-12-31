package org.olcbox.app.vpn.desktop

import org.olcbox.app.vpn.DesktopMode
import org.olcbox.app.vpn.desktop.engine.DesktopRulesHome
import org.olcbox.app.vpn.desktop.engine.desktopRulesHome
import org.olcbox.app.vpn.macOsModeFor
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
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
     * Every room of the engine's stands behind a front, in proxy mode as in a tunnel, at the start and
     * when a session goes to it: a room's own listener speaks SOCKS5 alone, Chrome and Edge go past a
     * proxy whose entry carries a login, and a tunnel is served by the front's core.
     */
    @Test
    fun aRoomStandsBehindAFrontInEveryMode() {
        // The manager cannot be started in a test: what it does is read.
        val manager = File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText()
        assertTrue("val frontInRoom = isOlcrtc && hasCore(location)" in manager)
        assertTrue("|| outsideApps.isNotEmpty() || frontInRoom" in manager)
        assertTrue("|| outsideApps.isNotEmpty() || (isOlcrtc && hasCore(location))" in manager)
        assertTrue("location.kind != LocationKind.Olcrtc || engine.room.frontInRoomFor(location)" in manager)
    }

    @Test
    fun theRulesAskedForAreTheEnginesCoresInEveryMode() {
        assertEquals(DesktopRulesHome.Core, desktopRulesHome(needsRules = true))
    }
}
