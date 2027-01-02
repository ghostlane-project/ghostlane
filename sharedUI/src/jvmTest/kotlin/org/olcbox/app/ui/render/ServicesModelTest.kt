package org.olcbox.app.ui.render

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.RoutingMode
import org.olcbox.app.data.model.RoutingSettings
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.data.model.SubscriptionSort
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
        until("by a server") { !model.state.value.byRules }

        model.changeServices { it.with(youtube, ServiceWay.Country("DE")).turned(true) }
        until("started again") { tunnel.starts == 1 }
        until("by the services") { model.state.value.byRules }
        assertEquals(ServicesPlan.ADDRESS, launch()?.url)

        runBlocking { fixture.repository.chooseServer(fixture.repository.getAllLocations().last().storageId) }
        until("by a server again") { !model.state.value.byRules && !model.subscriptionSettings.value.services.on }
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

    @Test fun whereNoSessionHoldsGroupsNothingIsOffered() {
        val model = model(RulesTunnel(up = false, takesGroups = false))
        assertEquals(null, model.serviceLines.value)
        assertTrue(runBlocking { fixture.repository.goesByGroups(fixture.repository.getBundle()) })
    }
}
