"""What the catalogue of services holds, by hand. scripts/services/services.py makes the Kotlin out of it.

A service is what people mean by its name, and its sites are its own. So three things are left out of v2fly's lists:
  - another service of this table, whoever owns it (YouTube of Google's, GitHub of Microsoft's), and businesses people
    know by another name: to send Google one way must not take YouTube along with nobody having said so;
  - names under which anybody has a site and which do not say whose they are (`appspot.com`, `azurewebsites.net`,
    `spb.ru`), and machines that every company's programs report to;
  - what is marked there as advertising: it is on everybody's pages.
Each is named below, so that a newer list shows what changed.
"""
from dataclasses import dataclass, field


@dataclass(frozen=True, kw_only=True)
class Service:
    id: str                 # kept in people's settings: it never changes and never comes to mean something else
    part: str               # ServicePart
    name: str               # as it is written in most of the world
    site: str | None        # the address people know it by; none where it is many
    ru: str = ""            # and where people write it in letters of their own
    fa: str = ""
    zh: str = ""
    said: str = ""          # what else people and the lists of servers call it, a comma between two
    alone: bool = False     # the name is an everyday word: it is the service only where nothing else is said
    lists: tuple = ()       # v2fly's lists, with all they include
    without: tuple = ()     # but these of the included, and the names of these services
    drop: str = ""          # single names that are not this service's
    pick: dict = field(default_factory=dict)  # single names out of a list that is mostly somebody else's
    own: str = ""           # names that are not in those lists
    patterns: tuple = ()    # where sites of two services differ only in front: `^` ... `\.name\.of\.both$`
    holds: tuple = ()       # services that are a part of this one
    ranges: bool = False    # Telegram's address ranges: its programs dial addresses, not names


def world(id, name, site, **more):
    return Service(id=id, part="World", name=name, site=site, **{"lists": (id,), **more})


def russia(id, name, site, **more):
    return Service(id=id, part="Russia", name=name, site=site, **{"lists": (id,), **more})


def iran(id, name, site, **more):
    return Service(id=id, part="Iran", name=name, site=site, **{"lists": (id,), **more})


def china(id, name, site, **more):
    return Service(id=id, part="China", name=name, site=site, **{"lists": (id,), **more})


# In the order people look for them, the most wanted first.
SERVICES = [
    world("youtube", "YouTube", "youtube.com", said="Ютуб, Ютьюб, یوتیوب, 油管, YT"),
    # Its pictures and films also come from machines inside providers' networks, whose names it shares with Facebook but
    # for the first word: without them a feed has no pictures where Facebook goes another way.
    world("instagram", "Instagram", "instagram.com", said="Insta, Инстаграм, Инстаграмм, Инста, اینستاگرام, اینستا", own="instagr.am",
          patterns=(r"^instagram\.[a-z0-9-]+\.fna\.fbcdn\.net$",)),
    world("telegram", "Telegram", "telegram.org", said="TG, Телеграм, Телеграмм, تلگرام, 电报, 電報", ranges=True),
    world("whatsapp", "WhatsApp", "whatsapp.com", said="Ватсап, Вотсап, واتساپ, واتس‌اپ"),
    # An answer may come over one of Azure's machines, where those of many others stand beside it.
    world("chatgpt", "ChatGPT", "chatgpt.com", said="Chat GPT, GPT, OpenAI, Open AI, ЧатГПТ, چت جی پی تی", lists=("openai",),
          patterns=(r"^chatgpt-async-webps-prod-[a-z0-9-]+\.webpubsub\.azure\.com$",)),
    world("claude", "Claude", "claude.ai", said="Anthropic, Клод", lists=("anthropic",),
          # Datadog's door for all who keep their logs there.
          drop="full:http-intake.logs.us5.datadoghq.com"),
    # ByteDance's own network abroad, which its app cannot do without.
    world("tiktok", "TikTok", "tiktok.com", said="Тикток, Тик Ток, تیک‌تاک, تیکتاک, 抖音国际版",
          pick={"bytedance": "byteglb.com byteoversea.com byteoversea.net full:bytedance.map.fastly.net ibytedtos.com "
                             "ibyteimg.com"}),
    world("netflix", "Netflix", "netflix.com", said="Нетфликс, نتفلیکس, 奈飞, 奈飛, 网飞"),
    world("discord", "Discord", "discord.com", said="Дискорд, دیسکورد"),
    world("spotify", "Spotify", "spotify.com", said="Спотифай, اسپاتیفای"),
    world("x", "X", "x.com", alone=True, said="Twitter, Твиттер, توییتر, 推特", lists=("twitter",)),
    world("facebook", "Facebook", "facebook.com", said="FB, Фейсбук, فیسبوک, فیس‌بوک, 脸书", lists=("facebook", "messenger")),
    world("gemini", "Gemini", "gemini.google.com", said="Google AI, NotebookLM", lists=("google-gemini",)),
    world("twitch", "Twitch", "twitch.tv", said="Твич, توییچ"),
    world("steam", "Steam", "steampowered.com", said="Стим, استیم"),
    world("github", "GitHub", "github.com", said="Гитхаб, گیت‌هاب", without=("npmjs",)),
    world("reddit", "Reddit", "reddit.com", said="Реддит"),
    world("linkedin", "LinkedIn", "linkedin.com", said="Линкедин, لینکدین, 领英"),
    world("signal", "Signal", "signal.org", said="سیگنال"),
    world("roblox", "Roblox", "roblox.com", said="Роблокс, روبلاکس"),
    world("google", "Google", "google.com", said="Гугл, گوگل, 谷歌", without=("youtube", "gemini", "blogspot"),
          drop="appspot.com cloudfunctions.net crashlytics.com firebaseapp.com firebaseio.com gateway.dev page.link "
               "run.app web.app"),
    world("perplexity", "Perplexity", "perplexity.ai"),
    world("grok", "Grok", "grok.com", lists=("xai",)),
    world("deepseek", "DeepSeek", "deepseek.com"),
    world("notion", "Notion", "notion.com"),
    world("pinterest", "Pinterest", "pinterest.com", said="Пинтерест, پینترست"),
    world("snapchat", "Snapchat", "snapchat.com", said="Снапчат, اسنپ‌چت", lists=("snap",)),
    world("viber", "Viber", "viber.com", said="Вайбер, وایبر"),
    world("soundcloud", "SoundCloud", "soundcloud.com", said="ساندکلاد"),
    world("primevideo", "Prime Video", "primevideo.com", said="Amazon Prime, Amazon Prime Video, Amazon Video",
          # Where its programs ask for a film, by part of the world, and where one comes from.
          own="aiv-delivery.net full:atv-ps.amazon.com full:atv-ps-eu.amazon.co.uk full:atv-ps-eu.amazon.de "
              "full:atv-ps-fe.amazon.co.jp"),
    world("disney", "Disney+", "disneyplus.com", said="Disney, Disney Plus, DisneyPlus, 迪士尼",
          without=("abc", "espn", "hotstar", "hulu", "marvel", "nationalgeographic", "starplus")),
    world("hbomax", "HBO Max", "hbomax.com", said="HBO, HBOMax", lists=("hbo",)),
    world("playstation", "PlayStation", "playstation.com", said="PSN, Плейстейшен, پلی‌استیشن, 索尼"),
    world("xbox", "Xbox", "xbox.com", said="ایکس‌باکس", without=("bethesda", "forza", "mojang")),
    world("epicgames", "Epic Games", "epicgames.com", said="Epic, EpicGames", without=("artstation",),
          own="full:epicgames-download1.akamaized.net"),
    world("duolingo", "Duolingo", "duolingo.com", said="Дуолинго"),
    world("canva", "Canva", "canva.com"),
    world("figma", "Figma", "figma.com"),
    world("zoom", "Zoom", "zoom.us", said="زوم"),
    world("cursor", "Cursor", "cursor.com"),
    world("wikipedia", "Wikipedia", "wikipedia.org", ru="Википедия", fa="ویکی‌پدیا", zh="维基百科", said="Вики", lists=("wikimedia",)),
    world("speedtest", "Speedtest", "speedtest.net", said="Ookla, Спидтест, 测速"),
    # `beats` is a name of its own, with some six hundred addresses.
    world("apple", "Apple", "apple.com", said="App Store, iCloud, Эппл, اپل, 苹果", without=("beats",)),
    world("microsoft", "Microsoft", "microsoft.com", said="Bing, Office 365, OneDrive, Майкрософт, مایکروسافت, 微软",
          without=("github", "xbox", "azure"),
          # Azure's too: the files, the machines and the programs of its customers, and one door of Microsoft's own.
          drop="cloudapp.net msecnd.net signalr.net windows.net", own="full:login.windows.net"),

    russia("gosuslugi", "Gosuslugi", "gosuslugi.ru", ru="Госуслуги", said="Гос услуги", lists=("category-gov-ru",),
           # Names of cities and regions. Under many of them anybody may have a site, and whose the others are the list
           # does not say.
           drop="adygeya.ru altai.ru amur.ru arkhangelsk.ru astrakhan.ru bashkiria.ru belgorod.ru bir.ru bryansk.ru "
                "buryatia.ru cbg.ru chel.ru chelyabinsk.ru chita.ru chukotka.ru chuvashia.ru crimea.ru dagestan.ru "
                "grozny.ru irk.ru irkutsk.ru ivanovo.ru izhevsk.ru jamal.ru jar.ru kalmykia.ru kaluga.ru kamchatka.ru "
                "karelia.ru kazan.ru kchr.ru kemerovo.ru khabarovsk.ru khakassia.ru khv.ru kirov.ru kostroma.ru "
                "krasnodar.ru krasnodar.su krasnoyarsk.ru kuban.ru kurgan.ru kursk.ru lipetsk.ru magadan.ru mari-el.ru "
                "mari.ru marine.ru mordovia.ru murmansk.ru nalchik.ru nn.ru nov.ru novosibirsk.ru nsk.ru omsk.ru "
                "penza.ru perm.ru pskov.ru ptz.ru ryazan.ru sakhalin.ru samara.ru saratov.ru smolensk.ru spb.ru "
                "stavropol.ru stv.ru surgut.ru tambov.ru tom.ru tomsk.ru tsaritsyn.ru tsk.ru tula.ru tuva.ru tver.ru "
                "tyumen.ru udm.ru udmurtia.ru ulan-ude.ru vl.ru vladikavkaz.ru vladimir.ru vladivostok.ru volgograd.ru "
                "vologda.ru voronezh.ru vrn.ru yakutia.ru yamal.ru yaroslavl.ru "
                # The church.
                "mospat.ru patriarchia.ru",
           own="gov.spb.ru gu.spb.ru"),
    russia("vk", "VK", "vk.com", ru="ВКонтакте", said="VKontakte, VK Video, ВК, ВК Видео",
           pick={"mailru-group": "vk-apps.com vk-apps.ru vk-records.ru vk-stadium.ru vk.company vk.kz vk.team "
                                 "vkclips.app vkfest.ru vkgo.app vklive.app vkplay-arena.ru vkplay.live vkplay.ru "
                                 "vkvideo.ru"},
           # The films of VK Video stand on the network of Odnoklassniki, and a film's address names who asked VK for
           # it: asked for from another address it does not play.
           patterns=(r"^vkvd[0-9]+\.okcdn\.ru$",)),
    russia("yandex", "Yandex", "yandex.ru", ru="Яндекс", without=("kinopoisk",), drop="yandex-bank.net yb-payment.ru"),
    russia("sber", "Sber", "sberbank.ru", ru="Сбер", said="Sberbank, Сбербанк", without=("2gis", "okko"),
           # Businesses of its own that go by other names, and its part in every shop's checkout.
           drop="21-school.ru accesspoint.uz afisha.ru citydrive.ru cloud.ru cloudru.cn eaptechka.online eapteka.ru "
                "getsynapse.io gitverse.ru jivo.chat jivo.ru jivochat.co.in jivochat.co.za jivochat.com "
                "jivochat.com.br jivochat.com.co jivochat.com.pe jivochat.com.tr jivochat.de jivochat.es jivochat.ng jivochat.ru "
                "jivosite.com jivosite.ru kuper.ru megamarket.ru megamarket.tech otello.ru restnproducts.ru samokat.ru "
                "yookassa.ru yoomoney.ru zvuk-b2b.com zvuk.com"),
    russia("tbank", "T-Bank", "tbank.ru", ru="Т-Банк", said="TBank, Tinkoff, ТБанк, Тинькофф", lists=("tbank-ru",)),
    russia("banks-ru", "Russian banks", None, ru="Банки России", fa="بانک‌های روسیه", zh="俄罗斯银行",
           said="Российские банки", lists=("category-bank-ru",), drop="ubs.com", holds=("sber", "tbank")),
    russia("ozon", "Ozon", "ozon.ru", said="Озон"),
    russia("wildberries", "Wildberries", "wildberries.ru", said="WB, ВБ, Вайлдберриз", drop="wb-bank.ru"),
    russia("avito", "Avito", "avito.ru", ru="Авито"),
    russia("max", "MAX", "max.ru", alone=True, lists=(), pick={"mailru-group": "max.ru oneme.ru"}),
    russia("rutube", "Rutube", "rutube.ru", said="Рутуб"),
    # Its films come from Yandex's network for video.
    russia("kinopoisk", "Kinopoisk", "kinopoisk.ru", ru="Кинопоиск", own="strm.yandex.net strm.yandex.ru"),
    russia("ok", "OK", "ok.ru", ru="Одноклассники", alone=True, pick={"mailru-group": "mycdn.me"},
           # On the network of VK, which has its films on this one: only one of two can stand before the other.
           drop="full:st-ok-pts.cdn-vk.ru full:st-ok.cdn-vk.ru"),
    russia("dzen", "Dzen", "dzen.ru", ru="Дзен", said="Яндекс Дзен"),
    russia("mailru", "Mail.ru", "mail.ru", said="Почта Mail", lists=(),
           pick={"mailru-group": "appsmail.ru attachmail.ru attachmy.com bk.ru cdnmail.ru datacloudmy.com imgsmail.ru "
                                 "inbox.ru internet.ru list.ru mail.ru mradx.net mrgcdn.ru my.com smailru.net "
                                 "sportmail.ru staticmy.com vmailru.net xmail.ru xn--80asgb.xn--p1ai "
                                 "xn--e1aigb.xn--p1ai"}),
    russia("2gis", "2GIS", "2gis.ru", ru="2ГИС"),
    russia("hh", "hh.ru", "hh.ru", said="HeadHunter, Хедхантер", lists=("headhunter",)),
    russia("habr", "Habr", "habr.com", ru="Хабр"),
    russia("pikabu", "Pikabu", "pikabu.ru", ru="Пикабу", lists=(), own="pikabu.ru"),

    iran("aparat", "Aparat", "aparat.com", fa="آپارات"),
    iran("filimo", "Filimo", "filimo.com", fa="فیلیمو"),
    # Its messenger asks the machines it shares with the messenger of Iran's schools.
    iran("rubika", "Rubika", "rubika.ir", fa="روبیکا", lists=(), pick={"category-social-media-ir": "rubika.ir"}, own="iranlms.ir"),
    iran("eitaa", "Eitaa", "eitaa.com", fa="ایتا", lists=(), pick={"category-social-media-ir": "eitaa.com eitaa.ir"}),
    iran("bale", "Bale", "bale.ai", fa="بله", lists=(), pick={"category-social-media-ir": "bale.ai"}, own="ble.ir"),
    iran("digikala", "Digikala", "digikala.com", fa="دیجی‌کالا", lists=(),
         pick={"category-shopping-ir": "digi-kala.com digikala.com digikalabusiness.com digikalajet.com"}),
    iran("divar", "Divar", "divar.ir", fa="دیوار"),
    iran("snapp", "Snapp", "snapp.ir", fa="اسنپ"),
    iran("banks-ir", "Iranian banks", None, ru="Банки Ирана", fa="بانک‌های ایران", zh="伊朗银行", said="Иранские банки",
         lists=("category-bank-ir",)),

    china("wechat", "WeChat", "wechat.com", zh="微信", lists=(),
          pick={"tencent": "mmbizurl.cn servicewechat.com wechat.com wechatpay.cn weixin.com weixinbridge.com "
                           "wxaurl.cn wxcloudrun.com wxgateway.com wxlivecdn.com wxmpurl.cn"},
          # Its part of what it shares with QQ.
          own="finder.video.qq.com mmbiz.qlogo.cn mmbiz.qpic.cn mmsns.qpic.cn weixin.qq.com wx.qlogo.cn wx.qq.com"),
    china("qq", "QQ", "qq.com", lists=(),
          pick={"tencent": "gtimg.cn gtimg.com idqqimg.com imqq.com qlogo.cn qmail.com qpic.cn qq.com qq.com.cn "
                           "qqmail.com qzone.com url.cn"}),
    china("weibo", "Weibo", "weibo.com", zh="微博", lists=(),
          pick={"sina": "krcom.cn sinaimg.cn sinaimg.com sinajs.cn sinajs.com t.cn wbimg.cn wbimg.com weibo weibo.cn "
                        "weibo.com weibo.com.cn weibocdn.com weibopay.com xn--9krt00a"}),
    china("bilibili", "Bilibili", "bilibili.com", zh="哔哩哔哩", said="B站"),
    china("xiaohongshu", "RedNote", "xiaohongshu.com", zh="小红书", said="Xiaohongshu"),
    china("zhihu", "Zhihu", "zhihu.com", zh="知乎"),
    china("baidu", "Baidu", "baidu.com", zh="百度"),
    china("taobao", "Taobao", "taobao.com", zh="淘宝", said="天猫", lists=(),
          pick={"alibaba": "alicdn.com etao.com juhuasuan.com taobao taobao.com taobao.net taobao.org taobaocdn.com "
                           "tb.cn tbcache.com tbcdn.cn tmall tmall.com tmall.hk tmall.ru"}),
    china("alipay", "Alipay", "alipay.com", zh="支付宝", lists=(),
          pick={"alibaba": "alipay alipay-eco.com alipay.cn alipay.com alipay.com.cn alipay.hk alipaydns.com "
                           "alipaylog.com alipaymo.com alipayobjects.com alipayplus.com"}),
    china("jd", "JD.com", "jd.com", zh="京东", said="JD"),
    china("iqiyi", "iQIYI", "iqiyi.com", zh="爱奇艺"),
    china("neteasemusic", "NetEase Music", "music.163.com", zh="网易云音乐", said="网易云, 网易音乐", lists=(),
          own="163cn.tv music.126.net music.163.com"),
    china("douban", "Douban", "douban.com", zh="豆瓣"),
]

# Of Simple Icons, by its own names for them. A service without one has letters or a drawing of ours (Marks.kt).
MARKS = """
    youtube instagram telegram whatsapp claude tiktok netflix discord spotify x facebook googlegemini twitch steam
    github reddit signal roblox google perplexity deepseek notion pinterest snapchat viber soundcloud hbomax playstation
    epicgames duolingo figma zoom cursor wikipedia speedtest apple vk kinopoisk odnoklassniki maildotru aparat wechat qq
    sinaweibo bilibili xiaohongshu zhihu baidu taobao alipay neteasecloudmusic
"""


@dataclass(frozen=True, kw_only=True)
class Countries:
    codes: str              # every code util/CountryFlag.kt has a flag for
    short: frozenset        # (code, language) whose short name of CLDR's is shown
    shown: dict             # (code, language) that is shown by another name than CLDR's
    said: dict              # what else a country is called, by people and by itself, a comma between two
    unsaid: frozenset       # names that mean something else more often: shown, and never looked for in a text
    no_country: frozenset   # codes of unions
    nowhere: str            # no country, with the name of one in it


COUNTRIES = Countries(
    codes="""
        AC AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV
        BW BY BZ CA CC CD CF CG CH CI CK CL CM CN CO CP CR CU CV CW CX CY CZ DE DG DJ DK DM DO DZ EA EC EE EG EH
        ER ES ET EU FI FJ FK FM FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU
        IC ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU
        LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR
        NU NZ OM PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM
        SN SO SR SS ST SV SX SY SZ TA TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM UN US UY UZ VA VC
        VE VG VI VN VU WF WS XK YE YT ZA ZM ZW
    """,
    short=frozenset({
        ("HK", "en"), ("HK", "ru"), ("HK", "fa"), ("HK", "zh"), ("MO", "en"), ("MO", "ru"), ("MO", "fa"), ("MO", "zh"),
        ("PS", "en"), ("PS", "ru"), ("PS", "fa"), ("PS", "zh"), ("MM", "en"), ("US", "ru"), ("SA", "fa"),
    }),
    # Where CLDR has the full name of a state and everybody a shorter one.
    shown={
        ("AE", "en"): "UAE", ("AE", "fa"): "امارات", ("AE", "zh"): "阿联酋",
        ("BA", "en"): "Bosnia and Herzegovina",
        ("CD", "en"): "DR Congo", ("CD", "ru"): "ДР Конго",
        ("DO", "ru"): "Доминикана",
        ("KR", "ru"): "Южная Корея",
        ("MM", "ru"): "Мьянма", ("MM", "fa"): "میانمار",
        ("US", "fa"): "آمریکا",
        ("ZA", "ru"): "ЮАР",
    },
    said={
        "AE": "Emirates, Эмираты, Объединенные Арабские Эмираты, امارات متحده, الإمارات, 阿聯酋",
        "AL": "Shqiperia",
        "AM": "Hayastan, Հայաստան",
        "AT": "Österreich, Oesterreich, 奧地利",
        "AU": "澳洲, 澳大利亞",
        "AZ": "Azerbaycan, آذربایجان",
        "BA": "Bosnia, Bosna, Босния, بوسنی",
        "BE": "België, Belgique, Belgien, 比利時",
        "BG": "България, Balgaria",
        "BR": "Brasil",
        "BY": "Белоруссия, Belarussia",
        "CA": "Canadá",
        "CH": "Schweiz, Suisse, Svizzera",
        "CN": "PRC, КНР, 中國, 中国大陆",
        "CY": "Κύπρος, 賽普勒斯",
        "CZ": "Czech, Česko, Чешская республика",
        "DE": "Deutschland, 德國",
        "DK": "Danmark, 丹麥",
        "EE": "Eesti, 愛沙尼亞",
        "ES": "España, Espana",
        "FI": "Suomi, 芬蘭",
        "FR": "法國",
        "GB": "UK, Great Britain, Britain, England, Northern Ireland, Англия, Северная Ирландия, انگلیس, انگلستان, "
              "ایرلند شمالی, 英國, 英格兰, 北爱尔兰, 北愛爾蘭",
        "GE": "Sakartvelo, საქართველო, 格魯吉亞",
        "GR": "Ελλάδα, Hellas, 希臘",
        "HK": "HongKong, Hong Kong China, China Hong Kong, 中国香港, 中國香港",
        "HR": "Hrvatska, 克羅地亞",
        "HU": "Magyarország, Magyarorszag",
        "ID": "印尼",
        "IE": "Éire, 愛爾蘭",
        "IL": "ישראל",
        "IN": "Bharat, भारत",
        "IS": "Ísland, 冰島",
        "IT": "Italia, 義大利",
        "JP": "Nippon",
        "KG": "Кыргызстан, Киргизстан",
        "KP": "DPRK, Северная Корея, 北朝鲜",
        "KR": "Korea, Republic of Korea, Корея, 한국, 대한민국, 韓國, 南韩, 南韓",
        "KZ": "Qazaqstan, Қазақстан, 哈薩克",
        "LT": "Lietuva",
        "LU": "盧森堡",
        "LV": "Latvija",
        "MD": "Moldavia, Молдавия, 摩爾多瓦",
        "ME": "Crna Gora",
        "MK": "Macedonia, Македония, 馬其頓",
        "MM": "Burma, Бирма, برمه, 緬甸",
        "MO": "Macau, China Macao, China Macau, Macao China, Macau China, 中国澳门, 中國澳門, 澳門",
        "MX": "México",
        "MY": "馬來西亞",
        "NL": "Holland, Netherland, Nederland, Голландия, 荷蘭",
        "NO": "Norge",
        "NZ": "紐西蘭",
        "PH": "菲律賓",
        "PL": "Polska, 波蘭",
        "RO": "România, 羅馬尼亞",
        "RS": "Srbija, Србија, 塞爾維亞",
        "RU": "Russian Federation, Российская Федерация, 俄罗斯联邦, 俄羅斯, 俄国, 俄國",
        "SA": "Saudi, Саудовская, السعودية, 沙特",
        "SE": "Sverige",
        "SG": "狮城, 獅城",
        "SI": "Slovenija",
        "SK": "Slovensko",
        "TH": "ไทย, 泰國",
        "TM": "Туркмения",
        "TR": "Turkey, Turkiye",
        "TW": "Taiwan China, China Taiwan, 中国台湾, 中國台灣, 台灣, 臺灣",
        "UA": "Україна, 烏克蘭",
        "US": "USA, America, United States of America, New England, New Jersey, New Mexico, Jersey City, "
              "Atlanta Georgia, Georgia US, Georgia USA, US Georgia, USA Georgia, Америка, Соединенные Штаты Америки, "
              "Нью-Джерси, Нью-Мексико, ایالات متحده آمریکا, 美國, 新墨西哥, 马里兰",
        "UZ": "Ozbekiston",
        "VN": "Viet Nam, Việt Nam",
        "ZA": "Южная Африка, آفریقای جنوبی",
    },
    unsaid=frozenset({
        "US", "UN",                     # a word, and no country
        "Jersey", "Джерси",             # New Jersey, as often
        "Réunion",                      # a meeting
        "Того",                         # "of that"
        "مالی", "پرو", "چک", "گویان",   # of finance; Pro; a check; saying
        "海地",                         # two halves of 上海 地区, the Shanghai area
    }),
    no_country=frozenset({"EU", "UN"}),
    nowhere="South America, North America, Central America, Latin America, Южная Америка, Северная Америка, "
            "Центральная Америка, Латинская Америка, China Telecom, China Unicom, China Mobile, 中国电信, 中国联通, 中国移动, "
            "中國電信, 中國聯通, 中國移動, 印度洋, 内蒙古, 內蒙古, "
            # Whom a server is for.
            "China optimized, China optimised, Iran optimized, Iran optimised, Russia optimized, Russia optimised, 中国优化, "
            "中国专用, 中国用户, 中国直连",
)
