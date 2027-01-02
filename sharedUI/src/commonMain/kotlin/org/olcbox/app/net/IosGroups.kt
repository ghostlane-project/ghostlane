package org.olcbox.app.net

import org.olcbox.app.data.model.ListGroupsLimits
import org.olcbox.app.net.core.CoreInbound
import org.olcbox.app.net.core.GroupsLaunch
import org.olcbox.app.net.core.GroupsSession
import org.olcbox.app.net.core.ProgramSupport

/** core.json of a session that goes by its list's rules, or by the person's services, on the iPhone. */
object IosGroups {
    /**
     * The core serves the tun, and [login] is asked of the port beside it, as for a line. No program
     * is named: the phone does not say whose a connection is. The resolvers are the placeholders the
     * extension writes the network's own into (`DirectResolver.substitute`), and no server's name is
     * pinned: the core asks for each as it dials. Throws IllegalArgumentException where the core has
     * nothing to choose between. [lists] are those of the region [routing] names, by services.
     */
    fun session(
        launch: GroupsLaunch, routing: Routing, login: SocksLogin, verboseLogs: Boolean, lists: XrayGeodata.Lists? = null
    ): GroupsSession {
        val input = launch.input(routing, DirectDns.Placeholder, ProgramSupport.NONE, ListGroupsLimits.IPHONE_MEMBERS, lists)
        val plan = CoreInbound.Plan(CoreInbound.System(XrayConfig.XRAY_SOCKS_PORT, login))
        return CoreInbound.groups(input, plan, verboseLogs)
    }
}
