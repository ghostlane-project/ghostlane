package org.olcbox.app.vpn.rooms

/**
 * The `server-key` of an `olcrtc://` link: the server's public key, 64 hex digits.
 * With it the core takes only the holder of that key for the server.
 *
 * A link writes it where an app of an earlier release reads past it, in the `%`
 * part behind the key: `#<key>%server-key=<64 hex>$<name>`. It is also read from
 * the transport's options, in either form (`<server-key=…>`, `&server-key=…`).
 *
 * A value that is not a key is kept as written: the core refuses it, rather than
 * the app connecting to whoever answers.
 */
object OlcrtcServerKey {
    const val NAME = "server-key"

    /** From the text after a link's `#`: the key, `%` parts, then `$` and the name. */
    fun afterKey(text: String): String? =
        text.substringBefore('$').split('%').drop(1).firstNotNullOfOrNull { option(it) }

    /** The value of a `server-key=value` option, null when [part] is another. */
    fun option(part: String): String? {
        val separator = part.indexOf('=')
        if (separator <= 0 || !part.substring(0, separator).trim().equals(NAME, ignoreCase = true)) return null
        return part.substring(separator + 1).trim().ifEmpty { null }
    }

    /** What follows the key in a link that names [serverKey]; empty without one. */
    fun suffix(serverKey: String): String = if (serverKey.isBlank()) "" else "%$NAME=${serverKey.trim()}"
}
