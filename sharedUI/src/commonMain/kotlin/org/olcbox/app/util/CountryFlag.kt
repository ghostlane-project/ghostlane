package org.olcbox.app.util

/**
 * The flag of a country, from its two-letter code: the two regional indicators
 * a font joins into one picture. Empty for anything that is not the code of a
 * country, or of a territory or a union with a flag of its own: two capitals no
 * font has a flag for are drawn as the same two letters in boxes, beside a name
 * that opens with them already.
 *
 * Every system the app runs on draws one: an iPhone, a Mac and an Android phone
 * with their own font, Windows and a Linux desktop without one with the font
 * their packages carry (`CarriedPictures` in jvmMain).
 */
fun flagOf(countryCode: String): String {
    // What the country is called in every language but the one of its code.
    val code = if (countryCode == "UK") "GB" else countryCode
    if (code !in CODES_WITH_A_FLAG) return ""
    return buildString(4) {
        for (letter in code) {
            // U+1F1E6 and the 25 after it, as the pair of chars each is.
            append(REGIONAL_INDICATOR_LEAD)
            append(REGIONAL_INDICATOR_A_TRAIL + (letter - 'A'))
        }
    }
}

private const val REGIONAL_INDICATOR_LEAD = '\uD83C'
private const val REGIONAL_INDICATOR_A_TRAIL = '\uDDE6'

/** The flags Unicode recommends for general interchange (emoji-sequences.txt, RGI_Emoji_Flag_Sequence), as their codes. */
private val CODES_WITH_A_FLAG: Set<String> = (
    "AC AD AE AF AG AI AL AM AO AQ AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BV BW BY BZ " +
        "CA CC CD CF CG CH CI CK CL CM CN CO CP CR CU CV CW CX CY CZ DE DG DJ DK DM DO DZ EA EC EE EG EH ER ES ET EU " +
        "FI FJ FK FM FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GS GT GU GW GY HK HM HN HR HT HU " +
        "IC ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY " +
        "MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM " +
        "PA PE PF PG PH PK PL PM PN PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ " +
        "TA TC TD TF TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG UM UN US UY UZ VA VC VE VG VI VN VU WF WS XK YE YT ZA ZM ZW"
    ).split(' ').toSet()
