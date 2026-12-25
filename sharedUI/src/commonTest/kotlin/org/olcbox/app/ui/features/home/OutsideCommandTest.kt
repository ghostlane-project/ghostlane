package org.olcbox.app.ui.features.home

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.blocked_invalid
import multiplatform_app.sharedui.generated.resources.command_open_first
import org.jetbrains.compose.resources.getString
import org.olcbox.app.data.datasource.LocationsDataSource
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.exporter.LogExporter
import org.olcbox.app.data.importer.ConfigImporter
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.net.LocationKind
import org.olcbox.app.vpn.CommandOutcome
import org.olcbox.app.vpn.OutsideCommand
import org.olcbox.app.vpn.VpnManager
import org.olcbox.app.vpn.OlcrtcFailure
import org.olcbox.app.vpn.VpnStatus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A command of Shortcuts or Siri goes the way of the big button and says how it went. */
@OptIn(ExperimentalCoroutinesApi::class)
class OutsideCommandTest {
    private val source = Lists()
    private val vpn = ScriptedVpn()
    private val models = mutableListOf<HomeScreenViewModel>()

    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun restore() {
        runBlocking { models.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    /** On a real clock: the model reads its sentences from files, on a real thread. */
    private fun run(command: OutsideCommand, running: Boolean = false, patience: Long = 10_000): CommandOutcome = runBlocking {
        val model = HomeScreenViewModel(
            vpnManager = vpn,
            locationsRepository = LocationsRepositoryImpl(source),
            configImporter = NoImporter,
            logExporter = NoExporter
        ).also { models += it }
        withContext(Dispatchers.Default) { model.runCommand(command, running, patience) }
    }

    @Test fun connectStartsTheTunnelAndSaysItIsUp() {
        vpn.afterStart = VpnStatus.Connected
        assertEquals(CommandOutcome.Connected, run(OutsideCommand.Connect))
        assertEquals(1 to 0, vpn.starts to vpn.stops)
    }

    @Test fun aTunnelThatIsUpIsNotStartedAgain() {
        // Up since before this process: the model's status has yet to hear of it.
        assertEquals(CommandOutcome.Connected, run(OutsideCommand.Connect, running = true))
        assertEquals(0 to 0, vpn.starts to vpn.stops)
    }

    /** The VPN was switched off in the system's settings while the app slept, and its status still says connected. */
    @Test fun aTunnelThatWentAwayWhileTheAppSleptIsStartedAgain() {
        for (command in listOf(OutsideCommand.Connect, OutsideCommand.Toggle)) {
            vpn.starts = 0
            vpn.status.value = VpnStatus.Connected
            vpn.afterStart = VpnStatus.Error("no answer")
            assertEquals(CommandOutcome.Refused(OlcrtcFailure.GENERIC), run(command, running = false), "$command")
            assertEquals(1 to 0, vpn.starts to vpn.stops, "$command")
        }
    }

    @Test fun disconnectStopsWhateverIsOrIsNotUp() {
        assertEquals(CommandOutcome.Disconnected, run(OutsideCommand.Disconnect, running = true))
        assertEquals(CommandOutcome.Disconnected, run(OutsideCommand.Disconnect))
        assertEquals(0 to 2, vpn.starts to vpn.stops)
    }

    @Test fun toggleGoesTheOtherWay() {
        vpn.afterStart = VpnStatus.Connected
        assertEquals(CommandOutcome.Connected, run(OutsideCommand.Toggle))
        assertEquals(CommandOutcome.Disconnected, run(OutsideCommand.Toggle, running = true))
        assertEquals(1 to 1, vpn.starts to vpn.stops)
    }

    @Test fun aFailureIsSaidAsTheScreenSaysIt() {
        vpn.afterStart = VpnStatus.Error("the server's name did not resolve")
        assertEquals(CommandOutcome.Refused(OlcrtcFailure.GENERIC), run(OutsideCommand.Connect))
    }

    @Test fun aConnectionThatTakesLongerIsLeftToGoOn() {
        vpn.afterStart = VpnStatus.Connecting
        assertEquals(CommandOutcome.Connecting, run(OutsideCommand.Connect, patience = 400))
        assertEquals(1 to 0, vpn.starts to vpn.stops)
    }

    @Test fun theFirstConnectionIsMadeInTheApp() {
        source.stored = source.stored.copy(vpnDisclosureAcceptedAt = null)
        assertEquals(CommandOutcome.Refused(text(Res.string.command_open_first)), run(OutsideCommand.Connect))
        assertEquals(0, vpn.starts)
    }

    @Test fun nothingToConnectToIsSaid() {
        source.stored = LocationBundleV4(vpnDisclosureAcceptedAt = 1)
        assertEquals(CommandOutcome.Refused(text(Res.string.blocked_invalid)), run(OutsideCommand.Connect))
        assertEquals(0, vpn.starts)
    }

    private fun text(resource: org.jetbrains.compose.resources.StringResource) = runBlocking { getString(resource) }

    private class Lists : LocationsDataSource {
        var stored = LocationBundleV4(
            activeLocationId = "one",
            locations = listOf(
                LocationEntry(
                    storageId = "one", subscriptionUrl = "https://example.com/sub", kind = LocationKind.Vless,
                    rawLink = "vless://11111111-1111-1111-1111-111111111111@192.0.2.4:443?security=reality&encryption=none" +
                        "&pbk=PUBKEY&sid=ab12&fp=chrome&sni=www.example.com&flow=xtls-rprx-vision&type=tcp#DE"
                )
            ),
            settings = SubscriptionSettings(autoUpdate = false, smartConnect = false),
            vpnDisclosureAcceptedAt = 1
        )

        override suspend fun loadLocationBundle(): LocationBundleV4 = stored
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) { stored = bundle }
        override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
        override suspend fun loadLegacyActiveLocationId(): String? = null
    }

    private class ScriptedVpn : VpnManager {
        var afterStart: VpnStatus = VpnStatus.Connecting
        var starts = 0
        var stops = 0
        override val logs: StateFlow<List<String>> = MutableStateFlow(emptyList())
        override val status = MutableStateFlow<VpnStatus>(VpnStatus.Disconnected)
        override val isConnected: StateFlow<Boolean> = MutableStateFlow(false)
        override val connectedSince = MutableStateFlow<Long?>(null)
        override suspend fun measureCurrentChannel(): Long? = null
        override fun needsPermission(): Boolean = false
        override fun startVpn() { starts++; status.value = VpnStatus.Connecting; status.value = afterStart }
        override fun stopVpn() { stops++; status.value = VpnStatus.Disconnected }
        override suspend fun ping(locationConfig: LocationConfig): Long? = null
        override suspend fun checkConnection(locationConfig: LocationConfig): Long? = null
    }

    private object NoImporter : ConfigImporter {
        override fun getFromClipboard(): String? = null
        override fun copyToClipboard(text: String) {}
        override suspend fun readTextFromSource(source: Any): String? = null
    }

    private object NoExporter : LogExporter {
        override suspend fun writeLogs(target: Any, content: String): Result<String> = Result.success("")
    }
}
