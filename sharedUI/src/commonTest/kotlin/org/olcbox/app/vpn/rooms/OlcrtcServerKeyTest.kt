package org.olcbox.app.vpn.rooms

import kotlinx.coroutines.test.runTest
import org.olcbox.app.data.datasource.LocationsDataSource
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.share.ConfigShareService
import kotlin.test.Test
import kotlin.test.assertEquals

class OlcrtcServerKeyTest {
    private val key = "0123456789abcdef".repeat(4)
    private val a = "a1".repeat(32)
    private val b = "b2".repeat(32)

    private class Store(var stored: LocationBundleV4? = null) : LocationsDataSource {
        override suspend fun loadLocationBundle(): LocationBundleV4? = stored
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) { stored = bundle }
        override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
        override suspend fun loadLegacyActiveLocationId(): String? = null
    }

    /** The location a pasted line becomes, read back from the store. */
    private suspend fun imported(line: String): LocationConfig {
        val repository = LocationsRepositoryImpl(Store())
        repository.importText(line)
        return repository.getAllLocations().single().location
    }

    @Test
    fun theKeyIsReadFromThePercentPartAndNotFromTheName() {
        assertEquals(a, OlcrtcServerKey.afterKey("$key%server-key=$a\$name"))
        assertEquals(a, OlcrtcServerKey.afterKey("$key%client%SERVER-KEY= $a "))
        assertEquals(null, OlcrtcServerKey.afterKey("$key\$100%server-key=$a"))
        assertEquals(null, OlcrtcServerKey.afterKey("$key%server-key="))
        assertEquals("zz", OlcrtcServerKey.afterKey("$key%server-key=zz"))
    }

    @Test
    fun eachRoomOfAListTakesItsLinesKey() {
        val body = listOf(
            "olcrtc://jitsi?datachannel@R1#$key%server-key=$a\$one",
            "##rooms: R2",
            "olcrtc://jitsi?datachannel@R3#$key%server-key=$b",
            "olcrtc://jitsi?datachannel@R4#$key",
        ).joinToString("\n")
        val parsed = OlcrtcRoomList.parse(body, key, "jitsi")!!
        assertEquals(listOf("R1", "R2", "R3", "R4"), parsed.all)
        assertEquals(mapOf("R1" to a, "R2" to a, "R3" to b), parsed.serverKeys)
    }

    @Test
    fun theMemoryKeepsThemAndTheStoredRoomsKeepTheLocations() {
        val remembered = OlcrtcRoomList.Parsed.of("R2", listOf("R3"), mapOf("R2" to b, "R3" to b))
        val saved = RoomMemoryRecord.of(remembered, "jitsi", key, 100)
        val read = saved.rooms("jitsi", RoomMemoryRecord.keyDigest(key), 101)!!
        assertEquals(remembered, read)
        val start = RoomMemoryRecord.initialRooms("R1", listOf("R2"), read, a)
        assertEquals(mapOf("R1" to a, "R2" to a, "R3" to b), start.serverKeys)
    }

    @Test
    fun aSharedLinkCarriesItAndReadsBack() = runTest {
        val config = LocationConfig(
            name = "Home", id = "R1", key = key, serverKey = a,
            bypassProvider = "jitsi", transport = "datachannel",
        )
        val line = ConfigShareService.olcRtcUri(config)
        assertEquals("olcrtc://jitsi?datachannel@R1#$key%server-key=$a\$Home", line)
        for (written in listOf(
            line,
            "olcrtc://jitsi?datachannel<server-key=$a>@R1#$key\$Home",
            "olcrtc://jitsi?datachannel&server-key=$a@R1#$key\$Home",
        )) {
            val read = imported(written)
            assertEquals(a, read.serverKey, written)
            assertEquals(key, read.key, written)
            assertEquals("datachannel", read.transport, written)
        }
        // Kept through the store.
        assertEquals(a, LocationEntry.from("s", config).normalized().location.serverKey)
    }

    @Test
    fun theConsolesOptionsAreReadToo() = runTest {
        val read = imported("olcrtc://mtslink?vp8channel&fps=30&batch=8@R1#$key")
        assertEquals(listOf(30, 8), listOf(read.vp8Fps, read.vp8Batch))
        assertEquals("", read.serverKey)
    }
}
