package org.olcbox.app.data.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which patterns of a provider's sets reach the core, and how they are written there. */
class NamePatternTest {
    @Test fun thePatternsPeoplesListsHoldAreCarried() {
        // One of each shape the public lists have.
        val carried = listOf(
            "^r+[0-9]+(---|\\.)sn-(2x3|ni5|j5o)\\w{5}\\.googlevideo\\.com$",
            "^adservice\\.google\\.([a-z]{2}|com?)(\\.[a-z]{2})?$",
            ".*\\.example$",
            "(^|\\.)ads?[^.]*\\.",
            "^[a-z]{1,3}[0-9]{2,}\\.example$",
            "^.*?ads+?\\.(a|)$",
            "(?:^|\\.)mail"
        )
        for (pattern in carried.dropLast(1)) {
            val written = NamePattern.carried(pattern)
            assertEquals(pattern.replace("\\w", "[0-9a-zA-Z_]"), written, pattern)
        }
        // A group of any special kind is left out, though this one is harmless.
        assertNull(NamePattern.carried(carried.last()))
    }

    @Test fun classesOfCharactersAreWrittenOutAsAscii() {
        assertEquals("ads[0-9]+", NamePattern.carried("ads\\d+"))
        assertEquals("[0-9.]+", NamePattern.carried("[\\d.]+"))
        assertEquals("[0-9a-zA-Z_\\-]+x", NamePattern.carried("[\\w-]+x"))
        assertEquals("[^ ]+\\.example", NamePattern.carried("\\S+\\.example"))
        assertEquals("[^0-9]", NamePattern.carried("\\D"))
    }

    @Test fun whatEnginesReadDifferentlyIsLeftOut() {
        val left = listOf(
            "", "(?i)ads", "(?=ads)", "(?P<name>ads)", "a(", "a)", "[a", "a]", "[]a]", "[^]a]", "a{", "a{2", "a{,3}", "a{3,2}", "a{65}", "(ab){3}",
            "{2}", "({2})", "a|{2}", ".{64}{64}", "a*{2}", "a**", "a?+", "a*??", "^*", "$?", "*a", "(+a)", "\\", "\\b", "\\p{L}", "\\1", "\\x41", "[\\S]", "[a--b]", "[a&&b]", "[[:alpha:]]", "ads~", "a/b", "а", "a\nb", "x".repeat(257)
        )
        for (pattern in left) assertNull(NamePattern.carried(pattern), pattern)
    }

    /** What is written means what was asked, as this platform reads both. */
    @Test fun theWrittenPatternMatchesWhatTheOriginalDoes() {
        val hosts = listOf("ads1.example", "a-b.example", "r3---sn-2x3abcde.googlevideo.com", "mail.example", "x_y.example", "1.2.example")
        for (pattern in listOf("ads\\d+", "^[\\w-]+\\.example$", "^\\S+\\.example$", "^r+[0-9]+(---|\\.)sn-(2x3|ni5)\\w{5}\\.")) {
            val written = Regex(NamePattern.carried(pattern)!!)
            for (host in hosts) assertEquals(Regex(pattern).containsMatchIn(host), written.containsMatchIn(host), "$pattern on $host")
        }
    }
}
