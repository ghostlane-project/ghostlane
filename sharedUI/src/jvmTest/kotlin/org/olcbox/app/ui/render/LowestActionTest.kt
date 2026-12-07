package org.olcbox.app.ui.render

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.awaitCancellation
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.util.nowMillis
import org.olcbox.app.vpn.VpnManager
import org.olcbox.app.vpn.VpnStatus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class LowestActionTest {
    private val phone = Phone("iphone", 393, 852)
    private val app = AppFixture()

    @BeforeTest fun begin() = app.begin()
    @AfterTest fun end() = app.end()

    private fun source(lowest: Boolean = true): Memory {
        val stored = AppFixture.stored()
        val entry = stored.locations.single { it.storageId == BoardFixture.FLAGGED }
        val url = requireNotNull(entry.subscriptionUrl)
        return Memory(stored.copy(
            activeLocationId = entry.storageId,
            locations = listOf(entry),
            settings = stored.settings.withLowestEnabled(url, lowest, setOf(url))
        ))
    }

    private class RecordingTunnel(
        connected: Boolean,
        private val suspendPing: Boolean = false,
        private val tunnel: Tunnel = Tunnel(upSince = if (connected) nowMillis() else null)
    ) : VpnManager by tunnel {
        val calls = mutableListOf<String>()
        override fun canPing(locationConfig: LocationConfig) = true
        override suspend fun ping(locationConfig: LocationConfig): Long {
            calls += "ping"
            if (suspendPing) awaitCancellation()
            return 10L
        }
        override fun startVpn() {
            calls += "start"
            tunnel.status.value = VpnStatus.Connected
        }
        override fun stopVpn() {
            calls += "stop"
            tunnel.status.value = VpnStatus.Disconnected
        }
    }

    @Test fun leaveWithLowestSelectedStopsAndKeepsLowestSelected() {
        val tunnel = RecordingTunnel(connected = true)
        val models = app.models(source(), tunnel)
        app.onTheScreen(phone, models, onToggleClick = models.home::ToggleVpn) {
            onNodeWithContentDescription("LEAVE LOWEST", substring = true).performClick()
            onNodeWithContentDescription("CONNECT VIA LOWEST", substring = true).assertExists()
            assertEquals(listOf("stop"), tunnel.calls)
        }
    }

    @Test fun connectWithLowestMeasuresThenWaitsForPermission() {
        val tunnel = RecordingTunnel(connected = false)
        val models = app.models(source(), tunnel)
        app.onTheScreen(phone, models) {
            onNodeWithContentDescription("CONNECT VIA LOWEST", substring = true).performClick()
            waitForIdle()
            assertEquals(listOf("ping"), tunnel.calls)
            assertEquals(1, app.toggled)
            // Android forwards the queued selection once permission is granted.
            runOnIdle { models.home.ToggleVpn() }
            onNodeWithContentDescription("LEAVE LOWEST", substring = true).assertExists()
            assertEquals(listOf("ping", "start"), tunnel.calls)
        }
    }

    @Test fun cancellingDuringMeasurementIgnoresItsCompletionCallback() {
        val tunnel = RecordingTunnel(connected = false, suspendPing = true)
        val models = app.models(source(), tunnel)
        app.onTheScreen(phone, models, onToggleClick = models.home::ToggleVpn) {
            onNodeWithContentDescription("CONNECT VIA LOWEST", substring = true).performClick()
            onNodeWithContentDescription("CANCEL").performClick()
            onNodeWithContentDescription("CONNECT VIA LOWEST", substring = true).assertExists()
            assertEquals(listOf("ping", "stop"), tunnel.calls)
        }
    }

    @Test fun selectingLowestCardWhileConnectedMeasuresAndReconnects() {
        val tunnel = RecordingTunnel(connected = true)
        val models = app.models(source(), tunnel)
        app.onTheScreen(phone, models, onToggleClick = models.home::ToggleVpn) {
            onNodeWithText("Lowest latency").performClick()
            waitForIdle()
            assertEquals(listOf("ping", "stop", "start"), tunnel.calls)
        }
    }

    @Test fun leaveWithRegularProfileStops() {
        val tunnel = RecordingTunnel(connected = true)
        val models = app.models(source(lowest = false), tunnel)
        app.onTheScreen(phone, models, onToggleClick = models.home::ToggleVpn) {
            onNodeWithContentDescription("LEAVE ", substring = true).performClick()
            onNodeWithContentDescription("CONNECT VIA ", substring = true).assertExists()
            assertEquals(listOf("stop"), tunnel.calls)
        }
    }
}
