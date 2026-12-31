package org.olcbox.app.vpn.desktop.engine

import kotlinx.coroutines.runBlocking
import org.olcbox.app.vpn.desktop.engine.host.HostEndReason
import org.olcbox.app.vpn.desktop.engine.host.HostEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a session knows of the tunnel its engine serves, run after run of the engine. */
class EngineTunnelTest {
    private val tunnel = EngineTunnel("Ghostlane-Tun")

    private fun taken(yes: Boolean, name: String = "Ghostlane-Tun") = HostEvent.Tunnel(name, yes)

    @Test
    fun theRunThatIsHeardSaysWhetherTheInterfaceIsItsOwn() = runBlocking {
        val say = tunnel.newRun()
        assertFalse(tunnel.taken)
        say(taken(true, "Another"))
        assertFalse(tunnel.taken, "another interface's event")
        say(taken(true))
        assertTrue(tunnel.taken)
        assertTrue(tunnel.awaitTaken(1_000))
        say(taken(false))
        assertFalse(tunnel.taken, "the engine lost it")
    }

    @Test
    fun aNewRunStartsWithNothingTakenAndTheOldOneIsNoLongerHeard() {
        val first = tunnel.newRun()
        first(taken(true))
        val second = tunnel.newRun()
        assertFalse(tunnel.taken, "the next server's engine has not said it yet")
        first(taken(true))
        assertFalse(tunnel.taken, "a late line of the engine before")
        second(taken(true))
        first(HostEvent.Ended(HostEndReason.StdinClosed, null, null))
        assertTrue(tunnel.taken, "the end of the engine before takes nothing from this one")
    }

    @Test
    fun aRunThatEndedIsNotWaitedForAndALostInterfaceIsNotBelieved() = runBlocking {
        val say = tunnel.newRun()
        say(taken(true))
        tunnel.lost()
        assertFalse(tunnel.taken)
        say(HostEvent.Ended(HostEndReason.Failed, null, "gone"))
        val began = System.nanoTime()
        assertFalse(tunnel.awaitTaken(60_000))
        assertTrue(System.nanoTime() - began < 10_000_000_000L, "the end is the answer, not the wait")
    }

    @Test
    fun anInterfaceThatGoesIsToldOnceAndNotWhenItsMakerTookItDown() {
        var lost = 0
        val tunnel = EngineTunnel("Ghostlane-Tun", onLost = { lost++ })
        val first = tunnel.newRun()
        first(taken(false))
        assertEquals(0, lost, "it never had it")
        first(taken(true))
        first(taken(false))
        first(taken(false))
        assertEquals(1, lost)
        first(taken(true))
        tunnel.lost()
        first(taken(false))
        assertEquals(1, lost, "taken down by us")
        first(taken(true))
        tunnel.newRun()
        first(taken(false))
        assertEquals(1, lost, "the engine before is on its way out")
    }
}
