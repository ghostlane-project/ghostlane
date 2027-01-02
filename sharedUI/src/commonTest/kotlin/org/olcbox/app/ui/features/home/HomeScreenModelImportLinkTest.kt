package org.olcbox.app.ui.features.home

import multiplatform_app.sharedui.generated.resources.Res
import multiplatform_app.sharedui.generated.resources.mismatch_explanation
import org.jetbrains.compose.resources.getString
import multiplatform_app.sharedui.generated.resources.import_nested_only
import multiplatform_app.sharedui.generated.resources.import_nothing_valid
import multiplatform_app.sharedui.generated.resources.import_read_failed
import io.ktor.http.HttpStatusCode
import org.olcbox.app.data.repository.SubscriptionRefreshError
import org.olcbox.app.data.repository.SubscriptionRefreshFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.cancel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.headersOf
import org.olcbox.app.net.ChannelMeasurement
import org.olcbox.app.data.datasource.LocationsDataSource
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.exporter.LogExporter
import org.olcbox.app.data.importer.ConfigImporter
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.LocationMetadata
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.SubscriptionMetadata
import org.olcbox.app.net.ImportLink
import org.olcbox.app.util.nowMillis
import org.olcbox.app.vpn.VpnManager
import org.olcbox.app.vpn.VpnStatus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class HomeScreenModelImportLinkTest {
    private val source = MemoryLocationsDataSource()
    private val repository = LocationsRepositoryImpl(source)
    private val models = mutableListOf<HomeScreenViewModel>()

    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun restore() {
        // IO continuations must finish before resetting the test Main dispatcher;
        // otherwise a previous view model can crash the following test class.
        runBlocking { models.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    private fun viewModel(vpn: IdleVpnManager = IdleVpnManager()) = HomeScreenViewModel(
        vpnManager = vpn,
        locationsRepository = repository,
        configImporter = NoConfigImporter,
        logExporter = NoLogExporter
    ).also { models += it }

    // The import hops to Dispatchers.IO, a real thread; virtual time would
    // race ahead of it, so the wait is measured in real seconds.
    private suspend fun awaitForReal(outcome: CompletableDeferred<String>): String =
        withContext(Dispatchers.Default.limitedParallelism(1)) { withTimeout(10_000) { outcome.await() } }

    private val realityLink = "vless://11111111-1111-1111-1111-111111111111@1.2.3.4:443" +
        "?security=reality&encryption=none&pbk=PUBKEY&sid=ab12&fp=chrome&sni=www.example.com&flow=xtls-rprx-vision&type=tcp#DE"

    @Test fun anImportSaysHowManyLinesWereLeftOutAndWhy() = runTest {
        val vm = viewModel()
        val said = CompletableDeferred<String>()
        vm.onImportFullConfig("$realityLink\nssr://abc\nvless://broken", {}, { said.complete(it) })

        assertEquals("Added: 1. Left out: 2 (not supported: 1 · damaged: 1).", awaitForReal(said))
    }

    @Test fun stopDuringLowestRankingCancelsThePendingStart() = runTest {
        source.stored = LocationBundleV4(
            activeLocationId = "one",
            locations = listOf(org.olcbox.app.data.model.LocationEntry(
                storageId = "one", subscriptionUrl = "https://example.com/sub",
                kind = org.olcbox.app.net.LocationKind.Vless, rawLink = realityLink
            )),
            settings = org.olcbox.app.data.model.SubscriptionSettings(autoUpdate = false, autoSelectLowest = true)
        )
        val vpn = IdleVpnManager()
        val entered = CompletableDeferred<Unit>()
        vpn.probe = { entered.complete(Unit); awaitCancellation() }
        val vm = viewModel(vpn)
        try {
            withContext(Dispatchers.Default) { withTimeout(10_000) { vm.subscriptionSettingsLoaded.first { it } } }
            // The sentence a connect reads on its way to the ranking, read here
            // first. The first string a process asks for is read from its file
            // on a real thread, and the model went on from there: the ranking
            // then ran beside this test instead of inside it, and the test's
            // clock, which is not a real one, ran the ranking's six seconds
            // out before a single probe had been entered. So this test passed
            // after any test that had read a string, and hung for its whole
            // minute when it was the first in its process, as it is when run
            // by itself.
            getString(Res.string.mismatch_explanation)
            vm.ToggleVpn()
            entered.await()
            assertTrue(vm.state.value.isVpnLoading)
            vm.ToggleVpn()
            assertEquals(0, vpn.starts)
            assertEquals(1, vpn.stops)
            assertEquals(false, vm.state.value.isVpnLoading)
        } finally { vm.viewModelScope.cancel() }
    }

    /** The first launch can be a provider's link: the welcome screen, which asks for a list, is not shown over it. */
    @Test fun aListAddedOnTheFirstLaunchLeavesNoWelcomeScreen() = runTest {
        val vm = viewModel()
        withContext(Dispatchers.Default) { withTimeout(10_000) { vm.onboardingSeen.first { it == false } } }
        val outcome = CompletableDeferred<String>()
        vm.onImportFullConfig("neither a link nor a list", { outcome.complete("added") }, { outcome.complete("refused") })
        assertEquals("refused", awaitForReal(outcome))
        assertEquals(false, vm.onboardingSeen.value, "nothing was added")

        val added = CompletableDeferred<String>()
        vm.onImportFullConfig(realityLink, { added.complete("added") }, { added.complete(it) })
        assertEquals("added", awaitForReal(added))
        assertEquals(true, vm.onboardingSeen.value)
        withContext(Dispatchers.Default) { withTimeout(10_000) { while (!repository.isOnboardingSeen()) kotlinx.coroutines.delay(20) } }
    }

    @Test fun migrationKeepsStartupMeasurementAndMarksItsLateAnswerHistorical() = runTest {
        repository.importText(realityLink)
        val client = io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine {
            error("Address measurements must not query room occupancy")
        })
        val vm = org.olcbox.app.ui.features.locations.LocationViewModel(
            repository, org.olcbox.app.net.OlcrtcStatusClient(client)
        )
        try {
            val answer = CompletableDeferred<Long>()
            val finished = CompletableDeferred<Unit>()
            vm.refreshPings(performPing = { answer.await() }, canPing = { true },
                onComplete = { _, _ -> finished.complete(Unit) })
            vm.markPingsStale()
            answer.complete(42)
            finished.await()
            val id = vm.locations.single().storageId
            assertEquals(42, (vm.pingsState as org.olcbox.app.ui.features.locations.PingsState.Success).pings[id])
            assertTrue(id in vm.stalePingIds)
            val refreshed = CompletableDeferred<Unit>()
            vm.refreshPings(performPing = { 17 }, canPing = { true },
                onComplete = { _, _ -> refreshed.complete(Unit) })
            refreshed.await()
            assertTrue(vm.stalePingIds.isEmpty())
            assertEquals(17, (vm.pingsState as org.olcbox.app.ui.features.locations.PingsState.Success).pings[id])
        } finally {
            vm.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            client.close()
        }
    }

    @Test fun cancellingAListMeasurementStillCompletesItsRequest() = runTest {
        repository.importText(realityLink)
        val client = io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine {
            error("Address measurements must not query room occupancy")
        })
        val vm = org.olcbox.app.ui.features.locations.LocationViewModel(
            repository, org.olcbox.app.net.OlcrtcStatusClient(client)
        )
        try {
            val entered = CompletableDeferred<Unit>()
            val finished = CompletableDeferred<Pair<Int, Int>>()
            vm.refreshPings(
                performPing = { entered.complete(Unit); awaitCancellation() },
                canPing = { true },
                onComplete = { online, total -> finished.complete(online to total) }
            )
            entered.await()
            vm.cancelPings()
            assertEquals(0 to 1, withTimeout(5_000) { finished.await() })
        } finally {
            vm.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            client.close()
        }
    }

    @Test fun preconnectMeasurementCompletesAtItsCallerBudget() = runTest {
        repository.importText(realityLink)
        val client = io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine {
            error("Address measurements must not query room occupancy")
        })
        val vm = org.olcbox.app.ui.features.locations.LocationViewModel(
            repository, org.olcbox.app.net.OlcrtcStatusClient(client)
        )
        try {
            val finished = CompletableDeferred<Pair<Int, Int>>()
            vm.refreshPings(
                performPing = { awaitCancellation() },
                canPing = { true },
                overallDeadlineMs = 50,
                onComplete = { online, total -> finished.complete(online to total) }
            )
            assertEquals(0 to 1, withTimeout(5_000) { finished.await() })
        } finally {
            vm.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            client.close()
        }
    }

    @Test fun migrationDiscardsAnInflightSampleEvenWhenTheConnectionClockIsUnchanged() = runTest {
        val vpn = IdleVpnManager()
        val vm = viewModel(vpn)
        try {
            withContext(Dispatchers.Default) { withTimeout(10_000) { vm.subscriptionSettingsLoaded.first { it } } }
            vpn.connectedSince.value = 123L
            vpn.status.value = VpnStatus.Connected
            val entered = CompletableDeferred<Unit>()
            val answer = CompletableDeferred<Long?>()
            vpn.measure = { entered.complete(Unit); answer.await() }
            val request = async { vm.measureActiveChannel() }
            entered.await()
            assertNull(vm.channelLatency.value)
            vpn.status.value = VpnStatus.Reconnecting
            vpn.status.value = VpnStatus.Connected
            answer.complete(42L)
            request.await()
            assertNull(vm.channelLatency.value)
            vpn.measure = { 17L }
            vm.measureActiveChannel()
            assertEquals(17L, vm.channelLatency.value?.millis)
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun failureOnlyAppearsAfterTheFirstCompletedSample() = runTest {
        val vpn = IdleVpnManager()
        val vm = viewModel(vpn)
        try {
            vpn.status.value = VpnStatus.Connected
            assertNull(vm.channelLatency.value)
            vm.measureActiveChannel()
            assertEquals(ChannelMeasurement(null), vm.channelLatency.value)
            vpn.status.value = VpnStatus.Disconnected
            assertNull(vm.channelLatency.value)
        } finally { vm.viewModelScope.cancel() }
    }

    @Test fun anImportLinkGoesThroughTheSameImportAsAPaste() = runTest {
        val outcome = CompletableDeferred<String>()
        val vm = viewModel()
        vm.onImportLink(
            uri = ImportLink.schemeLink(realityLink),
            onComplete = { outcome.complete("ok") },
            onError = { outcome.complete("error: $it") }
        )
        // A link from outside asks first; the yes is what imports.
        assertTrue(repository.getAllLocations().isEmpty())
        vm.confirmPendingImport()
        assertEquals("ok", awaitForReal(outcome))
        val names = repository.getAllLocations().map { it.name }
        assertEquals(listOf("DE"), names)
    }

    private fun listRequestCounter(count: IntArray) = LocationsRepositoryImpl(
        source,
        HttpClient(MockEngine { count[0]++; respond(realityLink) })
    )

    private fun viewModelOver(repo: LocationsRepositoryImpl) = HomeScreenViewModel(
        vpnManager = IdleVpnManager(),
        locationsRepository = repo,
        configImporter = NoConfigImporter,
        logExporter = NoLogExporter
    ).also { models += it }

    @Test fun anOutsideLinkFetchesAndStoresNothingUntilConfirmed() = runTest {
        val requests = intArrayOf(0)
        val vm = viewModelOver(listRequestCounter(requests))
        vm.onImportLink(uri = ImportLink.schemeLink("https://lists.example.test/sub"), onComplete = {}, onError = {})
        val pending = vm.pendingImport.value
        assertEquals("https://lists.example.test/sub", pending?.text)
        assertEquals("lists.example.test", pending?.preview?.host)
        assertEquals(org.olcbox.app.net.ImportPreview.Kind.List, pending?.preview?.kind)
        assertEquals(0, requests[0])
        assertNull(source.stored)
    }

    @Test fun cancellingAnOutsideLinkLeavesNoTraceAndMakesNoRequest() = runTest {
        val requests = intArrayOf(0)
        val vm = viewModelOver(listRequestCounter(requests))
        vm.onImportLink(uri = ImportLink.schemeLink("https://lists.example.test/sub"), onComplete = {}, onError = {})
        vm.cancelPendingImport()
        assertNull(vm.pendingImport.value)
        // A yes pressed after the No finds nothing to add.
        vm.confirmPendingImport()
        assertEquals(0, requests[0])
        assertNull(source.stored)
        assertTrue(repository.getAllLocations().isEmpty())
    }

    @Test fun aScannedCodeAsksBeforeItImports() = runTest {
        val requests = intArrayOf(0)
        val vm = viewModelOver(listRequestCounter(requests))
        vm.askBeforeImport("https://lists.example.test/sub", {}, {})
        assertEquals(0, requests[0])
        assertNull(source.stored)
        assertEquals("lists.example.test", vm.pendingImport.value?.preview?.host)
    }

    @Test fun aSecondLinkWhileOneIsOpenDoesNotChangeWhatTheOpenOneAdds() = runTest {
        val requests = intArrayOf(0)
        val vm = viewModelOver(listRequestCounter(requests))
        val second = CompletableDeferred<String>()
        vm.askBeforeImport("https://lists.example.test/sub", {}, {})
        vm.askBeforeImport(
            "https://other.example.test/sub",
            onComplete = { second.complete("added") },
            onError = { second.complete("refused") }
        )
        assertEquals("refused", awaitForReal(second), "the later link is told, not queued behind the question")
        val pending = vm.pendingImport.value
        assertEquals("https://lists.example.test/sub", pending?.text)
        assertEquals("lists.example.test", pending?.preview?.host)
        assertEquals(0, requests[0])
        // Once the first is answered, a new link is asked about as usual.
        vm.cancelPendingImport()
        vm.askBeforeImport("https://other.example.test/sub", {}, {})
        assertEquals("other.example.test", vm.pendingImport.value?.preview?.host)
    }

    @Test fun aPastedLinkIsNotAskedAbout() = runTest {
        val outcome = CompletableDeferred<String>()
        val vm = viewModel()
        vm.onImportFullConfig(
            rawText = realityLink,
            onComplete = { outcome.complete("ok") },
            onError = { outcome.complete("error: $it") }
        )
        assertEquals("ok", awaitForReal(outcome))
        assertNull(vm.pendingImport.value)
    }

    @Test fun somethingThatIsNotAnImportLinkIsRefusedBeforeAnyImport() = runTest {
        val outcome = CompletableDeferred<String>()
        viewModel().onImportLink(
            uri = "https://example.org/add#$realityLink",
            onComplete = { outcome.complete("ok") },
            onError = { outcome.complete("error: $it") }
        )
        assertEquals("error: Not a Ghostlane import link", awaitForReal(outcome))
        assertTrue(repository.getAllLocations().isEmpty())
    }

    /**
     * On Android a press on a panel's "add to another app" button can open
     * Ghostlane. It is asked about like a link of ours, also when the press is
     * what started the app: nothing is asked of the model before the link.
     */
    @Test fun aButtonMadeForAnotherAppAsksBeforeItImports() = runTest {
        val requests = intArrayOf(0)
        val vm = viewModelOver(listRequestCounter(requests))
        val address = "https://lists.example.test/sub"
        val encoded = "https%3A%2F%2Flists.example.test%2Fsub"
        val buttons = listOf(
            "v2rayng://install-config?url=$encoded",
            "v2rayng://install-sub?url=$encoded&name=Example",
            "hiddify://import/$address#Example",
            "clash://install-config?url=$encoded",
            "clashmeta://install-config?url=$encoded",
            "flclashx://install-config?url=$encoded",
            "sing-box://import-remote-profile?url=$encoded#Example",
            "happ://add/$address",
            "v2raytun://import/$address",
        )
        for (button in buttons) {
            vm.onImportLink(uri = button, onComplete = {}, onError = {})
            val pending = vm.pendingImport.value
            assertEquals(address, pending?.text, button)
            assertEquals("lists.example.test", pending?.preview?.host, button)
            assertEquals(org.olcbox.app.net.ImportPreview.Kind.List, pending?.preview?.kind, button)
            vm.cancelPendingImport()
        }
        assertEquals(0, requests[0])
        assertNull(source.stored)
    }

    @Test fun theYesToAnotherAppsButtonFetchesTheListItNames() = runTest {
        val asked = mutableListOf<String>()
        val vm = viewModelOver(
            LocationsRepositoryImpl(source, HttpClient(MockEngine { asked += it.url.toString(); respond(realityLink) }))
        )
        val outcome = CompletableDeferred<String>()
        vm.onImportLink(
            uri = "clash://install-config?url=https%3A%2F%2Flists.example.test%2Fsub",
            onComplete = { outcome.complete("ok") },
            onError = { outcome.complete("error: $it") }
        )
        assertEquals(emptyList(), asked)
        vm.confirmPendingImport()
        assertEquals("ok", awaitForReal(outcome))
        assertEquals("https://lists.example.test/sub", asked.first())
        assertEquals(listOf("DE"), repository.getAllLocations().map { it.name })
    }

    /** Another app's hidden link or routing profile holds no address to ask about. */
    @Test fun whatCannotBeReadOfAnotherAppsLinkIsStillRefused() = runTest {
        val requests = intArrayOf(0)
        val vm = viewModelOver(listRequestCounter(requests))
        for (link in listOf("happ://crypt5/AbCd", "happ://routing/onadd/eyJ9", "v2rayng://routing/add", "clash://quit")) {
            val outcome = CompletableDeferred<String>()
            vm.onImportLink(uri = link, onComplete = { outcome.complete("ok") }, onError = { outcome.complete("error: $it") })
            assertEquals("error: Not a Ghostlane import link", awaitForReal(outcome), link)
            assertNull(vm.pendingImport.value, link)
        }
        assertEquals(0, requests[0])
        assertNull(source.stored)
    }

    // ── a list's host refusing this device ────────────────────────────────

    private val ours = "https://example.com/ours"
    private val theirs = "https://partner.example.com/sub"
    private val roomKey = "c".repeat(64)

    /** A room of [list], refreshed a moment ago: the due pass the model runs at its start leaves it be. */
    private fun room(id: String, list: String) = LocationEntry.from(
        storageId = id,
        location = LocationConfig(
            name = id,
            id = "room-$id",
            key = roomKey,
            bypassProvider = LocationConfig.PROVIDER_TELEMOST,
            transport = LocationConfig.TRANSPORT_VP8CHANNEL
        ),
        subscriptionUrl = list,
        metadata = LocationMetadata(subscription = SubscriptionMetadata(lastRefreshAtEpochMs = nowMillis()))
    )

    /** Our list serves its room; the partner's host refuses this device, as the server words it. */
    private fun answering(store: LocationsDataSource) = LocationsRepositoryImpl(
        dataSource = store,
        httpClient = HttpClient(MockEngine { request ->
            if (request.url.host == "partner.example.com") {
                respond(
                    content = "vless://00000000-0000-0000-0000-000000000000@198.51.100.7:1?type=tcp&security=none#No%20room",
                    headers = headersOf(
                        "x-hwid-max-devices-reached" to listOf("true"),
                        "announce" to listOf("No room for this device")
                    )
                )
            } else {
                respond("olcrtc://telemost?vp8channel@room-ours#$roomKey${'$'}ours")
            }
        })
    )

    /** The tunnel comes up, the model asks for every list through it, and the one write that makes is waited for. */
    private suspend fun connectAndAwaitTheRefresh(vm: HomeScreenViewModel, vpn: IdleVpnManager, repo: LocationsRepositoryImpl) {
        withContext(Dispatchers.Default) { withTimeout(10_000) { vm.subscriptionSettingsLoaded.first { it } } }
        val before = repo.changes.value
        vpn.status.value = VpnStatus.Connected
        // The pass runs on a real thread, so its write is waited for in real time.
        withContext(Dispatchers.Default) { withTimeout(10_000) { repo.changes.first { it > before } } }
    }

    // A list refused while the tunnel is up, asked through it as the session
    // begins, loses its servers there and then, and nothing else moves: the
    // session runs on, on the server chosen in another list, which stays chosen,
    // and nothing is started or stopped for it.
    @Test fun aRefusalKeepsTheRunningTunnel() = runTest {
        val store = MemoryLocationsDataSource(
            LocationBundleV4(activeLocationId = "ours", locations = listOf(room("ours", ours), room("theirs", theirs)))
        )
        val repo = answering(store)
        val vpn = IdleVpnManager()
        val vm = HomeScreenViewModel(
            vpnManager = vpn,
            locationsRepository = repo,
            configImporter = NoConfigImporter,
            logExporter = NoLogExporter
        ).also { models += it }
        try {
            connectAndAwaitTheRefresh(vm, vpn, repo)

            assertEquals(listOf(theirs), store.stored!!.refusedLists.map { it.subscriptionUrl })
            assertEquals(listOf("ours"), store.stored!!.locations.map { it.storageId })
            assertEquals("ours", repo.getActiveLocationId())
            assertEquals(0, vpn.starts)
            assertEquals(0, vpn.stops)
        } finally { vm.viewModelScope.cancel() }
    }

    // The list refused is the one the session runs on, beside another. Its
    // servers go, that one among them, and nothing is selected in its place:
    // the other list's server, which the store would otherwise have chosen,
    // is one the person never chose, and the platform's next start of the
    // tunnel would have carried the session onto it. Nothing is started or
    // stopped now, and the screen names no server as the one in use.
    @Test fun aRefusalOfTheListInUseCutsNothingAndChoosesNothing() = runTest {
        val store = MemoryLocationsDataSource(
            LocationBundleV4(activeLocationId = "theirs", locations = listOf(room("ours", ours), room("theirs", theirs)))
        )
        val repo = answering(store)
        val vpn = IdleVpnManager()
        val vm = HomeScreenViewModel(
            vpnManager = vpn,
            locationsRepository = repo,
            configImporter = NoConfigImporter,
            logExporter = NoLogExporter
        ).also { models += it }
        try {
            withContext(Dispatchers.Default) {
                withTimeout(10_000) { vm.state.first { it.selectedLocation?.storageId == "theirs" } }
            }
            connectAndAwaitTheRefresh(vm, vpn, repo)

            assertNull(repo.getActiveLocationId())
            assertEquals(listOf("ours"), store.stored!!.locations.map { it.storageId })
            assertEquals("room-ours", store.stored!!.locations.single().location.id)
            assertEquals(listOf(theirs), store.stored!!.refusedLists.map { it.subscriptionUrl })
            assertEquals(0, vpn.starts)
            assertEquals(0, vpn.stops)
            withContext(Dispatchers.Default) {
                withTimeout(10_000) { vm.state.first { it.selectedLocation == null } }
            }
        } finally { vm.viewModelScope.cancel() }
    }

    /** A refresh of one list, as a settings screen makes it: the report, then the one rule for a restart. */
    private suspend fun refreshAsTheSettingsScreensDo(vm: HomeScreenViewModel, url: String): org.olcbox.app.data.repository.SubscriptionRefreshReport {
        val done = CompletableDeferred<org.olcbox.app.data.repository.SubscriptionRefreshReport>()
        vm.refreshSubscription(url) { report ->
            vm.restartVpnAfterRefresh(report)
            done.complete(report)
        }
        return withContext(Dispatchers.Default) { withTimeout(10_000) { done.await() } }
    }

    // The selection a refusal withdrew stays withdrawn through later refreshes,
    // and a settings screen restarts the tunnel after every refresh: with
    // nothing selected that start would end the session the host still
    // carries, at the first refresh of any list after the refusal.
    @Test fun aRefreshWhileNothingIsSelectedStartsNothing() = runTest {
        val store = MemoryLocationsDataSource(
            LocationBundleV4(activeLocationId = "theirs", locations = listOf(room("ours", ours), room("theirs", theirs)))
        )
        val repo = answering(store)
        val vpn = IdleVpnManager()
        val vm = HomeScreenViewModel(
            vpnManager = vpn,
            locationsRepository = repo,
            configImporter = NoConfigImporter,
            logExporter = NoLogExporter
        ).also { models += it }
        try {
            connectAndAwaitTheRefresh(vm, vpn, repo)
            withContext(Dispatchers.Default) {
                withTimeout(10_000) { vm.state.first { it.selectedLocation == null } }
            }

            val report = refreshAsTheSettingsScreensDo(vm, ours)

            assertEquals(1, report.updatedCount)
            assertNull(repo.getActiveLocationId())
            assertEquals(0, vpn.starts, "a refresh started a tunnel with nothing selected")
            assertEquals(0, vpn.stops)
        } finally { vm.viewModelScope.cancel() }
    }

    // A refresh of the list the selected server is in starts the tunnel again,
    // as a settings screen always has.
    @Test fun aRefreshOfTheSelectedListStartsTheTunnelAgainAsBefore() = runTest {
        val store = MemoryLocationsDataSource(
            LocationBundleV4(activeLocationId = "ours", locations = listOf(room("ours", ours), room("theirs", theirs)))
        )
        val repo = answering(store)
        val vpn = IdleVpnManager()
        val vm = HomeScreenViewModel(
            vpnManager = vpn,
            locationsRepository = repo,
            configImporter = NoConfigImporter,
            logExporter = NoLogExporter
        ).also { models += it }
        try {
            connectAndAwaitTheRefresh(vm, vpn, repo)

            val report = refreshAsTheSettingsScreensDo(vm, ours)

            assertEquals(1, report.updatedCount)
            assertEquals("ours", repo.getActiveLocationId())
            // The start comes right after the refresh hands its report on, not
            // inside that call: it is waited for.
            withContext(Dispatchers.Default) { withTimeout(10_000) { while (vpn.starts == 0) delay(10) } }
            assertEquals(1, vpn.starts)
        } finally { vm.viewModelScope.cancel() }
    }

    // A setting the tunnel is built from (here the routing) starts a running
    // tunnel again on the selected server. With nothing selected, as a refusal
    // of the selected server's list leaves it, there is nothing to start it
    // again on: a start with no server would end the session on iOS and the
    // desktop for a setting the person changed. Nothing is started, nothing is
    // stopped.
    @Test fun aSettingChangedWhileNothingIsSelectedStartsNothing() = runTest {
        val store = MemoryLocationsDataSource(
            LocationBundleV4(activeLocationId = "theirs", locations = listOf(room("ours", ours), room("theirs", theirs)))
        )
        val repo = answering(store)
        val vpn = IdleVpnManager()
        val vm = HomeScreenViewModel(
            vpnManager = vpn,
            locationsRepository = repo,
            configImporter = NoConfigImporter,
            logExporter = NoLogExporter
        ).also { models += it }
        try {
            connectAndAwaitTheRefresh(vm, vpn, repo)
            assertNull(repo.getActiveLocationId())

            vm.updateRoutingSettings(RoutingSettings(killSwitch = true))
            withContext(Dispatchers.Default) {
                withTimeout(10_000) { repo.changes.first { store.stored?.routing?.killSwitch == true } }
            }

            assertEquals(0, vpn.starts, "a setting changed with nothing selected started a tunnel")
            assertEquals(0, vpn.stops)
            assertNull(repo.getActiveLocationId())
        } finally { vm.viewModelScope.cancel() }
    }

    // The same change with a server selected starts the tunnel again on it, as
    // it always has.
    @Test fun aSettingChangedWithAServerSelectedStartsTheTunnelAgain() = runTest {
        val store = MemoryLocationsDataSource(
            LocationBundleV4(activeLocationId = "ours", locations = listOf(room("ours", ours), room("theirs", theirs)))
        )
        val repo = answering(store)
        val vpn = IdleVpnManager()
        val vm = HomeScreenViewModel(
            vpnManager = vpn,
            locationsRepository = repo,
            configImporter = NoConfigImporter,
            logExporter = NoLogExporter
        ).also { models += it }
        try {
            connectAndAwaitTheRefresh(vm, vpn, repo)
            assertEquals("ours", repo.getActiveLocationId())

            vm.updateRoutingSettings(RoutingSettings(killSwitch = true))
            withContext(Dispatchers.Default) { withTimeout(10_000) { while (vpn.starts == 0) delay(10) } }

            assertEquals(1, vpn.starts)
            assertEquals(0, vpn.stops)
        } finally { vm.viewModelScope.cancel() }
    }

    // The store's only list refused while its server was selected: no server
    // is left, so none is selected. Served again, its first line is selected,
    // as for a list added to an empty store, and a running tunnel is started
    // again on it. The selection before the refresh (none) differs from the
    // one after it, which is the one the rule reads.
    @Test fun aListServedAgainAfterItsRefusalStartsTheTunnelOnItsFirstLine() = runTest {
        var refusing = true
        val store = MemoryLocationsDataSource(
            LocationBundleV4(activeLocationId = "theirs", locations = listOf(room("theirs", theirs)))
        )
        val repo = LocationsRepositoryImpl(
            dataSource = store,
            httpClient = HttpClient(MockEngine {
                if (refusing) {
                    respond(
                        content = "vless://00000000-0000-0000-0000-000000000000@198.51.100.7:1?type=tcp&security=none#No%20room",
                        headers = headersOf(
                            "x-hwid-max-devices-reached" to listOf("true"),
                            "announce" to listOf("No room for this device")
                        )
                    )
                } else {
                    respond("olcrtc://telemost?vp8channel@room-back#$roomKey${'$'}back")
                }
            })
        )
        val vpn = IdleVpnManager()
        val vm = HomeScreenViewModel(
            vpnManager = vpn,
            locationsRepository = repo,
            configImporter = NoConfigImporter,
            logExporter = NoLogExporter
        ).also { models += it }
        try {
            connectAndAwaitTheRefresh(vm, vpn, repo)
            withContext(Dispatchers.Default) {
                withTimeout(10_000) { vm.state.first { it.selectedLocation == null } }
            }
            assertTrue(store.stored!!.locations.isEmpty())
            assertEquals(0, vpn.starts)

            refusing = false
            refreshAsTheSettingsScreensDo(vm, theirs)

            assertEquals("room-back", repo.getActiveLocation()?.location?.id)
            withContext(Dispatchers.Default) { withTimeout(10_000) { while (vpn.starts == 0) delay(10) } }
            assertEquals(1, vpn.starts, "the tunnel was not started again on the line the refresh selected")
            assertEquals(0, vpn.stops)
        } finally { vm.viewModelScope.cancel() }
    }

    /** A server of no list, which no refresh asks for. */
    private fun mine() = LocationEntry.from(
        storageId = "mine",
        location = LocationConfig(name = "DE", kind = org.olcbox.app.net.LocationKind.Vless, rawLink = realityLink)
    )

    // A restart reads the selection, which can take a moment (the disk). A
    // Disconnect pressed meanwhile stands: the start that was on its way is
    // not made, on a tunnel the person has just ended.
    @Test fun aDisconnectWhileARestartReadsTheSelectionStands() = runTest {
        val store = GatedLocationsDataSource(LocationBundleV4(activeLocationId = "mine", locations = listOf(mine())))
        val vpn = IdleVpnManager()
        val vm = HomeScreenViewModel(
            vpnManager = vpn,
            locationsRepository = LocationsRepositoryImpl(store),
            configImporter = NoConfigImporter,
            logExporter = NoLogExporter
        ).also { models += it }
        try {
            withContext(Dispatchers.Default) { withTimeout(10_000) { vm.subscriptionSettingsLoaded.first { it } } }
            vpn.status.value = VpnStatus.Connecting

            val slowRead = CompletableDeferred<Unit>()
            store.gate = slowRead
            vm.restartVpnIfRunning()
            vpn.status.value = VpnStatus.Disconnected
            store.gate = null
            slowRead.complete(Unit)
            // Whatever the read was going to do, it has done by now.
            withContext(Dispatchers.Default) { delay(200) }

            assertEquals(0, vpn.starts, "a start undid the Disconnect pressed while the selection was read")

            // The same read with nothing pressed meanwhile starts the tunnel again.
            vpn.status.value = VpnStatus.Connecting
            val again = CompletableDeferred<Unit>()
            store.gate = again
            vm.restartVpnIfRunning()
            store.gate = null
            again.complete(Unit)
            withContext(Dispatchers.Default) { withTimeout(10_000) { while (vpn.starts == 0) delay(10) } }
            assertEquals(1, vpn.starts)
        } finally { vm.viewModelScope.cancel() }
    }

    // A restart reads the selection past the store's lock and starts at once,
    // not when a refresh's download ends. The refresh held that lock while it
    // downloaded when this was written; it does not now, and the restart still
    // waits for nothing.
    @Test fun aRestartWaitsForNoRefreshDownload() = runTest {
        val downloading = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        val store = MemoryLocationsDataSource(LocationBundleV4(activeLocationId = "ours", locations = listOf(room("ours", ours))))
        val repo = LocationsRepositoryImpl(
            dataSource = store,
            httpClient = HttpClient(MockEngine {
                downloading.complete(Unit)
                answer.await()
                respond("olcrtc://telemost?vp8channel@room-ours#$roomKey${'$'}ours")
            })
        )
        val vpn = IdleVpnManager()
        val vm = HomeScreenViewModel(
            vpnManager = vpn,
            locationsRepository = repo,
            configImporter = NoConfigImporter,
            logExporter = NoLogExporter
        ).also { models += it }
        try {
            withContext(Dispatchers.Default) { withTimeout(10_000) { vm.subscriptionSettingsLoaded.first { it } } }
            // The tunnel comes up: the model asks for every list through it,
            // and that download hangs.
            vpn.status.value = VpnStatus.Connected
            withContext(Dispatchers.Default) { withTimeout(10_000) { downloading.await() } }

            vm.restartVpnIfRunning()
            withContext(Dispatchers.Default) { withTimeout(10_000) { while (vpn.starts == 0) delay(10) } }

            assertEquals(1, vpn.starts)
            assertFalse(answer.isCompleted, "the download had ended")
        } finally {
            answer.complete(Unit)
            vm.viewModelScope.cancel()
        }
    }

    // The board reads the store's selection and, finding none, used to choose
    // the first location and write it back: a withdrawn selection stays so.
    @Test fun theBoardLeavesAWithdrawnSelectionWithdrawn() = runTest {
        val store = MemoryLocationsDataSource(
            LocationBundleV4(
                locations = listOf(
                    LocationEntry.from(
                        storageId = "ours",
                        location = LocationConfig(name = "DE", kind = org.olcbox.app.net.LocationKind.Vless, rawLink = realityLink),
                        subscriptionUrl = ours
                    )
                ),
                selectionWithdrawn = true
            )
        )
        val repo = LocationsRepositoryImpl(store)
        val client = HttpClient(MockEngine { error("Address locations must not query room occupancy") })
        val vm = org.olcbox.app.ui.features.locations.LocationViewModel(repo, org.olcbox.app.net.OlcrtcStatusClient(client))
        try {
            val loaded = CompletableDeferred<Unit>()
            vm.loadLocations { loaded.complete(Unit) }
            withContext(Dispatchers.Default) { withTimeout(10_000) { loaded.await() } }

            assertEquals(listOf("ours"), vm.locations.map { it.storageId })
            assertNull(vm.selectedLocationId)
            assertNull(repo.getActiveLocationId())
        } finally {
            vm.viewModelScope.coroutineContext[Job]?.cancelAndJoin()
            client.close()
        }
    }

    // The person who pasted the link hears why there is nothing to connect to,
    // in the provider's words, and the list stands on the board with its reason.
    @Test fun anImportItsHostRefusesSaysWhyAndKeepsTheList() = runTest {
        val store = MemoryLocationsDataSource()
        val repo = answering(store)
        val outcome = CompletableDeferred<String>()
        HomeScreenViewModel(
            vpnManager = IdleVpnManager(),
            locationsRepository = repo,
            configImporter = NoConfigImporter,
            logExporter = NoLogExporter
        ).also { models += it }.onImportFullConfig(
            rawText = theirs,
            onComplete = { outcome.complete("ok") },
            onError = { outcome.complete("error: $it") }
        )
        assertEquals("error: No room for this device", awaitForReal(outcome))
        assertTrue(repo.getAllLocations().isEmpty())
        assertEquals(listOf(theirs), store.stored!!.refusedLists.map { it.subscriptionUrl })
    }

    private suspend fun whatIsSaidOf(text: String, engine: MockEngine): String {
        val outcome = CompletableDeferred<String>()
        viewModelOver(LocationsRepositoryImpl(MemoryLocationsDataSource(), HttpClient(engine))).onImportFullConfig(
            rawText = text,
            onComplete = { outcome.complete("added") },
            onError = { outcome.complete(it) }
        )
        return awaitForReal(outcome)
    }

    /** A link that could not be fetched is not a bad link: each reason has the sentence a refresh says. */
    @Test fun aLinkThatCouldNotBeFetchedSaysWhy() = runTest {
        val url = "https://lists.example.test/sub"
        suspend fun sentence(error: SubscriptionRefreshError, status: Int? = null) =
            SubscriptionRefreshFailure(url, error, status).localizedMessage()

        assertEquals(
            sentence(SubscriptionRefreshError.Rejected, 404),
            whatIsSaidOf(url, MockEngine { respond("", HttpStatusCode.NotFound) })
        )
        assertEquals(
            sentence(SubscriptionRefreshError.ServerError, 500),
            whatIsSaidOf(url, MockEngine { respond("", HttpStatusCode.InternalServerError) })
        )
        assertEquals(
            sentence(SubscriptionRefreshError.Unreachable),
            whatIsSaidOf(url, MockEngine { throw kotlinx.io.IOException("no network") })
        )
        assertEquals(
            sentence(SubscriptionRefreshError.Empty),
            whatIsSaidOf(url, MockEngine { respond("<html>a page, and no server in it</html>") })
        )
    }

    /** Only a text that holds nothing to ask for is told that it holds no link. */
    @Test fun aTextWithNoLinkIsToldSo() = runTest {
        assertEquals(
            getString(Res.string.import_nothing_valid),
            whatIsSaidOf("neither a link nor a list", MockEngine { error("nothing to ask") })
        )
    }

    /** A pasted config has no address, and the lists inside it are asked for only with one that has. */
    @Test fun aConfigWhoseServersAreInOtherListsSaysWhatToDo() = runTest {
        val config = "proxy-providers:\n  home: {type: http, url: \"https://one.example.test/sub\"}\n" +
            "proxy-groups:\n  - {name: Main, type: select, use: [home]}\nrules:\n  - MATCH,Main"
        assertEquals(getString(Res.string.import_nested_only), whatIsSaidOf(config, MockEngine { error("nothing to ask") }))
    }

    @Test fun aListThatTakesLongerThanABlinkIsSaidToBeLoading() = runTest {
        val gate = CompletableDeferred<Unit>()
        val vm = viewModelOver(
            LocationsRepositoryImpl(
                MemoryLocationsDataSource(),
                HttpClient(MockEngine { gate.await(); respond(realityLink) })
            )
        )
        val outcome = CompletableDeferred<String>()
        vm.onImportFullConfig("https://lists.example.test/sub", { outcome.complete("added") }, { outcome.complete(it) })
        assertFalse(vm.state.value.importing, "a quick answer shows nothing")
        testScheduler.advanceTimeBy(IMPORT_NOTICE_AFTER_MILLIS + 1)
        assertTrue(vm.state.value.importing)
        gate.complete(Unit)
        assertEquals("added", awaitForReal(outcome))
        withContext(Dispatchers.Default) { withTimeout(10_000) { vm.state.first { !it.importing } } }
    }

    @Test fun aFileThatCannotBeReadIsSaid() = runTest {
        val outcome = CompletableDeferred<String>()
        viewModel().onFileSelected("a file", { outcome.complete("added") }, { outcome.complete(it) })
        assertEquals(getString(Res.string.import_read_failed), awaitForReal(outcome))
    }
}

/** A store kept in memory whose reads wait for [gate] while it is set: a disk that takes its time. */
private class GatedLocationsDataSource(var stored: LocationBundleV4? = null) : LocationsDataSource {
    var gate: CompletableDeferred<Unit>? = null
    override suspend fun loadLocationBundle(): LocationBundleV4? {
        gate?.await()
        return stored
    }
    override suspend fun saveLocationBundle(bundle: LocationBundleV4) { stored = bundle }
    override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
    override suspend fun loadLegacyActiveLocationId(): String? = null
}

private class MemoryLocationsDataSource(var stored: LocationBundleV4? = null) : LocationsDataSource {
    override suspend fun loadLocationBundle(): LocationBundleV4? = stored
    override suspend fun saveLocationBundle(bundle: LocationBundleV4) { stored = bundle }
    override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
    override suspend fun loadLegacyActiveLocationId(): String? = null
}

private class IdleVpnManager : VpnManager {
    override val logs: StateFlow<List<String>> = MutableStateFlow(emptyList())
    override val status = MutableStateFlow<VpnStatus>(VpnStatus.Disconnected)
    override val isConnected: StateFlow<Boolean> = MutableStateFlow(false)
    override val connectedSince = MutableStateFlow<Long?>(null)
    var measure: suspend () -> Long? = { null }
    var probe: suspend () -> Long? = { null }
    var starts = 0
    var stops = 0
    override suspend fun measureCurrentChannel(): Long? = measure()
    override fun needsPermission(): Boolean = false
    override fun startVpn() { starts++ }
    override fun stopVpn() { stops++ }
    override fun canPing(locationConfig: LocationConfig) = true
    override suspend fun ping(locationConfig: LocationConfig): Long? = probe()
    override suspend fun checkConnection(locationConfig: LocationConfig): Long? = null
}

private object NoConfigImporter : ConfigImporter {
    override fun getFromClipboard(): String? = null
    override fun copyToClipboard(text: String) {}
    override suspend fun readTextFromSource(source: Any): String? = null
}

private object NoLogExporter : LogExporter {
    override suspend fun writeLogs(target: Any, content: String): Result<String> = Result.success("")
}
