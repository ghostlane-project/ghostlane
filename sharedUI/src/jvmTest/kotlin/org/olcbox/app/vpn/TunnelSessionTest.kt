package org.olcbox.app.vpn

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// The rule the Android service executes: inside a session nothing closes the
// interface, because closing it is the moment traffic goes around the VPN.
class TunnelSessionTest {
    private val all = TunSpec("all", emptySet(), emptySet())

    @Test
    fun everyRestartInsideATunSessionRunsBehindTheInterface() {
        for ((migration, restart) in listOf(true to false, false to true, true to true)) {
            assertTrue(
                TunnelSession.runsBehindTunnel(tunMode = true, interfaceHeld = true, isMigration = migration, isRestart = restart)
            )
        }
    }

    @Test
    fun aFirstStartAProxySessionAndAStartWithNoInterfaceDoNot() {
        assertFalse(TunnelSession.runsBehindTunnel(tunMode = true, interfaceHeld = true, isMigration = false, isRestart = false))
        assertFalse(TunnelSession.runsBehindTunnel(tunMode = false, interfaceHeld = true, isMigration = true, isRestart = true))
        assertFalse(TunnelSession.runsBehindTunnel(tunMode = true, interfaceHeld = false, isMigration = true, isRestart = true))
    }

    // Picking another server while the first connect is still being verified is
    // not a restart inside a session: nothing has carried traffic yet.
    @Test
    fun theHoldBeginsAtTheFirstVerifiedConnection() {
        assertFalse(TunnelSession.holdsInterface(interfaceUp = true, verified = false, startedBySystem = false))
        assertTrue(TunnelSession.holdsInterface(interfaceUp = true, verified = true, startedBySystem = false))
        assertFalse(TunnelSession.holdsInterface(interfaceUp = false, verified = true, startedBySystem = true))
    }

    // Connect tapped with no network, then the network arrives: the callback
    // starts it "as a migration", and it is still the first connect.
    @Test
    fun aSessionThatWasNeverVerifiedHasNothingToMigrate() {
        assertFalse(TunnelSession.migrates(isMigration = true, tunMode = true, verified = false, startedBySystem = false))
        assertTrue(TunnelSession.migrates(isMigration = true, tunMode = true, verified = true, startedBySystem = false))
        assertTrue(TunnelSession.migrates(isMigration = true, tunMode = true, verified = false, startedBySystem = true))
        assertTrue(TunnelSession.migrates(isMigration = true, tunMode = false, verified = false, startedBySystem = false))
        assertFalse(TunnelSession.migrates(isMigration = false, tunMode = true, verified = true, startedBySystem = true))
    }

    @Test
    fun aStartByAndroidIsASessionFromItsFirstSecond() {
        assertTrue(TunnelSession.holdsInterface(interfaceUp = true, verified = false, startedBySystem = true))
    }

    @Test
    fun theInterfaceIsReplacedOnlyWhenWhatItWasBuiltWithChanged() {
        assertFalse(TunnelSession.needsHandover(held = all, wanted = all))
        assertFalse(TunnelSession.needsHandover(held = null, wanted = all))
        assertTrue(TunnelSession.needsHandover(all, all.copy(splitMode = "bypass", bypassApps = setOf("a.b"))))
        assertTrue(TunnelSession.needsHandover(all.copy(bypassApps = setOf("a.b")), all.copy(bypassApps = setOf("a.c"))))
    }

    @Test
    fun onlyAFirstConnectOfTheUsersMayEndInAnErrorWithTheInterfaceClosed() {
        assertTrue(TunnelSession.mayFailOpen(behindTunnel = false, isMigration = false, startedBySystem = false))
        assertFalse(TunnelSession.mayFailOpen(behindTunnel = true, isMigration = false, startedBySystem = false))
        assertFalse(TunnelSession.mayFailOpen(behindTunnel = false, isMigration = true, startedBySystem = false))
        assertFalse(TunnelSession.mayFailOpen(behindTunnel = false, isMigration = false, startedBySystem = true))
    }

    @Test
    fun aFailedConnectEndsTheServiceOnlyWithNothingLeftRunning() {
        // A first connect that failed.
        assertTrue(TunnelSession.endsFailedSession(failed = true, interfaceUp = false, alwaysOn = false))
        // A lost line behind a held interface: reconnecting, or an error with the interface still up.
        assertFalse(TunnelSession.endsFailedSession(failed = false, interfaceUp = true, alwaysOn = false))
        assertFalse(TunnelSession.endsFailedSession(failed = true, interfaceUp = true, alwaysOn = false))
        // Android runs it itself (always-on): the service has to stay.
        assertFalse(TunnelSession.endsFailedSession(failed = true, interfaceUp = false, alwaysOn = true))
        // Revoked or stopped: the status is Disconnected and the stop has its own way out.
        assertFalse(TunnelSession.endsFailedSession(failed = false, interfaceUp = false, alwaysOn = false))
    }

    @Test
    fun aStartGivenAgainAfterTheProcessDiedIsAndroids() {
        assertTrue(TunnelSession.startedBySystem(alwaysOnAction = false, redelivered = true))
        assertTrue(TunnelSession.startedBySystem(alwaysOnAction = true, redelivered = false))
        assertFalse(TunnelSession.startedBySystem(alwaysOnAction = false, redelivered = false))
    }

    @Test
    fun aStartAndroidMadePutsTheInterfaceUpFirst() {
        assertTrue(TunnelSession.raisesInterfaceFirst(tunMode = true, startedBySystem = true, interfaceUp = false))
        // A person's own connect: the line first, so a dead server leaves the network as it was.
        assertFalse(TunnelSession.raisesInterfaceFirst(tunMode = true, startedBySystem = false, interfaceUp = false))
        assertFalse(TunnelSession.raisesInterfaceFirst(tunMode = false, startedBySystem = true, interfaceUp = false))
        assertFalse(TunnelSession.raisesInterfaceFirst(tunMode = true, startedBySystem = true, interfaceUp = true))
        // And up, it is held from then on, verified or not.
        assertTrue(TunnelSession.holdsInterface(interfaceUp = true, verified = false, startedBySystem = true))
    }

    @Test
    fun aMoveBetweenTheCoreAndTun2socksNeedsAnotherInterface() {
        val behindHev = TunSpec("all", emptySet(), emptySet(), mtu = CoreTunnel.HEV_MTU)
        val served = behindHev.copy(mtu = CoreTunnel.MTU)
        assertTrue(TunnelSession.needsHandover(behindHev, served))
        assertTrue(TunnelSession.needsHandover(served, behindHev))
        assertFalse(TunnelSession.needsHandover(served, served))
        assertTrue(behindHev.sameLists(served))
        assertFalse(behindHev.sameLists(served.copy(splitMode = "bypass_selected")))
        assertFalse(behindHev.sameLists(served.copy(bypassApps = setOf("a.example"))))
    }
}
