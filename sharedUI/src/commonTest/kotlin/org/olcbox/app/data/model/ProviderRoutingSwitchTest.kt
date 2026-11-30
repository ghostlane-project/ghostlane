package org.olcbox.app.data.model

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The user's own switch for a provider's routing, kept per list by address. */
class ProviderRoutingSwitchTest {
    private val gone = "https://gone.example/sub"
    private val kept = "https://kept.example/sub"

    @Test fun aListIsOnUntilTheUserSwitchesItOff() {
        val settings = SubscriptionSettings()
        assertTrue(settings.providerRoutingOn(kept))
        assertFalse(settings.withProviderRouting(kept, on = false).providerRoutingOn(kept))
        assertTrue(settings.withProviderRouting(kept, on = false).withProviderRouting(kept, on = true).providerRoutingOn(kept))
    }

    @Test fun theOffSetSurvivesNormalizedWithItsAddressesTrimmed() {
        val settings = SubscriptionSettings(providerRoutingOffUrls = setOf("  $kept  ", "   ")).normalized()
        assertEquals(setOf(kept), settings.providerRoutingOffUrls)
    }

    @Test fun removingAListTakesItsSwitchWithIt() {
        val settings = SubscriptionSettings(providerRoutingOffUrls = setOf(gone, kept)).withoutSubscription(gone)
        assertEquals(setOf(kept), settings.providerRoutingOffUrls)
    }

    @Test fun oldStoredSettingsWithoutTheKeyReadAsNothingSwitchedOff() {
        val settings = Json { ignoreUnknownKeys = true }.decodeFromString(SubscriptionSettings.serializer(), """{"auto_update":false}""")
        assertEquals(emptySet(), settings.providerRoutingOffUrls)
    }

    @Test fun theOffSetRoundTrips() {
        val json = Json { ignoreUnknownKeys = true }
        val settings = SubscriptionSettings(providerRoutingOffUrls = setOf(kept))
        val read = json.decodeFromString(SubscriptionSettings.serializer(), json.encodeToString(SubscriptionSettings.serializer(), settings))
        assertEquals(setOf(kept), read.providerRoutingOffUrls)
    }
}
