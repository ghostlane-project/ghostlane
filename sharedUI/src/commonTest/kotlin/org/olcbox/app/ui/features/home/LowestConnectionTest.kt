package org.olcbox.app.ui.features.home

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.olcbox.app.data.datasource.LocationsDataSource
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.model.*
import org.olcbox.app.net.LocationKind
import org.olcbox.app.vpn.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class LowestConnectionTest {
    private fun entry(id: String, subscription: String? = "https://example.com/sub") = LocationEntry(
        storageId = id, name = id, subscriptionUrl = subscription, kind = LocationKind.Vless,
        rawLink = "vless://11111111-1111-1111-1111-111111111111@$id.example.com:443?type=tcp&security=none#$id"
    )

    private class Source(var bundle: LocationBundleV4) : LocationsDataSource {
        override suspend fun loadLocationBundle() = bundle
        override suspend fun saveLocationBundle(bundle: LocationBundleV4) { this.bundle = bundle }
        override suspend fun loadLegacyLocations() = emptyList<Pair<String, String>>()
        override suspend fun loadLegacyActiveLocationId(): String? = null
    }

    private class Vpn : VpnManager {
        override val logs = MutableStateFlow(emptyList<String>())
        override val status = MutableStateFlow<VpnStatus>(VpnStatus.Disconnected)
        override val isConnected = MutableStateFlow(false)
        override val connectedSince = MutableStateFlow<Long?>(null)
        var onStart: () -> Unit = { status.value = VpnStatus.Connected }
        var probe: suspend (LocationConfig) -> Long? = { if (it.name == "fast") 10 else 100 }
        var starts = 0
        var stops = 0
        override fun needsPermission() = false
        override fun canPing(locationConfig: LocationConfig) = true
        override fun startVpn() { starts++; onStart() }
        override fun stopVpn() { stops++; status.value = VpnStatus.Disconnected }
        override suspend fun ping(locationConfig: LocationConfig) = probe(locationConfig)
        override suspend fun checkConnection(locationConfig: LocationConfig): Long? = error("Must not open a second tunnel")
    }

    private fun repository(entries: List<LocationEntry>) = LocationsRepositoryImpl(Source(LocationBundleV4(
        activeLocationId = entries.first().storageId, locations = entries,
        settings = SubscriptionSettings(autoUpdate = false, autoSelectLowest = true)
    )))

    @Test fun choosesFastestInTheSameSubscriptionAndRetainsItDuringMigration() = runTest {
        val repo = repository(listOf(entry("slow"), entry("fast"), entry("outside", "https://other.com/sub")))
        val vpn = Vpn()
        val task = launch { LowestConnection(vpn, repo) {}.run() }
        runCurrent()
        assertEquals("fast", repo.getActiveLocationId())
        assertEquals(1, vpn.starts)
        vpn.status.value = VpnStatus.Reconnecting
        runCurrent()
        vpn.status.value = VpnStatus.Connected
        advanceTimeBy(60_000)
        assertEquals(1, vpn.starts)
        task.cancelAndJoin()
    }

    @Test fun displayedMeasurementOrderIsReusedWithoutHiddenProbes() = runTest {
        val repo = repository(listOf(entry("first"), entry("winner"), entry("third")))
        val vpn = Vpn().apply { probe = { error("Connect must not measure twice") } }
        val task = launch {
            LowestConnection(vpn, repo) {}.run(listOf("winner", "third", "first"))
        }
        runCurrent()
        assertEquals("winner", repo.getActiveLocationId())
        assertEquals(1, vpn.starts)
        task.cancelAndJoin()
    }

    @Test fun terminalFailureStopsOldTunnelAndRetriesAfterCooldown() = runTest {
        val repo = repository(listOf(entry("slow"), entry("fast")))
        val vpn = Vpn()
        val task = launch { LowestConnection(vpn, repo) {}.run() }
        runCurrent()
        vpn.status.value = VpnStatus.Error("transport exhausted retries")
        runCurrent()
        assertEquals(1, vpn.starts)
        assertTrue(vpn.stops > 0)
        advanceTimeBy(15_000); runCurrent()
        assertEquals(2, vpn.starts)
        assertEquals("slow", repo.getActiveLocationId())
        task.cancelAndJoin()
    }

    @Test fun cancellationDuringRankingNeverStartsATunnel() = runTest {
        val repo = repository(listOf(entry("slow"), entry("fast")))
        val vpn = Vpn().apply { probe = { awaitCancellation() } }
        val task = launch { LowestConnection(vpn, repo) {}.run() }
        runCurrent()
        task.cancelAndJoin()
        advanceUntilIdle()
        assertEquals(0, vpn.starts)
        assertEquals("slow", repo.getActiveLocationId())
    }

    @Test fun cancellationDuringCooldownDoesNotReconnect() = runTest {
        val repo = repository(listOf(entry("slow"), entry("fast")))
        val vpn = Vpn()
        val task = launch { LowestConnection(vpn, repo) {}.run() }
        runCurrent()
        vpn.status.value = VpnStatus.Error("failed")
        runCurrent()
        task.cancelAndJoin()
        advanceUntilIdle()
        assertEquals(1, vpn.starts)
    }

    @Test fun missingEchoesAreUnknownAndRoomsAreNeverJoinedForRanking() = runTest {
        val room = LocationEntry(storageId = "room", name = "room", legacyId = "meeting", legacyKey = "key")
        val entries = listOf(entry("first"), entry("selected"), room)
        val vpn = Vpn().apply { probe = {
            assertNotEquals(LocationKind.Olcrtc, it.kind)
            null
        } }
        val ranked = LowestConnection(vpn, repository(entries)) {}.rank(entries, "selected")
        assertEquals(listOf("selected", "first", "room"), ranked.map { it.storageId })
    }

    @Test fun aDeletedFallbackIsNotResurrectedAfterCooldown() = runTest {
        val repo = repository(listOf(entry("slow"), entry("fast")))
        val vpn = Vpn()
        val outcome = async { runCatching { LowestConnection(vpn, repo) {}.run() } }
        runCurrent()
        vpn.status.value = VpnStatus.Error("failed")
        runCurrent()
        repo.deleteLocation("slow")
        advanceTimeBy(15_000); runCurrent()
        assertTrue(outcome.await().isFailure)
        assertEquals(1, vpn.starts)
    }

    @Test fun stopFromOutsideTheAppDoesNotTriggerFailover() = runTest {
        val repo = repository(listOf(entry("slow"), entry("fast")))
        val vpn = Vpn()
        val task = launch { LowestConnection(vpn, repo) {}.run() }
        runCurrent()
        vpn.status.value = VpnStatus.Disconnected
        task.join()
        advanceUntilIdle()
        assertEquals(1, vpn.starts)
    }

    // Another server would only put the administrator question to the person again.
    @Test fun aRefusedPasswordTriesNoOtherServer() = runTest {
        for (sentence in listOf(ADMIN_RIGHTS_REFUSED, ADMIN_RIGHTS_REFUSED_NO_PROXY)) {
            val repo = repository(listOf(entry("a"), entry("b"), entry("c")))
            val vpn = Vpn().apply { onStart = { status.value = VpnStatus.Error(sentence) } }
            val task = launch { LowestConnection(vpn, repo) {}.run() }
            advanceUntilIdle()
            task.join()
            assertEquals(1, vpn.starts)
            assertEquals(VpnStatus.Error(sentence), vpn.status.value)
        }
    }

    @Test fun failedStartsHaveAFiniteAttemptBudget() = runTest {
        val repo = repository(listOf(entry("a"), entry("b"), entry("c"), entry("d")))
        val vpn = Vpn().apply { onStart = { status.value = VpnStatus.Error("refused") } }
        val outcome = async { runCatching { LowestConnection(vpn, repo) {}.run() } }
        advanceUntilIdle()
        assertTrue(outcome.await().isFailure)
        assertEquals(3, vpn.starts)
    }

    @Test fun disablingLowestDuringCooldownDoesNotStartTheNextServer() = runTest {
        val repo = repository(listOf(entry("slow"), entry("fast")))
        val vpn = Vpn()
        val task = launch { LowestConnection(vpn, repo) {}.run() }
        runCurrent()
        vpn.status.value = VpnStatus.Error("failed")
        runCurrent()
        repo.saveSubscriptionSettings(SubscriptionSettings(autoSelectLowest = false))
        advanceUntilIdle()
        task.join()
        assertEquals(1, vpn.starts)
    }

    @Test fun aConnectionStartedElsewhereDuringRankingIsNotReplaced() = runTest {
        val repo = repository(listOf(entry("slow"), entry("fast")))
        val vpn = Vpn().apply { probe = { delay(1_000); 10 } }
        val task = launch { LowestConnection(vpn, repo) {}.run() }
        runCurrent()
        vpn.status.value = VpnStatus.Connected
        advanceUntilIdle()
        task.join()
        assertEquals(0, vpn.starts)
        assertEquals(VpnStatus.Connected, vpn.status.value)
    }

    @Test fun stalledRankingHasABudgetAndKeepsUnknownServersEligible() = runTest {
        val repo = repository(listOf(entry("slow"), entry("fast")))
        val vpn = Vpn().apply { probe = { awaitCancellation() } }
        val task = launch { LowestConnection(vpn, repo) {}.run() }
        runCurrent()
        advanceTimeBy(6_000); runCurrent()
        assertEquals(1, vpn.starts)
        assertEquals("slow", repo.getActiveLocationId())
        task.cancelAndJoin()
    }

    @Test fun anOsStopDuringConnectionIsNotRetried() = runTest {
        val repo = repository(listOf(entry("slow"), entry("fast")))
        val vpn = Vpn().apply { onStart = { status.value = VpnStatus.Connecting } }
        val task = launch { LowestConnection(vpn, repo) {}.run() }
        runCurrent()
        vpn.status.value = VpnStatus.Disconnected
        advanceUntilIdle()
        task.join()
        assertEquals(1, vpn.starts)
    }

    // The Linux desktop's kill switch holds traffic after its tunnel died, and
    // only the user takes that block away. A stop asked for here, on the way to
    // measuring, would be the app letting the traffic out by itself; and from
    // behind the block nothing can be measured anyway.
    @Test fun underTheKillSwitchTheSelectedServerIsConnectedWithoutAStopOrAMeasurement() = runTest {
        val repo = repository(listOf(entry("slow"), entry("fast")))
        val vpn = Vpn().apply {
            status.value = VpnStatus.Error(KILL_SWITCH_HOLDS_TRAFFIC)
            probe = { error("Nothing can be measured from behind the block") }
        }
        LowestConnection(vpn, repo) {}.run()
        assertEquals(1, vpn.starts)
        assertEquals(0, vpn.stops)
        assertEquals("slow", repo.getActiveLocationId())
    }

    // Another server could only be tried from outside the block, so a tunnel
    // that died into it is not failed over: the sentence stays on the screen.
    @Test fun aTunnelThatDiedIntoTheKillSwitchIsNeitherStoppedNorFailedOver() = runTest {
        val repo = repository(listOf(entry("slow"), entry("fast")))
        val vpn = Vpn()
        val task = launch { LowestConnection(vpn, repo) {}.run() }
        runCurrent()
        assertEquals(1, vpn.starts)
        vpn.status.value = VpnStatus.Error(KILL_SWITCH_HOLDS_TRAFFIC)
        advanceUntilIdle()
        task.join()
        assertEquals(1, vpn.starts)
        assertEquals(0, vpn.stops)
        assertEquals(VpnStatus.Error(KILL_SWITCH_HOLDS_TRAFFIC), vpn.status.value)
    }
}
