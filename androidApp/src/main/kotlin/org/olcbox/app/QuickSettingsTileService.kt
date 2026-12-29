package org.olcbox.app

import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import org.olcbox.app.vpn.AutomationControl
import org.olcbox.app.vpn.AutomationRule
import org.olcbox.app.vpn.VpnStatus
import org.olcbox.app.vpn.service.OlcboxVpnActions
import org.olcbox.app.vpn.service.OlcboxVpnState

/**
 * Android Quick Settings tile that toggles the VPN on/off.
 *
 * Appears in the notification shade. Tap it to start or stop the VPN.
 * If VPN permission hasn't been granted yet, opens the main app instead.
 *
 * Requires Android 7.0 (API 24), which is the oldest the app installs on.
 */
@RequiresApi(Build.VERSION_CODES.N)
class QuickSettingsTileService : TileService() {

    private var scope: CoroutineScope? = null

    // ──────────────────────────────────────────────────────────────────────
    // Lifecycle
    // ──────────────────────────────────────────────────────────────────────

    override fun onStartListening() {
        super.onStartListening()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        // Keep the tile in sync with VPN status while it is visible.
        OlcboxVpnState.status
            .onEach { status -> updateTile(status) }
            .launchIn(scope!!)
    }

    override fun onStopListening() {
        super.onStopListening()
        scope?.cancel()
        scope = null
    }

    // ──────────────────────────────────────────────────────────────────────
    // Click handling
    // ──────────────────────────────────────────────────────────────────────

    override fun onClick() {
        super.onClick()

        // A lit tile means on, and a tap on it means off: connecting and
        // reconnecting are on. A stop that is under way is left alone.
        if (OlcboxVpnState.status.value is VpnStatus.Stopping) return
        if (AutomationControl.tunnelUpOrComingUp()) {
            // Off is not for whoever picks up a locked phone; on is harmless.
            if (isLocked) unlockAndRun { stopVpn() } else stopVpn()
        } else {
            // VpnService.prepare() returns null when permission is already held.
            val prepIntent = VpnService.prepare(applicationContext)
            if (prepIntent == null) {
                startVpn()
            } else {
                // Permission not yet granted — open the main app so the dialog can appear.
                openMainApp()
            }
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    // VPN control
    // ──────────────────────────────────────────────────────────────────────

    private fun startVpn() {
        val intent = Intent().apply {
            setClassName(packageName, OlcboxVpnActions.SERVICE_CLASS_NAME)
            action = OlcboxVpnActions.ACTION_START_VPN
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.startForegroundService(applicationContext, intent)
        } else {
            startService(intent)
        }
    }

    private fun stopVpn() {
        val intent = Intent().apply {
            setClassName(packageName, OlcboxVpnActions.SERVICE_CLASS_NAME)
            action = OlcboxVpnActions.ACTION_STOP_VPN
        }
        startService(intent)
    }

    private fun openMainApp() {
        val intent = Intent(applicationContext, AppActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = PendingIntent.getActivity(
                applicationContext,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    // ──────────────────────────────────────────────────────────────────────
    // Tile appearance
    // ──────────────────────────────────────────────────────────────────────

    private fun updateTile(status: VpnStatus) {
        val tile = qsTile ?: return
        val words = getString(
            when (status) {
                is VpnStatus.Connected -> R.string.qs_tile_connected
                is VpnStatus.Connecting, is VpnStatus.Reconnecting -> R.string.qs_tile_connecting
                else -> R.string.qs_tile_disconnected
            }
        )
        tile.state = if (AutomationRule.isUpOrComingUp(status)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.qs_tile_label)
        // A screen reader says the description in place of the label, so it names the app too.
        tile.contentDescription = "${getString(R.string.qs_tile_label)}, $words"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = words
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) tile.stateDescription = words
        tile.updateTile()
    }
}
