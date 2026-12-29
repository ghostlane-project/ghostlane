package org.olcbox.app.data.model

/** A character that turns the text around it, or says which way it runs, and draws nothing. */
internal fun isDirectionMark(c: Char): Boolean = c.code.let {
    it in 0x202A..0x202E || it in 0x2066..0x2069 || it == 0x200E || it == 0x200F || it == 0x061C || it == 0xFEFF
}

/**
 * A name or a notice from a list as it is stored: without direction characters,
 * and with a space for every control character and line break, so that it
 * cannot draw a line of its own in a row, a notification or a log.
 */
internal fun plainText(text: String): String {
    fun odd(c: Char) = isDirectionMark(c) || c.isISOControl() || c.code == 0x2028 || c.code == 0x2029
    if (text.none(::odd)) return text
    return buildString(text.length) {
        for (c in text) if (!isDirectionMark(c)) append(if (odd(c)) ' ' else c)
    }
}
