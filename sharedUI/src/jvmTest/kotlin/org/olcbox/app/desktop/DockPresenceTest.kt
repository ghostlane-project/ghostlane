package org.olcbox.app.desktop

import org.junit.Assume
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DockPresenceTest {
    private fun wanted(
        os: DesktopOs = DesktopOs.MacOS,
        hide: Boolean = true,
        open: Boolean = false,
        tray: Boolean = true,
    ) = DockPresence.wanted(os, hide, open, tray)

    @Test
    fun withTheSettingOnAClosedWindowAndATrayTheAppLeavesTheDock() {
        assertEquals(DockPolicy.Accessory, wanted())
    }

    @Test
    fun anOpenWindowIsAlwaysInTheDock() {
        assertEquals(DockPolicy.Regular, wanted(open = true))
        assertEquals(DockPolicy.Regular, wanted(open = true, hide = false))
    }

    @Test
    fun withTheSettingOffTheAppNeverLeavesTheDock() {
        assertEquals(DockPolicy.Regular, wanted(hide = false))
        assertEquals(DockPolicy.Regular, wanted(hide = false, open = true, tray = false))
    }

    @Test
    fun withNoTrayTheAppNeverLeavesTheDock() {
        assertEquals(DockPolicy.Regular, wanted(tray = false))
        assertEquals(DockPolicy.Regular, wanted(tray = false, open = true))
    }

    @Test
    fun offMacOSNothingIsWanted() {
        for (os in listOf(DesktopOs.Windows, DesktopOs.Linux, DesktopOs.Other)) {
            for (hide in listOf(true, false)) for (open in listOf(true, false)) for (tray in listOf(true, false)) {
                assertNull(wanted(os, hide, open, tray), "$os hide=$hide open=$open tray=$tray")
            }
        }
    }

    @Test
    fun everyCombinationOnAMacLeavesTheDockOnlyForTheOneCase() {
        for (hide in listOf(true, false)) for (open in listOf(true, false)) for (tray in listOf(true, false)) {
            val hidden = wanted(DesktopOs.MacOS, hide, open, tray) == DockPolicy.Accessory
            assertEquals(hide && !open && tray, hidden, "hide=$hide open=$open tray=$tray")
        }
    }

    private class Recorder(var takes: Boolean = true) : ActivationBackend {
        val calls = mutableListOf<String>()
        override fun setPolicy(policy: DockPolicy): Boolean {
            calls += "set:$policy"
            return takes
        }
        override fun activate() {
            calls += "activate"
        }
    }

    @Test
    fun offMacOSNoCallIsEverMade() {
        for (os in listOf(DesktopOs.Windows, DesktopOs.Linux, DesktopOs.Other)) {
            val backend = Recorder()
            val dock = DockController(os, backend)
            assertTrue(dock.update(hideWhenClosed = true, windowOpen = false, trayPresent = true))
            assertTrue(dock.update(hideWhenClosed = true, windowOpen = true, trayPresent = true))
            assertEquals(emptyList(), backend.calls, "$os")
        }
    }

    @Test
    fun withTheSettingOffAMacIsNeverTouched() {
        val backend = Recorder()
        val dock = DockController(DesktopOs.MacOS, backend)
        dock.update(hideWhenClosed = false, windowOpen = true, trayPresent = true)
        dock.update(hideWhenClosed = false, windowOpen = false, trayPresent = true)
        assertEquals(emptyList(), backend.calls, "not even an activation that would take the focus at launch")
    }

    @Test
    fun withNoTrayAMacIsNeverTouched() {
        val backend = Recorder()
        val dock = DockController(DesktopOs.MacOS, backend)
        dock.update(hideWhenClosed = true, windowOpen = false, trayPresent = false)
        assertEquals(emptyList(), backend.calls)
    }

    @Test
    fun closingLeavesTheDockAndOpeningComesBackAndTakesTheFocus() {
        val backend = Recorder()
        val dock = DockController(DesktopOs.MacOS, backend)
        dock.update(hideWhenClosed = true, windowOpen = true, trayPresent = true)
        assertEquals(emptyList(), backend.calls)
        dock.update(hideWhenClosed = true, windowOpen = false, trayPresent = true)
        dock.update(hideWhenClosed = true, windowOpen = false, trayPresent = true)
        assertEquals(listOf("set:Accessory"), backend.calls, "asked once, not on every update")
        dock.update(hideWhenClosed = true, windowOpen = true, trayPresent = true)
        assertEquals(listOf("set:Accessory", "set:Regular", "activate"), backend.calls)
    }

    @Test
    fun turningTheSettingOffWhileHiddenComesBack() {
        val backend = Recorder()
        val dock = DockController(DesktopOs.MacOS, backend)
        dock.update(hideWhenClosed = true, windowOpen = false, trayPresent = true)
        dock.update(hideWhenClosed = false, windowOpen = false, trayPresent = true)
        assertEquals(listOf("set:Accessory", "set:Regular", "activate"), backend.calls)
    }

    @Test
    fun aRefusedReturnToTheDockIsReportedAndTriedAgain() {
        val backend = Recorder()
        val dock = DockController(DesktopOs.MacOS, backend)
        dock.update(hideWhenClosed = true, windowOpen = false, trayPresent = true)
        backend.takes = false
        assertFalse(dock.update(hideWhenClosed = true, windowOpen = true, trayPresent = true))
        assertEquals(listOf("set:Accessory", "set:Regular"), backend.calls, "no activation of a policy that was not taken")
        backend.takes = true
        assertTrue(dock.update(hideWhenClosed = true, windowOpen = true, trayPresent = true))
        assertEquals(listOf("set:Accessory", "set:Regular", "set:Regular", "activate"), backend.calls)
    }

    @Test
    fun aRefusedLeaveKeepsTheAppInTheDock() {
        val backend = Recorder(takes = false)
        val dock = DockController(DesktopOs.MacOS, backend)
        assertFalse(dock.update(hideWhenClosed = true, windowOpen = false, trayPresent = true))
        backend.takes = true
        dock.update(hideWhenClosed = true, windowOpen = true, trayPresent = true)
        assertEquals(listOf("set:Accessory"), backend.calls, "still regular, so opening asks for nothing")
    }

    @Test
    fun offMacOSAppKitIsNotReachedAtAll() {
        Assume.assumeFalse(System.getProperty("os.name").lowercase().contains("mac"))
        assertFalse(MacAppKit.available)
        assertFalse(MacAppKit.setPolicy(DockPolicy.Accessory))
        assertNull(MacAppKit.applicationPolicy())
    }
}
