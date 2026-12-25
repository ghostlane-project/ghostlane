package org.olcbox.app.vpn

/**
 * How LAN sharing is doing. A state and not a sentence, so that the screen can
 * say it in the person's language; why it failed goes to the log.
 */
sealed interface LanHealth {
    data object Checking : LanHealth

    /** Carrying traffic; [exit] is where it comes out. */
    data class Healthy(val exit: String) : LanHealth

    /** It was working, then its check through the VPN failed. */
    data object Stopped : LanHealth

    /** It could not be started. */
    data object Unavailable : LanHealth
}
