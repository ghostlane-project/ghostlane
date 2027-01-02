package org.olcbox.app.data.datasource

import org.olcbox.app.data.model.ListGroupsLimits

/** The patterns of a config would take more steps than [ListGroupsLimits.FILTER_STEPS], or an engine gave one up. */
internal class FiltersSpent : RuntimeException()

/** A pattern that may be run. */
internal class NamePattern(val regex: Regex, private val cost: PatternCost) {
    private val steps = HashMap<Int, Double>()

    /** The most steps a look at a name of [length] characters takes. */
    fun steps(length: Int): Double = steps.getOrPut(length) { cost.steps(length) }
}

/**
 * The patterns a Clash config looks for in the names of servers: a `filter`, an `exclude-filter`,
 * the changes of an `override`. A stranger wrote them, so what they may cost is known before they are
 * run ([PatternCost]). One that is too dear by itself is refused; all those of one config run within one
 * bound, and what goes over it is [FiltersSpent].
 */
internal class NamePatterns {
    private var left = ListGroupsLimits.FILTER_STEPS
    private var room = ListGroupsLimits.FILTERS

    /** Groups of one region write one filter many times over. */
    private val known = HashMap<String, NamePattern?>()

    /** The patterns of a filter, several separated by a backtick; null when one cannot be run. */
    fun of(written: String): List<NamePattern>? {
        if (written.length > ListGroupsLimits.FILTER) return null
        return written.split('`').filter { it.isNotEmpty() }.map { one(PatternCost.looked(it) ?: return null) ?: return null }
    }

    /** The one pattern [written], or null when it cannot be run. */
    fun one(written: String): NamePattern? {
        if (written !in known) known[written] = read(written)
        return known[written]
    }

    private fun read(written: String): NamePattern? {
        if (written.length > minOf(ListGroupsLimits.FILTER, room)) return null
        room -= written.length
        val cost = PatternCost.of(written) ?: return null
        val fine = cost.steps(ListGroupsLimits.LONG_NAME) <= ListGroupsLimits.LOOK_STEPS &&
            cost.depth(ListGroupsLimits.NAME) <= ListGroupsLimits.LOOK_DEPTH
        return if (fine) runCatching { Regex(written) }.getOrNull()?.let { NamePattern(it, cost) } else null
    }

    private fun <T> look(pattern: NamePattern, name: String, run: () -> T): T {
        left -= ListGroupsLimits.LOOK_ITSELF + pattern.steps(name.length)
        return if (left < 0) throw FiltersSpent() else runCatching(run).getOrElse { throw FiltersSpent() }
    }

    /** Whether [pattern] is anywhere in [name], as Clash looks. */
    fun finds(pattern: NamePattern, name: String): Boolean =
        name.length <= ListGroupsLimits.NAME && look(pattern, name) { pattern.regex.containsMatchIn(name) }

    /** [name] with [target] in the place of every match of [pattern]; as it is where that would be longer than a name may be. */
    fun replaced(pattern: NamePattern, name: String, target: String): String {
        if (name.length > ListGroupsLimits.NAME) return name
        // Each look goes on where the one before it ended: together they are one.
        return look(pattern, name) {
            val changed = StringBuilder()
            var at = 0
            for (match in pattern.regex.findAll(name)) {
                changed.append(name, at, match.range.first).append(filled(target, match))
                at = match.range.last + 1
                if (changed.length > ListGroupsLimits.NAME) return@look name
            }
            changed.append(name, at, name.length).toString().takeIf { it.length <= ListGroupsLimits.NAME } ?: name
        }
    }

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
