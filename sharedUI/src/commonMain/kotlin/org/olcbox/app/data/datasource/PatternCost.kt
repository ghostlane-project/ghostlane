package org.olcbox.app.data.datasource

import kotlin.math.pow

/**
 * The most a look for a pattern can cost, told from how the pattern is written and before anything runs
 * it. The engines of Android, the JVM and iOS try one way after another, and a few dozen characters can
 * be written so that the ways are more than anybody waits for. Counting what an engine reads does not
 * help: Android's copies the text into native code first, where nothing counts nor stops it.
 *
 * Each part is known by the ways it may fit from one place, which multiply with those of what follows
 * it, and by the steps to go through them all. The real numbers are the same or lower.
 */
internal class PatternCost private constructor(private val whole: Part) {
    /** Steps to look for it in a text of [length] characters: it may begin at each of them, and at the end. */
    fun steps(length: Int): Double = whole.tries(length, false).steps + length * whole.tries(length, true).steps

    /** How many calls are open at once in an engine that goes on by calling itself, as the one of iOS. */
    fun depth(length: Int): Double = whole.tries(length, false).let { it.open + it.aside }

    companion object {
        /** Null for a pattern that is none, or has in it what not every engine reads alike. */
        fun of(pattern: String): PatternCost? = try {
            PatternCost(PatternReader(pattern).read())
        } catch (_: NotKnown) {
            null
        }

        /**
         * [pattern] as it is looked for anywhere in a name: without what may be there or not on either side of
         * it, as `.*`, and with the last of `\d+` once. It is found in the same names, and what was there
         * multiplies what it costs. Null where [of] is.
         */
        fun looked(pattern: String): String? = try {
            PatternReader(pattern).apply { read() }.looked()
        } catch (_: NotKnown) {
            null
        }
    }
}

private class NotKnown : RuntimeException()

/** More than anything is allowed, and still a number when it is multiplied by itself. */
private const val ENDLESS = 1e100

/**
 * What it is to try a part from one place: the [ways] it may fit and the [steps] to go through them.
 * Of an engine's calls those that stay [open] under what follows, and those made [aside], over by then.
 */
private class Tries(ways: Double, steps: Double, open: Double = 1.0, val aside: Double = 0.0) {
    val ways = minOf(ways, ENDLESS)
    val steps = minOf(steps, ENDLESS)
    val open = minOf(open, ENDLESS)
}

private class Part(
    /** What it begins with, one of these characters, without their case. Null where it may be any, or none. */
    val begins: Set<Int>?,
    /** Steps to see that none of them is there. */
    val misses: Int,
    /** Whether it may fit and take nothing. */
    val empty: Boolean,
    /** One character: engines go over a row of them without a call for each. */
    val single: Boolean = false,
    /** Whether it fits in one way at most from one place. */
    val sure: Boolean = false,
    /** Whether all its ways are how many times a part that is [sure] stands there, one or more characters each. */
    val goes: Boolean = false,
    /** By the length of the text, and whether the place is a later one than its start. */
    val tries: (length: Int, later: Boolean) -> Tries
)

private val ONE = Tries(1.0, 1.0)
private val NONE = Tries(0.0, 1.0)
private val ANY = Part(null, 1, empty = false, single = true, sure = true) { _, _ -> ONE }

/** A condition on the place, as `\b` and `$`. */
private val PLACE = Part(null, 1, empty = true, sure = true) { _, _ -> ONE }
private val START = Part(null, 1, empty = true, sure = true) { _, later -> if (later) NONE else ONE }

/** What a group took, once more. */
private val AGAIN = Part(null, 1, empty = true, sure = true) { length, _ -> Tries(1.0, length + 1.0) }

private fun row(parts: List<Part>): Part {
    parts.singleOrNull()?.let { return it }
    val first = parts.firstOrNull()
    return Part(first?.begins, first?.misses ?: 0, parts.all { it.empty }, sure = parts.all { it.sure }) { length, later ->
        var ways = 1.0
        var going = 0
        var steps = 0.0
        var open = 0.0
        var aside = 0.0
        var moved = later
        for (part in parts) {
            // What stands behind a part that cannot fit is never come to.
            if (ways == 0.0) break
            val tries = part.tries(length, moved)
            steps += ways * tries.steps
            // Of several that go as far as they can each has only what the others leave: together they have as
            // many ways as the text has places to part it at, and not that many each.
            val together = (length + going + 1.0) / (going + 1)
            val goes = part.goes && tries.ways * 2 > length
            if (goes) going++
            ways = minOf(ways * if (goes) together else tries.ways, ENDLESS)
            open += tries.open
            aside = maxOf(aside, tries.aside)
            moved = moved || !part.empty
        }
        Tries(ways, steps, open, aside)
    }
}

private fun choice(parts: List<Part>): Part {
    parts.singleOrNull()?.let { return it }
    // Of those that begin with a character only the ones go on that begin with the one that is there.
    val (told, others) = parts.partition { it.begins != null }
    val alike = told.flatMap { part -> part.begins.orEmpty().map { it to part } }
        .groupBy({ it.first }, { it.second }).values.distinct()
    val misses = parts.size + told.sumOf { it.misses }
    return Part(
        begins = if (others.isEmpty()) told.flatMapTo(HashSet()) { it.begins.orEmpty() } else null,
        misses = misses,
        empty = parts.any { it.empty }
    ) { length, later ->
        val tries = parts.associateWith { it.tries(length, later) }
        fun most(of: (Tries) -> Double): Double {
            fun sum(some: List<Part>) = some.sumOf { of(tries.getValue(it)) }
            return sum(others) + (alike.maxOfOrNull(::sum) ?: 0.0)
        }
        Tries(most { it.ways }, misses + most { it.steps }, 1 + tries.values.maxOf { it.open }, tries.values.maxOf { it.aside })
    }
}

/** `(?=…)`, `(?<!…)` and the like: once answered it is not asked again from its place. */
private fun around(inner: Part, behind: Boolean) = Part(null, 1, empty = true, sure = true) { length, later ->
    // What stands behind the place is tried from every place it may have begun at.
    val tries = inner.tries(length, later && !behind)
    Tries(1.0, 1 + (if (behind) length + 1 else 1) * tries.steps, aside = tries.open + tries.aside)
}

/** `(?>…)`: the first way it fits is the only one. */
private fun once(inner: Part) = Part(inner.begins, inner.misses, inner.empty, sure = true) { length, later ->
    val tries = inner.tries(length, later)
    Tries(minOf(tries.ways, 1.0), 1 + tries.steps, aside = tries.open + tries.aside)
}

private fun brackets(inner: Part) = Part(inner.begins, inner.misses, inner.empty, sure = inner.sure, goes = inner.goes) { length, later ->
    val tries = inner.tries(length, later)
    Tries(tries.ways, 1 + tries.steps, 2 + tries.open, tries.aside)
}

/** [inner] from [least] to [most] times; null for as often as it fits. */
private fun times(inner: Part, least: Int, most: Int?) =
    Part(
        inner.begins.takeIf { least > 0 }, inner.misses, least == 0 || inner.empty,
        sure = inner.sure && least == most, goes = inner.sure && !inner.empty
    ) { length, later ->
        val tries = inner.tries(length, later)
        // Each time takes a character. What may take none goes as often as it must, and a little more.
        val room = if (inner.empty) least + length + 1 else length
        val top = minOf(most ?: room, room)
        // Where the text ends it, the one too many is tried as well.
        val tried = if (most == null || most > top) top + 1 else top
        Tries(
            ways = if (top < least) 0.0 else tries.ways.pow(least) * powers(tries.ways, top - least + 1),
            steps = 1 + powers(tries.ways, tried) * tries.steps,
            open = if (inner.single) 1.0 else 1 + top * (1 + tries.open),
            aside = tries.aside
        )
    }

/** 1 + [ways] + [ways]² and so on, [count] numbers in all. */
private fun powers(ways: Double, count: Int): Double =
    if (ways == 1.0) count.toDouble() else (ways.pow(count) - 1) / (ways - 1)

/** Anything, in brackets, as people put it on either side of what they look for. */
private val ANYTHING = setOf("(.*)", "(.*?)", "(?:.*)", "(?:.*?)")

/** A part as it is written, and behind it how often. */
private class Place(val from: Int, val times: Int, val end: Int)

/** Reads a pattern into its parts, as far as every engine has the same understanding of it. */
private class PatternReader(private val text: String) {
    private var at = 0

    /** What the whole, or one of its alternatives, can do without at its beginning and its end. */
    private val sides = mutableListOf<IntRange>()

    /** Whether a group is asked for by its number, which is another one once a group is gone. */
    private var counted = false

    /** The text without its [sides]. */
    fun looked(): String = if (counted || sides.isEmpty()) text else buildString {
        var from = 0
        for (side in sides.sortedBy { it.first }) {
            append(text, from, side.first)
            from = side.last + 1
        }
        append(text, from, text.length)
    }

    fun read(): Part {
        val whole = alternatives(0)
        if (at < text.length) throw NotKnown()
        return whole
    }

    private fun alternatives(depth: Int): Part {
        if (depth > MAX_DEPTH) throw NotKnown()
        val parts = mutableListOf(sequence(depth))
        while (take('|')) parts += sequence(depth)
        return choice(parts)
    }

    private fun sequence(depth: Int): Part {
        val parts = mutableListOf<Part>()
        val places = mutableListOf<Place>()
        while (at < text.length && text[at] != '|' && text[at] != ')') {
            val from = at
            val part = part(depth) ?: continue
            val times = at
            parts += repeated(part)
            places += Place(from, times, at)
        }
        if (depth == 0) places.drop(leave(places, last = false)).let { leave(it.asReversed(), last = true) }
        return row(parts)
    }

    /**
     * Notes in [sides] what of [places], gone through from one side of an alternative, it is found without, and
     * says how many of them are done with. What takes all it can and gives none back may be needed in front.
     */
    private fun leave(places: List<Place>, last: Boolean): Int {
        for ((index, place) in places.withIndex()) {
            val often = text.substring(place.times, place.end)
            val how = if (last) often.take(1) else often.removeSuffix("?").ifEmpty { often }
            when {
                how == "*" || how == "?" || often.isEmpty() && text.substring(place.from, place.end) in ANYTHING ->
                    sides += place.from until place.end
                how == "+" -> {
                    sides += place.times until place.end
                    return index + 1
                }
                else -> return index
            }
        }
        return places.size
    }

    private fun take(c: Char): Boolean = (at < text.length && text[at] == c).also { if (it) at++ }

    private fun next(): Char = if (at < text.length) text[at++] else throw NotKnown()

    private fun repeated(part: Part): Part {
        val again = when {
            take('*') -> times(part, 0, null)
            take('+') -> times(part, 1, null)
            take('?') -> times(part, 0, 1)
            at < text.length && text[at] == '{' -> {
                val written = TIMES.matchAt(text, at) ?: throw NotKnown()
                at += written.value.length
                val (least, comma, most) = written.destructured
                times(part, least.toInt(), if (comma.isEmpty()) least.toInt() else most.ifEmpty { null }?.toInt())
            }
            else -> return part
        }
        // Lazy or possessive: the same ways in another order, or fewer.
        if (!take('?')) take('+')
        if (at < text.length && text[at] in "*+?{") throw NotKnown()
        return again
    }

    /** One part, or null for a word to the engine that is none, as `(?i)`. */
    private fun part(depth: Int): Part? = when (val c = next()) {
        '^' -> START
        '$' -> PLACE
        '.' -> ANY
        '\\' -> escaped()
        '[' -> oneOf()
        '(' -> group(depth)
        '*', '+', '?', '{' -> throw NotKnown()
        else -> character(c)
    }

    /**
     * A character, known for what it begins with where no engine takes another for it but for its case:
     * asked to pass over the case, Android's finds `ß` in `SS` and `ﬁ` in `fi`.
     */
    private fun character(c: Char): Part {
        val low = text.getOrNull(at)?.takeIf { c.isHighSurrogate() && it.isLowSurrogate() }
        if (low != null) at++
        val begins = when {
            // Of those written with two the pictures and flags have no case, the letters of some scripts do.
            low != null -> if (c >= '\uD83C') c.code shl 16 or low.code else null
            c.code < 128 || c in '\u0400'..'\u045F' -> c.lowercaseChar().code
            c.category == CharCategory.OTHER_LETTER || !c.isLetter() && c.uppercaseChar() == c.lowercaseChar() -> c.code
            else -> null
        }
        return Part(begins?.let(::setOf), 1, empty = false, single = true, sure = true) { _, _ -> ONE }
    }

    private fun escaped(): Part = when (val c = next()) {
        'A' -> START
        'b', 'B', 'z', 'Z' -> PLACE
        'd', 'D', 'w', 'W', 's', 'S', 'h', 'H', 'v', 'V', 't', 'n', 'r', 'f', '0' -> ANY
        'p', 'P' -> ANY.also { if (take('{')) passTo('}') else next() }
        'x' -> ANY.also { if (take('{')) passTo('}') else repeat(2) { next() } }
        'u' -> ANY.also { repeat(4) { next() } }
        in '1'..'9' -> AGAIN.also { counted = true }
        in 'a'..'z', in 'A'..'Z' -> throw NotKnown()
        else -> character(c)
    }

    private fun passTo(end: Char) {
        while (next() != end) Unit
    }

    /** A class of characters, which may have others in it. A long one is gone through for each look at a character. */
    private fun oneOf(): Part {
        val from = at
        var depth = 1
        var first = true
        while (depth > 0) {
            when (next()) {
                '\\' -> next().let { if ((it in 'a'..'z' || it in 'A'..'Z') && it !in "dDwWsShHvVtnrfpPxu") throw NotKnown() }
                '[' -> {
                    depth++
                    first = true
                    continue
                }
                // Right behind the `[` it is a character to one engine and the end to another.
                ']' -> if (first) throw NotKnown() else depth--
                '^' -> if (first) continue
            }
            first = false
        }
        val tries = Tries(1.0, 1 + (at - from) / 10.0)
        return Part(null, 1, empty = false, single = true, sure = true) { _, _ -> tries }
    }

    private fun group(depth: Int): Part? {
        if (!take('?')) return closed(depth)
        var c = next()
        return when (c) {
            ':' -> closed(depth)
            '=', '!' -> around(closed(depth), behind = false)
            '>' -> once(closed(depth))
            '<' -> if (take('=') || take('!')) around(closed(depth), behind = true) else {
                passTo('>')
                closed(depth)
            }
            else -> {
                // Of the words to the engine those that change nothing of where a part begins and ends.
                while (c in "isu-") c = next()
                when (c) {
                    ')' -> null
                    ':' -> closed(depth)
                    else -> throw NotKnown()
                }
            }
        }
    }

    private fun closed(depth: Int): Part = brackets(alternatives(depth + 1)).also { if (!take(')')) throw NotKnown() }

    private companion object {
        /** Deeper than any pattern a person writes. */
        const val MAX_DEPTH = 30
        val TIMES = Regex("\\{([0-9]{1,4})(?:(,)([0-9]{0,4}))?\\}")
    }
}
