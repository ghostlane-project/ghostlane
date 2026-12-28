package org.olcbox.app.vpn

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The phones' side of the file a room's guest is kept in, read from the source:
 * the core's bindings are in no test build, and Swift is not compiled here.
 * Files are read relative to `sharedUI/`, where the tests run.
 */
class RoomGuestsSourceTest {
    private val core = File("../androidApp/src/rustcore/kotlin/org/olcbox/app/rustcore")

    private fun source(name: String): String = File(core, name).readText()

    private fun before(text: String, first: String, then: String) {
        val at = text.indexOf(first)
        val later = text.indexOf(then)
        assertTrue(later >= 0, "no `$then`")
        assertTrue(at in 0 until later, "`$first` must come before `$then`")
    }

    @Test
    fun theFileIsOneThatIsNeverBackedUp() {
        val text = source("RustRoomGuests.kt")
        assertTrue("setGuestStore(File(App.appContext.noBackupFilesDir, RoomGuests.FILE_NAME).absolutePath)" in text)
    }

    @Test
    fun theCoreIsToldOfItBeforeAStart() {
        val start = source("RustCoreEngine.kt").substringAfter("override fun startOlc(")
        before(start, "RustRoomGuests.keep()", "rt.start()")
    }

    @Test
    fun theCoreIsToldOfItBeforeACheckAndAPing() {
        val text = source("RustRoomCheck.kt")
        before(text.substringAfter("private fun probe("), "RustRoomGuests.keep()", "run(runtime)")
    }

    /** A runtime made anywhere else could join a room before the core knows the file. */
    @Test
    fun noOtherFileMakesARuntime() {
        val makers = core.listFiles().orEmpty().filter { "OlcrtcRuntime()" in it.readText() }.map { it.name }.sorted()
        assertEquals(listOf("RustCoreEngine.kt", "RustRoomCheck.kt"), makers)
    }

    @Test
    fun theIphoneTellsItsCoreBeforeACheckAndBeforeAStart() {
        val app = File("../iosApp/iosApp/SwiftOlcRtcManager.swift").readText()
        before(app.substringAfter("private func probe("), "RoomGuests.keep(setGuestStore)", "run(runtime)")
        val tunnel = File("../iosApp/PacketTunnel/OlcrtcEngine.swift").readText()
        before(tunnel.substringAfter("static func start("), "RoomGuests.keep(setGuestStore)", "try launch(")
    }

    /** The app and the extension are two processes: one group, one file. */
    @Test
    fun theIphonesFileIsInTheAppGroup() {
        val text = File("../iosApp/PacketTunnel/RoomGuests.swift").readText()
        assertTrue("group.org.proofkit.app" in text)
        assertTrue("static let file = \"${RoomGuests.FILE_NAME}\"" in text)
    }
}
