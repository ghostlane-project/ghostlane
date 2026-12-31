package org.olcbox.app.data.datasource

import kotlinx.serialization.json.Json
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.PinnedLocation
import org.olcbox.app.data.model.RefusedList
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.data.model.SubscriptionSettings
import kotlin.test.Test
import kotlin.test.assertEquals

/** A list made for another client: what it puts behind `#` is a name and, under it, a caption. */
class ListCaptionTest {
    private val user = "11111111-1111-1111-1111-111111111111"

    private fun vless(label: String) = "vless://$user@203.0.113.1:443?security=tls&sni=example.com&type=tcp#$label"

    private fun read(link: String): LocationEntry = requireNotNull(ListReader.read(link)).bundle.locations.single()

    @Test fun theNameGoesWithoutTheCaption() {
        val entry = read(vless("DE%20Berlin?serverDescription=RmFzdCBsaW5l"))
        assertEquals("DE Berlin", entry.location.name)
        assertEquals("Fast line", entry.location.caption)
        assertEquals("imported_de_berlin", entry.storageId)
    }

    @Test fun aCaptionWithNoNameLeavesTheHostForOne() {
        val location = read(vless("?serverDescription=Spare")).location
        assertEquals("203.0.113.1", location.name)
        assertEquals("Spare", location.caption)
    }

    @Test fun theCaptionIsKeptInWhatIsStored() {
        val json = Json { encodeDefaults = true; explicitNulls = false }
        val stored = json.encodeToString(LocationEntry.serializer(), read(vless("Berlin?serverDescription=Spare")))
        val back = json.decodeFromString(LocationEntry.serializer(), stored).normalized()
        assertEquals("Spare", back.location.caption)
    }

    @Test fun aServerWithNoCaptionStoresNone() {
        val json = Json { encodeDefaults = true; explicitNulls = false }
        val stored = json.encodeToString(LocationEntry.serializer(), read(vless("Berlin")))
        assertEquals(false, "caption" in stored)
    }

    /** Names, pins and addresses that were stored before the app read what stands behind them. */
    @Test fun whatWasStoredWithItsWordsBehindItIsReadApart() {
        val written = "DE?serverDescription=RmFzdA=="
        val address = "https://lists.example.org/abc"
        val brought = "$address#Acme?fallback-url=https%3A%2F%2Fspare.example.org%2Fabc"
        val old = read(vless("DE")).copy(name = written, subscriptionUrl = brought)
        val pin = PinnedLocation(subscriptionUrl = brought, wire = "vless", name = written)

        val entry = old.normalized()
        assertEquals("DE", entry.name)
        assertEquals("Fast", entry.caption)
        assertEquals(address, entry.subscriptionUrl)
        assertEquals("https://spare.example.org/abc", entry.metadata?.subscription?.fallbackUrl)
        assertEquals(entry, entry.normalized())

        val settings = SubscriptionSettings(foldedSubscriptionUrls = setOf(brought), pinnedLocations = listOf(pin)).normalized()
        assertEquals(setOf(address), settings.foldedSubscriptionUrls)
        assertEquals(listOf(PinnedLocation(address, "vless", "DE")), settings.pinnedLocations)
        val refused = RefusedList(subscriptionUrl = brought).normalized()
        assertEquals(address, refused.subscriptionUrl)
        assertEquals("https://spare.example.org/abc", refused.subscription?.fallbackUrl)
        assertEquals(refused, refused.normalized())

        // A spare address the list's own answers named since stays.
        val known = LocationMetadata(subscription = SubscriptionMetadata(fallbackUrl = "https://later.example.org/abc"))
        assertEquals("https://later.example.org/abc", old.copy(metadata = known).normalized().metadata?.subscription?.fallbackUrl)
        assertEquals(known.subscription, RefusedList(subscriptionUrl = brought, subscription = known.subscription).normalized().subscription)
    }

    @Test fun aRefusalsWordsGoWithoutTheCaption() {
        val line = "socks://dXNlcjpwYXNz@0.0.0.0:1#Device%20blocked?serverDescription=Spare"
        assertEquals("Device blocked", placeholderRefusal(line, announce = null)?.reason)
    }
}
