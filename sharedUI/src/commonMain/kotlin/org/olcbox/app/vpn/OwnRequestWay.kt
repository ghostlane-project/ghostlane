package org.olcbox.app.vpn

import org.olcbox.app.data.repository.SubscriptionFetchProxy

/** How a request the app makes by itself can go now. */
sealed interface OwnRequestWay {
    /** As it is: nothing is connected, or the tunnel carries it by itself. */
    data object Direct : OwnRequestWay

    /** Through the running line's own proxy. */
    data class Through(val proxy: SubscriptionFetchProxy) : OwnRequestWay

    /** A session is up and there is no way through it: the request is not made. */
    data object Closed : OwnRequestWay
}

fun VpnManager.ownRequestWay(): OwnRequestWay =
    ownRequestWay(status.value is VpnStatus.Connected, subscriptionFetchProxy(), tunnelCarriesOwnRequests)

internal fun ownRequestWay(connected: Boolean, proxy: SubscriptionFetchProxy?, tunnelCarries: Boolean): OwnRequestWay = when {
    !connected -> OwnRequestWay.Direct
    proxy != null -> OwnRequestWay.Through(proxy)
    tunnelCarries -> OwnRequestWay.Direct
    else -> OwnRequestWay.Closed
}
