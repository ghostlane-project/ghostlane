package org.olcbox.app.ui.components.marks

import org.olcbox.app.net.services.Countries
import org.olcbox.app.net.services.NameFinder
import org.olcbox.app.util.flagOf
import org.olcbox.app.util.leadingEmojiEnd

/** The name of a group as whoever made the list wrote it, taken apart: `🎮 Игры`, `📲 电报消息`, `→ VPN`. */
internal class GroupName private constructor(
    /** The name without what it opened with. Never empty: a name that is a picture stays one. */
    val words: String,
    /** The first emoji or flag it opened with; an arrow or a dot is none. */
    val picture: String?
) {
    private val said: List<Drawing> by lazy { KINDS_IN.allIn(words) }

    /** What sites the group is for, by its words: a kind of them, or all the rest. */
    val sites: Drawing? get() = when {
        words == picture -> Drawing.House.takeIf { picture in OWN_SITES }
        else -> said.firstOrNull { it !in GENERAL } ?: said.firstOrNull().takeIf { it == Drawing.Globe }
    }

    /** What the group does, where its name says no more: the fastest of its servers, or a choice of them. */
    val way: Drawing? get() = said.firstOrNull { it in GENERAL }

    /** The flag of the country its servers are in: the one it opened with, else of the country it says in words. */
    val flag: String? get() = picture?.takeIf(::isFlag) ?: Countries.inName(words)?.let(::flagOf)?.takeIf { it.isNotEmpty() }

    companion object {
        fun of(name: String): GroupName {
            var picture: String? = null
            var at = 0
            while (at < name.length) {
                val end = at + pictureLength(name, at)
                if (end == at && !name[at].isWhitespace() && !(at > 0 && name[at] in BETWEEN)) break
                if (picture == null && end > at) picture = name.substring(at, end).takeIf(::isEmoji)
                at = maxOf(end, at + 1)
            }
            return GroupName(name.substring(minOf(at, name.length)).trim().ifEmpty { name.trim() }, picture)
        }

        /** What stands between a picture and the name after it. */
        private const val BETWEEN = "|-–—·•:/"

        /** How many chars the picture at [at] takes, an arrow or a dot too; 0 where a letter, a digit or a sign stands. */
        private fun pictureLength(name: String, at: Int): Int {
            val symbol = name[at]
            val opens = when {
                symbol.isHighSurrogate() -> symbol.code in 0xD83C..0xD83F
                symbol.code < 0x2000 -> false
                else -> symbol.category == CharCategory.OTHER_SYMBOL || symbol.category == CharCategory.MATH_SYMBOL || symbol == '•'
            }
            return if (opens) leadingEmojiEnd(name.substring(at)).coerceAtLeast(1) else 0
        }

        /** Whether it is drawn in colours: what older blocks have besides are arrows, dots and dingbats. */
        private fun isEmoji(picture: String): Boolean =
            picture.first().isSurrogate() || '\uFE0F' in picture || picture.first().code.let { code ->
                code in 0x2600..0x2793 || code in 0x231A..0x23FF || code in EMOJI_BESIDES
            }

        private val EMOJI_BESIDES = setOf(0x27B0, 0x27BF, 0x2B1B, 0x2B1C, 0x2B50, 0x2B55)

        /** Two regional indicators, each a pair of chars. */
        private fun isFlag(picture: String): Boolean =
            picture.length == 4 && picture[0] == '\uD83C' && picture[1] in '\uDDE6'..'\uDDFF' && picture[2] == '\uD83C'

        /** The flags of the countries whose own sites lists send past the tunnel: as a whole name, it is for those. */
        private val OWN_SITES = setOf("🇷🇺", "🇮🇷", "🇨🇳")

        /** What may be said of any group. */
        private val GENERAL = setOf(Drawing.Globe, Drawing.Bolt, Drawing.Ways)

        /**
         * What the public templates and the people who sell call their groups, in the languages of the app, by
         * the drawing there is for it. A comma stands between two.
         */
        internal val KINDS = listOf(
            Drawing.Spark to "AI, ИИ, нейросети, нейросеть, LLM, artificial intelligence, هوش مصنوعی, 人工智能",
            Drawing.Play to "streaming, stream, video, videos, media, movies, films, cinema, TV, видео, стриминг, стриминги, " +
                "медиа, кино, фильмы, сериалы, ТВ, ویدیو, ویدئو, فیلم, استریم, رسانه, 流媒体, 串流, 视频, 影视, 电影, 媒体, 国内媒体, " +
                "国外媒体, 国际媒体, 巴哈姆特, 动画疯",
            Drawing.Gamepad to "games, game, gaming, игры, игра, игровые, игровой, гейминг, بازی, بازی‌ها, 游戏, 遊戲",
            Drawing.Note to "music, музыка, موسیقی, آهنگ, 音乐, 音樂",
            Drawing.Bank to "banks, bank, banking, finance, payments, банки, банк, банкинг, финансы, платежи, بانک, بانک‌ها, " +
                "银行, 金融, 支付",
            Drawing.Coin to "crypto, cryptocurrency, bitcoin, Binance, крипта, криптовалюта, криптобиржи, биткоин, کریپتو, " +
                "ارز دیجیتال, 加密货币, 虚拟货币, 交易所, 币圈",
            Drawing.Briefcase to "work, office, job, работа, офис, کار, 工作, 办公",
            Drawing.People to "social, social media, social networks, messengers, messenger, соцсети, социальные сети, " +
                "мессенджеры, мессенджер, شبکه‌های اجتماعی, پیام‌رسان, پیام‌رسان‌ها, 社交, 社交媒体",
            Drawing.Shield to "ads, ad, adblock, ad block, advertising, trackers, block, reject, реклама, рекламу, рекламы, " +
                "трекеры, блок, блокировка, блокировать, تبلیغات, 广告, 广告拦截, 全球拦截, 拦截, 屏蔽, 净化, 隐私",
            Drawing.House to "direct, bypass, no VPN, without VPN, no proxy, local sites, Russian sites, Russia sites, RU sites, " +
                "Iranian sites, Iran sites, OnIranSites, Chinese sites, China sites, домашние сайты, местные сайты, российские сайты, " +
                "русские сайты, сайты России, RU сайты, РФ сайты, сайты РФ, рунет, российские сервисы, СНГ сервисы, напрямую, " +
                "директ, без VPN, без ВПН, без proxy, без прокси, مستقیم, سایت‌های داخلی, سایت‌های ایرانی, سایت‌های ایران, بدون VPN, 国内, 本地网站, " +
                "国内网站, 直连, 全球直连, 大陆",
            Drawing.Globe to "everything else, rest, the rest, other, others, other sites, all, all sites, default, global, final, " +
                "match, остальное, всё остальное, остальные, остальные сайты, прочее, прочие, прочие сайты, прочие сервисы, " +
                "другое, другие сайты, всё, все сайты, весь трафик, по умолчанию, بقیه, سایر, همه, پیش‌فرض, 漏网之鱼, 其他, 其它, 其余, " +
                "全部, 默认, 全局",
            Drawing.Bolt to "auto, automatic, autom, auto select, fastest, fast, best, url test, urltest, fallback, load balance, " +
                "any server, random, самый быстрый, самая быстрая, быстрый, быстрейший, лучший, авто, автовыбор, " +
                "автоматически, автоматический, любой сервер, любой доступный сервер, случайный сервер, " +
                "خودکار, اتوماتیک, سریع‌ترین, سریعترین, بهترین, 自动, 自动选择, 最低延迟, 延迟最低, 故障转移, 负载均衡",
            Drawing.Ways to "proxy, proxies, VPN, select, selector, server, servers, node, nodes, blocked sites, прокси, ВПН, выбор, " +
                "сервер, серверы, заблокированные, заблокированные сайты, заблокированные сервисы, недоступные, " +
                "недоступные сайты, پروکسی, فیلترشکن, سرور, سرورها, انتخاب, 代理, 节点, 节点选择, 手动切换, 手动选择, 国外, 国外网站, 翻墙"
        )

        private val KINDS_IN: NameFinder<Drawing> by lazy {
            NameFinder(KINDS.flatMap { (drawing, words) -> words.split(',').map { it to drawing } })
        }
    }
}
