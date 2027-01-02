package org.olcbox.app.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ServicesChoiceTest {
    private val russia = Routed.Region("ru")
    private val iran = Routed.Region("ir")
    private val youtube = Routed.Service("youtube")
    private val none = ServicesChoice(ServiceRoutes(), RoutingMode.Global)

    @Test fun aCountrysSitesPastTheTunnelAreTheModeAndElsewhereARoute() {
        val direct = none.with(russia, ServiceWay.Direct)
        assertEquals(ServicesChoice(ServiceRoutes(), RoutingMode.BypassRussia), direct)
        assertEquals(listOf(russia to ServiceWay.Direct), direct.shown)

        val through = direct.with(russia, ServiceWay.Country("FI"))
        assertEquals(RoutingMode.Global, through.mode)
        assertEquals(ServiceWay.Country("FI"), through.wayOf(russia))

        assertEquals(direct, through.with(russia, ServiceWay.Direct))
        assertEquals(none, direct.with(russia, null))
        assertNull(direct.with(russia, null).wayOf(russia))
    }

    /** The settings hold one mode, and "only blocked sites" is another one. */
    @Test fun aSecondCountryIsARouteAndLeavesTheModeAlone() {
        for (mode in listOf(RoutingMode.BypassRussia, RoutingMode.BlockedOnly)) {
            val both = none.copy(mode = mode).with(iran, ServiceWay.Direct)
            assertEquals(mode, both.mode)
            assertEquals(ServiceWay.Direct, both.wayOf(iran))
            assertEquals(mode, both.with(iran, null).mode)
        }
    }

    /** A route says more than the mode, which the page of the settings may have put back over it. */
    @Test fun aRouteOfACountryHidesItsMode() {
        val both = ServicesChoice(ServiceRoutes().with(russia, ServiceWay.Country("NL")), RoutingMode.BypassRussia)
        assertEquals(listOf<Pair<Routed, ServiceWay>>(russia to ServiceWay.Country("NL")), both.shown)
    }

    @Test fun aServiceKeepsItsPlaceWhenItsWayChanges() {
        val two = none.with(youtube, ServiceWay.Country("FI")).with(Routed.Service("telegram"), ServiceWay.Fastest)
        val changed = two.with(youtube, ServiceWay.Block)
        assertEquals(two.shown.map { it.first }, changed.shown.map { it.first })
        assertEquals(ServiceWay.Block, changed.wayOf(youtube))
    }
}
