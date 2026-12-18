package org.olcbox.app.util

/**
 * The names a country goes by, for finding a room by its country.
 *
 * Names arrive as a two-letter code at the head of a line's name (`DE`, `IT ·
 * Spare`); a person types the country in words, in the app's language or in
 * English. The table holds the countries a server list is likely to serve, one
 * line each: the code, then the English name (and its common short forms), then
 * the name in Russian, in Persian and in Chinese. A code the table does not hold
 * is found by the code alone.
 *
 * ai-generated: the whole file.
 */
object CountryNames {
    private val rows = """
        AE|United Arab Emirates UAE|Объединённые Арабские Эмираты ОАЭ|امارات متحده عربی|阿拉伯联合酋长国
        AL|Albania|Албания|آلبانی|阿尔巴尼亚
        AM|Armenia|Армения|ارمنستان|亚美尼亚
        AR|Argentina|Аргентина|آرژانتین|阿根廷
        AT|Austria|Австрия|اتریش|奥地利
        AU|Australia|Австралия|استرالیا|澳大利亚
        AZ|Azerbaijan|Азербайджан|جمهوری آذربایجان|阿塞拜疆
        BA|Bosnia and Herzegovina|Босния и Герцеговина|بوسنی و هرزگوین|波斯尼亚和黑塞哥维那
        BD|Bangladesh|Бангладеш|بنگلادش|孟加拉国
        BE|Belgium|Бельгия|بلژیک|比利时
        BG|Bulgaria|Болгария|بلغارستان|保加利亚
        BR|Brazil|Бразилия|برزیل|巴西
        BY|Belarus|Беларусь Белоруссия|بلاروس|白俄罗斯
        CA|Canada|Канада|کانادا|加拿大
        CH|Switzerland|Швейцария|سوئیس|瑞士
        CL|Chile|Чили|شیلی|智利
        CN|China|Китай|چین|中国
        CO|Colombia|Колумбия|کلمبیا|哥伦比亚
        CY|Cyprus|Кипр|قبرس|塞浦路斯
        CZ|Czechia Czech Republic|Чехия|چک|捷克
        DE|Germany|Германия|آلمان|德国
        DK|Denmark|Дания|دانمارک|丹麦
        EE|Estonia|Эстония|استونی|爱沙尼亚
        EG|Egypt|Египет|مصر|埃及
        ES|Spain|Испания|اسپانیا|西班牙
        FI|Finland|Финляндия|فنلاند|芬兰
        FR|France|Франция|فرانسه|法国
        GB|United Kingdom UK Britain England|Великобритания Англия|بریتانیا|英国
        GE|Georgia|Грузия|گرجستان|格鲁吉亚
        GR|Greece|Греция|یونان|希腊
        HK|Hong Kong|Гонконг|هنگ‌کنگ|香港
        HR|Croatia|Хорватия|کرواسی|克罗地亚
        HU|Hungary|Венгрия|مجارستان|匈牙利
        ID|Indonesia|Индонезия|اندونزی|印度尼西亚
        IE|Ireland|Ирландия|ایرلند|爱尔兰
        IL|Israel|Израиль|اسرائیل|以色列
        IN|India|Индия|هند|印度
        IR|Iran|Иран|ایران|伊朗
        IS|Iceland|Исландия|ایسلند|冰岛
        IT|Italy|Италия|ایتالیا|意大利
        JP|Japan|Япония|ژاپن|日本
        KG|Kyrgyzstan|Киргизия Кыргызстан|قرقیزستان|吉尔吉斯斯坦
        KR|South Korea Korea|Южная Корея Корея|کره جنوبی|韩国
        KZ|Kazakhstan|Казахстан|قزاقستان|哈萨克斯坦
        LT|Lithuania|Литва|لیتوانی|立陶宛
        LU|Luxembourg|Люксембург|لوکزامبورگ|卢森堡
        LV|Latvia|Латвия|لتونی|拉脱维亚
        MD|Moldova|Молдова|مولداوی|摩尔多瓦
        MX|Mexico|Мексика|مکزیک|墨西哥
        MY|Malaysia|Малайзия|مالزی|马来西亚
        NL|Netherlands Holland|Нидерланды Голландия|هلند|荷兰
        NO|Norway|Норвегия|نروژ|挪威
        NZ|New Zealand|Новая Зеландия|نیوزیلند|新西兰
        PH|Philippines|Филиппины|فیلیپین|菲律宾
        PK|Pakistan|Пакистан|پاکستان|巴基斯坦
        PL|Poland|Польша|لهستان|波兰
        PT|Portugal|Португалия|پرتغال|葡萄牙
        RO|Romania|Румыния|رومانی|罗马尼亚
        RS|Serbia|Сербия|صربستان|塞尔维亚
        RU|Russia|Россия|روسیه|俄罗斯
        SA|Saudi Arabia|Саудовская Аравия|عربستان سعودی|沙特阿拉伯
        SE|Sweden|Швеция|سوئد|瑞典
        SG|Singapore|Сингапур|سنگاپور|新加坡
        SI|Slovenia|Словения|اسلوونی|斯洛文尼亚
        SK|Slovakia|Словакия|اسلواکی|斯洛伐克
        TH|Thailand|Таиланд|تایلند|泰国
        TJ|Tajikistan|Таджикистан|تاجیکستان|塔吉克斯坦
        TM|Turkmenistan|Туркменистан|ترکمنستان|土库曼斯坦
        TR|Turkey Turkiye|Турция|ترکیه|土耳其
        TW|Taiwan|Тайвань|تایوان|台湾
        UA|Ukraine|Украина|اوکراین|乌克兰
        US|United States USA America|США Соединённые Штаты Америки|ایالات متحده آمریکا|美国
        UZ|Uzbekistan|Узбекистан|ازبکستان|乌兹别克斯坦
        VN|Vietnam|Вьетнам|ویتنام|越南
        ZA|South Africa|Южная Африка ЮАР|آفریقای جنوبی|南非
    """.trimIndent().lines().filter { it.isNotBlank() }.associate { line ->
        val parts = line.split('|')
        parts[0] to parts.subList(1, parts.size)
    }

    private val languages = listOf("en", "ru", "fa", "zh")

    /**
     * The country's name in English and, where [languageTag] is another one the
     * app has, in that language too. Empty for a code the table does not hold.
     */
    fun namesOf(code: String, languageTag: String): List<String> {
        val parts = rows[code.uppercase()] ?: return emptyList()
        val index = languages.indexOf(languageTag.lowercase().substringBefore('-').substringBefore('_'))
        return listOfNotNull(parts.getOrNull(0), parts.getOrNull(index).takeIf { index > 0 })
    }
}
