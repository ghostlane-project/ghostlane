package org.olcbox.app.ui.features.home

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.ui.features.locations.LocationItem
import org.olcbox.app.vpn.KILL_SWITCH_HOLDS_TRAFFIC
import org.olcbox.app.vpn.OlcrtcFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** After a connection failed: whether its list's provider is offered, and at what address. */
class ProviderSupportTest {
    private fun server(supportUrl: String?) = LocationItem(
        storageId = "a",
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
            startBlockedReason = blocked,
            failure = failure
        )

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
        assertNull(state(OlcrtcFailure.GENERIC).copy(selectedLocation = null).providerSupportUrl)
    }

    /** The rules of the list's own support button. */
    @Test fun onlyAnAddressTheSupportButtonOpensIsOffered() {
        assertNull(state(OlcrtcFailure.GENERIC, supportUrl = "file:///etc/hosts").providerSupportUrl)
        assertNull(state(OlcrtcFailure.GENERIC, supportUrl = "https://user@example.org").providerSupportUrl)
    }

    /** With no network, or the kill switch holding it, a page would not open and the provider is not the cause. */
    @Test fun noNetworkIsNoMatterForTheProvider() {
        assertNull(state(OlcrtcFailure.NO_NETWORK).providerSupportUrl)
        assertNull(state(KILL_SWITCH_HOLDS_TRAFFIC).providerSupportUrl)
    }
}
