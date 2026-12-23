package org.olcbox.app.ui.features.home

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.olcbox.app.data.datasource.LocationsDataSource
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.exporter.LogExporter
import org.olcbox.app.data.importer.ConfigImporter
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.RatingRecord
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.vpn.VpnManager
import org.olcbox.app.vpn.VpnStatus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** When the app asks for a rating: where it works, seldom, and never after a failure. */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeScreenModelRatingTest {
    private val models = mutableListOf<HomeScreenViewModel>()
    private var now = START
    private var asked = 0
    private var canAsk = true

    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun restore() {
        runBlocking { models.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    private fun open(store: Store, tunnel: Tunnel) {
        models += HomeScreenViewModel(
            vpnManager = tunnel,
            locationsRepository = LocationsRepositoryImpl(store),
            configImporter = NoFiles,
            logExporter = NoFiles,
            clock = { now },
            askForRating = { if (canAsk) asked++; canAsk }
        )
    }

    /** A session of a minute and a second, and the tunnel down again. */
    private fun TestScope.session(tunnel: Tunnel, millis: Long = RatingRecord.GOOD_SESSION_MILLIS + 1_000L) {
        tunnel.status.value = VpnStatus.Connected
        advanceTimeBy(millis)
        tunnel.status.value = VpnStatus.Disconnected
    }

    @Test fun itAsksOnTheFifthDayASessionHeldAndNotOnTheSixth() = runTest {
        val store = Store()
        val tunnel = Tunnel()
        open(store, tunnel)

        repeat(4) {
            session(tunnel)
            session(tunnel)
            now += RatingRecord.DAY_MILLIS
        }
        assertEquals(0, asked, "four days, however many sessions in each")
        session(tunnel)
        assertEquals(1, asked)
        now += RatingRecord.DAY_MILLIS
        session(tunnel)

        assertEquals(1, asked)
        assertEquals(RatingRecord(goodDays = 1, lastGoodDay = now / RatingRecord.DAY_MILLIS, askedAt = now - RatingRecord.DAY_MILLIS), store.stored.rating)
    }

    @Test fun aSessionThatDidNotHoldCountsForNothing() = runTest {
        val store = Store(RatingRecord(goodDays = 4))
        val tunnel = Tunnel()
        open(store, tunnel)

        session(tunnel, millis = 30_000L)

        assertEquals(0, asked)
        assertEquals(4, store.stored.rating.goodDays)
    }

    @Test fun afterAFailureItDoesNotAskUntilTheAppIsOpenedAgain() = runTest {
        val store = Store(RatingRecord(goodDays = 5))
        val tunnel = Tunnel()
        open(store, tunnel)

        tunnel.status.value = VpnStatus.Error("no answer")
        session(tunnel)
        assertEquals(0, asked)

        val next = Tunnel()
        open(store, next)
        session(next)
        assertEquals(1, asked)
    }

    @Test fun whatCouldNotBeShownIsAskedNextTime() = runTest {
        val store = Store(RatingRecord(goodDays = 5))
        val tunnel = Tunnel()
        open(store, tunnel)

        canAsk = false
        session(tunnel)
        assertEquals(null, store.stored.rating.askedAt)
        canAsk = true
        session(tunnel)

        assertEquals(1, asked)
        assertEquals(now, store.stored.rating.askedAt)
    }

    @Test fun itAsksAgainAfterFourMonthsAndNotBefore() {
        val asked = RatingRecord(goodDays = 9, askedAt = START)
        assertFalse(asked.mayAsk(START + RatingRecord.ASK_AGAIN_MILLIS - 1))
        assertTrue(asked.mayAsk(START + RatingRecord.ASK_AGAIN_MILLIS))
        assertFalse(asked.asked(START).mayAsk(START + 2 * RatingRecord.ASK_AGAIN_MILLIS), "and only of who still uses it")
    }

    private companion object {
        const val START = 1_760_000_000_000L
    }

    private class Tunnel : VpnManager {
        override val logs: StateFlow<List<String>> = MutableStateFlow(emptyList())
        override val status = MutableStateFlow<VpnStatus>(VpnStatus.Disconnected)
        override val isConnected: StateFlow<Boolean> = MutableStateFlow(false)
        override val connectedSince: StateFlow<Long?> = MutableStateFlow(null)
        override fun needsPermission(): Boolean = false
        override fun startVpn() {}
        override fun stopVpn() {}
        override suspend fun ping(locationConfig: LocationConfig): Long? = null
        override suspend fun checkConnection(locationConfig: LocationConfig): Long? = null
    }

    private class Store(rating: RatingRecord = RatingRecord()) : LocationsDataSource {
        var stored = LocationBundleV4(settings = SubscriptionSettings(autoUpdate = false), rating = rating)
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
}
