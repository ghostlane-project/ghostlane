package org.olcbox.app.vpn

import kotlin.test.Test
import kotlin.test.assertEquals

class UpstreamNetworkSelectorTest {

    @Test
    fun mobileDataTakesThePlaceOfALostWifiAfterAShortWait() {
        val wifi = UpstreamTransport.Wifi
        val cellular = UpstreamTransport.Cellular
        assertEquals(400L, UpstreamSettling.waitMs(wifi, previousIsGone = true, next = cellular))
        // A Wi-Fi that is only weaker, one that comes back, a network after none or after mobile data.
        assertEquals(1_500L, UpstreamSettling.waitMs(wifi, previousIsGone = false, next = cellular))
        assertEquals(1_500L, UpstreamSettling.waitMs(wifi, previousIsGone = true, next = wifi))
        assertEquals(1_500L, UpstreamSettling.waitMs(cellular, previousIsGone = true, next = wifi))
        assertEquals(1_500L, UpstreamSettling.waitMs(null, previousIsGone = true, next = cellular))
        assertEquals(1_500L, UpstreamSettling.waitMs(wifi, previousIsGone = true, next = UpstreamTransport.Other))
    }

    @Test
    fun prefersActiveUnvalidatedCellularOverInactiveValidatedWifi() {
        val candidates = listOf(
            UpstreamCandidate(
                isActive = false,
                isValidated = true,
                transport = UpstreamTransport.Wifi
            ),
            UpstreamCandidate(
                isActive = true,
                isValidated = false,
                transport = UpstreamTransport.Cellular
            )
        )

        assertEquals(1, UpstreamNetworkSelector.selectIndex(candidates))
    }

    @Test
    fun prefersValidatedWhenCandidatesHaveSameActivityAndTransport() {
        val candidates = listOf(
            UpstreamCandidate(
                isActive = false,
                isValidated = false,
                transport = UpstreamTransport.Cellular
            ),
            UpstreamCandidate(
                isActive = false,
                isValidated = true,
                transport = UpstreamTransport.Cellular
            )
        )

        assertEquals(1, UpstreamNetworkSelector.selectIndex(candidates))
    }
}
