package org.olcbox.app.vpn

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.net.LocationKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoreTunnelTest {
    @Test
    fun theCoreServesEveryLineOfItsOwnInVpnMode() {
        for (kind in LocationKind.entries) {
            val location = LocationConfig(kind = kind)
            assertEquals(kind != LocationKind.Olcrtc, CoreTunnel.serves(tunMode = true, location), "$kind")
            assertFalse(CoreTunnel.serves(tunMode = false, location), "$kind in proxy mode")
        }
    }

    @Test
    fun theInterfaceOfACoreTakesLargePackets() {
        assertEquals(9000, CoreTunnel.mtu(coreServes = true))
        assertEquals(1500, CoreTunnel.mtu(coreServes = false))
    }

    @Test
    fun theCoresCountersAreReadAsHevsAre() {
        // packets the apps sent, their bytes, then what they were sent
        assertContentEquals(longArrayOf(3, 400, 5000, 5000), CoreTunnel.stats(3, 400, 5000))
    }

    @Test
    fun aCoreIsHandedEachInterfaceOnce() {
        val handover = CoreHandover()
        val first = Any()
        val second = Any()
        assertTrue(handover.isDue(first))
        handover.handed(first)
        assertFalse(handover.isDue(first))
        assertTrue(handover.isDue(second))
        handover.handed(second)
        assertTrue(handover.isDue(first))
        handover.coreChanged()
        assertTrue(handover.isDue(second), "a core that started anew has no interface")
    }
}
