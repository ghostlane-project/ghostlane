package org.olcbox.app.desktop

import org.olcbox.app.vpn.VpnStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopPresenceTest {

    @Test fun closingHidesIntoATrayAsksWhereAVpnWouldDropAndQuitsOtherwise() {
        assertEquals(CloseChoice.Hide, closeChoice(trayPresent = true, vpnUpOrComing = true))
        assertEquals(CloseChoice.Hide, closeChoice(trayPresent = true, vpnUpOrComing = false))
        assertEquals(CloseChoice.Ask, closeChoice(trayPresent = false, vpnUpOrComing = true))
        assertEquals(CloseChoice.Quit, closeChoice(trayPresent = false, vpnUpOrComing = false))
    }

    private fun told(vararg statuses: VpnStatus): List<String?> {
        val watch = DropWatch()
        return statuses.map { watch.seen(it) }.filterNotNull()
    }

    @Test fun aSessionThatFailsIsToldOfOnce() {
        assertEquals(
            listOf<String?>("gone"),
            told(
                VpnStatus.Connecting, VpnStatus.Connected, VpnStatus.Stopping,
                VpnStatus.Error("gone"), VpnStatus.Error("gone again")
            )
        )
    }

    @Test fun aReconnectIsSaidNothingOfUnlessItEndsInAFailure() {
        assertTrue(told(VpnStatus.Connected, VpnStatus.Reconnecting, VpnStatus.Connected).isEmpty())
        assertEquals(listOf<String?>("gone"), told(VpnStatus.Connected, VpnStatus.Reconnecting, VpnStatus.Error("gone")))
    }

    @Test fun thePersonsOwnStopAndAFailedConnectAreNotADrop() {
        assertTrue(told(VpnStatus.Connected, VpnStatus.Stopping, VpnStatus.Disconnected, VpnStatus.Error("x")).isEmpty())
        assertTrue(told(VpnStatus.Connecting, VpnStatus.Error("no")).isEmpty())
    }

    @Test fun aThingIsSaidOnceInTheLifeOfAnInstall() {
        withTempDir { dir ->
            assertTrue(SaidOnce(dir.resolve("said")).firstTime())
            assertFalse(SaidOnce(dir.resolve("said")).firstTime())
        }
    }

    @Test fun theTrayMenuSaysTheStateAndThenOffersOpenConnectSettingsAndQuit() {
        val rows = TrayRow.menu("Connected: NL", "Open", "Disconnect", true, "Settings", "Quit")
        assertEquals(
            listOf("Connected: NL", "Open", "Disconnect", "Settings", "Quit"),
            rows.filterNot { it.separator }.map { it.text }
        )
        assertFalse(rows.first().enabled, "the state is a line, not a button")
        assertEquals(rows.size, rows.map { it.id }.toSet().size)
        assertTrue(rows.all { it.id > 0 })
    }

    @Test fun aServersNameFitsAMenuLine() {
        val flag = "\uD83C\uDDF3\uD83C\uDDF1"
        assertEquals("$flag Amsterdam", TrayRow.serverName("$flag  Amsterdam\n", os = "Linux"))
        // Windows draws a flag as two letters.
        assertEquals("Amsterdam", TrayRow.serverName("$flag Amsterdam", os = "Windows 11"))
        val long = TrayRow.serverName("a".repeat(80), os = "Linux")!!
        assertEquals(40, long.length)
        assertTrue(long.endsWith("\u2026"))
        // A character made of two halves is not cut between them.
        val cut = TrayRow.serverName("a".repeat(38) + "\uD83D\uDE80".repeat(5), os = "Linux")!!
        assertEquals("a".repeat(38) + "\u2026", cut)
        assertNull(TrayRow.serverName("   ", os = "Linux"))
        assertNull(TrayRow.serverName(null, os = "Linux"))
    }

    @Test fun aNoticeStaysLongEnoughToBeRead() {
        assertEquals(4_000L, noticeMillis("Copied", isError = false))
        assertEquals(9_000L, noticeMillis("a".repeat(150), isError = false))
        assertEquals(10_000L, noticeMillis("No", isError = true))
    }
}
