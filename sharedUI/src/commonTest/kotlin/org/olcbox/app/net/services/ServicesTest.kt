package org.olcbox.app.net.services

import org.olcbox.app.data.model.NamePattern
import org.olcbox.app.net.RoutingRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class ServicesTest {
    /** Names as the apps and the pages of these services ask for them. */
    private val asked = mapOf(
        "youtube" to "www.youtube.com youtu.be rr3---sn.googlevideo.com i.ytimg.com yt3.ggpht.com youtubei.googleapis.com",
        "google" to "google.com mail.google.com fonts.gstatic.com play.googleapis.com",
        "gemini" to "gemini.google.com generativelanguage.googleapis.com",
        "instagram" to "www.instagram.com scontent.cdninstagram.com instagram.fhel3-1.fna.fbcdn.net",
        "facebook" to "m.facebook.com static.xx.fbcdn.net scontent.fhel3-1.fna.fbcdn.net",
        "telegram" to "web.telegram.org t.me 149.154.167.50 91.108.56.130 2001:67c:4e8:f002::a",
        "whatsapp" to "web.whatsapp.com mmx-ds.cdn.whatsapp.net",
        "chatgpt" to "chatgpt.com api.openai.com cdn.oaistatic.com files.oaiusercontent.com " +
            "chatgpt-async-webps-prod-eastus2-12.webpubsub.azure.com",
        "claude" to "claude.ai api.anthropic.com",
        "tiktok" to "www.tiktok.com p16-sign-va.tiktokcdn.com api16-normal.tiktokv.com sf16-website-login.ibytedtos.com",
        "netflix" to "www.netflix.com ipv4-c001-hel001-ix.1.oca.nflxvideo.net",
        "discord" to "discord.com gateway.discord.gg cdn.discordapp.com finland1234.discord.media",
        "spotify" to "open.spotify.com i.scdn.co",
        "x" to "x.com abs.twimg.com t.co",
        "grok" to "grok.com",
        "twitch" to "www.twitch.tv video-weaver.hel03.hls.ttvnw.net",
        "steam" to "store.steampowered.com cdn.akamai.steamstatic.com steamcommunity-a.akamaihd.net",
        "github" to "github.com raw.githubusercontent.com",
        "reddit" to "www.reddit.com i.redd.it",
        "signal" to "chat.signal.org",
        "disney" to "www.disneyplus.com disney.api.edge.bamgrid.com",
        "hbomax" to "play.hbomax.com play.max.com",
        "primevideo" to "www.primevideo.com atv-ps.amazon.com",
        "apple" to "gateway.icloud.com is1-ssl.mzstatic.com",
        "microsoft" to "login.microsoftonline.com login.windows.net teams.microsoft.com",
        "wikipedia" to "ru.wikipedia.org upload.wikimedia.org",
        "gosuslugi" to "www.gosuslugi.ru lkfl2.nalog.ru www.mos.ru мвд.рф",
        "vk" to "m.vk.com sun9-1.userapi.com vkvd123.okcdn.ru",
        "ok" to "ok.ru vd420.okcdn.ru i.mycdn.me",
        "yandex" to "ya.ru yandex.ru avatars.mds.yandex.net",
        "kinopoisk" to "www.kinopoisk.ru strm.yandex.ru",
        "sber" to "online.sberbank.ru www.sberbank.ru",
        "tbank" to "www.tbank.ru id.tinkoff.ru",
        "banks-ru" to "online.vtb.ru alfabank.ru yoomoney.ru finance.ozon.ru",
        "ozon" to "www.ozon.ru",
        "wildberries" to "www.wildberries.ru basket-01.wbbasket.ru",
        "max" to "web.max.ru api.oneme.ru",
        "mailru" to "e.mail.ru",
        "rubika" to "web.rubika.ir messengerg2c1.iranlms.ir",
        "bale" to "web.bale.ai",
        "aparat" to "www.aparat.com",
        "wechat" to "wx.qq.com web.wechat.com",
        "qq" to "im.qq.com i.gtimg.cn",
        "bilibili" to "www.bilibili.com i0.hdslb.com",
        "taobao" to "www.taobao.com g.alicdn.com",
        "neteasemusic" to "music.163.com p1.music.126.net"
    )

    /** What belongs to none: somebody else's name that only looks like one, and what stands on a service's machines. */
    private val nobodys =
        "example.org notyoutube.com youtube.com.example.org my-app.web.app mybucket.s3.amazonaws.com shop.spb.ru " +
            "files.blob.core.windows.net www.amazon.com www.163.com googleads.g.doubleclick.net 203.0.113.7 149.154.176.1 ru"

    @Test fun aSiteIsOfItsService() {
        for ((id, sites) in asked) for (site in sites.split(' ')) assertEquals(id, Services.ofSite(site)?.id, site)
        for (site in nobodys.split(' ')) assertNull(Services.ofSite(site), site)
    }

    @Test fun aSiteIsReadAsPeopleAndListsSpellIt() {
        for (site in listOf("YouTube.com", "https://www.youtube.com/watch?v=1", "*.youtube.com", "youtube.com.", "www.youtube.com:443")) {
            assertEquals("youtube", Services.ofSite(site)?.id, site)
        }
        for (range in listOf("149.154.160.0/22", "2001:67c:4e8::/48")) assertEquals("telegram", Services.ofSite(range)?.id, range)
        // A range with Telegram's in it is more than Telegram.
        assertNull(Services.ofSite("149.154.0.0/16"))
        for (nothing in listOf("", " ", ".", "-", "a b")) assertNull(Services.ofSite(nothing), "\"$nothing\"")
    }

    @Test fun everyServiceIsWhole() {
        assertEquals(Services.all.size, Services.all.map { it.id }.toSet().size)
        for (service in Services.all) {
            assertEquals(service, Services.of(service.id))
            assertTrue(service.sites.isNotEmpty(), service.id)
            assertTrue(service.names.values.none { it.isBlank() }, service.id)
            for (site in service.sites) {
                val name = site.substringAfter(':')
                when (site.substringBefore(':')) {
                    "domain", "full" -> assertTrue('.' !in name || RoutingRule.parse(name)?.text == name, "$site of ${service.id}")
                    // Of a whole name, and as the core takes a pattern of a list.
                    "regexp" -> {
                        assertTrue(name.startsWith("^") && name.endsWith("$"), "$site of ${service.id}")
                        assertEquals(name, NamePattern.carried(name))
                    }
                    else -> error("$site of ${service.id}")
                }
            }
            for (range in service.ranges) assertEquals(range, RoutingRule.parse(range)?.text)
        }
        // The address of each is its own, and written as people type it.
        for (service in Services.all) service.site?.let {
            assertEquals(service, Services.ofSite(it))
            assertEquals(it, RoutingRule.parse(it)?.text)
        }
        assertEquals(listOf("banks-ru", "banks-ir"), Services.all.filter { it.site == null }.map { it.id })
        assertNull(Services.of("a service of a later build"))
        assertEquals(listOf("telegram"), Services.all.filter { it.ranges.isNotEmpty() }.map { it.id })
    }

    @Test fun theyStandByPartAndTheMostWantedFirst() {
        assertEquals(ServicePart.entries.toList(), Services.all.map { it.part }.distinct())
        assertEquals(ServicePart.entries.toList(), Services.all.zipWithNext().filter { (a, b) -> a.part != b.part }.map { it.first.part } + ServicePart.China)
        assertEquals(listOf("youtube", "instagram", "telegram", "whatsapp", "chatgpt"), Services.all.take(5).map { it.id })
        assertEquals("gosuslugi", Services.all.first { it.part == ServicePart.Russia }.id)
    }

    /**
     * A rule takes a name with everything under it. So where a name of one service is, or is under, a name
     * of another, the first has to stand before: it is deeper, and no two are deeper than each other.
     */
    @Test fun theNarrowerOfTwoServicesIsDeeper() {
        val under = HashMap<String, MutableList<Service>>()
        for (service in Services.all) for (site in service.sites) {
            if (site.startsWith("domain:")) under.getOrPut(site.substringAfter(':')) { mutableListOf() } += service
        }
        val pairs = HashSet<Pair<String, String>>()
        for (service in Services.all) for (site in service.sites) {
            // Of a pattern, the name it ends with.
            val name = site.substringAfter(':').substringAfterLast("]").substringAfter("\\.").removeSuffix("$").replace("\\.", ".")
            for (over in generateSequence(name) { it.substringAfter('.', "").ifEmpty { null } }) {
                for (other in under[over].orEmpty()) if (other != service) pairs += service.id to other.id
            }
        }
        for ((narrow, wide) in pairs - sameNames(pairs)) {
            assertTrue(Services.of(narrow)!!.depth > Services.of(wide)!!.depth, "$narrow is under $wide")
        }
        assertTrue("youtube" to "google" in pairs && "instagram" to "facebook" in pairs && "vk" to "ok" in pairs)
        // One name is in two services only where one of them is a part of the other.
        assertEquals(setOf("sber", "tbank"), pairs.filter { it.second == "banks-ru" }.map { it.first }.toSet())
        assertEquals(0, Services.of("google")!!.depth)
    }

    /** The pairs that are only the other side of a service inside another: the banks have all names of a bank. */
    private fun sameNames(pairs: Set<Pair<String, String>>) = pairs.filter { it.first == "banks-ru" && it.second in setOf("sber", "tbank") }.toSet()

    @Test fun noNameIsInTwoServicesButWhereOneHoldsTheOther() {
        val owners = HashMap<String, MutableSet<String>>()
        for (service in Services.all) for (site in service.sites) owners.getOrPut(site.substringAfter(':')) { mutableSetOf() } += service.id
        val shared = owners.values.filter { it.size > 1 }.toSet()
        assertEquals(setOf(setOf("sber", "banks-ru"), setOf("tbank", "banks-ru")), shared)
        // All of a bank is in the banks, and alone it is the bank's own.
        for (bank in listOf("sber", "tbank")) assertTrue(Services.of("banks-ru")!!.sites.containsAll(Services.of(bank)!!.sites), bank)
    }

    @Test fun aServiceIsCalledAsItsPeopleCallIt() {
        fun said(id: String) = listOf("en", "ru", "fa", "zh").map { Services.of(id)!!.name(it) }
        assertEquals(listOf("YouTube", "YouTube", "YouTube", "YouTube"), said("youtube"))
        assertEquals(listOf("Gosuslugi", "Госуслуги", "Gosuslugi", "Gosuslugi"), said("gosuslugi"))
        assertEquals(listOf("Aparat", "Aparat", "آپارات", "Aparat"), said("aparat"))
        assertEquals(listOf("WeChat", "WeChat", "WeChat", "微信"), said("wechat"))
        assertEquals("微信", Services.of("wechat")!!.name("zh-Hans-CN"))
        assertEquals("Сбер", Services.of("sber")!!.name("ru_RU"))
        assertEquals("Sber", Services.of("sber")!!.name("de"))
    }

    @Test fun everyNameOfAServiceLeadsToIt() {
        for (service in Services.all) for (name in service.names.values + service.saidNames) {
            assertEquals(service.id, Services.inName(name)?.id, name)
        }
    }

    @Test fun aServiceIsFoundInWhatItIsSaidIn() {
        val texts = mapOf(
            "📹 油管视频" to "youtube", "YouTube без рекламы" to "youtube", "💬 Discord.exe" to "discord", "Twitter / X" to "x", "X" to "x",
            "HBO Max" to "hbomax", "MAX" to "max", "Ⓜ️ 微软Bing" to "microsoft", "Яндекс Дзен" to "dzen", "یوتیوب و تلگرام" to "youtube",
            "تيك توك" to null, "Max speed" to null, "Proxy X" to null, "OK!" to "ok", "All OK now" to null, "Youtuber" to null,
            "Игры" to null, "" to null
        )
        for ((text, id) in texts) assertEquals(id, Services.inName(text)?.id, text)
    }

    /** A list of connections is drawn again every second, each of its rows with the mark of its service. */
    @Test fun thousandsOfSitesTakeNoTime() {
        val sites = asked.values.flatMap { it.split(' ') } + nobodys.split(' ')
        Services.ofSite("example.org")
        val took = measureTime { repeat(20_000) { Services.ofSite(sites[it % sites.size]) } }
        assertTrue(took < 3.seconds, "$took")
    }
}
