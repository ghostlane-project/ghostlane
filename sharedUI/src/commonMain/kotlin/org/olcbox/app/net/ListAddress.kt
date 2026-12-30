package org.olcbox.app.net

import org.olcbox.app.data.datasource.sellerLink

/**
 * A list's address as a person brought it: [address] is what is asked and
 * stored, [spare] the address asked when that one does not answer.
 *
 * A provider writes the spare behind `#`, as
 * `https://sub.example.com/abc#Name?fallback-url=<percent-encoded address>`.
 * That part is never sent and never stored. A `#` that holds none of those
 * words is a name, and the address stays as it was written.
 */
internal data class ListAddress(val address: String, val spare: String? = null) {
    companion object {
        /** The words behind `#` that are a client's own business. All but the first are not read. */
        private val WORDS = setOf("fallback-url", "insecure", "host", "resolve-address")

        fun of(text: String): ListAddress {
            val web = text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)
            if (!web || '\n' in text) return ListAddress(text)
            val words = text.substringAfter('#', "").substringAfter('?', "")
                .split('&')
                .map { it.substringBefore('=').lowercase() to it.substringAfter('=', "") }
                .filter { it.first in WORDS }
            if (words.isEmpty()) return ListAddress(text)
            val address = text.substringBefore('#')
            val spare = words.firstOrNull { it.first == "fallback-url" }
                ?.let { sellerLink(percentDecode(it.second).substringBefore('#')) }
                ?.takeIf { it != address }
            return ListAddress(address, spare)
        }
    }
}
