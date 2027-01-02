package org.olcbox.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.olcbox.app.data.datasource.LocationsDataSourceImpl
import org.olcbox.app.data.datasource.LocationsRepositoryImpl
import org.olcbox.app.data.model.LocationBundleV4
import org.olcbox.app.data.model.LocationConfig
import org.olcbox.app.data.model.LocationEntry
import org.olcbox.app.data.model.Routed
import org.olcbox.app.data.model.ServiceRoutes
import org.olcbox.app.data.model.ServiceWay
import org.olcbox.app.data.model.SubscriptionSettings
import org.olcbox.app.net.LocationKind
import org.olcbox.app.net.core.groupsLaunch
import org.olcbox.app.rustcore.RustCoreEngine
import org.olcbox.app.vpn.service.OlcboxVpnState
import org.olcbox.app.vpn.service.RustCore

/**
 * Services by country, carried by the app's own service. A meeting room is picked, which they have no use
 * for, and there are servers of two countries, each with a far end of its own in this process (RustLineE2eKit):
 * which of them answers for 192.0.2.1 (TEST-NET-1, reachable nowhere) says what country it went through.
 *
 * At first that is the country of everything with no way of its own, for another app's request through the
 * tun and for what the app itself asks at the core's port. Then the address is given the other country, as
 * the screen gives a site one: in the same session the other app's next request goes there, and the app's
 * own questions go on by everything else's, whatever they ask for.
 */
@RunWith(AndroidJUnit4::class)
class RustServicesE2ETest {
    private val e2e = RustE2eService(InstrumentationRegistry.getInstrumentation())
    private val store = LocationsDataSourceImpl(e2e.context)

    @Before
    fun clean() {
        RustCore.testConfig = null
        RustCoreEngine.testCarrier = null
    }

    @After
    fun forget(): Unit = runBlocking { store.saveLocationBundle(LocationBundleV4()) }

    /** Where the app's own questions go (`CoreInbound.System`): by the way of everything else. */
    private fun ownCountry(): String =
        SocksFetch.get(e2e.corePort(), e2e.user, e2e.pass, "192.0.2.1", 80, until = END).substringAfterLast("\r\n\r\n")

    @Test
    fun aSiteGoesThroughItsCountryAndMovesToAnotherInTheSameSession() {
        val password = "e2e-services-${System.nanoTime()}"
        val here = e2e.ownAddress()
        val finland = FarEnd(ShadowsocksFar(password), "finland$END", at = here)
        val netherlands = FarEnd(ShadowsocksFar(password), "netherlands$END", at = here)
        fun server(name: String, far: FarEnd) = LocationEntry.from(
            name, LocationConfig(name = name, kind = LocationKind.Shadowsocks, rawLink = "ss://aes-128-gcm:$password@${here.hostAddress}:${far.port}#e2e")
        )
        val room = LocationConfig(name = "e2e room", kind = LocationKind.Olcrtc, id = "no-such-room", key = "0".repeat(64))
        val services = ServiceRoutes(on = true, rest = ServiceWay.Country("FI").key)
        finland.use {
            netherlands.use {
                e2e.consent()
                runBlocking {
                    store.saveLocationBundle(
                        LocationBundleV4(
                            activeLocationId = "room",
                            locations = listOf(server("FI Helsinki", finland), server("NL Amsterdam", netherlands), LocationEntry.from("room", room)),
                            settings = SubscriptionSettings(services = services),
                        )
                    )
                }
                try {
                    e2e.start()
                    e2e.awaitConnected("the services") { "${finland.report()}; ${netherlands.report()}" }
                    val control = checkNotNull(OlcboxVpnState.groupsControl.value) { "a session by one server: ${e2e.logSinceStart().takeLast(20)}" }
                    assertTrue("the session goes by the services", control.byServices)
                    assertEquals("finland$END", ownCountry())
                    val started = e2e.corePort()
                    assertTrue(
                        "another app's request came through the tun and Finland; ${finland.report()}",
                        RustE2eDevice.shellFetch(RustE2eDevice.UNREACHABLE, 80, "/services", "finland$END", tries = 3)
                    )
                    assertEquals("nothing went through the Netherlands: ${netherlands.report()}", 0, netherlands.served.get())

                    val moved = runBlocking {
                        val repository = LocationsRepositoryImpl(store)
                        repository.changeSubscriptionSettings { it.copy(services = services.with(Routed.Site("192.0.2.1"), ServiceWay.Country("NL"))) }
                        control.take(checkNotNull(repository.groupsLaunch(repository.getBundle())))
                    }
                    assertTrue("the running session took the change: ${e2e.logSinceStart().takeLast(20)}", moved)
                    val before = finland.served.get()
                    assertTrue(
                        "another app's request comes through the Netherlands now; ${netherlands.report()}; ${e2e.logSinceStart().takeLast(20)}",
                        RustE2eDevice.shellFetch(RustE2eDevice.UNREACHABLE, 80, "/moved", "netherlands$END", tries = 3)
                    )
                    assertEquals("and none of it through Finland", before, finland.served.get())
                    assertEquals("the app's own question goes where everything else goes", "finland$END", ownCountry())
                    assertEquals("in the same session", started, e2e.corePort())
                    e2e.say("RESULT services by country: an address through Finland, then through the Netherlands; ${finland.report()}; ${netherlands.report()}")
                } finally {
                    e2e.stop()
                }
            }
        }
    }

    private companion object {
        /** The end of a far end's page. */
        const val END = "-page"
    }
}
