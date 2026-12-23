package org.olcbox.app.net

private const val HEX = "0123456789ABCDEF"

/** [s] with every byte but a letter, a digit and `-._~` escaped, as UTF-8. */
internal fun percentEncode(s: String): String = buildString {
    for (b in s.encodeToByteArray()) {
        val c = b.toInt() and 0xff
        val ch = c.toChar()
        if (c < 128 && (ch.isLetterOrDigit() || ch in "-._~")) append(ch)
        else append('%').append(HEX[c shr 4]).append(HEX[c and 0xf])
    }
}

/**
 * Percent-decoding that leaves a stray `%` alone: a list URL pasted raw into a
 * fragment is still a list URL, not a decoding error. A `+` is a plus here, as
 * it is everywhere but in a query: a password may hold one.
 */
internal fun percentDecode(s: String): String {
    val out = ArrayList<Byte>(s.length)
    var plain = 0
    var i = 0
    fun flush(end: Int) {
        if (end > plain) for (b in s.substring(plain, end).encodeToByteArray()) out.add(b)
    }
    while (i < s.length) {
        if (s[i] == '%' && i + 2 < s.length) {
            val hi = s[i + 1].digitToIntOrNull(16)
            val lo = s[i + 2].digitToIntOrNull(16)
            if (hi != null && lo != null) {
                flush(i)
                out.add(((hi shl 4) or lo).toByte())
                i += 3
                plain = i
                continue
            }
        }
        i++
    }
    flush(s.length)
    return out.toByteArray().decodeToString()
}
