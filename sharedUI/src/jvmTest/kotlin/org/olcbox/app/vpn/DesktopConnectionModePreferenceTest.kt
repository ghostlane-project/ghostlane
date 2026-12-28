package org.olcbox.app.vpn

import org.olcbox.app.vpn.desktop.MacOsTunnelDaemon
import org.olcbox.app.data.device.routingRegionFor
import org.olcbox.app.data.device.systemRegion
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.desktop.DesktopOs
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopConnectionModePreferenceTest {
    private val tun = DesktopConnectionModeOption(DesktopConnectionMode.Tun, "System-wide tunnel", "")
    private val proxy = DesktopConnectionModeOption(DesktopConnectionMode.Proxy, "Proxy", "")

    @Test fun thePickIsTheAnswerWhenItCanBe() {
        assertEquals(proxy, DesktopConnectionModePreference.effective(listOf(tun, proxy), DesktopConnectionMode.Proxy))
        assertEquals(tun, DesktopConnectionModePreference.effective(listOf(tun, proxy), DesktopConnectionMode.Tun))
    }

    @Test fun aTunnelNotYetApprovedFallsBackToTheProxy() {
        val unapproved = tun.copy(enabled = false, disabledReason = "Install the system-wide tunnel below first")
        assertEquals(proxy, DesktopConnectionModePreference.effective(listOf(unapproved, proxy), DesktopConnectionMode.Tun))
    }

    @Test fun theOnlyOptionIsTheAnswerEvenWhenItIsNotThePick() {
        assertEquals(tun, DesktopConnectionModePreference.effective(listOf(tun), DesktopConnectionMode.Proxy))
    }

    @Test fun onlyTheWindowsTunnelCannotRoute() {
        assertNull(routingUnavailableReasonFor(DesktopOs.MacOS, DesktopConnectionMode.Tun))
        assertNull(routingUnavailableReasonFor(DesktopOs.MacOS, DesktopConnectionMode.Proxy))
        assertNull(routingUnavailableReasonFor(DesktopOs.Windows, DesktopConnectionMode.Proxy))
        assertNull(routingUnavailableReasonFor(DesktopOs.Linux, DesktopConnectionMode.Tun))
        assertNull(routingUnavailableReasonFor(DesktopOs.Linux, null))
        assertEquals(WINDOWS_TUNNEL_CARRIES_ALL, routingUnavailableReasonFor(DesktopOs.Windows, DesktopConnectionMode.Tun))
        assertEquals(WINDOWS_TUNNEL_CARRIES_ALL, routingUnavailableReasonFor(DesktopOs.Windows, null))
    }

    /** The Linux tunnel routes in olcRTC rooms only, and says so; "only blocked sites" would change nothing there. */
    @Test fun linuxSaysItRoutesInRoomsAndOffersNoBlockedOnly() {
        assertEquals(LINUX_TUNNEL_ROOMS_ONLY, routingNoteFor(DesktopOs.Linux))
        assertEquals(RoutingMode.entries - RoutingMode.BlockedOnly, routingModesFor(DesktopOs.Linux))
        for (os in listOf(DesktopOs.MacOS, DesktopOs.Windows, DesktopOs.Other)) {
            assertNull(routingNoteFor(os), "$os")
            assertEquals(RoutingMode.entries, routingModesFor(os), "$os")
        }
    }

    /**
     * A new install takes its country's bypass only where the mode acts in every
     * connection: the Mac's proxy and tunnel. The Windows tunnel carries
     * everything, and the Linux tunnel routes in rooms alone.
     */
    // The region setting and the language are two settings on a Mac.
    @Test
    fun theRegionIsTheRegionSettingsAndNotTheLanguages() {
        val language = Locale.getDefault()
        val formats = Locale.getDefault(Locale.Category.FORMAT)
        try {
            Locale.setDefault(Locale.US)
            Locale.setDefault(Locale.Category.FORMAT, Locale.forLanguageTag("en-RU"))
            assertEquals("RU", systemRegion())
        } finally {
            Locale.setDefault(language)
            Locale.setDefault(Locale.Category.FORMAT, formats)
        }
    }

    @Test fun onlyTheMacStartsWithTheCountrysSitesDirect() {
        assertEquals("RU", routingRegionFor(DesktopOs.MacOS, "RU"))
        for (os in listOf(DesktopOs.Windows, DesktopOs.Linux, DesktopOs.Other)) {
            assertNull(routingRegionFor(os, "RU"), "$os")
        }
    }

    /** A kill switch is offered where the app owns one: a switch shown elsewhere would do nothing. */
    @Test fun aKillSwitchIsOfferedWhereTheAppOwnsOne() {
        assertTrue(killSwitchOfferedOn(DesktopOs.Linux))
        for (os in listOf(DesktopOs.Windows, DesktopOs.Other)) {
            assertFalse(killSwitchOfferedOn(os), "$os")
            assertFalse(killSwitchOfferedOn(os, macTunnelInstalled = true), "$os")
        }
    }

    /** The Mac's block is its tunnel helper's to hold, and stands behind a tunnel only the helper can start. */
    @Test fun aMacOffersItOnceItsTunnelHelperIsInstalled() {
        assertFalse(killSwitchOfferedOn(DesktopOs.MacOS))
        assertTrue(killSwitchOfferedOn(DesktopOs.MacOS, macTunnelInstalled = true))
    }

    @Test
    fun aMacTooOldForTheHelperIsToldSoAndNotSentToInstallIt() {
        val unsupported = MacOsTunnelDaemon.Registration.Unsupported
        assertEquals(MAC_TUNNEL_NEEDS_13, macTunnelDisabledReason(unsupported, "12.7.4"))
        assertEquals(MAC_TUNNEL_NEEDS_13, macTunnelDisabledReason(unsupported, "11.0"))
        val install = "Install the system-wide tunnel first"
        assertEquals(install, macTunnelDisabledReason(MacOsTunnelDaemon.Registration.NotRegistered, "14.1"))
        // A build without the helper's bridge says Unsupported too, on any macOS.
        assertEquals(install, macTunnelDisabledReason(unsupported, "14.1"))
        assertEquals(install, macTunnelDisabledReason(unsupported, ""))
    }
}
