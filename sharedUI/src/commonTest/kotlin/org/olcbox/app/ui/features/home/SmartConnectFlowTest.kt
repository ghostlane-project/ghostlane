package org.olcbox.app.ui.features.home

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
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
import org.olcbox.app.data.datasource.ListGroupsKeepingTest
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.data.sets.ListGroupsKeeper
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.SmartConnect
import org.olcbox.app.vpn.VpnManager
import org.olcbox.app.vpn.VpnStatus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Smart connect as the home screen runs it: which transport ends up active, what
 * it remembers, what it says, and that it connects the user's choice when nothing
 * got through.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SmartConnectFlowTest {
    private val sub = "https://proofkit.org/sub/aaa"
    private val models = mutableListOf<HomeScreenViewModel>()

    @BeforeTest fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun restore() {
        runBlocking { models.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    private fun core(id: String, name: String, kind: LocationKind, link: String) = LocationEntry.from(
        storageId = id,
        location = LocationConfig(name = name, id = "x", kind = kind, rawLink = link),
        subscriptionUrl = sub
    )

    private val reality = core(
        "us-reality", "US via RU | 0.1320TON/GB", LocationKind.Vless,
        "vless://d67b1637-4fee-4e0d-bc96-000000000000@1.2.3.4:443?type=tcp&security=reality&sni=www.zoom.us" +
            "&fp=chrome&pbk=abc&sid=14090023&flow=xtls-rprx-vision#US"
    )
    private val hy2 = core(
        "us-hy2", "US via RU | 0.1320TON/GB · Hysteria2", LocationKind.Hysteria2,
        "hysteria2://pass@1.2.3.4:30023?sni=www.zoom.us&obfs=salamander&obfs-password=secret&insecure=0#US"
    )
    private val room = LocationEntry.from(
        storageId = "us-room",
        location = LocationConfig(name = "US · olcRTC", id = "room-us", key = "k".repeat(64)),
        subscriptionUrl = sub
    )

    private fun repository(vararg entries: LocationEntry, smartConnect: Boolean = true) = LocationsRepositoryImpl(
        MemorySource(
            LocationBundleV4(
                activeLocationId = entries.first().storageId,
                locations = entries.toList(),
                settings = SubscriptionSettings(autoUpdate = false, smartConnect = smartConnect)
            )
        )
    )

    // A list that says its countries with flags, each line on a server of its own.
    private val de = "\uD83C\uDDE9\uD83C\uDDEA"
    private val nl = "\uD83C\uDDF3\uD83C\uDDF1"

    private fun line(name: String, host: String) = core(
        name, name, LocationKind.Vless,
        "vless://d67b1637-4fee-4e0d-bc96-000000000000@$host:443?type=tcp&security=reality&sni=www.zoom.us" +
            "&fp=chrome&pbk=abc&sid=14090023&flow=xtls-rprx-vision#line"
    )

    private val dead = line("$de Frankfurt", "10.0.0.1")
    private val next = line("$de Berlin", "10.0.0.2")
    private val abroad = line("$nl Amsterdam", "10.0.0.3")
    private val nlRoom = LocationEntry.from(
        storageId = "nl-room",
        location = LocationConfig(name = "$nl Room", id = "room-nl", key = "k".repeat(64)),
        subscriptionUrl = sub
    )

    /** A press runs on the model's own scope, partly off the test's clock: waited for in real time. */
    private suspend fun until(condition: suspend () -> Boolean) = withContext(Dispatchers.Default) {
        withTimeout(10_000) { while (!condition()) delay(10) }
    }

    /**
     * A test in which the search's limits never come: runTest skips every delay it
     * finds, the 25 s one too, while the body waits for something off its clock.
     * Here nobody moves the model's clock.
     */
    private fun withTheClockStopped(body: suspend () -> Unit) = runBlocking { body() }

    /** Long enough for a clock that moves by itself to be seen moving. */
    private suspend fun aMoment() = withContext(Dispatchers.Default) { delay(300) }

    private fun viewModel(repository: LocationsRepositoryImpl, vpn: VpnManager, whitelist: Boolean = false) =
        HomeScreenViewModel(
            vpnManager = vpn,
            locationsRepository = repository,
            configImporter = NoImporter,
            logExporter = NoExporter
        ).also {
            it.whitelistCheck = { whitelist }
            models += it
        }

    @Test fun aListThatGoesByItsRulesIsStartedAsItIs() = runTest {
        val disk = ListGroupsKeepingTest.Disk()
        val groups = ListGroups(
            listOf(ServerGroup("Main", GroupKind.SELECT, listOf(GroupTarget.Server("NL")), "NL")),
            emptyList(), emptyList(), GroupTarget.Group("Main")
        )
        val keeper = ListGroupsKeeper(disk, Dispatchers.Unconfined)
        keeper.put(sub, groups)
        val source = MemorySource(
            LocationBundleV4(
                activeLocationId = reality.storageId,
                locations = listOf(reality, hy2),
                settings = SubscriptionSettings(autoUpdate = false, listsByRules = setOf(sub))
            )
        )
        val repo = LocationsRepositoryImpl(source, listGroups = keeper)
        val vpn = ProbingVpn(mapOf("us-reality" to false, "us-hy2" to true)).apply { takesGroups = true }
        val vm = viewModel(repo, vpn)

        vm.ToggleVpn()
        until { vpn.starts == 1 }

        assertEquals(emptyList(), vpn.probed)
        assertEquals("us-reality", repo.getActiveLocationId())
    }

    @Test fun theFirstTransportThatGetsThroughBecomesActiveAndIsRemembered() = runTest {
        val repo = repository(reality, hy2, room)
        val vpn = ProbingVpn(mapOf("us-reality" to false, "us-hy2" to true))
        val vm = viewModel(repo, vpn)

        vm.chooseTransport(reality)

        assertEquals("us-hy2", repo.getActiveLocationId())
        assertEquals(listOf("us-reality", "us-hy2"), vpn.probed)
        assertEquals("us-hy2", repo.getSubscriptionSettings().lastKnownGoodTransport[SmartConnect.groupKey(reality)])
        assertEquals("Connecting through Hysteria2", vm.state.value.progress)
    }

    @Test fun nothingElseGettingThroughEndsOnOlcrtcOfTheSameCountry() = runTest {
        val repo = repository(reality, hy2, room)
        val vpn = ProbingVpn(mapOf("us-reality" to false, "us-hy2" to false))
        val vm = viewModel(repo, vpn)

        vm.chooseTransport(reality)

        assertEquals("us-room", repo.getActiveLocationId())
        assertEquals("Nothing else got through: connecting through olcRTC", vm.state.value.progress)
    }

    @Test fun inWhitelistModeOlcrtcIsChosenWithoutWaitingForACore() = runTest {
        val repo = repository(reality, hy2, room)
        val vpn = ProbingVpn(emptyMap(), silent = true)
        val vm = viewModel(repo, vpn, whitelist = true)

        vm.chooseTransport(reality)

        assertEquals("us-room", repo.getActiveLocationId())
        assertEquals(vpn.probed, vpn.givenUp, "a core is still being asked")
        assertEquals("Only domestic sites answer here: connecting through olcRTC", vm.state.value.progress)
    }

    // Traffic that crosses the server's own transport is better than a room,
    // whatever the two addresses say of the network.
    @Test fun aCoreThatGotThroughIsNotGivenUpForARoom() = runTest {
        val repo = repository(reality, hy2, room)
        val vm = viewModel(repo, ProbingVpn(mapOf("us-reality" to true)))
        vm.whitelistCheck = { delay(4_000); true }

        vm.chooseTransport(reality)

        assertEquals("us-reality", repo.getActiveLocationId())
        assertEquals(null, vm.state.value.progress)
    }

    @Test fun whenNothingGetsThroughTheUsersChoiceStays() = runTest {
        val repo = repository(reality, hy2)
        val vpn = ProbingVpn(mapOf("us-reality" to false, "us-hy2" to false))
        val vm = viewModel(repo, vpn)

        vm.chooseTransport(reality)

        assertEquals("us-reality", repo.getActiveLocationId())
        assertEquals("Could not check this server first: connecting anyway", vm.state.value.progress)
    }

    @Test fun aPlatformThatCannotProbeLeavesEverythingAsItWas() = runTest {
        val repo = repository(reality, hy2, room)
        val vpn = ProbingVpn(emptyMap(), canProbe = false)
        val vm = viewModel(repo, vpn)

        vm.chooseTransport(reality)

        assertEquals("us-reality", repo.getActiveLocationId())
        assertEquals(listOf("us-reality"), vpn.probed)
    }

    @Test fun aDeadServerIsLeftForTheCountrysNextOneAndItIsSaid() = runTest {
        val repo = repository(dead, abroad, next)
        val vpn = ProbingVpn(mapOf(dead.name to false, next.name to true, abroad.name to true))
        val vm = viewModel(repo, vpn)

        vm.chooseTransport(dead)

        assertEquals(next.storageId, repo.getActiveLocationId())
        assertEquals(listOf(dead.name, next.name), vpn.probed)
        assertEquals("${dead.name} does not answer: connected through ${next.name}", vm.state.value.progress)
        assertEquals(emptyMap(), repo.getSubscriptionSettings().lastKnownGoodTransport)
    }

    @Test fun thenForAServerOfAnotherCountry() = runTest {
        val repo = repository(dead, abroad, next)
        val vpn = ProbingVpn(mapOf(dead.name to false, next.name to false, abroad.name to true))
        val vm = viewModel(repo, vpn)

        vm.chooseTransport(dead)

        assertEquals(abroad.storageId, repo.getActiveLocationId())
        assertEquals("${dead.name} does not answer: connected through ${abroad.name}", vm.state.value.progress)
        assertEquals(emptyMap(), repo.getSubscriptionSettings().lastKnownGoodTransport)
    }

    @Test fun andForARoomOfAnyCountryWhenNoServerAnswers() = runTest {
        val repo = repository(dead, abroad, nlRoom)
        val vm = viewModel(repo, ProbingVpn(emptyMap()))

        vm.chooseTransport(dead)

        assertEquals("nl-room", repo.getActiveLocationId())
        assertEquals("${dead.name} does not answer: connected through ${nlRoom.name}", vm.state.value.progress)
        assertEquals(emptyMap(), repo.getSubscriptionSettings().lastKnownGoodTransport)
    }

    @Test fun whereOnlyDomesticSitesAnswerAnyRoomIsBetterThanNone() = runTest {
        val repo = repository(dead, abroad, nlRoom)
        val vm = viewModel(repo, ProbingVpn(emptyMap(), silent = true), whitelist = true)

        vm.chooseTransport(dead)

        assertEquals("nl-room", repo.getActiveLocationId())
        assertEquals("Only domestic sites answer here: connecting through ${nlRoom.name}", vm.state.value.progress)
    }

    @Test fun serversThatSayNothingAreNotWaitedForLongerThanTheLimit() = runTest {
        val repo = repository(dead, abroad, next)
        val vpn = ProbingVpn(mapOf(dead.name to false), silentFor = setOf(next.name, abroad.name))
        val vm = viewModel(repo, vpn)

        vm.chooseTransport(dead)

        assertEquals(dead.storageId, repo.getActiveLocationId())
        assertEquals(listOf(next.name, abroad.name), vpn.givenUp)
        assertEquals(SmartConnect.BEYOND_LIMIT_MS, currentTime)
        assertEquals("Could not check this server first: connecting anyway", vm.state.value.progress)
    }

    @Test fun withoutANetworkNoOtherServerIsAsked() = runTest {
        val repo = repository(dead, abroad, next)
        val vpn = ProbingVpn(mapOf(dead.name to false), network = false)
        val vm = viewModel(repo, vpn)

        vm.chooseTransport(dead)

        assertEquals(dead.storageId, repo.getActiveLocationId())
        assertEquals(listOf(dead.name), vpn.probed)
    }

    @Test fun withTheSwitchOffTheTappedServerIsConnectedUnasked() = runTest {
        val repo = repository(dead, next, smartConnect = false)
        val vpn = ProbingVpn(emptyMap())
        val vm = viewModel(repo, vpn)

        vm.ToggleVpn()
        until { vpn.starts == 1 }

        assertEquals(emptyList(), vpn.probed)
        assertEquals(dead.storageId, repo.getActiveLocationId())
    }

    // The screen drops what it says of a connection once it is up, so the move is told then.
    @Test fun aMoveIsToldAgainWhenTheSessionIsUp() = runTest {
        val repo = repository(dead, next)
        val vpn = ProbingVpn(mapOf(dead.name to false, next.name to true))
        val vm = viewModel(repo, vpn)
        val told = mutableListOf<String>()
        val listening = launch(UnconfinedTestDispatcher(testScheduler)) { vm.autoRefreshNotice.collect { told += it } }

        vm.ToggleVpn()
        until { vpn.starts == 1 }
        assertEquals(emptyList(), told, "nothing is connected yet")
        vpn.status.value = VpnStatus.Connected
        until { told.isNotEmpty() }

        assertEquals(listOf("${dead.name} does not answer: connected through ${next.name}"), told)
        listening.cancel()
    }

    @Test fun aStopDuringTheSearchEndsIt() = withTheClockStopped {
        val repo = repository(dead, abroad, next)
        val vpn = ProbingVpn(mapOf(dead.name to false), silentFor = setOf(next.name, abroad.name))
        val vm = viewModel(repo, vpn)
        vm.ToggleVpn()
        until { next.name in vpn.probed }
        aMoment()

        vm.ToggleVpn()
        until { vpn.stops == 1 && next.name in vpn.givenUp }

        assertEquals(0, vpn.starts)
        assertEquals(dead.storageId, repo.getActiveLocationId())
        assertEquals(null, vm.state.value.progress)
    }

    /** Presses Connect on [dead] and holds [next]'s check until [meanwhile] has run; its answer is yes. */
    private suspend fun searching(
        meanwhile: suspend (HomeScreenViewModel, LocationsRepositoryImpl) -> Unit
    ): Triple<HomeScreenViewModel, LocationsRepositoryImpl, ProbingVpn> {
        val repo = repository(dead, abroad, next)
        val vpn = ProbingVpn(mapOf(dead.name to false, next.name to true))
        val answer = CompletableDeferred<Unit>()
        vpn.duringProbe = { if (it == next.name) answer.await() }
        val vm = viewModel(repo, vpn)
        vm.ToggleVpn()
        until { next.name in vpn.probed }
        aMoment()
        meanwhile(vm, repo)
        answer.complete(Unit)
        return Triple(vm, repo, vpn)
    }

    // A connect the person started is not ended by a list folded or a filter chip.
    @Test fun aTouchOnTheBoardDoesNotEndTheSearch() = withTheClockStopped {
        val (_, repo, vpn) = searching { vm, _ -> vm.changeSubscriptionSettings { it.withFolded(sub, folded = true) } }
        until { vpn.starts == 1 }
        assertEquals(next.storageId, repo.getActiveLocationId())
    }

    @Test fun norByARefreshThatKeptTheTappedLine() = withTheClockStopped {
        val (_, repo, vpn) = searching { vm, _ -> vm.restartVpnIfRunning() }
        until { vpn.starts == 1 }
        assertEquals(next.storageId, repo.getActiveLocationId())
    }

    @Test fun aRefreshThatDroppedTheTappedLineEndsIt() = withTheClockStopped {
        val repo = repository(dead, abroad, next)
        val vpn = ProbingVpn(mapOf(dead.name to false), silentFor = setOf(next.name, abroad.name))
        val vm = viewModel(repo, vpn)
        vm.ToggleVpn()
        until { next.name in vpn.probed }
        aMoment()

        repo.deleteLocation(dead.storageId)
        until { next.name in vpn.givenUp }

        assertEquals(0, vpn.starts)
        assertEquals(false, vm.state.value.isVpnLoading)
    }

    @Test fun aLinePickedElsewhereMeanwhileStaysPicked() = withTheClockStopped {
        val (_, repo, vpn) = searching { _, repo -> repo.setActiveLocationId(abroad.storageId) }
        until { vpn.starts == 1 }
        assertEquals(abroad.storageId, repo.getActiveLocationId())
    }

    // Stored as the active line, a line the list no longer has would select the first of the whole store.
    @Test fun aWinnerTheListHasDroppedIsNotTaken() = runTest {
        val repo = repository(abroad, dead, next)
        repo.setActiveLocationId(dead.storageId)
        val vpn = ProbingVpn(mapOf(dead.name to false, next.name to true))
        vpn.duringProbe = { if (it == next.name) repo.deleteLocation(next.storageId) }
        val vm = viewModel(repo, vpn)

        vm.chooseTransport(dead)

        assertEquals(dead.storageId, repo.getActiveLocationId())
        assertEquals("Could not check this server first: connecting anyway", vm.state.value.progress)
    }

    @Test fun aLineThatWorkedLastTimeIsNotAskedAgain() = runTest {
        val repo = repository(dead, next)
        val vpn = ProbingVpn(mapOf(dead.name to true))
        val vm = viewModel(repo, vpn)

        vm.chooseTransport(dead)
        vm.chooseTransport(dead)

        assertEquals(listOf(dead.name), vpn.probed)
    }

    private suspend fun remembered(repo: LocationsRepositoryImpl) =
        repo.getSubscriptionSettings().lastKnownGoodTransport[SmartConnect.groupKey(dead)]

    @Test fun aSessionThatCarriesIsRememberedAndOneThatDoesNotIsForgotten() = runTest {
        val repo = repository(dead, next)
        val vpn = ProbingVpn(emptyMap())
        viewModel(repo, vpn)

        vpn.status.value = VpnStatus.Connected
        until { remembered(repo) == dead.storageId }

        vpn.status.value = VpnStatus.Error("nothing came back")
        until { remembered(repo) == null }

        vpn.status.value = VpnStatus.Connected
        until { remembered(repo) == dead.storageId }
        vpn.status.value = VpnStatus.Reconnecting
        until { remembered(repo) == null }
    }

    // Where "connected" only says that the tunnel started, the check alone is believed.
    @Test fun aPlatformThatCannotTellIsNotBelievedOnConnected() = runTest {
        val repo = repository(dead, next)
        val vpn = ProbingVpn(mapOf(dead.name to true), connectedMeansTraffic = false)
        val vm = viewModel(repo, vpn)

        vpn.status.value = VpnStatus.Connected
        withContext(Dispatchers.Default) { delay(200) }
        assertEquals(null, remembered(repo))

        vm.chooseTransport(dead)
        assertEquals(dead.storageId, remembered(repo))
        vpn.status.value = VpnStatus.Error("the start failed")
        until { remembered(repo) == null }
    }

    /** On an iPhone "connected" says the tunnel started; what the screen measures through it says the rest. */
    @Test fun whereConnectedSaysLittleTheMeasuredChannelDecides() = runTest {
        val repo = repository(dead, next)
        val vpn = ProbingVpn(mapOf(dead.name to true), connectedMeansTraffic = false)
        val model = viewModel(repo, vpn)
        vpn.status.value = VpnStatus.Connected

        vpn.channel = 80L
        model.measureActiveChannel()
        until { remembered(repo) == dead.storageId }

        vpn.channel = null
        model.measureActiveChannel()
        until { remembered(repo) == null }
    }

    @Test fun theUsersRowThatGetsThroughIsKeptWithoutANote() = runTest {
        val repo = repository(reality, hy2, room)
        val vpn = ProbingVpn(mapOf("us-reality" to true))
        val vm = viewModel(repo, vpn)

        vm.chooseTransport(reality)

        assertEquals("us-reality", repo.getActiveLocationId())
        assertEquals(null, vm.state.value.progress)
    }
}

/** Answers each probe from [results] by storage id ("x" configs carry the name only). */
private class ProbingVpn(
    private val results: Map<String, Boolean>,
    private val canProbe: Boolean = true,
    /** No probe answers, as behind a filter that drops what it blocks. */
    private val silent: Boolean = false,
    /** These alone say nothing. */
    private val silentFor: Set<String> = emptySet(),
    private val network: Boolean = true,
    override val connectedMeansTraffic: Boolean = true
) : VpnManager {
    var duringProbe: suspend (String) -> Unit = {}
    var starts = 0
    var stops = 0
    override suspend fun networkPresent() = network

    /** What the open session's channel answers in, or null for no answer. */
    var channel: Long? = null
    override suspend fun measureCurrentChannel(): Long? = channel
    val probed = mutableListOf<String>()
    val givenUp = mutableListOf<String>()
    override val logs: StateFlow<List<String>> = MutableStateFlow(emptyList())
    override val status = MutableStateFlow<VpnStatus>(VpnStatus.Disconnected)
    override val isConnected: StateFlow<Boolean> = MutableStateFlow(false)
    override val connectedSince = MutableStateFlow<Long?>(null)
    override val canProbeTransports: Boolean get() = true
    override var takesGroups: Boolean = false
    override suspend fun probeTransport(locationConfig: LocationConfig): Boolean? {
        val id = when (locationConfig.name) {
            "US via RU | 0.1320TON/GB" -> "us-reality"
            "US via RU | 0.1320TON/GB · Hysteria2" -> "us-hy2"
            else -> locationConfig.name
        }
        probed += id
        duringProbe(id)
        if (silent || id in silentFor) try {
            awaitCancellation()
        } finally {
            givenUp += id
        }
        return if (canProbe) results[id] ?: false else null
    }
    override fun needsPermission(): Boolean = false
    override fun startVpn() { starts++ }
    override fun stopVpn() { stops++ }
    override fun canPing(locationConfig: LocationConfig) = false
    override suspend fun ping(locationConfig: LocationConfig): Long? = null
    override suspend fun checkConnection(locationConfig: LocationConfig): Long? = null
}

private class MemorySource(var stored: LocationBundleV4? = null) : LocationsDataSource {
    override suspend fun loadLocationBundle(): LocationBundleV4? = stored
    override suspend fun saveLocationBundle(bundle: LocationBundleV4) { stored = bundle }
    override suspend fun loadLegacyLocations(): List<Pair<String, String>> = emptyList()
    override suspend fun loadLegacyActiveLocationId(): String? = null
}

private object NoImporter : ConfigImporter {
    override fun getFromClipboard(): String? = null
    override fun copyToClipboard(text: String) {}
    override suspend fun readTextFromSource(source: Any): String? = null
}

private object NoExporter : LogExporter {
    override suspend fun writeLogs(target: Any, content: String): Result<String> = Result.success("")
}
