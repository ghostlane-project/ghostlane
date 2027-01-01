package org.olcbox.app.ui.features.home.rules

import androidx.compose.runtime.Immutable
import org.olcbox.app.data.model.GroupKind
import org.olcbox.app.data.model.GroupTarget
import org.olcbox.app.data.model.ListGroups
import org.olcbox.app.data.model.ServerGroup
import org.olcbox.app.data.model.start
import org.olcbox.app.net.core.GroupState
import org.olcbox.app.net.core.MemberState

/** How what is stored differs from what the running session was written from. */
@Immutable
data class RulesPending(val list: Boolean = false, val sites: Boolean = false) {
    /** What the screens say: the person's own change first, which is what they are waiting for. */
    val shown: Pending?
        get() = when {
            sites -> Pending.SITES
            list -> Pending.LIST
            else -> null
        }
}

enum class Pending { SITES, LIST }

/** A list that has groups, as the first screen needs it. */
@Immutable
data class RulesList(
    /** The list's address ([org.olcbox.app.net.ListAddress]), which settings know it by. */
    val address: String,
    val groups: ListGroups,
    /** The list's servers a core can dial, by the name each has in the list, with the kind of line. */
    val lines: Map<String, String>
)

/** Where a way through the groups comes out. */
sealed interface WayEnd {
    data class Server(val name: String) : WayEnd
    data object Direct : WayEnd
    data object Block : WayEnd

    /** The group spreads its connections: there is no one server to name. */
    data object Several : WayEnd
}

@Immutable
data class GroupRow(
    val name: String,
    /** It picks by itself. */
    val auto: Boolean,
    val end: WayEnd,
    val delayMs: Int? = null,
    val silent: Boolean = false
)

@Immutable
data class MemberRow(
    /** The member's name in the list, which is what a choice is kept by. */
    val name: String,
    val target: GroupTarget,
    /** The kind of a server's line. */
    val line: String? = null,
    /** What a group inside the group stands on. */
    val standsOn: WayEnd? = null,
    /** A group inside the group that picks by itself. */
    val auto: Boolean = false,
    val delayMs: Int? = null,
    val silent: Boolean = false,
    /** New connections of the group go by it. */
    val inUse: Boolean = false
)

/** What the sheet of one group shows. */
@Immutable
data class GroupSheetState(
    val name: String,
    /** A group that picks by itself has a row that gives the choice back to it. */
    val offersList: Boolean,
    /** The person chose nothing here. */
    val listDecides: Boolean,
    val members: List<MemberRow>
)

/**
 * The groups of one list as they stand: what a running session says of them
 * ([live]), and where it says nothing, what the next start would begin with.
 * The person's choice is put over both, so that a press shows at once and not
 * at the core's next answer.
 */
class RulesView(
    private val list: RulesList,
    private val choices: Map<String, String>,
    live: List<GroupState>?
) {
    private val groups = list.groups.groups.associateBy { it.name }
    private val live = live?.associateBy { it.name }
    private val usable = HashMap<String, Boolean>()

    /** Whether a session can have [target] at all: a group of lines no core dials is not one. */
    private fun usable(target: GroupTarget): Boolean = when (target) {
        is GroupTarget.Server -> target.name in list.lines
        is GroupTarget.Direct, is GroupTarget.Block -> true
        is GroupTarget.Group -> usable[target.name] ?: run {
            // Marked first: a circle of groups ends here and does not run for ever.
            usable[target.name] = false
            val of = groups[target.name]
            (of != null && of.members.any { usable(it) }).also { usable[target.name] = it }
        }
    }

    /** A server, or a group from which a server can be reached. */
    private fun leads(target: GroupTarget, seen: MutableSet<String> = HashSet()): Boolean = when (target) {
        is GroupTarget.Server -> target.name in list.lines
        is GroupTarget.Direct, is GroupTarget.Block -> false
        is GroupTarget.Group -> seen.add(target.name) &&
            groups[target.name]?.members?.any { leads(it, seen) } == true
    }

    private fun members(group: ServerGroup): List<GroupTarget> = group.members.filter { usable(it) }

    private fun chosenByPerson(group: ServerGroup): GroupTarget? =
        choices[group.name]?.let { name -> members(group).firstOrNull { it.name == name } }

    /** The person's choice where the running session can have it: one it was written without is not in use. */
    private fun chosenAndRunning(group: ServerGroup): GroupTarget? = chosenByPerson(group)?.takeIf { chosen ->
        val state = live?.get(group.name)
        state == null || state.members.any { it.name == chosen.name }
    }

    /** The member new connections of [group] go by; null where they are spread. */
    private fun memberOf(group: ServerGroup): GroupTarget? {
        chosenAndRunning(group)?.let { return it }
        val members = members(group)
        val state = live?.get(group.name)
        if (state != null) return members.firstOrNull { it.name == state.member }
        if (group.kind == GroupKind.BY_SITE || group.kind == GroupKind.IN_TURN) return null
        // By the one rule of what a group starts on: not DIRECT for want of the member before it.
        return group.start(members, choices[group.name]) { leads(it) }
    }

    /** The end of the chain that starts at [target], and the group that holds that end. */
    private fun end(target: GroupTarget?, holder: String): Pair<WayEnd, String> {
        var at = target
        var from = holder
        val seen = HashSet<String>()
        while (at is GroupTarget.Group && seen.add(at.name)) {
            val group = groups[at.name] ?: break
            from = group.name
            at = memberOf(group)
        }
        val end = when (at) {
            is GroupTarget.Server -> WayEnd.Server(at.name)
            is GroupTarget.Direct -> WayEnd.Direct
            is GroupTarget.Block -> WayEnd.Block
            is GroupTarget.Group, null -> WayEnd.Several
        }
        return end to from
    }

    /** What the server at [end] answered: as a member of [holder], else of any group that asked it. */
    private fun answer(end: WayEnd, holder: String): MemberState? {
        val name = (end as? WayEnd.Server)?.name ?: return null
        val states = live ?: return null
        fun of(group: GroupState?) = group?.members?.firstOrNull { it.name == name && (it.delayMs != null || it.silent) }
        return of(states[holder]) ?: states.values.firstNotNullOfOrNull { of(it) }
    }

    /** A row for each group that is not hidden, in the list's order. */
    fun rows(): List<GroupRow> = list.groups.groups
        .filter { !it.hidden && usable(GroupTarget.Group(it.name)) }
        .map { group ->
            val (end, holder) = end(memberOf(group), group.name)
            val answer = answer(end, holder)
            GroupRow(group.name, group.kind != GroupKind.SELECT, end, answer?.delayMs, answer?.silent == true)
        }

    /** How many servers the groups stand on and have not found silent; only a running session has such. */
    fun serversAtWork(): Int {
        if (live == null) return 0
        return list.groups.groups.filter { usable(GroupTarget.Group(it.name)) }
            .mapNotNull { group ->
                val (end, holder) = end(memberOf(group), group.name)
                (end as? WayEnd.Server)?.name?.takeIf { answer(end, holder)?.silent != true }
            }
            .distinct().size
    }

    /**
     * Where a site can be sent: the list's groups that show, and its servers. [choice] marks the one
     * the person sent it to.
     */
    fun targets(choice: GroupTarget?): Pair<List<MemberRow>, List<MemberRow>> {
        val grouped = rows().map { row ->
            val target = GroupTarget.Group(row.name)
            MemberRow(
                name = row.name, target = target, standsOn = row.end, auto = row.auto,
                delayMs = row.delayMs, silent = row.silent,
                inUse = choice is GroupTarget.Group && choice.name == row.name
            )
        }
        val servers = list.lines.map { (name, line) ->
            val answer = answer(WayEnd.Server(name), "")
            MemberRow(
                name = name, target = GroupTarget.Server(name), line = line,
                delayMs = answer?.delayMs, silent = answer?.silent == true,
                inUse = choice is GroupTarget.Server && choice.name == name
            )
        }
        return grouped to servers
    }

    /** Whether [target] is still something of this list: a group or a server it has, or no server at all. */
    fun has(target: GroupTarget): Boolean = usable(target)

    fun sheet(name: String): GroupSheetState? {
        val group = groups[name] ?: return null
        val inUse = memberOf(group)
        return GroupSheetState(
            name = group.name,
            offersList = group.kind != GroupKind.SELECT,
            listDecides = chosenByPerson(group) == null,
            members = members(group).map { target ->
                val (end, holder) = end(target, group.name)
                val answer = answer(end, holder)
                MemberRow(
                    name = target.name,
                    target = target,
                    line = (target as? GroupTarget.Server)?.let { list.lines[it.name] },
                    standsOn = end.takeIf { target is GroupTarget.Group },
                    auto = groups[target.name]?.takeIf { target is GroupTarget.Group }
                        ?.let { it.kind != GroupKind.SELECT } == true,
                    delayMs = answer?.delayMs,
                    silent = answer?.silent == true,
                    inUse = target == inUse
                )
            }
        )
    }
}
