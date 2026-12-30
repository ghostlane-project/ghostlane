package org.olcbox.app.data.datasource

import kotlinx.serialization.json.Json
import org.olcbox.app.data.model.LocationEntry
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

    @Test fun aRefusalsWordsGoWithoutTheCaption() {
        val line = "socks://dXNlcjpwYXNz@0.0.0.0:1#Device%20blocked?serverDescription=Spare"
        assertEquals("Device blocked", placeholderRefusal(line, announce = null)?.reason)
    }
}
