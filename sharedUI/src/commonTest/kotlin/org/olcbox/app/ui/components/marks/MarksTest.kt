package org.olcbox.app.ui.components.marks

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.olcbox.app.net.services.Services
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class MarksTest {
    private fun drawn(drawing: Drawing): Mark = Mark.Drawn(drawing)
    private fun of(id: String): Mark = Marks.ofService(id)
    private fun picture(text: String): Mark = Mark.Picture(text)

    @Test fun everyServiceHasAMarkOfItsOwn() {
        val marks = Services.all.associate { it.id to Marks.ofService(it.id) }
        // The fallback is one letter on a calm ground: nothing in the list comes to that.
        for ((id, mark) in marks) assertNotEquals(Marks.ofService("$id of a later build"), mark, id)
        for ((id, mark) in marks) {
            if (mark is Mark.Letters) assertTrue(mark.text.length in 1..3, id)
            if (mark is Mark.Brand) assertTrue(mark.path.startsWith("M", ignoreCase = true), id)
        }
        val same = marks.entries.groupBy({ it.value }, { it.key }).values.filter { it.size > 1 }
        assertEquals(listOf(listOf("banks-ru", "banks-ir")), same)
    }

    /**
     * The numbers of a path stand apart, the two flags of an arc too: `00` may mean both, and counts as one
     * number to whoever reads them one after the other. With one too few the rest of the mark is bent.
     */
    @Test fun everyPathIsReadAsItIsMeant() {
        val needed = mapOf('m' to 2, 'l' to 2, 'h' to 1, 'v' to 1, 'c' to 6, 's' to 4, 'q' to 4, 't' to 2, 'a' to 7, 'z' to 0)
        val number = Regex("-?(\\d+(\\.\\d*)?|\\.\\d+)")
        val paths = Services.all.mapNotNull { service -> (Marks.ofService(service.id) as? Mark.Brand)?.let { service.id to it.path } }
        for ((id, path) in paths + Drawing.entries.flatMap { listOf(it.name to it.lines, it.name to it.filled) }) {
            for (part in Regex("[A-Za-z][^A-Za-z]*").findAll(path).map { it.value }) {
                val each = needed.getValue(part.first().lowercaseChar())
                val there = number.findAll(part.drop(1)).count()
                assertTrue(if (each == 0) there == 0 else there > 0 && there % each == 0, "$id: $there numbers in $part")
            }
        }
    }

    @Test fun whatIsDrawnIsSeenOnItsGround() {
        val letters = ('a'..'z').map { Marks.ofSite("$it.example") } + ('a'..'z').map { Marks.ofSite("$it$it.test") }
        val all = Services.all.map { it.id to Marks.ofService(it.id) } + Drawing.entries.map { it.name to drawn(it) } +
            letters.map { "a letter" to it }
        for ((name, mark) in all) {
            assertIs<Mark.Inked>(mark, name)
            for (ground in mark.ground) assertTrue(contrast(mark.ink, ground) >= 3f, "$name: ${contrast(mark.ink, ground)} on $ground")
        }
        assertEquals(6, letters.map { (it as Mark.Letters).ground }.toSet().size)
    }

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    @Test fun aSiteHasItsServicesMarkOrALetter() {
        assertEquals(of("youtube"), Marks.ofSite("rr3---sn.googlevideo.com"))
        val letter = assertIs<Mark.Letters>(Marks.ofSite("example.com"))
        assertEquals("E", letter.text)
        // Every name of a site has its letter and its ground, and the name given out to all is nobody's.
        for (name in listOf("www.example.com", "cdn7.img.example.com", "https://Example.com/page")) assertEquals<Mark>(letter, Marks.ofSite(name), name)
        assertEquals("S", (Marks.ofSite("www.shop.co.uk") as Mark.Letters).text)
        assertEquals(Marks.ofSite("xn--e1afmkfd.xn--p1ai"), Marks.ofSite("www.пример.рф"))
        assertEquals("IP", (Marks.ofSite("203.0.113.0/24") as Mark.Letters).text)
        for (odd in listOf("", "localhost", "-")) assertIs<Mark.Letters>(Marks.ofSite(odd), odd)
    }

    @Test fun aCountryHasItsFlag() {
        assertEquals(picture("🇫🇮"), Marks.ofCountry("FI"))
        assertEquals("QQ", (Marks.ofCountry("qq") as Mark.Letters).text)
    }

    /** Names of the public templates and of the app's own tests. */
    private val groups = mapOf(
        // Services, however they are called.
        "YouTube" to (of("youtube") to "YouTube"), "Ютуб" to (of("youtube") to "Ютуб"), "📺 油管视频" to (of("youtube") to "油管视频"),
        "یوتیوب" to (of("youtube") to "یوتیوب"), "▶️ YouTube" to (of("youtube") to "YouTube"), "📺 Youtube" to (of("youtube") to "Youtube"),
        "➤ Telegram" to (of("telegram") to "Telegram"), "📲 电报消息" to (of("telegram") to "电报消息"),
        "💬 Discord" to (of("discord") to "Discord"), "💬 Discord.exe" to (of("discord") to "Discord.exe"),
        "📢 谷歌FCM" to (of("google") to "谷歌FCM"), "🍎 苹果服务" to (of("apple") to "苹果服务"), "Ⓜ️ 微软服务" to (of("microsoft") to "微软服务"),
        "Ⓜ️ 微软云盘" to (of("microsoft") to "微软云盘"), "📺 哔哩哔哩" to (of("bilibili") to "哔哩哔哩"), "🎶 网易音乐" to (of("neteasemusic") to "网易音乐"),
        "🎥 奈飞视频" to (of("netflix") to "奈飞视频"), "🎥 奈飞节点" to (of("netflix") to "奈飞节点"), "🤖 OpenAI" to (of("chatgpt") to "OpenAI"),
        // Kinds of sites.
        "AI" to (drawn(Drawing.Spark) to "AI"), "ИИ" to (drawn(Drawing.Spark) to "ИИ"), "💬 Ai平台" to (drawn(Drawing.Spark) to "Ai平台"),
        "Streaming" to (drawn(Drawing.Play) to "Streaming"), "Видео" to (drawn(Drawing.Play) to "Видео"), "流媒体" to (drawn(Drawing.Play) to "流媒体"),
        "🌍 国外媒体" to (drawn(Drawing.Play) to "国外媒体"), "🌏 国内媒体" to (drawn(Drawing.Play) to "国内媒体"), "📺 巴哈姆特" to (drawn(Drawing.Play) to "巴哈姆特"),
        "Games" to (drawn(Drawing.Gamepad) to "Games"), "🎮 Игры" to (drawn(Drawing.Gamepad) to "Игры"), "🎮 游戏平台" to (drawn(Drawing.Gamepad) to "游戏平台"),
        "Ads" to (drawn(Drawing.Shield) to "Ads"), "Реклама" to (drawn(Drawing.Shield) to "Реклама"), "🛑 广告拦截" to (drawn(Drawing.Shield) to "广告拦截"),
        "🛑 全球拦截" to (drawn(Drawing.Shield) to "全球拦截"), "🍃 应用净化" to (drawn(Drawing.Shield) to "应用净化"), "⛔ Блок" to (drawn(Drawing.Shield) to "Блок"),
        "REJECT" to (drawn(Drawing.Shield) to "REJECT"),
        "Russian sites" to (drawn(Drawing.House) to "Russian sites"), "Российские сайты" to (drawn(Drawing.House) to "Российские сайты"),
        "国内" to (drawn(Drawing.House) to "国内"), "🇷🇺" to (drawn(Drawing.House) to "🇷🇺"), "⚪🔵🔴 RU сайты" to (drawn(Drawing.House) to "RU сайты"),
        "🇷🇺 Без VPN" to (drawn(Drawing.House) to "Без VPN"), "♻️ БезVPN" to (drawn(Drawing.House) to "БезVPN"), "🔓 Без VPN" to (drawn(Drawing.House) to "Без VPN"),
        "🎯 全球直连" to (drawn(Drawing.House) to "全球直连"), "DIRECT" to (drawn(Drawing.House) to "DIRECT"), "OnIranSites" to (drawn(Drawing.House) to "OnIranSites"),
        "СНГ сервисы" to (drawn(Drawing.House) to "СНГ сервисы"), "سایت‌های ایرانی" to (drawn(Drawing.House) to "سایت‌های ایرانی"),
        "Местные сайты" to (drawn(Drawing.House) to "Местные сайты"), "سایت‌های داخلی" to (drawn(Drawing.House) to "سایت‌های داخلی"),
        "Банки" to (drawn(Drawing.Bank) to "Банки"), "🎵 Музыка" to (drawn(Drawing.Note) to "Музыка"), "Crypto" to (drawn(Drawing.Coin) to "Crypto"),
        "Работа" to (drawn(Drawing.Briefcase) to "Работа"), "✉️ Messengers" to (drawn(Drawing.People) to "Messengers"), "Соцсети" to (drawn(Drawing.People) to "Соцсети"),
        // The rest.
        "Everything else" to (drawn(Drawing.Globe) to "Everything else"), "Остальное" to (drawn(Drawing.Globe) to "Остальное"),
        "Всё остальное" to (drawn(Drawing.Globe) to "Всё остальное"), "🌍 Остальные сайты" to (drawn(Drawing.Globe) to "Остальные сайты"),
        "Прочие сервисы" to (drawn(Drawing.Globe) to "Прочие сервисы"), "🐟 漏网之鱼" to (drawn(Drawing.Globe) to "漏网之鱼"), "Final" to (drawn(Drawing.Globe) to "Final"),
        "MATCH" to (drawn(Drawing.Globe) to "MATCH"),
        // What a group does.
        "Auto" to (drawn(Drawing.Bolt) to "Auto"), "⚡ Самый быстрый" to (drawn(Drawing.Bolt) to "Самый быстрый"), "♻️ 自动选择" to (drawn(Drawing.Bolt) to "自动选择"),
        "⚡️ Fastest" to (drawn(Drawing.Bolt) to "Fastest"), "auto_all" to (drawn(Drawing.Bolt) to "auto_all"), "🎲 Любой доступный сервер" to (drawn(Drawing.Bolt) to "Любой доступный сервер"),
        "🔵 Auto-select" to (drawn(Drawing.Bolt) to "Auto-select"),
        "PROXY" to (drawn(Drawing.Ways) to "PROXY"), "🚀 节点选择" to (drawn(Drawing.Ways) to "节点选择"), "🚀 手动切换" to (drawn(Drawing.Ways) to "手动切换"),
        "🌍 VPN" to (drawn(Drawing.Ways) to "VPN"), "🛡️ VPN" to (drawn(Drawing.Ways) to "VPN"), "🚫 Недоступные сайты" to (drawn(Drawing.Ways) to "Недоступные сайты"),
        "Заблокированные сервисы" to (drawn(Drawing.Ways) to "Заблокированные сервисы"),
        // Countries: by the flag in front, by the word, and whatever else the group does.
        "🇭🇰 香港节点" to (picture("🇭🇰") to "香港节点"), "🇨🇳 台湾节点" to (picture("🇨🇳") to "台湾节点"), "🇩🇪 Германия" to (picture("🇩🇪") to "Германия"),
        "Netherlands" to (picture("🇳🇱") to "Netherlands"), "США авто" to (picture("🇺🇸") to "США авто"), "🇫🇮" to (picture("🇫🇮") to "🇫🇮"),
        // A picture of its own, and nothing at all.
        "⏭️ Пропуск" to (picture("⏭️") to "Пропуск"), "🦊 | Main" to (picture("🦊") to "Main"), "👨‍👩‍👧 Family" to (picture("👨‍👩‍👧") to "Family"), "🎁" to (picture("🎁") to "🎁")
    )

    @Test fun aGroupIsShownByWhatItsNameSays() {
        for ((name, shown) in groups) assertEquals(shown, Marks.ofGroup(name).let { it.mark to it.name }, name)
    }

    @Test fun aGroupThatSaysNothingHasItsFirstLetter() {
        for ((name, letter) in listOf("→ Remnawave" to "R", "Main" to "M", "  клуб" to "К", "#1" to "1", "【主】" to "主", "" to "?", " → " to "?")) {
            val shown = Marks.ofGroup(name)
            assertEquals(letter, assertIs<Mark.Letters>(shown.mark, name).text, name)
            assertEquals(name.removePrefix("→").trim(), shown.name)
        }
    }

    /** One word for two kinds would make the order of the table decide, and nobody would know. */
    @Test fun noWordIsOfTwoKinds() {
        val kinds = GroupName.KINDS.flatMap { (drawing, words) -> words.split(',').map { it.trim() to drawing } }
        assertEquals(kinds.size, kinds.map { it.first.lowercase() }.toSet().size, "${kinds.groupBy { it.first.lowercase() }.filter { it.value.size > 1 }.keys}")
        assertEquals(Drawing.entries.toSet() - Drawing.Chat, kinds.map { it.second }.toSet())
        for ((word, drawing) in kinds) {
            // A country's name among them, or a service's, would be taken for that first.
            if (Services.inName(word) == null) assertEquals(drawn(drawing), Marks.ofGroup(word).mark, word) else error("$word is a service")
        }
    }
}
