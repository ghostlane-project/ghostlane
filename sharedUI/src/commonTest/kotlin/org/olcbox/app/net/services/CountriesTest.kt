package org.olcbox.app.net.services

import org.olcbox.app.util.flagOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CountriesTest {
    private val languages = listOf("en", "ru", "fa", "zh")
    private val codes = ('A'..'Z').flatMap { a -> ('A'..'Z').map { b -> "$a$b" } }.filter { flagOf(it).isNotEmpty() && it != "UK" }

    @Test fun everyCountryWithAFlagHasItsNames() {
        assertEquals(258, codes.size)
        for (code in codes) for (language in languages) {
            val name = Countries.name(code, language)
            assertTrue(name.length > 1 && name != code && '-' != name.first(), "$code in $language: $name")
        }
        // A country of one name in one language: two with the same one could not be told apart.
        for (language in languages) assertEquals(codes.size, codes.map { Countries.name(it, language) }.toSet().size, language)
    }

    @Test fun aCountryIsCalledInTheLanguageOfTheApp() {
        assertEquals(listOf("Finland", "Финляндия", "فنلاند", "芬兰"), languages.map { Countries.name("FI", it) })
        assertEquals(listOf("United States", "США", "آمریکا", "美国"), languages.map { Countries.name("US", it) })
        assertEquals(listOf("Hong Kong", "Гонконг", "هنگ‌کنگ", "香港"), languages.map { Countries.name("HK", it) })
        assertEquals("德国", Countries.name("DE", "zh-Hans-CN"))
        assertEquals("Германия", Countries.name("de", "ru_RU"))
        assertEquals("United Kingdom", Countries.name("UK", "en"))
        assertEquals("Germany", Countries.name("DE", "es"))
        for (nothing in listOf("", "QQ", "Germany")) assertEquals(nothing, Countries.name(nothing, "en"))
    }

    @Test fun aCountryOnTheWayIsSaidInItsCase() {
        val russian = mapOf(
            "RU" to "Россию", "FI" to "Финляндию", "NL" to "Нидерланды", "US" to "США", "AE" to "ОАЭ", "KZ" to "Казахстан", "PL" to "Польшу",
            "TR" to "Турцию", "GB" to "Великобританию", "KR" to "Южную Корею", "SA" to "Саудовскую Аравию", "NZ" to "Новую Зеландию",
            "BA" to "Боснию и Герцеговину", "NI" to "Никарагуа", "CK" to "о-ва Кука", "FO" to "Фарерские о-ва", "CN" to "Китай", "AM" to "Армению"
        )
        for ((code, name) in russian) assertEquals(name, Countries.nameThrough(code, "ru-RU"))
        assertEquals("Russia", Countries.nameThrough("RU", "en"))
        assertEquals("RU", Countries.atStart("Россию #2"))
        assertEquals("NE" to "NG", Countries.atStart("Нигер") to Countries.atStart("Нигерию"))
        assertEquals("RU", Countries.atStart("俄罗斯中转"))
        assertEquals(null, Countries.atStart("WARP"))
    }

    @Test fun aSearchKnowsWhatElseACountryIsCalledAndNoOtherCountryByIt() {
        fun names(code: String, language: String = "en") = Countries.namesOf(code, language)
        assertEquals(listOf("Germany", "Германия"), names("de", "ru-RU").take(2))
        assertTrue(names("GB").containsAll(listOf("United Kingdom", "UK", "Britain", "England")), "${names("GB")}")
        assertTrue(names("AE").containsAll(listOf("UAE", "United Arab Emirates")), "${names("AE")}")
        assertTrue(names("US", "ru").containsAll(listOf("США", "USA", "America")), "${names("US", "ru")}")
        assertTrue(names("NL").contains("Holland"), "${names("NL")}")
        // Who looks for Ireland or Georgia is not shown Britain and the United States.
        assertEquals(emptyList(), (names("GB") + names("US")).filter { name -> listOf("Ireland", "Georgia", "Jersey", "Mexico").any { it in name } })
        assertEquals(emptyList(), names("QQ") + names(""))
    }

    /** The other way: what is shown is understood, but for the few names that are more often another word. */
    @Test fun everyNameLeadsBackToItsCountry() {
        val unsaid = codes.flatMap { code -> languages.map { code to it } }
            .filter { (code, language) -> Countries.inName(Countries.name(code, language)) != code }
            .map { (code, language) -> "$code in $language" }
        assertEquals(
            setOf("CZ in fa", "GY in fa", "HT in zh", "JE in en", "JE in ru", "ML in fa", "PE in fa", "RE in en", "TG in ru") +
                languages.flatMap { listOf("EU in $it", "UN in $it") },
            unsaid.toSet()
        )
    }

    @Test fun aServersNameSaysItsCountryInWords() {
        val names = mapOf(
            "Germany" to "DE", "Германия #2" to "DE", "Deutschland" to "DE", "德国01" to "DE", "آلمان" to "DE", "المان ۲" to "DE",
            "GERMANY-01 | Frankfurt" to "DE", "Germany01" to "DE", "🇩🇪 Германия" to "DE",
            "USA" to "US", "США, Нью-Йорк" to "US", "美国节点" to "US", "آمریکا" to "US", "امریکا" to "US", "New Jersey" to "US", "Нью-Джерси" to "US",
            "UK London" to "GB", "Англия" to "GB", "Northern Ireland" to "GB", "انگلستان" to "GB",
            "Holland" to "NL", "Нидерланды | Амстердам" to "NL", "هلند" to "NL", "荷兰" to "NL",
            "Turkey" to "TR", "Türkiye" to "TR", "Turkiye" to "TR", "Чехия" to "CZ", "Czech Republic" to "CZ", "جمهوری چک" to "CZ",
            "South Korea" to "KR", "Корея" to "KR", "North Korea" to "KP", "한국 서버" to "KR", "KOREA" to "KR",
            "Hong Kong SAR" to "HK", "China Hong Kong" to "HK", "中国香港" to "HK", "中国 香港" to "HK", "狮城节点" to "SG", "台灣" to "TW", "中国台湾" to "TW",
            "Österreich" to "AT", "Osterreich" to "AT", "ESPAÑA" to "ES", "España".nfd() to "ES", "Ελλάδα" to "GR", "ΕΛΛΆΔΑ" to "GR", "Україна" to "UA",
            "Papua New Guinea" to "PG", "Guinea-Bissau" to "GW", "Equatorial Guinea" to "GQ", "Guinea" to "GN", "Niger" to "NE", "Nigeria" to "NG",
            "Dominica" to "DM", "Dominican Republic" to "DO", "索马里" to "SO", "印度尼西亚" to "ID", "印度" to "IN",
            "Germany, Deutschland, Германия" to "DE", "China Telecom · Germany" to "DE", "Georgia, US" to "US", "Georgia" to "GE",
            // Where it comes out, and not what is on the way or whom it is for.
            "Germany via Russia" to "DE", "Финляндия через США" to "FI", "آلمان برای ایران" to "DE", "德国 中国优化" to "DE", "#3 NO Norway" to "NO",
            "Молдавия" to "MD", "Объединённые Арабские Эмираты" to "AE"
        )
        for ((name, code) in names) assertEquals(code, Countries.inName(name), name)
    }

    @Test fun whatSaysNoCountryOrTwoGivesNone() {
        val names = listOf(
            "", "Fast one", "Auto", "⚡ Fastest", "Premium #1", "Frankfurt", "Москва", "Europe", "Европа", "Germanyx", "Индианаполис",
            // Codes and flags are read elsewhere.
            "DE", "us-east", "FI Helsinki", "🇫🇮", "join us", "for US",
            // Two, and nobody may guess.
            "Russia → Germany", "Россия - Финляндия", "德国/法国", "China Germany",
            // The way and the people, and no word of where it comes out.
            "Fast via Russia", "Быстрый для РФ", "Для США", "مخصوص ایران", "中国优化", "Best for Iran", "China optimized", "Кроме США",
            // Names with a country's in them, and words that are one.
            "South America", "Южная Америка", "China Mobile", "中国电信", "内蒙古", "印度洋", "上海地区", "Того же сервера", "Reunion", "Jersey",
            "European Union", "United Nations"
        )
        for (name in names) assertNull(Countries.inName(name), name)
    }

    /** As a Mac writes it: the letter and its accent apart. */
    private fun String.nfd() = replace("ñ", "n\u0303")
}
