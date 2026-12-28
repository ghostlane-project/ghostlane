package org.olcbox.app.vpn.desktop.engine.host

import org.olcbox.app.net.DirectDns
import org.olcbox.app.net.RoutingDefaults
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Who a relay line's core asks for the names on the way to the relay. Inside a
 * tunnel the system's resolver is the tunnel's own, which the relay is for.
 */
class HostRelayResolversTest {
    private val own = DirectDns.Servers(listOf("192.0.2.53", "fe80::1%en0"))

    @Test fun aLineInATunnelOrBoundToAnInterfaceNamesThem() {
        assertEquals(listOf("192.0.2.53") + RoutingDefaults.PUBLIC_DNS, HostSession.relayResolvers(own, bind = null))
        assertEquals(listOf("192.0.2.53") + RoutingDefaults.PUBLIC_DNS, HostSession.relayResolvers(own, bind = "eth0"))
        assertEquals(RoutingDefaults.PUBLIC_DNS, HostSession.relayResolvers(null, bind = "eth0"))
    }

    @Test fun aSystemProxysLineLeavesThemToTheSystem() {
        assertEquals(emptyList(), HostSession.relayResolvers(null, bind = null))
    }
}
