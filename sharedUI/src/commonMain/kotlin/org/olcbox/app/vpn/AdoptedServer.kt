package org.olcbox.app.vpn

/**
 * The server to select when a tunnel is found running that the app did not
 * start itself: the one its files were written for, when another has been
 * selected since. Null when the selection stands.
 */
fun adoptedServerId(startedId: String?, selectedId: String?, knownIds: Set<String>): String? =
    startedId?.takeIf { it != selectedId && it in knownIds }
