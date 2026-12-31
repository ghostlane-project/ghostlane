package org.olcbox.app.vpn.olc

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.net.LocationKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * WB Stream and the SEI transport have no path in the Rust core.
 * They are refused with a sentence before any tunnel starts, hidden in the
 * carrier picker, and the default carrier is one that is live.
 */
class RustCarriersTest {

    @Test
    fun retiredCarriersAreRefusedWithASentence() {
        for (name in listOf("wbstream", "WB-Stream", "wildberries")) {
            val why = RustCarriers.refusal(name, LocationConfig.TRANSPORT_VP8CHANNEL)
            assertNotNull(why, name)
            assertTrue(why.endsWith("."), "a sentence: $why")
            assertFalse("—" in why || "–" in why, "no long dash: $why")
        }
    }

    @Test
    fun theSentenceNamesTheCarrier() {
        assertTrue("WB Stream" in RustCarriers.refusal(LocationConfig.PROVIDER_WB_STREAM, LocationConfig.TRANSPORT_VP8CHANNEL)!!)
    }

    @Test
    fun seichannelIsRefusedWhateverTheCarrier() {
        for (name in listOf("seichannel", "sei", "SEI-Channel", "h264_sei")) {
            assertNotNull(RustCarriers.refusal(LocationConfig.PROVIDER_VKCALLS, name), name)
        }
    }

    @Test
    fun liveCarriersAreNotRefused() {
        assertNull(RustCarriers.refusal(LocationConfig.PROVIDER_SALUTEJAZZ, LocationConfig.TRANSPORT_DATACHANNEL))
        assertNull(RustCarriers.refusal("jazz", LocationConfig.TRANSPORT_DATACHANNEL))
        assertNull(RustCarriers.refusal(LocationConfig.PROVIDER_VKCALLS, LocationConfig.TRANSPORT_VP8CHANNEL))
        assertNull(RustCarriers.refusal(LocationConfig.PROVIDER_MTSLINK, LocationConfig.TRANSPORT_VP8CHANNEL))
    }

    @Test
    fun jitsiIsCarried() {
        assertTrue(LocationConfig.PROVIDER_JITSI in RustCarriers.carriedProviders)
        for (name in listOf("jitsi", "Jitsi", "jitsi-meet", "jitsi_meet", "meet")) {
            assertNull(RustCarriers.refusal(name, LocationConfig.TRANSPORT_DATACHANNEL), name)
        }
        val room = LocationConfig("Jitsi", "https://meet.example/room", "a".repeat(64), LocationConfig.PROVIDER_JITSI)
        assertNull(OlcSession.refusal(room))
    }

    /** A link may ask vp8channel of a Jitsi room; the app runs the room over datachannel and says so. */
    @Test
    fun aJitsiRoomThatAskedForVp8channelIsRunOverDatachannelNotRefused() {
        assertNull(RustCarriers.refusal(LocationConfig.PROVIDER_JITSI, LocationConfig.TRANSPORT_VP8CHANNEL))
        val room = LocationConfig(
            "Jitsi", "https://meet.example/room", "a".repeat(64), LocationConfig.PROVIDER_JITSI,
            transport = LocationConfig.TRANSPORT_VP8CHANNEL
        ).normalized()
        assertEquals(LocationConfig.TRANSPORT_DATACHANNEL, room.transport)
    }

    @Test
    fun theSeiLaneIsRefusedOnJitsiToo() {
        assertNotNull(RustCarriers.refusal(LocationConfig.PROVIDER_JITSI, LocationConfig.TRANSPORT_SEICHANNEL))
    }

    /** A carrier the app knows is carried or retired, never neither: a new one needs a decision here. */
    @Test
    fun everyCarrierTheAppKnowsIsCarriedOrRetired() {
        val known = LocationConfig.supportedBypassProviders.toSet() + LocationConfig.PROVIDER_WB_STREAM
        for (provider in known) {
            val carried = provider in RustCarriers.carriedProviders
            val retired = provider in RustCarriers.retiredProviders
            assertTrue(carried != retired, "$provider: carried=$carried retired=$retired")
        }
        assertEquals(emptySet(), RustCarriers.carriedProviders.intersect(RustCarriers.retiredProviders))
    }

    @Test
    fun aLocationIsAskedThroughTheSession() {
        val wb = LocationConfig("WB", "room", "a".repeat(64), LocationConfig.PROVIDER_WB_STREAM)
        assertNotNull(OlcSession.refusal(wb))
        val jazz = LocationConfig("Jazz", "room", "a".repeat(64), LocationConfig.PROVIDER_SALUTEJAZZ)
        assertNull(OlcSession.refusal(jazz))
    }

    @Test
    fun thePickerHidesTheRetiredOnes() {
        val offered = LocationConfig.supportedBypassProviders
        assertFalse(LocationConfig.PROVIDER_WB_STREAM in offered, "$offered")
        for (provider in offered) {
            assertNull(RustCarriers.refusal(provider, LocationConfig.normalizeTransport(LocationConfig.DEFAULT_TRANSPORT, provider)), provider)
            assertFalse(
                LocationConfig.TRANSPORT_SEICHANNEL in LocationConfig.supportedTransportsForProvider(provider),
                "$provider offers SEI"
            )
        }
    }

    @Test
    fun theDefaultCarrierIsLive() {
        assertTrue(LocationConfig.DEFAULT_BYPASS_PROVIDER in LocationConfig.supportedBypassProviders)
        assertNull(RustCarriers.refusal(LocationConfig.DEFAULT_BYPASS_PROVIDER, LocationConfig.DEFAULT_TRANSPORT))
        assertNull(OlcSession.refusal(LocationConfig(name = "n", id = "room", key = "k")))
        assertEquals("no such carrier", LocationConfig.normalizeProvider("no such carrier"))
    }

    @Test
    fun aCoreLineIsNeverRefusedForTheCarrierItWasStoredWith() {
        val link = "vless://11111111-1111-1111-1111-111111111111@example.com:443?security=tls#x"
        for (kind in LocationKind.values().filter { it != LocationKind.Olcrtc }) {
            val config = LocationConfig(
                name = "core",
                id = "",
                key = "",
                bypassProvider = LocationConfig.PROVIDER_WB_STREAM,
                kind = kind,
                rawLink = link
            )
            assertNull(OlcSession.refusal(config), "$kind")
            assertNull(RustCarriers.refusal(config), "$kind")
        }
    }

    @Test
    fun aStoredCoreLineWithTheOldDefaultCarrierIsNotRefused() {
        val entry = LocationEntry(
            storageId = "s1",
            name = "core",
            authProvider = "wbstream",
            kind = LocationKind.Vless,
            rawLink = "vless://11111111-1111-1111-1111-111111111111@example.com:443?security=tls#x"
        )
        assertNull(OlcSession.refusal(entry.location))
        assertNull(OlcSession.refusal(entry.normalized().location))
        val room = LocationEntry(storageId = "s2", name = "room", authProvider = "wbstream", kind = LocationKind.Olcrtc)
        assertNotNull(OlcSession.refusal(room.location))
    }

    @Test
    fun dionIsCarriedAndRunsVp8Alone() {
        assertNull(RustCarriers.refusal("dion", "vp8channel"))
        assertEquals(LocationConfig.PROVIDER_DION, LocationConfig.normalizeProvider(" DION "))
        assertEquals(
            listOf(LocationConfig.TRANSPORT_VP8CHANNEL),
            LocationConfig.supportedTransportsForProvider("dion")
        )
        assertEquals("DION", LocationConfig.providerDisplayName("dion"))
        assertEquals(
            LocationConfig.TRANSPORT_VP8CHANNEL,
            LocationConfig.normalizeTransport(LocationConfig.TRANSPORT_DATACHANNEL, "dion")
        )
        assertEquals(1, LocationConfig.supportedBypassProviders.count { it == LocationConfig.PROVIDER_DION })
    }

    @Test
    fun ktalkIsCarriedAndRunsDatachannelAlone() {
        assertNull(RustCarriers.refusal("ktalk", "datachannel"))
        assertEquals(LocationConfig.PROVIDER_KTALK, LocationConfig.normalizeProvider(" KTALK "))
        assertEquals(
            listOf(LocationConfig.TRANSPORT_DATACHANNEL),
            LocationConfig.supportedTransportsForProvider("ktalk")
        )
        assertEquals("Kontur Talk", LocationConfig.providerDisplayName("ktalk"))
        assertEquals(
            LocationConfig.TRANSPORT_DATACHANNEL,
            LocationConfig.normalizeTransport(LocationConfig.TRANSPORT_VP8CHANNEL, "ktalk")
        )
        assertEquals(1, LocationConfig.supportedBypassProviders.count { it == LocationConfig.PROVIDER_KTALK })
        // No alias: a name near it is a carrier this app does not know.
        assertEquals("kontur", LocationConfig.normalizeProvider("kontur"))
        assertEquals(
            "This version of the app does not carry \"kontur\" rooms. Update the app.",
            RustCarriers.refusal("kontur", "datachannel")
        )
    }

    @Test
    fun vkteamsIsCarriedAndRunsVp8channelAlone() {
        assertNull(RustCarriers.refusal("vkteams", "vp8channel"))
        assertEquals(LocationConfig.PROVIDER_VKTEAMS, LocationConfig.normalizeProvider(" MyTeam "))
        assertEquals(
            listOf(LocationConfig.TRANSPORT_VP8CHANNEL),
            LocationConfig.supportedTransportsForProvider("vkteams")
        )
        assertEquals("VK Teams", LocationConfig.providerDisplayName("vkteams"))
        assertEquals(
            LocationConfig.TRANSPORT_VP8CHANNEL,
            LocationConfig.normalizeTransport(LocationConfig.TRANSPORT_DATACHANNEL, "vkteams")
        )
        assertEquals(1, LocationConfig.supportedBypassProviders.count { it == LocationConfig.PROVIDER_VKTEAMS })
        // No other alias: a name near it is a carrier this app does not know.
        assertEquals("vkt", LocationConfig.normalizeProvider("vkt"))
        assertEquals(
            "This version of the app does not carry \"vkt\" rooms. Update the app.",
            RustCarriers.refusal("vkt", "vp8channel")
        )
    }

    @Test
    fun telemostIsCarriedAndRunsVp8channelAlone() {
        for (name in listOf("telemost", " Telemost ", "yandex", "yandex_telemost")) {
            assertNull(RustCarriers.refusal(name, "vp8channel"), name)
            assertEquals(LocationConfig.PROVIDER_TELEMOST, LocationConfig.normalizeProvider(name))
        }
        assertEquals(
            listOf(LocationConfig.TRANSPORT_VP8CHANNEL),
            LocationConfig.supportedTransportsForProvider("telemost")
        )
        assertEquals("Telemost", LocationConfig.providerDisplayName("telemost"))
        assertEquals(
            LocationConfig.TRANSPORT_VP8CHANNEL,
            LocationConfig.normalizeTransport(LocationConfig.TRANSPORT_DATACHANNEL, "telemost")
        )
        assertNotNull(RustCarriers.refusal("telemost", LocationConfig.TRANSPORT_SEICHANNEL))
        assertEquals(1, LocationConfig.supportedBypassProviders.count { it == LocationConfig.PROVIDER_TELEMOST })
    }

    @Test
    fun bitrix24IsCarriedAndRunsDatachannelAlone() {
        assertNull(RustCarriers.refusal("bitrix24", "datachannel"))
        assertEquals(LocationConfig.PROVIDER_BITRIX24, LocationConfig.normalizeProvider(" Bitrix24 "))
        assertEquals(
            listOf(LocationConfig.TRANSPORT_DATACHANNEL),
            LocationConfig.supportedTransportsForProvider("bitrix24")
        )
        assertEquals("Bitrix24", LocationConfig.providerDisplayName("bitrix24"))
        assertEquals(
            LocationConfig.TRANSPORT_DATACHANNEL,
            LocationConfig.normalizeTransport(LocationConfig.TRANSPORT_VP8CHANNEL, "bitrix24")
        )
        assertEquals(1, LocationConfig.supportedBypassProviders.count { it == LocationConfig.PROVIDER_BITRIX24 })
        // No alias: a name near it is a carrier this app does not know.
        assertEquals("bitrix", LocationConfig.normalizeProvider("bitrix"))
        assertEquals(
            "This version of the app does not carry \"bitrix\" rooms. Update the app.",
            RustCarriers.refusal("bitrix", "datachannel")
        )
    }

    /**
     * A name this table does not know used to be read as SaluteJazz over
     * datachannel. It keeps its own name now, and is refused before any tunnel.
     */
    @Test
    fun anUnknownCarrierIsRefusedNotRenamed() {
        assertEquals("zoom", LocationConfig.normalizeProvider("zoom"))
        assertEquals("Zoom", LocationConfig.providerDisplayName("Zoom"))
        assertEquals(
            "This version of the app does not carry \"zoom\" rooms. Update the app.",
            RustCarriers.refusal("zoom", "vp8channel")
        )
        assertEquals(LocationConfig.DEFAULT_BYPASS_PROVIDER, LocationConfig.normalizeProvider(""))
        assertEquals(LocationConfig.DEFAULT_BYPASS_PROVIDER, LocationConfig.normalizeProvider("   "))
    }

    @Test
    fun onlyAnUnknownCarrierHasAnUnknownRefusal() {
        val sentence = "This version of the app does not carry \"zoom\" rooms. Update the app."
        assertEquals(sentence, RustCarriers.unknownRefusal(" Zoom "))
        assertEquals(sentence, RustCarriers.refusal("zoom", "vp8channel"))
        for (name in RustCarriers.carriedProviders + RustCarriers.retiredProviders) {
            assertNull(RustCarriers.unknownRefusal(name), name)
        }
        assertNull(RustCarriers.unknownRefusal(LocationConfig(bypassProvider = "zoom", kind = LocationKind.Vless)))
        assertEquals(
            sentence,
            RustCarriers.unknownRefusal(LocationConfig(bypassProvider = "zoom", kind = LocationKind.Olcrtc))
        )
        // refusal keeps its three sentences.
        assertEquals(
            "WB Stream rooms are no longer carried. Use a room on another service.",
            RustCarriers.refusal(LocationConfig.PROVIDER_WB_STREAM, "datachannel")
        )
        assertEquals(
            "The SEI lane is no longer carried. Use a room on another lane.",
            RustCarriers.refusal(LocationConfig.PROVIDER_SALUTEJAZZ, LocationConfig.TRANSPORT_SEICHANNEL)
        )
    }

    /**
     * A refusal names the service it refuses and no other. The sentence stays
     * in every installed copy for months, and a service named as the way out
     * can close meanwhile: the first wording sent people to SaluteJazz and
     * VK Calls, and both stopped taking guests within ten days of it.
     */
    @Test
    fun aRetiredCarriersRefusalNamesNoOtherService() {
        val all = RustCarriers.carriedProviders + RustCarriers.retiredProviders
        for (retired in RustCarriers.retiredProviders) {
            val sentence = assertNotNull(RustCarriers.refusal(retired, LocationConfig.TRANSPORT_DATACHANNEL), retired)
            assertTrue(sentence.startsWith(LocationConfig.providerDisplayName(retired)), sentence)
            for (other in all - retired) {
                val name = LocationConfig.providerDisplayName(other)
                assertFalse(sentence.contains(name, ignoreCase = true), "$retired's refusal names $name: $sentence")
            }
        }
    }
}
