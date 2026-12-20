package org.olcbox.app.net

import org.olcbox.app.data.model.RoutingSettings

/** The list of "Your rules" an entry is sent to. */
enum class RuleSide { Direct, Tunnel }

/** What an entry is, as the list names it: a site (a domain and its subdomains) or an address (one IP or a range). */
enum class RuleKind { Site, Address }

val RoutingRule.kind: RuleKind get() = if (this is RoutingRule.Cidr) RuleKind.Address else RuleKind.Site

/**
 * What came of one press of "Add": the settings with the entries put in, how many
 * were new, how many moved over from the other list, how many were in the list
 * already, and the pieces of the text that are neither a site nor an address,
 * written as they were typed.
 */
data class RulesAdded(
    val settings: RoutingSettings,
    val added: Int,
    val moved: Int,
    val already: Int,
    val unclear: List<String>
) {
    /** Entries that were understood, whatever came of them. */
    val understood: Int get() = added + moved + already

    /** What stays in the field to be corrected: one piece to a line. */
    val remainder: String get() = unclear.joinToString("\n")
}

object RulesInput {
    /**
     * The pieces of [text]: split at new lines, commas, semicolons and spaces, so a
     * list can be pasted as it stands. Empty pieces are dropped, order is kept, and
     * a piece typed twice stays once.
     */
    fun pieces(text: String): List<String> =
        text.split('\n', '\r', '\t', ',', ';', ' ', ' ', '、', '，', '；', '،', '؛')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    /** [text]'s entries put in the list of [side], where [RoutingRule.parse] reads them; the rest comes back as [RulesAdded.unclear]. */
    fun add(settings: RoutingSettings, side: RuleSide, text: String): RulesAdded {
        var now = settings
        var added = 0
        var moved = 0
        var already = 0
        val unclear = mutableListOf<String>()
        val seen = mutableSetOf<RoutingRule>()
        for (piece in pieces(text)) {
            val rule = RoutingRule.parse(piece)
            if (rule == null) {
                unclear += piece
                continue
            }
            // Two spellings of one entry (`Example.com`, `https://example.com/`) are one entry.
            if (!seen.add(rule)) continue
            val here = if (side == RuleSide.Direct) now.directRules else now.tunnelRules
            val there = if (side == RuleSide.Direct) now.tunnelRules else now.directRules
            if (rule.text in here) {
                already++
                continue
            }
            if (rule.text in there) moved++ else added++
            now = if (side == RuleSide.Direct) now.withDirectRule(rule) else now.withTunnelRule(rule)
        }
        return RulesAdded(now, added, moved, already, unclear)
    }

    /** [entry] moved to the other list; the settings as they were for an entry that is not in one. */
    fun move(settings: RoutingSettings, entry: String): RoutingSettings {
        val rule = RoutingRule.parse(entry) ?: return settings
        return when (entry) {
            in settings.directRules -> settings.withTunnelRule(rule)
            in settings.tunnelRules -> settings.withDirectRule(rule)
            else -> settings
        }
    }

    /** [side]'s list emptied. */
    fun clear(settings: RoutingSettings, side: RuleSide): RoutingSettings =
        if (side == RuleSide.Direct) settings.copy(directRules = emptyList()) else settings.copy(tunnelRules = emptyList())

    /** The entries of [entries] that hold [query], without regard to case; all of them for a blank query. */
    fun filter(entries: List<String>, query: String): List<String> {
        val wanted = query.trim().lowercase()
        return if (wanted.isEmpty()) entries else entries.filter { wanted in it.lowercase() }
    }

    /** A list longer than this gets a field to filter it. */
    const val FILTER_FROM = 8

    /** What an entry as stored is. */
    fun kindOf(entry: String): RuleKind = RoutingRule.parse(entry)?.kind ?: RuleKind.Site
}
