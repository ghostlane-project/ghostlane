package org.olcbox.app.vpn

/**
 * Whether the link in the intent an activity was created with is new. The same
 * intent comes back when the system builds the screen again (after a restart of
 * the process, or from Recents), and its link was answered the first time.
 */
object LaunchLink {
    fun isFresh(restored: Boolean, fromRecents: Boolean): Boolean = !restored && !fromRecents
}
