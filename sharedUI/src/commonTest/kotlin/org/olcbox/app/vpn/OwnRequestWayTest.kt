package org.olcbox.app.vpn

import org.olcbox.app.data.repository.SubscriptionFetchProxy
import kotlin.test.Test
import kotlin.test.assertEquals

/** How the app's own requests may travel while a session is up. */
class OwnRequestWayTest {
    private val proxy = SubscriptionFetchProxy("127.0.0.1", 1080)

    @Test
    fun throughTheLineWhileConnectedAndNotAtAllWithoutAWay() {
        assertEquals(OwnRequestWay.Direct, ownRequestWay(connected = false, proxy = null, tunnelCarries = false))
        assertEquals(OwnRequestWay.Through(proxy), ownRequestWay(connected = true, proxy = proxy, tunnelCarries = false))
        assertEquals(OwnRequestWay.Closed, ownRequestWay(connected = true, proxy = null, tunnelCarries = false))
        assertEquals(OwnRequestWay.Direct, ownRequestWay(connected = true, proxy = null, tunnelCarries = true))
    }
}
