package org.olcbox.app.ui.features.home.components

import org.olcbox.app.net.TransportGroup
import org.olcbox.app.net.TransportKind
import org.olcbox.app.net.services.Countries
import org.olcbox.app.net.transportKind
import org.olcbox.app.ui.components.kit.transportTag
import org.olcbox.app.ui.features.locations.LocationItem

/**
 * Finding a room on the board by what a person types: a country, a name, a line.
 *
 * The rule is the one a person expects of a short field: every term of the
 * query must begin some word of the row, whatever its case. `de` finds the rows
 * of Germany by their code and not Sweden's, which merely has a `d` inside its
 * name; `de teams` narrows to the rows that also have a word beginning `teams`.
 *
 * ai-generated: the whole file.
 */

/**
 * The words of [text] a query term may begin: lower case, `ё` read as `е`, cut at
 * spaces and at the marks a room's name is made with (`·`, `-`, `|`, `/`, `,`,
 * and brackets).
 */
internal fun searchWords(text: String): List<String> {
    val words = ArrayList<String>()
    val current = StringBuilder()
    fun flush() {
        if (current.isNotEmpty()) words += current.toString()
        current.clear()
    }
    for (char in text) {
        if (char.isWhitespace() || char in WORD_BREAKS) flush() else current.append(char)
    }
    flush()
    return words.map { it.lowercase().replace('ё', 'е') }
}

private const val WORD_BREAKS = "·-|/,()"

/** Whether every term of [query] begins one of [words]; a blank query matches every row. */
internal fun matchesQuery(query: String, words: List<String>): Boolean {
    val terms = searchWords(query)
    return terms.all { term -> words.any { it.startsWith(term) } }
}

/**
 * The words a row answers to: its country (the code, and the names of it in the
 * app's language and in English), the words of its name, its protocol, the
 * carrier or line it shows, and its server list's title.
 */
internal fun LocationItem.searchableWords(languageTag: String, words: ListWords = ListWords()): List<String> {
    val name = locationDisplayParts(this).second
    val code = TransportGroup.leadingCodeOf(name)
    val config = config
    return buildList {
        addAll(searchWords(name))
        if (code != null) {
            add(code.lowercase())
            Countries.namesOf(code, languageTag).forEach { addAll(searchWords(it)) }
        }
        if (config != null) {
            addAll(searchWords(config.transportKind().label()))
            transportTag(config)?.let { addAll(searchWords(it)) }
            if (config.transportKind() == TransportKind.Olcrtc) addAll(searchWords(config.providerName()))
        }
        addAll(searchWords(subscriptionTitle(words)))
    }
}
