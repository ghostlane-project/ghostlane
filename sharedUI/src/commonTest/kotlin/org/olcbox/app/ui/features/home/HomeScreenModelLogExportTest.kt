package org.olcbox.app.ui.features.home

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.logs_saved
import multiplatform_app.sharedui.generated.resources.logs_share_failed
import org.jetbrains.compose.resources.getString
import org.olcbox.app.data.datasource.LocationsDataSource
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.exporter.ExportCancelled
import org.olcbox.app.data.exporter.LogExporter
import org.olcbox.app.data.importer.ConfigImporter
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.vpn.VpnManager
import org.olcbox.app.vpn.VpnStatus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What the screen is told after the log was saved, shared, or neither. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeScreenModelLogExportTest {
    private val models = mutableListOf<HomeScreenViewModel>()

    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun restore() {
        runBlocking { models.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    private fun model(answer: Result<String>) = HomeScreenViewModel(
        vpnManager = StillTunnel,
        locationsRepository = LocationsRepositoryImpl(EmptyStore),
        configImporter = NothingToImport,
        logExporter = object : LogExporter {
            override suspend fun writeLogs(target: Any, content: String) = answer
            override suspend fun shareLogs(content: String) = answer
        }
    ).also { models += it }

    /** The first thing said, or null when a moment passes in silence. */
    private suspend fun said(answer: Result<String>, ask: HomeScreenViewModel.((String) -> Unit) -> Unit): String? {
        val told = CompletableDeferred<String>()
        model(answer).ask { told.complete(it) }
        return withContext(Dispatchers.Default) { withTimeoutOrNull(1_000L) { told.await() } }
    }

    @Test fun aCancelIsThePersonsOwnAndIsNotAnswered() = runTest {
        val cancelled = Result.failure<String>(ExportCancelled())
        assertNull(said(cancelled) { tell -> onSaveLogsToFile("log.txt", onSaved = tell, onError = tell) })
        assertNull(said(cancelled) { tell -> onShareLogs(onShared = tell, onError = tell) })
    }

    @Test fun aShareWithNothingToSayIsNotAnswered() = runTest {
        assertNull(said(Result.success("")) { tell -> onShareLogs(onShared = tell, onError = tell) })
    }

    @Test fun aSaveAndAFailureAreStillSaid() = runTest {
        assertEquals(
            getString(Res.string.logs_saved),
            said(Result.success("")) { tell -> onSaveLogsToFile("log.txt", onSaved = tell, onError = tell) }
        )
        assertEquals(
            getString(Res.string.logs_share_failed),
            said(Result.failure(IllegalStateException())) { tell -> onShareLogs(onShared = tell, onError = tell) }
        )
    }
}

private object StillTunnel : VpnManager {
    override val logs: StateFlow<List<String>> = MutableStateFlow(emptyList())
    override val status = MutableStateFlow<VpnStatus>(VpnStatus.Disconnected)
    override val isConnected: StateFlow<Boolean> = MutableStateFlow(false)
    override val connectedSince = MutableStateFlow<Long?>(null)
    override fun needsPermission(): Boolean = false
    override fun startVpn() {}
    override fun stopVpn() {}
    override suspend fun ping(locationConfig: LocationConfig): Long? = null
    override suspend fun checkConnection(locationConfig: LocationConfig): Long? = null
}

private object EmptyStore : LocationsDataSource {
    private var stored = LocationBundleV4(settings = SubscriptionSettings(autoUpdate = false))
    override suspend fun loadLocationBundle(): LocationBundleV4? = stored
    override suspend fun saveLocationBundle(bundle: LocationBundleV4) { stored = bundle }
    override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
    override suspend fun loadLegacyActiveLocationId(): String? = null
}

private object NothingToImport : ConfigImporter {
    override fun getFromClipboard(): String? = null
    override fun copyToClipboard(text: String) {}
    override suspend fun readTextFromSource(source: Any): String? = null
}
