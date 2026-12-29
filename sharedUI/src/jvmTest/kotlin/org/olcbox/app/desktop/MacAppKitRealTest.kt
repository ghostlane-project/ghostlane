package org.olcbox.app.desktop

import org.junit.Assume
import org.olcbox.app.ui.theme.Look
import org.olcbox.app.vpn.desktop.MacNativeBridge
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The activation policy on a real macOS, run by scripts/desktop-checks/mac-dock.sh
 * (MAC_DOCK_CHECK=1 and OLCBOX_NATIVE_BRIDGE, the dylib it built from the
 * app's Swift bridge), which fails a run in which a test was skipped. Anywhere
 * else each is skipped.
 *
 * What is read back is the system's: the application object's own answer and
 * NSRunningApplication's record of the process, never a variable of ours. A
 * call that did nothing leaves them where they were and the test fails.
 */
class MacAppKitRealTest {
    private val on = System.getenv("MAC_DOCK_CHECK") == "1" &&
        System.getProperty("os.name").lowercase().contains("mac")

    init {
        // The check built the bridge and names it; the app itself reads only its own jar.
        System.getenv("OLCBOX_NATIVE_BRIDGE")?.takeIf { it.isNotBlank() }?.let { MacNativeBridge.builtElsewhere = it }
    }

    /** NSRunningApplication follows the application object a moment later. */
    private fun settles(want: DockPolicy): Pair<DockPolicy?, DockPolicy?> {
        var seen: Pair<DockPolicy?, DockPolicy?> = null to null
        repeat(30) {
            seen = MacAppKit.applicationPolicy() to MacAppKit.systemPolicy()
            if (seen.first == want && seen.second == want) return seen
            Thread.sleep(100)
        }
        return seen
    }

    @Test
    fun theAppLeavesTheDockAndComesBack() {
        Assume.assumeTrue(on)
        assertTrue(MacAppKit.available, "the bridge is not loaded, or is one made before the dock functions (OLCBOX_NATIVE_BRIDGE names the one the check built)")

        assertTrue(MacAppKit.setPolicy(DockPolicy.Accessory), "the system did not read the accessory policy")
        assertEquals(DockPolicy.Accessory to DockPolicy.Accessory, settles(DockPolicy.Accessory))

        assertTrue(MacAppKit.setPolicy(DockPolicy.Regular), "the system did not read the regular policy")
        MacAppKit.activate()
        assertEquals(DockPolicy.Regular to DockPolicy.Regular, settles(DockPolicy.Regular))
    }

    /** The title bars and dialogs follow a change of the look while the app runs. */
    @Test
    fun theAppearanceIsTheOneAskedFor() {
        Assume.assumeTrue(on)
        for (look in listOf(Look.Light, Look.Dark, Look.System)) {
            MacAppKit.setLook(look)
            var tries = 0
            while (MacAppKit.look() != look && tries++ < 30) Thread.sleep(100)
            assertEquals(look, MacAppKit.look())
        }
    }

    @Test
    fun theReadingsDifferWhenThePolicyDoes() {
        Assume.assumeTrue(on)
        assertTrue(MacAppKit.setPolicy(DockPolicy.Regular))
        val regular = settles(DockPolicy.Regular)
        assertTrue(MacAppKit.setPolicy(DockPolicy.Accessory))
        val accessory = settles(DockPolicy.Accessory)
        try {
            assertNotNull(regular.first)
            assertNotNull(accessory.first)
            assertFalse(regular.first == accessory.first, "the application object reads the same either way")
            assertFalse(regular.second == accessory.second, "the system reads the same either way")
        } finally {
            MacAppKit.setPolicy(DockPolicy.Regular)
        }
    }
}
