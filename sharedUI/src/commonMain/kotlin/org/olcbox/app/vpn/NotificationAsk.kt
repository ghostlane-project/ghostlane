package org.olcbox.app.vpn

/**
 * When Android's permission to notify is asked for: once, after a first Connect,
 * so the person has seen what it is for. Never at the first start, never on a
 * television (it has no shade), and never in the way of the connection.
 */
object NotificationAsk {
    /** Android 13, where notifications became a permission. */
    const val FIRST_SDK = 33

    fun due(sdk: Int, granted: Boolean, television: Boolean, asked: Boolean): Boolean =
        sdk >= FIRST_SDK && !granted && !television && !asked
}
