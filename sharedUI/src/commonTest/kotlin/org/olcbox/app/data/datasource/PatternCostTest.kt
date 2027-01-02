package org.olcbox.app.data.datasource

import org.olcbox.app.data.model.ListGroupsLimits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What a filter may cost, told before it is run. */
class PatternCostTest {
    private fun cost(pattern: String): PatternCost = assertNotNull(PatternCost.of(pattern), pattern)

    private fun steps(pattern: String, length: Int = ListGroupsLimits.LONG_NAME) = cost(pattern).steps(length)

    private fun taken(pattern: String) = NamePatterns().one(pattern) != null

    private fun told(pattern: String) = PatternCost.of(pattern)?.let { "$pattern: ${it.steps(ListGroupsLimits.LONG_NAME)}, ${it.depth(ListGroupsLimits.NAME)}" }

    @Test fun theWaysOfWhatFollowsMultiply() {
        // One at each of the ten characters, and one at the end.
        assertEquals(11.0, steps("a", 10))
        // From the start alone: the other places are left at once.
        assertEquals(12.0, steps("^a", 10))
        assertTrue(steps(".*a.*b") > 10 * steps(".*a"))
        // At one place only one of them can go on; two that begin alike may both.
        assertTrue(steps("^x(Hong|Kong)+z") * 100 < steps("^x(Hong|hong)+z"))
        // A condition answered once is not asked again for what follows it.
        assertTrue(steps("^(?=.*(a|b))(?!.*(c|d)).*$") < 2_000)
    }

    @Test fun whatNobodyWaitsForIsRefused() {
        for (dear in listOf(
            "(a+)+b", "(a*)*b", "(a|a)+b", "(a|ab)*c", "(.*a){12}", "(?:a?){30}b", "(a|a)".repeat(60) + "z", "a?".repeat(60) + "z",
            "(\\w|a)".repeat(60), ".*.*.*.*z", ".{0,99}.{0,99}.{0,99}.{0,99}z", "(?=(a+)+b)a", "(?<!(a+)+)b", "(?i)(A|a)+\\b!", "(a|A){20}z",
            "((a|b)*a){3,9}c",
            // What takes nothing fits as often as it is asked for, and what follows it is still to be paid.
            "(\\b){50}(a+)+c", "(?:){60}(a+)+c", "(?:a|){41}(b+)+c", "^(?:^){99}(a+)+c",
            // One letter to an engine that passes over the case.
            "(?i)(ſ|s){20}z", "(?i)(ß|s)+x", "(?i)(ﬀ|f)+x", "(?i)(𐐀|𐐨)+x"
        )) assertTrue(!taken(dear), told(dear))
    }

    /** What leads to the first character of each is gone through whether the character is there or not. */
    @Test fun everyWayThatIsTriedIsCounted() {
        val lands = (0..25).map { 'a' + it }
        fun each(part: (Char) -> String) = lands.joinToString("|", transform = part)
        assertTrue(steps("(${each { "(?=.*x)$it" }})+") > 20 * steps("((?=.*x)a)+"))
        assertTrue(steps("(${each { "\\b\\b\\b$it" }})z") > 20 * steps("(\\b\\b\\ba)z"))
        assertTrue(steps("(${each { a -> "(${each { "$a$it" }})" }})z") > 20 * steps("(${each { "$it" }})z"))
        assertTrue(steps("[${lands.joinToString("").repeat(20)}]") > 20 * steps("[a]"))
        // What is to stand before a place is tried from wherever it may have begun.
        assertTrue(steps("(?<!abc)d", 100) > 20 * steps("(?!abc)d", 100))
    }

    /** As people write them: for a land, for all but some lands, by how much of the traffic a server counts. */
    @Test fun whatConfigsWriteIsRun() {
        for (pattern in listOf(
            "(?i)🇩🇪|DE|Germany|Frankfurt|德国",
            "^((?!HK|JP|US).)*$",
            "(?i)^((?!(DIRECTLY|Hong Kong|HongKong|🇭🇰|香港|${(10..99).joinToString("|") { "land$it" }})).)*$",
            "^(?=.*((?i)🇭🇰|香港|(\\b(HK|HKG|Hong)(\\d+)?\\b)))(?!.*((?i)trial|game|(\\b(TEST)\\b))).*$",
            "^(?!.*(?i)(${(10..260).joinToString("|") { "land$it" }})).*$",
            "(?i)(^(?!.*(?:left|until)).*(?:(?<![\\d.])0(\\.[0-5]|[*xX×]))|^(?!.*(?:app|site)).*download|cheap|(?<![A-Za-z])free(?![A-Za-z]))",
            "^(?i).*(?<![0-9.])(x(1\\.[5-9]\\d*|[2-9](\\.\\d+)?|10(\\.0+)?)|(1\\.[5-9]\\d*|[2-9](\\.\\d+)?|10(\\.0+)?|best)x).*$",
            "IPLC-(.*?)倍", "(?<land>[A-Z]{2})-\\d{2,}", "[\\[(【]?VIP[\\])】]?", "\\p{L}+ \\x{1F1E9}\\u0041", "(ab)+c", "\\$1|\\.com",
        )) assertTrue(taken(pattern), told(pattern))
    }

    /** Each of several repeats has only the characters the others leave it: a filter may have a few of them. */
    @Test fun repeatsInARowShareTheText() {
        for (few in listOf("a.*b.*c.*d", "HK.*IPLC.*GPT.*x", ".*HK.*IPLC.*", "(HK|香港).*(IPLC|IEPL).*(01|02)")) assertTrue(taken(few), told(few))
        for (many in listOf("a.*b.*c.*d.*e", "a(.*)b(.*)c(.*)d(.*)e")) assertTrue(!taken(many), told(many))
        assertTrue(steps("^(a+)*b") > 1e12, "what repeats a repeat has all its ways")
    }

    /** People write a filter so that it takes the whole name, where a part of it is enough to be found by. */
    @Test fun whatStandsOnEitherSideOfAFilterCostsNothing() {
        for ((written, looked) in listOf(
            ".*(HK|香港).*(IPLC|IEPL).*" to "(HK|香港).*(IPLC|IEPL)", "(?i).*us.*premium.*" to "(?i)us.*premium",
            "(.*)(HK)(.*)(IPLC)(.*)" to "(HK)(.*)(IPLC)", ".*\\|.*\\|.*" to "\\|.*\\|", "(?:.*?)a.*?" to "a", ".*.*a" to "a",
            ".*HK.*|.*JP.*" to "HK|JP", ".*" to "", ".*|a" to "|a",
            // Of these a part is no longer what it was, or a group another one.
            "(.*)a\\1" to "(.*)a\\1", ".*+a" to ".*+a", "[.*]a" to "[.*]a", "^.*a.*$" to "^.*a.*$",
            "(.*a.*)" to "(.*a.*)", "a?+b" to "a?+b", "a{2,}b" to "a{2,}b",
            // So is what may be there or not, and once is enough of what may be there more often.
            "a.+" to "a.", "\\.*a" to "a", "\\d*HK\\d+" to "HK\\d", "x?(HK)+" to "(HK)", "(?i)a??b++" to "(?i)b", "a+b+" to "ab"
        )) {
            assertEquals(looked, PatternCost.looked(written), written)
            for (name in listOf("", "a", "🇭🇰 HK 01 IPLC", "IPLC HK", "香港 | IEPL | 2", "US premium", "us", "JP", "aa", ".a", "..a", "*a")) {
                assertEquals(Regex(written).containsMatchIn(name), Regex(looked).containsMatchIn(name), "$written in $name")
            }
        }
        for (filter in listOf(
            ".*(HK|香港).*(IPLC|IEPL).*", ".*HK.*IPLC.*", "(?i).*us.*premium.*", "(.*)(HK)(.*)(IPLC)(.*)", ".*\\|.*\\|.*", "\\w+ \\w+ \\d+"
        )) assertNotNull(NamePatterns().of(filter), told(filter))
        // All of a large list's filters, each over each of its servers.
        val patterns = NamePatterns()
        repeat(40) { group ->
            val filter = assertNotNull(patterns.of(".*(香港|HK|Hong Kong|$group).*"))
            repeat(2_000) { patterns.finds(filter.single(), "🇭🇰 Hong Kong premium line $it") }
        }
    }

    /** What an override makes of a name is a name: a target says it again for every character of it. */
    @Test fun aNameDoesNotGrowWithoutEnd() {
        val patterns = NamePatterns()
        val name = "x".repeat(ListGroupsLimits.NAME)
        fun replaced(pattern: String, name: String, target: String) = patterns.replaced(assertNotNull(patterns.one(pattern)), name, target)
        assertEquals(name, replaced("(?=(.*))", name, "$1".repeat(100)))
        assertEquals("a", replaced(".", "a", "b".repeat(ListGroupsLimits.NAME + 1)))
        assertEquals("b".repeat(ListGroupsLimits.NAME), replaced(".", "a", "b".repeat(ListGroupsLimits.NAME)))
        assertEquals("[1] [2] x", replaced("(\\d)", "1 2 x", "[$1]"))
        assertEquals("-a-b-", replaced("", "ab", "-"))
    }

    /** An engine that goes on by calling itself has a call open for every part of every repeat. */
    @Test fun whatGoesTooDeepIsRefused() {
        val brackets = "(".repeat(20) + "a" + ")".repeat(20)
        assertTrue(taken(brackets), told(brackets))
        for (deep in listOf("$brackets*", "(?:${"\\b".repeat(12)}a)+", "(?:${"(?=a)".repeat(12)}a)*", "^".repeat(2_100), "(?:a(?:a(?:b)*)*)*")) {
            assertTrue(!taken(deep), told(deep))
            assertTrue(cost(deep).depth(ListGroupsLimits.NAME) > ListGroupsLimits.LOOK_DEPTH, told(deep))
        }
        // What is asked aside is over when the next repeat begins.
        assertTrue(cost("((?!${"(a|b)c".repeat(30)}).)*").depth(200) < 1_300)
    }

    /** A name longer than most is told for by itself: this one costs nothing until there are 41 of them. */
    @Test fun theLengthOfTheNameCounts() {
        assertTrue(taken("a{41}(b+)+c"))
        assertTrue(steps("a{41}(b+)+c", 100) > ListGroupsLimits.FILTER_STEPS)
        // And however much it is, it stays a number.
        for (endless in listOf("a{41}^(b+)+c", "(a|a){9999}^(b|b){9999}", "((((a|a){9999}){9999}){9999}){9999}^a", "((a+)+)+((b+)+)+")) {
            assertTrue(steps(endless, 200) >= 0, endless)
            assertTrue(cost(endless).depth(200) >= 0, endless)
        }
    }

    @Test fun allFiltersOfAListHaveOneBound() {
        val patterns = NamePatterns()
        val long = "|ab".repeat((ListGroupsLimits.FILTER - 3) / 3) + "|"
        assertEquals(ListGroupsLimits.FILTER, "100$long".length)
        assertEquals(ListGroupsLimits.FILTERS / ListGroupsLimits.FILTER, (100..199).count { patterns.one("$it$long") != null })
        // One that is known already is there for every group that writes it.
        assertNotNull(patterns.one("100$long"))
        assertNull(NamePatterns().one("1000$long"))
    }

    /** One that takes no steps to speak of is work all the same, over every name and for every group. */
    @Test fun noLookIsFree() {
        val patterns = NamePatterns()
        val nothing = assertNotNull(patterns.one("(?i)"))
        var looks = 0
        assertFailsWith<FiltersSpent> { repeat(3_000_000) { patterns.finds(nothing, ""); looks++ } }
        // And there are enough of them: two hundred groups, each over two thousand names.
        assertTrue(looks > 400_000, "$looks")
    }

    @Test fun whatEnginesReadInTwoWaysIsNotGuessedAt() {
        for (pattern in listOf(
            "a**", "*a", "a{2", "a{2}{3}", "(a", "a)", "[a", "[]a]", "[^]a]", "\\", "\\Qa+\\E", "[\\Qa]+\\E]", "(?x) a # b", "(?m)^a",
            "(?#a)b", "\\X", "\\G", "(?", "a{09999999}", "a{1,99999}", "(".repeat(40) + "a" + ")".repeat(40)
        )) assertNull(PatternCost.of(pattern), pattern)
        // And what is no pattern to the engine stays none.
        assertNull(NamePatterns().one("[z-a]"))
    }
}
