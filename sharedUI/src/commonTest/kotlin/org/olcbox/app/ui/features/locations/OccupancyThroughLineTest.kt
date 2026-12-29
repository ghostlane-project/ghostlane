package org.olcbox.app.ui.features.locations

import androidx.lifecycle.viewModelScope
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.olcbox.app.data.datasource.LocationsDataSource
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.net.OlcrtcStatusClient
import org.olcbox.app.vpn.OwnRequestWay
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** When the app asks how full a room is, and when it does not ask. */
class OccupancyThroughLineTest {

    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun reset() = Dispatchers.resetMain()

    private val key = "a".repeat(64)

    @Test
    fun aKeyTheServiceDoesNotKnowIsAskedOnce() = runTest {
        assertEquals(1, askedAfterThreePasses(OwnRequestWay.Direct))
    }

    @Test
    fun withASessionUpAndNoWayThroughItNothingIsAsked() = runTest {
        assertEquals(0, askedAfterThreePasses(OwnRequestWay.Closed))
    }

    /** The board opens, its lists load and its tick starts within a moment: one question all the same. */
    @Test
    fun aPassInFlightIsNotStartedAgain() = runTest {
        assertEquals(1, askedAfterThreePasses(OwnRequestWay.Direct, answersAfterMs = 500))
    }

    private suspend fun askedAfterThreePasses(way: OwnRequestWay, answersAfterMs: Long = 0): Int {
        var asked = 0
        val client = HttpClient(
            MockEngine {
                asked++
                withContext(Dispatchers.Default) { delay(answersAfterMs) }
                respond("", HttpStatusCode.NotFound)
            }
        )
        val store = Store(
            LocationBundleV4(
                locations = listOf(
                    LocationEntry.from(
                        storageId = "theirs",
                        location = LocationConfig("Room", "room", key, LocationConfig.PROVIDER_TELEMOST),
                        subscriptionUrl = "https://lists.example.test/a"
                    )
                )
            )
        )
        val vm = LocationViewModel(LocationsRepositoryImpl(store), OlcrtcStatusClient(client), { way })
        try {
            val loaded = CompletableDeferred<Unit>()
            vm.loadLocations { loaded.complete(Unit) }
            withContext(Dispatchers.Default) { withTimeout(10_000) { loaded.await() } }
            repeat(3) {
                vm.refreshOlcrtcSlots()
                withContext(Dispatchers.Default) { delay(300) }
            }
        } finally {
            vm.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            client.close()
        }
        return asked
    }

    private class Store(var stored: LocationBundleV4?) : LocationsDataSource {
        override suspend fun loadLocationBundle(): LocationBundleV4? = stored
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) {
            stored = bundle
        }
        override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
        override suspend fun loadLegacyActiveLocationId(): String? = null
    }
}
