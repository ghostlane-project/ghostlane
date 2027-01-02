package org.olcbox.app.net

import org.olcbox.app.data.datasource.sellerText
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * What a link has behind `#`, read apart: the server's name, and the line a
 * seller puts under it.
 *
 * The line is how other clients write it, `Name?serverDescription=…`, plain or
 * in base64. Only that key, right after the mark, is taken for one: a name that
 * asks a question stays the name it was.
 */
internal data class ServerName(val name: String, val caption: String?)

/** A list made for another client may name its servers so; [label] is already percent-decoded. */
internal fun serverName(label: String): ServerName {
    val at = captionAt(label)
    if (at == label.length) return ServerName(label, null)
    val said = label.substring(at + CAPTION_MARK.length)
    return ServerName(label.substring(0, at).trim(), captionOf(untilNextKey(said)))
}

/** Where the caption of [label] begins, and the end of it where there is none. */
internal fun captionAt(label: String): Int =
    label.indexOf(CAPTION_MARK, ignoreCase = true).let { if (it < 0) label.length else it }

/**
 * [caption] as a link carries it behind the server's name: the base64 of its
 * UTF-8. One so short that it would be read as the word it is written with
 * ("5G+", which is `NUcr`) is marked for what it is.
 */
@OptIn(ExperimentalEncodingApi::class)
internal fun writtenCaption(caption: String): String {
    val encoded = Base64.Default.encode(caption.encodeToByteArray())
    val mark = if (decodedCaption(encoded) == caption) "" else "base64:"
    return CAPTION_MARK + mark + encoded
}

private const val CAPTION_MARK = "?serverDescription="
private const val CAPTION_MAX = 60
private const val BELL = '\u0007'

/** A stranger's text: no more of it than a caption could ever need is read. */
private const val CAPTION_READ_MAX = 4096

/**
 * [said] up to the next parameter, which is dropped with what follows it. An
 * ampersand with no `key=` after it is one of the words ("Films & games").
 */
private fun untilNextKey(said: String): String {
    val bounded = said.take(CAPTION_READ_MAX)
    var at = bounded.indexOf('&')
    while (at >= 0) {
        var end = at + 1
        while (end < bounded.length && (bounded[end].isLetterOrDigit() || bounded[end] == '_' || bounded[end] == '-')) end++
        if (end > at + 1 && end < bounded.length && bounded[end] == '=') return bounded.substring(0, at)
        at = bounded.indexOf('&', at + 1)
    }
    return bounded
}

private fun captionOf(value: String): String? =
    sellerText(decodedCaption(value) ?: value, CAPTION_MAX)?.takeIf { it.isNotEmpty() }

/** From this length on a plain word does not decode to text by chance. */
private const val SURE_BASE64 = 8

/** How words are written and base64 is not. */
private val PLAIN_WORD = Regex("[A-Z]?[a-z]+")

/**
 * The words of a caption written in base64, or null where [value] is words
 * already: it is base64 only when it decodes to text. A short word may do so by
 * chance ("LTE" to "-1", "WiFi" to "Z!b"), so what a short value decodes to has
 * to be letters and digits. A link's decoding turns `+` into a space, so it is
 * put back.
 */
@OptIn(ExperimentalEncodingApi::class)
private fun decodedCaption(value: String): String? {
    val encoded = value.trim().replace(' ', '+')
    if (encoded.isEmpty()) return null
    val text = runCatching {
        Base64.Default.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
            .decode(encoded)
            .decodeToString(throwOnInvalidSequence = true)
    }.getOrNull() ?: return null
    if (text.any { it.isISOControl() && !it.isWhitespace() && it != BELL }) return null
    val sure = encoded.length >= SURE_BASE64 || encoded.endsWith('=')
    val words = text.all { it.isLetterOrDigit() || it == ' ' || it.code > 127 } && !PLAIN_WORD.matches(encoded)
    return text.takeIf { sure || words }
}
