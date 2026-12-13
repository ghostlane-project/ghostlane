package org.olcbox.app.vpn.olc

import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.net.IosCore
import org.olcbox.app.net.IosStart
import org.olcbox.app.net.LocationKind
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A provider the app does not carry, with an external module installed that
 * accepts it: the line is not refused and is the module's. The double accepts
 * the made-up provider `example` alone, as the test double module does
 * (iosApp/Tests/ExtModule/ext-double.c). Without a module, the sentence of
 * [RustCarriersTest] stands.
 *
 * ai-generated: the whole file.
 */
class ExternalModuleTest {

    private val double = ExternalModuleProbe { it.equals("example", ignoreCase = true) }

    @AfterTest
    fun takeTheDoubleAway() {
        ExternalModule.install(null)
    }

    @Test
    fun withNoModuleAnUnknownProviderIsRefusedAsBefore() {
        ExternalModule.install(null)
        assertFalse(ExternalModule.accepts("example"))
        assertFalse(RustCarriers.external("example"))
        assertEquals(
            "This version of the app does not carry \"example\" rooms. Update the app.",
            RustCarriers.refusal("example", "datachannel")
        )
    }

    @Test
    fun theDoubleModuleTakesALineOfItsProvider() {
        ExternalModule.install(double)
        assertTrue(RustCarriers.external("example"))
        assertTrue(RustCarriers.external(" Example "))
        assertNull(RustCarriers.unknownRefusal("example"))
        assertNull(RustCarriers.refusal("example", "datachannel"))
        // The link's lane is the module's to read, not the app's.
        assertNull(RustCarriers.refusal("example", LocationConfig.TRANSPORT_SEICHANNEL))

        val room = LocationConfig("Example", "room-1", "a".repeat(64), "example")
        assertNull(OlcSession.refusal(room.normalized()))
        assertNull(OlcSession.unknownRefusal(room.normalized()))
        assertTrue(OlcSession.external(room.normalized()))
        assertIs<IosStart.Room>(IosCore.start(room.normalized()))
    }

    @Test
    fun theModuleTakesNothingElse() {
        ExternalModule.install(double)
        assertFalse(RustCarriers.external("zoom"))
        assertEquals(
            "This version of the app does not carry \"zoom\" rooms. Update the app.",
            RustCarriers.refusal("zoom", "vp8channel")
        )
        // Carried and retired carriers stay the app's: a module never takes them.
        val all = ExternalModuleProbe { true }
        ExternalModule.install(all)
        for (name in RustCarriers.carriedProviders + RustCarriers.retiredProviders) {
            assertFalse(RustCarriers.external(name), name)
        }
        assertNotNull(RustCarriers.refusal(LocationConfig.PROVIDER_WB_STREAM, "datachannel"))
        assertEquals(
            "The SEI lane is no longer carried. Use a room on another lane.",
            RustCarriers.refusal(LocationConfig.PROVIDER_SALUTEJAZZ, LocationConfig.TRANSPORT_SEICHANNEL)
        )
        // Only an olcRTC room has a provider.
        assertFalse(RustCarriers.external(LocationConfig(bypassProvider = "example", kind = LocationKind.Vless)))
        assertFalse(ExternalModule.accepts("  "))
    }
}
