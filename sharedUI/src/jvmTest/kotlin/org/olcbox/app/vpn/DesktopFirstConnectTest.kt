package org.olcbox.app.vpn

import org.olcbox.app.desktop.DesktopOs
import org.olcbox.app.ui.components.ComputerConnect
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopFirstConnectTest {
    @Test fun theNoteFollowsTheModeInForce() {
        assertEquals(ComputerConnect.WholeWindows, computerConnectFor(DesktopOs.Windows, DesktopConnectionMode.Tun))
        assertEquals(ComputerConnect.WholeLinux, computerConnectFor(DesktopOs.Linux, DesktopConnectionMode.Tun))
        assertEquals(ComputerConnect.WholeMac, computerConnectFor(DesktopOs.MacOS, DesktopConnectionMode.Tun))
        assertEquals(ComputerConnect.Proxy, computerConnectFor(DesktopOs.Windows, DesktopConnectionMode.Proxy))
        assertEquals(ComputerConnect.Proxy, computerConnectFor(DesktopOs.MacOS, DesktopConnectionMode.Proxy))
    }
}
