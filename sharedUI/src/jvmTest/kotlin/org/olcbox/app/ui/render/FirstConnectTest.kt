package org.olcbox.app.ui.render

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.olcbox.app.ui.components.ComputerConnect
import org.olcbox.app.ui.components.ComputerFirstConnect
import org.olcbox.app.ui.components.VpnDisclosureScreen
import kotlin.test.Test
import kotlin.test.assertEquals

/** What a computer says before its first connect, and what its second button does. */
@OptIn(ExperimentalTestApi::class)
class FirstConnectTest {
    private val window = Phone("desktop", 430, 780)

    @Test fun aComputerIsNotPromisedASystemVpn() {
        measuredOn(window, {
            VpnDisclosureScreen(
                onAccept = {},
                onDecline = {},
                computer = ComputerFirstConnect(ComputerConnect.WholeWindows, onUseProxy = {})
            )
        }) {
            assertEquals(0, onAllNodesWithText("system VPN", substring = true).fetchSemanticsNodes().size)
            onNodeWithText("Windows will ask for administrator rights", substring = true).assertExists()
        }
    }

    @Test fun useProxyInsteadTakesTheProxyAndGoesOn() {
        val pressed = mutableListOf<String>()
        measuredOn(window, {
            VpnDisclosureScreen(
                onAccept = { pressed += "go on" },
                onDecline = { pressed += "not now" },
                computer = ComputerFirstConnect(ComputerConnect.WholeWindows) { pressed += "proxy" }
            )
        }) {
            onNodeWithText("USE PROXY INSTEAD").performClick()
            waitForIdle()
        }
        assertEquals(listOf("proxy", "go on"), pressed)
    }

    @Test fun thereIsNoProxyToOfferWhereThereIsNoChoice() {
        measuredOn(window, {
            VpnDisclosureScreen(onAccept = {}, onDecline = {}, computer = ComputerFirstConnect(ComputerConnect.WholeLinux))
        }) {
            assertEquals(0, onAllNodesWithText("USE PROXY INSTEAD").fetchSemanticsNodes().size)
        }
    }
}
