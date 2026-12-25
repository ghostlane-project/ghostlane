package org.olcbox.app.ios

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import kotlin.native.runtime.GC
import kotlinx.cinterop.ExperimentalForeignApi
import kotlin.native.runtime.NativeRuntimeApi
import kotlin.random.Random
import kotlin.time.TimeSource
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.olcbox.app.data.datasource.LocationsDataSource
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.exporter.LogExporter
import org.olcbox.app.data.importer.ConfigImporter
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.log.LogScrubber
import org.olcbox.app.ui.OlcboxAppContent
import org.olcbox.app.ui.features.home.HomeScreenViewModel
import org.olcbox.app.ui.features.home.logsSheetOpenAtStart
import org.olcbox.app.ui.features.locations.LocationViewModel
import org.olcbox.app.ui.navigation.AppScreen
import org.olcbox.app.ui.theme.AppTheme
import org.olcbox.app.util.nowMillis
import org.olcbox.app.vpn.TrafficCounters
import org.olcbox.app.vpn.VpnManager
import org.olcbox.app.vpn.VpnStatus
import platform.Foundation.NSProcessInfo
import platform.UIKit.UIViewController
import platform.posix.fflush
import platform.posix.stdout

/*
 * The app's own home screen over a tunnel that is not there, for the memory
 * measurement (scripts/ios-app-memory). Compiled only with
 * -Polcbox.memoryProbe=true. What is around the screen follows IosApp in
 * MainViewController.kt: a change there that matters to memory is made here too.
 *
 * GL_PROBE_LEG: home (connected), idle (disconnected), logs (connected, the log
 * sheet open) or gc (as home, with a forced collection every 30 s).
 * GL_PROBE_LINES_PER_SECOND: how fast a connected tunnel writes its log.
 */
@OptIn(NativeRuntimeApi::class, ExperimentalStdlibApi::class, ExperimentalForeignApi::class)
fun memoryProbeViewController(): UIViewController {
    val environment = NSProcessInfo.processInfo.environment
    val leg = environment["GL_PROBE_LEG"] as? String ?: "home"
    require(leg in setOf("home", "idle", "logs", "gc")) { "unknown leg $leg" }
    val linesPerSecond = (environment["GL_PROBE_LINES_PER_SECOND"] as? String)?.toIntOrNull()?.coerceIn(1, 50) ?: 2
    val connected = leg != "idle"
    logsSheetOpenAtStart = leg == "logs"

    val tunnel = ProbeTunnel(connected)
    val repository = LocationsRepositoryImpl(ProbeStore(probeBundle()))
    val home = HomeScreenViewModel(
        vpnManager = tunnel,
        locationsRepository = repository,
        configImporter = ImportsNothing,
        logExporter = ExportsNothing
    )
    val locations = LocationViewModel(repository)

    val scope = MainScope()
    if (connected) {
        scope.launch {
            var n = 0L
            while (true) {
                delay(1_000L / linesPerSecond)
                tunnel.write(n++)
            }
        }
    }
    scope.launch {
        val started = TimeSource.Monotonic.markNow()
        var seconds = 0
        while (true) {
            delay(1_000)
            seconds++
            if (leg == "gc" && seconds % 30 == 0) GC.collect()
            if (seconds % 5 == 0) {
                val info = GC.lastGCInfo
                val live = info?.memoryUsageAfter?.values?.sumOf { it.totalObjectsSizeBytes } ?: -1L
                println(
                    "probe t=${started.elapsedNow().inWholeSeconds} gcEpoch=${info?.epoch ?: -1} " +
                        "heapBytes=$live logLines=${tunnel.logs.value.size} readings=${tunnel.readings}"
                )
                // Standard output is a file here, and buffered.
                fflush(stdout)
            }
        }
    }

    return ComposeUIViewController {
        LaunchedEffect(Unit) {
            locations.loadLocations()
            home.loadCurrentConfig()
        }
        AppTheme {
            // The states IosApp's root collects, so that what recomposes it does here.
            val homeState by home.state.collectAsState()
            val subscriptionSettings by home.subscriptionSettings.collectAsState()
            val routingSettings by home.routingSettings.collectAsState()
            @Suppress("UNUSED_EXPRESSION")
            Triple(homeState.isVpnConnected, subscriptionSettings, routingSettings)
            Box(modifier = Modifier.fillMaxSize()) {
                OlcboxAppContent(
                    homeViewModel = home,
                    locationViewModel = locations,
                    currentScreen = AppScreen.Home,
                    onNavigate = {},
                    onToggleClick = {},
                    onImportFileRequested = {},
                    onImportFromClipboardRequested = { _, _ -> },
                    onSaveLogsRequested = { _, _ -> },
                    showAppSettingsButton = true,
                    showGetSubscription = false,
                    showCustomLocation = false,
                    canScanQr = true,
                    onAppSettingsClick = {}
                )
            }
        }
    }
}

/** Connected or not for the whole run; its counters move at every reading. */
private class ProbeTunnel(private val connected: Boolean) : VpnManager {
    // Full from the start: the state a session is in after its first minutes.
    private val lines = MutableStateFlow(if (connected) List(MAX_LINES) { line(it - MAX_LINES.toLong()) } else emptyList())
    private var bytesIn = 0L
    private var bytesOut = 0L
    var readings = 0
        private set

    override val logs: StateFlow<List<String>> = lines
    override val status = MutableStateFlow(if (connected) VpnStatus.Connected else VpnStatus.Disconnected)
    override val isConnected: StateFlow<Boolean> = MutableStateFlow(connected)
    override val connectedSince = MutableStateFlow(if (connected) nowMillis() else null)
    override val countsTraffic: Boolean get() = true

    fun write(n: Long) {
        lines.value = (lines.value + line(n)).takeLast(MAX_LINES)
    }

    override suspend fun readTraffic(): TrafficCounters? {
        if (!connected) return null
        readings++
        bytesIn += Random.nextLong(1_000, 2_000_000)
        bytesOut += Random.nextLong(500, 100_000)
        return TrafficCounters(bytesIn, bytesOut)
    }

    override fun needsPermission(): Boolean = false
    override fun startVpn() {}
    override fun stopVpn() {}
    override fun canPing(locationConfig: LocationConfig) = false
    override suspend fun ping(locationConfig: LocationConfig): Long? = null
    override suspend fun checkConnection(locationConfig: LocationConfig): Long? = null

    private companion object {
        /** IosVpnManager's MAX_LOG_LINES. */
        const val MAX_LINES = 500

        fun line(n: Long): String = LogScrubber.default.scrub(
            "[core] line $n: connection ${n % 97} to host-${n % 13}.example.invalid:443 closed after ${n % 4096} ms"
        )
    }
}

private class ProbeStore(private var stored: LocationBundleV4) : LocationsDataSource {
    override suspend fun loadLocationBundle(): LocationBundleV4 = stored
    override suspend fun saveLocationBundle(bundle: LocationBundleV4) {
        stored = bundle
    }
    override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
    override suspend fun loadLegacyActiveLocationId(): String? = null
}

/** A server list of a few countries, each with two carriers. Nothing here is fetched. */
private fun probeBundle(): LocationBundleV4 {
    val carriers = listOf(
        LocationConfig.PROVIDER_TELEMOST to LocationConfig.TRANSPORT_VP8CHANNEL,
        LocationConfig.PROVIDER_JITSI to LocationConfig.TRANSPORT_DATACHANNEL
    )
    val entries = listOf("Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot").flatMap { country ->
        carriers.mapIndexed { i, (provider, transport) ->
            val name = "$country · olcRTC ${i + 1}"
            LocationEntry.from(
                storageId = "probe-$country-$i",
                location = LocationConfig(
                    name = name,
                    id = "room-$country-$i",
                    key = "k".repeat(64),
                    bypassProvider = provider,
                    transport = transport
                ).normalized(),
                subscriptionUrl = "https://list.example.invalid/sub"
            )
        }
    }
    return LocationBundleV4(
        activeLocationId = entries.first().storageId,
        locations = entries,
        settings = SubscriptionSettings(autoUpdate = false),
        onboardingSeenAt = 1L,
        vpnDisclosureAcceptedAt = 1L
    )
}

private object ImportsNothing : ConfigImporter {
    override fun getFromClipboard(): String? = null
    override fun copyToClipboard(text: String) {}
    override suspend fun readTextFromSource(source: Any): String? = null
}

private object ExportsNothing : LogExporter {
    override suspend fun writeLogs(target: Any, content: String): Result<String> = Result.success("")
}
