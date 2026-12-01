package org.olcbox.app.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import androidx.core.content.ContextCompat
import org.olcbox.app.vpn.service.OlcboxVpnActions
import org.olcbox.app.vpn.service.OlcboxVpnState

/**
 * What the receiver for automation apps does to the tunnel. The receiver
 * (androidApp) holds no service start of its own: it asks here.
 *
 * The app and the service share one process (the manifest names no
 * `android:process`), so [OlcboxVpnState] read here is the service's own state.
 */
object AutomationControl {
    /** True when a tunnel is up or on its way up, by the app's own state. */
    fun tunnelUpOrComingUp(): Boolean = AutomationRule.isUpOrComingUp(OlcboxVpnState.status.value)

    /** True when the system already lets the app set up a VPN (no question left to ask the user). */
    fun vpnAllowed(context: Context): Boolean = try {
        VpnService.prepare(context.applicationContext) == null
    } catch (e: Exception) {
        false
    }

    /**
     * The one place the receiver's start is made. It sends the service the same
     * start action the Connect button sends, without the extras: the service
     * reads the connection mode, the SOCKS settings and the per-app split from
     * the stored preferences when the extras are absent
     * (`OlcboxVpnService.loadStartOptions`), and the Connect button's extras
     * are those same stored values. Returns false when the system refused.
     */
    fun startTunnel(context: Context): Boolean {
        return try {
            val appContext = context.applicationContext
            val intent = Intent().apply {
                setClassName(appContext.packageName, OlcboxVpnActions.SERVICE_CLASS_NAME)
                action = OlcboxVpnActions.ACTION_START_VPN
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(appContext, intent)
            } else {
                appContext.startService(intent)
            }
            true
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException and a refused background start are
            // both exceptions; none of them may crash the receiver.
            false
        }
    }

    /** Sends the stop action. Only to a running tunnel: the caller has asked [tunnelUpOrComingUp]. */
    fun stopTunnel(context: Context): Boolean {
        return try {
            val appContext = context.applicationContext
            val intent = Intent().apply {
                setClassName(appContext.packageName, OlcboxVpnActions.SERVICE_CLASS_NAME)
                action = OlcboxVpnActions.ACTION_STOP_VPN
            }
            appContext.startService(intent)
            true
        } catch (e: Exception) {
            false
        }
    }
}
