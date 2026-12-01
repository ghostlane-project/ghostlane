package org.olcbox.app.vpn

/** The one thing the app does with a broadcast from an automation app. */
enum class AutomationStep {
    /** Not ours to answer: the setting is off or the action is not one of the three. Nothing is done and nothing is said. */
    Ignore,

    /** Bring the tunnel up. */
    Start,

    /** Take the tunnel down. */
    Stop,

    /** The system has not yet let the app set up a VPN: open the app so it can ask. */
    OpenApp,

    /** The tunnel is already as asked. */
    Nothing
}

/**
 * Start, stop and toggle for automation apps (Tasker, Automate, MacroDroid),
 * as a pure rule. Android's receiver reads the setting, the tunnel's state and
 * whether the VPN is allowed, asks [step] and does what it says.
 *
 * The action strings are fixed whatever the build flavour; the manifest names
 * the same three (a test holds the two together).
 */
object AutomationRule {
    const val ACTION_CONNECT = "org.proofkit.app.action.CONNECT"
    const val ACTION_DISCONNECT = "org.proofkit.app.action.DISCONNECT"
    const val ACTION_TOGGLE = "org.proofkit.app.action.TOGGLE"

    val ACTIONS: Set<String> = setOf(ACTION_CONNECT, ACTION_DISCONNECT, ACTION_TOGGLE)

    /** Up, or on its way up (a reconnect is on its way up too). A tunnel being stopped is not. */
    fun isUpOrComingUp(status: VpnStatus): Boolean =
        status is VpnStatus.Connected || status is VpnStatus.Connecting || status is VpnStatus.Reconnecting

    fun step(action: String?, enabled: Boolean, tunnelUp: Boolean, vpnAllowed: Boolean): AutomationStep {
        if (!enabled) return AutomationStep.Ignore
        return when (action) {
            ACTION_CONNECT -> connect(tunnelUp, vpnAllowed)
            ACTION_DISCONNECT -> disconnect(tunnelUp)
            ACTION_TOGGLE -> if (tunnelUp) disconnect(tunnelUp) else connect(tunnelUp, vpnAllowed)
            else -> AutomationStep.Ignore
        }
    }

    private fun connect(tunnelUp: Boolean, vpnAllowed: Boolean): AutomationStep = when {
        tunnelUp -> AutomationStep.Nothing
        vpnAllowed -> AutomationStep.Start
        else -> AutomationStep.OpenApp
    }

    private fun disconnect(tunnelUp: Boolean): AutomationStep =
        if (tunnelUp) AutomationStep.Stop else AutomationStep.Nothing
}
