package org.olcbox.app.net.services

/**
 * What the countries are called in the app's four languages, and which of them a text says.
 *
 * The names are Unicode's, with what people and the countries themselves say beside them: [COUNTRY_TABLE],
 * which `scripts/services` makes.
 */
object Countries {
    private val LANGUAGES = listOf("en", "ru", "fa", "zh")

    /** A name with a minus is shown and not looked for. */
    private const val UNSAID = '-'

    /** The cells of the table by their code; "" for what is no country. */
    private val table: Map<String, List<String>> by lazy {
        COUNTRY_TABLE.trim('\n').lines().associate { line -> line.split('|').let { it.first() to it.drop(1) } }
    }

    /** What follows one of these is on the way, or whom a server is for, and not where it comes out. */
    private val NOT_THERE = setOf("via", "through", "for", "not", "except", "через", "для", "не", "без", "кроме", "برای", "مخصوص")

    private val finder: NameFinder<String> by lazy {
        NameFinder(
            table.flatMap { (code, names) -> names.filterNot { it.startsWith(UNSAID) }.map { it to code } },
            unsaidAfter = NOT_THERE
        )
    }

    /**
     * The name of the country [code] in [language], a tag such as `ru` or `zh-Hans`: in English where the
     * app does not speak the language, and [code] itself where it is no country's.
     */
    fun name(code: String, language: String): String {
        val country = code.uppercase().let { if (it == "UK") "GB" else it }
        val names = table[country]?.takeIf { country.isNotEmpty() } ?: return code
        return names[LANGUAGES.indexOf(language.baseLanguage()).coerceAtLeast(0)].removePrefix("$UNSAID")
    }

    /**
     * [name] as it stands after "through": Russian puts it in another case, `Россию` of `Россия`, and the
     * other languages of the app leave it as it is.
     */
    fun nameThrough(code: String, language: String): String =
        name(code, language).let { if (language.baseLanguage() == "ru") throughInRussian(it) else it }

    /** Every name a country may be said by, and in Russian as it stands after "through"; the longest first. */
    private val openings: List<Pair<String, String>> by lazy {
        table.filterKeys { it.isNotEmpty() }
            .flatMap { (code, names) -> names.filterNot { it.startsWith(UNSAID) }.map { it to code } + (nameThrough(code, "ru") to code) }
            .sortedByDescending { it.first.length }
    }

    /** The country whose name [text] opens with, whatever follows it: of `Россию 🇩🇪` and of `Russia | fast`. */
    fun atStart(text: String): String? = openings.firstOrNull { (name, _) ->
        // Chinese is written without spaces, so what follows may be a letter there.
        text.startsWith(name, ignoreCase = true) && (name.last() >= '\u3400' || text.getOrNull(name.length)?.isLetter() != true)
    }?.second

    private fun throughInRussian(name: String): String {
        // Islands are many, and what follows them is whose they are.
        if (name.startsWith(ISLANDS)) return name
        return name.split(' ').joinToString(" ") { word ->
            when {
                word.endsWith("ая") -> word.dropLast(2) + "ую"
                word.endsWith("я") -> word.dropLast(1) + "ю"
                // `Никарагуа` and `Самоа` are not declined.
                word.endsWith("а") && word != ISLANDS && word.dropLast(1).lastOrNull() !in setOf('у', 'о') -> word.dropLast(1) + "у"
                else -> word
            }
        }
    }

    private const val ISLANDS = "о-ва"

    /** Whether two capital letters are a country's; `UK` is taken for one, as people write it. */
    fun isCode(code: String): Boolean = code == "UK" || code.isNotEmpty() && code in table

    /**
     * What somebody may type who looks for [code]: its name in [language] and in English, and what else it is
     * called. Without the names that have another country's in them, as Northern Ireland has. Empty for no country.
     */
    fun namesOf(code: String, language: String): List<String> {
        val other = otherNames[code.uppercase()] ?: return emptyList()
        return listOf(name(code, "en"), name(code, language)) + other
    }

    private val otherNames: Map<String, List<String>> by lazy {
        val countries = table.filterKeys { it.isNotEmpty() }
        val whose = countries.flatMap { (code, names) -> names.map { it.removePrefix("$UNSAID").lowercase() to code } }.toMap()
        countries.mapValues { (code, names) ->
            names.drop(LANGUAGES.size).filter { name ->
                !name.startsWith(UNSAID) && name.split(' ', '-').all { word -> (whose[word.lowercase()] ?: code) == code }
            }
        }
    }

    /**
     * The one country [text] says in words, as its two letters: `DE` of `Германия #2`, `Deutschland` and
     * `Germany via Russia`. Null where it says none, and where it says two: whoever asks must not guess
     * between them. Codes and flags are not words.
     */
    fun inName(text: String): String? = finder.allIn(text).filter { it.isNotEmpty() }.distinct().singleOrNull()
}
