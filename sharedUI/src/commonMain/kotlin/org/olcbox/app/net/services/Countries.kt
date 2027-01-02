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
     * The one country [text] says in words, as its two letters: `DE` of `Германия #2`, `Deutschland` and
     * `Germany via Russia`. Null where it says none, and where it says two: whoever asks must not guess
     * between them. Codes and flags are not words.
     */
    fun inName(text: String): String? = finder.allIn(text).filter { it.isNotEmpty() }.distinct().singleOrNull()
}
