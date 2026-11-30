package org.olcbox.app.ui.features.home

/**
 * The address a list's buttons (its provider's page and support, a seller's
 * button) may hand to the system browser, or null: a web address (`https://` or
 * `http://`, any case) with a host, no credentials, no space or control
 * character. Android and the desktop ask this before they open anything.
 */
fun browsableLink(raw: String): String? {
    val link = raw.trim()
    if (link.isEmpty() || link.any { it.code <= 0x20 || it.code == 0x7f }) return null
    val rest = when {
        link.startsWith("https://", ignoreCase = true) -> link.substring(8)
        link.startsWith("http://", ignoreCase = true) -> link.substring(7)
        else -> return null
    }
    val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }
    if ('@' in authority || authority.isEmpty()) return null
    return link
}
