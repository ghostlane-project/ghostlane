package org.olcbox.app.net.services

/**
 * Finds known names in a text somebody wrote: the country in `🇩🇪 Германия #2`, the service in `📹 油管视频`.
 *
 * Only whole words count, and of two names that begin with one word the longer: `New Jersey` says no
 * Jersey. A word is a run of letters of one script, or of digits, so `БезVPN` is two words and
 * `Germany01` says Germany. Chinese is written without spaces: there every sign is a word. Case, accents
 * and the letters an Arabic and a Persian keyboard write differently make no difference.
 */
internal class NameFinder<T>(
    names: Iterable<Pair<String, T>>,
    /** Words that take a name after them back: it is said there, and not meant. */
    private val unsaidAfter: Set<String> = emptySet()
) {
    private class Name<T>(val words: List<String>, val of: T)

    private val byFirstWord: Map<String, List<Name<T>>> = names
        .map { (name, of) -> Name(words(name), of) }
        .filter { it.words.isNotEmpty() }
        .groupBy { it.words.first() }
        .mapValues { (_, all) -> all.sortedByDescending { it.words.size } }

    /** What the names in [text] are of, in the order they stand there. */
    fun allIn(text: String): List<T> {
        val words = words(text)
        val found = ArrayList<T>()
        var at = 0
        while (at < words.size) {
            val name = byFirstWord[words[at]]?.firstOrNull { it.standsAt(at, words) }
            if (name != null && words.getOrNull(at - 1) !in unsaidAfter) found += name.of
            at += name?.words?.size ?: 1
        }
        return found
    }

    /** What [text] is the name of where it says nothing else, or null. */
    fun whole(text: String): T? {
        val words = words(text)
        return byFirstWord[words.firstOrNull()]?.firstOrNull { it.words == words }?.of
    }

    private fun Name<T>.standsAt(at: Int, all: List<String>): Boolean =
        at + words.size <= all.size && words.indices.all { words[it] == all[at + it] }

    companion object {
        /** [text] as its words, each in the one spelling they are compared in. */
        fun words(text: String): List<String> {
            val words = ArrayList<String>()
            val word = StringBuilder()
            var before = BETWEEN
            fun end() {
                if (word.isNotEmpty()) words += word.toString()
                word.clear()
            }
            for (letter in text) {
                val script = scriptOf(letter)
                // An accent written on its own belongs to the letter it stands on.
                if (script == ACCENT) continue
                if (script != before || script == HAN) end()
                if (script != BETWEEN) word.append(plain(letter))
                before = script
            }
            end()
            return words
        }

        private const val BETWEEN = -1
        private const val ACCENT = -2
        private const val DIGIT = -3
        private const val HAN = -4

        /** What a letter is written in. Only whether two are the same matters. */
        private fun scriptOf(letter: Char): Int = when {
            letter.isDigit() -> DIGIT
            // The stroke that makes an Arabic word longer.
            letter == '\u0640' -> ACCENT
            letter.isLetter() -> when (val code = letter.code) {
                in 0x3400..0x9FFF, in 0xF900..0xFAFF -> HAN
                in 0..0x24F, in 0x1E00..0x1EFF -> 0
                in 0x370..0x3FF, in 0x1F00..0x1FFF -> 1
                in 0x400..0x52F -> 2
                in 0x600..0x77F, in 0xFB50..0xFDFF, in 0xFE70..0xFEFF -> 3
                in 0x3040..0x30FF -> 4
                in 0xAC00..0xD7AF -> 5
                else -> 0x100 + (code shr 8)
            }
            letter.category in ACCENTS -> ACCENT
            else -> BETWEEN
        }

        private val ACCENTS =
            setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK)

        private fun plain(letter: Char): Char = letter.lowercaseChar().let { PLAIN[it] ?: it }

        /** Letters people write two ways, by the one they are compared as. */
        private val PLAIN: Map<Char, Char> = buildMap {
            fun same(plain: Char, written: String) = written.forEach { put(it, plain) }
            same('a', "àáâãäåāăą")
            same('c', "çćč")
            same('d', "ďđ")
            same('e', "èéêëēėęě")
            same('g', "ğģ")
            same('i', "ìíîïīįı")
            same('k', "ķ")
            same('l', "ĺļľł")
            same('n', "ñńņň")
            same('o', "òóôõöøōő")
            same('r', "ŕř")
            same('s', "śşšș")
            same('t', "ţťț")
            same('u', "ùúûüūůűų")
            same('y', "ýÿ")
            same('z', "źżž")
            same('α', "ά")
            same('ε', "έ")
            same('η', "ή")
            same('ι', "ίϊΐ")
            same('ο', "ό")
            same('σ', "ς")
            same('υ', "ύϋΰ")
            same('ω', "ώ")
            same('е', "ё")
            same('ا', "أإآٱ")
            same('و', "ؤ")
            same('ه', "ةۀ")
            same('ک', "ك")
            same('ی', "يىئ")
        }
    }
}
