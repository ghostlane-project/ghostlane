package org.olcbox.app.vpn

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What a broadcast from an automation app makes the app do, row by row. The
 * receiver on Android is a shell around [AutomationRule.step].
 */
class AutomationRuleTest {
    private val actions = listOf(
        AutomationRule.ACTION_CONNECT,
        AutomationRule.ACTION_DISCONNECT,
        AutomationRule.ACTION_TOGGLE
    )

    private fun step(action: String?, enabled: Boolean = true, tunnelUp: Boolean = false, vpnAllowed: Boolean = true) =
        AutomationRule.step(action, enabled, tunnelUp, vpnAllowed)

    @Test
    fun theActionsAreTheThreePublishedStrings() {
        assertEquals("org.proofkit.app.action.CONNECT", AutomationRule.ACTION_CONNECT)
        assertEquals("org.proofkit.app.action.DISCONNECT", AutomationRule.ACTION_DISCONNECT)
        assertEquals("org.proofkit.app.action.TOGGLE", AutomationRule.ACTION_TOGGLE)
        assertEquals(3, AutomationRule.ACTIONS.size)
        assertEquals(actions.toSet(), AutomationRule.ACTIONS)
    }

    @Test
    fun withTheSettingOffNoActionGivesAnythingButIgnore() {
        for (action in actions + listOf("something.else", "", null)) {
            for (up in listOf(true, false)) {
                for (allowed in listOf(true, false)) {
                    assertEquals(
                        AutomationStep.Ignore,
                        step(action, enabled = false, tunnelUp = up, vpnAllowed = allowed),
                        "action=$action up=$up allowed=$allowed"
                    )
                }
            }
        }
    }

    @Test
    fun anUnknownActionIsIgnoredWhateverElseIsTrue() {
        for (action in listOf("something.else", "", null, "org.proofkit.app.action.connect", "org.proofkit.app.action.CONNECT ")) {
            for (up in listOf(true, false)) {
                for (allowed in listOf(true, false)) {
                    assertEquals(AutomationStep.Ignore, step(action, tunnelUp = up, vpnAllowed = allowed))
                }
            }
        }
    }

    @Test
    fun connectWhileUpOrComingUpDoesNothing() {
        for (allowed in listOf(true, false)) {
            assertEquals(AutomationStep.Nothing, step(AutomationRule.ACTION_CONNECT, tunnelUp = true, vpnAllowed = allowed))
        }
    }

    @Test
    fun connectWhileDownStartsWhenTheVpnIsAllowed() {
        assertEquals(AutomationStep.Start, step(AutomationRule.ACTION_CONNECT, tunnelUp = false, vpnAllowed = true))
    }

    @Test
    fun connectWhileDownOpensTheAppWhenTheVpnIsNotAllowedYet() {
        assertEquals(AutomationStep.OpenApp, step(AutomationRule.ACTION_CONNECT, tunnelUp = false, vpnAllowed = false))
    }

    @Test
    fun disconnectWhileUpOrComingUpStops() {
        for (allowed in listOf(true, false)) {
            assertEquals(AutomationStep.Stop, step(AutomationRule.ACTION_DISCONNECT, tunnelUp = true, vpnAllowed = allowed))
        }
    }

    @Test
    fun disconnectWhileDownDoesNothing() {
        for (allowed in listOf(true, false)) {
            assertEquals(AutomationStep.Nothing, step(AutomationRule.ACTION_DISCONNECT, tunnelUp = false, vpnAllowed = allowed))
        }
    }

    @Test
    fun toggleIsDisconnectWhenUpAndConnectOtherwise() {
        for (allowed in listOf(true, false)) {
            assertEquals(
                step(AutomationRule.ACTION_DISCONNECT, tunnelUp = true, vpnAllowed = allowed),
                step(AutomationRule.ACTION_TOGGLE, tunnelUp = true, vpnAllowed = allowed)
            )
            assertEquals(
                step(AutomationRule.ACTION_CONNECT, tunnelUp = false, vpnAllowed = allowed),
                step(AutomationRule.ACTION_TOGGLE, tunnelUp = false, vpnAllowed = allowed)
            )
        }
        assertEquals(AutomationStep.Stop, step(AutomationRule.ACTION_TOGGLE, tunnelUp = true))
        assertEquals(AutomationStep.Start, step(AutomationRule.ACTION_TOGGLE, tunnelUp = false, vpnAllowed = true))
        assertEquals(AutomationStep.OpenApp, step(AutomationRule.ACTION_TOGGLE, tunnelUp = false, vpnAllowed = false))
    }

    @Test
    fun aTunnelIsUpOrComingUpInThreeStatuses() {
        assertEquals(true, AutomationRule.isUpOrComingUp(VpnStatus.Connected))
        assertEquals(true, AutomationRule.isUpOrComingUp(VpnStatus.Connecting))
        assertEquals(true, AutomationRule.isUpOrComingUp(VpnStatus.Reconnecting))
        assertEquals(false, AutomationRule.isUpOrComingUp(VpnStatus.Disconnected))
        assertEquals(false, AutomationRule.isUpOrComingUp(VpnStatus.Stopping))
        assertEquals(false, AutomationRule.isUpOrComingUp(VpnStatus.Error("x")))
    }
}
