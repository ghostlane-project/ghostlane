package org.olcbox.app.ui.components.marks

import androidx.compose.ui.graphics.Color
import org.olcbox.app.net.RoutingRule
import org.olcbox.app.net.services.Services
import org.olcbox.app.util.flagOf

/** The mark of everything that has a name here: a service, a site, a country, a group of a list. */
object Marks {
    /** What no rule takes. */
    val Rest: Mark = Mark.Drawn(Drawing.Globe)

    /** Whichever server is fastest. */
    val Fastest: Mark = Mark.Drawn(Drawing.Bolt)

    /** The mark of the service with this id; of one that this build does not know, its first letter. */
    fun ofService(id: String): Mark = SERVICE_MARKS[id] ?: letterOf(id)

    /**
     * The mark of the service [site] is of, else a letter on one of six grounds. The letter and the
     * ground are of the name somebody took (`example.com` of `cdn.example.com`), so they are one and
     * the same for every name of a site.
     */
    fun ofSite(site: String): Mark {
        Services.ofSite(site)?.let { return ofService(it.id) }
        return when (val rule = RoutingRule.parse(site)) {
            is RoutingRule.Cidr -> Mark.Letters("IP", listOf(groundFor(rule.text)))
            is RoutingRule.Domain -> letterOf(takenName(rule.name))
            null -> letterOf(site)
        }
    }

    /** The flag of a country, by its two letters; the letters where there is none to draw. */
    fun ofCountry(code: String): Mark =
        flagOf(code).takeIf { it.isNotEmpty() }?.let(Mark::Picture) ?: Mark.Letters(code.uppercase().take(2), listOf(groundFor(code)))

    /**
     * The mark of a group of a list, and the group's name without the picture it opened with.
     *
     * Whoever made the list named it as they liked, so the most telling part of the name decides: a service
     * it says, a kind of sites (games, advertising, the rest), a country, what the group does (the fastest,
     * a choice), the picture it opened with, and where there is nothing of these its first letter.
     */
    fun ofGroup(name: String): NamedMark {
        val group = GroupName.of(name)
        val mark = Services.inName(group.words)?.let { ofService(it.id) }
            ?: group.sites?.let { Mark.Drawn(it) }
            ?: group.flag?.let { Mark.Picture(it) }
            ?: group.way?.let { Mark.Drawn(it) }
            ?: group.picture?.let { Mark.Picture(it) }
            ?: letterOf(group.words)
        return NamedMark(mark, group.words)
    }

    /** The first letter of [name], on a ground that is always the same for it. */
    private fun letterOf(name: String): Mark =
        Mark.Letters(name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?", listOf(groundFor(name)))

    private fun groundFor(name: String): Color {
        val sum = name.fold(7) { all, letter -> all * 31 + letter.code }
        return GROUNDS[sum.mod(GROUNDS.size)]
    }

    /** `example.co.uk` of `cdn.example.co.uk`: the name somebody took, under what is given out to all. */
    private fun takenName(name: String): String {
        val labels = name.split('.').filter { it.isNotEmpty() }
        val shared = if (labels.size > 2 && labels.last().length == 2 && labels[labels.size - 2] in GIVEN_OUT) 2 else 1
        return labels.takeLast(shared + 1).joinToString(".")
    }

    /** What stands under a country's two letters and is nobody's own. */
    private val GIVEN_OUT = setOf("ac", "co", "com", "edu", "go", "gov", "ltd", "mil", "msk", "ne", "net", "or", "org", "sch", "spb")

    /** Calm grounds, for what has no colour of its own. */
    private val GROUNDS =
        listOf(0xFF4A5379, 0xFF2F6F8F, 0xFF7A4F8F, 0xFF8F5A3A, 0xFF3F7A55, 0xFF8A4560).map { Color(it) }
}

/** A mark with the name that stands beside it. */
data class NamedMark(val mark: Mark, val name: String)

private const val BLACK = 0xFF101114
private const val PAPER = 0xFFF4F3EF

private fun brand(path: String, vararg ground: Long, ink: Color = Color.White, isWide: Boolean = false): Mark =
    Mark.Brand(path, ground.map { Color(it) }, ink, isWide)

private fun letters(text: String, vararg ground: Long, ink: Color = Color.White): Mark =
    Mark.Letters(text, ground.map { Color(it) }, ink)

/**
 * The mark of every service, by its id.
 *
 * The marks are those Simple Icons has drawn and given away. A service it has none of has letters on its
 * colour, never a drawing that looks like its logo. The grounds are the brands' own, a little darker where
 * white would not be seen on them.
 */
private val SERVICE_MARKS: Map<String, Mark> = mapOf(
    "youtube" to brand(MarkPaths.YOUTUBE, 0xFFFF0000),
    "instagram" to brand(MarkPaths.INSTAGRAM, 0xFFD9601F, 0xFFE1306C, 0xFFC32AA3, 0xFF5B51D8),
    "telegram" to brand(MarkPaths.TELEGRAM, 0xFF1F97D4),
    "whatsapp" to brand(MarkPaths.WHATSAPP, 0xFF1DA851),
    "chatgpt" to Mark.Drawn(Drawing.Chat),
    "claude" to brand(MarkPaths.CLAUDE, 0xFFD2694A),
    "tiktok" to brand(MarkPaths.TIKTOK, BLACK),
    "netflix" to brand(MarkPaths.NETFLIX, 0xFF141414, ink = Color(0xFFF5202B)),
    "discord" to brand(MarkPaths.DISCORD, 0xFF5865F2),
    "spotify" to brand(MarkPaths.SPOTIFY, 0xFF1ED760, ink = DARK_INK),
    "x" to brand(MarkPaths.X, BLACK),
    "facebook" to brand(MarkPaths.FACEBOOK, 0xFF0866FF),
    "gemini" to brand(MarkPaths.GOOGLEGEMINI, 0xFF3B7CF0, 0xFF9168C4),
    "twitch" to brand(MarkPaths.TWITCH, 0xFF9146FF),
    "steam" to brand(MarkPaths.STEAM, 0xFF1B2838),
    "github" to brand(MarkPaths.GITHUB, 0xFF24292F),
    "reddit" to brand(MarkPaths.REDDIT, 0xFFFF4500),
    "linkedin" to letters("in", 0xFF0A66C2),
    "signal" to brand(MarkPaths.SIGNAL, 0xFF3B45FD),
    "roblox" to brand(MarkPaths.ROBLOX, BLACK),
    "google" to brand(MarkPaths.GOOGLE, 0xFF4285F4),
    "perplexity" to brand(MarkPaths.PERPLEXITY, 0xFF20808D),
    "grok" to letters("Gk", BLACK),
    "deepseek" to brand(MarkPaths.DEEPSEEK, 0xFF4D6BFE),
    "notion" to brand(MarkPaths.NOTION, PAPER, ink = DARK_INK),
    "pinterest" to brand(MarkPaths.PINTEREST, 0xFFE60023),
    "snapchat" to brand(MarkPaths.SNAPCHAT, 0xFFFFFC00, ink = DARK_INK),
    "viber" to brand(MarkPaths.VIBER, 0xFF7360F2),
    "soundcloud" to brand(MarkPaths.SOUNDCLOUD, 0xFFF25000),
    "primevideo" to letters("PV", 0xFF0B84C6),
    "disney" to letters("D+", 0xFF113CCF),
    "hbomax" to brand(MarkPaths.HBOMAX, BLACK, isWide = true),
    "playstation" to brand(MarkPaths.PLAYSTATION, 0xFF0070D1),
    "xbox" to letters("X", 0xFF107C10),
    "epicgames" to brand(MarkPaths.EPICGAMES, 0xFF313131),
    "duolingo" to brand(MarkPaths.DUOLINGO, 0xFF58CC02, ink = DARK_INK),
    "canva" to letters("C", 0xFF8B3DFF),
    "figma" to brand(MarkPaths.FIGMA, 0xFFF24E1E),
    "zoom" to brand(MarkPaths.ZOOM, 0xFF0B5CFF, isWide = true),
    "cursor" to brand(MarkPaths.CURSOR, PAPER, ink = DARK_INK),
    "wikipedia" to brand(MarkPaths.WIKIPEDIA, PAPER, ink = DARK_INK),
    "speedtest" to brand(MarkPaths.SPEEDTEST, 0xFF141526),
    "apple" to brand(MarkPaths.APPLE, BLACK),
    "microsoft" to letters("MS", 0xFF0067B8),

    "gosuslugi" to letters("Гу", 0xFF0D4CD3),
    "vk" to brand(MarkPaths.VK, 0xFF0077FF),
    "yandex" to letters("Ян", 0xFFF23A1A),
    "sber" to letters("Сб", 0xFF1A9432),
    "tbank" to letters("ТБ", 0xFFFFDD2D, ink = DARK_INK),
    "banks-ru" to Mark.Drawn(Drawing.Bank),
    "ozon" to letters("Oz", 0xFF005BFF),
    "wildberries" to letters("WB", 0xFFCB11AB),
    "avito" to letters("Av", 0xFF0090DE),
    "max" to letters("MAX", 0xFF4A6BFF, 0xFF8B45F0),
    "rutube" to letters("Ru", 0xFF100943),
    "kinopoisk" to brand(MarkPaths.KINOPOISK, 0xFFF25000),
    "ok" to brand(MarkPaths.ODNOKLASSNIKI, 0xFFD97000),
    "dzen" to letters("Дз", BLACK),
    "mailru" to brand(MarkPaths.MAILDOTRU, 0xFF005FF9),
    "2gis" to letters("2Г", 0xFF17961B),
    "hh" to letters("hh", 0xFFD6001C),
    "habr" to letters("Хб", 0xFF4A86A3),
    "pikabu" to letters("Пк", 0xFF5B9431),

    "aparat" to brand(MarkPaths.APARAT, 0xFFED145B),
    "filimo" to letters("Fi", 0xFFF9B418, ink = DARK_INK),
    "rubika" to letters("Rb", 0xFF7B3FC4),
    "eitaa" to letters("Ei", 0xFFD96A0B),
    "bale" to letters("Ba", 0xFF0E8F7E),
    "digikala" to letters("Dk", 0xFFE6123D),
    "divar" to letters("Dv", 0xFFA62626),
    "snapp" to letters("Sn", 0xFF02D170, ink = DARK_INK),
    "banks-ir" to Mark.Drawn(Drawing.Bank),

    "wechat" to brand(MarkPaths.WECHAT, 0xFF07A150),
    "qq" to brand(MarkPaths.QQ, 0xFF0F8FCB),
    "weibo" to brand(MarkPaths.SINAWEIBO, 0xFFE6162D),
    "bilibili" to brand(MarkPaths.BILIBILI, 0xFF0092C2),
    "xiaohongshu" to brand(MarkPaths.XIAOHONGSHU, 0xFFFF2442, isWide = true),
    "zhihu" to brand(MarkPaths.ZHIHU, 0xFF0084FF),
    "baidu" to brand(MarkPaths.BAIDU, 0xFF2932E1),
    "taobao" to brand(MarkPaths.TAOBAO, 0xFFF25000, isWide = true),
    "alipay" to brand(MarkPaths.ALIPAY, 0xFF1677FF),
    "jd" to letters("JD", 0xFFE1251B),
    "iqiyi" to letters("iQ", 0xFF00CC36, ink = DARK_INK),
    "neteasemusic" to brand(MarkPaths.NETEASECLOUDMUSIC, 0xFFD43C33),
    "douban" to letters("Db", 0xFF2A8C39)
)
