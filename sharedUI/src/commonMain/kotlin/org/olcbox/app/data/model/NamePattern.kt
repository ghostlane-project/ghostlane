package org.olcbox.app.data.model

/**
 * The patterns of names a provider's sets may hold.
 *
 * The core refuses a whole configuration over one pattern its engine does not
 * read, and the tunnel with it. So a pattern goes to the core only in the part
 * of the language every engine reads the same way, and one outside it is left
 * out: groups, alternatives, classes, `^ $ . ? * +` and counted repeats.
 */
object NamePattern {
    private const val MAX_LENGTH = 256
    private const val MAX_REPEAT = 64
    private const val PLAIN = "._-,:"
    private const val ESCAPED = "\\.^$|()[]{}?*+-"

    /**
     * [pattern] as it is written for the core, or null when it is not carried.
     * `\d`, `\w` and `\s` are written out as the ASCII they mean in a host name:
     * by themselves they are every digit and letter of Unicode, which a phone's
     * tunnel pays for in memory and no host name has.
     */
    fun carried(pattern: String): String? {
        if (pattern.isEmpty() || pattern.length > MAX_LENGTH) return null
        val written = StringBuilder(pattern.length)
        var at = 0
        var inClass = false
        // What a repeat would stand behind: engines part over one that has nothing to repeat, or another repeat.
        var before = Before.Nothing
        while (at < pattern.length) {
            val c = pattern[at]
            when {
                c == '\\' -> {
                    val next = pattern.getOrNull(at + 1) ?: return null
                    val set = when (next) {
                        'd' -> "0-9"
                        'w' -> "0-9a-zA-Z_"
                        's' -> " "
                        else -> null
                    }
                    when {
                        set != null -> {
                            if (inClass) written.append(set) else written.append('[').append(set).append(']')
                            // After a range a bare hyphen would begin another.
                            if (inClass && pattern.getOrNull(at + 2) == '-') {
                                written.append("\\-")
                                at++
                            }
                        }
                        next == 'S' && !inClass -> written.append("[^ ]")
                        next == 'D' && !inClass -> written.append("[^0-9]")
                        next in ESCAPED -> written.append('\\').append(next)
                        else -> return null
                    }
                    if (!inClass) before = Before.Atom
                    at += 2
                    continue
                }
                inClass -> when {
                    c == ']' -> {
                        inClass = false
                        before = Before.Atom
                    }
                    // Two hyphens in a class are an operator to one engine and a range to another.
                    c == '-' && pattern.getOrNull(at + 1) == '-' -> return null
                    c.isPlain() || c in "$?*+(){}|" -> Unit
                    else -> return null
                }
                c == '[' -> {
                    inClass = true
                    written.append(c)
                    if (pattern.getOrNull(at + 1) == '^') {
                        written.append('^')
                        at++
                    }
                    // An empty class, or one that begins with its own end, is read differently by engines.
                    if (pattern.getOrNull(at + 1) == ']') return null
                    at++
                    continue
                }
                // `(?…` begins a flag, a name or a look around.
                c == '(' -> {
                    if (pattern.getOrNull(at + 1) == '?') return null
                    before = Before.Nothing
                }
                c == ')' -> before = Before.Group
                c == '|' || c == '^' || c == '$' -> before = Before.Nothing
                c == '?' && before == Before.Repeat -> before = Before.Nothing
                c == '?' || c == '*' || c == '+' -> {
                    if (before != Before.Atom && before != Before.Group) return null
                    before = Before.Repeat
                }
                c == '{' -> {
                    val end = pattern.indexOf('}', at)
                    // A counted repeat of a group multiplies what is inside it.
                    if (end < 0 || before != Before.Atom || !repeatCarried(pattern.substring(at + 1, end))) return null
                    before = Before.Repeat
                    written.append(pattern, at, end + 1)
                    at = end + 1
                    continue
                }
                c == ']' || c == '}' -> return null
                c.isPlain() -> before = Before.Atom
                else -> return null
            }
            written.append(c)
            at++
        }
        if (inClass) return null
        val text = written.toString()
        return text.takeIf { runCatching { Regex(it) }.isSuccess }
    }

    private enum class Before { Nothing, Atom, Group, Repeat }

    private fun repeatCarried(count: String): Boolean {
        val bounds = count.split(',')
        if (bounds.size > 2 || bounds[0].isEmpty()) return false
        val numbers = bounds.filter { it.isNotEmpty() }.map { it.toIntOrNull() ?: return false }
        return numbers.all { it in 0..MAX_REPEAT } && (numbers.size < 2 || numbers[0] <= numbers[1])
    }

    private fun Char.isPlain(): Boolean =
        this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || this in PLAIN
}
