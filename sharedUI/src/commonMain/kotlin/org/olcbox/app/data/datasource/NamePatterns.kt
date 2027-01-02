package org.olcbox.app.data.datasource

import org.olcbox.app.data.model.ListGroupsLimits

/** The patterns of a config read more than [ListGroupsLimits.FILTER_READS] allows. */
internal class FiltersSpent : RuntimeException()

/**
 * The patterns a Clash config looks for in the names of servers: a `filter`, an `exclude-filter`,
 * the changes of an `override`. All those of one config run within one bound: a stranger's patterns
 * do not run for ever. What goes over it is [FiltersSpent].
 */
internal class NamePatterns {
    /** What the patterns may still read. */
    private var reads = ListGroupsLimits.FILTER_READS

    private inner class Counted(private val text: String) : CharSequence {
        override val length: Int get() = text.length
        override fun get(index: Int): Char {
            if (--reads < 0) throw FiltersSpent()
            return text[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.subSequence(startIndex, endIndex)
        override fun toString(): String = text
    }

    /** The patterns of a filter, several separated by a backtick; null when one cannot be run. */
    fun of(written: String): List<Regex>? {
        if (written.length > ListGroupsLimits.PATTERN) return null
        return written.split('`').filter { it.isNotEmpty() }.map { one(it) ?: return null }
    }

    /** The one pattern [written], or null when it cannot be run. */
    fun one(written: String): Regex? {
        if (written.length > ListGroupsLimits.PATTERN || reads < 0 || !cheapToRun(written)) return null
        return runCatching { Regex(written) }.getOrNull()
    }

    /** Whether [pattern] is anywhere in [name], as Clash looks. */
    fun finds(pattern: Regex, name: String): Boolean =
        name.length <= ListGroupsLimits.NAME && pattern.containsMatchIn(Counted(name))

    /** [name] with [target] in the place of every match of [pattern]. */
    fun replaced(pattern: Regex, name: String, target: String): String =
        if (name.length > ListGroupsLimits.NAME) name else pattern.replace(Counted(name)) { filled(target, it) }

    /**
     * [target] with what [match] found in the place of `$1`, `${1}`, `${name}` and `$0` or `$&`, as
     * .NET fills it in, whose expressions Clash's are. What names no group of the pattern stands as it is.
     */
    private fun filled(target: String, match: MatchResult): String = GROUP_IN_TARGET.replace(target) { found ->
        val name = found.groupValues[1].ifEmpty { found.groupValues[2] }
        val number = name.toIntOrNull()
        when {
            found.value == "$$" -> "$"
            found.value == "$&" -> match.value
            number != null -> if (number < match.groups.size) match.groups[number]?.value.orEmpty() else found.value
            // An older Android knows no group by its name.
            else -> runCatching { match.groups[name]?.value.orEmpty() }.getOrDefault(found.value)
        }
    }
}

private val GROUP_IN_TARGET = Regex("\\$(?:\\$|&|([0-9]{1,4})|\\{([A-Za-z0-9_]{1,40})\\})")

/**
 * Whether a filter cannot be made to run for ever: no repeated group but the
 * idiom for "all but these", few unbounded repetitions and few optional parts.
 */
private fun cheapToRun(written: String): Boolean {
    val pattern = withoutAllBut(written)
    var escape = false
    var inClass = false
    var closed = false
    var unbounded = 0
    var optional = 0
    var before = ' '
    for ((at, c) in pattern.withIndex()) {
        if (escape) {
            escape = false
            closed = false
            before = 'a'
            continue
        }
        if (closed && !inClass && (c == '*' || c == '+' || c == '{')) return false
        closed = !inClass && c == ')'
        when (c) {
            '\\' -> escape = true
            '[' -> inClass = true
            ']' -> inClass = false
            '*', '+' -> if (!inClass) unbounded++
            // `{2,}` and `{0,99}` are repetitions too: of as many ways as their ends are apart.
            '{' -> if (!inClass && repeats(pattern, at)) unbounded++
            // After `(` it opens a special group, after a repetition it makes it lazy: neither is optional.
            '?' -> if (!inClass && before !in "(*+?}") optional++
        }
        before = c
    }
    return unbounded <= ListGroupsLimits.FILTER_REPEATS && optional <= ListGroupsLimits.FILTER_OPTIONALS
}

private val TIMES = Regex("\\{([0-9]{1,4}),([0-9]{0,4})\\}")

/** Whether the `{` at [at] of [pattern] may take more than one number of times. */
private fun repeats(pattern: String, at: Int): Boolean {
    val times = TIMES.matchAt(pattern, at) ?: return false
    val (from, to) = times.destructured
    return to.isEmpty() || to.toInt() != from.toInt()
}

/**
 * [pattern] with every `((?!A|B).)*`, as public lists write "all but these",
 * written as `.*`: a look-ahead that cannot repeat and one character walk a
 * name in a straight line. Any other repeated group is left as it is, and refused.
 */
private fun withoutAllBut(pattern: String): String {
    val out = StringBuilder()
    var at = 0
    while (at < pattern.length) {
        val end = allButEnd(pattern, at)
        if (end != null) {
            out.append(".*")
            at = end
        } else {
            // An escaped bracket opens nothing.
            if (pattern[at] == '\\' && at + 1 < pattern.length) out.append(pattern[at++])
            out.append(pattern[at++])
        }
    }
    return out.toString()
}

/** Where the idiom that starts at [from] ends, its repetition included, or null when none starts there. */
private fun allButEnd(pattern: String, from: Int): Int? {
    val head = ALL_BUT.firstOrNull { pattern.startsWith(it, from) } ?: return null
    var at = from + head.length
    var depth = 0
    var inClass = false
    while (at < pattern.length) {
        when (val c = pattern[at]) {
            '\\' -> at++
            '[' -> inClass = true
            ']' -> inClass = false
            '(' -> if (!inClass) depth++
            ')' -> if (!inClass) {
                if (depth == 0) break
                depth--
            }
            '*', '+', '{' -> if (!inClass) return null
        }
        at++
    }
    if (!pattern.startsWith(").)", at)) return null
    val repeat = pattern.getOrNull(at + 3)
    return if (repeat == '*' || repeat == '+') at + 4 else null
}

private val ALL_BUT = listOf("((?!", "(?:(?!")
