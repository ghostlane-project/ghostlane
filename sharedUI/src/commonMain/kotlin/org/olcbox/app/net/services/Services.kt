package org.olcbox.app.net.services

// Stands in for the catalogue that is written beside this: the same names, a few entries.

enum class ServicePart { World, Russia, Iran, China }

class Service(
    val id: String,
    val names: Map<String, String>,
    val part: ServicePart,
    val sites: List<String>,
    val ranges: List<String> = emptyList()
) {
    fun name(language: String): String = names[language] ?: names.getValue("en")
}

object Services {
    val all: List<Service> = listOf(
        Service("youtube", mapOf("en" to "YouTube"), ServicePart.World, listOf("youtube.com", "googlevideo.com", "ytimg.com", "youtu.be")),
        Service("telegram", mapOf("en" to "Telegram"), ServicePart.World, listOf("telegram.org", "t.me"), listOf("149.154.160.0/20", "91.108.4.0/22")),
        Service("claude", mapOf("en" to "Claude"), ServicePart.World, listOf("claude.ai", "anthropic.com")),
        Service("netflix", mapOf("en" to "Netflix"), ServicePart.World, listOf("netflix.com", "nflxvideo.net")),
        Service("gemini", mapOf("en" to "Gemini"), ServicePart.World, listOf("gemini.google.com")),
        Service("google", mapOf("en" to "Google"), ServicePart.World, listOf("google.com", "gstatic.com"))
    )

    fun of(id: String): Service? = all.firstOrNull { it.id == id }

    fun ofSite(site: String): Service? {
        var name = site
        while (name.isNotEmpty()) {
            all.firstOrNull { name in it.sites }?.let { return it }
            name = name.substringAfter('.', "")
        }
        return null
    }
}

object Countries {
    private val names = mapOf(
        "FI" to mapOf("en" to "Finland", "ru" to "Финляндия"), "DE" to mapOf("en" to "Germany", "ru" to "Германия"),
        "NL" to mapOf("en" to "Netherlands", "ru" to "Нидерланды"), "SE" to mapOf("en" to "Sweden", "ru" to "Швеция"),
        "US" to mapOf("en" to "United States", "ru" to "США"), "PL" to mapOf("en" to "Poland", "ru" to "Польша"),
        "FR" to mapOf("en" to "France", "ru" to "Франция"), "GB" to mapOf("en" to "United Kingdom", "ru" to "Великобритания"),
        "ES" to mapOf("en" to "Spain", "ru" to "Испания"), "CA" to mapOf("en" to "Canada", "ru" to "Канада"), "RU" to mapOf("en" to "Russia", "ru" to "Россия")
    )

    fun name(code: String, language: String): String = names[code]?.let { it[language] ?: it["en"] } ?: code

    fun inName(text: String): String? =
        names.entries.filter { (_, of) -> of.values.any { it in text } }.map { it.key }.distinct().singleOrNull()
}
