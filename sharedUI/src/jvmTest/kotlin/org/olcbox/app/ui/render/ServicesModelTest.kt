package org.olcbox.app.ui.render

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.data.model.SubscriptionSort
import org.olcbox.app.net.core.ByGroups
import org.olcbox.app.net.core.GroupState
import org.olcbox.app.net.core.MemberState
import org.olcbox.app.net.core.goesByGroups
import org.olcbox.app.net.core.groupsLaunch
import org.olcbox.app.net.services.ServicesPlan
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The home screen's model over the person's services and a session a test plays. */
class ServicesModelTest {
    private val app = AppFixture()
    private val fixture = RulesFixture()
    private val youtube = Routed.Service("youtube")
    private val telegram = Routed.Service("telegram")

    @BeforeTest fun begin() = app.begin()
    @AfterTest fun end() = app.end()

    private fun model(tunnel: RulesTunnel) =
        app.models(fixture.source, tunnel, repository = fixture.repository).home.also { model ->
            runBlocking {
                model.subscriptionSettingsLoaded.first { it }
                if (tunnel.takesGroups) model.serviceLines.first { it != null }
            }
        }

    private fun settings() = runBlocking { fixture.repository.getSubscriptionSettings() }
    private fun launch() = runBlocking { fixture.repository.groupsLaunch(fixture.repository.getBundle()) }

    private fun until(what: String, true_: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!true_()) {
            check(System.currentTimeMillis() < end) { "never: $what" }
            Thread.sleep(10)
        }
    }

    private fun servicesOn() = runBlocking { fixture.repository.changeSubscriptionSettings { it.copy(services = ServiceRoutes(on = true)) } }

    /** A session by the services as they are stored, with a core that takes other rules. */
    private fun running(): RulesTunnel {
        val control = FakeControl(emptyList()).also {
            it.built = launch()!!.built
            it.takesRules = true
        }
        return RulesTunnel(up = true, control = control)
    }

    private val RulesTunnel.control get() = groupsControl.value as FakeControl

    @Test fun theyAreTurnedOnOverARunningServerAndOffByThePickOfAnother() {
        val tunnel = RulesTunnel(up = true)
        val model = model(tunnel)
        runBlocking { fixture.repository.chooseServer(fixture.repository.getAllLocations().first().storageId) }
        until("by a server") { model.state.value.byGroups == null }

        model.changeServices { it.with(youtube, ServiceWay.Country("DE")).turned(true) }
        until("started again") { tunnel.starts == 1 }
        until("by the services") { model.state.value.byGroups == ByGroups.SERVICES }
        assertEquals(ServicesPlan.ADDRESS, launch()?.url)

        runBlocking { fixture.repository.chooseServer(fixture.repository.getAllLocations().last().storageId) }
        until("by a server again") { model.state.value.byGroups == null && !model.subscriptionSettings.value.services.on }
        // Kept for the next time they are wanted.
        assertEquals(ServiceWay.Country("DE"), settings().services.wayOf(youtube))

        model.changeServices { it.turned(true) }
        until("on") { settings().services.on }
        runBlocking { fixture.repository.chooseRules(fixture.address) }
        assertFalse(settings().services.on)
        assertEquals(fixture.address, launch()?.url)
    }

    @Test fun anotherCountryGoesToTheRunningSessionWithNoNewStart() {
        runBlocking { fixture.repository.changeSubscriptionSettings { it.copy(services = ServiceRoutes(on = true)) } }
        val tunnel = running()
        val model = model(tunnel)
        model.changeServices { it.with(youtube, ServiceWay.Country("NL")) }
        // On the screen at once.
        assertEquals(ServiceWay.Country("NL"), model.subscriptionSettings.value.services.wayOf(youtube))
        until("taken") { tunnel.control.taken.isNotEmpty() }
        val rule = assertNotNull(tunnel.control.taken.last().groups.rules.firstOrNull { it.of == youtube.key })
        assertEquals(ServicesPlan.countryGroup("NL"), rule.to.name)

        model.changeServices { it.withRest(ServiceWay.Country("DE")) }
        until("the rest too") { tunnel.control.taken.last().choices[ServicesPlan.REST] == ServicesPlan.countryGroup("DE") }
        // A screen saves the settings it was drawn from, which are older.
        model.updateSubscriptionSettings(
            model.subscriptionSettings.value.copy(sort = SubscriptionSort.Alphabetical, services = ServiceRoutes())
        )
        until("saved") { settings().sort == SubscriptionSort.Alphabetical }
        assertEquals(ServiceWay.Country("NL"), settings().services.wayOf(youtube))
        assertEquals(0, tunnel.starts)
    }

    @Test fun whatTheCoreDoesNotTakeStartsTheSessionAgainByItself() {
        runBlocking { fixture.repository.changeSubscriptionSettings { it.copy(services = ServiceRoutes(on = true)) } }
        val tunnel = running()
        tunnel.control.takesRules = false
        val model = model(tunnel)
        model.changeServices { it.with(telegram, ServiceWay.Direct) }
        until("started again") { tunnel.starts == 1 }
        assertEquals(ServiceWay.Direct, settings().services.wayOf(telegram))
    }

    /** One thing in two places: the card of the services and the page of the settings. */
    @Test fun aCountrysOwnSitesPastTheTunnelAreTheModeOfTheSettings() {
        runBlocking { fixture.repository.changeSubscriptionSettings { it.copy(services = ServiceRoutes(on = true)) } }
        val tunnel = running()
        val model = model(tunnel)
        val russia = Routed.Region("ru")
        model.changeServices { it.with(russia, ServiceWay.Direct) }
        until("the mode") { runBlocking { fixture.repository.getRoutingSettings() }.mode == RoutingMode.BypassRussia }
        assertEquals(RoutingMode.BypassRussia, model.routingSettings.value.mode)
        assertTrue(settings().services.routes.isEmpty())
        until("taken") { tunnel.control.taken.size == 1 }

        model.updateRoutingSettings(RoutingSettings(mode = RoutingMode.Global))
        until("taken from the settings too") { tunnel.control.taken.size == 2 }
        // What is not a rule is a new start as it was.
        model.updateRoutingSettings(RoutingSettings(mode = RoutingMode.Global, killSwitch = true))
        until("started again") { tunnel.starts == 1 }
    }

    @Test fun namesThatChangeWithARefreshStartNothingAgain() {
        runBlocking { fixture.repository.changeSubscriptionSettings { it.copy(services = ServiceRoutes(on = true)) } }
        val before = launch()!!.built
        fixture.rename(fixture.states, "🇺🇸 United States, 12 GB left")
        runBlocking { fixture.repository.refreshSubscription(fixture.address) }
        assertEquals(before.list, launch()!!.built.list)
        fixture.rename(fixture.states, "🇨🇦 Canada")
        runBlocking { fixture.repository.refreshSubscription(fixture.address) }
        assertTrue(before.list != launch()!!.built.list)
    }

    /** By the names of its start the screens would find no country of a server that a refresh has renamed. */
    @Test fun aRunningSessionGoesOnByTheNamesOfARefresh() {
        servicesOn()
        val tunnel = running()
        val model = model(tunnel)
        fixture.rename(fixture.states, "🇺🇸 United States, 12 GB left")
        runBlocking { fixture.repository.refreshSubscription(fixture.address) }
        until("the new names") { tunnel.control.taken.any { launch -> launch.servers.keys.any { "12 GB" in it } } }
        assertEquals(0, tunnel.starts)
        assertTrue(model.serviceLines.value!!.all.any { "12 GB" in it.name })
    }

    /** A list may be gone, or one of its servers: what the session still holds of it carries nothing more. */
    @Test fun aServerThatIsRemovedCarriesNothingMore() {
        // Beside the list's servers one added by hand, which is the one picked.
        runBlocking {
            fixture.repository.importText("trojan://made-up@own.example.com:443#NL%20Own")
            fixture.repository.setActiveLocationId(fixture.repository.getAllLocations().single { it.subscriptionUrl == null }.storageId)
        }
        servicesOn()
        val tunnel = running()
        val model = model(tunnel)
        var removed = 0
        model.deleteSubscription(fixture.address) { removed = it }
        until("removed") { removed > 0 }
        until("started again without it") { tunnel.starts == 1 }
    }

    /** One press brings back what one press took: the services, the server that was picked, and the lists as they were. */
    @Test fun backToTheServicesIsBackToWhatWasBefore() {
        val all = runBlocking { fixture.repository.getAllLocations() }.map { it.storageId }
        runBlocking {
            fixture.repository.chooseServer(all.first())
            fixture.repository.changeSubscriptionSettings { it.copy(services = ServiceRoutes(on = true).with(youtube, ServiceWay.Country("DE"))) }
        }
        val tunnel = running()
        val model = model(tunnel)
        until("read") { model.subscriptionSettings.value.services.on }
        val was = model.subscriptionSettings.value
        var chosen = false
        model.chooseRules(fixture.address) { chosen = true }
        until("by the list's rules") { chosen && model.state.value.byListsRules }
        runBlocking { fixture.repository.chooseServer(all.last()) }
        until("by a server") { model.state.value.byGroups == null }

        var back = false
        model.backToServices(was, all.first(), wasUp = true) { back = true }
        until("back") { back }
        assertEquals(was.normalized(), settings())
        assertEquals(all.first(), runBlocking { fixture.repository.getBundle() }.activeLocationId)
        assertEquals(ByGroups.SERVICES, model.state.value.byGroups)
        until("the session too") { tunnel.control.taken.isNotEmpty() || tunnel.starts > 0 }
    }

    /** The iPhone's own switch starts the tunnel by the files of the last start, and the app was closed or was not. */
    @Test fun aTunnelSwitchedOnOutsideTheAppGoesByWhatIsSetNow() {
        // The services were put on since a start by one server: there is nothing to steer, and it starts again.
        servicesOn()
        fun found(tunnel: RulesTunnel) = model(tunnel).also { tunnel.adopted.tryEmit(Unit) }
        val bare = RulesTunnel(up = true)
        found(bare)
        until("started again") { bare.starts == 1 }
        // A service was changed since one by the services: that one takes it.
        val tunnel = running().also { it.control.byServices = true }
        found(tunnel)
        until("taken") { tunnel.control.taken.isNotEmpty() }
        assertEquals(0, tunnel.starts)
        // And by the services it is, whatever was pressed while nothing ran.
        val last = running().also { it.control.byServices = true }
        runBlocking { fixture.repository.chooseServer(fixture.repository.getAllLocations().last().storageId) }
        assertFalse(settings().services.on)
        val model = found(last)
        until("on again") { settings().services.on && model.state.value.byGroups == ByGroups.SERVICES }
    }

    /** A provider moved its servers: a session whose own have fallen silent starts again by those the lists have now, once. */
    @Test fun aSessionOfSilentServersTakesThoseThatCame() {
        runBlocking { fixture.repository.changeSubscriptionSettings { it.copy(services = ServiceRoutes(on = true).with(youtube, ServiceWay.Country("US"))) } }
        val tunnel = running()
        val states = ServicesPlan.countryGroup("US")
        fun says(silent: Boolean) {
            tunnel.control.state.value = listOf(
                GroupState(states, GroupKind.FASTEST, true, null, fixture.states, fixture.states, listOf(MemberState(fixture.states, null, silent)))
            )
        }
        says(silent = false)
        val model = model(tunnel)
        val watching = CoroutineScope(Dispatchers.Default).launch { model.rules.watch() }
        fixture.move("s3.example.com", "s9.example.com")
        runBlocking { fixture.repository.refreshSubscription(fixture.address) }
        Thread.sleep(300)
        assertEquals(0, tunnel.starts, "its servers answer, and are not cut off")
        says(silent = true)
        until("started again") { tunnel.starts == 1 }
        says(silent = false)
        says(silent = true)
        Thread.sleep(300)
        assertEquals(1, tunnel.starts)
        watching.cancel()
    }

    @Test fun whereNoSessionHoldsGroupsNothingIsOffered() {
        val model = model(RulesTunnel(up = false, takesGroups = false))
        assertEquals(null, model.serviceLines.value)
        assertEquals(ByGroups.LIST, runBlocking { fixture.repository.goesByGroups(fixture.repository.getBundle()) })
    }
}
