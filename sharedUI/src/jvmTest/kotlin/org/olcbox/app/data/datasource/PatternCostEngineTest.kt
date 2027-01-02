package org.olcbox.app.data.datasource

import org.olcbox.app.data.model.ListGroupsLimits
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [PatternCost] held against an engine at work, over patterns of every make. */
class PatternCostEngineTest {
    private class Counted(private val text: String) : CharSequence {
        var reads = 0L
            private set
        override val length: Int get() = text.length
        override fun get(index: Int): Char {
            reads++
            return text[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.subSequence(startIndex, endIndex)
        override fun toString(): String = text
    }

    /** Patterns and names out of few characters, so that they meet often. */
    private class Made(private val random: Random) {
        fun pattern(): String = (0..random.nextInt(2)).joinToString("|") { row(3) }

        fun name(most: Int): String = (0 until random.nextInt(most)).map { "aabA ".random(random) }.joinToString("")

        private fun row(depth: Int): String = (0..random.nextInt(3)).joinToString("") { part(depth) }

        private fun part(depth: Int): String {
            val one = when (random.nextInt(if (depth == 0) 10 else 20)) {
                0, 1, 2 -> "a"
                3 -> "b"
                4 -> "A"
                5 -> "."
                6 -> "[ab]"
                7 -> "\\w"
                8 -> "(?i)"
                9 -> return listOf("^", "$", "\\b", "\\B").random(random)
                10 -> "(?=${row(depth - 1)})"
                11 -> "(?!${row(depth - 1)})"
                12 -> "(?<=a|bb|a.)"
                13 -> "(?>${row(depth - 1)})"
                14 -> "(?:|${row(depth - 1)})"
                else -> "(" + (0..random.nextInt(3)).joinToString("|") { row(depth - 1) } + ")"
            }
            return if (one == "(?i)") one else one + listOf("", "", "", "*", "+", "?", "{2}", "{1,3}", "{5}", "{3,}", "*?", "+?", "?+").random(random)
        }
    }

    @Test fun noPatternTakesMoreThanWasSaid() {
        val made = Made(Random(20_270_102))
        var run = 0
        repeat(60_000) {
            val pattern = made.pattern()
            val name = Counted(made.name(16))
            val said = assertNotNull(PatternCost.of(pattern), pattern).steps(name.length)
            if (said > 1_000_000) return@repeat
            Regex(pattern).containsMatchIn(name)
            run++
            // At a word's edge both of its sides are read, and that is one step.
            assertTrue(name.reads <= 2 * said, "$pattern in '$name': ${name.reads} read, $said said")
        }
        assertTrue(run > 25_000, "$run")
    }

    /** On as much of a stack as a thread of the iPhone has. */
    @Test fun whatIsTakenDoesNotGoTooDeep() {
        val made = Made(Random(20_270_103))
        val deepest = (1..20_000).asSequence().map { made.pattern() + "b" }
            .filter { NamePatterns().one(it) != null }
            .sortedByDescending { assertNotNull(PatternCost.of(it)).depth(ListGroupsLimits.NAME) }
            .take(200).toList() + "^((?!HK|JP|US).)*$"
        var failed: Throwable? = null
        var run = 0
        val thread = Thread(null, {
            for (pattern in deepest) {
                runCatching { Regex(pattern).containsMatchIn("a".repeat(ListGroupsLimits.NAME)) }.onFailure { failed = AssertionError(pattern, it) }
                run++
            }
        }, "as on the iPhone", 512 * 1024)
        thread.start()
        thread.join()
        assertNull(failed)
        assertEquals(201, run)
    }
}
