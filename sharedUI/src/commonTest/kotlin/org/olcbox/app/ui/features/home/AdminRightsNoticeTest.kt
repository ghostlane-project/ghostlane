package org.olcbox.app.ui.features.home

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.olcbox.app.data.datasource.LocationsDataSource
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.exporter.LogExporter
import org.olcbox.app.data.importer.ConfigImporter
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.net.LocationKind
import org.olcbox.app.vpn.VpnManager
import org.olcbox.app.vpn.ADMIN_PASSWORD_AHEAD
import org.olcbox.app.vpn.ADMIN_RIGHTS_REFUSED
import org.olcbox.app.vpn.ADMIN_RIGHTS_REFUSED_NO_PROXY
import org.olcbox.app.vpn.VpnStatus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the screen says around a desktop's administrator question. */
@OptIn(ExperimentalCoroutinesApi::class)
class AdminRightsNoticeTest {
    private val idle = HomeScreenState(
        isVpnConnected = false,
        selectedLocation = null,
        configData = LocationConfig(),
        shouldShowConfigInvalidReminder = false,
        canStartVpn = true,
        startBlockedReason = null
    )

    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun restore() = Dispatchers.resetMain()

    // The Windows app reopened with rights, told as well to "connect on launch": the second of
    // the two must not be read as a press on Cancel.
    @Test fun aConnectNobodyPressedForIsMadeOnceAndNeverCancelled() = runTest {
        val vpn = Vpn()
        val model = model(vpn)
        model.loadCurrentConfig()
        runCurrent()

        model.connectUnasked()
        runCurrent()
        model.connectUnasked()
        runCurrent()

        assertEquals(1, vpn.starts)
        assertEquals(0, vpn.stops)
        model.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
    }

    @Test fun theModelSaysWhatTheSystemIsAskedFor() = runTest {
        val vpn = Vpn()
        val model = model(vpn)
        vpn.status.value = VpnStatus.Connecting
        vpn.askingForAdminPassword.value = true
        runCurrent()
        assertEquals(ADMIN_PASSWORD_AHEAD, model.state.value.underWay)
        assertNull(model.state.value.notice())

        vpn.askingForAdminPassword.value = false
        runCurrent()
        assertNull(model.state.value.underWay)
        model.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
    }

    private fun model(vpn: Vpn) = HomeScreenViewModel(
        vpnManager = vpn,
        locationsRepository = LocationsRepositoryImpl(Store()),
        configImporter = NoFiles,
        logExporter = NoFiles
    )

    private class Vpn : VpnManager {
        override val logs: StateFlow<List<String>> = MutableStateFlow(emptyList())
        override val status = MutableStateFlow<VpnStatus>(VpnStatus.Disconnected)
        override val isConnected: StateFlow<Boolean> = MutableStateFlow(false)
        override val connectedSince: StateFlow<Long?> = MutableStateFlow(null)
        override val askingForAdminPassword = MutableStateFlow(false)
        var starts = 0
        var stops = 0
        override fun needsPermission(): Boolean = false
        override fun startVpn() {
            starts++
            status.value = VpnStatus.Connecting
        }
        override fun stopVpn() { stops++ }
        override suspend fun ping(locationConfig: LocationConfig): Long? = null
        override suspend fun checkConnection(locationConfig: LocationConfig): Long? = null
    }

    private class Store : LocationsDataSource {
        private var stored = LocationBundleV4(
            activeLocationId = "one",
            locations = listOf(
                LocationEntry(
                    storageId = "one",
                    name = "one",
                    kind = LocationKind.Vless,
                    rawLink = "vless://11111111-1111-1111-1111-111111111111@one.example.com:443?type=tcp&security=none#one"
                )
            ),
            settings = SubscriptionSettings(autoUpdate = false)
        )
        override suspend fun loadLocationBundle(): LocationBundleV4 = stored
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) { stored = bundle }
        override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
        override suspend fun loadLegacyActiveLocationId(): String? = null
    }

    private object NoFiles : ConfigImporter, LogExporter {
        override fun getFromClipboard(): String? = null
        override fun copyToClipboard(text: String) {}
        override suspend fun readTextFromSource(source: Any): String? = null
        override suspend fun writeLogs(target: Any, content: String): Result<String> = Result.success("")
    }

    @Test fun theQuestionIsAnnouncedWhileTheConnectWaitsForIt() {
        val waiting = idle.applying(VpnStatus.Connecting).copy(asksPassword = true)
        // in the strip's calm line and not in the red box, and not left behind once it is answered
        assertEquals(ADMIN_PASSWORD_AHEAD, waiting.underWay)
        assertNull(waiting.notice())
        assertNull(waiting.copy(asksPassword = false).underWay)
        assertNull(waiting.applying(VpnStatus.Disconnected).underWay)
    }

    @Test fun aRefusalIsShownInTheAppsOwnWordsAndIsTranslated() {
        val refused = idle.applying(VpnStatus.Error(ADMIN_RIGHTS_REFUSED))
        assertEquals(ADMIN_RIGHTS_REFUSED, refused.notice())
        for (sentence in listOf(ADMIN_RIGHTS_REFUSED, ADMIN_RIGHTS_REFUSED_NO_PROXY, ADMIN_PASSWORD_AHEAD)) {
            assertTrue(sentence in NOTICES, sentence)
        }
    }
}
