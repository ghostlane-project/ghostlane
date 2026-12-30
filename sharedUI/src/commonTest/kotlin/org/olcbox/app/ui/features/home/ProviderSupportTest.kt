package org.olcbox.app.ui.features.home

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.ui.features.locations.LocationItem
import org.olcbox.app.vpn.ADMIN_PASSWORD_AHEAD
import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC
import org.olcbox.app.vpn.OlcrtcFailure
import org.olcbox.app.vpn.VpnStatus
import org.olcbox.app.vpn.isKillSwitchHoldSentence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** After a connection failed: whether its list's provider is offered, and at what address. */
class ProviderSupportTest {
    private fun server(supportUrl: String?, id: String = "a") = LocationItem(
        storageId = id,
        fullName = "Berlin",
        config = LocationConfig(name = "Berlin"),
        subscriptionUrl = "https://lists.example.org/sub",
        metadata = LocationMetadata(subscription = SubscriptionMetadata(supportUrl = supportUrl))
    )

    private fun state(failure: String?, supportUrl: String? = "https://t.me/example", blocked: String? = null) =
        HomeScreenState(
            isVpnConnected = false,
            selectedLocation = server(supportUrl),
            configData = LocationConfig(),
            shouldShowConfigInvalidReminder = false,
            canStartVpn = blocked == null,
            startBlockedReason = blocked
        ).let { if (failure == null) it else it.failed(failure) }

    @Test fun aFailedConnectionOffersTheListsProvider() {
        assertEquals("https://t.me/example", state(OlcrtcFailure.GENERIC).providerSupportUrl)
        assertEquals("https://t.me/example", state("the server said no").providerSupportUrl)
    }

    @Test fun nothingFailedNothingOffered() {
        assertNull(state(null).providerSupportUrl)
        assertNull(state(null, blocked = "This server is incomplete").providerSupportUrl)
    }

    @Test fun aListWithoutSupportOffersNone() {
        assertNull(state(OlcrtcFailure.GENERIC, supportUrl = null).providerSupportUrl)
        assertNull(state(null).copy(selectedLocation = null).failed(OlcrtcFailure.GENERIC).providerSupportUrl)
    }

    /** The rules of the list's own support button. */
    @Test fun onlyAnAddressTheSupportButtonOpensIsOffered() {
        assertNull(state(OlcrtcFailure.GENERIC, supportUrl = "file:///etc/hosts").providerSupportUrl)
        assertNull(state(OlcrtcFailure.GENERIC, supportUrl = "https://user@example.org").providerSupportUrl)
    }

    /** Another list's server is picked while the words of this one's failure are still up. */
    @Test fun theProviderIsTheFailedServersAndNotTheOnePickedAfter() {
        val picked = server("https://t.me/another", id = "b")
        val failed = state(OlcrtcFailure.GENERIC).copy(selectedLocation = picked)
        assertEquals("https://t.me/example", failed.providerSupportUrl)
        // The platform says the same failure again, as it does to every screen that asks.
        assertEquals("https://t.me/example", failed.failed(OlcrtcFailure.GENERIC).providerSupportUrl)
        // The next attempt is the picked server's, and so is its failure, in the same words.
        val next = failed.applying(VpnStatus.Connecting).applying(VpnStatus.Error("tunnel failed"))
        assertEquals(OlcrtcFailure.GENERIC, next.failure)
        assertEquals("https://t.me/another", next.providerSupportUrl)
    }

    /** What lies with this device is no matter for a provider, and with no network a page would not open either. */
    @Test fun aCauseOfThisDevicesIsNoMatterForTheProvider() {
        for (cause in OlcrtcFailure.OF_THIS_DEVICE + KILL_SWITCH_HOLDS_TRAFFIC) assertNull(state(cause).providerSupportUrl, cause)
        for (cause in NOTICES.keys - OlcrtcFailure.OF_THIS_DEVICE) {
            if (cause == ADMIN_PASSWORD_AHEAD || cause.isKillSwitchHoldSentence()) continue
            assertEquals("https://t.me/example", state(cause).providerSupportUrl, cause)
        }
        assertEquals("https://t.me/example", state("Cannot start Berlin: the link asks for a disguise").providerSupportUrl)
    }
}
