package org.olcbox.app.ui.render

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.data.model.SubscriptionSort
import org.olcbox.app.data.repository.SubscriptionRefreshReport
import org.olcbox.app.ui.features.home.rules.RulesPending
import org.olcbox.app.ui.features.home.rules.RulesView
import org.olcbox.app.ui.features.home.rules.WayEnd
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The home screen's model over a list with groups and a session a test plays. */
class RulesModelTest {
    private val app = AppFixture()
    private val fixture = RulesFixture()

    @BeforeTest fun begin() = app.begin()
    @AfterTest fun end() = app.end()

    private fun model(tunnel: RulesTunnel) =
        app.models(fixture.source, tunnel, repository = fixture.repository).home.also { model ->
            runBlocking {
                model.subscriptionSettingsLoaded.first { it }
                if (tunnel.takesGroups) model.rules.lists.first { !it.isNullOrEmpty() }
            }
        }

    private fun settings() = runBlocking { fixture.repository.getSubscriptionSettings() }

    private fun until(what: String, true_: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!true_()) {
            check(System.currentTimeMillis() < end) { "never: $what" }
            Thread.sleep(10)
        }
    }

    @Test fun aListWithGroupsIsOfferedItsRulesOnlyWhereASessionCanGoByThem() {
        assertEquals(setOf(fixture.address), model(RulesTunnel(up = false)).rules.lists.value?.keys)
        val phone = model(RulesTunnel(up = false, takesGroups = false))
        assertTrue(phone.rules.lists.value.orEmpty().isEmpty())
    }

    @Test fun choosingAServerAndThenTheRulesStartsARunningTunnelAgainEachTime() {
        val tunnel = RulesTunnel(up = true)
        val model = model(tunnel)
        // A new list with groups goes by its rules from the start.
        assertTrue(fixture.address in model.subscriptionSettings.value.listsByRules)
        until("by the rules") { model.state.value.byListsRules }

        runBlocking { fixture.repository.chooseServer(fixture.repository.getAllLocations().first().storageId) }
        until("the model learns of the pick") { model.subscriptionSettings.value.listsByRules.isEmpty() }
        until("by a server") { model.state.value.byGroups == null }

        model.chooseRules(fixture.address)
        until("started again") { tunnel.starts == 1 }
        assertTrue(fixture.address in settings().listsByRules)
        assertTrue(fixture.address in model.subscriptionSettings.value.listsByRules)
    }

    @Test fun aChoiceGoesToTheRunningSessionWithNoNewStartAndIsNotTakenBack() {
        val tunnel = RulesTunnel(up = true, control = fixture.control)
        val model = model(tunnel)

        model.chooseMember(fixture.address, fixture.youtube, fixture.finland)
        until("told") { fixture.control.chosen.isNotEmpty() }
        until("kept") { settings().groupChoicesOf(fixture.address)[fixture.youtube] == fixture.finland }
        assertEquals(listOf<Pair<String, String?>>(fixture.youtube to fixture.finland), fixture.control.chosen)

        // A screen saves the settings it was drawn from, which are older than the choice.
        model.updateSubscriptionSettings(
            model.subscriptionSettings.value.copy(sort = SubscriptionSort.Alphabetical, groupChoices = emptyList())
        )
        until("saved") { settings().sort == SubscriptionSort.Alphabetical }
        assertEquals(fixture.finland, settings().groupChoicesOf(fixture.address)[fixture.youtube])
        assertEquals(0, tunnel.starts)
    }

    @Test fun withNoSessionAChoiceIsKeptForTheNextStart() {
        val tunnel = RulesTunnel(up = false)
        val model = model(tunnel)
        model.chooseMember(fixture.address, fixture.youtube, fixture.states)
        until("kept") { settings().groupChoicesOf(fixture.address)[fixture.youtube] == fixture.states }
        assertEquals(0, tunnel.starts)
        val view = RulesView(model.rules.lists.value!!.values.single(), settings().groupChoicesOf(fixture.address), null)
        val row = view.rows().first()
        assertEquals(WayEnd.Server(fixture.states), row.end)
        assertNull(row.delayMs)
    }

    @Test fun theSessionsGroupsAreFollowedWhileWatchedAndForgottenWithIt() = runTest {
        val tunnel = RulesTunnel(up = true, control = fixture.control)
        val model = model(tunnel)
        val list = model.rules.lists.value!!.values.single()
        fun view() = RulesView(list, emptyMap(), model.rules.live.value)
        val watching = launch { model.rules.watch() }

        model.rules.live.first { it != null }
        assertEquals(listOf(43, 51, 38, null, null, 38), view().rows().map { it.delayMs })
        // Germany, the Netherlands and Finland.
        assertEquals(3, view().serversAtWork())

        fixture.control.silence(fixture.germany)
        model.rules.live.first { live -> live!!.first().members.first().silent }
        assertTrue(view().rows().first().silent)
        assertEquals(2, view().serversAtWork())

        tunnel.groupsControl.value = null
        model.rules.live.first { it == null }
        // What the next start would begin with, and no numbers.
        assertEquals(WayEnd.Server(fixture.germany), view().rows().first().end)
        assertTrue(view().rows().all { it.delayMs == null && !it.silent })
        assertEquals(0, view().serversAtWork())
        watching.cancel()
    }

    @Test fun aMeasureIsBusyUntilItIsAnsweredAndIsNotAskedTwice() {
        fixture.control.measured = CompletableDeferred()
        val model = model(RulesTunnel(up = true, control = fixture.control))
        model.rules.test(fixture.games)
        model.rules.test(fixture.games)
        until("asked") { fixture.control.tested.isNotEmpty() }
        assertEquals(setOf(fixture.games), model.rules.testing.value)
        assertEquals(listOf(fixture.games), fixture.control.tested)
        fixture.control.measured.complete(Unit)
        until("done") { model.rules.testing.value.isEmpty() }
    }

    /** A session written from what is stored; a start makes the next one, from what is stored then. */
    private fun running(of: RulesFixture = fixture): RulesTunnel {
        of.control.built = of.builtNow()
        val tunnel = RulesTunnel(up = true, control = of.control)
        tunnel.onStart = {
            tunnel.groupsControl.value = FakeControl(of.running()).also { it.built = of.builtNow() }
        }
        return tunnel
    }

    @Test fun aListThatChangedBehindASessionIsSaidAndTheSessionLeftAlone() {
        val tunnel = running()
        val model = model(tunnel)
        until("by the rules") { model.state.value.byListsRules }
        fixture.rename(fixture.states, "Canada")
        // As the background refresh does: nobody pressed anything.
        runBlocking { fixture.repository.refreshSubscription(fixture.address) }
        until("said") { model.rulesPending.value == RulesPending(list = true) }
        Thread.sleep(200)
        assertEquals(0, tunnel.starts)
        model.applyRules()
        until("applied") { model.rulesPending.value == RulesPending() && tunnel.starts == 1 }
    }

    @Test fun aChoiceTheSessionDoesNotHaveStartsItAgainAndIsKept() {
        val tunnel = running()
        val model = model(tunnel)
        until("by the rules") { model.state.value.byListsRules }
        var told = false
        model.chooseMember(fixture.address, fixture.youtube, fixture.finland) { told = true }
        until("taken") { fixture.control.chosen.isNotEmpty() }
        Thread.sleep(100)
        assertEquals(0, tunnel.starts)
        fixture.control.takes = false
        model.chooseMember(fixture.address, fixture.youtube, fixture.states) { told = true }
        until("started again") { tunnel.starts == 1 && told }
        assertEquals(fixture.states, settings().groupChoicesOf(fixture.address)[fixture.youtube])
    }

    @Test fun aChosenMemberTheSessionDoesNotHaveIsNotShownInUse() {
        val model = model(RulesTunnel(up = false))
        val list = model.rules.lists.value!!.values.single()
        val without = fixture.control.state.value.map { group ->
            group.copy(members = group.members.filterNot { it.name == fixture.states })
        }
        val view = RulesView(list, mapOf(fixture.youtube to fixture.states), without)
        assertEquals(WayEnd.Server(fixture.germany), view.rows().first().end)
        assertFalse(view.sheet(fixture.youtube)!!.members.first { it.name == fixture.states }.inUse)
    }

    /** The first member left the list: the group stands on the next that leads to a server, not on DIRECT. */
    @Test fun aGroupWhoseFirstIsGoneIsNotShownOnDirect() {
        val model = model(RulesTunnel(up = false))
        val list = model.rules.lists.value!!.values.single()
        val games = ServerGroup(
            "Mixed", GroupKind.SELECT,
            listOf(GroupTarget.Server("Gone"), GroupTarget.Direct(), GroupTarget.Server(fixture.germany)), first = "Gone"
        )
        val view = RulesView(list.copy(groups = list.groups.copy(groups = listOf(games))), emptyMap(), null)
        assertEquals(WayEnd.Server(fixture.germany), view.rows().single().end)
    }

    @Test fun aRefreshThatTakesTheGroupsAwayStartsTheSessionAgain() {
        val tunnel = running()
        tunnel.onStart = {}
        val model = model(tunnel)
        until("by the rules") { model.state.value.byListsRules }
        fixture.dropGroups()
        val report = runBlocking { fixture.repository.refreshSubscription(fixture.address) }
        model.restartVpnAfterRefresh(report, selectionMoved = false)
        until("started again") { tunnel.starts == 1 }
    }

    @Test fun aSetThatComesStartsTheSessionAgainOnceAndItsFilesStayWithTheList() {
        val withSet = RulesFixture(withSet = true)
        val kept = SetsStore()
        val keeper = setsKeeper(kept)
        val tunnel = running(withSet)
        // The core still lacks the set after the start: it must not go on starting.
        withSet.control.missing = setOf("blocked")
        tunnel.onStart = {
            tunnel.groupsControl.value = FakeControl(withSet.running()).also {
                it.built = withSet.builtNow()
                it.missing = setOf("blocked")
            }
        }
        val model = app.models(withSet.source, tunnel, repository = withSet.repository, listSets = keeper).home
        until("started again") { tunnel.starts == 1 }
        Thread.sleep(300)
        assertEquals(1, tunnel.starts)
        // One server for everything: the set is not asked for any more, and is still there.
        runBlocking {
            val bundle = withSet.repository.getBundle()
            withSet.repository.chooseServer(bundle.locations.first().storageId)
        }
        Thread.sleep(300)
        assertTrue(kept.names().isNotEmpty(), "the files went with the choice of one server")
    }

    @Test fun aRefreshThatChangesTheListStartsASessionByItsRulesAgain() {
        val tunnel = running()
        val model = model(tunnel)
        until("by the rules") { model.state.value.byListsRules }
        // As the home screen asks: the selected entry did not move.
        fun refreshed() {
            val report = runBlocking { fixture.repository.refreshSubscription(fixture.address) }
            model.restartVpnAfterRefresh(report, selectionMoved = false)
        }

        refreshed()
        Thread.sleep(200)
        assertEquals(0, tunnel.starts, "a list that did not change restarted the tunnel")

        fixture.rename(fixture.states, "🇨🇦 Canada")
        refreshed()
        until("started again") { tunnel.starts == 1 }
    }

    @Test fun aSiteOfTheirOwnWaitsForOnePressWhileASessionRuns() {
        val tunnel = running()
        val model = model(tunnel)
        until("by the rules") { model.state.value.byListsRules }
        Thread.sleep(100)
        assertEquals(RulesPending(), model.rulesPending.value)

        model.setOwnSite(fixture.address, "youtube.com", GroupTarget.Server(fixture.states))
        model.setOwnSite(fixture.address, "ads.example", GroupTarget.Block())
        until("kept") { settings().ownSitesOf(fixture.address).size == 2 }
        until("pending") { model.rulesPending.value == RulesPending(sites = true) }
        assertEquals(0, tunnel.starts, "a change of sites started the tunnel by itself")

        // A screen saves a copy of the settings older than the sites.
        model.updateSubscriptionSettings(
            model.subscriptionSettings.value.copy(sort = SubscriptionSort.Alphabetical, ownSites = emptyList())
        )
        until("saved") { settings().sort == SubscriptionSort.Alphabetical }
        assertEquals(2, settings().ownSitesOf(fixture.address).size)

        model.applyRules()
        until("started again") { tunnel.starts == 1 }
        until("applied") { model.rulesPending.value == RulesPending() }
    }

    @Test fun aSiteOfTheirOwnGoesToASessionThatTakesItAndWaitsForNoPress() {
        val tunnel = running()
        fixture.control.takesRules = true
        val model = model(tunnel)
        until("by the rules") { model.state.value.byListsRules }
        model.setOwnSite(fixture.address, "youtube.com", GroupTarget.Server(fixture.states))
        until("taken") { fixture.control.taken.isNotEmpty() }
        assertEquals("youtube.com", fixture.control.taken.single().sites.single().site)
        Thread.sleep(100)
        assertEquals(RulesPending(), model.rulesPending.value)
        assertEquals(0, tunnel.starts)
    }

    @Test fun withNoSessionASiteOfTheirOwnHasNothingToApply() {
        val model = model(RulesTunnel(up = false))
        model.setOwnSite(fixture.address, "youtube.com", GroupTarget.Direct())
        until("kept") { settings().ownSitesOf(fixture.address).size == 1 }
        assertEquals(RulesPending(), model.rulesPending.value)
    }

    @Test fun theRowsOfASessionStayWhileItIsTheSameOneAndGoWithIt() = runTest {
        val tunnel = RulesTunnel(up = true, control = fixture.control)
        val model = model(tunnel)
        var watching = launch { model.rules.watchConnections() }
        val rows = model.rules.sites.first { it.isNotEmpty() }
        assertEquals("www.youtube.com", rows.first().site)

        // The page left and looked at again, the core meanwhile without the ended ones.
        watching.cancel()
        fixture.control.flows.value = emptyList()
        watching = launch { model.rules.watchConnections() }
        model.rules.connections.first { it != null && it.isEmpty() }
        assertEquals(rows.map { it.site }, model.rules.sites.value.map { it.site })

        tunnel.groupsControl.value = null
        model.rules.connections.first { it == null }
        assertTrue(model.rules.sites.value.isEmpty())
        watching.cancel()
    }

    @Test fun aGroupWithNoServerLeftIsNotShownAndAMemberGoneIsNotChosen() {
        val model = model(RulesTunnel(up = false))
        val list = model.rules.lists.value!!.values.single()
        val without = list.copy(lines = list.lines - fixture.netherlands)
        val view = RulesView(without, mapOf(fixture.telegram to fixture.netherlands), null)
        val telegram = view.rows().first { it.name == fixture.telegram }
        assertEquals(WayEnd.Server(fixture.germany), telegram.end)
        val sheet = assertNotNull(view.sheet(fixture.telegram))
        assertEquals(listOf(fixture.germany, fixture.finland), sheet.members.map { it.name })
        assertFalse(sheet.offersList)
        assertTrue(assertNotNull(view.sheet(fixture.games)).offersList)
        // A group that stands in a group says what it stands on.
        val inner = assertNotNull(view.sheet(fixture.youtube)).members.first { it.name == fixture.fastest }
        assertTrue(inner.auto)
        assertEquals(WayEnd.Server(fixture.finland), inner.standsOn)
    }
}
