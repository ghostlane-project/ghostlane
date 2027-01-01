package org.olcbox.app.vpn

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A list's routing plan reaches a tunnel only through `tunnelRouting`, the one
 * place the user's routing and the list's plan are put together
 * (`ProviderRoutingPlanTest` holds what it returns). This holds the two starts
 * to it: neither builds a session from the user's routing alone.
 *
 * A source test, because neither start runs in a test: the desktop manager owns
 * the system's proxy, a tunnel and child processes, and the Android one is a
 * service. It says where the plan is read, not that a device follows it.
 */
class ProviderRoutingAtStartTest {
    private val desktop = File("src/jvmMain/kotlin/org/olcbox/app/vpn/DesktopVpnManager.kt").readText()
    private val android = File("src/androidMain/kotlin/org/olcbox/app/vpn/service/OlcboxVpnService.kt").readText()

    private fun count(text: String, part: String): Int = text.split(part).size - 1

    @Test
    fun theDesktopStartAndItsChangeOfLineReadTheListsPlan() {
        assertTrue(
            "saved.tunnelRouting(active, ready = providerSets::ready)" in desktop,
            "the desktop's full start no longer reads tunnelRouting with the sets kept here"
        )
        assertTrue(
            "locationsRepository.getBundle().tunnelRouting(active, ready = providerSets::ready)" in desktop,
            "a line changed behind the tun no longer reads tunnelRouting"
        )
    }

    /**
     * The rules act in every mode of every desktop, so the window says what the list's rules do in every mode, and
     * the routing page is open in every mode: a line of it that is missing would hide that a part goes directly.
     */
    @Test
    fun theWindowSaysWhatTheListsRulesDoInEveryMode() {
        val window = File("../desktopApp/src/main/kotlin/main.kt").readText()
        assertEquals(
            2, Regex("""providerRoutingCard = listRoutingCard,\n""").findAll(window).count(),
            "the first screen and the settings each show the list's rules, with no condition on the mode"
        )
        assertFalse("routingUnavailableReason" in window, "the routing page is closed in some mode of a desktop")
    }

    /** The user's routing alone is read for the rooms' DTLS choice and for how much the log says, and for nothing a session routes by. */
    @Test
    fun theDesktopBuildsNoSessionFromTheUsersRoutingAlone() {
        assertEquals(
            count(desktop, "getRoutingSettings()"),
            count(desktop, "getRoutingSettings().olcrtcChromeDtls") + count(desktop, "getRoutingSettings().verboseDebugLogs"),
            "DesktopVpnManager.kt reads the user's routing settings for more than the rooms' DTLS choice and the detailed log"
        )
        for (alone in listOf("getBundle().routing", "saved.routing")) {
            assertFalse(alone in desktop, "DesktopVpnManager.kt reads `$alone`, the routing without the list's plan")
        }
    }

    @Test
    fun theAndroidStartReadsTheListsPlan() {
        assertTrue("stored.tunnelRouting(active, ready = providerSets::ready)" in android, "the Android start no longer reads tunnelRouting")
        for (alone in listOf("stored.routing", "getRoutingSettings()")) {
            assertFalse(alone in android, "OlcboxVpnService.kt reads `$alone`, the routing without the list's plan")
        }
    }
}
