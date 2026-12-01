package org.olcbox.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.olcbox.app.vpn.AutomationControl
import org.olcbox.app.vpn.AutomationRule
import org.olcbox.app.vpn.AutomationSettings
import org.olcbox.app.vpn.AutomationStep

/**
 * Start, stop and toggle for automation apps such as Tasker. Exported, with no
 * permission: an automation app could not hold one of ours. The gate is the
 * setting "Control from other apps", off until the user turns it on; with it
 * off this does nothing at all and tells the sender nothing, not even through
 * a result code.
 *
 * The decision is [AutomationRule.step]; this is the shell around it.
 */
class AutomationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        // First, before anything else is looked at: with the setting off nothing happens.
        val enabled: Boolean = AutomationSettings(context).isEnabled()
        if (!enabled) return

        val step: AutomationStep = AutomationRule.step(
            action = intent?.action,
            enabled = enabled,
            tunnelUp = AutomationControl.tunnelUpOrComingUp(),
            vpnAllowed = AutomationControl.vpnAllowed(context)
        )
        when (step) {
            AutomationStep.Start -> {
                if (!AutomationControl.startTunnel(context)) openApp(context)
            }
            AutomationStep.Stop -> AutomationControl.stopTunnel(context)
            AutomationStep.OpenApp -> openApp(context)
            AutomationStep.Ignore, AutomationStep.Nothing -> Unit
        }
    }

    /**
     * Android 10 and later may show nothing for an activity started from a
     * background receiver; that is accepted (the docs say to connect once by
     * hand first). A refusal is caught.
     */
    private fun openApp(context: Context) {
        try {
            val intent = Intent(context.applicationContext, AppActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.applicationContext.startActivity(intent)
        } catch (e: Exception) {
            // Refused by the system: nothing more to try.
        }
    }
}
